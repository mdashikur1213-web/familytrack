
create schema if not exists private;
revoke all on schema private from public, anon;
grant usage on schema private to authenticated;

create table public.families (
  id uuid primary key default gen_random_uuid(),
  name text not null check (char_length(trim(name)) between 1 and 120),
  created_by uuid not null references auth.users(id) on delete restrict,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table public.family_members (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'member' check (role in ('admin','member')),
  status text not null default 'active' check (status in ('invited','active','removed')),
  created_at timestamptz not null default now(),
  unique (family_id, user_id)
);

create table public.devices (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  device_user_id uuid not null references auth.users(id) on delete restrict,
  device_name text not null check (char_length(trim(device_name)) between 1 and 120),
  platform text not null default 'android' check (platform = 'android'),
  app_version text,
  is_online boolean not null default false,
  last_seen_at timestamptz,
  last_location_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table public.device_pairing_codes (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  created_by uuid not null references auth.users(id) on delete restrict,
  code_hash text not null unique,
  expires_at timestamptz not null,
  used_at timestamptz,
  created_at timestamptz not null default now()
);

create table public.device_consents (
  id uuid primary key default gen_random_uuid(),
  device_id uuid not null references public.devices(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  consent_version text not null,
  categories text[] not null check (
    categories <@ array['location','location_history','app_usage','screen_events','device_status','alerts','safe_zones']::text[]
  ),
  granted_at timestamptz not null default now(),
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);

create table public.locations (
  id bigint generated always as identity primary key,
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  recorded_at timestamptz not null,
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  accuracy_m double precision check (accuracy_m is null or accuracy_m between 0 and 100000),
  altitude_m double precision,
  speed_mps double precision check (speed_mps is null or speed_mps between 0 and 500),
  heading_deg double precision check (heading_deg is null or heading_deg between 0 and 360),
  created_at timestamptz not null default now()
);

create table public.app_usage_events (
  id bigint generated always as identity primary key,
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  package_name text not null,
  app_label text,
  event_type text not null check (event_type in ('foreground','background')),
  event_at timestamptz not null,
  created_at timestamptz not null default now()
);

create table public.screen_events (
  id bigint generated always as identity primary key,
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  event_type text not null check (event_type in ('screen_on','screen_off')),
  event_at timestamptz not null,
  created_at timestamptz not null default now()
);

create table public.safe_zones (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  name text not null check (char_length(trim(name)) between 1 and 100),
  center_latitude double precision not null check (center_latitude between -90 and 90),
  center_longitude double precision not null check (center_longitude between -180 and 180),
  radius_m integer not null check (radius_m between 50 and 10000),
  enabled boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table public.alerts (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid references public.devices(id) on delete set null,
  alert_type text not null check (alert_type in (
    'sos','safe_zone_enter','safe_zone_exit','sharing_paused','permission_revoked',
    'location_disabled','device_offline','device_online','low_battery'
  )),
  message text,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  read_at timestamptz
);

create table public.audit_logs (
  id bigint generated always as identity primary key,
  family_id uuid not null references public.families(id) on delete cascade,
  actor_user_id uuid references auth.users(id) on delete set null,
  device_id uuid references public.devices(id) on delete set null,
  action text not null,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index family_members_user_idx on public.family_members(user_id, status);
create index devices_family_idx on public.devices(family_id, revoked_at);
create index locations_device_time_idx on public.locations(device_id, recorded_at desc);
create index locations_family_time_idx on public.locations(family_id, recorded_at desc);
create index app_usage_device_time_idx on public.app_usage_events(device_id, event_at desc);
create index screen_events_device_time_idx on public.screen_events(device_id, event_at desc);
create index safe_zones_device_idx on public.safe_zones(device_id, enabled);
create index alerts_family_time_idx on public.alerts(family_id, created_at desc);
create index audit_logs_family_time_idx on public.audit_logs(family_id, created_at desc);

create or replace function private.is_family_member(p_family_id uuid)
returns boolean
language sql stable security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.family_members fm
    where fm.family_id = p_family_id
      and fm.user_id = (select auth.uid())
      and fm.status = 'active'
  );
$$;

create or replace function private.is_family_admin(p_family_id uuid)
returns boolean
language sql stable security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.family_members fm
    where fm.family_id = p_family_id
      and fm.user_id = (select auth.uid())
      and fm.status = 'active'
      and fm.role = 'admin'
  );
$$;

create or replace function private.owns_device(p_device_id uuid, p_family_id uuid)
returns boolean
language sql stable security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.devices d
    where d.id = p_device_id
      and d.family_id = p_family_id
      and d.device_user_id = (select auth.uid())
      and d.revoked_at is null
  );
$$;

revoke all on function private.is_family_member(uuid) from public, anon;
revoke all on function private.is_family_admin(uuid) from public, anon;
revoke all on function private.owns_device(uuid, uuid) from public, anon;
grant execute on function private.is_family_member(uuid) to authenticated;
grant execute on function private.is_family_admin(uuid) to authenticated;
grant execute on function private.owns_device(uuid, uuid) to authenticated;

create or replace function private.bootstrap_family_creator()
returns trigger
language plpgsql security definer
set search_path = ''
as $$
begin
  insert into public.family_members (family_id, user_id, role, status)
  values (new.id, new.created_by, 'admin', 'active');
  return new;
end;
$$;

create trigger families_add_creator
after insert on public.families
for each row execute function private.bootstrap_family_creator();

create or replace function private.set_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

create trigger families_updated_at before update on public.families
for each row execute function private.set_updated_at();
create trigger devices_updated_at before update on public.devices
for each row execute function private.set_updated_at();
create trigger safe_zones_updated_at before update on public.safe_zones
for each row execute function private.set_updated_at();

create or replace function private.prevent_device_identity_change()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if new.family_id is distinct from old.family_id
     or new.device_user_id is distinct from old.device_user_id
     or new.platform is distinct from old.platform then
    raise exception 'Device identity fields cannot be changed';
  end if;
  return new;
end;
$$;

create trigger devices_identity_immutable
before update on public.devices
for each row execute function private.prevent_device_identity_change();

create or replace function private.prevent_consent_identity_change()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if new.device_id is distinct from old.device_id
     or new.user_id is distinct from old.user_id
     or new.consent_version is distinct from old.consent_version
     or new.categories is distinct from old.categories then
    raise exception 'Consent scope is immutable; create a new consent record';
  end if;
  return new;
end;
$$;

create trigger consent_identity_immutable
before update on public.device_consents
for each row execute function private.prevent_consent_identity_change();

create or replace function private.validate_device_family()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if new.device_id is not null and not exists (
    select 1 from public.devices d
    where d.id = new.device_id and d.family_id = new.family_id
  ) then
    raise exception 'Device must belong to the same family';
  end if;
  return new;
end;
$$;

create trigger safe_zones_device_family
before insert or update on public.safe_zones
for each row execute function private.validate_device_family();
create trigger alerts_device_family
before insert or update on public.alerts
for each row execute function private.validate_device_family();

create or replace function private.validate_telemetry_family()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if not exists (
    select 1 from public.devices d
    where d.id = new.device_id and d.family_id = new.family_id
  ) then
    raise exception 'Device must belong to the same family';
  end if;
  if new.recorded_at > now() + interval '5 minutes' then
    raise exception 'Telemetry timestamp cannot be in the future';
  end if;
  return new;
end;
$$;

create trigger locations_validate_family
before insert or update on public.locations
for each row execute function private.validate_telemetry_family();

create or replace function private.validate_event_family()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if not exists (
    select 1 from public.devices d
    where d.id = new.device_id and d.family_id = new.family_id
  ) then
    raise exception 'Device must belong to the same family';
  end if;
  if new.event_at > now() + interval '5 minutes' then
    raise exception 'Event timestamp cannot be in the future';
  end if;
  return new;
end;
$$;

create trigger app_usage_validate_family
before insert or update on public.app_usage_events
for each row execute function private.validate_event_family();
create trigger screen_events_validate_family
before insert or update on public.screen_events
for each row execute function private.validate_event_family();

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

create policy families_select_member on public.families
for select to authenticated using (private.is_family_member(id));
create policy families_insert_creator on public.families
for insert to authenticated with check (created_by = (select auth.uid()));
create policy families_update_admin on public.families
for update to authenticated using (private.is_family_admin(id))
with check (private.is_family_admin(id));

create policy family_members_select on public.family_members
for select to authenticated using (
  user_id = (select auth.uid()) or private.is_family_admin(family_id)
);
create policy family_members_insert_admin on public.family_members
for insert to authenticated with check (private.is_family_admin(family_id));
create policy family_members_update_admin on public.family_members
for update to authenticated using (private.is_family_admin(family_id))
with check (private.is_family_admin(family_id));
create policy family_members_delete_admin on public.family_members
for delete to authenticated using (private.is_family_admin(family_id));

create policy devices_select_related on public.devices
for select to authenticated using (
  device_user_id = (select auth.uid()) or private.is_family_admin(family_id)
);
create policy devices_insert_admin on public.devices
for insert to authenticated with check (private.is_family_admin(family_id));
create policy devices_update_admin on public.devices
for update to authenticated using (private.is_family_admin(family_id))
with check (private.is_family_admin(family_id));
create policy devices_delete_admin on public.devices
for delete to authenticated using (private.is_family_admin(family_id));

create policy consents_select_related on public.device_consents
for select to authenticated using (
  user_id = (select auth.uid()) or exists (
    select 1 from public.devices d
    where d.id = device_id and private.is_family_admin(d.family_id)
  )
);
create policy consents_insert_owner on public.device_consents
for insert to authenticated with check (
  user_id = (select auth.uid()) and private.owns_device(device_id,
    (select d.family_id from public.devices d where d.id = device_id))
);
create policy consents_update_owner on public.device_consents
for update to authenticated using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));

create policy locations_select_admin on public.locations
for select to authenticated using (private.is_family_admin(family_id));
create policy locations_insert_device_owner on public.locations
for insert to authenticated with check (private.owns_device(device_id, family_id));

create policy app_usage_select_admin on public.app_usage_events
for select to authenticated using (private.is_family_admin(family_id));
create policy app_usage_insert_device_owner on public.app_usage_events
for insert to authenticated with check (private.owns_device(device_id, family_id));

create policy screen_events_select_admin on public.screen_events
for select to authenticated using (private.is_family_admin(family_id));
create policy screen_events_insert_device_owner on public.screen_events
for insert to authenticated with check (private.owns_device(device_id, family_id));

create policy safe_zones_admin_all on public.safe_zones
for all to authenticated using (private.is_family_admin(family_id))
with check (private.is_family_admin(family_id));

create policy alerts_select_related on public.alerts
for select to authenticated using (
  private.is_family_admin(family_id) or
  (device_id is not null and exists (
    select 1 from public.devices d
    where d.id = device_id and d.device_user_id = (select auth.uid())
  ))
);
create policy alerts_insert_device_owner on public.alerts
for insert to authenticated with check (
  device_id is not null and private.owns_device(device_id, family_id)
);

create policy audit_logs_select_admin on public.audit_logs
for select to authenticated using (private.is_family_admin(family_id));

revoke all on all tables in schema public from anon, authenticated;
grant select, insert, update on public.families to authenticated;
grant select, insert, update, delete on public.family_members to authenticated;
grant select, insert, update, delete on public.devices to authenticated;
grant select, insert, update on public.device_consents to authenticated;
grant select, insert on public.locations to authenticated;
grant select, insert on public.app_usage_events to authenticated;
grant select, insert on public.screen_events to authenticated;
grant select, insert, update, delete on public.safe_zones to authenticated;
grant select, insert on public.alerts to authenticated;
grant select on public.audit_logs to authenticated;

grant all on all tables in schema public to service_role;
grant usage, select on all sequences in schema public to authenticated, service_role;
