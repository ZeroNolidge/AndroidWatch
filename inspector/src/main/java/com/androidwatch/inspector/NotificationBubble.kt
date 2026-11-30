package com.androidwatch.inspector

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Some watches have no swipe-down gesture for the notification shade. These
 * open it directly, which matters for apps (like Shizuku) whose setup happens
 * inside a notification.
 */
object Shade {
    /** Pulls down the notification shade. Returns false if this watch doesn't allow it. */
    @SuppressLint("WrongConstant", "PrivateApi")
    fun open(context: Context, quickSettings: Boolean = false): Boolean = try {
        val bar = context.getSystemService("statusbar")
        Class.forName("android.app.StatusBarManager")
            .getMethod(if (quickSettings) "expandSettingsPanel" else "expandNotificationsPanel")
            .invoke(bar)
        true
    } catch (_: Throwable) {
        false
    }

    fun openOrExplain(context: Context, quickSettings: Boolean = false) {
        if (!open(context, quickSettings)) {
            Toast.makeText(context, "This watch doesn't allow opening the notification shade", Toast.LENGTH_LONG).show()
        }
    }

    fun canFloat(context: Context) = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)

    /** Shows the floating 🔔 bubble (asks for "display over other apps" first if needed). */
    fun startBubble(context: Context) {
        if (!canFloat(context)) {
            Toast.makeText(context, "Allow \"Display over other apps\" for Watch Inspector, then tap again", Toast.LENGTH_LONG).show()
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        val intent = Intent(context, NotificationBubbleService::class.java)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
    }
}

/**
 * A small 🔔 bubble that floats over every screen (e.g. the Wireless debugging
 * pairing popup). Tap: open notifications. Drag: move it. Long-press: close it.
 */
class NotificationBubbleService : Service() {
    private var view: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("bubble", "Notification bubble", NotificationManager.IMPORTANCE_MIN))
            startForeground(
                9,
                Notification.Builder(this, "bubble")
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("🔔 bubble is on (long-press it to close)")
                    .build(),
            )
        }
        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    override fun onDestroy() {
        view?.let { runCatching { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } }
        view = null
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val wm = (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        val size = (52 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            size, size,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels / 2 - size / 2
            y = (resources.displayMetrics.heightPixels * 0.12f).toInt()
        }
        val bubble = TextView(this).apply {
            text = "🔔"
            textSize = 22f
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xEE1E88E5.toInt())
            }
        }
        var startX = 0; var startY = 0; var downX = 0f; var downY = 0f; var downAt = 0L; var dragged = false
        bubble.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; downX = e.rawX; downY = e.rawY
                    downAt = System.currentTimeMillis(); dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) dragged = true
                    if (dragged) {
                        params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                        wm.updateViewLayout(bubble, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) {
                    if (System.currentTimeMillis() - downAt > 700) stopSelf()
                    else Shade.openOrExplain(this)
                }
            }
            true
        }
        wm.addView(bubble, params)
        view = bubble
    }
}
