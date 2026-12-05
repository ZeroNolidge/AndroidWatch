package com.androidwatch.phonelink

import android.content.Context
import org.json.JSONObject

/**
 * Remembers, across restarts of Phone Link, which phone notifications the watch has
 * already buzzed for and which you swiped away on the watch. Without this, Android
 * killing the app in the background made every reconnect look like new notifications.
 * Keyed by the phone's notification key; the value is a content signature so a
 * dismissed notification comes back if its content actually changes.
 */
class SeenStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("link_seen", Context.MODE_PRIVATE)
    private val seen = load("seen")
    private val dismissed = load("dismissed")

    fun wasSeen(key: String) = key in seen

    fun markSeen(key: String, sig: String) {
        if (seen[key] == sig) return
        seen[key] = sig
        save("seen", seen)
    }

    fun isDismissed(key: String, sig: String) = dismissed[key] == sig

    fun markDismissed(key: String) {
        val sig = seen[key] ?: return
        dismissed[key] = sig
        save("dismissed", dismissed)
    }

    /** Forget notifications the phone no longer has (after a full resend). */
    fun retainOnly(keys: Set<String>) {
        if (seen.keys.retainAll(keys)) save("seen", seen)
        if (dismissed.keys.retainAll(keys)) save("dismissed", dismissed)
    }

    fun forget(key: String) {
        if (seen.remove(key) != null) save("seen", seen)
        if (dismissed.remove(key) != null) save("dismissed", dismissed)
    }

    private fun load(name: String): MutableMap<String, String> {
        val json = runCatching { JSONObject(prefs.getString(name, "{}")!!) }.getOrDefault(JSONObject())
        return json.keys().asSequence().associateWith { json.optString(it) }.toMutableMap()
    }

    private fun save(name: String, map: Map<String, String>) {
        // Keep it bounded in case "synced" never arrives for a long time.
        val trimmed = if (map.size > 500) map.entries.toList().takeLast(500).associate { it.toPair() } else map
        prefs.edit().putString(name, JSONObject(trimmed).toString()).apply()
    }

    companion object {
        @Volatile private var instance: SeenStore? = null

        /** One shared copy, so the service and the swipe handler don't overwrite each other. */
        fun get(context: Context): SeenStore = instance ?: synchronized(this) {
            instance ?: SeenStore(context.applicationContext).also { instance = it }
        }

        fun signature(title: String, text: String) = "$title\u0000$text".hashCode().toString()
    }
}
