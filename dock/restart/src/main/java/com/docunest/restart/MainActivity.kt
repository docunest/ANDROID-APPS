package com.docunest.restart

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** "Restart the head unit?" — opening the app is the one tap, the red button the yes. */
class MainActivity : Activity() {
    private lateinit var note: TextView
    private val buttons = ArrayList<Button>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24), dp(16), dp(24), dp(16)) }
        box.addView(TextView(this).apply { text = "Restart the head unit?"; textSize = 30f; setTextColor(0xFFE6ECF3.toInt()); gravity = Gravity.CENTER })
        note = TextView(this).apply { text = "Checking…"; textSize = 16f; setTextColor(0xFF8D9AAB.toInt()); gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(18)) }
        box.addView(note)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        row.addView(button("Restart", 0xFFC93A3A.toInt()) { go("Restarting…") { say -> HeadUnit.reboot(this, say) } })
        row.addView(button("Only Car home", 0xFF1B2532.toInt()) { go("Restarting Car home…") { say -> HeadUnit.restartCarHome(this, say) } })
        row.addView(button("Cancel", 0xFF1B2532.toInt()) { finish() })
        box.addView(row)
        setContentView(box)
        StartReceiver.show(this)
        Thread { val ok = HeadUnit.ready(this) { s -> say(s) }; say(if (ok) "Everything open closes. It takes about a minute." else "No way to restart found: allow USB debugging in the unit's developer options.") }.start()
    }

    private fun say(s: String) = runOnUiThread { if (!busy) note.text = s }
    @Volatile private var busy = false

    private fun go(text: String, what: ((String) -> Unit) -> Boolean) {
        busy = true; note.text = text; buttons.forEach { it.isEnabled = false }
        Thread {
            val ok = what { s -> runOnUiThread { note.text = s } }
            runOnUiThread { busy = false; buttons.forEach { it.isEnabled = true }; if (!ok) note.text = "That didn't work. Hold the unit's power button for 10 seconds instead." }
        }.start()
    }

    private fun button(label: String, color: Int, tap: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 22f; setTextColor(-1); stateListAnimator = null
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(18).toFloat() }
        setOnClickListener { tap() }
        layoutParams = LinearLayout.LayoutParams(dp(200), dp(84)).apply { marginStart = dp(8); marginEnd = dp(8) }
        buttons += this
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
