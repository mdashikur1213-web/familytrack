# FamilyTrack

Consent-based Android family safety app with a responsive web dashboard.

## Current status

- [x] Separate Supabase project provisioned in Mumbai.
- [x] Database foundation with 11 tables and Row Level Security.
- [x] Realtime publication for device status and telemetry.
- [x] Authenticated, single-use device-pairing Edge Function deployed.
- [x] Initial React + TypeScript dashboard, email signup/login/password reset, family creation, device list and pairing-code UI (build/runtime test pending).
- [x] Initial Kotlin + Jetpack Compose Android scaffold with email Auth, consent choices, Usage Access settings handoff and one-time pairing UI (compile/device test pending).
- [x] Owner-started Android location foreground service with ongoing notification and Start/Stop controls (device verification pending).
- [x] Dashboard latest-location map using OpenStreetMap embed (end-to-end verification pending).
- [x] Automatic consented app-usage and screen on/off event sync through WorkManager, gated by owner consent and Android Usage Access.
- [x] Owner-confirmed SOS alert with family dashboard display.
- [x] Automatic periodic battery, charging, location-permission, GPS and network status sync through the consent-validated Edge Function.
- [x] AES-GCM encrypted device identity and consent storage backed by Android Keystore; legacy plaintext preferences are migrated and removed.
- [x] Admin safe-zone configuration and owner-side entry/exit detection during active, consented location sharing.
- [x] Owner-initiated consent revocation endpoint and Android control; revocation pauses location sharing, marks the device revoked and requires a new invitation to pair again.
- [x] Automatic periodic app-usage, screen-event and device-status sync through WorkManager (15-minute periodic cadence, network constrained).\n- [ ] External SOS notifications (beyond the dashboard) and release signing.
- [ ] Physical-device, authenticated end-to-end and production deployment verification.

## Web dashboard

The repository includes a Vite + React + TypeScript dashboard. Copy `.env.example` to `.env`, then run `npm install` and `npm run dev`. The dashboard supports email signup, login, password reset, family creation, device status, one-time pairing codes, consented app-usage and screen events, SOS alerts, safe-zone configuration and a latest-location map. Location appears only after the device owner starts sharing from Android. No browser or Android client contains a service-role key.

The frontend builds in GitHub Actions. Real Auth account testing and production deployment are still required. Configure Supabase Auth email confirmation and redirect URLs before launch. For Vercel, import this repository, set the root directory to `/`, framework preset to Vite, build command to `npm run build`, output directory to `dist`, and add `VITE_SUPABASE_URL` plus `VITE_SUPABASE_PUBLISHABLE_KEY` as environment variables. `vercel.json` provides SPA routing and baseline security headers.

## Android app

The native Kotlin + Jetpack Compose app is under `app/`. It supports email Auth, owner-reviewed consent, one-time pairing, automatic consented background app-usage and screen-event sync, and owner-started location sharing through a visible Android foreground service. The service uses a persistent notification with a Stop action and does not request background location permission. Device identity and consent are encrypted with Android Keystore. Pairing never starts tracking automatically. See [Android setup](docs/android-app.md).

## Supabase

- Project URL: https://upuboltfwbwzauqscnfj.supabase.co
- Project ref: upuboltfwbwzauqscnfj
- Region: ap-south-1 (Mumbai)

Use the public publishable key in `.env.example`. It is designed for client-side use with RLS enabled. Never put a Supabase secret/service-role key in a browser app, Android app, GitHub repository or APK.

## Device pairing API

The deployed function is:

`POST https://upuboltfwbwzauqscnfj.supabase.co/functions/v1/device-pairing`

It requires a signed-in Supabase Auth user JWT in the Authorization header and the project publishable key in the apikey header. Use `supabase.functions.invoke('device-pairing', ...)` from an authenticated Supabase client.

### Create a pairing code (family admin only)

Request body:

```json
{
  "action": "create",
  "family_id": "FAMILY_UUID"
}
```

The response returns a 12-character code formatted in groups, valid for 10 minutes and redeemable once. Only the code hash is stored in the database.

### Redeem a pairing code (device owner)

The device owner must sign in, review the consent categories and explicitly confirm before the app sends:

```json
{
  "action": "redeem",
  "code": "ABCD-EFGH-JKLM",
  "device_name": "My Android phone",
  "consent_confirmed": true,
  "consent_categories": ["location", "device_status"]
}
```

The server atomically consumes the code, creates the device, adds the user as a family member and records the selected consent categories. A code cannot be reused or redeemed after expiry. Family admins can create at most five invitations per 15 minutes.

Consent categories supported by this API: `location`, `location_history`, `app_usage`, `screen_events`, `device_status`, `alerts`, `safe_zones`.

## Privacy and safety

Location sharing must remain visible on the Android device through an ongoing notification. The device owner can pause location sharing or revoke all consent from the Android app. App-usage collection requires the Android Usage Access permission, and screen-event collection must be separately disclosed. No private messages, notification contents, passwords, keystrokes or screen contents are collected.

All 21 live Supabase migrations are source-controlled under `supabase/migrations/` with filenames matching remote migration history. See [architecture](docs/architecture.md), [Android setup](docs/android-app.md) and [privacy/security](docs/privacy-security.md).

## CI

GitHub Actions builds the web dashboard and Android debug APK for pull requests targeting `main`. Successful Android builds upload a `familytrack-debug-apk` artifact. The PR remains a draft until reproducible migrations, successful CI, authenticated end-to-end tests and physical-device verification are complete.
