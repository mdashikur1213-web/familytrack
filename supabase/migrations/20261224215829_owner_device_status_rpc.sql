-- Narrow authenticated RPC for owner-reported device status.
-- The device owner cannot directly update device status columns.
create or replace function public.update_device_status(
  p_device_id uuid,
  p_battery_percent smallint,
  p_battery_charging boolean,
  p_location_permission text,
  p_location_services_enabled boolean,
  p_connectivity_state text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;

  if p_battery_percent is not null and (p_battery_percent < 0 or p_battery_percent > 100) then
    raise exception 'Battery percentage must be between 0 and 100';
  end if;

  if p_location_permission not in ('unknown', 'granted', 'denied', 'limited') then
    raise exception 'Invalid location permission state';
  end if;

  if p_connectivity_state not in ('unknown', 'online', 'offline') then
    raise exception 'Invalid connectivity state';
  end if;

  update public.devices as d
  set
    battery_percent = p_battery_percent,
    battery_charging = p_battery_charging,
    location_permission = p_location_permission,
    location_services_enabled = p_location_services_enabled,
    connectivity_state = p_connectivity_state,
    is_online = true,
    last_seen_at = now(),
    updated_at = now()
  where d.id = p_device_id
    and d.device_user_id = auth.uid()
    and d.revoked_at is null
    and private.has_active_consent(d.id, 'device_status');

  if not found then
    raise exception 'Device not found, not owned by this user, or device-status consent is inactive';
  end if;
end;
$$;

revoke all on function public.update_device_status(uuid, smallint, boolean, text, boolean, text)
  from public, anon, authenticated;
grant execute on function public.update_device_status(uuid, smallint, boolean, text, boolean, text)
  to authenticated;
