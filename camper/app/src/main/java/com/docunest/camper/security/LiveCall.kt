package com.docunest.camper.security

import android.content.Context
import android.media.AudioManager
import android.util.Log
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Live view from anywhere: the phone's browser (MapPal /camper) sends a WebRTC offer through MapPal, the Z1 answers
 * with its camera and microphone, and plays the phone's voice on its speaker ("talk to the dog"). Signalling goes
 * through MapPal; the media goes straight between the two (Starlink gives the Z1 a public IPv6 address), STUN only.
 * One call at a time; it ends when the phone leaves, the link drops for 20 s, or after [MAX_MS].
 */
class LiveCall(private val ctx: Context, private val rotation: () -> Int, private val onState: (String) -> Unit) {
    companion object {
        private const val TAG = "camper-live"
        private const val MAX_MS = 30 * 60_000L
        private val ICE = listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer())
    }

    private val exec = Executors.newSingleThreadScheduledExecutor()
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var capturer: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioTrack: AudioTrack? = null
    @Volatile var session: String? = null; private set
    @Volatile var state = "idle"; private set
    @Volatile var facing = "front"; private set
    private var startedAt = 0L
    private var downSince = 0L

    val active get() = session != null

    private fun ensureFactory(): PeerConnectionFactory = factory ?: run {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions())
        val e = EglBase.create(); egl = e
        val adm = JavaAudioDeviceModule.builder(ctx.applicationContext)
            .setUseHardwareAcousticEchoCanceler(true).setUseHardwareNoiseSuppressor(true).createAudioDeviceModule()
        PeerConnectionFactory.builder().setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(e.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(e.eglBaseContext))
            .createPeerConnectionFactory().also { factory = it }
    }

    private fun set(s: String) { state = s; Log.i(TAG, "call $session: $s"); onState(s) }

    /**
     * Answers the phone's offer; blocks until ICE gathering is done and returns the answer SDP. [stun] false (same
     * Wi-Fi): local addresses only, ready at once; true (from anywhere): also the public addresses, ≤ 4 s.
     */
    fun answer(id: String, offer: String, cam: String, stun: Boolean = true): String = exec.submit<String> {
        endNow("new call", notify = false) // the mic stays with the calls
        val f = ensureFactory()
        session = id; facing = cam; startedAt = System.currentTimeMillis(); downSince = 0
        // Android lists its networks a moment after the peer connection starts: wait for real addresses
        // (the browser hides its own behind .local names, so the call can only start from ours).
        val host = CountDownLatch(1); val pub = CountDownLatch(1)
        val last = java.util.concurrent.atomic.AtomicLong(0)
        val cfg = PeerConnection.RTCConfiguration(if (stun) ICE else emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val peer = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) { exec.execute { onIce(id, s) } }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceCandidate(c: IceCandidate) {
                last.set(System.currentTimeMillis())
                if (c.sdp.contains(" typ host")) host.countDown()
                if (c.sdp.contains(" typ srflx")) pub.countDown()
            }
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: MediaStream) {}
            override fun onRemoveStream(s: MediaStream) {}
            override fun onDataChannel(d: org.webrtc.DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {}
        }) ?: throw IllegalStateException("WebRTC: no peer connection")
        pc = peer
        val video = startCamera(f, cam)?.let { peer.addTrack(it, listOf("z1")) }
        // Start sharp: WebRTC otherwise begins at 300 kbit/s and a tiny picture, and climbs slowly.
        // Same Wi-Fi: 2 Mbit/s (at least 0.8); from anywhere: 1 Mbit/s (at least 0.3), it adapts down on a weak link.
        peer.setBitrate(if (stun) 300_000 else 800_000, if (stun) 1_000_000 else 2_000_000, 4_000_000)
        video?.let { s ->
            val p = s.parameters
            p.encodings.forEach { e -> e.maxBitrateBps = 4_000_000; e.minBitrateBps = if (stun) 300_000 else 800_000; e.maxFramerate = 30 }
            p.degradationPreference = org.webrtc.RtpParameters.DegradationPreference.BALANCED
            s.parameters = p
        }
        audioTrack = f.createAudioTrack("a", f.createAudioSource(MediaConstraints())).also { peer.addTrack(it, listOf("z1")) }
        // the phone's voice: loud, on the speaker
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION") audio.isSpeakerphoneOn = true
        audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL), 0)
        await { o -> peer.setRemoteDescription(o, SessionDescription(SessionDescription.Type.OFFER, offer)) }
        var sdp: SessionDescription? = null
        await { o -> peer.createAnswer(object : SdpObserver by o { override fun onCreateSuccess(d: SessionDescription) { sdp = d; o.onSetSuccess() } }, MediaConstraints()) }
        await { o -> peer.setLocalDescription(o, sdp) }
        host.await(5, TimeUnit.SECONDS)
        if (stun) pub.await(4, TimeUnit.SECONDS)
        while (System.currentTimeMillis() - last.get() < 300) Thread.sleep(50) // let the rest of a burst arrive
        Log.i(TAG, "answer with ${Regex("a=candidate").findAll(peer.localDescription.description).count()} addresses")
        set("connecting")
        exec.schedule({ if (session == id && state == "connecting") endNow("phone never connected") }, 45, TimeUnit.SECONDS)
        exec.schedule({ if (session == id) endNow("30 min limit") }, MAX_MS, TimeUnit.MILLISECONDS)
        peer.localDescription.description
    }.get(20, TimeUnit.SECONDS)

    private fun startCamera(f: PeerConnectionFactory, cam: String): VideoTrack? {
        val en = Camera2Enumerator(ctx)
        val name = en.deviceNames.firstOrNull { if (cam == "back") en.isBackFacing(it) else en.isFrontFacing(it) } ?: en.deviceNames.firstOrNull() ?: return null
        val c = en.createCapturer(name, null) ?: return null
        val h = SurfaceTextureHelper.create("live-camera", egl!!.eglBaseContext)
        val src = f.createVideoSource(false)
        // The picture's rotation is a setting (how the Z1 hangs), not the screen's: the screen turns portrait when it sleeps.
        val obs = src.capturerObserver
        c.initialize(h, ctx, object : org.webrtc.CapturerObserver by obs {
            override fun onFrameCaptured(frame: org.webrtc.VideoFrame) {
                obs.onFrameCaptured(org.webrtc.VideoFrame(frame.buffer, rotation(), frame.timestampNs))
            }
        })
        c.startCapture(1280, 720, 30) // hardware H.264/VP8; WebRTC lowers it by itself on a weak link
        capturer = c; helper = h; videoSource = src
        return f.createVideoTrack("v", src).also { videoTrack = it }
    }

    /** Front/back during a call. */
    fun switchTo(cam: String) = exec.execute {
        val c = capturer ?: return@execute
        if (cam == facing) return@execute
        val en = Camera2Enumerator(ctx)
        val name = en.deviceNames.firstOrNull { if (cam == "back") en.isBackFacing(it) else en.isFrontFacing(it) } ?: return@execute
        c.switchCamera(null, name); facing = cam
    }

    private fun onIce(id: String, s: PeerConnection.IceConnectionState) {
        if (session != id) return
        when (s) {
            PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> { downSince = 0; set("live") }
            PeerConnection.IceConnectionState.DISCONNECTED -> {
                downSince = System.currentTimeMillis(); set("reconnecting")
                exec.schedule({ if (session == id && downSince > 0) endNow("link lost") }, 20, TimeUnit.SECONDS)
            }
            PeerConnection.IceConnectionState.FAILED -> endNow("could not connect (network blocks a direct link)")
            PeerConnection.IceConnectionState.CLOSED -> endNow("closed")
            else -> {}
        }
    }

    /** Ends call [id] (any call when null): a late hang-up from an earlier call must not end the next one. */
    fun end(why: String, id: String? = null) = exec.execute { if (id.isNullOrEmpty() || id == session) endNow(why) }

    private fun endNow(why: String, notify: Boolean = true) {
        val id = session ?: return
        Log.i(TAG, "call $id ends: $why")
        runCatching { capturer?.stopCapture() }; runCatching { capturer?.dispose() }
        runCatching { pc?.dispose() }
        runCatching { videoSource?.dispose() }; runCatching { helper?.dispose() }
        capturer = null; pc = null; videoSource = null; helper = null; videoTrack = null; audioTrack = null
        audio.mode = AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION") audio.isSpeakerphoneOn = false
        session = null
        if (notify) set("ended: $why") else state = "idle"
    }

    /** Runs one async SDP step and waits for it. */
    private fun await(step: (SdpObserver) -> Unit) {
        val done = CountDownLatch(1); var err: String? = null
        step(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) { done.countDown() }
            override fun onSetSuccess() { done.countDown() }
            override fun onCreateFailure(e: String) { err = e; done.countDown() }
            override fun onSetFailure(e: String) { err = e; done.countDown() }
        })
        if (!done.await(10, TimeUnit.SECONDS)) throw IllegalStateException("WebRTC timed out")
        err?.let { throw IllegalStateException("WebRTC: $it") }
    }
}
