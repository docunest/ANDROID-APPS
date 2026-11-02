package com.docunest.camper

import com.docunest.camper.tuya.TuyaBleFrames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class TuyaBleTest {
    @Test
    fun crc16IsModbus() {
        assertEquals(0x4B37, TuyaBleFrames.crc16("123456789".toByteArray()))
    }

    @Test
    fun varints() {
        for (v in listOf(0, 1, 127, 128, 300, 16384)) {
            val b = TuyaBleFrames.packInt(v)
            assertEquals(v, TuyaBleFrames.unpackInt(b, 0).first)
            assertEquals(b.size, TuyaBleFrames.unpackInt(b, 0).second)
        }
        assertArrayEquals(byteArrayOf(0xAC.toByte(), 0x02), TuyaBleFrames.packInt(300))
    }

    @Test
    fun encryptSplitReassembleDecrypt() {
        val login = TuyaBleFrames.md5("abcdef".toByteArray())
        val data = ByteArray(44) { it.toByte() }
        val enc = TuyaBleFrames.encrypt(login, 4, 7, 0, TuyaBleFrames.PAIR, data, ByteArray(16) { 3 })
        val pkts = TuyaBleFrames.packets(enc, 3)
        pkts.forEach { assert(it.size <= 20) }
        // reassemble like the receiver does
        val buf = ByteArrayOutputStream(); var len = 0
        for ((i, p) in pkts.withIndex()) {
            var (num, pos) = TuyaBleFrames.unpackInt(p, 0)
            assertEquals(i, num)
            if (num == 0) { val (l, p2) = TuyaBleFrames.unpackInt(p, pos); len = l; assertEquals(3, (p[p2].toInt() and 0xFF) shr 4); pos = p2 + 1 }
            buf.write(p, pos, p.size - pos)
        }
        assertEquals(len, buf.size())
        val f = TuyaBleFrames.decrypt(buf.toByteArray(), login, null)
        assertEquals(7, f.seq); assertEquals(TuyaBleFrames.PAIR, f.code); assertArrayEquals(data, f.data)
    }

    @Test
    fun badCrcIsRefused() {
        val k = TuyaBleFrames.md5("abcdef".toByteArray())
        val enc = TuyaBleFrames.encrypt(k, 4, 1, 0, 0, ByteArray(0), ByteArray(16))
        enc[enc.size - 1] = (enc[enc.size - 1].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { TuyaBleFrames.decrypt(enc, k, null) }
    }

    @Test
    fun parsesV3Dps() {
        // dp 1 value 240, dp 2 value -300 (4-byte signed), dp 3 bool, dp 4 enum 1
        val d = byteArrayOf(1, 2, 4, 0, 0, 0, 0xF0.toByte(), 2, 2, 4, 0xFF.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0xD4.toByte(), 3, 1, 1, 1, 4, 4, 1, 1)
        assertEquals(mapOf(1 to 240, 2 to -300, 3 to true, 4 to 1), TuyaBleFrames.parseDps(d))
    }
}
