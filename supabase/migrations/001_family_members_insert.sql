begin;

alter table public.family_members enable row level security;
grant insert, select on public.family_members to authenticated;

-- Required by PostgREST's ON CONFLICT DO NOTHING for membership retries.
create unique index if not exists family_members_family_id_user_id_uidx
    on public.family_members (family_id, user_id);

drop policy if exists guardian_members_insert_self on public.family_members;
create policy guardian_members_insert_self
    on public.family_members for insert to authenticated
    with check (user_id = (select auth.uid()));

-- Lets Storage's membership checks and the conflict check see the caller's row.
drop policy if exists guardian_members_select_self on public.family_members;
create policy guardian_members_select_self
    on public.family_members for select to authenticated
    using (user_id = (select auth.uid()));

-- Storage upserts need UPDATE in addition to the bucket's existing SELECT and INSERT.
drop policy if exists guardian_files_update on storage.objects;
create policy guardian_files_update
    on storage.objects for update to authenticated
    using (
        bucket_id = 'guardian-files'
        and (storage.foldername(name))[1] = 'families'
        and (storage.foldername(name))[3] in ('gallery', 'camera', 'imageAlerts')
        and exists (
            select 1 from public.family_members as member
            where member.family_id::text = (storage.foldername(name))[2]
              and member.user_id = (select auth.uid())
        )
    )
    with check (
        bucket_id = 'guardian-files'
        and (storage.foldername(name))[1] = 'families'
        and (storage.foldername(name))[3] in ('gallery', 'camera', 'imageAlerts')
        and exists (
            select 1 from public.family_members as member
            where member.family_id::text = (storage.foldername(name))[2]
              and member.user_id = (select auth.uid())
        )
    );

-- The screen-sharing child prunes old frames and removes the final frames on stop.
drop policy if exists guardian_files_delete_screen on storage.objects;
create policy guardian_files_delete_screen
    on storage.objects for delete to authenticated
    using (
        bucket_id = 'guardian-files'
        and (storage.foldername(name))[1] = 'families'
        and (storage.foldername(name))[3] = 'screen'
        and exists (
            select 1 from public.family_members as member
            where member.family_id::text = (storage.foldername(name))[2]
              and member.user_id = (select auth.uid())
        )
    );

commit;
