drop policy if exists devices_update_admin_device_name on public.devices;
create policy devices_update_admin_device_name
on public.devices
for update
to authenticated
using (private.is_family_admin(family_id))
with check (private.is_family_admin(family_id));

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
  return new;
end;
$$;

revoke all on function private.guard_device_name_change() from public, anon, authenticated;

drop trigger if exists devices_guard_name_change on public.devices;
create trigger devices_guard_name_change
before update of device_name on public.devices
for each row
execute function private.guard_device_name_change();
