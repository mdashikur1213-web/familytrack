drop policy if exists devices_update_admin on public.devices;
drop policy if exists devices_update_owner_sharing on public.devices;

create policy devices_update_related
on public.devices
for update
to authenticated
using (
  private.is_family_admin(family_id)
  or (
    device_user_id = (select auth.uid())
    and revoked_at is null
  )
)
with check (
  private.is_family_admin(family_id)
  or (
    device_user_id = (select auth.uid())
    and revoked_at is null
  )
);
