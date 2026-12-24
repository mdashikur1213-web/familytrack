create or replace function public.rename_family_device(
  p_device_id uuid,
  p_device_name text
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_family_id uuid;
  v_old_name text;
begin
  if p_device_name is null or char_length(trim(p_device_name)) not between 1 and 120 then
    raise exception 'Device name must be between 1 and 120 characters';
  end if;

  select d.family_id, d.device_name
    into v_family_id, v_old_name
  from public.devices d
  where d.id = p_device_id
    and d.revoked_at is null;

  if v_family_id is null or not private.is_family_admin(v_family_id) then
    raise exception 'Device not found or family administrator access is required';
  end if;

  update public.devices
  set device_name = trim(p_device_name)
  where id = p_device_id
    and family_id = v_family_id
    and revoked_at is null;

  insert into public.audit_logs (family_id, actor_user_id, device_id, action, metadata)
  values (
    v_family_id,
    (select auth.uid()),
    p_device_id,
    'device_renamed',
    jsonb_build_object('old_name', v_old_name, 'new_name', trim(p_device_name))
  );

  return true;
end;
$$;

revoke all on function public.rename_family_device(uuid, text) from public, anon;
grant execute on function public.rename_family_device(uuid, text) to authenticated;
