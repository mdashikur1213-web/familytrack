-- Device status is updated through the authenticated device-pairing Edge Function,
-- which validates owner identity and active device_status consent before using the
-- server-side database client. Remove the earlier SECURITY DEFINER RPC.
drop function if exists public.update_device_status(uuid, smallint, boolean, text, boolean, text);

-- Combine admin and consented device-owner reads into one SELECT policy.
drop policy if exists safe_zones_admin_all on public.safe_zones;
drop policy if exists safe_zones_select_device_owner on public.safe_zones;
drop policy if exists safe_zones_select_related on public.safe_zones;
create policy safe_zones_select_related
on public.safe_zones
for select
to authenticated
using (
  private.is_family_admin(family_id)
  or (
    private.owns_device(device_id, family_id)
    and private.has_active_consent(device_id, 'safe_zones')
  )
);

create policy safe_zones_insert_admin
on public.safe_zones
for insert
to authenticated
with check (private.is_family_admin(family_id));

create policy safe_zones_update_admin
on public.safe_zones
for update
to authenticated
using (private.is_family_admin(family_id))
with check (private.is_family_admin(family_id));

create policy safe_zones_delete_admin
on public.safe_zones
for delete
to authenticated
using (private.is_family_admin(family_id));
