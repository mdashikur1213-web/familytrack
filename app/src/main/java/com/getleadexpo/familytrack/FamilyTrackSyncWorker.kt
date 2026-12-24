package com.getleadexpo.familytrack

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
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
            if (("app_usage" in consent || "screen_events" in consent) && hasUsageAccess(context)) {
                UsageSync.syncRecentUsage(context, deviceId, familyId)
            }
            if ("device_status" in consent) {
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
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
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
            ExistingPeriodicWorkPolicy.KEEP,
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
