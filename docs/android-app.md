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
- Explicit Usage Access settings handoff.

## Consent and Android limits

- Usage Access is a special Android setting controlled by the device owner. The app must not enable it silently.
- App usage is optional and separate from location sharing.
- Pairing does not start location sharing, background collection or a monitoring service.
- Live/background location requires a separate visible opt-in flow, runtime location permission and a foreground service with an ongoing notification. These are not yet implemented.
- Usage Access can reveal foreground app package events, not app contents, messages, passwords, typed text or screen contents.
- The device owner must be able to pause or revoke sharing in the completed app.

## Current status

This is a starter implementation, not a release APK. It has not yet been compiled or tested on a physical Android device. The next milestones are to validate Gradle, Auth and Pairing, then add consent-aware visible location sharing and an optional app-usage reporting service.
