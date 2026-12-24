-- FamilyTrack initial schema.
-- Review in a staging Supabase project before applying to production.
-- Clients must never use the service-role key.

create extension if not exists pgcrypto;

create or replace function public.set_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

create table if not exists public.families (
  id uuid primary key default gen_random_uuid(),
  name text not null check (char_length(name) between 1 and 120),
  created_by uuid not null references auth.users(id) on delete restrict,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.family_members (
  family_id uuid not null references public.families(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null check (role in ('admin', 'member')),
  joined_at timestamptz not null default now(),
  primary key (family_id, user_id)
);

create table if not exists public.devices (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  device_user_id uuid not null references auth.users(id) on delete restrict,
  display_name text not null default 'Android device' check (char_length(display_name) <= 100),
  platform text not null default 'android' check (platform = 'android'),
  app_version text,
  sharing_enabled boolean not null default false,
  location_permission text not null default 'unknown'
    check (location_permission in ('unknown', 'granted', 'denied', 'limited')),
  location_services_enabled boolean,
  connectivity_state text not null default 'unknown'
    check (connectivity_state in ('unknown', 'online', 'offline')),
  battery_percent smallint check (battery_percent between 0 and 100),
  battery_charging boolean,
  last_seen_at timestamptz,
  last_location_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.device_pairing_codes (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  created_by uuid not null references auth.users(id) on delete restrict,
  code_hash text not null unique,
  expires_at timestamptz not null,
  consumed_at timestamptz,
  created_at timestamptz not null default now(),
  check (expires_at > created_at)
);

create table if not exists public.device_consents (
  id uuid primary key default gen_random_uuid(),
  device_id uuid not null references public.devices(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete restrict,
  category text not null check (category in ('location', 'app_usage', 'screen_events', 'safe_zones', 'sos')),
  granted boolean not null,
  policy_version text not null,
  changed_at timestamptz not null default now()
);

create table if not exists public.locations (
  id bigint generated always as identity primary key,
  device_id uuid not null references public.devices(id) on delete cascade,
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  accuracy_m double precision check (accuracy_m >= 0 and accuracy_m <= 100000),
  altitude_m double precision,
  speed_mps double precision check (speed_mps is null or speed_mps >= 0),
  recorded_at timestamptz not null,
  received_at timestamptz not null default now(),
  source text not null default 'fused_location'
    check (source in ('fused_location', 'platform_location'))
);

create index if not exists locations_device_recorded_idx
  on public.locations (device_id, recorded_at desc);

create table if not exists public.app_usage_events (
  id bigint generated always as identity primary key,
  device_id uuid not null references public.devices(id) on delete cascade,
  package_name text not null check (char_length(package_name) between 1 and 255),
  app_label text check (app_label is null or char_length(app_label) <= 120),
  foreground_started_at timestamptz not null,
  foreground_ended_at timestamptz,
  duration_seconds integer check (duration_seconds is null or duration_seconds >= 0),
  received_at timestamptz not null default now(),
  check (foreground_ended_at is null or foreground_ended_at >= foreground_started_at)
);

create index if not exists app_usage_device_started_idx
  on public.app_usage_events (device_id, foreground_started_at desc);

create table if not exists public.screen_events (
  id bigint generated always as identity primary key,
  device_id uuid not null references public.devices(id) on delete cascade,
  event_type text not null check (event_type in ('screen_on', 'screen_off')),
  occurred_at timestamptz not null,
  received_at timestamptz not null default now()
);

create index if not exists screen_events_device_occurred_idx
  on public.screen_events (device_id, occurred_at desc);

create table if not exists public.safe_zones (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  name text not null check (char_length(name) between 1 and 100),
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  radius_m integer not null check (radius_m between 50 and 10000),
  enabled boolean not null default true,
  created_by uuid not null references auth.users(id) on delete restrict,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.alerts (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  alert_type text not null check (alert_type in (
    'sos', 'safe_zone_enter', 'safe_zone_exit', 'sharing_paused',
    'location_permission_denied', 'location_services_disabled', 'device_back_online'
  )),
  message text,
  metadata jsonb not null default '{}'::jsonb,
  occurred_at timestamptz not null default now(),
  acknowledged_at timestamptz,
  acknowledged_by uuid references auth.users(id) on delete set null
);

create index if not exists alerts_family_occurred_idx
  on public.alerts (family_id, occurred_at desc);

create table if not exists public.audit_logs (
  id bigint generated always as identity primary key,
  family_id uuid references public.families(id) on delete cascade,
  actor_user_id uuid references auth.users(id) on delete set null,
  device_id uuid references public.devices(id) on delete set null,
  action text not null,
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists audit_logs_family_created_idx
  on public.audit_logs (family_id, created_at desc);

create or replace function public.is_family_admin(target_family_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.family_members fm
    where fm.family_id = target_family_id
      and fm.user_id = (select auth.uid())
      and fm.role = 'admin'
  );
$$;

create or replace function public.owns_device(target_device_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.devices d
    where d.id = target_device_id
      and d.device_user_id = (select auth.uid())
      and d.revoked_at is null
  );
$$;

alter table public.families enable row level security;
alter table public.family_members enable row level security;
alter table public.devices enable row level security;
alter table public.device_pairing_codes enable row level security;
alter table public.device_consents enable row level security;
alter table public.locations enable row level security;
alter table public.app_usage_events enable row level security;
alter table public.screen_events enable row level security;
alter table public.safe_zones enable row level security;
alter table public.alerts enable row level security;
alter table public.audit_logs enable row level security;

create policy "family members can view their families"
on public.families for select to authenticated
using (exists (
  select 1 from public.family_members fm
  where fm.family_id = families.id and fm.user_id = (select auth.uid())
));

create policy "authenticated users can create a family"
on public.families for insert to authenticated
with check (created_by = (select auth.uid()));

create policy "family admins can update family"
on public.families for update to authenticated
using (public.is_family_admin(id))
with check (public.is_family_admin(id));

create policy "members can view family membership"
on public.family_members for select to authenticated
using (user_id = (select auth.uid()) or public.is_family_admin(family_id));

create policy "admins can add family members"
on public.family_members for insert to authenticated
with check (public.is_family_admin(family_id));

create policy "admins can remove family members"
on public.family_members for delete to authenticated
using (public.is_family_admin(family_id));

create policy "family admins and device owner can view device"
on public.devices for select to authenticated
using (public.is_family_admin(family_id) or device_user_id = (select auth.uid()));

create policy "device owner can update own device status"
on public.devices for update to authenticated
using (device_user_id = (select auth.uid()) and revoked_at is null)
with check (device_user_id = (select auth.uid()));

create policy "family admins can manage devices"
on public.devices for all to authenticated
using (public.is_family_admin(family_id))
with check (public.is_family_admin(family_id));

create policy "family admins can view pairing codes"
on public.device_pairing_codes for select to authenticated
using (public.is_family_admin(family_id));

create policy "device owner and family admin can view consents"
on public.device_consents for select to authenticated
using (user_id = (select auth.uid()) or exists (
  select 1 from public.devices d
  where d.id = device_consents.device_id
    and public.is_family_admin(d.family_id)
));

create policy "device owner can record consent"
on public.device_consents for insert to authenticated
with check (user_id = (select auth.uid()) and public.owns_device(device_id));

create policy "device owner can revoke consent"
on public.device_consents for update to authenticated
using (user_id = (select auth.uid()) and public.owns_device(device_id))
with check (user_id = (select auth.uid()) and public.owns_device(device_id));

create policy "admins can read location history"
on public.locations for select to authenticated
using (exists (
  select 1 from public.devices d
  where d.id = locations.device_id and public.is_family_admin(d.family_id)
) or public.owns_device(device_id));

create policy "paired device owner can upload locations"
on public.locations for insert to authenticated
with check (public.owns_device(device_id));

create policy "admins can read app usage"
on public.app_usage_events for select to authenticated
using (exists (
  select 1 from public.devices d
  where d.id = app_usage_events.device_id and public.is_family_admin(d.family_id)
) or public.owns_device(device_id));

create policy "device owner can upload app usage"
on public.app_usage_events for insert to authenticated
with check (public.owns_device(device_id));

create policy "admins can read screen events"
on public.screen_events for select to authenticated
using (exists (
  select 1 from public.devices d
  where d.id = screen_events.device_id and public.is_family_admin(d.family_id)
) or public.owns_device(device_id));

create policy "device owner can upload screen events"
on public.screen_events for insert to authenticated
with check (public.owns_device(device_id));

create policy "family admins manage safe zones"
on public.safe_zones for all to authenticated
using (public.is_family_admin(family_id))
with check (public.is_family_admin(family_id));

create policy "admins and device owner can read alerts"
on public.alerts for select to authenticated
using (public.is_family_admin(family_id) or public.owns_device(device_id));

create policy "device owner can create alerts"
on public.alerts for insert to authenticated
with check (public.owns_device(device_id));

create policy "admins can acknowledge alerts"
on public.alerts for update to authenticated
using (public.is_family_admin(family_id))
with check (public.is_family_admin(family_id));

create policy "admins can read audit logs"
on public.audit_logs for select to authenticated
using (family_id is not null and public.is_family_admin(family_id));

create trigger families_set_updated_at before update on public.families
for each row execute function public.set_updated_at();
create trigger devices_set_updated_at before update on public.devices
for each row execute function public.set_updated_at();
create trigger safe_zones_set_updated_at before update on public.safe_zones
for each row execute function public.set_updated_at();

-- Bootstrap the creator as the first family admin. This keeps family creation
-- and initial membership atomic without exposing an unrestricted membership insert.
create or replace function public.bootstrap_family_admin()
returns trigger
language plpgsql
security definer
set search_path = ''
as $
begin
  insert into public.family_members (family_id, user_id, role)
  values (new.id, new.created_by, 'admin');
  return new;
end;
$;

create trigger families_bootstrap_admin
after insert on public.families
for each row execute function public.bootstrap_family_admin();

-- A device owner may update telemetry/status fields, but cannot move a device
-- into another family or replace the authenticated device owner by editing a row.
create or replace function public.prevent_device_identity_change()
returns trigger
language plpgsql
set search_path = ''
as $
begin
  if new.family_id is distinct from old.family_id
     or new.device_user_id is distinct from old.device_user_id
     or new.created_at is distinct from old.created_at then
    raise exception 'Device identity fields cannot be changed';
  end if;
  return new;
end;
$;

create trigger devices_protect_identity
before update on public.devices
for each row execute function public.prevent_device_identity_change();

-- Pairing-code creation/consumption and privileged audit writes must be
-- implemented as Edge Functions with server-side authorization. The pairing
-- table intentionally has no client INSERT/UPDATE policy.
