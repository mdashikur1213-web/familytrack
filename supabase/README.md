# Supabase setup

The isolated Supabase project is provisioned and active:

- Project ref: upuboltfwbwzauqscnfj
- Region: ap-south-1 (Mumbai)
- Project URL: https://upuboltfwbwzauqscnfj.supabase.co
- Database: PostgreSQL 17

## Database

The live project has six migrations:

- 20261224211438 - familytrack_secure_foundation
- 20261224211447 - familytrack_realtime_publication
- 20261224211509 - familytrack_device_status_and_consent_guards
- 20261224211519 - familytrack_foreign_key_indexes
- 20261224211748 - familytrack_atomic_device_pairing
- 20261224211754 - familytrack_pairing_rpc_gateway

There are 11 public tables. RLS is enabled on all 11. Pairing codes are intentionally inaccessible to client roles. Telemetry writes require device ownership and active consent for the matching category.

The first four migrations were applied during initial project provisioning. Before treating this repository as a fully reproducible database migration source, export and review those original migrations from the live project with the Supabase CLI (supabase db pull). Do not reapply the initial schema to the already-provisioned project.

## Edge Functions

- `device-pairing`: ACTIVE, JWT verification enabled.
- `POST /functions/v1/device-pairing` accepts `action=create` for active family admins and `action=redeem` for signed-in device owners.
- Pairing codes are random, 10-minute, single-use and stored as SHA-256 hashes.
- The redemption RPC is restricted to service_role; anon and authenticated execution privileges were verified false.
- The device owner must explicitly confirm consent and choose one or more categories.

## Client configuration

Only the project URL and publishable key may be used in browser and Android clients. The publishable key is present in `.env.example`. Never commit a secret/service-role key, database password or other server credential.
