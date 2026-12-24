package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelCheckTest {
    @Test fun oldOrBig() = assertEquals(listOf(true, false, true, false, false, true),
        listOf(20_000L to 2012, 9_000L to 2010, 60_000L to 2020, 20_000L to 2020, 400_000L to 2025, 2_000_000L to 2024).map { ChannelCheck.fine(it.first, it.second) })

    @Test fun answer() = assertEquals(listOf("old"), ChannelCheck.read("""{"channels":{"old":{"subs":80000,"since":2009},"slop":{"subs":90000,"since":2025},"none":null}}"""))
}
