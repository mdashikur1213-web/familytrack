-- Allow family admins to mark alerts as read without granting device owners dashboard-wide updates.
create policy alerts_update_admin_read_status
on public.alerts
for update
to authenticated
using (private.is_family_admin(family_id))
with check (private.is_family_admin(family_id));

grant update (read_at) on public.alerts to authenticated;
