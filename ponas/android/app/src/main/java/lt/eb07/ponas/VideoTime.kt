package lt.eb07.ponas

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * How long the child may still watch videos (owner 2026-12-23: 25 min a session, 1 hour a day; the
 * parent can add time or switch to unlimited with the PIN). Pure rules, no Android: tested in
 * VideoTimeTest. All amounts are seconds, [now] is wall-clock milliseconds.
 *
 * A session ends after [sessionMax]; the next one starts once nothing was watched for [breakLen].
 */
data class VideoTime(
    val sessionMax: Int = 25 * 60,
    val dayMax: Int = 60 * 60,
    val breakLen: Int = 30 * 60,
    val day: String = "",
    /** Watched of the day's allowance, and of this session. */
    val dayUsed: Int = 0,
    val sessionUsed: Int = 0,
    /** Extra time from the parent, used after the normal allowance. */
    val extra: Int = 0,
    /** Everything watched today, extra and unlimited time included. */
    val total: Int = 0,
    val lastAt: Long = 0,
    /** Until the end of [day]. */
    val unlimited: Boolean = false,
) {
    /** The state as of now: a new day resets the day, a long enough break resets the session. */
    fun at(now: Long): VideoTime {
        var s = this
        val today = dayOf(now)
        if (s.day != today) s = s.copy(day = today, dayUsed = 0, extra = 0, total = 0, unlimited = false)
        // a clock that was set back must not lock the tablet for hours
        if (s.lastAt > now) s = s.copy(lastAt = now)
        if (s.sessionUsed > 0 && now - s.lastAt >= s.breakLen * 1000L) s = s.copy(sessionUsed = 0)
        return s
    }

    val sessionLeft: Int get() = maxOf(0, minOf(sessionMax - sessionUsed, dayMax - dayUsed))
    val dayLeft: Int get() = maxOf(0, dayMax - dayUsed)
    val left: Int get() = sessionLeft + extra
    val out: Boolean get() = !unlimited && left <= 0

    fun watched(seconds: Int, now: Long): VideoTime {
        val s = at(now)
        if (seconds <= 0) return s
        val next = s.copy(total = s.total + seconds, lastAt = now)
        if (s.unlimited) return next
        val normal = minOf(seconds, s.sessionLeft)
        return next.copy(
            dayUsed = s.dayUsed + normal,
            sessionUsed = s.sessionUsed + normal,
            extra = maxOf(0, s.extra - (seconds - normal)),
        )
    }

    fun addExtra(seconds: Int, now: Long): VideoTime = at(now).let { it.copy(extra = it.extra + seconds) }
    fun setUnlimited(on: Boolean, now: Long): VideoTime = at(now).copy(unlimited = on)

    /** Parent: enough for now. The next session starts after the usual break. */
    fun endSession(now: Long): VideoTime =
        at(now).copy(sessionUsed = maxOf(1, sessionMax), extra = 0, unlimited = false, lastAt = now)

    /** When the next session starts by itself, or null when today's time is used up. */
    fun nextAt(): Long? = if (dayLeft > 0) lastAt + breakLen * 1000L else null

    companion object {
        fun dayOf(now: Long): String {
            val c = Calendar.getInstance().apply { timeInMillis = now }
            return "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}-${c.get(Calendar.DAY_OF_MONTH)}"
        }
    }
}

/**
 * Keeps [VideoTime] in a file, not in SharedPreferences: the home screen and the player run in
 * different processes, and each must see what the other wrote. Only the one in front writes.
 */
object VideoStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "video-time.json")

    fun load(ctx: Context): VideoTime {
        val now = System.currentTimeMillis()
        val d = VideoTime()
        val o = try { JSONObject(file(ctx).readText()) } catch (_: Exception) { return d.at(now) }
        return VideoTime(
            sessionMax = o.optInt("sessionMax", d.sessionMax), dayMax = o.optInt("dayMax", d.dayMax),
            breakLen = o.optInt("breakLen", d.breakLen), day = o.optString("day"),
            dayUsed = o.optInt("dayUsed"), sessionUsed = o.optInt("sessionUsed"), extra = o.optInt("extra"),
            total = o.optInt("total"), lastAt = o.optLong("lastAt"), unlimited = o.optBoolean("unlimited"),
        ).at(now)
    }

    fun save(ctx: Context, s: VideoTime) {
        val o = JSONObject()
            .put("sessionMax", s.sessionMax).put("dayMax", s.dayMax).put("breakLen", s.breakLen).put("day", s.day)
            .put("dayUsed", s.dayUsed).put("sessionUsed", s.sessionUsed).put("extra", s.extra)
            .put("total", s.total).put("lastAt", s.lastAt).put("unlimited", s.unlimited)
        val tmp = File(ctx.filesDir, "video-time.json.tmp")
        try {
            tmp.writeText(o.toString())
            if (!tmp.renameTo(file(ctx))) Log.w("PonasVideo", "could not save the video time")
        } catch (e: Exception) {
            Log.w("PonasVideo", "could not save the video time", e)
        }
    }
}
