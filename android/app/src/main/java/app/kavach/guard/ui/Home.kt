@file:OptIn(ExperimentalMaterial3Api::class)

package app.kavach.guard.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kavach.guard.R
import app.kavach.guard.core.Dialer
import app.kavach.guard.data.CallHistory
import app.kavach.guard.data.Prefs
import app.kavach.guard.telecom.CallRepo

enum class HomeTab { RECENTS, CONTACTS, KEYPAD }

/** A dial request from outside: a tel: link, or "Add call". [seq] makes the same number count twice. */
data class DialRequest(val seq: Int = 0, val number: String = "")

/** The phone app: Recents, Contacts and Keypad, with search on top, like Android's own. */
@Composable
fun HomeScreen(dial: DialRequest, resumeTick: Int, onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val prefs = remember { Prefs(ctx) }
    val data = rememberPhoneData(resumeTick)
    var tab by rememberSaveable { mutableStateOf(HomeTab.RECENTS) }
    var typed by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var detail by rememberSaveable { mutableStateOf<String?>(null) } // a phone number
    var askPin by remember { mutableStateOf(false) }

    LaunchedEffect(dial.seq) {
        if (dial.seq > 0) { typed = dial.number; tab = HomeTab.KEYPAD; detail = null; query = "" }
    }
    val settings = { if (prefs.pin.isEmpty()) onOpenSettings() else askPin = true }

    val shown = detail
    if (shown != null) {
        BackHandler { detail = null }
        DetailScreen(shown, data) { detail = null }
    } else {
        BackHandler(query.isNotEmpty() || tab != HomeTab.RECENTS) {
            if (query.isNotEmpty()) { query = ""; focus.clearFocus() } else tab = HomeTab.RECENTS
        }
        Scaffold(
            topBar = {
                Column {
                    ReturnToCall()
                    if (tab != HomeTab.KEYPAD) SearchBar(query, { query = it }, settings)
                }
            },
            bottomBar = {
                NavigationBar {
                    fun go(t: HomeTab) { tab = t; query = "" }
                    NavItem(tab == HomeTab.RECENTS, R.drawable.ic_history, R.drawable.ic_history_fill, stringResource(R.string.tab_recents)) { go(HomeTab.RECENTS) }
                    NavItem(tab == HomeTab.CONTACTS, R.drawable.ic_contacts, R.drawable.ic_contacts_fill, stringResource(R.string.tab_contacts)) { go(HomeTab.CONTACTS) }
                    NavItem(tab == HomeTab.KEYPAD, R.drawable.ic_dialpad, R.drawable.ic_dialpad, stringResource(R.string.tab_keypad)) { go(HomeTab.KEYPAD) }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                when {
                    query.isNotBlank() -> SearchResults(query, data) { detail = it }
                    tab == HomeTab.RECENTS -> RecentsTab(data, settings) { detail = it }
                    tab == HomeTab.CONTACTS -> ContactsTab(data) { detail = it }
                    else -> KeypadTab(typed, { typed = it }, data)
                }
            }
        }
    }
    if (askPin) PinDialog(prefs.pin, onOk = { askPin = false; onOpenSettings() }, onDismiss = { askPin = false })
}

@Composable
private fun RowScope.NavItem(on: Boolean, icon: Int, iconOn: Int, label: String, onClick: () -> Unit) =
    NavigationBarItem(on, onClick, icon = { Ico(if (on) iconOn else icon) }, label = { Text(label) })

/** While a call is running, a green bar leads back to it. */
@Composable
private fun ReturnToCall() {
    val calls by CallRepo.ui.collectAsState()
    if (calls.none { !it.isKavachLine && !it.isConference }) return
    val ctx = LocalContext.current
    Surface(color = SafeGreen, contentColor = Color.White) {
        Row(
            Modifier.fillMaxWidth().clickable { ctx.startActivity(Intent(ctx, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .statusBarPad().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Ico(R.drawable.ic_call)
            Text(stringResource(R.string.return_to_call), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    var menu by remember { mutableStateOf(false) }
    var askClear by remember { mutableStateOf(false) }
    val calls by CallRepo.ui.collectAsState()
    val base = if (calls.none { !it.isKavachLine && !it.isConference }) Modifier.statusBarPad() else Modifier
    Surface(
        base.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(Modifier.heightIn(min = 54.dp).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Ico(R.drawable.ic_search, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                if (query.isEmpty()) Text(stringResource(R.string.search_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    query, onQuery, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            }
            if (query.isNotEmpty()) {
                IconButton({ onQuery(""); focus.clearFocus() }) { Ico(R.drawable.ic_close, stringResource(R.string.clear_search)) }
            } else {
                Box {
                    IconButton({ menu = true }) { Ico(R.drawable.ic_more, stringResource(R.string.more)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.new_contact)) }, { menu = false; openNewContact(ctx) })
                        DropdownMenuItem({ Text(stringResource(R.string.clear_history)) }, { menu = false; askClear = true })
                        DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { menu = false; onSettings() })
                    }
                }
            }
        }
    }
    if (askClear) {
        AlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text(stringResource(R.string.clear_history)) },
            text = { Text(stringResource(R.string.clear_history_body)) },
            confirmButton = { TextButton({ askClear = false; CallHistory.clear(ctx) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ askClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SearchResults(query: String, data: PhoneData, onDetail: (String) -> Unit) {
    val ctx = LocalContext.current
    val people = remember(query, data) { data.people.filter { Dialer.matchesSearch(query, it.name, it.numbers) } }
    val others = remember(query, data) {
        data.history.filter { data.personFor(it.number) == null && Dialer.matchesSearch(query, "", listOf(it.number)) }.distinctBy { it.number }
    }
    val asNumber = query.filter { it.isDigit() || it == '+' }
    val canCall = asNumber.length >= 3 && query.none { it.isLetter() }
    if (people.isEmpty() && others.isEmpty() && !canCall) return Empty(R.drawable.ic_search, stringResource(R.string.no_results))
    LazyColumn(Modifier.fillMaxSize()) {
        items(people, key = { it.id }) { p ->
            PersonRow(p.name, p.numbers[0], p.photo, pretty(p.numbers[0]), onClick = { onDetail(p.numbers[0]) }, onCall = { placeCall(ctx, p.numbers[0]) })
        }
        items(others) { g -> PersonRow(null, g.number, null, whenText(ctx, g.first.at), onClick = { onDetail(g.number) }, onCall = { placeCall(ctx, g.number) }) }
        if (canCall) {
            item { ActionRow(R.drawable.ic_call, stringResource(R.string.call_number, pretty(asNumber))) { placeCall(ctx, asNumber) } }
            item { ActionRow(R.drawable.ic_person_add, stringResource(R.string.add_to_contacts)) { openAddContact(ctx, asNumber) } }
        }
    }
}

/** A person or number, with a call button on the right. */
@Composable
fun PersonRow(name: String?, number: String, photo: String?, subtitle: String, onClick: () -> Unit, onCall: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 18.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, number, photo)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(name ?: pretty(number), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onCall != null) IconButton(onCall) { Ico(R.drawable.ic_call, stringResource(R.string.call), tint = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
fun ActionRow(icon: Int, text: String, color: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 28.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Ico(icon, tint = if (color == MaterialTheme.colorScheme.onSurface) MaterialTheme.colorScheme.primary else color)
        Text(text, Modifier.padding(start = 26.dp), color = color, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun PinDialog(expected: String, onOk: () -> Unit, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.enter_pin)) },
        text = {
            Column {
                OutlinedTextField(
                    pin, { v -> pin = v.filter { it.isDigit() }.take(4); wrong = false },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (wrong) Text(stringResource(R.string.wrong_pin), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({ if (expected.isEmpty() || pin == expected) onOk() else wrong = true }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    )
}
