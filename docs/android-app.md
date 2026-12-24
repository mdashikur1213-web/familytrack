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

Only the Supabase publishable key belongs in the Android client. Never put a secret/service-role key or database password in the APK or repository.

## Included

- Email/password sign-in and account creation.
- Separate consent choices for live location, location history, device status, alerts, safe zones, screen events and app usage.
- One-time pairing through the authenticated `device-pairing` Edge Function.
- Device and consent state saved locally and restored only for the same signed-in owner.
- Optional app usage sync, manually triggered by the device owner, after `app_usage` consent and Android Usage Access are both enabled.
- Foreground/background app transition events only. No app content, notifications, messages, passwords, typed text or screen contents.
- Owner-started location sharing using an Android location foreground service.
- Ongoing notification while location sharing is active, with a Stop action.
- In-app Start and Stop controls.
- Location upload with timestamp, latitude, longitude and available accuracy/movement metadata.
- Web dashboard map showing the latest location shared by each selected device and recent location updates. The map is embedded from OpenStreetMap, and the selected coordinates are included in the map request.

## Location permissions and behavior

- The device owner must select `location` or `location_history` consent during pairing.
- The owner must press **Start Location Sharing** in the paired Android app.
- Android asks for approximate or precise location permission. The app does not request background location permission. The service is started while the app is visible and continues with a persistent foreground-service notification.
- Android 13 and later also require notification permission for the visible sharing flow.
- Location updates are requested approximately every 60 seconds while sharing is active. Actual availability, accuracy and timing depend on Android, device hardware, network and battery settings.
- The notification includes a Stop action. The app also has an in-app Stop control.
- Pairing never starts location sharing automatically. No location is collected until the owner starts it.
- If permission is revoked or the location provider is unavailable, collection may stop. The owner can reopen the app, check permissions and start again.
- The app does not silently restart location sharing after the service stops or the device reboots.

## Consent and Android limits

- Usage Access is a special Android setting controlled by the device owner. The app must not enable it silently.
- App usage sync is manual in this build. It does not run silently in the background.
- Live location sharing is visibly indicated by an ongoing notification and can be stopped by the device owner.
- The owner can stop location sharing from the app or ongoing notification. Full consent revocation and re-consent UI is not yet implemented; the database prevents revoked consent records from being reactivated, and a future re-consent flow must create a new record.

## Verification status

This is a development build, not a release APK. The Android and web builds have not yet been confirmed by CI, and Auth, pairing, location permission, GPS upload and map display still require end-to-end tests on a physical Android device. The repository CI workflow now attempts both web and Android builds on pushes and pull requests.
