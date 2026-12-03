package org.comichao.stilltime

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews

/**
 * Home-screen widget: what the timer is doing (a live countdown during focus and breaks), one button, and today's
 * finished sessions. Start goes through the app, so full-screen focus and screen pinning work as when started there.
 * A focus session can't be given up from the widget: that stays a deliberate step in the app.
 */
class StillTimeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DONE) {
            if (Timer.phase(context) == Phase.DONE) Timer.stop(context)   // redraws the widget through Timer.set
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        /** Opens the app and starts a focus session (or the chosen routine), as the big circle does. */
        const val ACTION_START = "org.comichao.stilltime.START"
        private const val ACTION_DONE = "org.comichao.stilltime.WIDGET_DONE"

        /** Redraw every widget. Reads the session history off the main thread. */
        fun update(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, StillTimeWidget::class.java))
            if (ids.isEmpty()) return
            Thread { runCatching { manager.updateAppWidget(ids, views(app)) } }.start()
        }

        private fun app(c: Context, action: String? = null, code: Int) = PendingIntent.getActivity(
            c, code,
            Intent(c, MainActivity::class.java).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun views(c: Context): RemoteViews {
            val v = RemoteViews(c.packageName, R.layout.widget)
            val phase = Timer.phase(c)
            val routine = Timer.selectedRoutine(c)?.takeIf { Timer.useRoutine(c) }
            v.setOnClickPendingIntent(R.id.root, app(c, code = 0))
            v.setTextViewText(R.id.phase, if (phase == Phase.IDLE && routine != null) "Ready · ${routine.name}" else phaseLabel(c, phase))

            // The time: a countdown the launcher runs on its own during focus and breaks, else a still text.
            val running = phase == Phase.FOCUS || phase == Phase.BREAK
            v.setViewVisibility(R.id.chrono, if (running) View.VISIBLE else View.GONE)
            v.setViewVisibility(R.id.clock, if (running) View.GONE else View.VISIBLE)
            if (running) {
                val left = (Timer.endAt(c) - System.currentTimeMillis()).coerceAtLeast(0)
                v.setChronometer(R.id.chrono, SystemClock.elapsedRealtime() + left, null, true)
                v.setChronometerCountDown(R.id.chrono, true)
            } else {
                val minutes = routine?.expanded?.firstOrNull()?.minutes ?: Timer.minutes(c)
                v.setTextViewText(R.id.clock, if (phase == Phase.DONE) "Done" else "%02d:00".format(minutes))
            }

            // The button: start, close a finished session, or just open the app while the timer runs.
            when (phase) {
                Phase.IDLE -> {
                    v.setTextViewText(R.id.button, if (routine != null) "Start routine" else "Start focus")
                    v.setOnClickPendingIntent(R.id.button, app(c, ACTION_START, 1))
                }
                Phase.DONE -> {
                    v.setTextViewText(R.id.button, "Done")
                    v.setOnClickPendingIntent(R.id.button, PendingIntent.getBroadcast(
                        c, 2, Intent(c, StillTimeWidget::class.java).setAction(ACTION_DONE),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ))
                }
                else -> {
                    v.setTextViewText(R.id.button, "Open")
                    v.setOnClickPendingIntent(R.id.button, app(c, code = 0))
                }
            }

            val stats = runCatching { History.stats(c) }.getOrNull()
            v.setTextViewText(R.id.stats, when {
                stats == null || stats.today == 0 -> "No sessions yet today"
                else -> "Today: ${stats.today} ${if (stats.today == 1) "session" else "sessions"}" +
                    if (stats.streak > 1) " · ${stats.streak}-day streak" else ""
            })
            return v
        }
    }
}
