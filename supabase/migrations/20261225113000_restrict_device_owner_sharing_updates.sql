revoke update on table public.devices from authenticated;
grant update (sharing_enabled) on table public.devices to authenticated;

drop policy if exists devices_update_owner_sharing on public.devices;
create policy devices_update_owner_sharing
on public.devices
for update
to authenticated
using (
  device_user_id = (select auth.uid())
  and revoked_at is null
)
with check (
  device_user_id = (select auth.uid())
  and revoked_at is null
);

create or replace function public.set_device_sharing_state(
  p_device_id uuid,
  p_enabled boolean
)
returns boolean
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if p_enabled and not (
    private.has_active_consent(p_device_id, 'location')
    or private.has_active_consent(p_device_id, 'location_history')
  ) then
    raise exception 'Active location or location_history consent is required';
  end if;

  update public.devices
  set sharing_enabled = p_enabled
  where id = p_device_id
    and device_user_id = auth.uid()
    and revoked_at is null;

  if not found then
    raise exception 'Device not found or not owned by the signed-in user';
  end if;

  return p_enabled;
end;
$$;

revoke all on function public.set_device_sharing_state(uuid, boolean) from public, anon;
grant execute on function public.set_device_sharing_state(uuid, boolean) to authenticated;
