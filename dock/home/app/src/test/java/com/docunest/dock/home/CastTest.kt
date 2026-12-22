package com.docunest.dock.home

import com.docunest.dock.home.cast.Nal
import org.junit.Assert.*
import org.junit.Test

class CastTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun `finds the stream settings only at the front`() {
        assertArrayEquals(b(0x67, 1, 2), Nal.sps(b(0, 0, 0, 1, 0x67, 1, 2, 0, 0, 0, 1, 0x68, 9)))
        assertArrayEquals(b(0x67, 1, 2), Nal.sps(b(0, 0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 9)))
        assertArrayEquals(b(0x27, 5), Nal.sps(b(0, 0, 0, 1, 0x27, 5)))
        assertNull(Nal.sps(b(0, 0, 0, 1, 0x41, 1, 2, 3)))
        assertNull(Nal.sps(b()))
        assertNull(Nal.sps(b(1, 2, 3)))
    }

    @Test fun `the picture keeps its shape`() {
        assertEquals(332 to 720, Nal.fit(1170, 2532, 1280, 720))
        assertEquals(1280 to 720, Nal.fit(1920, 1080, 1280, 720))
        assertEquals(700 to 393, Nal.fit(1920, 1080, 700, 440))
        assertEquals(700 to 440, Nal.fit(0, 0, 700, 440))
    }
}
