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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jan.supabase.auth.auth
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        // Reconcile owner-consented background work whenever the app returns.
        // The worker still validates the active server session and consent before uploading.
        val deviceId = SecureDeviceStorage.getString(this, "device_id")
        val familyId = SecureDeviceStorage.getString(this, "family_id")
        val consent = SecureDeviceStorage.getStringSet(this, "consent_categories")
        if (!deviceId.isNullOrBlank() && !familyId.isNullOrBlank() && consent.isNotEmpty()) {
            FamilyTrackBackgroundSync.schedule(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SecureDeviceStorage.migrateLegacy(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF8B6BD6),
                onPrimary = Color.White,
                background = Color.Black,
                onBackground = Color.White,
                surface = Color(0xFF121212),
                onSurface = Color.White,
                error = Color(0xFFFF6B6B),
                onError = Color.Black,
            )) {
                Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
                    CalculatorHome()
                }
            }
        }
    }
}


private const val OWNER_PIN_SHA256 = "be047526f349d3d077bd0e5c1ce7b80a8bfd8a1bbdd1c778426db31d7aad61fb"

@Composable
private fun CalculatorHome() {
    var display by remember { mutableStateOf("0") }
    var calculationLine by remember { mutableStateOf("") }
    var storedValue by remember { mutableStateOf<Double?>(null) }
    var pendingOperator by remember { mutableStateOf<String?>(null) }
    var replaceDisplay by remember { mutableStateOf(true) }
    var ownerSettingsOpen by remember { mutableStateOf(false) }

    fun inputDigit(digit: String) {
        val next = if (replaceDisplay || display == "0") digit else display + digit
        if (pendingOperator == null && next == "227744") {
            display = "0"
            storedValue = null
            pendingOperator = null
            replaceDisplay = true
            ownerSettingsOpen = true
            return
        }
        display = next
        replaceDisplay = false
    }
    fun calculate() {
        val left = storedValue ?: return
        val right = display.toDoubleOrNull() ?: return
        val result = when (pendingOperator) {
            "+" -> left + right
            "−" -> left - right
            "×" -> left * right
            "÷" -> if (right == 0.0) Double.NaN else left / right
            else -> right
        }
        display = if (result.isNaN() || result.isInfinite()) "Error" else
            if (result % 1.0 == 0.0) result.toLong().toString() else result.toString()
        calculationLine = ""
        storedValue = null
        pendingOperator = null
        replaceDisplay = true
    }
    if (ownerSettingsOpen) {
        FamilyTrackOwnerSettings(onBack = { ownerSettingsOpen = false })
        return
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 18.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Calculator", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Spacer(Modifier.height(110.dp))
        Column(
            Modifier.fillMaxWidth().height(132.dp).background(Color(0xFF171717), CircleShape).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.Center
        ) {
            if (calculationLine.isNotEmpty()) {
                Text(calculationLine, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.titleLarge, color = Color(0xFF9A9A9A), maxLines = 1)
                Spacer(Modifier.height(3.dp))
            }
            Text(display, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End,
                style = MaterialTheme.typography.displayMedium, color = Color.White, maxLines = 1)
        }
        Spacer(Modifier.height(14.dp))
        val rows = listOf(
            listOf("AC", "%", "⌫", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"),
            listOf("√", "0", ".", "=")
        )
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                row.forEach { key ->
                    val isOperator = key in listOf("÷", "×", "−", "+", "=")
                    val isUtility = key in listOf("AC", "%", "⌫", "√")
                    Button(
                        modifier = Modifier.weight(1f).height(78.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (key == "=") Color(0xFFFF9800) else if (isOperator || isUtility) Color(0xFF626262) else Color(0xFF292929),
                            contentColor = Color.White
                        ),
                        onClick = {
                            when (key) {
                                "AC" -> { display = "0"; calculationLine = ""; storedValue = null; pendingOperator = null; replaceDisplay = true }
                                "⌫" -> { display = if (display.length > 1) display.dropLast(1) else "0"; replaceDisplay = false }
                                "%" -> { display = ((display.toDoubleOrNull() ?: 0.0) / 100.0).toString(); replaceDisplay = true }
                                "√" -> { val value = display.toDoubleOrNull() ?: 0.0; display = if (value < 0) "Error" else kotlin.math.sqrt(value).toString(); replaceDisplay = true }
                                "." -> if (replaceDisplay) { display = "0."; replaceDisplay = false } else if (!display.contains(".")) display += "."
                                "+", "−", "×", "÷" -> { storedValue = display.toDoubleOrNull(); pendingOperator = key; calculationLine = "${display} ${key}"; replaceDisplay = true }
                                "=" -> calculate()
                                else -> inputDigit(key)
                            }
                        }
                    ) { Text(key, style = MaterialTheme.typography.headlineSmall) }
                }
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun FamilyTrackOwnerSettings(onBack: () -> Unit) {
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
        if (locationPermission) {
            FamilyTrackBackgroundSync.schedule(context)
            message = "Location permission saved. Periodic location snapshots will be collected during background sync while location consent remains enabled. No continuous location service is started."
        } else {
            error = "Location permission is required. Allow approximate or precise location to enable periodic snapshots."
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
        val savedOwnerId = SecureDeviceStorage.getString(context, "owner_user_id")
        val savedDeviceId = SecureDeviceStorage.getString(context, "device_id")
        val sessionUserId = session?.user?.id
        paired = !sessionUserId.isNullOrBlank() &&
            sessionUserId == savedOwnerId &&
            !savedDeviceId.isNullOrBlank()
        if (paired) FamilyTrackBackgroundSync.schedule(context)
        locationSharing = LocationSharingService.isRunning
        locationPermission = hasLocationPermission(context)
        notificationPermission = hasNotificationPermission(context)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Back to Calculator") }
        Text("FamilyTrack owner settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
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
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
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
                        paired = ownerId != null &&
                            SecureDeviceStorage.getString(context, "owner_user_id") == ownerId &&
                            !SecureDeviceStorage.getString(context, "device_id").isNullOrBlank()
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
            OutlinedTextField(
                value = code,
                onValueChange = { raw -> code = raw.uppercase().filter { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" }.take(12) },
                label = { Text("12-character one-time family pairing code") },
                supportingText = { Text("Enter all 12 characters. Hyphens and spaces are ignored.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            ConsentToggle("Periodic location snapshots (not live tracking)", location) { location = it }
            ConsentToggle("Location history", locationHistory) { locationHistory = it }
            ConsentToggle("Battery and device status", deviceStatus) { deviceStatus = it }
            ConsentToggle("Safety alerts and SOS", alerts) { alerts = it }
            ConsentToggle("Safe-zone events", safeZones) { safeZones = it }
            if (safeZones && !location && !locationHistory) {
                Text(
                    "Safe-zone events need periodic location snapshots or location history. Select one of those categories too, or turn safe-zone events off.",
                    color = MaterialTheme.colorScheme.error
                )
            }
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
                    (!safeZones || location || locationHistory) &&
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
                        SecureDeviceStorage.putString(context, "owner_user_id", ownerId)
                        SecureDeviceStorage.putString(context, "device_id", result.deviceId)
                        SecureDeviceStorage.putString(context, "family_id", result.familyId)
                        SecureDeviceStorage.putStringSet(context, "consent_categories", categories.toSet())
                        FamilyTrackBackgroundSync.schedule(context)
                        paired = true
                        message = "Phone paired. Consented data sync runs automatically in the background. Periodic location snapshots require Android location permission and enabled location services."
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
            Text("Consent was recorded. Approved data syncs automatically in the background. Location is recorded periodically, not continuously.")

            val savedCategories = SecureDeviceStorage.getStringSet(context, "consent_categories")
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
                                    val deviceId = SecureDeviceStorage.getString(context, "device_id")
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
                        Text("Periodic location snapshots", fontWeight = FontWeight.SemiBold)
                        Text("FamilyTrack records an occasional location during normal background sync (minimum interval is 15 minutes). It does not keep GPS running continuously or start a location foreground service. Android may delay sync, and a fresh location may not be available if location services are off.")
                        Text(if (locationPermission) "Location permission: enabled" else "Location permission: not enabled")
                        if (!locationPermission) {
                            Button(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    locationPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                            Manifest.permission.ACCESS_FINE_LOCATION
                                        )
                                    )
                                }
                            ) { Text("Allow location for periodic snapshots") }
                        } else {
                            Text("Automatic snapshots: enabled with your location consent")
                            OutlinedButton(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    context.stopService(Intent(context, LocationSharingService::class.java))
                                    FamilyTrackBackgroundSync.schedule(context)
                                    locationSharing = false
                                    message = "Continuous location service stopped. Periodic snapshots remain enabled."
                                }
                            ) { Text("Stop continuous location service") }
                        }
                    }
                }
            } else {
                Text("Location collection was not included in the consent you granted. No location will be collected.")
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
                                    val deviceId = SecureDeviceStorage.getString(context, "device_id")
                                        ?: error("Paired device ID is missing. Sign out and sign in again.")
                                    val familyId = SecureDeviceStorage.getString(context, "family_id")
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
                        val deviceId = SecureDeviceStorage.getString(context, "device_id")
                            ?: error("Paired device ID is missing. Sign in again.")
                        FamilyTrackSupabase.revokeConsent(deviceId)
                        context.stopService(Intent(context, LocationSharingService::class.java))
                        FamilyTrackBackgroundSync.cancel(context)
                        SecureDeviceStorage.clearPairing(context)
                        context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                            .edit().putBoolean("location_sharing_active", false).apply()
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
                                    val deviceId = SecureDeviceStorage.getString(context, "device_id")
                                        ?: error("Paired device ID is missing.")
                                    val familyId = SecureDeviceStorage.getString(context, "family_id")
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
                    val deviceId = SecureDeviceStorage.getString(context, "device_id")
                    if (locationSharing && !deviceId.isNullOrBlank()) {
                        runCatching { FamilyTrackSupabase.setLocationSharing(deviceId, false) }
                    }
                    context.stopService(Intent(context, LocationSharingService::class.java))
                    context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
                        .edit().putBoolean("location_sharing_active", false).apply()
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
