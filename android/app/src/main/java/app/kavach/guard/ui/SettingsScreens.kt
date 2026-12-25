@file:OptIn(ExperimentalMaterial3Api::class)

package app.kavach.guard.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import app.kavach.guard.signals.SignalSampler
import app.kavach.guard.telecom.CallRepo
import app.kavach.guard.telecom.MergeTest
import app.kavach.guard.telecom.SimCards
import app.kavach.guard.telecom.stateName

enum class SettingsPage { MENU, LOG, MERGE_TEST }

@Composable
fun SettingsScreen(resumeTick: Int, onClose: () -> Unit, onRedoSetup: () -> Unit, onLanguage: () -> Unit) {
    var page by remember { mutableStateOf(SettingsPage.MENU) }
    val back = { if (page == SettingsPage.MENU) onClose() else page = SettingsPage.MENU }
    BackHandler { back() }
    val title = when (page) {
        SettingsPage.MENU -> R.string.settings
        SettingsPage.LOG -> R.string.debug_log
        SettingsPage.MERGE_TEST -> R.string.merge_test
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(title)) }, navigationIcon = { IconButton(back) { Ico(R.drawable.ic_back, stringResource(R.string.back)) } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when (page) {
                SettingsPage.MENU -> SettingsMenu(resumeTick, { page = it }, onRedoSetup, onLanguage)
                SettingsPage.LOG -> DebugLogScreen()
                SettingsPage.MERGE_TEST -> MergeTestScreen()
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun SettingsMenu(resumeTick: Int, go: (SettingsPage) -> Unit, onRedoSetup: () -> Unit, onLanguage: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val usage = remember(resumeTick) { SignalSampler.hasUsageAccess(ctx) }
    val sim = remember { SimCards.list(ctx).firstOrNull { it.id == prefs.simId }?.label.orEmpty() }
    var auto by remember { mutableStateOf(prefs.autoMerge) }
    var dialOut by remember { mutableStateOf(prefs.dialOut) }
    val telecom = ctx.getSystemService(TelecomManager::class.java)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Group(R.string.set_protection)
        Setting(R.drawable.ic_shield, stringResource(R.string.auto_merge), stringResource(R.string.auto_merge_sub), checked = auto) {
            auto = !auto; prefs.autoMerge = auto; DebugLog.log("settings: auto-merge $auto")
        }
        Setting(R.drawable.ic_alert, stringResource(R.string.child_title), pretty(prefs.childWhatsapp), onClick = onRedoSetup)
        Setting(R.drawable.ic_sim, stringResource(R.string.sim_title), sim.ifEmpty { stringResource(R.string.any_sim) }, onClick = onRedoSetup)
        if (prefs.dashboardUrl.isNotEmpty()) Setting(R.drawable.ic_dashboard, stringResource(R.string.open_dashboard), stringResource(R.string.open_dashboard_sub)) {
            open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(prefs.dashboardUrl)))
        }
        if (!usage) Setting(R.drawable.ic_warning, stringResource(R.string.usage_button), stringResource(R.string.usage_optional)) {
            open(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        Group(R.string.set_calls)
        Setting(R.drawable.ic_block, stringResource(R.string.blocked_numbers)) { open(ctx, telecom.createManageBlockedNumbersIntent()) }
        Setting(R.drawable.ic_call, stringResource(R.string.sim_settings), stringResource(R.string.sim_settings_sub)) { open(ctx, Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)) }
        Setting(R.drawable.ic_music, stringResource(R.string.sounds)) { open(ctx, Intent(Settings.ACTION_SOUND_SETTINGS)) }
        Setting(R.drawable.ic_language, stringResource(R.string.language), stringResource(if (prefs.language == "en") R.string.english else R.string.hindi)) {
            prefs.language = if (prefs.language == "en") "hi" else "en"
            onLanguage()
        }

        Group(R.string.set_advanced)
        Setting(R.drawable.ic_lab, stringResource(R.string.merge_test)) { go(SettingsPage.MERGE_TEST) }
        Setting(R.drawable.ic_bug, stringResource(R.string.debug_log)) { go(SettingsPage.LOG) }
        Setting(R.drawable.ic_outgoing, stringResource(R.string.dial_out), checked = dialOut) {
            dialOut = !dialOut; prefs.dialOut = dialOut; DebugLog.log("settings: dial out $dialOut")
        }
        Setting(R.drawable.ic_restart, stringResource(R.string.redo_setup), onClick = onRedoSetup)
    }
}

@Composable
private fun Group(title: Int) = Text(
    stringResource(title), Modifier.padding(start = 24.dp, top = 22.dp, bottom = 6.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun Setting(icon: Int, title: String, sub: String = "", checked: Boolean? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Ico(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (checked != null) Switch(checked, { onClick() })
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
fun DebugLogScreen() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
fun MergeTestScreen() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var number by remember { mutableStateOf("") }
    val calls by CallRepo.ui.collectAsState()
    val protection by CallRepo.protection.collectAsState()
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        LogView(Modifier.fillMaxWidth().weight(1f)) { it.msg.startsWith("merge") || it.msg.startsWith("call") || it.msg.startsWith("protect") }
    }
}
