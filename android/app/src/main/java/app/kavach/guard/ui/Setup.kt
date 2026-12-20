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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.kavach.guard.R
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import app.kavach.guard.data.Speaker
import app.kavach.guard.net.ServerApi
import app.kavach.guard.signals.SignalSampler
import app.kavach.guard.telecom.CallRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

enum class SetupStep { WELCOME, DETAILS, CONSENT, ROLE, PERMS, REGISTER, TEST, PIN, DONE }

val RUNTIME_PERMISSIONS = buildList {
    add(Manifest.permission.CALL_PHONE)
    add(Manifest.permission.READ_PHONE_STATE)
    add(Manifest.permission.READ_CONTACTS)
    if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

fun isDefaultDialer(context: Context): Boolean =
    context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

fun allPermissionsGranted(context: Context) =
    RUNTIME_PERMISSIONS.all { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

fun consentText(childName: String) =
    "आपके बेटे/बेटी $childName आपकी फ़ोन कॉल्स को धोखे से बचाना चाहते हैं। अनजान नंबर की कॉल पर Kavach सुनेगा। आवाज़ सेव नहीं होगी। क्या आप सहमत हैं?"

/** Place a call through Telecom (we are the default dialer). */
fun placeCall(context: Context, number: String, extras: Bundle = Bundle()) {
    try {
        context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), extras)
    } catch (e: SecurityException) {
        DebugLog.log("placeCall refused: ${e.message}")
    }
}

@Composable
fun SetupFlow(resumeTick: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var step by remember { mutableStateOf(SetupStep.WELCOME) }
    val go = { s: SetupStep -> step = s }

    when (step) {
        SetupStep.WELCOME -> Page {
            Text("🛡️ " + stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.welcome_hi), style = MaterialTheme.typography.titleLarge)
            Text("1. " + stringResource(R.string.welcome_1))
            Text("2. " + stringResource(R.string.welcome_2))
            Text("3. " + stringResource(R.string.welcome_3))
            BigButton(stringResource(R.string.start_setup), { go(SetupStep.DETAILS) })
        }

        SetupStep.DETAILS -> DetailsStep(prefs, onBack = { go(SetupStep.WELCOME) }, onNext = { go(SetupStep.CONSENT) })

        SetupStep.CONSENT -> {
            val speaker = remember { Speaker(ctx) }
            DisposableEffect(Unit) {
                speaker.speak(consentText(prefs.childName))
                onDispose { speaker.shutdown() }
            }
            var refused by remember { mutableStateOf(false) }
            Page {
                Text(stringResource(R.string.consent_title), style = MaterialTheme.typography.headlineMedium)
                Text(consentText(prefs.childName), style = MaterialTheme.typography.headlineMedium)
                SecondaryButton(stringResource(R.string.consent_speak), { speaker.speak(consentText(prefs.childName)) })
                BigButton(stringResource(R.string.consent_agree), {
                    prefs.consentAt = Instant.now().toString()
                    DebugLog.log("setup: parent consent at ${prefs.consentAt}")
                    go(SetupStep.ROLE)
                }, color = SafeGreen)
                SecondaryButton(stringResource(R.string.consent_no), { prefs.consentAt = ""; refused = true })
                if (refused) Text(stringResource(R.string.consent_needed), color = DangerRed)
                TextButton({ go(SetupStep.DETAILS) }) { Text(stringResource(R.string.back)) }
            }
        }

        SetupStep.ROLE -> {
            var held by remember { mutableStateOf(isDefaultDialer(ctx)) }
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                held = isDefaultDialer(ctx)
                DebugLog.log("setup: dialer role ${if (held) "granted" else "not granted"}")
            }
            Page {
                Text(stringResource(R.string.role_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.role_body))
                if (held) Text(stringResource(R.string.role_done), color = SafeGreen, style = MaterialTheme.typography.titleLarge)
                else BigButton(stringResource(R.string.role_button), {
                    launcher.launch(ctx.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER))
                })
                BigButton(stringResource(R.string.next), { go(SetupStep.PERMS) }, enabled = held)
                TextButton({ go(SetupStep.PERMS) }) { Text(stringResource(R.string.skip)) }
            }
        }

        SetupStep.PERMS -> {
            var granted by remember { mutableStateOf(allPermissionsGranted(ctx)) }
            val usage = remember(resumeTick) { SignalSampler.hasUsageAccess(ctx) }
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                granted = allPermissionsGranted(ctx)
                DebugLog.log("setup: permissions $it")
            }
            Page {
                Text(stringResource(R.string.perms_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.perms_body))
                if (granted) Text(stringResource(R.string.perms_done), color = SafeGreen)
                else BigButton(stringResource(R.string.perms_button), { launcher.launch(RUNTIME_PERMISSIONS) })
                if (usage) Text(stringResource(R.string.usage_done), color = SafeGreen)
                else BigButton(stringResource(R.string.usage_button), {
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
                BigButton(stringResource(R.string.next), { go(SetupStep.REGISTER) })
            }
        }

        SetupStep.REGISTER -> {
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            var result by remember { mutableStateOf<Boolean?>(if (prefs.registered) true else null) }
            Page {
                Text(stringResource(R.string.register_title), style = MaterialTheme.typography.headlineMedium)
                Text(prefs.serverUrl, style = MaterialTheme.typography.bodyMedium)
                when (result) {
                    true -> Text(stringResource(R.string.register_done), color = SafeGreen)
                    false -> Text(stringResource(R.string.register_failed), color = DangerRed)
                    null -> Unit
                }
                if (result != true) BigButton(stringResource(if (busy) R.string.register_busy else R.string.register_button), {
                    busy = true
                    scope.launch {
                        val reg = withContext(Dispatchers.IO) { ServerApi(prefs).register() }
                        if (reg != null) {
                            prefs.familyId = reg.familyId
                            prefs.deviceToken = reg.deviceToken
                            prefs.kavachLine = reg.kavachLineNumber
                            prefs.dashboardUrl = reg.dashboardUrl
                            CallRepo.kavachLine = reg.kavachLineNumber
                            DebugLog.log("setup: registered family ${reg.familyId}, Kavach line ${reg.kavachLineNumber.ifEmpty { "(not set on server!)" }}")
                        }
                        result = reg != null
                        busy = false
                    }
                }, enabled = !busy)
                BigButton(stringResource(R.string.next), { go(SetupStep.TEST) }, enabled = result == true)
                TextButton({ go(SetupStep.DETAILS) }) { Text(stringResource(R.string.back)) }
            }
        }

        SetupStep.TEST -> {
            val scope = rememberCoroutineScope()
            Page {
                Text(stringResource(R.string.test_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.test_body, prefs.parentName))
                BigButton(stringResource(R.string.test_button), {
                    scope.launch {
                        // Tell the server first so the dashboard shows "Test call from …" and never alerts.
                        withContext(Dispatchers.IO) { ServerApi(prefs).startCall("", test = true) }
                        DebugLog.log("setup: test call to the Kavach line ${prefs.kavachLine}")
                        if (prefs.kavachLine.isNotEmpty()) placeCall(ctx, prefs.kavachLine)
                    }
                }, enabled = prefs.kavachLine.isNotEmpty())
                BigButton(stringResource(R.string.next), { go(SetupStep.PIN) })
            }
        }

        SetupStep.PIN -> {
            var pin by remember { mutableStateOf("") }
            Page {
                Text(stringResource(R.string.pin_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.pin_body))
                OutlinedTextField(
                    pin, { v -> pin = v.filter { it.isDigit() }.take(4) },
                    label = { Text(stringResource(R.string.pin_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                BigButton(stringResource(R.string.next), { prefs.pin = pin; go(SetupStep.DONE) }, enabled = pin.length == 4)
            }
        }

        SetupStep.DONE -> Page {
            Text("🛡️", style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.done_title, prefs.parentName), style = MaterialTheme.typography.headlineLarge, color = SafeGreen)
            Text(stringResource(R.string.done_body))
            BigButton(stringResource(R.string.finish), {
                prefs.setupDone = true
                DebugLog.log("setup: done; protection ready=${prefs.protectionReady}")
                onDone()
            }, color = SafeGreen)
        }
    }
}

@Composable
private fun DetailsStep(prefs: Prefs, onBack: () -> Unit, onNext: () -> Unit) {
    var childName by remember { mutableStateOf(prefs.childName) }
    var childWa by remember { mutableStateOf(prefs.childWhatsapp) }
    var parentName by remember { mutableStateOf(prefs.parentName) }
    var parentPhone by remember { mutableStateOf(prefs.parentPhone) }
    var lang by remember { mutableStateOf(prefs.language) }
    var server by remember { mutableStateOf(prefs.serverUrl) }
    var showAdvanced by remember { mutableStateOf(false) }
    val valid = childName.isNotBlank() && parentName.isNotBlank() &&
        PhoneNumbers.normalize(childWa).isNotEmpty() && PhoneNumbers.normalize(parentPhone).isNotEmpty()

    Page {
        Text(stringResource(R.string.details_title), style = MaterialTheme.typography.headlineMedium)
        val phone = KeyboardOptions(keyboardType = KeyboardType.Phone)
        OutlinedTextField(childName, { childName = it }, label = { Text(stringResource(R.string.child_name)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(childWa, { childWa = it }, label = { Text(stringResource(R.string.child_whatsapp)) }, keyboardOptions = phone, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(parentName, { parentName = it }, label = { Text(stringResource(R.string.parent_name)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(parentPhone, { parentPhone = it }, label = { Text(stringResource(R.string.parent_phone)) }, keyboardOptions = phone, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.alert_language))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(lang == "hi", { lang = "hi" }, label = { Text(stringResource(R.string.hindi)) })
            FilterChip(lang == "en", { lang = "en" }, label = { Text(stringResource(R.string.english)) })
        }
        TextButton({ showAdvanced = !showAdvanced }) { Text(stringResource(R.string.advanced)) }
        if (showAdvanced) {
            OutlinedTextField(server, { server = it.trim() }, label = { Text(stringResource(R.string.server_url)) }, modifier = Modifier.fillMaxWidth())
        }
        BigButton(stringResource(R.string.next), {
            prefs.childName = childName.trim()
            prefs.childWhatsapp = PhoneNumbers.normalize(childWa)
            prefs.parentName = parentName.trim()
            prefs.parentPhone = PhoneNumbers.normalize(parentPhone)
            prefs.language = lang
            prefs.serverUrl = server.trimEnd('/')
            onNext()
        }, enabled = valid)
        TextButton(onBack) { Text(stringResource(R.string.back)) }
    }
}

