-- Atomic, single-use device pairing.
-- The public RPC is executable only by service_role; clients must call the
-- authenticated device-pairing Edge Function instead.

create or replace function private.redeem_pairing_code(
  p_code_hash text,
  p_device_user_id uuid,
  p_device_name text,
  p_categories text[],
  p_consent_version text
)
returns table (device_id uuid, family_id uuid)
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_family_id uuid;
  v_device_id uuid;
begin
  if p_device_user_id is null
     or p_device_name is null
     or char_length(trim(p_device_name)) < 1
     or char_length(trim(p_device_name)) > 120 then
    raise exception 'Invalid device details';
  end if;

  if p_consent_version is null or p_consent_version <> '2026-12-25-v1' then
    raise exception 'Unsupported consent version';
  end if;

  if coalesce(array_length(p_categories, 1), 0) < 1
     or not (p_categories <@ array[
       'location','location_history','app_usage','screen_events',
       'device_status','alerts','safe_zones'
     ]::text[]) then
    raise exception 'Invalid consent categories';
  end if;

  update public.device_pairing_codes
  set used_at = now()
  where code_hash = p_code_hash
    and used_at is null
    and expires_at > now()
  returning device_pairing_codes.family_id into v_family_id;

  if v_family_id is null then
    raise exception 'Pairing code is invalid, expired, or already used';
  end if;

  insert into public.devices (
    family_id, device_user_id, device_name, platform, is_online, last_seen_at
  )
  values (
    v_family_id, p_device_user_id, trim(p_device_name), 'android', true, now()
  )
  returning id into v_device_id;

  insert into public.family_members (family_id, user_id, role, status)
  values (v_family_id, p_device_user_id, 'member', 'active')
  on conflict (family_id, user_id) do nothing;

  insert into public.device_consents (
    device_id, user_id, consent_version, categories
  )
  values (
    v_device_id, p_device_user_id, p_consent_version, p_categories
  );

  return query select v_device_id, v_family_id;
end;
$$;

revoke all on function private.redeem_pairing_code(text, uuid, text, text[], text)
  from public, anon, authenticated;
grant usage on schema private to service_role;
grant execute on function private.redeem_pairing_code(text, uuid, text, text[], text)
  to service_role;

create or replace function public.redeem_pairing_code(
  p_code_hash text,
  p_device_user_id uuid,
  p_device_name text,
  p_categories text[],
  p_consent_version text
)
returns table (device_id uuid, family_id uuid)
language sql
security invoker
set search_path = ''
as $$
  select * from private.redeem_pairing_code(
    p_code_hash, p_device_user_id, p_device_name, p_categories, p_consent_version
  );
$$;

revoke all on function public.redeem_pairing_code(text, uuid, text, text[], text)
  from public, anon, authenticated;
grant execute on function public.redeem_pairing_code(text, uuid, text[], text, text)
  to service_role;

create index if not exists pairing_codes_expiry_idx
  on public.device_pairing_codes(expires_at)
  where used_at is null;
