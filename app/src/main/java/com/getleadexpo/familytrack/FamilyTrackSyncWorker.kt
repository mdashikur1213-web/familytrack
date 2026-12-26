package com.getleadexpo.familytrack

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import java.time.Instant
import java.util.concurrent.Executor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import io.github.jan.supabase.postgrest.from
import kotlin.coroutines.resume
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jan.supabase.auth.auth
import java.util.concurrent.TimeUnit

@Serializable
private data class DeviceSyncAuthorization(
    val id: String,
    val revoked_at: String? = null,
)

@Serializable
private data class ActiveSyncConsent(
    val categories: List<String> = emptyList(),
    val revoked_at: String? = null,
)

@Serializable
private data class PeriodicLocationRecord(
    val family_id: String,
    val device_id: String,
    val recorded_at: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy_m: Double? = null,
    val altitude_m: Double? = null,
    val speed_mps: Double? = null,
    val heading_deg: Double? = null,
)

@Serializable
private data class SafeZoneRecord(
    val id: String,
    val family_id: String,
    val device_id: String,
    val name: String,
    val center_latitude: Double,
    val center_longitude: Double,
    val radius_m: Int,
    val enabled: Boolean,
)

@Serializable
private data class SafeZoneAlertRecord(
    val family_id: String,
    val device_id: String,
    val alert_type: String,
    val message: String,
)

class FamilyTrackSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val deviceId = SecureDeviceStorage.getString(context, "device_id")
            ?: return Result.success()
        val familyId = SecureDeviceStorage.getString(context, "family_id")
            ?: return Result.success()
        val consent = SecureDeviceStorage.getStringSet(context, "consent_categories")
        if (runCatching { FamilyTrackSupabase.client.auth.currentSessionOrNull() }.getOrNull() == null) {
            return Result.retry()
        }

        return try {
            // Re-check server-side device revocation before every background upload.
            // This prevents stale local consent from keeping a disconnected device active.
            val authorization = FamilyTrackSupabase.client.from("devices")
                .select {
                    filter {
                        eq("id", deviceId)
                        eq("family_id", familyId)
                    }
                }.decodeList<DeviceSyncAuthorization>().firstOrNull()
            if (authorization == null || authorization.revoked_at != null) {
                context.stopService(Intent(context, LocationSharingService::class.java))
                SecureDeviceStorage.clearPairing(context)
                FamilyTrackBackgroundSync.cancel(context)
                return Result.success()
            }

            // Local preferences are not sufficient proof of consent. Re-check the
            // owner's active server-side consent before syncing any category.
            val serverConsents = FamilyTrackSupabase.client.from("device_consents")
                .select {
                    filter {
                        eq("device_id", deviceId)
                    }
                }.decodeList<ActiveSyncConsent>()
            val activeCategories = serverConsents
                .filter { it.revoked_at == null }
                .flatMap { it.categories }
                .toSet()
            if (consent.isEmpty() || !consent.all { it in activeCategories }) {
                context.stopService(Intent(context, LocationSharingService::class.java))
                SecureDeviceStorage.clearPairing(context)
                FamilyTrackBackgroundSync.cancel(context)
                return Result.success()
            }

            var successfulCategories = 0
            var failedCategories = 0

            // Keep independent consented data streams independent. A failure in
            // device-status upload must not prevent app-usage or location sync.
            if ("device_status" in consent) {
                try {
                    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                    val batteryPercent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                        .takeIf { it in 0..100 }
                    val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val batteryState = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                    val charging = batteryState == BatteryManager.BATTERY_STATUS_CHARGING ||
                        batteryState == BatteryManager.BATTERY_STATUS_FULL
                    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    val permission = when {
                        fine -> "granted"
                        coarse -> "limited"
                        else -> "denied"
                    }
                    val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                    val locationEnabled = runCatching {
                        locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                    }.getOrDefault(false)
                    val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                    val network = connectivityManager.activeNetwork
                    val capabilities = network?.let { connectivityManager.getNetworkCapabilities(it) }
                    val connectivity = if (
                        capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) "online" else "offline"

                    FamilyTrackSupabase.updateDeviceStatus(
                        DeviceStatusParams(
                            p_device_id = deviceId,
                            p_battery_percent = batteryPercent,
                            p_battery_charging = charging,
                            p_location_permission = permission,
                            p_location_services_enabled = locationEnabled,
                            p_connectivity_state = connectivity,
                        )
                    )
                    successfulCategories++
                } catch (_: Exception) {
                    failedCategories++
                }
            }

            if ("app_usage" in consent || "screen_events" in consent) {
                if (hasUsageAccess(context)) {
                    try {
                        UsageSync.syncRecentUsage(context, deviceId, familyId)
                        successfulCategories++
                    } catch (_: Exception) {
                        failedCategories++
                    }
                }
            }

            // Periodic location snapshots are a separate, consent-gated stream.
            // They do not depend on live LocationSharingService being enabled.
            if (("location" in consent || "location_history" in consent) && hasLocationPermission(context)) {
                try {
                    val location = getPeriodicLocation(context)
                    if (location != null) {
                        FamilyTrackSupabase.client.from("locations").insert(
                            PeriodicLocationRecord(
                                family_id = familyId,
                                device_id = deviceId,
                                recorded_at = Instant.ofEpochMilli(location.time).toString(),
                                latitude = location.latitude,
                                longitude = location.longitude,
                                accuracy_m = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
                                altitude_m = if (location.hasAltitude()) location.altitude else null,
                                speed_mps = if (location.hasSpeed()) location.speed.toDouble() else null,
                                heading_deg = if (location.hasBearing()) location.bearing.toDouble() else null,
                            )
                        )
                        if ("safe_zones" in consent && (!location.hasAccuracy() || location.accuracy <= 500f)) {
                            checkSafeZones(context, deviceId, familyId, location)
                        }
                        successfulCategories++
                    }
                } catch (_: Exception) {
                    failedCategories++
                }
            }

            // A partial failure must not starve the other consented data streams.
            // WorkManager will run the next periodic sync; retry only if nothing
            // could be uploaded in this pass.
            if (failedCategories > 0 && successfulCategories == 0) Result.retry()
            else Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private suspend fun checkSafeZones(context: Context, deviceId: String, familyId: String, location: Location) {
        val zones = FamilyTrackSupabase.client.from("safe_zones")
            .select {
                filter {
                    eq("device_id", deviceId)
                    eq("family_id", familyId)
                    eq("enabled", true)
                }
            }.decodeList<SafeZoneRecord>()
        val prefs = context.getSharedPreferences("familytrack_safe_zone_state", Context.MODE_PRIVATE)
        for (zone in zones) {
            val results = FloatArray(1)
            Location.distanceBetween(
                location.latitude, location.longitude,
                zone.center_latitude, zone.center_longitude,
                results
            )
            val outside = results[0] > zone.radius_m
            val key = "zone_${zone.id}_outside"
            val previousOutside = prefs.getBoolean(key, false)
            if (outside && !previousOutside) {
                FamilyTrackSupabase.client.from("alerts").insert(
                    SafeZoneAlertRecord(
                        family_id = familyId,
                        device_id = deviceId,
                        alert_type = "safe_zone_exit",
                        message = "${zone.name}: device location is outside the ${zone.radius_m} m safe zone."
                    )
                )
            } else if (!outside && previousOutside) {
                FamilyTrackSupabase.client.from("alerts").insert(
                    SafeZoneAlertRecord(
                        family_id = familyId,
                        device_id = deviceId,
                        alert_type = "safe_zone_enter",
                        message = "${zone.name}: device location is back inside the safe zone."
                    )
                )
            }
            prefs.edit().putBoolean(key, outside).apply()
        }
    }

    private fun hasLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private suspend fun getPeriodicLocation(context: Context): Location? {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }
        if (providers.isEmpty()) return null
        val provider = providers.first()
        val freshCached = providers.asSequence().mapNotNull { p -> runCatching { manager.getLastKnownLocation(p) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time <= 30L * 60L * 1000L }
            .maxByOrNull { it.time }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return freshCached
        val signal = CancellationSignal()
        return try {
            val fresh = withTimeoutOrNull(20_000L) {
                suspendCancellableCoroutine<Location?> { continuation ->
                    continuation.invokeOnCancellation { signal.cancel() }
                    manager.getCurrentLocation(
                        provider,
                        signal,
                        context.mainExecutor,
                    ) { location -> if (continuation.isActive) continuation.resume(location) }
                }
            }
            fresh ?: freshCached
        } catch (_: SecurityException) { freshCached }
    }

    private fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }
}

object FamilyTrackBackgroundSync {
    private const val PERIODIC_NAME = "familytrack-owner-consented-sync"
    private const val INITIAL_NAME = "familytrack-initial-sync"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val periodic = PeriodicWorkRequestBuilder<FamilyTrackSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic
        )
        val initial = OneTimeWorkRequestBuilder<FamilyTrackSyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            INITIAL_NAME,
            ExistingWorkPolicy.KEEP,
            initial
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(INITIAL_NAME)
    }
}
