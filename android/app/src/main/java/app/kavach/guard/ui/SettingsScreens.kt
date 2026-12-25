package app.kavach.guard.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.R
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import app.kavach.guard.telecom.CallRepo
import app.kavach.guard.telecom.MergeTest
import app.kavach.guard.telecom.stateName

enum class SettingsPage { MENU, LOG, MERGE_TEST }

@Composable
fun SettingsScreen(onClose: () -> Unit, onRedoSetup: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var page by remember { mutableStateOf(SettingsPage.MENU) }
    when (page) {
        SettingsPage.MENU -> Page {
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium)
            Text("Family ${prefs.familyId.ifEmpty { "-" }} · Kavach line ${prefs.kavachLine.ifEmpty { "not set" }}", style = MaterialTheme.typography.bodyMedium)
            Text("Server ${prefs.serverUrl}", style = MaterialTheme.typography.bodyMedium)
            BigButton(stringResource(R.string.merge_test), { page = SettingsPage.MERGE_TEST })
            BigButton(stringResource(R.string.debug_log), { page = SettingsPage.LOG })
            var auto by remember { mutableStateOf(prefs.autoMerge) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.auto_merge), Modifier.weight(1f))
                Switch(auto, { auto = it; prefs.autoMerge = it; DebugLog.log("settings: auto-merge $it") })
            }
            var dialOut by remember { mutableStateOf(prefs.dialOut) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.dial_out), Modifier.weight(1f))
                Switch(dialOut, { dialOut = it; prefs.dialOut = it; DebugLog.log("settings: dial out $it") })
            }
            if (prefs.dashboardUrl.isNotEmpty()) SecondaryButton(stringResource(R.string.open_dashboard), {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prefs.dashboardUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
            SecondaryButton(stringResource(R.string.redo_setup), onRedoSetup)
            TextButton(onClose) { Text(stringResource(R.string.back)) }
        }
        SettingsPage.LOG -> DebugLogScreen(onBack = { page = SettingsPage.MENU })
        SettingsPage.MERGE_TEST -> MergeTestScreen(onBack = { page = SettingsPage.MENU })
    }
}

@Composable
fun LogView(modifier: Modifier = Modifier, filter: (DebugLog.Entry) -> Boolean = { true }) {
    val entries by DebugLog.entries.collectAsState()
    val shown = entries.filter(filter)
    val state = rememberLazyListState()
    LaunchedEffect(shown.size) { if (shown.isNotEmpty()) state.scrollToItem(shown.size - 1) }
    LazyColumn(modifier.background(Color(0xFF111111)).padding(8.dp), state = state) {
        items(shown) { e -> Text(DebugLog.format(e), color = Color(0xFFD6FFD6), fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    }
}

@Composable
fun DebugLogScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.debug_log), style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onBack) { Text(stringResource(R.string.back)) }
            TextButton({
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, DebugLog.asText())
                ctx.startActivity(Intent.createChooser(send, "Kavach log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(stringResource(R.string.share_log)) }
            TextButton({ DebugLog.clear() }) { Text(stringResource(R.string.clear)) }
        }
        LogView(Modifier.fillMaxWidth().weight(1f))
    }
}

/**
 * Owner's first real-phone test: call any number, answer on the other phone, and watch
 * Kavach call its line and try the merge, step by step.
 */
@Composable
fun MergeTestScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var number by remember { mutableStateOf("") }
    val calls by CallRepo.ui.collectAsState()
    val protection by CallRepo.protection.collectAsState()
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.merge_test), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.merge_test_body), style = MaterialTheme.typography.bodyMedium)
        if (prefs.kavachLine.isEmpty()) Text("Kavach line number is not set: register first (set KAVACH_LINE_NUMBER on the server).", color = DangerRed)
        OutlinedTextField(
            number, { number = it }, label = { Text(stringResource(R.string.number)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
        )
        BigButton(stringResource(R.string.call), {
            MergeTest.pendingNumber = number
            DebugLog.log("merge test: calling $number, Kavach line ${prefs.kavachLine}, auto-merge ${prefs.autoMerge}")
            placeCall(ctx, number)
        }, enabled = number.isNotBlank() && prefs.kavachLine.isNotEmpty())
        Text(
            "Calls: " + calls.joinToString { "${it.id} ${stateName(it.state)}${if (it.isConference) " (conference)" else ""}${if (it.isKavachLine) " (Kavach)" else ""}" }.ifEmpty { "none" } +
                "   Protection: ${if (protection.active) protection.mode else "off"}",
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onBack) { Text(stringResource(R.string.back)) }
        LogView(Modifier.fillMaxWidth().weight(1f)) { it.msg.startsWith("merge") || it.msg.startsWith("call") || it.msg.startsWith("protect") }
    }
}
