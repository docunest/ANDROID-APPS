package com.docunest.dock.home

import android.app.Activity
import android.os.Bundle

/**
 * Invisible, gone after 2 s: Car home starts it on its own display to learn whether Android lets
 * apps onto other displays in this power-on (Embed's probe), before risking Waze there.
 */
class ProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.postDelayed({ finishAndRemoveTask() }, 2000)
    }
}
