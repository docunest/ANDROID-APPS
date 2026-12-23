package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeButtonTest {
    private fun l(a: String) = "    mResumedActivity: ActivityRecord{1a2b3c u0 $a t12}\n"
    @Test fun whoIsInFront() {
        assertEquals(HomeButton.Front.OTHER, HomeButton.front(l("com.waze/.MainActivity") + l("com.spotify.music/.MainActivity")))
        assertEquals(HomeButton.Front.CAR_HOME, HomeButton.front(l("com.waze/.MainActivity") + l("com.docunest.dock.home/.HomeActivity")))
        assertEquals("the old Dock isn't Car home", HomeButton.Front.OTHER, HomeButton.front(l("com.docunest.dock/.DockActivity")))
        assertEquals(HomeButton.Front.CALL, HomeButton.front(l("com.wits.ksw.bt/.Bt6CallActivity")))
        assertEquals(HomeButton.Front.OTHER, HomeButton.front(""))
    }
}
