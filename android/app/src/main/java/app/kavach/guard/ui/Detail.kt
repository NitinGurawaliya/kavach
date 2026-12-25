@file:OptIn(ExperimentalMaterial3Api::class)

package app.kavach.guard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.kavach.guard.R
import app.kavach.guard.core.Dialer
import app.kavach.guard.data.BlockList
import app.kavach.guard.data.CallHistory
import app.kavach.guard.data.Contacts
import app.kavach.guard.data.ProtectedCalls

/** One person or number: call, message, favourite, block, and every call with them. */
@Composable
fun DetailScreen(number: String, data: PhoneData, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val person = data.personFor(number)
    val numbers = person?.numbers ?: listOf(number)
    val calls = remember(data, number) { data.history.flatMap { it.calls }.filter { c -> numbers.any { Dialer.sameNumber(it, c.number) } } }
    var blocked by remember(number) { mutableStateOf(BlockList.isBlocked(ctx, number)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onBack) { Ico(R.drawable.ic_back, stringResource(R.string.back)) } },
                actions = {
                    if (person != null) {
                        IconButton({ Contacts.setStarred(ctx, person.id, !person.starred) }) {
                            Ico(if (person.starred) R.drawable.ic_star_fill else R.drawable.ic_star, stringResource(R.string.favourite), tint = if (person.starred) CautionAmber else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ openEditContact(ctx, person.id) }) { Ico(R.drawable.ic_edit, stringResource(R.string.edit)) }
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(person?.name, number, person?.photo, 104.dp)
                    Text(person?.name ?: pretty(number), Modifier.padding(top = 14.dp), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    if (person == null) Text(stringResource(R.string.not_in_contacts), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        SmallAction(R.drawable.ic_call, stringResource(R.string.call)) { placeCall(ctx, number) }
                        SmallAction(R.drawable.ic_message, stringResource(R.string.message)) { openMessage(ctx, number) }
                        if (person == null) SmallAction(R.drawable.ic_person_add, stringResource(R.string.add_contact)) { openAddContact(ctx, number) }
                        SmallAction(R.drawable.ic_copy, stringResource(R.string.copy)) { copyNumber(ctx, number) }
                    }
                }
            }
            if (person != null) {
                items(numbers) { n -> ActionRow(R.drawable.ic_call, pretty(n)) { placeCall(ctx, n) } }
            }
            item {
                ActionRow(R.drawable.ic_block, stringResource(if (blocked) R.string.unblock_number else R.string.block_number), MaterialTheme.colorScheme.error) {
                    if (BlockList.set(ctx, number, !blocked)) blocked = !blocked
                }
            }
            if (calls.isNotEmpty()) {
                item {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(stringResource(R.string.call_history), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(calls, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CallTypeIcon(c.type)
                        Column(Modifier.weight(1f).padding(start = 26.dp)) {
                            Text(stringResource(typeName(c.type)), style = MaterialTheme.typography.bodyLarge)
                            Text(whenText(ctx, c.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ProtectedCalls.find(data.results, c)?.takeIf { it.level != "safe" }?.let { ResultTag(it) }
                        }
                        if (c.seconds > 0) Text(Dialer.duration(c.seconds), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item { ActionRow(R.drawable.ic_delete, stringResource(R.string.delete_history)) { CallHistory.delete(ctx, calls.map { it.id }) } }
            }
        }
    }
}
