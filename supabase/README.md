# Supabase setup

The isolated Supabase project is provisioned and active:

- Project ref: upuboltfwbwzauqscnfj
- Region: ap-south-1 (Mumbai)
- Project URL: https://upuboltfwbwzauqscnfj.supabase.co

The database currently contains the FamilyTrack foundation tables: families, family_members, devices, device_pairing_codes, device_consents, locations, app_usage_events, screen_events, safe_zones, alerts, and audit_logs.

RLS is enabled on every public table. Pairing codes are intentionally inaccessible to client roles. Telemetry uploads require device ownership and active consent. Realtime publication is enabled for device status, locations, app usage, screen events, and alerts.

The original schema draft was removed because it did not match the secured schema actually provisioned in the new project. Before future schema changes are merged, export/synchronize the live migration history into this repository with the Supabase CLI (supabase db pull) and review the generated SQL. Do not apply an old schema draft to this already-provisioned project.

Only the Supabase project URL and publishable/anon key may be used in client configuration. Never commit the service-role key, database password, or other server secrets.
