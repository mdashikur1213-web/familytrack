create or replace function public.set_device_sharing_state(
  p_device_id uuid,
  p_enabled boolean
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_device public.devices%rowtype;
begin
  select * into v_device
  from public.devices
  where id = p_device_id
    and device_user_id = auth.uid()
    and revoked_at is null
  for update;

  if not found then
    raise exception 'Device not found or not owned by the signed-in user';
  end if;

  if p_enabled and not (
    private.has_active_consent(p_device_id, 'location')
    or private.has_active_consent(p_device_id, 'location_history')
  ) then
    raise exception 'Active location or location_history consent is required';
  end if;

  update public.devices
  set sharing_enabled = p_enabled
  where id = p_device_id;

  return p_enabled;
end;
$$;

revoke all on function public.set_device_sharing_state(uuid, boolean) from public, anon;
grant execute on function public.set_device_sharing_state(uuid, boolean) to authenticated;

create or replace function private.update_device_last_location()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.devices
  set last_location_at = new.recorded_at,
      last_seen_at = greatest(coalesce(last_seen_at, new.recorded_at), new.recorded_at)
  where id = new.device_id
    and family_id = new.family_id;
  return new;
end;
$$;

drop trigger if exists locations_update_device_last_location on public.locations;
create trigger locations_update_device_last_location
after insert on public.locations
for each row execute function private.update_device_last_location();
