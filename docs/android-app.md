# FamilyTrack Android app

The native Android app uses Kotlin, Jetpack Compose and the Supabase Kotlin client.

## Local setup

1. Open the repository root in Android Studio.
2. Install JDK 17 and Android SDK 36.
3. Create or edit root `local.properties` (never commit it):
   ```properties
   sdk.dir=/path/to/Android/Sdk
   SUPABASE_URL=https://upuboltfwbwzauqscnfj.supabase.co
   SUPABASE_PUBLISHABLE_KEY=your-project-publishable-key
   ```
4. Sync Gradle and run the `app` configuration on a test Android device.

Only the Supabase publishable key belongs in the Android client. Never put a secret/service-role key or database password in the APK or repository. CI injects the same public project configuration when building the debug APK.

## Included

- Email/password sign-in and account creation.
- One-time pairing through the authenticated `device-pairing` Edge Function.
- Separate owner consent choices for live location, location history, device status, alerts, safe zones, screen events and app usage. All categories are opt-in and disabled by default.
- Pairing and consent state saved locally and restored only for the same signed-in owner.
- Owner-initiated full consent revocation. It pauses sharing, revokes the consent record, marks the device revoked on the server and clears the local pairing. A new family invitation is required to pair again.
- Automatic periodic app foreground/background event sync after `app_usage` consent and Android Usage Access (WorkManager, minimum 15-minute interval).
- Automatic periodic screen on/off event sync after `screen_events` consent and Android Usage Access (Android 9/API 28 or later).
- Automatic periodic battery, charging, location permission, location-services and network status sync after `device_status` consent (WorkManager, minimum 15-minute interval).
- Owner-confirmed SOS alert after `alerts` consent. It appears in the family dashboard; it does not call emergency services.
- Owner-started location sharing using an Android location foreground service.
- Ongoing notification while location sharing is active, with a Stop action.
- Safe-zone entry/exit detection while the owner-started location service is active and both location and safe-zone consent are active. Zones are refreshed periodically from the family configuration.
- No app content, messages, notification contents, passwords, typed text or screen contents are collected.

## Location permissions and behavior

- The device owner must select `location` or `location_history` consent during pairing.
- The owner must press **Start Location Sharing** in the paired Android app.
- Android asks for approximate or precise location permission. The app does not request background location permission. The service is started while the app is visible and continues with a persistent foreground-service notification.
- Android 13 and later also require notification permission for the visible sharing flow.
- Location updates are requested approximately every 60 seconds while sharing is active. Actual availability, accuracy and timing depend on Android, device hardware, network and battery settings.
- The notification includes a Stop action. The app also has an in-app Stop control.
- Pairing never starts location sharing automatically. No location is collected until the owner starts it.
- If permission is revoked or the location provider is unavailable, collection may stop. The owner can reopen the app, check permissions and start again.
- Location sharing remains a separate, visible foreground service started by the device owner. Its persistent Android notification is configured as low-importance, silent and minimal; Android still displays the foreground-service status and the owner retains a Stop action. Android may stop or restrict it after reboot, force-stop, permission changes or battery-management actions; the owner may need to reopen the app and start sharing again.

## Consent and Android limits

- Usage Access is a special Android setting controlled by the device owner. The app must not enable it silently.
- App usage, screen events and device status are scheduled in the background with WorkManager after pairing. Android may defer work due to Doze, battery optimization, force-stop, connectivity or OEM restrictions; the app does not promise exact 15-minute delivery.
- Safe-zone alerts require both `safe_zones` consent and active location sharing. The first location fix initializes the inside/outside state; alerts are sent for later transitions.
- SOS alerts require `alerts` consent and must be confirmed by the device owner. FamilyTrack does not contact emergency services.
- Location sharing is visibly indicated by an ongoing notification and can be stopped by the device owner.
- Full consent revocation is supported. Revocation removes the active device from the dashboard and prevents further telemetry writes.

## Verification status

This is still a development/debug build, not a signed production release. CI builds the web dashboard and attempts an Android debug APK build; a successful Android build uploads the APK as a GitHub Actions artifact. Auth, pairing, consent revocation, SOS, safe-zone transitions, status sync, GPS upload and dashboard realtime updates still require end-to-end tests on a physical Android device. Release signing, production deployment and migration-history reconciliation remain separate release tasks.
