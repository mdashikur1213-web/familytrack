# FamilyTrack

Consent-based Android family safety app with a responsive web dashboard.

## Current status

- [x] Separate Supabase project provisioned in Mumbai.
- [x] Database foundation with 11 tables and Row Level Security.
- [x] Realtime publication for device status and telemetry.
- [x] Authenticated, single-use device-pairing Edge Function deployed.
- [x] Initial React + TypeScript dashboard, email signup/login/password reset, family creation, device list and pairing-code UI (build/runtime test pending).
- [x] Initial Kotlin + Jetpack Compose Android scaffold with email Auth, consent choices, Usage Access settings handoff and one-time pairing UI (compile/device test pending).
- [ ] Live location service and web dashboard.
- [ ] SOS, safe zones and optional app-usage summaries.

## Web dashboard

The repository now includes a Vite + React + TypeScript dashboard. Copy `.env.example` to `.env`, then run `npm install` and `npm run dev`. The dashboard supports email signup, login, password reset, family creation, device status, and creating a one-time pairing code through the authenticated Edge Function. App-usage events are shown only when the device owner has opted in and shared them. No browser or Android client contains a service-role key.

The frontend has not yet been built or tested against a real Auth account in this environment. Configure Supabase Auth email confirmation and test signup/login before deploying.

## Android app

The native Android starter project is under `app/`. It uses Kotlin, Jetpack Compose and Supabase Kotlin SDK. See [Android setup](docs/android-app.md) for the local `local.properties` configuration and device testing steps. Pairing records the device owner's selected consent categories but does not start location or usage monitoring automatically.

## Android app

The native Android starter project is under `app/`. It uses Kotlin, Jetpack Compose and the Supabase Kotlin SDK. The consent form separates live location, location history, device status, screen on/off events, app usage, alerts and safe-zone events. See [Android setup](docs/android-app.md) for local configuration and device testing. Pairing records the device owner's selected consent categories but does not start location or usage monitoring automatically.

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

The server atomically consumes the code, creates the device, adds the user as a family member and records the selected consent categories. A code cannot be reused or redeemed after expiry.

Consent categories supported by this API: `location`, `location_history`, `app_usage`, `screen_events`, `device_status`, `alerts`, `safe_zones`.

## Privacy and safety

Location sharing must remain visible on the Android device through an ongoing notification. The device owner can pause or revoke sharing. App-usage collection requires the Android Usage Access permission, and screen-event collection must be separately disclosed. No private messages, notification contents, passwords, keystrokes or screen contents are collected.

See [architecture](docs/architecture.md) and [privacy/security](docs/privacy-security.md).
