package app.kavach.guard.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Teal = Color(0xFF00695C)
val SafeGreen = Color(0xFF1E8E3E)
val DangerRed = Color(0xFFC5221F)
val CautionAmber = Color(0xFFF9AB00)

private val Light = lightColorScheme(
    primary = Teal, onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE4), onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4A635D), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2E8E1), onSecondaryContainer = Color(0xFF06201A),
    background = Color(0xFFFAFCFB), onBackground = Color(0xFF171D1B),
    surface = Color(0xFFFAFCFB), onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFE3EAE7), onSurfaceVariant = Color(0xFF46504D),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF4F7F6),
    surfaceContainer = Color(0xFFEEF2F0), surfaceContainerHigh = Color(0xFFE8EDEB), surfaceContainerHighest = Color(0xFFE2E8E5),
    outline = Color(0xFF737D79), outlineVariant = Color(0xFFD5DCD9),
    error = DangerRed, onError = Color.White, errorContainer = Color(0xFFFCE3E1), onErrorContainer = Color(0xFF5F0F0C),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7FD6C4), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005045), onPrimaryContainer = Color(0xFFB5F0E2),
    secondary = Color(0xFFB1CCC4), onSecondary = Color(0xFF1C352F),
    secondaryContainer = Color(0xFF334B45), onSecondaryContainer = Color(0xFFCDE8E0),
    background = Color(0xFF101413), onBackground = Color(0xFFE0E4E2),
    surface = Color(0xFF101413), onSurface = Color(0xFFE0E4E2),
    surfaceVariant = Color(0xFF3F4946), onSurfaceVariant = Color(0xFFBEC9C5),
    surfaceContainerLowest = Color(0xFF0B0F0E), surfaceContainerLow = Color(0xFF181D1B),
    surfaceContainer = Color(0xFF1C2120), surfaceContainerHigh = Color(0xFF262C2A), surfaceContainerHighest = Color(0xFF313735),
    outline = Color(0xFF89938F), outlineVariant = Color(0xFF3F4946),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF7A1512), onErrorContainer = Color(0xFFFFDAD6),
)

// A little larger than Android's own phone app: the person using it may be older.
private val Type = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.SemiBold, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontSize = 25.sp, fontWeight = FontWeight.SemiBold, lineHeight = 32.sp),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium, lineHeight = 29.sp),
    titleMedium = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Medium, lineHeight = 26.sp),
    titleSmall = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp),
    labelMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp),
)

@Composable
fun KavachTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}

@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Color.Unspecified, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 58.dp),
        colors = if (color == Color.Unspecified) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}
