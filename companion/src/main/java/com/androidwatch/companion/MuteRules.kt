package com.androidwatch.companion

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Which phone notifications are NOT sent to the watch. Per app: either
 * everything from it, or only notifications containing one of some words
 * (e.g. Tesla + "connected" mutes the connect/disconnect chatter but keeps
 * other Tesla alerts). Notifications still show on the phone as usual.
 */
object MuteRules {
    data class Rule(val pkg: String, val label: String, val words: List<String>) {
        val everything get() = words.isEmpty()
    }

    data class SeenApp(val pkg: String, val label: String, val lastTime: Long)

    private fun prefs(c: Context) = c.getSharedPreferences("mute_rules", Context.MODE_PRIVATE)

    fun rules(c: Context): List<Rule> {
        val arr = JSONArray(prefs(c).getString("rules", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val w = o.optJSONArray("words") ?: JSONArray()
            Rule(o.getString("pkg"), o.optString("label"), (0 until w.length()).map { i -> w.getString(i) })
        }
    }

    private fun save(c: Context, rules: List<Rule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(JSONObject().put("pkg", r.pkg).put("label", r.label).put("words", JSONArray(r.words)))
        }
        prefs(c).edit().putString("rules", arr.toString()).apply()
    }

    /** Mute an app (words empty = everything from it). Replaces any existing rule for that app. */
    fun set(c: Context, pkg: String, label: String, words: List<String>) =
        save(c, rules(c).filter { it.pkg != pkg } + Rule(pkg, label, words.map { it.trim() }.filter { it.isNotEmpty() }))

    fun unmute(c: Context, pkg: String) = save(c, rules(c).filter { it.pkg != pkg })

    fun isMuted(c: Context, pkg: String, title: String, text: String): Boolean {
        val rule = rules(c).firstOrNull { it.pkg == pkg } ?: return false
        if (rule.everything) return true
        val haystack = "$title $text".lowercase(Locale.getDefault())
        return rule.words.any { haystack.contains(it.lowercase(Locale.getDefault())) }
    }

    /** Apps that have posted notifications recently, so the mute screen can list them. */
    fun noteSeen(c: Context, pkg: String, label: String) {
        val p = prefs(c)
        val arr = JSONArray(p.getString("seen", "[]"))
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("pkg") != pkg }
            .toMutableList()
        list.add(0, JSONObject().put("pkg", pkg).put("label", label).put("time", System.currentTimeMillis()))
        p.edit().putString("seen", JSONArray(list.take(30)).toString()).apply()
    }

    fun seen(c: Context): List<SeenApp> {
        val arr = JSONArray(prefs(c).getString("seen", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            SeenApp(o.getString("pkg"), o.optString("label"), o.optLong("time"))
        }
    }
}
