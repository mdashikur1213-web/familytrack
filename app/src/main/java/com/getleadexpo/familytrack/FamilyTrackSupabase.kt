package com.getleadexpo.familytrack

import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive
import io.ktor.client.statement.bodyAsText

@Serializable
data class DeviceSharingParams(val p_device_id: String, val p_enabled: Boolean)

@Serializable
data class DeviceStatusParams(
    val p_device_id: String,
    val p_battery_percent: Int?,
    val p_battery_charging: Boolean?,
    val p_location_permission: String,
    val p_location_services_enabled: Boolean,
    val p_connectivity_state: String,
)

data class PairingResult(
    val deviceId: String,
    val familyId: String,
)

@Serializable
private data class SafetyAlertRecord(
    val family_id: String,
    val device_id: String,
    val alert_type: String,
    val message: String,
)

object FamilyTrackSupabase {
    val isConfigured: Boolean
        get() = BuildConfig.SUPABASE_URL.startsWith("https://") &&
            BuildConfig.SUPABASE_PUBLISHABLE_KEY.startsWith("sb_publishable_")

    val client by lazy {
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL.ifBlank { "https://placeholder.supabase.co" },
            supabaseKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY.ifBlank { "placeholder-publishable-key" }
        ) {
            install(Auth)
            install(Functions)
            install(Postgrest)
        }
    }

    suspend fun setLocationSharing(deviceId: String, enabled: Boolean) {
        client.postgrest.rpc(
            "set_device_sharing_state",
            DeviceSharingParams(p_device_id = deviceId, p_enabled = enabled)
        )
    }

    suspend fun updateDeviceStatus(params: DeviceStatusParams) {
        val response = client.functions.invoke(
            function = "device-pairing",
            body = buildJsonObject {
                put("action", "status")
                put("device_id", params.p_device_id)
                put("battery_percent", params.p_battery_percent?.let(::JsonPrimitive) ?: JsonNull)
                put("battery_charging", params.p_battery_charging?.let(::JsonPrimitive) ?: JsonNull)
                put("location_permission", params.p_location_permission)
                put("location_services_enabled", params.p_location_services_enabled)
                put("connectivity_state", params.p_connectivity_state)
            }
        )
        val payload = runCatching { Json.parseToJsonElement(response.bodyAsText()).jsonObject }
            .getOrElse { throw IllegalStateException("The device status service returned an unreadable response.") }
        require(payload["status_updated"]?.jsonPrimitive?.contentOrNull == "true") {
            payload["error"]?.jsonPrimitive?.contentOrNull ?: "Device status sync failed."
        }
    }

    suspend fun sendSos(deviceId: String, familyId: String) {
        require(deviceId.isNotBlank() && familyId.isNotBlank()) { "Paired device details are missing." }
        client.from("alerts").insert(
            SafetyAlertRecord(
                family_id = familyId,
                device_id = deviceId,
                alert_type = "sos",
                message = "The device owner requested SOS assistance.",
            )
        )
    }

    suspend fun revokeConsent(deviceId: String) {
        require(deviceId.isNotBlank()) { "Paired device ID is missing." }
        val response = client.functions.invoke(
            function = "device-pairing",
            body = buildJsonObject {
                put("action", "revoke")
                put("device_id", deviceId)
            }
        )
        val payload = runCatching { Json.parseToJsonElement(response.bodyAsText()).jsonObject }
            .getOrElse { throw IllegalStateException("The consent service returned an unreadable response.") }
        require(payload["consent_revoked"]?.jsonPrimitive?.contentOrNull == "true") {
            payload["error"]?.jsonPrimitive?.contentOrNull
                ?: "Consent revocation could not be confirmed. Try again."
        }
    }

    suspend fun redeemPairing(code: String, deviceName: String, categories: List<String>): PairingResult {
        require(isConfigured) { "Supabase is not configured. Add project URL and publishable key to local.properties." }
        val normalizedCode = code.uppercase().filter { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" }
        require(normalizedCode.length == 12) { "Enter all 12 characters of the pairing code. Hyphens and spaces are ignored." }
        require(deviceName.isNotBlank() && deviceName.length <= 120) { "Enter a valid device name." }
        require(categories.isNotEmpty()) { "Select at least one consent category." }

        val response = client.functions.invoke(
            function = "device-pairing",
            body = buildJsonObject {
                put("action", "redeem")
                put("code", normalizedCode)
                put("device_name", deviceName.trim())
                put("consent_confirmed", true)
                put("consent_categories", buildJsonArray {
                    categories.distinct().forEach { add(JsonPrimitive(it)) }
                })
            }
        )
        val payload = runCatching { Json.parseToJsonElement(response.bodyAsText()).jsonObject }
            .getOrElse { throw IllegalStateException("The pairing service returned an unreadable response.") }
        val paired = payload["paired"]?.jsonPrimitive?.contentOrNull == "true"
        val deviceId = payload["device_id"]?.jsonPrimitive?.contentOrNull
        val familyId = payload["family_id"]?.jsonPrimitive?.contentOrNull
        require(paired && !deviceId.isNullOrBlank() && !familyId.isNullOrBlank()) {
            payload["error"]?.jsonPrimitive?.contentOrNull
                ?: "Pairing failed. Check the code and sign-in status, then try again."
        }
        return PairingResult(deviceId = deviceId, familyId = familyId)
    }
}
