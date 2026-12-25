package app.kavach.guard.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.text.format.DateUtils
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.R
import app.kavach.guard.core.Dialer
import app.kavach.guard.core.LogGroup
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.data.CallHistory
import app.kavach.guard.data.Contacts
import app.kavach.guard.data.Prefs
import app.kavach.guard.data.ProtectedCalls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun Ico(@DrawableRes id: Int, label: String? = null, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), label, modifier, tint)

fun Modifier.statusBarPad() = statusBarsPadding()

private val AvatarColors = listOf(
    Color(0xFF00796B), Color(0xFF3367D6), Color(0xFF8E44AD), Color(0xFFC2185B), Color(0xFFB4530A), Color(0xFF546E7A), Color(0xFF2E7D32), Color(0xFF5E57C7),
)

/** Photo, else first letter, else a person icon. */
@Composable
fun Avatar(name: String?, key: String, photo: String?, size: Dp = 46.dp) {
    val ctx = LocalContext.current
    val image by produceState<ImageBitmap?>(null, photo) {
        value = photo?.let {
            withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openInputStream(Uri.parse(it))?.use { s -> BitmapFactory.decodeStream(s)?.asImageBitmap() }
                } catch (_: Exception) { null }
            }
        }
    }
    val letter = name?.let { Dialer.initials(it) }.orEmpty()
    val color = if (letter.isEmpty()) Color(0xFF6B7774) else AvatarColors[Math.floorMod((name ?: key).hashCode(), AvatarColors.size)]
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        val img = image
        when {
            img != null -> Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            letter.isNotEmpty() -> Text(letter, color = Color.White, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Medium)
            else -> Ico(R.drawable.ic_contacts_fill, null, Modifier.size(size * 0.56f), Color.White)
        }
    }
}

@Composable
fun Empty(@DrawableRes icon: Int, text: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Ico(icon, null, Modifier.padding(top = 48.dp, bottom = 16.dp).size(56.dp), MaterialTheme.colorScheme.outline)
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        if (button != null) Button(onClick, Modifier.padding(top = 16.dp)) { Text(button) }
    }
}

/** Contacts and call history, reloaded whenever Android changes them. */
data class PhoneData(
    val loaded: Boolean = false,
    val people: List<Contacts.Person> = emptyList(),
    val history: List<LogGroup> = emptyList(),
    val results: List<ProtectedCalls.Result> = emptyList(),
    val canReadHistory: Boolean = true,
) {
    private val byTail = HashMap<String, Contacts.Person>().also { m ->
        for (p in people) for (n in p.numbers) m.putIfAbsent(PhoneNumbers.tail(n), p)
    }

    fun personFor(number: String): Contacts.Person? = if (number.isBlank()) null else byTail[PhoneNumbers.tail(number)]
}

@Composable
fun rememberPhoneData(resumeTick: Int): PhoneData {
    val ctx = LocalContext.current
    var data by remember { mutableStateOf(PhoneData()) }
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(resumeTick) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { version++ }
        }
        for (uri in listOf(CallLog.Calls.CONTENT_URI, ContactsContract.Contacts.CONTENT_URI)) {
            try { ctx.contentResolver.registerContentObserver(uri, true, observer) } catch (_: SecurityException) { /* not allowed yet */ }
        }
        onDispose { ctx.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(version, resumeTick) {
        if (data.loaded) delay(250) // Android reports one call as several changes
        data = withContext(Dispatchers.IO) {
            PhoneData(
                true, Contacts.people(ctx), Dialer.group(CallHistory.recent(ctx), Prefs(ctx).kavachLine),
                ProtectedCalls.all(ctx), CallHistory.canRead(ctx),
            )
        }
    }
    return data
}

fun pretty(number: String): String = PhoneNumberUtils.formatNumber(number, "IN") ?: number

fun whenText(context: Context, at: Long): String =
    if (System.currentTimeMillis() - at < DateUtils.MINUTE_IN_MILLIS) context.getString(R.string.just_now)
    else if (DateUtils.isToday(at)) DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_TIME)
    else DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_SHOW_TIME)

/** Open another app's screen; say so if the phone has none. */
fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_app, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.no_app, Toast.LENGTH_SHORT).show()
    }
}

fun openMessage(context: Context, number: String) = open(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))

fun openAddContact(context: Context, number: String) = open(
    context,
    Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, number),
)

fun openNewContact(context: Context, number: String = "") = open(
    context,
    Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).putExtra(ContactsContract.Intents.Insert.PHONE, number),
)

fun openEditContact(context: Context, id: Long) = open(context, Intent(Intent.ACTION_EDIT, Contacts.uri(id)))

fun copyNumber(context: Context, number: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("number", number))
    Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
}

fun copiedNumber(context: Context): String {
    val text = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    return text.filter { it.isDigit() || it in "+*#" }.take(20)
}
