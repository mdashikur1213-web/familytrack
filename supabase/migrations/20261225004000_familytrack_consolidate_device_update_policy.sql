drop policy if exists devices_update_admin_device_name on public.devices;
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
    and (
      not sharing_enabled
      or private.has_active_consent(id, 'location')
      or private.has_active_consent(id, 'location_history')
    )
  )
);

create or replace function private.guard_device_name_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if new.device_name is distinct from old.device_name
     and not private.is_family_admin(old.family_id) then
    raise exception 'Only a family administrator can rename a paired device';
  end if;

  if new.sharing_enabled is distinct from old.sharing_enabled then
    if (select auth.uid()) is distinct from old.device_user_id then
      raise exception 'Only the paired device owner can change location sharing';
    end if;
    if new.sharing_enabled and not (
      private.has_active_consent(old.id, 'location')
      or private.has_active_consent(old.id, 'location_history')
    ) then
      raise exception 'Active location consent is required to enable sharing';
    end if;
  end if;

  return new;
end;
$$;

drop trigger if exists devices_guard_name_change on public.devices;
create trigger devices_guard_name_change
before update of device_name, sharing_enabled on public.devices
for each row
execute function private.guard_device_name_change();
