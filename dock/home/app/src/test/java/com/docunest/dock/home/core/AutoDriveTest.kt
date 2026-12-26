package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoDriveTest {
    private val now = 1_800_000_000_000L
    private fun item(id: String, agoMin: Long, seen: Boolean = false, kind: String = "link") =
        Item(id, kind, "Place $id", 38.7, -9.1, "link", null, null, null, false, if (seen) now else null, null, 0, now - agoMin * 60_000)
    private val place: (Item) -> Boolean = { it.id != "yt" }

    @Test fun atPowerOnTheNewestUnseenWithin12h() {
        val r = AutoDrive.pick(listOf(item("old", 600), item("new", 30), item("seen", 5, seen = true), item("yt", 1)), place, now, 60_000, 0f, guiding = true)
        assertEquals("new", r!!.first.id)
    }

    @Test fun notOlderThan12h() {
        assertNull(AutoDrive.pick(listOf(item("a", 13 * 60)), place, now, 60_000, 0f, false))
    }

    @Test fun whileDrivingWithoutRoute() {
        assertEquals("a", AutoDrive.pick(listOf(item("a", 1)), place, now, 30 * 60_000, 50f, false)!!.first.id)
        assertNull(AutoDrive.pick(listOf(item("a", 1)), place, now, 30 * 60_000, 50f, true))   // Waze already guiding
        assertNull(AutoDrive.pick(listOf(item("a", 1)), place, now, 30 * 60_000, 2f, false))   // parked: the card as before
        assertNull(AutoDrive.pick(listOf(item("a", 1)), place, now, 30 * 60_000, null, false)) // no fresh position
        assertNull(AutoDrive.pick(listOf(item("a", 30)), place, now, 30 * 60_000, 50f, false)) // not sent during the drive
    }

    @Test fun bookmarksAndVideosNever() {
        assertNull(AutoDrive.pick(listOf(item("b", 1, kind = "bookmark"), item("yt", 1)), place, now, 60_000, 0f, false))
    }
}
