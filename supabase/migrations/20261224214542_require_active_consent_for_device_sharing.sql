drop policy if exists devices_update_related on public.devices;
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
  and (
    not sharing_enabled
    or private.has_active_consent(id, 'location')
    or private.has_active_consent(id, 'location_history')
  )
);
