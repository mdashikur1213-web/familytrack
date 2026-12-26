
alter table public.devices
  add column sharing_enabled boolean not null default false,
  add column location_permission text not null default 'unknown'
    check (location_permission in ('unknown','granted','denied','limited')),
  add column location_services_enabled boolean,
  add column connectivity_state text not null default 'unknown'
    check (connectivity_state in ('unknown','online','offline')),
  add column battery_percent smallint
    check (battery_percent is null or battery_percent between 0 and 100),
  add column battery_charging boolean;

create or replace function private.has_active_consent(
  p_device_id uuid,
  p_category text
)
returns boolean
language sql stable security definer
set search_path = ''
as $$
  select exists (
    select 1
    from public.device_consents c
    join public.devices d on d.id = c.device_id
    where c.device_id = p_device_id
      and c.user_id = (select auth.uid())
      and d.device_user_id = (select auth.uid())
      and d.revoked_at is null
      and c.revoked_at is null
      and c.categories @> array[p_category]::text[]
  );
$$;

revoke all on function private.has_active_consent(uuid, text) from public, anon;
grant execute on function private.has_active_consent(uuid, text) to authenticated;

drop policy if exists locations_insert_device_owner on public.locations;
create policy locations_insert_device_owner on public.locations
for insert to authenticated
with check (
  private.owns_device(device_id, family_id)
  and private.has_active_consent(device_id, 'location')
);

drop policy if exists app_usage_insert_device_owner on public.app_usage_events;
create policy app_usage_insert_device_owner on public.app_usage_events
for insert to authenticated
with check (
  private.owns_device(device_id, family_id)
  and private.has_active_consent(device_id, 'app_usage')
);

drop policy if exists screen_events_insert_device_owner on public.screen_events;
create policy screen_events_insert_device_owner on public.screen_events
for insert to authenticated
with check (
  private.owns_device(device_id, family_id)
  and private.has_active_consent(device_id, 'screen_events')
);

drop policy if exists alerts_insert_device_owner on public.alerts;
create policy alerts_insert_device_owner on public.alerts
for insert to authenticated
with check (
  device_id is not null
  and private.owns_device(device_id, family_id)
  and private.has_active_consent(device_id, 'alerts')
);

drop policy if exists devices_insert_admin on public.devices;
revoke insert on public.devices from authenticated;

drop policy if exists consents_update_owner on public.device_consents;
create policy consents_update_owner on public.device_consents
for update to authenticated
using (user_id = (select auth.uid()) and revoked_at is null)
with check (user_id = (select auth.uid()) and revoked_at is not null);

create or replace function private.prevent_consent_reactivation()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if old.revoked_at is not null and new.revoked_at is null then
    raise exception 'A revoked consent cannot be reactivated; create a new consent record';
  end if;
  if new.granted_at is distinct from old.granted_at
     or new.created_at is distinct from old.created_at then
    raise exception 'Consent timestamps cannot be changed';
  end if;
  return new;
end;
$$;

create trigger consent_no_reactivation
before update on public.device_consents
for each row execute function private.prevent_consent_reactivation();
