package com.getleadexpo.familytrack

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import io.github.jan.supabase.postgrest.from

@Serializable
private data class AppUsageEventRow(
    val family_id: String,
    val device_id: String,
    val package_name: String,
    val app_label: String,
    val event_type: String,
    val event_at: String,
)

object UsageSync {
    /**
     * Uploads app foreground/background transitions only after the owner explicitly
     * taps Sync. It never reads app content, notifications, text, or screen contents.
     */
    suspend fun syncRecentUsage(context: Context, deviceId: String, familyId: String): Int =
        withContext(Dispatchers.IO) {
            require(hasUsageAccess(context)) {
                "Enable Android Usage Access first, then return and refresh permission status."
            }

            val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
            val consent = prefs.getStringSet("consent_categories", emptySet()).orEmpty()
            require("app_usage" in consent) {
                "App Usage consent was not granted for this device. Pair again with App Usage selected to change consent."
            }

            val now = System.currentTimeMillis()
            val start = prefs.getLong("usage_last_sync_ms", now - 24L * 60L * 60L * 1000L)
            val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val stream = manager.queryEvents(start, now)
            val event = UsageEvents.Event()
            val rows = mutableListOf<AppUsageEventRow>()

            while (stream.hasNextEvent()) {
                stream.getNextEvent(event)
                val type = when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> "foreground"
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> "background"
                    else -> null
                } ?: continue

                val packageName = event.packageName ?: continue
                if (packageName == context.packageName) continue
                val label = resolveAppLabel(context, packageName)
                rows += AppUsageEventRow(
                    family_id = familyId,
                    device_id = deviceId,
                    package_name = packageName,
                    app_label = label,
                    event_type = type,
                    event_at = Instant.ofEpochMilli(event.timeStamp).toString(),
                )
            }

            if (rows.isEmpty()) {
                prefs.edit().putLong("usage_last_sync_ms", now).apply()
                return@withContext 0
            }

            val batch = rows.take(1000)
            FamilyTrackSupabase.client.from("app_usage_events").insert(batch)
            val lastUploaded = batch.last().event_at
            val lastUploadedMillis = Instant.parse(lastUploaded).toEpochMilli()
            prefs.edit().putLong("usage_last_sync_ms", lastUploadedMillis + 1L).apply()
            batch.size
        }

    private fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        return appOps.checkOpNoThrow(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            context.packageName
        ) == android.app.AppOpsManager.MODE_ALLOWED
    }

    @Suppress("DEPRECATION")
    private fun resolveAppLabel(context: Context, packageName: String): String {
        return try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                context.packageManager.getApplicationInfo(packageName, 0)
            }
            context.packageManager.getApplicationLabel(info).toString().take(120)
        } catch (_: PackageManager.NameNotFoundException) {
            packageName.take(120)
        }
    }
}
