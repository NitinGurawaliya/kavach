package app.kavach.guard.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.R
import app.kavach.guard.data.Contacts
import app.kavach.guard.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The parent's home screen: a big shield status, a big keypad and the contacts list.
 * Long-press the shield opens the child's settings (with a PIN, if an older setup set one).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(initialNumber: String, onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var tab by remember { mutableIntStateOf(0) }
    var askPin by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        val protectedNow = prefs.protectionReady && isDefaultDialer(ctx)
        Row(
            Modifier.fillMaxWidth().background(if (protectedNow) SafeGreen else CautionAmber)
                .combinedClickable(onClick = {}, onLongClick = { if (prefs.pin.isEmpty()) onOpenSettings() else askPin = true })
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("🛡️", fontSize = 40.sp)
            Spacer(Modifier.padding(6.dp))
            Text(
                if (protectedNow) stringResource(R.string.home_protected) else stringResource(R.string.home_not_protected),
                color = Color.White, style = MaterialTheme.typography.titleLarge,
            )
        }
        TabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.tab_keypad), style = MaterialTheme.typography.titleLarge) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.tab_contacts), style = MaterialTheme.typography.titleLarge) })
        }
        if (tab == 0) Keypad(initialNumber) else ContactList()
    }

    if (askPin) PinDialog(prefs.pin, onOk = { askPin = false; onOpenSettings() }, onDismiss = { askPin = false })
}

@Composable
fun Keypad(initial: String) {
    val ctx = LocalContext.current
    var number by remember(initial) { mutableStateOf(initial) }
    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            number.ifEmpty { " " }, fontSize = 38.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
        for (row in keys.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (k in row) {
                    Box(
                        Modifier.weight(1f).aspectRatio(1.6f).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF1EFEA))
                            .clickable { number += k },
                        contentAlignment = Alignment.Center,
                    ) { Text(k, fontSize = 34.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFE5E1D8))
                    .clickable { number = number.dropLast(1) },
                contentAlignment = Alignment.Center,
            ) { Text("⌫", fontSize = 30.sp) }
            Box(
                Modifier.weight(2f).height(72.dp).clip(CircleShape).background(SafeGreen)
                    .clickable(enabled = number.isNotEmpty()) { placeCall(ctx, number) },
                contentAlignment = Alignment.Center,
            ) { Text("📞 " + stringResource(R.string.call), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
fun ContactList() {
    val ctx = LocalContext.current
    var contacts by remember { mutableStateOf<List<Contacts.Contact>?>(null) }
    LaunchedEffect(Unit) { contacts = withContext(Dispatchers.IO) { Contacts.all(ctx) } }
    val list = contacts ?: return
    if (list.isEmpty()) {
        Text(stringResource(R.string.no_contacts), Modifier.padding(20.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list) { c ->
            Row(
                Modifier.fillMaxWidth().clickable { placeCall(ctx, c.number) }.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, style = MaterialTheme.typography.titleLarge)
                    Text(c.number, style = MaterialTheme.typography.bodyMedium, color = Color.DarkGray)
                }
                Text("📞", fontSize = 30.sp)
            }
            HorizontalDivider()
        }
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
                if (wrong) Text(stringResource(R.string.wrong_pin), color = DangerRed)
            }
        },
        confirmButton = {
            TextButton({ if (expected.isEmpty() || pin == expected) onOk() else wrong = true }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    )
}
