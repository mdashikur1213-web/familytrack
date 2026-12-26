create table if not exists public.battery_history (
  id bigint generated always as identity primary key,
  family_id uuid not null references public.families(id) on delete cascade,
  device_id uuid not null references public.devices(id) on delete cascade,
  battery_percent smallint not null check (battery_percent between 0 and 100),
  charging boolean,
  recorded_at timestamptz not null default now()
);

create index if not exists battery_history_family_time_idx
  on public.battery_history (family_id, recorded_at desc);
create index if not exists battery_history_device_time_idx
  on public.battery_history (device_id, recorded_at desc);

alter table public.battery_history enable row level security;

create policy battery_history_admin_read
  on public.battery_history
  for select
  to authenticated
  using (private.is_family_admin(family_id));

revoke all on public.battery_history from anon, authenticated;
grant select on public.battery_history to authenticated;
