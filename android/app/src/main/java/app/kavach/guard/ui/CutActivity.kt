package app.kavach.guard.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // white clock and icons: this screen is always dark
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
                    Modifier.fillMaxSize().background(DangerRed).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Ico(R.drawable.ic_shield, null, Modifier.padding(top = 28.dp).size(84.dp), Color.White)
                    Text(stringResource(R.string.cut_title), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.SemiBold, lineHeight = 41.sp)
                    Text(if (prefs.language == "en" && reasonEn.isNotEmpty()) reasonEn else reasonHi, color = Color.White, fontSize = 22.sp, lineHeight = 32.sp)
                    Spacer(Modifier.height(12.dp))
                    BigButton(stringResource(R.string.cut_call_child, child), {
                        if (prefs.childWhatsapp.isNotEmpty()) placeCall(this@CutActivity, prefs.childWhatsapp)
                        finish()
                    }, color = SafeGreen)
                    BigButton(stringResource(R.string.ok), { finish() }, color = Color(0xFF7F1D1D))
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
