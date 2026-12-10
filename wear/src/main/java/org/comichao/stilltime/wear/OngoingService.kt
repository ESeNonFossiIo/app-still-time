package org.comichao.stilltime.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

private const val STATE_PATH = "/stilltime/state"
private const val CHANNEL = "ongoing"
private const val NOTIFICATION_ID = 1

/**
 * Wear quality guideline "ongoing activity": while a focus or break runs, the watch face shows an indicator and
 * recent apps shows a launcher chip. Both come from an ongoing notification, which this keeps in step with
 * the state the phone sends (the phone owns the timer), whether or not the watch app is open.
 */
class OngoingService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        for (e in events) {
            if (e.dataItem.uri.path != STATE_PATH) continue
            if (e.type == DataEvent.TYPE_CHANGED) {
                updateOngoing(this, DataMapItem.fromDataItem(e.dataItem).dataMap)
            } else {
                cancelOngoing(this)
            }
        }
    }
}

internal fun cancelOngoing(c: Context) {
    c.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
}

/** Shows the ongoing activity while the phone reports a running focus or break; removes it otherwise. */
internal fun updateOngoing(c: Context, state: DataMap) {
    val phase = state.getString("phase", "IDLE")
    val endAt = state.getLong("endAt")
    if ((phase != "FOCUS" && phase != "BREAK") || endAt <= System.currentTimeMillis()) {
        cancelOngoing(c)
        return
    }
    val nm = c.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CHANNEL, "Running timer", NotificationManager.IMPORTANCE_LOW))

    val step = state.getInt("routineStep", 0)
    val steps = state.getInt("routineSteps", 0)
    val suffix = if (steps > 0) " $step/$steps" else ""
    val label = (if (phase == "BREAK") "Break" else state.getString("category", "").ifEmpty { "Focus" }) + suffix

    val open = PendingIntent.getActivity(
        c, 0,
        Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val builder = NotificationCompat.Builder(c, CHANNEL)
        .setSmallIcon(R.drawable.ic_ongoing)
        .setContentTitle(label)
        .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setWhen(endAt)
        .setTimeoutAfter(endAt - System.currentTimeMillis())
        .setContentIntent(open)

    val status = Status.Builder()
        .addTemplate("#label# #time#")
        .addPart("label", Status.TextPart(label))
        .addPart("time", Status.TimerPart(endAt))
        .build()
    OngoingActivity.Builder(c, NOTIFICATION_ID, builder)
        .setStaticIcon(R.drawable.ic_ongoing)
        .setTouchIntent(open)
        .setStatus(status)
        .build()
        .apply(c)

    nm.notify(NOTIFICATION_ID, builder.build())
}
