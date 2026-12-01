package com.androidwatch.launcher.jarvis

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.androidwatch.launcher.WatchDensity
import com.androidwatch.launcher.claude.ClaudeActivity
import com.androidwatch.launcher.isRoundScreen
import com.androidwatch.launcher.rememberHideKeyboard
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import java.util.Locale

private val ClaudeOrange = Color(0xFFD97757)
private val Muted = Color(0xFF9E9E9E)

/** Where the API key lives (this app's private storage). */
object JarvisKey {
    private fun prefs(c: Context) = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
    fun get(c: Context): String? = prefs(c).getString("api_key", null)?.takeIf { it.isNotBlank() }
    fun set(c: Context, key: String?) = prefs(c).edit().putString("api_key", key?.trim()).apply()

    /** Accepts the phone's QR code ({"jarvis_key": "..."}) or a bare key. */
    fun parse(text: String): String? {
        val t = text.trim()
        val key = if (t.startsWith("{")) runCatching { JSONObject(t).optString("jarvis_key") }.getOrNull() else t
        return key?.takeIf { it.startsWith("sk-ant-") && it.length > 30 }
    }
}

/**
 * Jarvis: talk to Claude from the watch. Opens listening straight away; the reply
 * is spoken as it streams in. Tap the mic to talk again (also stops speech).
 */
class JarvisActivity : ComponentActivity(), JarvisBrain.Listener {

    private enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }

    private var phase by mutableStateOf(Phase.IDLE)
    private var heard by mutableStateOf("")
    private var reply by mutableStateOf("")
    private var status by mutableStateOf<String?>(null)
    private var hasKey by mutableStateOf(false)
    private var typing by mutableStateOf(false)

    private var brain: JarvisBrain? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val speakBuffer = StringBuilder()
    private var utterance = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(WatchDensity.wrap(newBase))
    }

    private val listen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (words.isNullOrBlank()) {
            if (phase == Phase.LISTENING) phase = Phase.IDLE
        } else {
            send(words)
        }
    }

    private val scanKey = registerForActivityResult(ScanContract()) { r ->
        val key = r.contents?.let(JarvisKey::parse)
        if (key == null) {
            if (r.contents != null) Toast.makeText(this, "That isn't a Jarvis key code", Toast.LENGTH_LONG).show()
        } else {
            saveKey(key)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { st ->
            ttsReady = st == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.getDefault()
        }
        // Back to idle once the last sentence has been spoken.
        tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                runOnUiThread { if (phase == Phase.SPEAKING && tts?.isSpeaking != true) phase = Phase.IDLE }
            }
            @Deprecated("Required override")
            override fun onError(utteranceId: String?) {}
        })
        JarvisKey.get(this)?.let { startBrain(it) }
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen() } }
        if (hasKey && savedInstanceState == null) startListening()
    }

    override fun onDestroy() {
        brain?.shutdown()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun startBrain(key: String) {
        brain?.shutdown()
        brain = JarvisBrain(applicationContext, key, this)
        hasKey = true
    }

    private fun saveKey(key: String) {
        JarvisKey.set(this, key)
        startBrain(key)
        Toast.makeText(this, "Jarvis is ready", Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------ talking

    private fun startListening() {
        stopSpeaking()
        brain?.cancel()
        phase = Phase.LISTENING
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Jarvis…")
        try {
            listen.launch(intent)
        } catch (_: ActivityNotFoundException) {
            phase = Phase.IDLE
            typing = true
            Toast.makeText(this, "No speech recognition on this watch: type instead (install the Google app for voice)", Toast.LENGTH_LONG).show()
        }
    }

    private fun send(text: String) {
        heard = text
        reply = ""
        status = null
        speakBuffer.clear()
        phase = Phase.THINKING
        brain?.ask(text)
    }

    private fun stopSpeaking() {
        tts?.stop()
        speakBuffer.clear()
        if (phase == Phase.SPEAKING) phase = Phase.IDLE
    }

    /** Speaks whole sentences as they arrive, so Jarvis starts talking before the reply is complete. */
    private fun speakCompleteSentences(final: Boolean) {
        val text = speakBuffer.toString()
        val cut = if (final) text.length else text.indexOfLast { it == '.' || it == '!' || it == '?' || it == '\n' } + 1
        if (cut <= 0) return
        val sentence = clean(text.substring(0, cut))
        speakBuffer.delete(0, cut)
        if (sentence.isBlank() || !ttsReady) return
        phase = Phase.SPEAKING
        tts?.speak(sentence, TextToSpeech.QUEUE_ADD, null, "j${utterance++}")
    }

    /** Removes things that sound bad read aloud (markdown symbols, URLs). */
    private fun clean(s: String) = s
        .replace(Regex("https?://\\S+"), "")
        .replace(Regex("[*#_`>|\\[\\]]"), "")
        .trim()

    // JarvisBrain.Listener (called on a background thread)
    override fun onText(delta: String) = runOnUiThread {
        status = null
        reply += delta
        speakBuffer.append(delta)
        speakCompleteSentences(final = false)
    }

    override fun onStatus(status: String) = runOnUiThread { this.status = status }

    override fun onDone() = runOnUiThread {
        speakCompleteSentences(final = true)
        status = null
        if (phase == Phase.THINKING) phase = Phase.IDLE
    }

    override fun onError(message: String) = runOnUiThread {
        status = null
        reply = message
        phase = Phase.IDLE
        if (ttsReady) tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "err")
    }

    // ------------------------------------------------------------ screens

    @Composable
    private fun Screen() {
        val round = isRoundScreen()
        val d = minOf(LocalConfiguration.current.screenWidthDp, LocalConfiguration.current.screenHeightDp)
        val side = if (round) (d * 0.13f).dp else 10.dp
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(start = side, end = side, top = if (round) (d * 0.1f).dp else 8.dp, bottom = if (round) (d * 0.08f).dp else 8.dp),
        ) {
            if (hasKey) Talk() else Setup()
        }
    }

    @Composable
    private fun Talk() {
        var draft by remember { mutableStateOf("") }
        val hideKeyboard = rememberHideKeyboard()
        BackHandler(enabled = typing) { typing = false }
        // Keep the screen on while Jarvis is working or talking.
        LaunchedEffect(phase) {
            if (phase == Phase.THINKING || phase == Phase.SPEAKING) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✳ Jarvis", color = ClaudeOrange, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(
                status ?: when (phase) {
                    Phase.LISTENING -> "Listening…"
                    Phase.THINKING -> "Thinking…"
                    Phase.SPEAKING -> "Speaking · tap 🎤 to interrupt"
                    Phase.IDLE -> if (reply.isEmpty()) "Tap the mic and ask anything" else ""
                },
                color = Muted, fontSize = 11.sp,
            )
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (heard.isNotEmpty()) {
                    Text("“$heard”", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                }
                if (reply.isNotEmpty()) Text(reply, color = Color.White, fontSize = 15.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
            }
            if (typing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it },
                        placeholder = { Text("Ask Jarvis…", fontSize = 12.sp) },
                        textStyle = MaterialTheme.typography.bodySmall,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (draft.isNotBlank()) { hideKeyboard(); send(draft.trim()); draft = ""; typing = false }
                        }),
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallKey("⌨") { typing = true }
                    // The big mic: talk (also interrupts speech).
                    Box(
                        Modifier
                            .size(62.dp)
                            .background(if (phase == Phase.LISTENING) ClaudeOrange else Color(0xFF2A1D18), RoundedCornerShape(50))
                            .clickable { startListening() },
                        contentAlignment = Alignment.Center,
                    ) { Text("🎤", fontSize = 26.sp) }
                    SmallKey("⟲") {
                        stopSpeaking(); brain?.cancel(); brain?.reset()
                        heard = ""; reply = ""; status = null; phase = Phase.IDLE
                    }
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val unread = com.androidwatch.launcher.claude.ClaudeProjects.current(this@JarvisActivity)
                        ?.let { com.androidwatch.launcher.claude.ClaudeInbox.unread(this@JarvisActivity, it) } ?: 0
                    Text(
                        if (unread > 0) "</> Projects ($unread new)" else "</> Projects",
                        color = if (unread > 0) ClaudeOrange else Muted, fontSize = 11.sp, modifier = Modifier.clickable {
                        startActivity(Intent(this@JarvisActivity, ClaudeActivity::class.java))
                    })
                    Text("⚙ Key", color = Muted, fontSize = 11.sp, modifier = Modifier.clickable { hasKey = false })
                }
            }
        }
    }

    @Composable
    private fun SmallKey(label: String, onClick: () -> Unit) {
        Box(
            Modifier.size(36.dp).background(Color(0xFF2E2E2E), RoundedCornerShape(50)).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Text(label, color = Color.White, fontSize = 15.sp) }
    }

    @Composable
    private fun Setup() {
        var typed by remember { mutableStateOf("") }
        BackHandler(enabled = JarvisKey.get(this) != null) { hasKey = true }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("✳ Set up Jarvis", color = ClaudeOrange, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                "Jarvis needs an Anthropic API key (console.anthropic.com, pay per use; separate from a Claude Max plan). " +
                    "On your phone: Watch Link → Jarvis API key → paste it → Show QR, then scan it here.",
                color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center,
            )
            Button(
                onClick = {
                    scanKey.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the Jarvis key QR").setBeepEnabled(false))
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ClaudeOrange),
            ) { Text("Scan key QR", fontSize = 13.sp) }
            OutlinedTextField(
                value = typed, onValueChange = { typed = it },
                label = { Text("…or type the key", fontSize = 10.sp) },
                singleLine = true, textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    val k = JarvisKey.parse(typed)
                    if (k == null) Toast.makeText(this@JarvisActivity, "Keys start with sk-ant-", Toast.LENGTH_LONG).show()
                    else saveKey(k)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF333333)),
            ) { Text("Save key", fontSize = 13.sp) }
            if (JarvisKey.get(this@JarvisActivity) != null) {
                Text("Remove key from this watch", color = Color(0xFFEF5350), fontSize = 11.sp, modifier = Modifier.clickable {
                    JarvisKey.set(this@JarvisActivity, null); brain?.shutdown(); brain = null
                    Toast.makeText(this@JarvisActivity, "Key removed", Toast.LENGTH_SHORT).show()
                }.padding(6.dp))
            }
            Spacer(Modifier.width(1.dp))
        }
    }
}
