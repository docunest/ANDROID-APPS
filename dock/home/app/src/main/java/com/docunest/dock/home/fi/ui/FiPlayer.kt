package com.docunest.dock.home.fi.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.PlayerView
import com.docunest.dock.home.fi.Fi
import com.docunest.dock.home.fi.data.Link
import com.docunest.dock.home.fi.domain.Episode
import com.docunest.dock.home.fi.domain.Logic
import com.docunest.dock.home.fi.domain.Version
import com.docunest.dock.home.fi.domain.Watch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Plays a downloaded file if there is one, else straight from filmai.in. At the end the next episode follows in the
 * same language, voice and quality. A refusal isn't retried (each file counts toward the daily limit): it shows the versions.
 */
@UnstableApi
@SuppressLint("ViewConstructor")
class FiPlayer(private val activity: ComponentActivity, private val app: Fi, private val play: Fi.Play, private val closed: (FiPlayer) -> Unit) : FrameLayout(activity) {
    private lateinit var player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var over = false
    private lateinit var view: PlayerView
    private lateinit var bar: LinearLayout
    private lateinit var name: TextView
    private lateinit var next: Button
    private lateinit var error: LinearLayout
    private lateinit var errorText: TextView

    private var ep: Episode? = null
    private lateinit var version: Version
    private lateinit var wish: Version // what was chosen: an episode without it must not change the ones after
    private var links: Map<String, Link> = emptyMap()
    private var nextLinks: Pair<Episode, Map<String, Link>>? = null
    private var started = false // nothing is saved before the video is really there
    private var at = 0
    private var again = false
    private var loading: Job? = null

    /** Builds the player and starts. */
    fun begin() {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
        val once = object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(i: LoadErrorHandlingPolicy.LoadErrorInfo) = if ((i.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode in 400..499) C.TIME_UNSET else super.getRetryDelayMsFor(i)
        }
        player = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true), DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)).setLoadErrorHandlingPolicy(once))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(30_000).build()
        layout()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(s: Int) {
                if (s == Player.STATE_READY) { started = true; error.visibility = View.GONE }
                if (s == Player.STATE_ENDED && started) { save(true); val n = nextEp(); if (n != null) go(n) else close() }
            }
            override fun onIsPlayingChanged(on: Boolean) { if (!on && player.playbackState == Player.STATE_READY) save() }
            override fun onPlayerError(e: PlaybackException) {
                save()
                // A decoder may crash when files change: once more from the same spot (the same file is free to reopen).
                if (e.errorCode in 4000..4999 && !again) { open(version, at); again = true; return }
                val code = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                fail(when {
                    code != null -> "filmai.in did not give this video ($code). The daily limit may be used up, or this version isn't in your plan."
                    e.errorCode in 2000..2999 -> "The connection was lost."
                    else -> "This file can't be played here (${e.errorCodeName})."
                })
            }
        })
        scope.launch { while (true) { delay(15_000); if (player.isPlaying) save() } }
        ep = play.episode; wish = play.version; open(play.version, play.pos)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun button(text: String, f: () -> Unit) = Button(context).apply { this.text = text; isAllCaps = false; textSize = 16f; setOnClickListener { f() } }

    private fun layout() {
        view = PlayerView(context).apply {
            player = this@FiPlayer.player; setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS); setShowSubtitleButton(true); setShowNextButton(false); setShowPreviousButton(false); controllerAutoShow = false
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { bar.visibility = it })
        }
        name = TextView(context).apply { textSize = 18f; setTextColor(Color.WHITE); maxLines = 2 }
        next = button("Next episode") { nextEp()?.let { save(Logic.isDone(pos(), dur())); go(it) } }
        bar = LinearLayout(context).apply {
            visibility = View.GONE // comes and goes with the controls
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)); setBackgroundColor(0x99000000.toInt())
            addView(button("Close") { close() }); addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(12) })
            addView(button("Versions") { versions() }); addView(next)
        }
        errorText = TextView(context).apply { textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; maxWidth = dp(520) }
        error = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24), dp(24), dp(24), dp(24)); setBackgroundColor(0xDD101114.toInt()); visibility = View.GONE
            addView(errorText); addView(button("Try again") { open(version, at) }); addView(button("Other version") { versions() })
        }
        setBackgroundColor(Color.BLACK); isClickable = true // taps don't reach the screens underneath
        addView(view, LayoutParams(-1, -1)); addView(bar, LayoutParams(-1, -2, Gravity.TOP)); addView(error, LayoutParams(-2, -2, Gravity.CENTER))
        view.requestFocus()
    }

    /** Steering wheel: play/pause, next episode, previous = 30 s back. */
    fun key(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> post { nextEp()?.let { save(Logic.isDone(pos(), dur())); go(it) } }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> post { player.seekTo(maxOf(0, player.currentPosition - 30_000)) }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> post { if (player.isPlaying) player.pause() else player.play() }
            else -> return false
        }
        return true
    }
    fun pause() { if (!over) { player.pause(); save() } }
    fun close() {
        if (over) return
        save(); over = true; scope.cancel(); player.release(); closed(this)
    }

    private fun key() = Logic.watchKey(play.title.id, ep)
    private fun pos() = (player.currentPosition / 1000).toInt()
    private fun dur() = if (player.duration > 0) (player.duration / 1000).toInt() else 0
    private fun nextEp() = ep?.let { Logic.nextEpisode(play.detail?.episodes.orEmpty(), it.s, it.e) }

    /** Opens [v] of the current film or episode at [from] seconds. */
    private fun open(v: Version, from: Int) {
        version = v; at = from; started = false; again = false; error.visibility = View.GONE
        val here = ep; val label = play.title.name + (here?.let { ", ${Logic.code(it.s, it.e)} ${it.name}" } ?: "")
        name.text = "$label\n${Logic.versionName(v)}"; next.visibility = if (nextEp() == null) View.GONE else View.VISIBLE
        player.stop(); player.clearMediaItems(); loading?.cancel()
        loading = scope.launch {
            try {
                val local = app.downloads.ready(key(), v)?.takeIf { it.version.fileId == v.fileId }
                val uri = if (local != null) Uri.fromFile(app.downloads.file(local)) else {
                    if (v.fileId.isEmpty()) Uri.parse(app.filmai().plain(play.title, play.detail ?: app.detail(play.title), here))
                    else { links = app.links(play.title, here); Uri.parse(links[v.fileId]?.url ?: return@launch fail("filmai.in doesn't offer this version right now.")) }
                }
                player.setMediaItem(MediaItem.Builder().setUri(uri).setMediaMetadata(MediaMetadata.Builder().setTitle(label).build()).build(), from * 1000L)
                player.prepare(); player.play()
                // The next episode's list early (lists are free, its video isn't touched).
                nextEp()?.let { n -> if (app.downloads.ready(Logic.watchKey(play.title.id, n)) == null && app.hasAddon()) nextLinks = n to runCatching { app.links(play.title, n) }.getOrDefault(emptyMap()) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { fail(e.message ?: "Something went wrong.") }
        }
    }

    private fun go(n: Episode) {
        val old = wish; ep = n
        val own = app.downloads.ready(Logic.watchKey(play.title.id, n))?.version
        val offered = nextLinks?.takeIf { it.first == n }?.second.orEmpty()
        val list = n.versions.filter { offered.isEmpty() || it.fileId in offered }
        val v = own ?: (if (old.fileId.isEmpty()) old else Logic.pickVersion(list, app.library.shelf.value.prefs, old.lang, old.voice, old.quality))
        if (v == null) { player.stop(); fail("The next episode has no files yet.") } else open(v, 0)
    }

    private fun fail(text: String) { errorText.text = text; error.visibility = View.VISIBLE; view.hideController(); bar.visibility = View.VISIBLE; error.getChildAt(1).requestFocus() }

    private fun versions() {
        val saved = app.downloads.items.value.filter { it.key == key() && app.downloads.ready(it.key, it.version)?.id == it.id }.map { it.version }
        val all = (ep?.versions ?: play.detail?.versions).orEmpty().ifEmpty { saved }; if (all.isEmpty()) return
        val names = all.map { v -> listOf(Logic.versionName(v), Logic.voiceName(v.voice), Logic.sizeName(v.size), if (saved.any { it.fileId == v.fileId }) "downloaded" else links[v.fileId]?.note.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ") }
        // Over the video, not a dialog: the map stays visible.
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(16)) }
        val sheet = ScrollView(context).apply { setBackgroundColor(0xF2101114.toInt()); isClickable = true; addView(box) }
        all.forEachIndexed { i, v -> box.addView(button((if (v.fileId == version.fileId) "✓  " else "") + names[i]) { removeView(sheet); if (started) { at = pos(); save() }; wish = v; open(v, at) }) }
        box.addView(button("Cancel") { removeView(sheet) }); addView(sheet, LayoutParams(-1, -1)); box.getChildAt(0).requestFocus()
    }

    private fun save(done: Boolean? = null) {
        if (over) return
        val p = pos(); val d = dur(); if (!started || d <= 0) return
        at = p; if (p < 5 && done != true) return
        val v = version
        app.library.watched(play.title, Watch(key(), p, d, done ?: Logic.isDone(p, d), v.lang.ifEmpty { null }, v.voice.ifEmpty { null }, v.quality.ifEmpty { null }))
        app.push()
    }
}
