package org.comichao.stilltime.wear

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.delay
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

private const val STATE = "/stilltime/state"
private const val START = "/stilltime/start"
private const val STOP = "/stilltime/stop"
private const val SYNC = "/stilltime/sync"
private const val PHONE_CAPABILITY = "stilltime_phone"

/** " 2/8" while a routine runs, else nothing. */
private fun stepOf(s: TimerState) = if (s.routineSteps > 0) " ${s.routineStep}/${s.routineSteps}" else ""

/** What the phone last told us. The phone owns the timer. */
internal data class TimerState(
    val phase: String,
    val endAt: Long,
    val totalMs: Long,
    val category: String,
    val minutes: Int,
    /** A routine is running: this is step [routineStep] of [routineSteps] (both 0 when none is). */
    val routineStep: Int = 0,
    val routineSteps: Int = 0,
)

private fun DataMap.toState() = TimerState(
    phase = getString("phase", "IDLE"),
    endAt = getLong("endAt"),
    totalMs = getLong("totalMs"),
    category = getString("category", ""),
    minutes = getInt("minutes", 25),
    routineStep = getInt("routineStep", 0),
    routineSteps = getInt("routineSteps", 0),
)

class MainActivity : ComponentActivity() {
    private var ambient by mutableStateOf(false)
    private var tick by mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Supporting ambient mode is what keeps the app on screen (dimmed) instead of
        // being sent back to the watch face a few seconds after the wrist is lowered.
        lifecycle.addObserver(AmbientLifecycleObserver(this, mainExecutor, object : AmbientLifecycleObserver.AmbientLifecycleCallback {
            override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) { ambient = true }
            override fun onExitAmbient() { ambient = false }
            override fun onUpdateAmbient() { tick = System.currentTimeMillis() }
        }))
        // Android 13+: the ongoing-activity notification needs this permission. Ask once, on first open.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { MaterialTheme { Watch(ambient, tick) } }
    }
}

private fun send(c: Context, nodeIds: Set<String>, path: String) {
    nodeIds.forEach { Wearable.getMessageClient(c).sendMessage(it, path, ByteArray(0)) }
}

@Composable
private fun Watch(ambient: Boolean, tick: Long) {
    val c = LocalContext.current
    var state by remember { mutableStateOf<TimerState?>(null) }
    var phoneNodes by remember { mutableStateOf<Set<String>>(emptySet()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val connected = phoneNodes.isNotEmpty()
    // The watch runs its own timer when no phone is reachable, or until a session started here is dismissed.
    var local by remember { mutableStateOf(LocalTimer.state(c)) }
    val standalone = local != null || !connected

    DisposableEffect(Unit) {
        val data = Wearable.getDataClient(c)
        val dataListener = DataClient.OnDataChangedListener { events ->
            events.forEach { e ->
                if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == STATE) {
                    state = DataMapItem.fromDataItem(e.dataItem).dataMap.toState()
                        .also { LocalTimer.remember(c, it.minutes, it.category) }
                }
            }
        }
        data.addListener(dataListener)
        // Show the last state we have, even before the phone answers.
        data.getDataItems("wear://*$STATE".toUri()).addOnSuccessListener { items ->
            items.forEach {
                state = DataMapItem.fromDataItem(it).dataMap.toState()
                    .also { st -> LocalTimer.remember(c, st.minutes, st.category) }
            }
            items.release()
        }

        // Is the phone app installed and reachable right now?
        val capabilities = Wearable.getCapabilityClient(c)
        fun refresh() {
            capabilities.getCapability(PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { info -> phoneNodes = info.nodes.map { it.id }.toSet() }
                .addOnFailureListener { phoneNodes = emptySet() }
        }
        val capabilityListener = CapabilityClient.OnCapabilityChangedListener { refresh() }
        capabilities.addListener(capabilityListener, PHONE_CAPABILITY)
        refresh()

        onDispose {
            data.removeListener(dataListener)
            capabilities.removeListener(capabilityListener)
        }
    }
    // Every time the phone (re)appears, ask it for fresh state.
    LaunchedEffect(phoneNodes) { if (connected) send(c, phoneNodes, SYNC) }
    // Ambient updates arrive about once a minute while the loop below is throttled.
    LaunchedEffect(tick) {
        now = System.currentTimeMillis()
        if (LocalTimer.settle(c, now)) local = LocalTimer.state(c)
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            if (LocalTimer.settle(c, now)) local = LocalTimer.state(c)
            delay(500)
        }
    }

    val s = when {
        local != null -> local
        !connected -> LocalTimer.idle(c)
        else -> state
    }
    val phase = s?.phase ?: "IDLE"
    val done = phase == "DONE"
    val running = phase == "FOCUS" || phase == "BREAK"
    // Without Always-on display the screen would time out and drop back to the watch face,
    // so hold it on while the app is open.
    DisposableEffect(Unit) {
        val window = (c as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // DONE counts up from the moment the focus ended; the others count down.
    val ms = when {
        s == null -> 0L
        done -> (now - s.endAt).coerceAtLeast(0)
        running -> (s.endAt - now).coerceAtLeast(0)
        else -> s.minutes * 60_000L
    }
    val secs = if (done) ms / 1000 else (ms + 999) / 1000
    val clock = (if (done) "+" else "") + "%02d:%02d".format(secs / 60, secs % 60)
    val progress = when {
        done -> 1f
        running && s!!.totalMs > 0 -> (1f - ms.toFloat() / s.totalMs).coerceIn(0f, 1f)
        else -> 0f
    }
    // A finished focus session inverts the palette until you tap.
    // Ambient stays black with dim content, to save power and avoid burn-in.
    val bg = if (done && !ambient) Color.White else Color.Black
    val fg = when {
        ambient -> Color(0xFFBBBBBB)
        done -> Color.Black
        else -> Color.White
    }

    Box(Modifier.fillMaxSize().background(bg), contentAlignment = Alignment.Center) {
        // The ring runs around the whole bezel.
        BezelRing(progress, dim = false, ringColor = fg, trackColor = if (ambient) Color(0xFF222222) else if (done) Color(0xFFDDDDDD) else MaterialTheme.colors.surface)

        Column(
            Modifier.width(120.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when {
                s == null -> Text("Syncing…", color = fg, style = MaterialTheme.typography.caption1, textAlign = TextAlign.Center)
                else -> {
                    Text(
                        when {
                            phase == "BREAK" -> "Break" + stepOf(s)
                            phase == "DONE" -> "Done · " + s.category.ifEmpty { "focus" }
                            phase == "FOCUS" -> s.category.ifEmpty { "Focus" } + stepOf(s)
                            else -> s.category.ifEmpty { "Ready" }
                        },
                        style = MaterialTheme.typography.caption1,
                        color = fg,
                        maxLines = 1,
                    )
                    Text(
                        clock,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Light,
                        color = fg,
                    )
                    if (!ambient) Chip(
                        onClick = {
                            if (standalone) {
                                if (phase == "IDLE") LocalTimer.start(c) else LocalTimer.stop(c)
                                local = LocalTimer.state(c)
                            } else {
                                send(c, phoneNodes, when (phase) { "IDLE" -> START; else -> STOP })
                            }
                        },
                        label = {
                            Text(
                                when (phase) { "IDLE" -> "Start"; "FOCUS" -> "Give up"; "DONE" -> "Done"; else -> "Skip" },
                                Modifier.fillMaxSize(),
                                textAlign = TextAlign.Center,
                            )
                        },
                        colors = when (phase) {
                            "IDLE" -> ChipDefaults.primaryChipColors()
                            "DONE" -> ChipDefaults.chipColors(backgroundColor = Color.Black, contentColor = Color.White)
                            else -> ChipDefaults.secondaryChipColors()
                        },
                        modifier = Modifier.height(36.dp).width(104.dp).padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/** A ring hugging the edge of the round display; it fills as the phase progresses. */
@Composable
private fun BezelRing(progress: Float, dim: Boolean, ringColor: Color, trackColor: Color) {
    val track = trackColor
    val bar = ringColor.copy(alpha = if (dim) 0.4f else 1f)
    Canvas(Modifier.fillMaxSize()) {
        val w = 9.dp.toPx()
        val topLeft = Offset(w / 2, w / 2)
        val arc = Size(size.width - w, size.height - w)
        drawArc(track, 0f, 360f, false, topLeft, arc, style = Stroke(w))
        drawArc(bar, -90f, 360f * progress, false, topLeft, arc, style = Stroke(w, cap = StrokeCap.Round))
    }
}
