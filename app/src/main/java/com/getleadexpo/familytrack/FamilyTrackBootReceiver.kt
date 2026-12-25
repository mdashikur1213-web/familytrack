package com.getleadexpo.familytrack

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores only the owner-consented periodic background sync after a normal reboot.
 * It deliberately does not start continuous location sharing or bypass Android permissions.
 */
class FamilyTrackBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val deviceId = SecureDeviceStorage.getString(context, "device_id")
        val familyId = SecureDeviceStorage.getString(context, "family_id")
        val consentCategories = SecureDeviceStorage.getStringSet(context, "consent_categories")

        if (deviceId.isNullOrBlank() || familyId.isNullOrBlank() || consentCategories.isEmpty()) {
            return
        }

        FamilyTrackBackgroundSync.schedule(context)
    }
}
