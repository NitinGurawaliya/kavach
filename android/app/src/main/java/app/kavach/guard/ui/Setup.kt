package app.kavach.guard.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.kavach.guard.R
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import app.kavach.guard.net.ServerApi
import app.kavach.guard.signals.SignalSampler
import app.kavach.guard.telecom.CallRepo
import app.kavach.guard.telecom.SimCards
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Allow (Android's own prompts) -> SIM + child's number -> done. */
enum class SetupStep { ALLOW, DETAILS, DONE }

/** Call history and favourites. Protection works without them, so setup does not insist. */
private val OPTIONAL_PERMISSIONS = listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG, Manifest.permission.WRITE_CONTACTS)

val RUNTIME_PERMISSIONS = buildList {
    add(Manifest.permission.CALL_PHONE)
    add(Manifest.permission.READ_PHONE_STATE)
    add(Manifest.permission.READ_PHONE_NUMBERS)
    add(Manifest.permission.READ_CONTACTS)
    addAll(OPTIONAL_PERMISSIONS)
    if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

fun isDefaultDialer(context: Context): Boolean =
    context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

fun allPermissionsGranted(context: Context) =
    RUNTIME_PERMISSIONS.filter { it !in OPTIONAL_PERMISSIONS }.all { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

private fun ready(context: Context) = isDefaultDialer(context) && allPermissionsGranted(context)

/** Place a call through Telecom (we are the default dialer). */
fun placeCall(context: Context, number: String) = placeCall(context, Uri.fromParts("tel", number, null))

fun placeCall(context: Context, uri: Uri) {
    try {
        context.getSystemService(TelecomManager::class.java).placeCall(uri, Bundle())
    } catch (e: SecurityException) {
        DebugLog.log("placeCall refused: ${e.message}")
    }
}

@Composable
fun SetupFlow(resumeTick: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var step by remember { mutableStateOf(if (ready(ctx)) SetupStep.DETAILS else SetupStep.ALLOW) }

    when (step) {
        SetupStep.ALLOW -> AllowStep(resumeTick) { step = SetupStep.DETAILS }
        SetupStep.DETAILS -> DetailsStep(prefs) { step = SetupStep.DONE }
        SetupStep.DONE -> {
            val usage = remember(resumeTick) { SignalSampler.hasUsageAccess(ctx) }
            Page {
                Hero(SafeGreen)
                Text(stringResource(R.string.home_protected), style = MaterialTheme.typography.headlineLarge, color = SafeGreen)
                Text(stringResource(R.string.done_body))
                BigButton(stringResource(R.string.finish), onDone, color = SafeGreen)
                if (!usage) {
                    Text(stringResource(R.string.usage_optional), style = MaterialTheme.typography.bodyMedium)
                    SecondaryButton(stringResource(R.string.usage_button), {
                        ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    })
                }
            }
        }
    }
}

@Composable
private fun Hero(color: Color) = Box(Modifier.padding(top = 24.dp).size(88.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
    Ico(R.drawable.ic_shield, null, Modifier.size(50.dp), Color.White)
}

/** One button: Android asks for the permissions, then to make Kavach the phone app. */
@Composable
private fun AllowStep(resumeTick: Int, onReady: () -> Unit) {
    val ctx = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    fun check() {
        if (ready(ctx)) onReady() else refused = true
    }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        DebugLog.log("setup: dialer role ${if (isDefaultDialer(ctx)) "granted" else "not granted"}")
        check()
    }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        DebugLog.log("setup: permissions $it")
        if (isDefaultDialer(ctx)) check()
        else role.launch(ctx.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER))
    }
    // Back from Android's settings with everything allowed.
    LaunchedEffect(resumeTick) { if (ready(ctx)) onReady() }

    Page {
        Hero(MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.welcome_body), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.allow_body))
        BigButton(stringResource(R.string.start_setup), { perms.launch(RUNTIME_PERMISSIONS) })
        if (refused) {
            Text(stringResource(R.string.allow_needed), color = MaterialTheme.colorScheme.error)
            // Android stops showing a prompt after two refusals; the settings page still works.
            SecondaryButton(stringResource(R.string.open_app_settings), {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            })
        }
    }
}

@Composable
private fun DetailsStep(prefs: Prefs, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sims = remember { SimCards.list(ctx) }
    var simId by rememberSaveable { mutableStateOf((sims.firstOrNull { it.id == prefs.simId } ?: sims.singleOrNull())?.id.orEmpty()) }
    var child by rememberSaveable { mutableStateOf(prefs.childWhatsapp) }
    var typedParent by rememberSaveable { mutableStateOf("") }
    var lang by rememberSaveable { mutableStateOf(prefs.language) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    val sim = sims.firstOrNull { it.id == simId }
    val simPicked = sim != null || sims.isEmpty()
    // The server matches Kavach's line to this family by the parent's number.
    val askParent = simPicked && sim?.number.isNullOrEmpty()
    val parent = if (askParent) PhoneNumbers.normalize(typedParent) else sim?.number.orEmpty()
    val valid = simPicked && parent.isNotEmpty() && PhoneNumbers.normalize(child).isNotEmpty()
    val phone = KeyboardOptions(keyboardType = KeyboardType.Phone)

    Page {
        if (sims.isNotEmpty()) {
            Text(stringResource(R.string.sim_title), style = MaterialTheme.typography.headlineMedium)
            for (s in sims) {
                Row(
                    Modifier.fillMaxWidth().selectable(selected = s.id == simId, role = Role.RadioButton) { simId = s.id }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.id == simId, onClick = null)
                    Text(
                        if (s.number.isEmpty()) s.label else "${s.label}\n${s.number}",
                        Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
        }
        if (askParent) {
            OutlinedTextField(typedParent, { typedParent = it }, label = { Text(stringResource(R.string.parent_phone)) }, keyboardOptions = phone, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Text(stringResource(R.string.child_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(child, { child = it }, label = { Text(stringResource(R.string.child_whatsapp)) }, keyboardOptions = phone, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(lang == "hi", { lang = "hi" }, label = { Text(stringResource(R.string.hindi)) })
            FilterChip(lang == "en", { lang = "en" }, label = { Text(stringResource(R.string.english)) })
        }
        Text(stringResource(R.string.consent_body))
        if (failed) Text(stringResource(R.string.register_failed), color = MaterialTheme.colorScheme.error)
        BigButton(stringResource(if (busy) R.string.register_busy else R.string.consent_agree), {
            busy = true
            failed = false
            prefs.simId = simId
            prefs.parentPhone = parent
            prefs.childWhatsapp = PhoneNumbers.normalize(child)
            prefs.language = lang
            // Setup no longer asks for names; these read naturally in the alerts and on the cut screen.
            prefs.childName = if (lang == "en") "Your family" else "परिवार"
            prefs.parentName = "your parent"
            prefs.consentAt = Instant.now().toString()
            scope.launch {
                val reg = withContext(Dispatchers.IO) { ServerApi(prefs).register() }
                if (reg != null) {
                    prefs.familyId = reg.familyId
                    prefs.deviceToken = reg.deviceToken
                    prefs.kavachLine = reg.kavachLineNumber
                    prefs.dashboardUrl = reg.dashboardUrl
                    CallRepo.kavachLine = reg.kavachLineNumber
                    prefs.setupDone = true
                    DebugLog.log("setup: done, family ${reg.familyId}, ${sim?.label ?: "no SIM listed"}, Kavach line ${reg.kavachLineNumber.ifEmpty { "(not set on server!)" }}")
                    onDone()
                } else {
                    failed = true
                }
                busy = false
            }
        }, enabled = valid && !busy, color = SafeGreen)
    }
}
