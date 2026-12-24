package com.getleadexpo.familytrack

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import androidx.compose.material3.AlertDialog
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
    var showSosConfirmation by remember { mutableStateOf(false) }
    var ownerConsent by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf(false) }
    var locationHistory by remember { mutableStateOf(false) }
    var deviceStatus by remember { mutableStateOf(false) }
    var alerts by remember { mutableStateOf(false) }
    var safeZones by remember { mutableStateOf(false) }
    var appUsage by remember { mutableStateOf(false) }
    var screenEvents by remember { mutableStateOf(false) }
    var usageAccess by remember { mutableStateOf(hasUsageAccess(context)) }
    var paired by remember { mutableStateOf(false) }
    var locationSharing by remember { mutableStateOf(LocationSharingService.isRunning) }
    var locationPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var notificationPermission by remember { mutableStateOf(hasNotificationPermission(context)) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        locationPermission = hasLocationPermission(context)
        notificationPermission = hasNotificationPermission(context)
        if (locationPermission && notificationPermission) {
            context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                .edit().putBoolean("location_sharing_active", true).apply()
            context.startForegroundService(
                Intent(context, LocationSharingService::class.java)
                    .setAction(LocationSharingService.ACTION_START)
            )
            locationSharing = true
            message = "Start requested. Confirm the ongoing FamilyTrack notification appears; if location services are off, enable them and retry."
        } else {
            error = if (!locationPermission) {
                "Location permission is required. Allow approximate or precise location to continue."
            } else {
                "Notification permission is required so the active location service remains visible."
            }
        }
    }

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
        locationSharing = LocationSharingService.isRunning
        locationPermission = hasLocationPermission(context)
        notificationPermission = hasNotificationPermission(context)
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
                    Text("When selected, this permission can report foreground app names and screen on/off timestamps. It does not reveal app content, messages, passwords, typed text or screen contents.")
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
                    (!(appUsage || screenEvents) || usageAccess),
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
            Text("Consent was recorded. Location sharing stays off until the device owner starts it.")

            val savedCategories = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                .getStringSet("consent_categories", emptySet()).orEmpty()
            if ("device_status" in savedCategories) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Device status", fontWeight = FontWeight.SemiBold)
                        Text("Send battery, charging, location permission, GPS availability and network status to the family dashboard.")
                        Button(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                launchTask {
                                    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                                    val batteryPercent = batteryManager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                                        .takeIf { it in 0..100 }
                                    val batteryIntent = context.registerReceiver(
                                        null,
                                        android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                                    )
                                    val batteryStatus = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
                                    val charging = batteryStatus == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                                        batteryStatus == android.os.BatteryManager.BATTERY_STATUS_FULL
                                    val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    val coarseGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    val permissionState = when {
                                        fineGranted -> "granted"
                                        coarseGranted -> "limited"
                                        else -> "denied"
                                    }
                                    val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
                                    val locationEnabled = runCatching {
                                        locationManager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ||
                                            locationManager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
                                    }.getOrDefault(false)
                                    val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                                    val activeNetwork = connectivityManager.activeNetwork
                                    val capabilities = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
                                    val connectivity = if (
                                        capabilities?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                                        capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                                    ) "online" else "offline"
                                    val deviceId = prefs.getString("device_id", null)
                                        ?: error("Paired device ID is missing.")
                                    FamilyTrackSupabase.updateDeviceStatus(
                                        DeviceStatusParams(
                                            p_device_id = deviceId,
                                            p_battery_percent = batteryPercent,
                                            p_battery_charging = charging,
                                            p_location_permission = permissionState,
                                            p_location_services_enabled = locationEnabled,
                                            p_connectivity_state = connectivity,
                                        )
                                    )
                                    message = "Device status synced. The dashboard will refresh automatically."
                                }
                            }
                        ) { Text("Sync device status") }
                    }
                }
            } else {
                Text("Device status sharing was not included in the consent you granted.")
            }

            if ("location" in savedCategories || "location_history" in savedCategories) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Location sharing", fontWeight = FontWeight.SemiBold)
                        Text("When started, FamilyTrack uploads this phone's location approximately once per minute while sharing is active. GPS accuracy and update frequency depend on Android and device settings.")
                        Text(if (locationPermission) "Location permission: enabled" else "Location permission: not enabled")
                        Text(if (notificationPermission) "Notification permission: enabled" else "Notification permission: required")
                        Text(if (locationSharing || LocationSharingService.isRunning) "Sharing status: ON" else "Sharing status: OFF")
                        if (!locationSharing && !LocationSharingService.isRunning) {
                            Button(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val permissions = mutableListOf(
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    )
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        permissions.add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    if (hasLocationPermission(context) && hasNotificationPermission(context)) {
                                        context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                                            .edit().putBoolean("location_sharing_active", true).apply()
                                        context.startForegroundService(
                                            Intent(context, LocationSharingService::class.java)
                                                .setAction(LocationSharingService.ACTION_START)
                                        )
                                        locationSharing = true
                                        message = "Start requested. Confirm the ongoing notification appears; if location services are off, enable them and retry."
                                    } else {
                                        locationPermissionLauncher.launch(permissions.toTypedArray())
                                    }
                                }
                            ) { Text("Start Location Sharing") }
                        } else {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    context.startService(
                                        Intent(context, LocationSharingService::class.java)
                                            .setAction(LocationSharingService.ACTION_STOP)
                                    )
                                    locationSharing = false
                                    message = "Stop requested. Location sharing will turn off."
                                }
                            ) { Text("Stop Location Sharing") }
                        }
                        TextButton(onClick = {
                            locationSharing = LocationSharingService.isRunning
                            locationPermission = hasLocationPermission(context)
                            notificationPermission = hasNotificationPermission(context)
                        }) { Text("Refresh sharing status") }
                    }
                }
            } else {
                Text("Location sharing was not included in the consent you granted. No location will be collected.")
            }

            if ("app_usage" in savedCategories || "screen_events" in savedCategories) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("App usage history", fontWeight = FontWeight.SemiBold)
                        Text("Only the consented foreground/background app names and screen on/off timestamps are synced. No messages, notifications, typed text, passwords, or screen contents are collected.")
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
                                        "Synced $uploaded consented activity events."
                                    }
                                }
                            }
                        ) { Text(if (busy) "Syncing…" else "Sync recent app and screen events") }
                    }
                }
            } else {
                Text("App Usage and Screen Events were not included in the consent you granted. No activity events will be collected.")
            }

            OutlinedButton(
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    launchTask {
                        val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                        val deviceId = prefs.getString("device_id", null)
                            ?: error("Paired device ID is missing. Sign in again.")
                        FamilyTrackSupabase.revokeConsent(deviceId)
                        context.stopService(Intent(context, LocationSharingService::class.java))
                        prefs.edit()
                            .remove("owner_user_id")
                            .remove("device_id")
                            .remove("family_id")
                            .remove("consent_categories")
                            .putBoolean("location_sharing_active", false)
                            .apply()
                        paired = false
                        locationSharing = false
                        ownerConsent = false
                        message = "All sharing consent has been revoked. This phone is unpaired and collection is stopped. A new family invitation is required to pair again."
                    }
                }
            ) { Text("Revoke all sharing consent") }

            if ("alerts" in savedCategories) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Emergency SOS", fontWeight = FontWeight.SemiBold)
                        Text("Send an SOS alert to the family dashboard. This sends an alert only; it does not call emergency services.")
                        Button(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { showSosConfirmation = true }
                        ) { Text("Send SOS alert") }
                    }
                }
                if (showSosConfirmation) {
                    AlertDialog(
                        onDismissRequest = { showSosConfirmation = false },
                        title = { Text("Send an SOS alert?") },
                        text = { Text("Your family dashboard will receive an emergency alert from this paired device. FamilyTrack does not contact emergency services.") },
                        confirmButton = {
                            TextButton(onClick = {
                                showSosConfirmation = false
                                launchTask {
                                    val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                                    val deviceId = prefs.getString("device_id", null)
                                        ?: error("Paired device ID is missing.")
                                    val familyId = prefs.getString("family_id", null)
                                        ?: error("Family ID is missing.")
                                    FamilyTrackSupabase.sendSos(deviceId, familyId)
                                    message = "SOS alert sent to your family dashboard."
                                }
                            }) { Text("Send SOS") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showSosConfirmation = false }) { Text("Cancel") }
                        }
                    )
                }
            } else {
                Text("SOS is unavailable because Safety Alerts consent was not granted.")
            }

            Text("You can sign out at any time. Sharing controls remain owner-controlled.")
            Button(onClick = {
                launchTask {
                    val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                    val deviceId = prefs.getString("device_id", null)
                    if (locationSharing && !deviceId.isNullOrBlank()) {
                        runCatching { FamilyTrackSupabase.setLocationSharing(deviceId, false) }
                    }
                    context.stopService(Intent(context, LocationSharingService::class.java))
                    prefs.edit().putBoolean("location_sharing_active", false).apply()
                    FamilyTrackSupabase.client.auth.signOut()
                    signedIn = false
                    paired = false
                    locationSharing = false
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


private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

private fun hasNotificationPermission(context: Context): Boolean {
    return Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}
