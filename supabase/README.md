# Supabase setup

The isolated Supabase project is provisioned and active:

- Project ref: upuboltfwbwzauqscnfj
- Region: ap-south-1 (Mumbai)
- Project URL: https://upuboltfwbwzauqscnfj.supabase.co
- Database: PostgreSQL 17

## Database

The live project currently has 17 migrations, and all 15 original/applied SQL migrations are now checked into `supabase/migrations/` using the exact remote version numbers:

- 20261224211438 - familytrack_secure_foundation
- 20261224211447 - familytrack_realtime_publication
- 20261224211509 - familytrack_device_status_and_consent_guards
- 20261224211519 - familytrack_foreign_key_indexes
- 20261224211748 - familytrack_atomic_device_pairing
- 20261224211754 - familytrack_pairing_rpc_gateway
- 20261224213518 - allow_location_history_consent_for_location_records
- 20261224213841 - device_owner_location_sharing_controls
- 20261224214354 - restrict_device_owner_sharing_updates
- 20261224214522 - combine_device_update_rls_policies
- 20261224214542 - require_active_consent_for_device_sharing
- 20261224215745 - safe_zone_owner_read_and_alert_consent
- 20261224215829 - owner_device_status_rpc
- 20261224215933 - replace_device_status_rpc_and_consolidate_safe_zone_policies
- 20261224220500 - safe_zones_realtime_publication
- 20261225001000 - familytrack_device_display_names

There are 11 public tables. RLS is enabled on all 11. Pairing codes are intentionally inaccessible to client roles. Telemetry writes require device ownership and active consent for the matching category.

The first four migrations were restored from the live `supabase_migrations.schema_migrations` history and reviewed into this repository. All migration filenames now match the live remote versions. On a fresh project, apply them in version order with the Supabase CLI. Do not reapply the initial schema to the already-provisioned project.

## Edge Functions

- `device-pairing`: ACTIVE, version 5, JWT verification enabled. Supports create, redeem, revoke and consent-validated device-status updates. Revocation pauses sharing, revokes consent and marks the device revoked.
- `POST /functions/v1/device-pairing` accepts `action=create` for active family admins and `action=redeem` for signed-in device owners.
- Pairing codes are random, 10-minute, single-use and stored as SHA-256 hashes. Active family admins are limited to five invitation creations per 15 minutes.
- The redemption RPC is restricted to service_role; anon and authenticated execution privileges were verified false.
- The device owner must explicitly confirm consent and choose one or more categories.

## Client configuration

Only the project URL and publishable key may be used in browser and Android clients. The publishable key is present in `.env.example`. Never commit a secret/service-role key, database password or other server credential.

- 20261225001000 - familytrack_device_display_names
- 20261225002000 - familytrack_device_rename_invoker_and_audit
