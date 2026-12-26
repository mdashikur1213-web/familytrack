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

@Serializable
private data class ScreenEventRow(
    val family_id: String,
    val device_id: String,
    val event_type: String,
    val event_at: String,
)

object UsageSync {
    /**
     * Uploads only consented app foreground/background and screen interactive events.
     * Requires owner-triggered sync and Android Usage Access. No app content,
     * notifications, typed text, passwords, or screen contents are read.
     */
    suspend fun syncRecentUsage(context: Context, deviceId: String, familyId: String): Int =
        withContext(Dispatchers.IO) {
            require(hasUsageAccess(context)) {
                "Enable Android Usage Access first, then return and refresh permission status."
            }

            val prefs = context.getSharedPreferences("familytrack_device", Context.MODE_PRIVATE)
            val consent = SecureDeviceStorage.getStringSet(context, "consent_categories")
            val collectAppUsage = "app_usage" in consent
            val collectScreenEvents = "screen_events" in consent
            require(collectAppUsage || collectScreenEvents) {
                "App usage or screen-event consent was not granted for this device."
            }

            val now = System.currentTimeMillis()
            val start = prefs.getLong("usage_last_sync_ms", now - 24L * 60L * 60L * 1000L)
            val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val stream = manager.queryEvents(start, now)
            val event = UsageEvents.Event()
            val appRows = mutableListOf<AppUsageEventRow>()
            val screenRows = mutableListOf<ScreenEventRow>()
            var latestProcessedAt = start
            var processed = 0

            while (stream.hasNextEvent() && processed < MAX_EVENTS_PER_SYNC) {
                stream.getNextEvent(event)
                var handled = false

                if (collectAppUsage) {
                    val type = when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED,
                        UsageEvents.Event.MOVE_TO_FOREGROUND -> "foreground"
                        UsageEvents.Event.ACTIVITY_PAUSED,
                        UsageEvents.Event.MOVE_TO_BACKGROUND -> "background"
                        else -> null
                    }
                    val packageName = event.packageName
                    if (type != null && !packageName.isNullOrBlank() && packageName != context.packageName) {
                        appRows += AppUsageEventRow(
                            family_id = familyId,
                            device_id = deviceId,
                            package_name = packageName,
                            app_label = resolveAppLabel(context, packageName),
                            event_type = type,
                            event_at = Instant.ofEpochMilli(event.timeStamp).toString(),
                        )
                        handled = true
                    }
                }

                if (collectScreenEvents && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val screenType = when (event.eventType) {
                        UsageEvents.Event.SCREEN_INTERACTIVE -> "screen_on"
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> "screen_off"
                        else -> null
                    }
                    if (screenType != null) {
                        screenRows += ScreenEventRow(
                            family_id = familyId,
                            device_id = deviceId,
                            event_type = screenType,
                            event_at = Instant.ofEpochMilli(event.timeStamp).toString(),
                        )
                        handled = true
                    }
                }

                if (handled) {
                    latestProcessedAt = maxOf(latestProcessedAt, event.timeStamp)
                    processed++
                }
            }

            if (appRows.isNotEmpty()) {
                FamilyTrackSupabase.client.from("app_usage_events").insert(appRows)
            }
            if (screenRows.isNotEmpty()) {
                FamilyTrackSupabase.client.from("screen_events").insert(screenRows)
            }

            if (processed > 0) {
                prefs.edit().putLong("usage_last_sync_ms", latestProcessedAt + 1L).apply()
            } else {
                prefs.edit().putLong("usage_last_sync_ms", now).apply()
            }
            appRows.size + screenRows.size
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

    private const val MAX_EVENTS_PER_SYNC = 1000
}
