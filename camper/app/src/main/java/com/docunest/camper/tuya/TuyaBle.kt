package com.docunest.camper.tuya

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Tuya Bluetooth LE protocol (as used by Lidl/Grillmeister, Smart Life BLE devices), ported from ha_tuya_ble.
 * Frames: header >IIHH (seq, response_to, code, length) + data + CRC16 (Modbus), zero-padded, AES-128-CBC with a
 * random IV; flag 4 = login key md5(localKey[0:6]), flag 5 = session key md5(localKey[0:6] + srand).
 * Split into 20-byte GATT packets: varint packet number, [varint total length, protocol<<4], data.
 * Handshake: DEVICE_INFO (gives srand) -> PAIR (uuid + key6 + device id) -> DEVICE_STATUS, then the device pushes DPs.
 */
object TuyaBleFrames {
    const val DEVICE_INFO = 0x0000
    const val PAIR = 0x0001
    const val SEND_DPS = 0x0002
    const val DEVICE_STATUS = 0x0003
    const val RECEIVE_DP = 0x8001
    const val RECEIVE_TIME_DP = 0x8003
    const val RECEIVE_SIGN_DP = 0x8004
    const val RECEIVE_SIGN_TIME_DP = 0x8005
    const val RECEIVE_DP_V4 = 0x8006
    const val RECEIVE_TIME_DP_V4 = 0x8007
    const val TIME1_REQ = 0x8011
    const val TIME2_REQ = 0x8012
    private const val MTU = 20

    fun md5(b: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(b)

    fun crc16(data: ByteArray, len: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until len) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc
    }

    fun packInt(v: Int): ByteArray {
        val out = ByteArrayOutputStream(); var x = v
        while (true) { var b = x and 0x7F; x = x ushr 7; if (x != 0) b = b or 0x80; out.write(b); if (x == 0) break }
        return out.toByteArray()
    }

    /** (value, next position) */
    fun unpackInt(d: ByteArray, start: Int): Pair<Int, Int> {
        var result = 0; var shift = 0; var pos = start
        while (pos < d.size) {
            val b = d[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift); shift += 7
            if (b and 0x80 == 0) break
        }
        return result to pos
    }

    fun encrypt(key: ByteArray, flag: Int, seq: Int, responseTo: Int, code: Int, data: ByteArray, iv: ByteArray): ByteArray {
        val raw = ByteBuffer.allocate(12 + data.size + 2).putInt(seq).putInt(responseTo).putShort(code.toShort()).putShort(data.size.toShort()).put(data).array()
        val crc = crc16(raw, 12 + data.size)
        raw[12 + data.size] = (crc ushr 8).toByte(); raw[13 + data.size] = crc.toByte()
        val padded = raw.copyOf((raw.size + 15) / 16 * 16)
        val c = Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }
        return byteArrayOf(flag.toByte()) + iv + c.doFinal(padded)
    }

    fun packets(encrypted: ByteArray, protocol: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>(); var pos = 0; var num = 0
        while (pos < encrypted.size) {
            var head = packInt(num)
            if (num == 0) head += packInt(encrypted.size) + byteArrayOf((protocol shl 4).toByte())
            val n = minOf(MTU - head.size, encrypted.size - pos)
            out += head + encrypted.copyOfRange(pos, pos + n)
            pos += n; num++
        }
        return out
    }

    class Frame(val seq: Int, val responseTo: Int, val code: Int, val data: ByteArray)

    /** Decrypts a reassembled message; keys by flag (4 = login, 5 = session). Throws on a bad CRC. */
    fun decrypt(msg: ByteArray, loginKey: ByteArray, sessionKey: ByteArray?): Frame {
        val key = when (msg[0].toInt()) { 4 -> loginKey; 5 -> sessionKey ?: error("no session key yet"); else -> error("security flag ${msg[0]}") }
        val c = Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(msg.copyOfRange(1, 17))) }
        val raw = c.doFinal(msg.copyOfRange(17, msg.size))
        val bb = ByteBuffer.wrap(raw)
        val seq = bb.int; val resp = bb.int; val code = bb.short.toInt() and 0xFFFF; val len = bb.short.toInt() and 0xFFFF
        require(12 + len + 2 <= raw.size) { "length $len beyond frame" }
        val crc = ((raw[12 + len].toInt() and 0xFF) shl 8) or (raw[13 + len].toInt() and 0xFF)
        require(crc == crc16(raw, 12 + len)) { "bad CRC" }
        return Frame(seq, resp, code, raw.copyOfRange(12, 12 + len))
    }

    /** Version-3 DP list: [id, type, len, value...]*; ints are signed big-endian. */
    fun parseDps(d: ByteArray, start: Int = 0): Map<Int, Any> {
        val out = LinkedHashMap<Int, Any>(); var p = start
        while (p + 3 <= d.size) {
            val id = d[p].toInt() and 0xFF; val type = d[p + 1].toInt(); val len = d[p + 2].toInt() and 0xFF; p += 3
            if (p + len > d.size) break
            val v = d.copyOfRange(p, p + len); p += len
            out[id] = when (type) {
                1 -> v.isNotEmpty() && v[0].toInt() != 0
                2 -> v.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }.let { x -> if (len == 4) x.toInt() else x.toInt() }
                3 -> String(v)
                4 -> v.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
                else -> v.joinToString("") { "%02x".format(it) }
            }
        }
        return out
    }
}

@SuppressLint("MissingPermission")
class TuyaBle(
    private val ctx: Context, private val address: String, private val uuid: String, localKey: String, private val deviceId: String,
    /** from the advert: manufacturer data 0x07D0, byte 1 */
    private val advertProtocol: Int = 3,
    private val onDps: (Map<Int, Any>) -> Unit,
) {
    companion object {
        const val TAG = "Camper"
        private val SERVICE = UUID.fromString("00001910-0000-1000-8000-00805f9b34fb")
        private val NOTIFY = UUID.fromString("00002b10-0000-1000-8000-00805f9b34fb")
        private val WRITE = UUID.fromString("00002b11-0000-1000-8000-00805f9b34fb")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val key6 = localKey.take(6).toByteArray()
    private val loginKey = TuyaBleFrames.md5(key6)
    @Volatile private var sessionKey: ByteArray? = null
    private var protocol = advertProtocol
    private var seq = 1
    private val rnd = SecureRandom()
    private val h = Handler(HandlerThread("tuya-ble").apply { start() }.looper)
    private var gatt: BluetoothGatt? = null
    private val outQ = ArrayDeque<ByteArray>()
    @Volatile private var writing = false
    private val rx = ByteArrayOutputStream(); private var rxLen = 0; private var rxNext = 0

    @Volatile var connected = false; private set
    @Volatile var paired = false; private set
    @Volatile var lastData = 0L; private set
    @Volatile var lastError: String? = null; private set
    @Volatile var deviceVersion: String? = null; private set

    fun start() = h.post { connect() }

    private fun connect() {
        val dev: BluetoothDevice = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.getRemoteDevice(address.uppercase())
            ?: run { lastError = "Bluetooth off"; h.postDelayed({ connect() }, 30_000); return }
        sessionKey = null; paired = false; seq = 1; outQ.clear(); writing = false; protocol = advertProtocol
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        // no answer at all within 30 s: start over
        h.postDelayed(watchdog, 30_000)
    }

    private val watchdog = Runnable { if (!paired) reconnect("handshake timeout") }

    private fun reconnect(why: String) {
        Log.i(TAG, "tuya-ble $address: reconnect ($why)")
        lastError = why; connected = false; paired = false
        h.removeCallbacks(watchdog); h.removeCallbacks(poll)
        runCatching { gatt?.disconnect(); gatt?.close() }; gatt = null
        h.postDelayed({ connect() }, 20_000)
    }

    /** ask for all DPs now and then, in case pushes stop */
    private val poll = object : Runnable {
        override fun run() { if (paired) send(TuyaBleFrames.DEVICE_STATUS, ByteArray(0)); h.postDelayed(this, 60_000) }
    }

    private fun send(code: Int, data: ByteArray, responseTo: Int = 0) {
        val login = code == TuyaBleFrames.DEVICE_INFO
        val key = if (login) loginKey else sessionKey ?: return
        val iv = ByteArray(16).also { rnd.nextBytes(it) }
        val enc = TuyaBleFrames.encrypt(key, if (login) 4 else 5, seq++, responseTo, code, data, iv)
        val pk = TuyaBleFrames.packets(enc, protocol)
        Log.i(TAG, "tuya-ble send code 0x%04x seq %d: %d packets".format(code, seq - 1, pk.size))
        outQ.addAll(pk)
        pump()
    }

    private fun pump() {
        if (writing) return
        val g = gatt ?: return
        val c = g.getService(SERVICE)?.getCharacteristic(WRITE) ?: return
        val p = outQ.removeFirstOrNull() ?: return
        c.value = p; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE // as the reference (ha_tuya_ble)
        writing = g.writeCharacteristic(c)
        Log.d(TAG, "tuya-ble tx ${p.joinToString("") { "%02x".format(it) }} -> $writing")
        if (!writing) h.postDelayed({ outQ.addFirst(p); pump() }, 200)
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = h.post {
            if (newState == BluetoothProfile.STATE_CONNECTED) { connected = true; g.discoverServices() }
            else reconnect("disconnected (status $status)")
        }.let { }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = h.post {
            val n = g.getService(SERVICE)?.getCharacteristic(NOTIFY) ?: return@post reconnect("no Tuya BLE service")
            g.setCharacteristicNotification(n, true)
            n.getDescriptor(CCCD)?.let { d -> d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
        }.let { }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = h.post {
            Log.i(TAG, "tuya-ble notify on (status $status), sending device info")
            send(TuyaBleFrames.DEVICE_INFO, ByteArray(0))
        }.let { }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = h.post {
            if (status != 0) Log.w(TAG, "tuya-ble write status $status")
            writing = false; pump()
        }.let { }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value.copyOf()
            Log.d(TAG, "tuya-ble rx ${v.joinToString("") { "%02x".format(it) }}")
            h.post { receive(v) }
        }
    }

    private fun receive(p: ByteArray) {
        var (num, pos) = TuyaBleFrames.unpackInt(p, 0)
        if (num == 0) {
            val (len, p2) = TuyaBleFrames.unpackInt(p, pos); pos = p2
            protocol = (p[pos].toInt() and 0xFF) shr 4; pos++
            rx.reset(); rxLen = len; rxNext = 0
        }
        if (num != rxNext) { rx.reset(); rxNext = 0; return }
        rx.write(p, pos, p.size - pos); rxNext++
        if (rx.size() < rxLen) return
        val msg = rx.toByteArray().copyOf(rxLen); rx.reset(); rxNext = 0
        val f = try { TuyaBleFrames.decrypt(msg, loginKey, sessionKey) } catch (e: Exception) { lastError = "decrypt: ${e.message}"; Log.w(TAG, "tuya-ble decrypt", e); return }
        handle(f)
    }

    private fun handle(f: TuyaBleFrames.Frame) {
        val d = f.data
        when (f.code) {
            TuyaBleFrames.DEVICE_INFO -> {
                if (d.size < 12) return reconnect("short device info")
                deviceVersion = "${d[0]}.${d[1]} / protocol ${d[2]}.${d[3]}"
                protocol = d[2].toInt()
                sessionKey = TuyaBleFrames.md5(key6 + d.copyOfRange(6, 12))
                val pair = (uuid.toByteArray() + key6 + deviceId.toByteArray()).copyOf(44)
                send(TuyaBleFrames.PAIR, pair)
            }
            TuyaBleFrames.PAIR -> {
                val r = d.firstOrNull()?.toInt() ?: -1
                if (r == 0 || r == 2) {
                    paired = true; lastError = null; h.removeCallbacks(watchdog)
                    Log.i(TAG, "tuya-ble $address paired ($deviceVersion)")
                    send(TuyaBleFrames.DEVICE_STATUS, ByteArray(0))
                    h.removeCallbacks(poll); h.postDelayed(poll, 60_000)
                } else reconnect("pairing refused ($r): wrong key, or another phone is connected")
            }
            TuyaBleFrames.RECEIVE_DP -> { dps(TuyaBleFrames.parseDps(d)); send(f.code, ByteArray(0), f.seq) }
            TuyaBleFrames.RECEIVE_SIGN_DP -> {
                if (d.size >= 3) dps(TuyaBleFrames.parseDps(d, 3))
                send(f.code, byteArrayOf(d.getOrElse(0) { 0 }, d.getOrElse(1) { 0 }, d.getOrElse(2) { 0 }, 0), f.seq)
            }
            TuyaBleFrames.RECEIVE_TIME_DP, TuyaBleFrames.RECEIVE_SIGN_TIME_DP -> {
                // [sign: dp_seq(2) flags(1)] then time: 0 + 13-char ms string, or 1 + 4-byte seconds
                var p = if (f.code == TuyaBleFrames.RECEIVE_SIGN_TIME_DP) 3 else 0
                p += if (d.getOrNull(p)?.toInt() == 0) 14 else 5
                dps(TuyaBleFrames.parseDps(d, p))
                send(f.code, if (f.code == TuyaBleFrames.RECEIVE_SIGN_TIME_DP) byteArrayOf(d[0], d[1], d[2], 0) else ByteArray(0), f.seq)
            }
            TuyaBleFrames.TIME1_REQ -> {
                val tz = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 36_000
                send(f.code, System.currentTimeMillis().toString().toByteArray() + byteArrayOf((tz shr 8).toByte(), tz.toByte()), f.seq)
            }
            TuyaBleFrames.TIME2_REQ -> {
                val c = java.util.Calendar.getInstance()
                val tz = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 36_000
                send(f.code, byteArrayOf((c.get(java.util.Calendar.YEAR) % 100).toByte(), (c.get(java.util.Calendar.MONTH) + 1).toByte(),
                    c.get(java.util.Calendar.DAY_OF_MONTH).toByte(), c.get(java.util.Calendar.HOUR_OF_DAY).toByte(), c.get(java.util.Calendar.MINUTE).toByte(),
                    c.get(java.util.Calendar.SECOND).toByte(), c.get(java.util.Calendar.DAY_OF_WEEK).toByte(), (tz shr 8).toByte(), tz.toByte()), f.seq)
            }
            TuyaBleFrames.DEVICE_STATUS, TuyaBleFrames.SEND_DPS -> {}
            else -> Log.i(TAG, "tuya-ble code 0x%04x: %s".format(f.code, d.joinToString("") { "%02x".format(it) }))
        }
    }

    private fun dps(m: Map<Int, Any>) {
        if (m.isEmpty()) return
        lastData = System.currentTimeMillis()
        Log.i(TAG, "tuya-ble dps $m")
        onDps(m)
    }
}
