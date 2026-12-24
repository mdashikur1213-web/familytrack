package com.getleadexpo.familytrack

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { FamilyTrackApp() } } }
    }
}

@Composable
private fun FamilyTrackApp() {
    val context = LocalContext.current
    var signedIn by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf("My Android phone") }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var ownerConsent by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf(true) }
    var locationHistory by remember { mutableStateOf(true) }
    var deviceStatus by remember { mutableStateOf(true) }
    var alerts by remember { mutableStateOf(true) }
    var safeZones by remember { mutableStateOf(true) }
    var appUsage by remember { mutableStateOf(false) }
    var screenEvents by remember { mutableStateOf(false) }
    var usageAccess by remember { mutableStateOf(hasUsageAccess(context)) }
    var paired by remember { mutableStateOf(false) }

    fun launchTask(task: suspend () -> Unit) {
        busy = true
        error = ""
        message = ""
        (context as? ComponentActivity)?.lifecycleScope?.launch {
            try { task() } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally { busy = false }
        }
    }

    LaunchedEffect(Unit) {
        val session = runCatching {
            FamilyTrackSupabase.client.auth.currentSessionOrNull()
        }.getOrNull()
        signedIn = session != null
        val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
        val savedOwnerId = prefs.getString("owner_user_id", null)
        val savedDeviceId = prefs.getString("device_id", null)
        paired = session?.user?.id != null &&
            session.user.id == savedOwnerId &&
            !savedDeviceId.isNullOrBlank()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("FamilyTrack", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Family safety with clear consent and control.")
        if (!FamilyTrackSupabase.isConfigured) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Supabase setup required", fontWeight = FontWeight.Bold)
                    Text("Add SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY to local.properties. Never add a service-role key.")
                }
            }
        } else if (!signedIn) {
            Text("Device owner account", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(email, { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, modifier = Modifier.fillMaxWidth())
            Button(
                enabled = !busy && email.isNotBlank() && password.length >= 8,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    launchTask {
                        FamilyTrackSupabase.client.auth.signInWith(io.github.jan.supabase.auth.providers.builtin.Email) {
                            this.email = email.trim()
                            this.password = password
                        }
                        signedIn = true
                        val ownerId = FamilyTrackSupabase.client.auth.currentSessionOrNull()?.user?.id
                        val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                        paired = ownerId != null &&
                            prefs.getString("owner_user_id", null) == ownerId &&
                            !prefs.getString("device_id", null).isNullOrBlank()
                    }
                }
            ) { Text(if (busy) "Please wait…" else "Sign in") }
            OutlinedButton(
                enabled = !busy && email.isNotBlank() && password.length >= 8,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    launchTask {
                        FamilyTrackSupabase.client.auth.signUpWith(io.github.jan.supabase.auth.providers.builtin.Email) {
                            this.email = email.trim()
                            this.password = password
                        }
                        message = "Account request submitted. If email confirmation is enabled, verify your email before signing in."
                    }
                }
            ) { Text("Create account") }
        } else if (!paired) {
            Text("Connect this phone", style = MaterialTheme.typography.titleLarge)
            Text("Only the device owner should complete this step. Review every category before agreeing.")
            OutlinedTextField(deviceName, { deviceName = it }, label = { Text("Device name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(code, { code = it.uppercase() }, label = { Text("One-time family pairing code") }, modifier = Modifier.fillMaxWidth())

            ConsentToggle("Live location", location) { location = it }
            ConsentToggle("Location history", locationHistory) { locationHistory = it }
            ConsentToggle("Battery and device status", deviceStatus) { deviceStatus = it }
            ConsentToggle("Safety alerts and SOS", alerts) { alerts = it }
            ConsentToggle("Safe-zone events", safeZones) { safeZones = it }
            ConsentToggle("Screen on/off events", screenEvents) { screenEvents = it }
            ConsentToggle("App usage (foreground app events)", appUsage) { appUsage = it }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Optional Android Usage Access", fontWeight = FontWeight.SemiBold)
                    Text("This permission can reveal which app was in the foreground and when. It does not reveal app content, messages, passwords, typed text or screen contents.")
                    Text(if (usageAccess) "Usage Access: enabled" else "Usage Access: not enabled")
                    OutlinedButton(
                        onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Open Usage Access settings") }
                    TextButton(onClick = { usageAccess = hasUsageAccess(context) }) {
                        Text("Refresh permission status")
                    }
                }
            }

            ConsentToggle(
                "I am the device owner. I understand the selected data categories and agree to share them with this family.",
                ownerConsent
            ) { ownerConsent = it }

            Button(
                enabled = !busy && ownerConsent && code.isNotBlank() &&
                    (location || locationHistory || deviceStatus || alerts || safeZones || screenEvents || appUsage) &&
                    (!appUsage || usageAccess),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    launchTask {
                        val categories = buildList {
                            if (location) add("location")
                            if (locationHistory) add("location_history")
                            if (deviceStatus) add("device_status")
                            if (alerts) add("alerts")
                            if (safeZones) add("safe_zones")
                            if (screenEvents) add("screen_events")
                            if (appUsage) add("app_usage")
                        }
                        val result = FamilyTrackSupabase.redeemPairing(code, deviceName, categories)
                        val ownerId = FamilyTrackSupabase.client.auth.currentSessionOrNull()?.user?.id
                            ?: error("Your sign-in session expired. Sign in and try again.")
                        context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                            .edit()
                            .putString("owner_user_id", ownerId)
                            .putString("device_id", result.deviceId)
                            .putString("family_id", result.familyId)
                            .putStringSet("consent_categories", categories.toSet())
                            .apply()
                        paired = true
                        message = "Phone paired. Sharing has not started. Your pairing is saved on this phone. Location collection requires a separate visible start action and Android location permission."
                    }
                }
            ) { Text(if (busy) "Connecting…" else "Accept consent and pair") }
            TextButton(onClick = {
                launchTask {
                    FamilyTrackSupabase.client.auth.signOut()
                    signedIn = false
                }
            }) { Text("Sign out") }
        } else {
            Text("This phone is paired", style = MaterialTheme.typography.titleLarge)
            Text("Consent was recorded. Pairing does not start background location or app-usage collection automatically.")

            val savedCategories = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                .getStringSet("consent_categories", emptySet()).orEmpty()
            if ("app_usage" in savedCategories) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("App usage history", fontWeight = FontWeight.SemiBold)
                        Text("Only foreground/background app events and app names are synced. No messages, notifications, typed text, passwords, or screen contents are collected.")
                        Text(if (usageAccess) "Usage Access: enabled" else "Usage Access: required")
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Open Usage Access settings") }
                        TextButton(onClick = { usageAccess = hasUsageAccess(context) }) {
                            Text("Refresh permission status")
                        }
                        Button(
                            enabled = !busy && usageAccess,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                launchTask {
                                    val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                                    val deviceId = prefs.getString("device_id", null)
                                        ?: error("Paired device ID is missing. Sign out and sign in again.")
                                    val familyId = prefs.getString("family_id", null)
                                        ?: error("Family ID is missing. Sign out and sign in again.")
                                    val uploaded = UsageSync.syncRecentUsage(context, deviceId, familyId)
                                    message = if (uploaded == 0) {
                                        "No new app usage events were available to sync."
                                    } else {
                                        "Synced $uploaded app usage events."
                                    }
                                }
                            }
                        ) { Text(if (busy) "Syncing…" else "Sync recent app usage") }
                    }
                }
            } else {
                Text("App Usage was not included in the consent you granted. No app usage events will be collected.")
            }

            Text("You can sign out at any time. Sharing controls remain owner-controlled.")
            Button(onClick = {
                launchTask {
                    FamilyTrackSupabase.client.auth.signOut()
                    signedIn = false
                    paired = false
                }
            }) { Text("Sign out") }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ConsentToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun hasUsageAccess(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    return appOps.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName
    ) == AppOpsManager.MODE_ALLOWED
}
