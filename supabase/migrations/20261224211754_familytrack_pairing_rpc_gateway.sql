-- Expose a narrow RPC entry point for the Edge Function only.
-- The public wrapper is not executable by anon or authenticated clients.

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
grant execute on function public.redeem_pairing_code(text, uuid, text, text[], text)
  to service_role;
