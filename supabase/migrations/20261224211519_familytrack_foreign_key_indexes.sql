
create index if not exists alerts_device_idx on public.alerts(device_id);
create index if not exists app_usage_family_idx on public.app_usage_events(family_id);
create index if not exists audit_logs_actor_idx on public.audit_logs(actor_user_id);
create index if not exists audit_logs_device_idx on public.audit_logs(device_id);
create index if not exists device_consents_device_idx on public.device_consents(device_id);
create index if not exists device_consents_user_idx on public.device_consents(user_id);
create index if not exists pairing_codes_creator_idx on public.device_pairing_codes(created_by);
create index if not exists pairing_codes_family_idx on public.device_pairing_codes(family_id);
create index if not exists devices_owner_idx on public.devices(device_user_id);
create index if not exists families_creator_idx on public.families(created_by);
create index if not exists safe_zones_family_idx on public.safe_zones(family_id);
create index if not exists screen_events_family_idx on public.screen_events(family_id);
