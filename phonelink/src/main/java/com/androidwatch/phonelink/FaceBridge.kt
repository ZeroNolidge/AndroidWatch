package com.androidwatch.phonelink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shares your phone's notifications with the Watch Face, so its bottom line
 * can show them without needing the watch's (restricted) notification access.
 * Only apps signed with this project's key can receive them (signature permission).
 */
object FaceBridge {
    const val PERMISSION = "com.androidwatch.permission.PHONE_FEED"
    const val ACTION_FEED = "com.androidwatch.PHONE_FEED"
    const val ACTION_REQUEST = "com.androidwatch.PHONE_FEED_REQUEST"
    private const val FACE_PACKAGE = "com.androidwatch.launcher"
    private const val MAX = 10

    /** Sends the current list (newest first) to the Watch Face. */
    fun publish(context: Context) {
        val items = JSONArray()
        WatchState.notifications.take(MAX).forEach { n ->
            items.put(
                JSONObject()
                    .put("key", n.key).put("app", n.app).put("title", n.title)
                    .put("text", n.text).put("time", n.time).put("call", n.call),
            )
        }
        val intent = Intent(ACTION_FEED)
            .setPackage(FACE_PACKAGE)
            .putExtra("items", items.toString())
            .putExtra("connected", WatchState.connected.value)
        context.sendBroadcast(intent, PERMISSION)
    }
}

/** The Watch Face asks for the current list when it opens. */
class FaceRequestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Only answer while the link service is running: otherwise our list is empty and
        // would wipe the Watch Face's saved copy.
        if (intent.action == FaceBridge.ACTION_REQUEST && LinkService.instance != null) FaceBridge.publish(context)
    }
}
