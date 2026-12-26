package com.docunest.camper

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Bluetooth discovery for adding new devices (debug endpoints, no effect on the controller):
 * - GET /api/ble/scan?s=20       every advert heard: name, RSSI, service UUIDs, manufacturer/service data
 * - GET /api/ble/gatt?addr=..&s=10[&write=<uuid>:<hex>,...]
 *     connects, lists services/characteristics, reads the readable ones, optionally writes, and records
 *     notifications for s seconds, then disconnects.
 */
@SuppressLint("MissingPermission")
class BleSurvey(private val ctx: Context) {
    private val adapter get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private fun hex(b: ByteArray?) = b?.joinToString("") { "%02x".format(it) } ?: ""

    fun scan(seconds: Int): JSONObject {
        val s = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return JSONObject().put("error", "Bluetooth off")
        val seen = ConcurrentHashMap<String, JSONObject>()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val rec = r.scanRecord
                val o = JSONObject().put("address", r.device.address).put("name", rec?.deviceName ?: r.device.name ?: JSONObject.NULL)
                    .put("rssi", r.rssi).put("connectable", r.isConnectable)
                rec?.serviceUuids?.let { u -> o.put("services", JSONArray(u.map { it.toString() })) }
                rec?.manufacturerSpecificData?.let { m ->
                    val mj = JSONObject(); for (i in 0 until m.size()) mj.put("0x%04x".format(m.keyAt(i)), hex(m.valueAt(i))); if (mj.length() > 0) o.put("mfr", mj)
                }
                rec?.serviceData?.let { sd -> if (sd.isNotEmpty()) o.put("service_data", JSONObject(sd.mapKeys { it.key.toString() }.mapValues { hex(it.value) })) }
                seen[r.device.address] = o
            }
        }
        s.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        Thread.sleep(seconds.coerceIn(3, 60) * 1000L)
        runCatching { s.stopScan(cb) }
        return JSONObject().put("devices", JSONArray(seen.values.sortedByDescending { it.optInt("rssi") }))
    }

    fun gatt(address: String, seconds: Int, writes: List<Pair<UUID, ByteArray>>): JSONObject {
        val dev: BluetoothDevice = adapter?.getRemoteDevice(address.uppercase()) ?: return JSONObject().put("error", "no adapter")
        val events = LinkedBlockingQueue<String>()
        val notes = JSONArray()
        val log = JSONArray()
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                log.put("state $newState status $status")
                events.put(if (newState == BluetoothProfile.STATE_CONNECTED) "connected" else "disconnected")
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { events.put("services:$status") }
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { events.put("read:${c.uuid}:$status:${hex(c.value)}") }
            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { events.put("write:${c.uuid}:$status") }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { events.put("desc:${d.characteristic.uuid}:$status") }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                synchronized(notes) { notes.put(JSONObject().put("t", System.currentTimeMillis()).put("char", c.uuid.toString()).put("value", hex(c.value))) }
            }
        }
        val g = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE) ?: return JSONObject().put("error", "connectGatt failed")
        fun await(prefix: String, ms: Long = 8000): String? {
            val end = System.currentTimeMillis() + ms
            while (true) {
                val left = end - System.currentTimeMillis(); if (left <= 0) return null
                val e = events.poll(left, TimeUnit.MILLISECONDS) ?: return null
                if (e.startsWith(prefix)) return e
                if (e == "disconnected") return null
            }
        }
        val out = JSONObject().put("address", address)
        try {
            if (await("connected", 12000) == null) return out.put("error", "could not connect (is another phone/app connected to it?)").put("log", log)
            g.discoverServices()
            if (await("services") == null) return out.put("error", "service discovery timed out").put("log", log)
            val services = JSONArray()
            for (sv in g.services) {
                val chars = JSONArray()
                for (c in sv.characteristics) {
                    val p = c.properties
                    val props = listOfNotNull(
                        "read".takeIf { p and BluetoothGattCharacteristic.PROPERTY_READ != 0 },
                        "write".takeIf { p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 },
                        "write_nr".takeIf { p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 },
                        "notify".takeIf { p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 },
                        "indicate".takeIf { p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 })
                    val cj = JSONObject().put("uuid", c.uuid.toString()).put("props", JSONArray(props))
                    if ("read" in props && g.readCharacteristic(c)) await("read:${c.uuid}")?.let { cj.put("value", it.substringAfterLast(":")) }
                    chars.put(cj)
                }
                services.put(JSONObject().put("uuid", sv.uuid.toString()).put("chars", chars))
            }
            out.put("services", services)
            // subscribe to everything that notifies, then do the writes (logins / "start streaming" commands)
            for (sv in g.services) for (c in sv.characteristics) {
                val p = c.properties
                if (p and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) == 0) continue
                g.setCharacteristicNotification(c, true)
                c.getDescriptor(CCCD)?.let { d ->
                    d.value = if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    if (g.writeDescriptor(d)) await("desc:${c.uuid}")
                }
            }
            val wr = JSONArray()
            for ((uuid, bytes) in writes) {
                val c = g.services.firstNotNullOfOrNull { it.getCharacteristic(uuid) }
                if (c == null) { wr.put("$uuid: not found"); continue }
                c.value = bytes
                c.writeType = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                wr.put("$uuid ${hex(bytes)}: " + if (g.writeCharacteristic(c)) (await("write:$uuid", 4000) ?: "no ack") else "write refused")
            }
            out.put("writes", wr)
            Thread.sleep(seconds.coerceIn(1, 60) * 1000L)
            out.put("notifications", synchronized(notes) { JSONArray(notes.toString()) })
        } finally {
            runCatching { g.disconnect() }
            Thread.sleep(300)
            runCatching { g.close() }
        }
        return out.put("log", log)
    }
}
