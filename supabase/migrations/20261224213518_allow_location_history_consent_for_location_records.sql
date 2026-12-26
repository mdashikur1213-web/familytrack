drop policy if exists locations_insert_device_owner on public.locations;

create policy locations_insert_device_owner
on public.locations
for insert
to authenticated
with check (
  private.owns_device(device_id, family_id)
  and (
    private.has_active_consent(device_id, 'location')
    or private.has_active_consent(device_id, 'location_history')
  )
);
