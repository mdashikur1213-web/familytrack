# FamilyTrack Architecture

## Scope
FamilyTrack is a consent-based Android family safety application with a responsive web dashboard. The enrolled device owner must knowingly opt in, see when sharing is active, and be able to pause or revoke sharing at any time.

## System components
- **Android app (Kotlin):** onboarding, authenticated device pairing, foreground location service, transparent sharing notification, optional Usage Access summaries, screen-interaction event summaries, SOS, safe-zone monitoring, local retry queue.
- **Web dashboard (React + TypeScript):** administrator sign-in, paired-device status, map and location timeline, battery/last-seen status, safe zones, SOS and alert history.
- **Supabase:** Auth, PostgreSQL, Row Level Security, Realtime and narrowly scoped Edge Functions for privileged operations.
- **Build and delivery:** GitHub Actions for tests and Android builds. Signing credentials are stored only as repository/environment secrets.

## Trust boundaries
1. Device user authenticates and accepts a one-time pairing invitation.
2. Pairing codes are generated server-side, short-lived, single-use and stored only as hashes.
3. A family administrator can see only devices paired into a family where they have the administrator role.
4. The device user can view and revoke their own device sharing and consent.
5. Device telemetry writes are authenticated, limited to the paired device identity, and require active consent for the corresponding data category. Privileged operations use Edge Functions; the service-role key never ships in a client.
6. Realtime subscriptions are subject to the same RLS rules as table reads.

## Data flow
1. Administrator creates an expiring pairing invitation.
2. Device user installs the app, signs in, reviews the exact data categories and accepts the invitation.
3. Android requests only the permissions needed for the selected features.
4. When location sharing is active, a visible foreground service obtains location updates and queues them locally when offline.
5. Authenticated uploads persist location and device status. The dashboard subscribes to authorized updates and displays the last successful report time.
6. If permission is revoked, system location is disabled, sharing is paused, or the device goes offline, the app reports distinct states when it can communicate. Offline events are queued and uploaded later.

## Supabase project
- **Project:** FamilyTrack
- **Project ref:** `upuboltfwbwzauqscnfj`
- **Region:** Mumbai (`ap-south-1`)
- **Project URL:** `https://upuboltfwbwzauqscnfj.supabase.co`
- **Database:** PostgreSQL 17
- **Provisioning status:** active and healthy
- **Edge Function:** `device-pairing` (ACTIVE, JWT verification enabled)
- **Database migrations:** six applied; the live history is listed in `supabase/README.md`.

### Database tables
- `families`, `family_members`, `devices`
- `device_pairing_codes`, `device_consents`
- `locations`, `app_usage_events`, `screen_events`
- `safe_zones`, `alerts`, `audit_logs`

RLS is enabled on all 11 public tables. The pairing-code table intentionally has no client policies or authenticated grants; pairing operations must go through a server-side Edge Function. Telemetry insert policies require both device ownership and an active consent for the relevant category. Private authorization helpers are kept in the non-exposed `private` schema.

### Device pairing
- Admins create a one-time code through the authenticated `device-pairing` Edge Function.
- Codes expire after 10 minutes; only SHA-256 hashes are stored.
- The device owner must authenticate and explicitly confirm consent categories.
- Redemption is atomic: the database consumes the code, creates the device, adds the member and records consent in one transaction.
- The privileged database RPC can be executed only by `service_role`; direct anon/authenticated execution was tested and denied.
- The Edge Function requires a valid user JWT (`verify_jwt=true)).

## Device status model
Do not collapse all failures into a generic offline state. Track:
- `sharing_enabled`: user-controlled sharing toggle.
- `location_permission`: granted / denied / limited / unknown.
- `location_services_enabled`: enabled / disabled / unknown.
- `connectivity_state`: online / offline / unknown.
- `battery_percent` and `battery_charging`: device-reported battery state.
- `last_seen_at`: last successful authenticated check-in.
- `last_location_at`: timestamp of last accepted location.
A remote dashboard cannot receive an instant event from a powered-off or disconnected device. Show the last known state and timestamp instead of claiming GPS was disabled.

## Android platform constraints
- Background location requires Android runtime permission and an appropriately declared foreground service. The app must show an ongoing notification while sharing.
- Android may throttle background work; OEM battery-management settings can affect delivery.
- UsageStatsManager requires the device user to explicitly grant Usage Access in Android settings. It exposes usage/foreground-app events, not private content or every in-app screen.
- Screen on/off events are device-interaction metadata only and must be disclosed.
- Never use Accessibility Service, notification scraping, keylogging, screen capture, hidden services or anti-uninstall techniques for monitoring.

## Delivery sequence
1. Foundation: architecture, privacy model, isolated Supabase project, database schema, RLS and Realtime publication. **Completed.**
2. Authenticated pairing backend and atomic one-time pairing. **Backend deployed; UI and end-to-end device test pending.**
3. Admin signup/login UI and family setup.
4. Android consent and visible location-sharing service.
5. Dashboard, device status and location timeline.
6. SOS and safe zones.
7. Optional app-usage and screen event summaries.
8. Tests, security review, CI and release packaging.

## Environment configuration
See `.env.example`. Browser and Android clients may use only the Supabase project URL and publishable key. Never expose a service-role key, database password, signing key or private API token.
