package com.androidwatch.companion

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject

/**
 * Turns an Anthropic API key into a QR code for the watch's Jarvis to scan.
 * Nothing is saved on the phone; screenshots of this screen are blocked.
 */
class JarvisKeyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen() } }
    }

    @Composable
    private fun Screen() {
        var key by remember { mutableStateOf("") }
        var qr by remember { mutableStateOf<Bitmap?>(null) }
        val valid = key.trim().startsWith("sk-ant-") && key.trim().length > 30
        Column(
            Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Text("🎙 Jarvis API key", color = Color(0xFFD97757), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                "Jarvis on the watch talks to Claude with your own Anthropic API key. It's pay-per-use and " +
                    "separate from a Claude Pro/Max plan.\n\n" +
                    "1. Open the Anthropic Console, go to API Keys and create a key (name it \"Watch Jarvis\").\n" +
                    "2. In Billing, add credit and set a monthly spend limit.\n" +
                    "3. Copy the key and paste it below.",
                color = Color.LightGray, fontSize = 14.sp,
            )
            OutlinedButton(onClick = {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.anthropic.com/settings/keys"))) }
            }, modifier = Modifier.padding(top = 8.dp)) { Text("Open the Console") }
            OutlinedTextField(
                value = key, onValueChange = { key = it; qr = null },
                label = { Text("API key (sk-ant-…)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Button(
                enabled = valid,
                onClick = { qr = qrBitmap(JSONObject().put("jarvis_key", key.trim()).toString()) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97757)),
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Show QR code for the watch") }
            qr?.let { bmp ->
                Spacer(Modifier.height(12.dp))
                Text("On the watch: tap the ✳ Claude circle → Scan key QR.", color = Color.White, fontSize = 14.sp)
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(bmp.asImageBitmap(), "Jarvis key QR code", Modifier.size(300.dp).padding(top = 8.dp))
                }
                Text(
                    "This code is your API key: anyone who scans it can spend your credit. " +
                        "If the watch is lost, delete the key in the Console.",
                    color = Color(0xFFFFB74D), fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    private fun qrBitmap(text: String): Bitmap {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 600, 600, hints)
        val px = IntArray(m.width * m.height) { i -> if (m[i % m.width, i / m.width]) AColor.BLACK else AColor.WHITE }
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}
