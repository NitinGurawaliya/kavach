@file:OptIn(ExperimentalFoundationApi::class)

package app.kavach.guard.ui

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.R
import app.kavach.guard.core.Dialer
import app.kavach.guard.core.LogCall
import app.kavach.guard.core.LogGroup
import app.kavach.guard.data.BlockList
import app.kavach.guard.data.CallHistory
import app.kavach.guard.data.Prefs
import app.kavach.guard.data.ProtectedCalls

private enum class Filter(val label: Int) { ALL(R.string.filter_all), MISSED(R.string.filter_missed), UNKNOWN(R.string.filter_unknown), SCAM(R.string.filter_scam) }

@Composable
fun RecentsTab(data: PhoneData, onProtection: () -> Unit, onDetail: (String) -> Unit) {
    val ctx = LocalContext.current
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(data.history.firstOrNull()?.first?.id) { CallHistory.markSeen(ctx) }

    val rows = remember(data, filter) {
        data.history.filter { g ->
            when (filter) {
                Filter.ALL -> true
                Filter.MISSED -> g.first.type == LogCall.Type.MISSED
                Filter.UNKNOWN -> data.personFor(g.number) == null
                Filter.SCAM -> g.calls.any { ProtectedCalls.find(data.results, it)?.level == "scam" }
            }
        }
    }
    val favourites = remember(data) { data.people.filter { it.starred } }

    LazyColumn(Modifier.fillMaxSize()) {
        item { ProtectionCard(data, onProtection) }
        if (favourites.isNotEmpty()) item {
            LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
                items(favourites, key = { it.id }) { p ->
                    Column(
                        Modifier.width(86.dp).clip(RoundedCornerShape(16.dp)).combinedClickable(onLongClick = { onDetail(p.numbers[0]) }) { placeCall(ctx, p.numbers[0]) }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Avatar(p.name, p.numbers[0], p.photo, 58.dp)
                        Text(p.name.substringBefore(' '), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (!data.canReadHistory) {
            item {
                Empty(R.drawable.ic_history, stringResource(R.string.history_permission), stringResource(R.string.allow)) {
                    ask.launch(arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG))
                }
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in Filter.entries) FilterChip(filter == f, { filter = f }, { Text(stringResource(f.label)) })
            }
        }
        if (data.loaded && rows.isEmpty()) item { Empty(R.drawable.ic_history, stringResource(if (filter == Filter.SCAM) R.string.no_scams else R.string.no_history)) }

        var day = ""
        for (g in rows) {
            val d = dayName(ctx, g.first.at)
            if (d != day) {
                day = d
                item(key = "day-$d") { Text(d, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            item(key = g.first.id) {
                RecentRow(g, data, open == g.first.id, { open = if (open == g.first.id) null else g.first.id }, { onDetail(g.number) })
            }
        }
        item { Box(Modifier.height(16.dp)) }
    }
}

private fun dayName(ctx: Context, at: Long): String = when {
    DateUtils.isToday(at) -> ctx.getString(R.string.today)
    DateUtils.isToday(at + DateUtils.DAY_IN_MILLIS) -> ctx.getString(R.string.yesterday)
    else -> ctx.getString(R.string.older)
}

@Composable
private fun ProtectionCard(data: PhoneData, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val on = Prefs(ctx).protectionReady && isDefaultDialer(ctx)
    val stopped = data.results.count { it.cut }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
        color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        contentColor = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Ico(if (on) R.drawable.ic_shield else R.drawable.ic_warning, null, Modifier.size(30.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(stringResource(if (on) R.string.home_protected else R.string.home_not_protected), style = MaterialTheme.typography.titleSmall)
                Text(
                    if (!on) stringResource(R.string.tap_to_fix)
                    else if (stopped > 0) ctx.resources.getQuantityString(R.plurals.scams_stopped, stopped, stopped)
                    else stringResource(R.string.unknown_checked),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Ico(R.drawable.ic_chevron)
        }
    }
}

@Composable
private fun RecentRow(g: LogGroup, data: PhoneData, open: Boolean, onToggle: () -> Unit, onDetail: () -> Unit) {
    val ctx = LocalContext.current
    val person = data.personFor(g.number)
    val call = g.first
    val missed = call.type == LogCall.Type.MISSED
    val result = ProtectedCalls.find(data.results, call)
    var blocked by remember(open) { mutableStateOf(open && BlockList.isBlocked(ctx, g.number)) }
    Column(Modifier.fillMaxWidth().background(if (open) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 18.dp, end = 8.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(person?.name, g.number, person?.photo)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                val title = person?.name ?: if (g.number.isEmpty()) stringResource(R.string.private_number) else pretty(g.number)
                Text(
                    if (g.calls.size > 1) "$title (${g.calls.size})" else title,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CallTypeIcon(call.type)
                    Text(whenText(ctx, call.at), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (result != null && result.level != "safe") ResultTag(result)
            }
            if (g.number.isNotEmpty()) IconButton({ placeCall(ctx, g.number) }) { Ico(R.drawable.ic_call, stringResource(R.string.call), tint = MaterialTheme.colorScheme.primary) }
        }
        if (open) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                if (g.number.isNotEmpty()) {
                    SmallAction(R.drawable.ic_message, stringResource(R.string.message)) { openMessage(ctx, g.number) }
                    if (person == null) SmallAction(R.drawable.ic_person_add, stringResource(R.string.add_contact)) { openAddContact(ctx, g.number) }
                    SmallAction(R.drawable.ic_block, stringResource(if (blocked) R.string.unblock else R.string.block)) { if (BlockList.set(ctx, g.number, !blocked)) blocked = !blocked }
                    SmallAction(R.drawable.ic_info, stringResource(R.string.details), onDetail)
                }
                SmallAction(R.drawable.ic_delete, stringResource(R.string.delete)) { CallHistory.delete(ctx, g.calls.map { it.id }) }
            }
        }
    }
}

@Composable
fun ResultTag(r: ProtectedCalls.Result) {
    val scam = r.level == "scam"
    Row(
        Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(if (scam) MaterialTheme.colorScheme.errorContainer else Color(0xFFFFE7B3)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (scam) MaterialTheme.colorScheme.onErrorContainer else Color(0xFF4A3300)
        Ico(R.drawable.ic_shield, null, Modifier.size(15.dp), ink)
        Text(stringResource(if (r.cut) R.string.tag_cut else if (scam) R.string.tag_scam else R.string.tag_caution), Modifier.padding(start = 5.dp), color = ink, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun CallTypeIcon(type: LogCall.Type) {
    val (icon, color) = when (type) {
        LogCall.Type.INCOMING -> R.drawable.ic_incoming to MaterialTheme.colorScheme.primary
        LogCall.Type.OUTGOING -> R.drawable.ic_outgoing to MaterialTheme.colorScheme.onSurfaceVariant
        LogCall.Type.MISSED -> R.drawable.ic_missed to MaterialTheme.colorScheme.error
        LogCall.Type.REJECTED -> R.drawable.ic_rejected to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Ico(icon, stringResource(typeName(type)), Modifier.size(17.dp), color)
}

fun typeName(type: LogCall.Type) = when (type) {
    LogCall.Type.INCOMING -> R.string.type_incoming
    LogCall.Type.OUTGOING -> R.string.type_outgoing
    LogCall.Type.MISSED -> R.string.type_missed
    LogCall.Type.REJECTED -> R.string.type_rejected
}

@Composable
fun SmallAction(icon: Int, label: String, onClick: () -> Unit) {
    Column(Modifier.widthIn(min = 64.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Ico(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun ContactsTab(data: PhoneData, onDetail: (String) -> Unit) {
    val ctx = LocalContext.current
    if (data.loaded && data.people.isEmpty()) return Empty(R.drawable.ic_contacts, stringResource(R.string.no_contacts), stringResource(R.string.new_contact)) { openNewContact(ctx) }
    val sections = remember(data) { data.people.groupBy { Dialer.initials(it.name).ifEmpty { "#" } } }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ActionRow(R.drawable.ic_person_add, stringResource(R.string.new_contact)) { openNewContact(ctx) } }
        for ((letter, people) in sections) {
            stickyHeader(key = "s-$letter") {
                Text(
                    letter, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(start = 22.dp, top = 10.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                )
            }
            items(people, key = { it.id }) { p ->
                PersonRow(p.name, p.numbers[0], p.photo, pretty(p.numbers[0]), onClick = { onDetail(p.numbers[0]) }, onCall = { placeCall(ctx, p.numbers[0]) })
            }
        }
    }
}

@Composable
fun KeypadTab(typed: String, onTyped: (String) -> Unit, data: PhoneData) {
    val ctx = LocalContext.current
    val matches = remember(typed, data) {
        if (typed.isEmpty()) emptyList()
        else data.people.flatMap { p -> p.numbers.map { p to it } }.filter { (p, n) -> Dialer.matchesKeypad(typed, p.name, n) }.take(20)
    }
    var menu by remember { mutableStateOf(false) }
    val tone = rememberDialTone()
    val call: () -> Unit = {
        if (typed.isEmpty()) data.history.firstOrNull { it.first.type == LogCall.Type.OUTGOING }?.let { onTyped(it.number) }
        else if (dialOrCode(ctx, typed)) onTyped("")
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().statusBarPad()) {
            items(matches) { (p, n) -> PersonRow(p.name, n, p.photo, pretty(n), onClick = { onTyped(n.filterNot { it.isWhitespace() }) }, onCall = { placeCall(ctx, n) }) }
            if (typed.length >= 3 && matches.isEmpty()) {
                item { ActionRow(R.drawable.ic_person_add, stringResource(R.string.add_to_contacts)) { openAddContact(ctx, typed) } }
                item { ActionRow(R.drawable.ic_message, stringResource(R.string.send_message)) { openMessage(ctx, typed) } }
            }
        }
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(58.dp).combinedClickable(onLongClick = { menu = true }) { }, contentAlignment = Alignment.Center) {
                    val shown = if (typed.any { it in "*#" }) typed else pretty(typed)
                    Text(shown, fontSize = if (shown.length > 16) 24.sp else 34.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis, textAlign = TextAlign.Center)
                    DropdownMenu(menu, { menu = false }) {
                        if (typed.isNotEmpty()) DropdownMenuItem({ Text(stringResource(R.string.copy_number)) }, { menu = false; copyNumber(ctx, typed) })
                        DropdownMenuItem({ Text(stringResource(R.string.paste)) }, { menu = false; copiedNumber(ctx).takeIf { it.isNotEmpty() }?.let(onTyped) })
                    }
                }
                KeyGrid(
                    onKey = { tone(it); onTyped(typed + it) },
                    onLongKey = { k ->
                        when (k) {
                            '0' -> onTyped("$typed+")
                            '1' -> if (typed.isEmpty()) placeCall(ctx, Uri.fromParts("voicemail", "", null))
                            else -> { tone(k); onTyped(typed + k) }
                        }
                    },
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f))
                    Button(call, Modifier.height(62.dp).width(150.dp), shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = SafeGreen, contentColor = Color.White)) {
                        Ico(R.drawable.ic_call)
                        Text(stringResource(R.string.call_short), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (typed.isNotEmpty()) {
                            val label = stringResource(R.string.erase)
                            Box(
                                Modifier.size(56.dp).clip(CircleShape).semantics { contentDescription = label }.combinedClickable(onLongClick = { onTyped("") }) { onTyped(typed.dropLast(1)) },
                                contentAlignment = Alignment.Center,
                            ) { Ico(R.drawable.ic_backspace, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }
}

/** Codes such as *#06# are for the phone itself; everything else is a call. */
private fun dialOrCode(ctx: Context, typed: String): Boolean {
    if ('#' in typed || '*' in typed) {
        try {
            if (ctx.getSystemService(TelecomManager::class.java).handleMmi(typed)) return true
        } catch (_: SecurityException) { /* not the default phone app: dial it */ }
    }
    placeCall(ctx, typed)
    return true
}

private val KEYS = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")

@Composable
fun KeyGrid(onKey: (Char) -> Unit, onLongKey: (Char) -> Unit = onKey) {
    val haptic = LocalHapticFeedback.current
    for (row in KEYS.chunked(3)) {
        Row(Modifier.fillMaxWidth()) {
            for ((k, letters) in row) {
                Column(
                    Modifier.weight(1f).height(64.dp).clip(CircleShape).combinedClickable(onLongClick = { onLongKey(k[0]) }) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKey(k[0])
                    },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Text(k, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Normal)
                    if (letters.isNotEmpty()) Text(letters, fontSize = 12.sp, lineHeight = 14.sp, letterSpacing = 1.sp, color = LocalContentColor.current.copy(alpha = 0.7f))
                }
            }
        }
    }
}

/** The short key sound, if the phone has keypad tones switched on. */
@Composable
fun rememberDialTone(): (Char) -> Unit {
    val ctx = LocalContext.current
    val gen = remember {
        val on = Settings.System.getInt(ctx.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1
        try { if (on) ToneGenerator(AudioManager.STREAM_DTMF, 70) else null } catch (_: RuntimeException) { null }
    }
    DisposableEffect(gen) { onDispose { gen?.release() } }
    return { k ->
        val tone = when (k) {
            '*' -> ToneGenerator.TONE_DTMF_S
            '#' -> ToneGenerator.TONE_DTMF_P
            else -> ToneGenerator.TONE_DTMF_0 + (k - '0')
        }
        gen?.startTone(tone, 120)
    }
}
