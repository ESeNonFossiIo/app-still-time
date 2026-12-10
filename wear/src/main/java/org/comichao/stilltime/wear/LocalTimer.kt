package org.comichao.stilltime.wear

import android.content.Context
import androidx.core.content.edit
import com.google.android.gms.wearable.DataMap

/**
 * A focus timer that lives on the watch, used when no phone is reachable (and until a session that was
 * started here ends). With a phone around, the phone owns the timer and this stays idle.
 * Sessions run here are not logged on the phone.
 */
internal object LocalTimer {
    private fun p(c: Context) = c.getSharedPreferences("local_timer", Context.MODE_PRIVATE)

    /** The phone's last selected length and category, so a standalone session matches the phone's settings. */
    fun remember(c: Context, minutes: Int, category: String) =
        p(c).edit { putInt("minutes", minutes); putString("category", category) }

    private fun minutes(c: Context) = p(c).getInt("minutes", 25)
    private fun category(c: Context) = p(c).getString("category", "")!!

    /** The running or finished local session, or null when there is none. */
    fun state(c: Context): TimerState? {
        val phase = p(c).getString("phase", "IDLE")!!
        if (phase == "IDLE") return null
        return TimerState(phase, p(c).getLong("endAt", 0), p(c).getLong("totalMs", 0), p(c).getString("curCategory", "")!!, minutes(c))
    }

    /** What to show when the phone is away and nothing runs here. */
    fun idle(c: Context) = TimerState("IDLE", 0, 0, category(c), minutes(c))

    fun start(c: Context) {
        val ms = minutes(c) * 60_000L
        val end = System.currentTimeMillis() + ms
        p(c).edit { putString("phase", "FOCUS"); putLong("endAt", end); putLong("totalMs", ms); putString("curCategory", category(c)) }
        updateOngoing(c, DataMap().apply {
            putString("phase", "FOCUS"); putLong("endAt", end); putString("category", category(c))
        })
    }

    fun stop(c: Context) {
        p(c).edit { putString("phase", "IDLE"); putLong("endAt", 0) }
        cancelOngoing(c)
    }

    /** Moves a finished focus to DONE. Returns true when the state changed. */
    fun settle(c: Context, now: Long): Boolean {
        if (p(c).getString("phase", "IDLE") != "FOCUS" || now < p(c).getLong("endAt", 0)) return false
        p(c).edit { putString("phase", "DONE") }
        cancelOngoing(c)
        return true
    }
}
