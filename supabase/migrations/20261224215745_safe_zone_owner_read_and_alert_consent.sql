-- Allow the paired device owner to read only their family's configured zones
-- after explicitly granting safe_zones consent.
drop policy if exists safe_zones_select_device_owner on public.safe_zones;
create policy safe_zones_select_device_owner
on public.safe_zones
for select
to authenticated
using (
  private.owns_device(device_id, family_id)
  and private.has_active_consent(device_id, 'safe_zones')
);

-- Safe-zone enter/exit events are authorized by safe_zones consent.
-- Other safety alerts, including SOS, still require alerts consent.
drop policy if exists alerts_insert_device_owner on public.alerts;
create policy alerts_insert_device_owner
on public.alerts
for insert
to authenticated
with check (
  device_id is not null
  and private.owns_device(device_id, family_id)
  and (
    (
      alert_type in ('safe_zone_enter', 'safe_zone_exit')
      and private.has_active_consent(device_id, 'safe_zones')
    )
    or (
      alert_type not in ('safe_zone_enter', 'safe_zone_exit')
      and private.has_active_consent(device_id, 'alerts')
    )
  )
);
