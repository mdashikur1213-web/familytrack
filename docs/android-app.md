# FamilyTrack Android app

The initial native Android project uses Kotlin, Jetpack Compose and the Supabase Kotlin client.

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

## Included in this scaffold

- Email/password sign-in and account creation.
- Consent categories shown separately before pairing.
- One-time pairing redemption through the authenticated `device-pairing` Edge Function.
- Paired device and consent categories saved locally and restored only for the same signed-in owner.
- Explicit Usage Access settings handoff.
- Owner-triggered upload of recent foreground/background app events when `app_usage` consent and Usage Access are both present.

## Consent and Android limits

- Usage Access is a special Android setting controlled by the device owner. The app must not enable it silently.
- App usage is optional and separate from location sharing.
- Pairing does not start location sharing, background collection or a monitoring service.
- Live/background location requires a separate visible opt-in flow, runtime location permission and a foreground service with an ongoing notification. These are not yet implemented.
- Usage Access can reveal foreground app package events, not app contents, messages, passwords, typed text or screen contents.
- App usage sync is manual in this build. It reads up to the latest 24 hours on first sync, then events since the previous successful sync, and uploads a maximum of 1,000 events per tap. It does not run silently in the background.
- The device owner must be able to pause or revoke sharing in the completed app.

## Current status

This is a starter implementation, not a release APK. It has not yet been compiled or tested on a physical Android device. The next milestones are to validate Gradle, Auth, Pairing and the app-usage sync on a test device, then add consent-aware visible location sharing.
