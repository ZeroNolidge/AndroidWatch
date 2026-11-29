package com.androidwatch.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.telephony.TelephonyManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Emergency call: tap the watch face 5 times quickly → 3-second countdown
 * (tap to cancel) → the watch's own SIM calls the saved number (your phone).
 */
object Emergency {
    const val TAPS = 5
    const val WINDOW_MS = 3_000L
    const val COUNTDOWN_S = 3

    /** Seconds left in the countdown, or null when idle. */
    val countdown = mutableStateOf<Int?>(null)

    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun number(c: Context): String? = prefs(c).getString("sos_number", null)?.takeIf { it.isNotBlank() }
    fun setNumber(c: Context, n: String?) = prefs(c).edit().putString("sos_number", n?.trim()).apply()

    fun trigger(context: Context) {
        if (countdown.value != null) return
        if (number(context) == null) {
            Toast.makeText(context, "Set the emergency number first: app list → 🆘 Emergency call", Toast.LENGTH_LONG).show()
            return
        }
        countdown.value = COUNTDOWN_S
    }

    fun cancel() { countdown.value = null }

    fun buzz(context: Context, long: Boolean = false) {
        val v = context.getSystemService(Vibrator::class.java) ?: return
        v.vibrate(VibrationEffect.createOneShot(if (long) 600 else 250, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** Places the call. Returns a problem to show, or null if the call was started. */
    fun call(context: Context): String? {
        val number = number(context) ?: return "No emergency number set"
        val tm = context.getSystemService(TelephonyManager::class.java)
        if (tm?.simState != TelephonyManager.SIM_STATE_READY) {
            return "No working SIM in the watch, so it can't call. Insert a SIM with service."
        }
        val uri = Uri.parse("tel:" + Uri.encode(number))
        return try {
            if (context.hasPermission(Manifest.permission.CALL_PHONE)) {
                context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                // Without the permission Android only lets us open the dialer with the number filled in.
                context.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            null
        } catch (e: Exception) {
            "Couldn't start the call: ${e.message}"
        }
    }
}

/**
 * Counts quick taps anywhere on the face without blocking them (badges still
 * work). Swipes and long presses don't count.
 */
fun Modifier.emergencyTaps(onTrigger: () -> Unit): Modifier = pointerInput(Unit) {
    val taps = ArrayDeque<Long>()
    awaitPointerEventScope {
        var downAt = 0L
        var downX = 0f
        var downY = 0f
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val ch = e.changes.firstOrNull() ?: continue
            when (e.type) {
                PointerEventType.Press -> { downAt = ch.uptimeMillis; downX = ch.position.x; downY = ch.position.y }
                PointerEventType.Release -> {
                    val quick = ch.uptimeMillis - downAt < 350
                    val still = abs(ch.position.x - downX) < 30 && abs(ch.position.y - downY) < 30
                    if (quick && still) {
                        val now = ch.uptimeMillis
                        taps.addLast(now)
                        while (taps.isNotEmpty() && now - taps.first() > Emergency.WINDOW_MS) taps.removeFirst()
                        if (taps.size >= Emergency.TAPS) {
                            taps.clear()
                            onTrigger()
                        }
                    }
                }
            }
        }
    }
}

/** Full-screen red countdown; tap anywhere to cancel. Calls when it reaches zero. */
@Composable
fun EmergencyOverlay() {
    val context = LocalContext.current
    val left = Emergency.countdown.value ?: return
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        problem = null
        var n = Emergency.COUNTDOWN_S
        while (n > 0 && Emergency.countdown.value != null) {
            Emergency.buzz(context)
            delay(1000)
            n--
            if (Emergency.countdown.value != null) Emergency.countdown.value = n
        }
        if (Emergency.countdown.value == null) return@LaunchedEffect // cancelled
        Emergency.buzz(context, long = true)
        problem = Emergency.call(context)
        if (problem == null) Emergency.cancel() else { delay(6000); Emergency.cancel() }
    }
    Box(
        Modifier.fillMaxSize().background(Color(0xF0B71C1C)).clickable { Emergency.cancel() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val msg = problem
            if (msg != null) {
                Text("🆘", fontSize = 34.sp)
                Text(msg, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 40.dp))
            } else {
                Text("🆘 Calling", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(Emergency.number(context).orEmpty(), color = Color.White, fontSize = 15.sp)
                Text(if (left > 0) "$left" else "…", color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Light)
                Text("Tap anywhere to cancel", color = Color.White, fontSize = 13.sp)
            }
        }
    }
}

/** Dialog to set (or clear) the emergency number; asks for call permission so it can dial directly. */
@Composable
fun EmergencyNumberDialog(onDone: () -> Unit, askCallPermission: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(Emergency.number(context).orEmpty()) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("🆘 Emergency call", fontSize = 16.sp) },
        text = {
            Column {
                Text(
                    "Tap the watch face ${Emergency.TAPS} times quickly: after a ${Emergency.COUNTDOWN_S}-second " +
                        "countdown the watch calls this number with its own SIM.",
                    fontSize = 12.sp, lineHeight = 15.sp,
                )
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text("Your phone's number") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Emergency.setNumber(context, text.ifBlank { null })
                if (text.isNotBlank() && !context.hasPermission(Manifest.permission.CALL_PHONE)) askCallPermission()
                onDone()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}
