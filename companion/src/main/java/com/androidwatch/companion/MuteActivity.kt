package com.androidwatch.companion

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Choose which apps' notifications (or which words) are kept off the watch. */
class MuteActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            refresh.intValue
            MaterialTheme(colorScheme = darkColorScheme()) { Screen() }
        }
    }

    @Composable
    private fun Screen() {
        val rules = MuteRules.rules(this).associateBy { it.pkg }
        // Muted apps first, then recently seen ones.
        val apps = (rules.values.map { it.pkg to it.label } + MuteRules.seen(this).map { it.pkg to it.label })
            .distinctBy { it.first }
        LazyColumn(
            Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
        ) {
            item {
                Text("🔕 Muted on watch", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Muted notifications still show on this phone; they just aren't sent to the watch. " +
                        "Turn an app on to mute it. Add words to mute only notifications that contain them " +
                        "(e.g. Tesla: connected) and keep the rest. Calls are never muted.",
                    color = Color.LightGray, fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                if (apps.isEmpty()) Text("No apps yet: they appear here after they send a notification.", color = Color.Gray, fontSize = 13.sp)
            }
            items(apps, key = { it.first }) { (pkg, label) -> AppRow(pkg, label, rules[pkg]) }
        }
    }

    @Composable
    private fun AppRow(pkg: String, label: String, rule: MuteRules.Rule?) {
        var muted by remember(rule) { mutableStateOf(rule != null) }
        var words by remember(rule) { mutableStateOf(rule?.words?.joinToString(", ").orEmpty()) }
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp).background(Color(0xFF1A1A1A), RoundedCornerShape(12.dp)).padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label.ifBlank { pkg }, color = Color.White, fontSize = 16.sp)
                    Text(
                        when {
                            rule == null -> "Sent to the watch"
                            rule.everything -> "Muted: everything"
                            else -> "Muted when it contains: ${rule.words.joinToString(", ")}"
                        },
                        color = if (rule == null) Color.Gray else Color(0xFFFFB74D), fontSize = 12.sp,
                    )
                }
                Switch(checked = muted, onCheckedChange = { on ->
                    muted = on
                    if (on) MuteRules.set(this@MuteActivity, pkg, label, parse(words)) else MuteRules.unmute(this@MuteActivity, pkg)
                    refresh.intValue++
                })
            }
            if (muted) {
                OutlinedTextField(
                    value = words, onValueChange = { words = it },
                    label = { Text("Only mute if it contains (optional, comma-separated)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                TextButton(onClick = {
                    MuteRules.set(this@MuteActivity, pkg, label, parse(words))
                    Toast.makeText(this@MuteActivity, "Saved", Toast.LENGTH_SHORT).show()
                    refresh.intValue++
                }) { Text("Save words") }
            }
        }
    }

    private fun parse(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}
