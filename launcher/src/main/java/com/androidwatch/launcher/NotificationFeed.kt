package com.androidwatch.launcher

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.mutableStateOf

/** One notification for the face's bottom line. */
data class FeedItem(
    val key: String,
    val app: String,
    val title: String,
    val text: String,
    val time: Long,
    val open: PendingIntent?,
    /** Came from your phone via Phone Link. */
    val fromPhone: Boolean = false,
) {
    /** "Alex: Lunch at 12:30?" */
    val line get() = listOf(title, text).filter { it.isNotBlank() }.joinToString(": ")
}

/**
 * Notifications on this watch, newest first. That includes your phone's
 * notifications, because Phone Link shows them as watch notifications.
 */
object NotificationFeed {
    /** The watch's own notifications (needs notification access). */
    val items = mutableStateOf<List<FeedItem>>(emptyList())
    val connected = mutableStateOf(false)
    /** Your phone's notifications, shared by Phone Link (no special access needed). */
    val phoneItems = mutableStateOf<List<FeedItem>>(emptyList())

    private const val PHONE_LINK = "com.androidwatch.phonelink"
    const val PERMISSION = "com.androidwatch.permission.PHONE_FEED"

    /** Everything for the face, newest first. Phone Link's own watch notifications are
     *  skipped from the watch list because the same ones arrive directly from Phone Link. */
    fun all(): List<FeedItem> =
        (phoneItems.value + items.value.filter { !it.key.contains("|$PHONE_LINK|") }).sortedByDescending { it.time }

    fun phoneLinkInstalled(context: Context) =
        runCatching { context.packageManager.getPackageInfo(PHONE_LINK, 0); true }.getOrDefault(false)

    /** Restores the last phone list (e.g. after the watch restarts) and asks Phone Link for the current one. */
    fun loadPhone(context: Context) {
        if (phoneItems.value.isEmpty()) {
            context.getSharedPreferences("phone_feed", Context.MODE_PRIVATE).getString("items", null)
                ?.let { phoneItems.value = parsePhone(it) }
        }
        context.sendBroadcast(Intent("com.androidwatch.PHONE_FEED_REQUEST").setPackage(PHONE_LINK), PERMISSION)
    }

    fun onPhoneFeed(context: Context, json: String) {
        phoneItems.value = parsePhone(json)
        context.getSharedPreferences("phone_feed", Context.MODE_PRIVATE).edit().putString("items", json).apply()
    }

    private fun parsePhone(json: String): List<FeedItem> = runCatching {
        val arr = org.json.JSONArray(json)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FeedItem(
                key = "phone|" + o.optString("key"),
                app = o.optString("app"),
                title = o.optString("title"),
                text = o.optString("text"),
                time = o.optLong("time"),
                open = null,
                fromPhone = true,
            )
        }
    }.getOrDefault(emptyList())

    fun hasAccess(context: Context): Boolean = runCatching { checkAccess(context) }.getOrDefault(false)

    private fun checkAccess(context: Context): Boolean {
        val me = ComponentName(context, FaceNotificationListener::class.java)
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        return if (Build.VERSION.SDK_INT >= 27) nm.isNotificationListenerAccessGranted(me)
        else Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.contains(me.flattenToString()) == true
    }

    fun openAccessSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Opens what the notification points at (the chat, the app...). */
    fun open(context: Context, item: FeedItem) {
        if (item.fromPhone) {
            // Phone notifications are read, replied to and dismissed in Phone Link.
            context.packageManager.getLaunchIntentForPackage(PHONE_LINK)
                ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        val pi = item.open
        if (pi == null) {
            context.packageManager.getLaunchIntentForPackage(item.key.substringAfter('|').substringBefore('|'))
                ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = android.app.ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
                pi.send(context, 0, null, null, null, null, options)
            } else {
                pi.send()
            }
        } catch (_: PendingIntent.CanceledException) {
        }
    }

    fun rebuild(context: Context, active: Array<StatusBarNotification>?) {
        items.value = active.orEmpty()
            .filter { shouldShow(context, it) }
            .sortedByDescending { it.postTime }
            .map { toItem(context, it) }
    }

    private fun shouldShow(context: Context, sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (sbn.packageName == context.packageName) return false            // this app's own (raise-to-wake etc.)
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (sbn.isOngoing) return false                                      // music, downloads, "connected" notices
        val e = n.extras
        return !e.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
            !e.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank()
    }

    private fun toItem(context: Context, sbn: StatusBarNotification): FeedItem {
        val e = sbn.notification.extras
        val app = runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)
        return FeedItem(
            key = sbn.key,
            app = app,
            title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text = (e.getCharSequence(Notification.EXTRA_TEXT) ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT))
                ?.toString().orEmpty(),
            time = sbn.postTime,
            open = sbn.notification.contentIntent,
        )
    }
}

/** Android keeps this bound while notification access is granted to Watch Face. */
class FaceNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        NotificationFeed.connected.value = true
        refresh()
    }

    override fun onListenerDisconnected() {
        NotificationFeed.connected.value = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification) = refresh()

    private fun refresh() {
        NotificationFeed.rebuild(this, runCatching { activeNotifications }.getOrNull())
    }
}

/** Receives your phone's notifications from Phone Link (signature-protected). */
class PhoneFeedReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.androidwatch.PHONE_FEED") return
        NotificationFeed.onPhoneFeed(context, intent.getStringExtra("items") ?: "[]")
    }
}
