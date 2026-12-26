# Privacy, Consent and Security Requirements

## Consent and transparency
- Show a plain-language disclosure before pairing and before enabling each data category.
- Keep location, app-usage and screen-event consent separate. Do not bundle optional permissions into a single vague consent.
- Display a persistent notification while background location sharing is active.
- Provide visible pause and revoke controls in the device app.
- Log consent grants, changes and revocations with timestamps and policy version.
- Do not silently re-enable a category after it has been disabled.

## Data minimization
- Collect only the fields required for the enabled feature.
- App-usage records should contain package/app identifier, foreground start/end and duration only. No screen content, messages, keystrokes, credentials or notification contents.
- Screen events should record only screen interactive/non-interactive transitions.
- Keep location history retention configurable. Provide a documented deletion process.
- Avoid storing precise location in general application logs or analytics.

## Authentication and authorization
- Require authenticated users for dashboard and device APIs.
- Use one-time, expiring, single-use pairing codes. Store only a cryptographic hash of the code.
- Enforce Row Level Security on every user-accessible table.
- An administrator may read only records belonging to devices in their family.
- A device member may read and revoke only their own device and consent.
- Do not rely on hidden UI controls as authorization.
- Keep service-role credentials server-side only.

## Threats and mitigations
| Threat | Mitigation |
|---|---|
| Unauthorized pairing | Short-lived one-time code, hash at rest, explicit acceptance |
| Cross-family data access | RLS policies, authorization tests, no client-supplied family trust |
| Stolen device session | Revocable device session, secure token storage, re-authentication for sensitive actions |
| Secret leakage | No secrets in source; CI secret store; secret scanning |
| Offline device misreported as GPS-off | Separate status fields and last-seen timestamp |
| Covert monitoring | Persistent notification, visible controls, separate consent, no stealth features |
| Excessive retention | Configurable retention and deletion workflow |

## Operational requirements
- Use HTTPS only.
- Use Android Keystore-backed secure storage for device credentials.
- Rate-limit pairing and sensitive endpoints.
- Validate timestamps, coordinates and payload sizes server-side.
- Add automated RLS tests before production use.
- Review Supabase Auth redirect URLs and allowed origins before launch.
- Do not apply migrations to production until the schema and policies have been reviewed and approved.

## Current implementation status

- All 11 public tables have RLS enabled. Current Supabase security/performance/health advisor checks report no warning-level findings.
- Pairing invitations expire after 10 minutes, are single-use, and are stored as SHA-256 hashes. Family admins can create at most five invitations per 15 minutes. Invalid-code redemption throttling remains a release hardening task.
- Device identity and consent categories are encrypted with AES-GCM using an Android Keystore key. Android app backup is disabled so encrypted local state is not restored without its device key.
- Consent revocation pauses sharing, revokes the consent record and marks the device revoked.
- All 15 applied database migrations are source-controlled with filenames matching the live migration history.

Before production release, add automated RLS/authorization tests, a documented and tested data-retention/deletion workflow, production Auth redirect/origin configuration, release signing and physical-device tests. The current Android app is a debug build and some status/activity sync actions are manual.

## Not in scope
Private messages, calls, passwords, keystrokes, screen contents, notification contents, hidden tracking, bypassing permissions, disabling uninstall, or monitoring a person without their informed and revocable consent.
