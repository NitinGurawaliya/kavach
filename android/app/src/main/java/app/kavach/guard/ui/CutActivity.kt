package app.kavach.guard.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.R
import app.kavach.guard.data.Prefs
import app.kavach.guard.data.Speaker

/** Full-screen red "Call cut for your safety", in Hindi, also spoken aloud. */
class CutActivity : ComponentActivity() {
    private var speaker: Speaker? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val child = prefs.childName.ifEmpty { "परिवार" }
        val reasonHi = intent.getStringExtra(EXTRA_REASON_HI).orEmpty().ifEmpty {
            "यह कॉल धोखा थी, इसलिए काट दी गई। किसी को OTP या पैसे मत दीजिए। $child को आपके बारे में बता दिया गया है।"
        }
        val reasonEn = intent.getStringExtra(EXTRA_REASON_EN).orEmpty()
        speaker = Speaker(this).also { it.speak(reasonHi) }
        setContent {
            KavachTheme {
                Column(
                    Modifier.fillMaxSize().background(DangerRed).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text("🛡️", fontSize = 64.sp)
                    Text(stringResource(R.string.cut_title), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 42.sp)
                    Text(reasonHi, color = Color.White, fontSize = 26.sp, lineHeight = 36.sp)
                    if (prefs.language == "en" && reasonEn.isNotEmpty()) Text(reasonEn, color = Color.White, fontSize = 20.sp)
                    BigButton(stringResource(R.string.cut_call_child, child), {
                        if (prefs.childWhatsapp.isNotEmpty()) placeCall(this@CutActivity, prefs.childWhatsapp)
                        finish()
                    }, color = SafeGreen)
                    SecondaryButtonOnRed(stringResource(R.string.ok)) { finish() }
                }
            }
        }
    }

    override fun onDestroy() {
        speaker?.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_REASON_HI = "reasonHi"
        const val EXTRA_REASON_EN = "reasonEn"
    }
}

@androidx.compose.runtime.Composable
private fun SecondaryButtonOnRed(text: String, onClick: () -> Unit) =
    BigButton(text, onClick, color = Color(0xFF7F1D1D))
