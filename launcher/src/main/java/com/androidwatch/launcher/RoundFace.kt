package com.androidwatch.launcher

import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.sin

private val Accent = Color(0xFFFFA726)
private val MutedText = Color(0xFF9E9E9E)
private val RainBlueText = Color(0xFF4FC3F7)
private val HeartRed = Color(0xFFEF4444)
private val BatteryGreen = Color(0xFF4CAF50)
private val AppBlue = Color(0xFF1E88E5)
private val ClaudeOrange = Color(0xFFD97757)

/** Weather kinds and their badge colours. */
enum class Sky(val color: Color) {
    SUN(Color(0xFFFFC107)), CLOUD(Color(0xFF969696)), RAIN(Color(0xFF2196F3)), SNOW(Color(0xFFEBF0F5));

    companion object {
        fun of(h: HourForecast): Sky = when {
            h.isSnow && (h.wet || h.code in 71..86) -> SNOW
            h.code in 51..67 || h.code in 80..82 || h.code in 95..99 || h.precipMm >= 0.2 -> RAIN
            h.code <= 1 -> SUN
            else -> CLOUD
        }
    }
}

/** Hours of each sky over the next 12 hours, in order of first appearance (for the weather badge). */
fun skyParts(forecast: Forecast?, current: Weather?, now: Long = System.currentTimeMillis()): List<Pair<Sky, Int>> {
    val hours = forecast?.hours?.filter { it.time + 3_600_000L > now }?.take(12).orEmpty()
    if (hours.isNotEmpty()) {
        val counts = LinkedHashMap<Sky, Int>()
        hours.forEach { counts[Sky.of(it)] = (counts[Sky.of(it)] ?: 0) + 1 }
        return counts.toList()
    }
    // No forecast yet: one colour from the current conditions.
    val d = current?.description.orEmpty()
    return listOf(
        when {
            d.startsWith("Snow") -> Sky.SNOW
            d in setOf("Drizzle", "Rain", "Storm") -> Sky.RAIN
            d == "Clear" -> Sky.SUN
            d == "Partly cloudy" -> return listOf(Sky.SUN to 1, Sky.CLOUD to 1)
            else -> Sky.CLOUD
        } to 1,
    )
}

/**
 * Round watch face: text across the top (next event) and bottom (notifications),
 * time in the middle, and six circles following the curve of the screen: heart,
 * battery and weather on the left, three apps on the right. Everything stays
 * inside the dial ring and the steps arc.
 */
@Composable
fun RoundWatchFace(
    state: FaceState,
    stepsAvailable: Boolean,
    onLaunch: (AppEntry) -> Unit,
    onOpenApps: () -> Unit,
    onWeatherTapped: () -> Unit,
    onOpenClaude: () -> Unit,
    heart: (() -> Unit)? = null,
    /** For previews/tests: show this event instead of reading the calendar. */
    previewEvent: NextEvent? = null,
) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var event by remember { mutableStateOf(previewEvent) }
    var calendarAllowed by remember {
        mutableStateOf(previewEvent != null || runCatching { context.hasPermission(CalendarSource.PERMISSION) }.getOrDefault(false))
    }
    LaunchedEffect(Unit) {
        var lastCalendar = 0L
        while (true) {
            now = LocalDateTime.now()
            if (previewEvent == null && System.currentTimeMillis() - lastCalendar > 60_000) {
                lastCalendar = System.currentTimeMillis()
                calendarAllowed = context.hasPermission(CalendarSource.PERMISSION)
                event = withContext(Dispatchers.IO) { CalendarSource.next(context) }
            }
            delay(1000L - System.currentTimeMillis() % 1000L)
        }
    }
    val nowMillis = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val timePattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = minOf(maxWidth, maxHeight)
        val dv = d.value
        val badgeR = d * 0.06f
        val orbit = d * 0.368f   // badge centres: badge edge stays ~2.5% inside the steps arc

        DialRing(
            forecast = state.forecast.value,
            nowMillis = nowMillis,
            stepsFraction = if (stepsAvailable) state.steps.value?.let { it / 10_000f } else null,
        )

        // ---- Top: next calendar event.
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = d * 0.12f)
                .width(d * 0.6f)
                .clickable {
                    if (!calendarAllowed) (context as? LauncherActivity)?.askCalendar() else CalendarSource.open(context, event)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val e = event
            when {
                !calendarAllowed -> TopLine("CALENDAR", "Tap to show your next event", dv)
                e == null -> TopLine("CALENDAR", "Nothing else today", dv, dim = true)
                else -> TopLine("NEXT · ${e.whenLabel(nowMillis)}", e.title, dv)
            }
        }

        // ---- Middle: time, date, rain, steps.
        Column(
            Modifier.align(Alignment.Center).offset(y = -d * 0.035f).width(d * 0.52f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                now.format(DateTimeFormatter.ofPattern(timePattern)),
                color = Color.White, fontSize = (dv * 0.2f).sp, fontWeight = FontWeight.Light, maxLines = 1,
            )
            Text(now.format(DateTimeFormatter.ofPattern("EEE, MMM d")), color = Accent, fontSize = (dv * 0.052f).sp)
            state.forecast.value?.let { f ->
                val line = PrecipSummary.summarize(f, nowMillis)
                if (line.isNotBlank()) {
                    Text(
                        line.removePrefix("🌧 ").removePrefix("🌨 ").removePrefix("☀ "),
                        color = if (line.startsWith("☀")) MutedText else RainBlueText,
                        fontSize = (dv * 0.04f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (stepsAvailable) {
                Text("${state.steps.value ?: "–"} steps", color = MutedText, fontSize = (dv * 0.035f).sp)
            }
        }

        // ---- Bottom: latest notification (watch + phone).
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = d * 0.13f)
                .width(d * 0.6f)
                .clickable {
                    val latest = NotificationFeed.all().firstOrNull()
                    when {
                        latest != null -> NotificationFeed.open(context, latest)
                        !NotificationFeed.phoneLinkInstalled(context) && !NotificationFeed.hasAccess(context) ->
                            NotificationFeed.openAccessSettings(context)
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Reading these states makes the line refresh when either list changes.
            NotificationFeed.items.value; NotificationFeed.phoneItems.value
            val items = NotificationFeed.all()
            when {
                items.isEmpty() && !NotificationFeed.phoneLinkInstalled(context) && !NotificationFeed.hasAccess(context) ->
                    BottomLines("Tap to show notifications here", null, dv)
                items.isEmpty() -> BottomLines("No notifications", null, dv, dim = true)
                else -> BottomLines(
                    items.first().line.ifBlank { items.first().app },
                    if (items.size == 1) items.first().app else "${items.size} notifications",
                    dv,
                )
            }
        }

        // ---- Left: heart, battery, weather along the curve.
        fun at(angleDeg: Float): Modifier {
            val a = Math.toRadians(angleDeg.toDouble())
            val x = d / 2 + orbit * cos(a).toFloat() - badgeR
            val y = d / 2 + orbit * sin(a).toFloat() - badgeR
            return Modifier.offset(x, y)
        }
        if (heart != null) {
            HeartBadge(state, badgeR, at(200f).clickable(onClick = heart))
        }
        BatteryBadge(state.battery.intValue, state.charging.value, badgeR, at(180f))
        WeatherBadge(
            skyParts(state.forecast.value, state.weather.value, nowMillis),
            state.weather.value?.temperature, badgeR, at(160f).clickable(onClick = onWeatherTapped),
        )

        // ---- Right: three apps along the curve.
        AppBadge(badgeR, at(-20f).clickable { openDialer(context) }) {
            Icon(Icons.Filled.Call, "Phone", tint = Color.White, modifier = Modifier.size(badgeR))
        }
        AppBadge(badgeR, at(0f).clickable { openMessages(context) }) { MessageGlyph(badgeR) }
        Box(at(20f)) {
            AppBadge(badgeR, Modifier.clickable(onClick = onOpenClaude)) { ClaudeGlyph(badgeR) }
            val unread = state.claudeUnread.intValue
            if (unread > 0) {
                Box(
                    Modifier
                        .offset(badgeR * 1.35f, -badgeR * 0.2f)
                        .background(ClaudeOrange, RoundedCornerShape(50))
                        .padding(horizontal = 4.dp),
                ) { Text("$unread", color = Color.White, fontSize = (dv * 0.03f).sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun TopLine(label: String, title: String, d: Float, dim: Boolean = false) {
    Text(label, color = MutedText, fontSize = (d * 0.033f).sp, fontWeight = FontWeight.Bold, maxLines = 1)
    Text(
        title, color = if (dim) MutedText else Color.White, fontSize = (d * 0.046f).sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
    )
}

@Composable
private fun BottomLines(main: String, sub: String?, d: Float, dim: Boolean = false) {
    Text(
        main, color = if (dim) MutedText else Color.White, fontSize = (d * 0.042f).sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
    )
    sub?.let { Text(it, color = MutedText, fontSize = (d * 0.033f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

// ---------------------------------------------------------------- badges

@Composable
private fun BadgeBox(r: Dp, modifier: Modifier, ring: androidx.compose.ui.graphics.drawscope.DrawScope.(stroke: Float) -> Unit, content: @Composable () -> Unit) {
    Box(modifier.size(r * 2), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { ring(size.minDimension * 0.09f) }
        content()
    }
}

/** Red outline with a slight, smooth dip at the top: a soft hint of a heart. */
@Composable
private fun HeartBadge(state: FaceState, r: Dp, modifier: Modifier) {
    val bpm = state.heartRate.value
    val live = state.heartMeasuring.value && bpm != null
    BadgeBox(r, modifier, ring = { stroke ->
        val color = if (live) HeartRed else HeartRed.copy(alpha = 0.6f)
        // A circle whose top dips gently inward: the radius shrinks smoothly near 12 o'clock
        // (a bell curve, about 10% deep and ~35° wide), so there are no corners, just soft curves.
        val rr = size.minDimension / 2 - stroke / 2
        val path = Path()
        val steps = 144
        for (i in 0..steps) {
            val deg = -90.0 + 360.0 * i / steps
            val fromTop = deg - (-90.0)
            val dist = minOf(fromTop, 360.0 - fromTop)            // degrees away from 12 o'clock
            val dip = 0.1 * Math.exp(-(dist / 17.0) * (dist / 17.0))
            val r = rr * (1 - dip).toFloat()
            val a = Math.toRadians(deg)
            val x = center.x + r * cos(a).toFloat()
            val y = center.y + r * sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }) {
        Text(
            bpm?.toString() ?: if (state.heartMeasuring.value) "…" else "–",
            color = Color.White, fontSize = (r.value * 0.62f).sp, fontWeight = FontWeight.Bold,
        )
    }
}

/** Like a clock: used battery is black from 12 o'clock clockwise; what's left is green (red when low). */
@Composable
private fun BatteryBadge(pct: Int, charging: Boolean, r: Dp, modifier: Modifier) {
    BadgeBox(r, modifier, ring = { stroke ->
        if (pct < 0) return@BadgeBox
        val rr = size.minDimension / 2 - stroke / 2
        val tl = Offset(center.x - rr, center.y - rr)
        val left = pct.coerceIn(0, 100) / 100f
        val color = if (pct <= 20 && !charging) HeartRed else BatteryGreen
        if (left <= 0f) return@BadgeBox
        // Leave room for the point so the whole shape still ends at the charge level.
        val tipDeg = Math.toDegrees((stroke * 2.4f / rr).toDouble()).toFloat()
        val startDeg = -90f + 360f * (1 - left)
        val bodyStart = if (left < 1f) startDeg + tipDeg else startDeg
        val sweep = (270f - bodyStart).coerceAtLeast(0f)
        drawArc(color, bodyStart, sweep, false, tl, Size(rr * 2, rr * 2), style = Stroke(stroke, cap = StrokeCap.Butt))
        if (left < 1f) {
            // The moving end comes to a point (">"), aimed clockwise into the used (black) part.
            val base = Math.toRadians(bodyStart.toDouble())
            val tip = Math.toRadians(startDeg.toDouble())
            val inner = rr - stroke / 2
            val outer = rr + stroke / 2
            drawPath(Path().apply {
                moveTo(center.x + outer * cos(base).toFloat(), center.y + outer * sin(base).toFloat())
                lineTo(center.x + rr * cos(tip).toFloat(), center.y + rr * sin(tip).toFloat())
                lineTo(center.x + inner * cos(base).toFloat(), center.y + inner * sin(base).toFloat())
                close()
            }, color)
        }
    }) {
        Text(
            if (pct < 0) "–" else (if (charging) "⚡" else "") + pct,
            color = Color.White, fontSize = (r.value * 0.6f).sp, fontWeight = FontWeight.Bold,
        )
    }
}

/** Outline split by how many of the next 12 hours fall in each kind of weather. */
@Composable
private fun WeatherBadge(parts: List<Pair<Sky, Int>>, temp: Int?, r: Dp, modifier: Modifier) {
    BadgeBox(r, modifier, ring = { stroke ->
        val rr = size.minDimension / 2 - stroke / 2
        val tl = Offset(center.x - rr, center.y - rr)
        val total = parts.sumOf { it.second }.coerceAtLeast(1)
        val gap = if (parts.size > 1) 4f else 0f
        var start = -90f
        parts.forEach { (sky, hours) ->
            val sweep = 360f * hours / total
            drawArc(sky.color, start + gap / 2, (sweep - gap).coerceAtLeast(1f), false, tl, Size(rr * 2, rr * 2), style = Stroke(stroke))
            start += sweep
        }
    }) {
        Text(
            temp?.let { "$it°" } ?: "–",
            color = Color.White, fontSize = (r.value * 0.56f).sp, fontWeight = FontWeight.Bold,
        )
    }
}

/** App shortcut: blue outline with a white symbol. */
@Composable
private fun AppBadge(r: Dp, modifier: Modifier, glyph: @Composable () -> Unit) {
    BadgeBox(r, modifier, ring = { stroke ->
        val rr = size.minDimension / 2 - stroke / 2
        drawCircle(AppBlue, rr, style = Stroke(stroke))
    }) { glyph() }
}

@Composable
private fun MessageGlyph(r: Dp) {
    Canvas(Modifier.size(r)) {
        val w = size.width; val h = size.height
        drawRoundRect(Color.White, Offset(0f, h * 0.12f), Size(w, h * 0.62f), CornerRadius(w * 0.16f))
        drawPath(Path().apply {
            moveTo(w * 0.22f, h * 0.7f); lineTo(w * 0.16f, h * 0.95f); lineTo(w * 0.46f, h * 0.7f); close()
        }, Color.White)
    }
}

@Composable
private fun ClaudeGlyph(r: Dp) {
    Canvas(Modifier.size(r)) {
        val c = center; val len = size.minDimension * 0.48f
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0 + 22.5)
            drawLine(Color.White, c, Offset(c.x + len * cos(a).toFloat(), c.y + len * sin(a).toFloat()),
                strokeWidth = size.minDimension * 0.12f, cap = StrokeCap.Round)
        }
    }
}

private fun openDialer(context: Context) {
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Phone Link (your phone's texts) if installed, otherwise the watch's SMS app. */
private fun openMessages(context: Context) {
    val pm = context.packageManager
    val intent = pm.getLaunchIntentForPackage("com.androidwatch.phonelink")
        ?: Telephony.Sms.getDefaultSmsPackage(context)?.let(pm::getLaunchIntentForPackage)
    intent?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
