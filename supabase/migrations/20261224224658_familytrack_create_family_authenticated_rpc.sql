create or replace function public.create_family(p_name text)
returns table (id uuid, name text, created_at timestamptz)
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_family public.families%rowtype;
begin
  if v_user_id is null then
    raise exception 'You must be signed in to create a family';
  end if;

  if p_name is null or char_length(trim(p_name)) not between 1 and 120 then
    raise exception 'Family name must be between 1 and 120 characters';
  end if;

  insert into public.families (name, created_by)
  values (trim(p_name), v_user_id)
  returning * into v_family;

  return query select v_family.id, v_family.name, v_family.created_at;
end;
$$;

revoke all on function public.create_family(text) from public, anon;
grant execute on function public.create_family(text) to authenticated;
