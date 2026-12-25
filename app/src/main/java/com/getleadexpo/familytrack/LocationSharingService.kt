package com.getleadexpo.familytrack

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.jan.supabase.postgrest.from
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
private data class ActiveDeviceAuthorization(
    val id: String,
    val revoked_at: String? = null,
)

@Serializable
private data class ActiveDeviceConsent(
    val categories: List<String> = emptyList(),
    val revoked_at: String? = null,
)

@Serializable
private data class SafeZoneRow(
    val id: String,
    val name: String,
    val center_latitude: Double,
    val center_longitude: Double,
    val radius_m: Int,
)

@Serializable
private data class LocationServiceSafeZoneAlertRecord(
    val family_id: String,
    val device_id: String,
    val alert_type: String,
    val message: String,
)

@Serializable
private data class LocationRecord(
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

class LocationSharingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var locationManager: LocationManager
    private var locationListener: LocationListener? = null
    private var deviceId: String? = null
    private var familyId: String? = null
    private var safeZonesEnabled = false
    private var safeZones: List<SafeZoneRow> = emptyList()
    private var lastSafeZoneRefreshAt = 0L
    private var lastAuthorizationCheckAt = 0L
    private var authorizationCheckInFlight = false

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSharing()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) return START_NOT_STICKY
        // Android may deliver another start request while the service is already active.
        // Do not register duplicate location listeners or start a second upload loop.
        if (locationListener != null) return START_NOT_STICKY

        deviceId = SecureDeviceStorage.getString(this, "device_id")
        familyId = SecureDeviceStorage.getString(this, "family_id")
        val consent = SecureDeviceStorage.getStringSet(this, "consent_categories")
        safeZonesEnabled = "safe_zones" in consent
        if (deviceId.isNullOrBlank() || familyId.isNullOrBlank() ||
            ("location" !in consent && "location_history" !in consent) ||
            !hasLocationPermission()
        ) {
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground()
        isRunning = true
        serviceScope.launch {
            try {
                if (!hasActiveServerAuthorization()) {
                    stopSharing()
                    return@launch
                }
                FamilyTrackSupabase.setLocationSharing(deviceId!!, true)
                if (safeZonesEnabled) runCatching { refreshSafeZones() }
                startLocationUpdates()
            } catch (_: Exception) {
                runCatching { FamilyTrackSupabase.setLocationSharing(deviceId!!, false) }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startLocationUpdates() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val provider = when {
            fine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
                LocationManager.GPS_PROVIDER
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ->
                LocationManager.NETWORK_PROVIDER
            else -> throw IllegalStateException("Location services are off. Turn on GPS/location and start sharing again.")
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                checkAuthorizationIfDue()
                if (safeZonesEnabled) {
                    evaluateSafeZones(location)
                    refreshSafeZonesIfNeeded()
                }
                uploadLocation(location)
            }
            @Deprecated("Deprecated by Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) {
                stopSharing()
            }
        }
        locationListener = listener
        locationManager.requestLocationUpdates(
            provider,
            UPDATE_INTERVAL_MS,
            MIN_DISTANCE_METERS,
            listener,
            Looper.getMainLooper()
        )
        val lastKnown = locationManager.getLastKnownLocation(provider)
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.time <= MAX_LAST_KNOWN_AGE_MS) {
            uploadLocation(lastKnown)
        }
    }

    private suspend fun refreshSafeZones() {
        val currentDeviceId = deviceId ?: return
        val loaded = FamilyTrackSupabase.client.from("safe_zones").select {
            filter {
                eq("device_id", currentDeviceId)
                eq("enabled", true)
            }
        }.decodeList<SafeZoneRow>()
        safeZones = loaded
        lastSafeZoneRefreshAt = System.currentTimeMillis()
    }

    private fun refreshSafeZonesIfNeeded() {
        if (System.currentTimeMillis() - lastSafeZoneRefreshAt < SAFE_ZONE_REFRESH_MS) return
        // Throttle failed refreshes too, so an offline device does not query on every GPS fix.
        lastSafeZoneRefreshAt = System.currentTimeMillis()
        serviceScope.launch {
            runCatching { refreshSafeZones() }
        }
    }

    private fun evaluateSafeZones(location: Location) {
        val currentDeviceId = deviceId ?: return
        val currentFamilyId = familyId ?: return
        if (safeZones.isEmpty()) return
        val prefs = getSharedPreferences("familytrack_safe_zones", Context.MODE_PRIVATE)

        safeZones.forEach { zone ->
            val distance = FloatArray(1)
            Location.distanceBetween(
                location.latitude,
                location.longitude,
                zone.center_latitude,
                zone.center_longitude,
                distance,
            )
            val insideNow = distance[0] <= zone.radius_m.toFloat()
            val stateKey = "zone_${zone.id}_inside"
            if (!prefs.contains(stateKey)) {
                prefs.edit().putBoolean(stateKey, insideNow).apply()
                return@forEach
            }

            val wasInside = prefs.getBoolean(stateKey, false)
            if (wasInside == insideNow) return@forEach

            // Persist the transition before enqueueing the alert to avoid duplicate alerts
            // from rapid location callbacks while the network request is in flight.
            prefs.edit().putBoolean(stateKey, insideNow).apply()
            serviceScope.launch {
                runCatching {
                    FamilyTrackSupabase.client.from("alerts").insert(
                        LocationServiceSafeZoneAlertRecord(
                            family_id = currentFamilyId,
                            device_id = currentDeviceId,
                            alert_type = if (insideNow) "safe_zone_enter" else "safe_zone_exit",
                            message = if (insideNow) "Entered safe zone: ${zone.name}" else "Exited safe zone: ${zone.name}",
                        )
                    )
                }
            }
        }
    }

    private fun checkAuthorizationIfDue() {
        val now = System.currentTimeMillis()
        if (now - lastAuthorizationCheckAt < AUTHORIZATION_CHECK_INTERVAL_MS || authorizationCheckInFlight) return
        lastAuthorizationCheckAt = now
        authorizationCheckInFlight = true
        serviceScope.launch {
            val authorized = runCatching { hasActiveServerAuthorization() }.getOrDefault(false)
            authorizationCheckInFlight = false
            if (!authorized) stopSharing()
        }
    }

    private suspend fun hasActiveServerAuthorization(): Boolean {
        val currentDeviceId = deviceId ?: return false
        val currentFamilyId = familyId ?: return false
        val consent = SecureDeviceStorage.getStringSet(this, "consent_categories")
        val requiredCategories = buildSet {
            if ("location" in consent || "location_history" in consent) {
                add("location")
                add("location_history")
            }
            if ("safe_zones" in consent) add("safe_zones")
        }
        val device = FamilyTrackSupabase.client.from("devices")
            .select {
                filter {
                    eq("id", currentDeviceId)
                    eq("family_id", currentFamilyId)
                }
            }.decodeList<ActiveDeviceAuthorization>().firstOrNull()
        if (device == null || device.revoked_at != null) return false
        val activeConsents = FamilyTrackSupabase.client.from("device_consents")
            .select {
                filter {
                    eq("device_id", currentDeviceId)
                    isNull("revoked_at")
                }
            }.decodeList<ActiveDeviceConsent>()
        val activeCategories = activeConsents.flatMap { it.categories }.toSet()
        return requiredCategories.any { it in activeCategories } &&
            ("location" in activeCategories || "location_history" in activeCategories)
    }

    private fun uploadLocation(location: Location) {
        val currentDeviceId = deviceId ?: return
        val currentFamilyId = familyId ?: return
        serviceScope.launch {
            try {
                FamilyTrackSupabase.client.from("locations").insert(
                    LocationRecord(
                        family_id = currentFamilyId,
                        device_id = currentDeviceId,
                        recorded_at = Instant.ofEpochMilli(location.time).toString(),
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracy_m = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
                        altitude_m = if (location.hasAltitude()) location.altitude else null,
                        speed_mps = if (location.hasSpeed()) location.speed.toDouble() else null,
                        heading_deg = if (location.hasBearing()) location.bearing.toDouble() else null,
                    )
                )
            } catch (_: Exception) {
                // Keep the visible service running; a later location can retry.
            }
        }
    }

    private fun stopSharing() {
        locationListener?.let { runCatching { locationManager.removeUpdates(it) } }
        locationListener = null
        val id = deviceId ?: SecureDeviceStorage.getString(this, "device_id")
        if (!id.isNullOrBlank()) {
            serviceScope.launch {
                runCatching { FamilyTrackSupabase.setLocationSharing(id, false) }
                android.os.Handler(Looper.getMainLooper()).post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 11, Intent(this, LocationSharingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("FamilyTrack location sharing is on")
            .setContentText("Location sharing is active.")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "Stop sharing", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Location sharing",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Quiet, persistent status while this device shares its location"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        locationListener?.let { runCatching { locationManager.removeUpdates(it) } }
        locationListener = null
        isRunning = false
        getSharedPreferences("familytrack_device", MODE_PRIVATE)
            .edit().putBoolean("location_sharing_active", false).apply()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isRunning: Boolean = false
            private set

        const val ACTION_START = "com.getleadexpo.familytrack.action.START_LOCATION"
        const val ACTION_STOP = "com.getleadexpo.familytrack.action.STOP_LOCATION"
        private const val CHANNEL_ID = "familytrack_location"
        private const val NOTIFICATION_ID = 4102
        private const val UPDATE_INTERVAL_MS = 60_000L
        private const val MIN_DISTANCE_METERS = 0f
        private const val MAX_LAST_KNOWN_AGE_MS = 15L * 60L * 1000L
        private const val SAFE_ZONE_REFRESH_MS = 15L * 60L * 1000L
        private const val AUTHORIZATION_CHECK_INTERVAL_MS = 2L * 60L * 1000L
    }
}
