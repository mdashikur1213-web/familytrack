drop function if exists public.rename_family_device(uuid, text);

grant update (device_name) on public.devices to authenticated;

create or replace function private.audit_device_name_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if new.device_name is distinct from old.device_name then
    insert into public.audit_logs (
      family_id,
      actor_user_id,
      device_id,
      action,
      metadata
    )
    values (
      new.family_id,
      (select auth.uid()),
      new.id,
      'device_renamed',
      jsonb_build_object(
        'old_name', old.device_name,
        'new_name', new.device_name
      )
    );
  end if;
  return new;
end;
$$;

revoke all on function private.audit_device_name_change() from public, anon, authenticated;

drop trigger if exists devices_audit_name_change on public.devices;
create trigger devices_audit_name_change
after update of device_name on public.devices
for each row
execute function private.audit_device_name_change();
