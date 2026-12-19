package lt.eb07.ponas

import android.content.Context
import org.json.JSONObject

/**
 * Shared store for the sun wallet (owner 2026-12-19). Every game runs on its own origin, so games
 * can't share localStorage; ponas.js reads and writes these keys through window.PonasApp.kvGet/kvSet.
 * The rules (earning, spending, caps) live in ponas.js so they change without a new APK; the app
 * only keeps the values and shows the balance on the home screen.
 *
 * Keys used by ponas.js: wallet {suns, day, earned}, cfg, plan, playLeft, open, logq, device.
 */
object Suns {
    private const val PREFS = "suns"
    private val KEY = Regex("^[A-Za-z0-9_:.-]{1,40}$")
    private const val MAX_VALUE = 1_200_000   // the event queue is the biggest (≤ 2000 events)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun get(ctx: Context, key: String): String? =
        if (!KEY.matches(key)) null else prefs(ctx).getString(key, null)

    fun set(ctx: Context, key: String, value: String?) {
        if (!KEY.matches(key)) return
        if (value != null && value.length > MAX_VALUE) return
        prefs(ctx).edit().apply { if (value == null || value == "null") remove(key) else putString(key, value) }.apply()
    }

    private fun wallet(ctx: Context): JSONObject =
        try { JSONObject(get(ctx, "wallet") ?: "") } catch (e: Exception) { JSONObject().put("suns", 3).put("earned", 0) }

    fun balance(ctx: Context): Int = wallet(ctx).optInt("suns", 3)

    /** Parent menu: give or take suns (never below 0). */
    fun add(ctx: Context, n: Int): Int {
        val w = wallet(ctx)
        val v = maxOf(0, w.optInt("suns", 3) + n)
        w.put("suns", v)
        if (!w.has("day")) w.put("day", "")
        set(ctx, "wallet", w.toString())
        return v
    }

    fun enforced(ctx: Context): Boolean =
        try { JSONObject(get(ctx, "cfg") ?: "{}").optBoolean("enforce", true) } catch (e: Exception) { true }

    fun setEnforced(ctx: Context, on: Boolean) {
        val c = try { JSONObject(get(ctx, "cfg") ?: "{}") } catch (e: Exception) { JSONObject() }
        c.put("enforce", on)
        set(ctx, "cfg", c.toString())
    }
}
