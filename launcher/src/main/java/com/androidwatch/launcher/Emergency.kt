package com.androidwatch.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.telephony.SmsManager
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
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Emergency actions from the watch face, each after a 3-second countdown
 * (tap to cancel), using the watch's own SIM:
 *  - CALL: tap 5 times quickly → call your phone.
 *  - TEXT: tap, hold, tap, hold, tap → text your emergency contact your location.
 */
object Emergency {
    enum class Action { CALL, TEXT }

    const val TAPS = 5
    const val WINDOW_MS = 3_000L
    const val COUNTDOWN_S = 3

    /** Which action is counting down (null = idle) and seconds left. */
    val action = mutableStateOf<Action?>(null)
    val countdown = mutableStateOf<Int?>(null)

    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun number(c: Context): String? = prefs(c).getString("sos_number", null)?.takeIf { it.isNotBlank() }
    fun setNumber(c: Context, n: String?) = prefs(c).edit().putString("sos_number", n?.trim()).apply()
    fun textNumber(c: Context): String? = prefs(c).getString("sos_text_number", null)?.takeIf { it.isNotBlank() }
    fun setTextNumber(c: Context, n: String?) = prefs(c).edit().putString("sos_text_number", n?.trim()).apply()
    fun textMessage(c: Context): String = prefs(c).getString("sos_text_message", null)?.takeIf { it.isNotBlank() } ?: "I need help."
    fun setTextMessage(c: Context, m: String?) = prefs(c).edit().putString("sos_text_message", m?.trim()).apply()

    fun trigger(context: Context, what: Action) {
        if (countdown.value != null) return
        val missing = when (what) {
            Action.CALL -> if (number(context) == null) "🆘 Emergency call" else null
            Action.TEXT -> if (textNumber(context) == null) "📍 Emergency text" else null
        }
        if (missing != null) {
            Toast.makeText(context, "Set it up first: app list → $missing", Toast.LENGTH_LONG).show()
            return
        }
        action.value = what
        countdown.value = COUNTDOWN_S
    }

    fun cancel() {
        countdown.value = null
        action.value = null
    }

    fun buzz(context: Context, ms: Long = 250) {
        val v = context.getSystemService(Vibrator::class.java) ?: return
        v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun simProblem(context: Context): String? {
        val tm = context.getSystemService(TelephonyManager::class.java)
        return if (tm?.simState != TelephonyManager.SIM_STATE_READY) {
            "No working SIM in the watch, so it can't call or text. Insert a SIM with service."
        } else null
    }

    /** Places the call. Returns a problem to show, or null if the call was started. */
    fun call(context: Context): String? {
        val number = number(context) ?: return "No emergency number set"
        simProblem(context)?.let { return it }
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

    /** Gets a location (accurate if possible, up to 20 s), then texts it. Returns a result line to show. */
    suspend fun sendText(context: Context, onStatus: (String) -> Unit): String {
        val number = textNumber(context) ?: return "No emergency contact set"
        simProblem(context)?.let { return it }
        val canSend = context.hasPermission(Manifest.permission.SEND_SMS)
        onStatus("Finding your location…")
        val loc = locate(context)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(loc?.time ?: System.currentTimeMillis()))
        val address = loc?.let {
            onStatus("Looking up the address…")
            streetAddress(context, it)
        }
        val where = if (loc != null) {
            val map = String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", loc.latitude, loc.longitude)
            (if (address != null) "near $address. Map: " else "") + map + " (±${loc.accuracy.toInt()} m, $time)"
        } else {
            "unknown (no GPS fix)"
        }
        val body = "🆘 EMERGENCY from my watch: ${textMessage(context)} My location: $where"
        if (!canSend) {
            // SMS permission is a "restricted setting" for sideloaded apps (Android 13+). Without it,
            // open the messaging app with everything filled in; one tap on Send finishes it.
            return try {
                context.startActivity(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
                        .putExtra("sms_body", body)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                "Message ready: tap Send. (Allow SMS for Watch Face to send automatically.)"
            } catch (e: Exception) {
                "Couldn't open messaging: ${e.message}"
            }
        }
        onStatus("Sending text…")
        return try {
            val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
            sms.sendMultipartTextMessage(number, null, sms.divideMessage(body), null, null)
            if (loc != null) "Text sent to $number with your location ✓" else "Text sent to $number, but no location was available"
        } catch (e: Exception) {
            "Couldn't send the text: ${e.message}"
        }
    }

    /**
     * Street address for [loc] (e.g. "123 Main St, Springfield"), within ~8 s, or null.
     * Tries the watch's built-in address lookup, then OpenStreetMap. Approximate: it's
     * the nearest known address to the GPS fix, so the map link is sent as well.
     */
    private suspend fun streetAddress(context: Context, loc: Location): String? =
        withTimeoutOrNull(8_000) {
            withContext(Dispatchers.IO) {
                deviceGeocode(context, loc) ?: osmGeocode(loc)
            }
        }

    private fun deviceGeocode(context: Context, loc: Location): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        @Suppress("DEPRECATION") // The callback version needs API 33; this runs off the main thread.
        val a = Geocoder(context, Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)
            ?.firstOrNull() ?: return null
        val street = listOfNotNull(a.subThoroughfare, a.thoroughfare).joinToString(" ").ifBlank { null }
        listOfNotNull(street ?: a.featureName, a.locality, a.adminArea)
            .distinct().joinToString(", ").ifBlank { a.getAddressLine(0) }
    }.getOrNull()

    private fun osmGeocode(loc: Location): String? = runCatching {
        val url = String.format(
            Locale.US,
            "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&lat=%.6f&lon=%.6f",
            loc.latitude, loc.longitude,
        )
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.setRequestProperty("User-Agent", "AndroidWatch-WatchFace")
        conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
        try {
            val a = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONObject("address")
                ?: return null
            fun f(vararg keys: String) = keys.firstNotNullOfOrNull { k -> a.optString(k).takeIf { it.isNotBlank() } }
            val street = listOfNotNull(f("house_number"), f("road", "pedestrian", "footway")).joinToString(" ").ifBlank { null }
            listOfNotNull(street, f("city", "town", "village", "suburb"), f("state"))
                .joinToString(", ").ifBlank { null }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** Best location within ~20 s: a fresh accurate fix, else the most recent known one. */
    @SuppressLint("MissingPermission")
    private suspend fun locate(context: Context): Location? {
        if (!context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) return null
        val fresh = suspendCancellableCoroutine<Location?> { cont ->
            val main = Handler(Looper.getMainLooper())
            var done = false
            fun finish(l: Location?) { if (!done) { done = true; cont.resume(l) } }
            main.postDelayed({ finish(null) }, 20_000)
            try {
                LocationServices.getFusedLocationProviderClient(context)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .addOnSuccessListener { finish(it) }
                    .addOnFailureListener { finish(null) }
            } catch (_: Exception) {
                finish(null)
            }
        }
        if (fresh != null) return fresh
        val lm = context.getSystemService(LocationManager::class.java)
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
    }
}

/**
 * Decides, from each finished touch, whether an emergency gesture is complete.
 * Separate from Compose so it can be unit-tested.
 *  - 5 quick taps within 3 s → CALL
 *  - tap, hold, tap, hold, tap (gaps under 1.5 s) → TEXT
 */
class EmergencyGestureDetector {
    private val quickTaps = ArrayDeque<Long>()
    private val pattern = ArrayList<Char>()  // 'S' short, 'L' long
    private var lastUp = 0L

    /** One touch: finger down at [down], up at [up], [moved] if it was a swipe. */
    fun onTouch(down: Long, up: Long, moved: Boolean): Emergency.Action? {
        val duration = up - down
        val kind = when {
            moved -> null
            duration < 350 -> 'S'
            duration in 600..2500 -> 'L'
            else -> null
        }
        // Pattern: start over after a pause, or after anything that isn't a clean tap/hold.
        if (kind == null || (pattern.isNotEmpty() && down - lastUp > 1_500)) pattern.clear()
        if (kind != null) pattern += kind
        lastUp = up
        if (pattern.size >= 5 && pattern.takeLast(5) == listOf('S', 'L', 'S', 'L', 'S')) {
            pattern.clear(); quickTaps.clear()
            return Emergency.Action.TEXT
        }
        if (kind == 'S') {
            quickTaps.addLast(up)
            while (quickTaps.isNotEmpty() && up - quickTaps.first() > Emergency.WINDOW_MS) quickTaps.removeFirst()
            if (quickTaps.size >= Emergency.TAPS) {
                quickTaps.clear(); pattern.clear()
                return Emergency.Action.CALL
            }
        } else {
            quickTaps.clear()
        }
        return null
    }
}

/**
 * Watches touches on the face without blocking them (badges still work) and
 * feeds them to [EmergencyGestureDetector]. A hold gives a small buzz at 0.6 s.
 */
fun Modifier.emergencyGestures(onHold: () -> Unit, onCall: () -> Unit, onText: () -> Unit): Modifier = pointerInput(Unit) {
    val detector = EmergencyGestureDetector()
    awaitPointerEventScope {
        while (true) {
            val down = awaitPointerEvent(PointerEventPass.Initial)
            if (down.type != PointerEventType.Press) continue
            val start = down.changes.firstOrNull() ?: continue
            val t0 = start.uptimeMillis
            val p0 = start.position
            var held = false
            var moved = false
            var upAt: Long
            while (true) {
                val ev = if (held) awaitPointerEvent(PointerEventPass.Initial)
                else withTimeoutOrNull(600) { awaitPointerEvent(PointerEventPass.Initial) }
                if (ev == null) { held = true; if (!moved) onHold(); continue }
                val c = ev.changes.firstOrNull() ?: continue
                if ((c.position - p0).getDistance() > 30f) moved = true
                if (ev.type == PointerEventType.Release) { upAt = c.uptimeMillis; break }
            }
            when (detector.onTouch(t0, upAt, moved)) {
                Emergency.Action.CALL -> onCall()
                Emergency.Action.TEXT -> onText()
                null -> {}
            }
        }
    }
}

/** Full-screen red countdown; tap anywhere to cancel. Then calls or texts. */
@Composable
fun EmergencyOverlay() {
    val context = LocalContext.current
    val left = Emergency.countdown.value ?: return
    val what = Emergency.action.value ?: Emergency.Action.CALL
    var status by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        status = null; result = null
        var n = Emergency.COUNTDOWN_S
        while (n > 0 && Emergency.countdown.value != null) {
            Emergency.buzz(context)
            delay(1000)
            n--
            if (Emergency.countdown.value != null) Emergency.countdown.value = n
        }
        if (Emergency.countdown.value == null) return@LaunchedEffect // cancelled
        Emergency.buzz(context, 600)
        when (what) {
            Emergency.Action.CALL -> {
                val problem = Emergency.call(context)
                if (problem == null) { Emergency.cancel(); return@LaunchedEffect }
                result = problem
            }
            Emergency.Action.TEXT -> result = Emergency.sendText(context) { status = it }
        }
        delay(6000)
        Emergency.cancel()
    }
    val busy = left == 0 && result == null
    Box(
        Modifier.fillMaxSize().background(Color(0xF0B71C1C)).clickable(enabled = left > 0 || result != null) { Emergency.cancel() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 44.dp),
        ) {
            val msg = result
            when {
                msg != null -> {
                    Text(if (msg.endsWith("✓")) "✅" else "🆘", fontSize = 34.sp)
                    Text(msg, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                }
                busy -> {
                    Text(if (what == Emergency.Action.TEXT) "📍 Emergency text" else "🆘 Calling", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(status ?: "…", color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                }
                else -> {
                    val target = if (what == Emergency.Action.TEXT) Emergency.textNumber(context) else Emergency.number(context)
                    Text(
                        if (what == Emergency.Action.TEXT) "📍 Texting your location to" else "🆘 Calling",
                        color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                    Text(target.orEmpty(), color = Color.White, fontSize = 15.sp)
                    Text("$left", color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Light)
                    Text("Tap anywhere to cancel", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

/** Set (or clear) the number the 5-tap emergency call dials. */
@Composable
fun EmergencyNumberDialog(onDone: () -> Unit, askPermissions: () -> Unit) {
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
                    label = { Text("Your phone's number") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Emergency.setNumber(context, text.ifBlank { null })
                if (text.isNotBlank()) askPermissions()
                onDone()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/** Set (or clear) the emergency text contact and message. */
@Composable
fun EmergencyTextDialog(onDone: () -> Unit, askPermissions: () -> Unit) {
    val context = LocalContext.current
    var number by remember { mutableStateOf(Emergency.textNumber(context).orEmpty()) }
    var message by remember { mutableStateOf(Emergency.textMessage(context)) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("📍 Emergency text", fontSize = 16.sp) },
        text = {
            Column {
                Text(
                    "On the watch face: tap, hold, tap, hold, tap. After a ${Emergency.COUNTDOWN_S}-second countdown " +
                        "the watch texts this contact your message, the street address nearest to you and a map link.",
                    fontSize = 12.sp, lineHeight = 15.sp,
                )
                OutlinedTextField(
                    value = number, onValueChange = { number = it },
                    label = { Text("Emergency contact's number") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = message, onValueChange = { message = it },
                    label = { Text("Message") }, maxLines = 2,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Emergency.setTextNumber(context, number.ifBlank { null })
                Emergency.setTextMessage(context, message)
                if (number.isNotBlank()) askPermissions()
                onDone()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}
