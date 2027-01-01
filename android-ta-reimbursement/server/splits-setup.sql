-- TA Reimburse v2.8 - Personal splits (shared spending that is never claimed from a client)
-- Run once, after supabase-setup.sql: Dashboard > SQL Editor > New query > paste > Run.
-- Safe to re-run. It only adds things: no claim, bill, file or message is read or changed.
-- Row-level security: a person only ever sees the groups they created or joined.

create table if not exists public.split_groups (
  id          uuid primary key,
  owner       uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name        text not null check (length(name) between 1 and 60),
  combine     boolean not null default true,
  deleted     boolean not null default false,
  updated_at  timestamptz not null default now()
);

create table if not exists public.split_members (
  id          uuid primary key,
  group_id    uuid not null references public.split_groups(id) on delete cascade,
  name        text not null check (length(name) between 1 and 60),
  contact     text not null default '',
  user_id     uuid references auth.users(id) on delete set null,
  upi_id      text not null default '' check (upi_id = '' or upi_id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{1,254}@[A-Za-z][A-Za-z0-9]{1,63}$'),
  status      text not null default '' check (status in ('','INVITED','JOINED','REMOVED')),
  updated_at  timestamptz not null default now()
);
create index if not exists split_members_group on public.split_members(group_id);
create index if not exists split_members_user on public.split_members(user_id);
create index if not exists split_members_contact on public.split_members(contact) where contact <> '';

create table if not exists public.split_entries (
  id          uuid primary key,
  group_id    uuid not null references public.split_groups(id) on delete cascade,
  kind        text not null check (kind in ('EXPENSE','PAYMENT','REQUEST','COMMENT')),
  status      text not null default '',
  data        jsonb not null,
  deleted     boolean not null default false,
  created_by  uuid default auth.uid(),
  updated_by  uuid default auth.uid(),
  updated_at  timestamptz not null default now()
);
-- v2.8: comments (also when the v2.6 script was run before).
alter table public.split_entries drop constraint if exists split_entries_kind_check;
alter table public.split_entries add constraint split_entries_kind_check check (kind in ('EXPENSE','PAYMENT','REQUEST','COMMENT'));
create index if not exists split_entries_group_updated on public.split_entries(group_id, updated_at, id);

-- ---------------------------------------------------------------- helpers

create or replace function public.ta_split_owner(gid uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.split_groups g where g.id = gid and g.owner = auth.uid());
$$;

create or replace function public.ta_split_member(gid uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select public.ta_split_owner(gid)
      or exists (select 1 from public.split_members m where m.group_id = gid and m.user_id = auth.uid() and m.status = 'JOINED');
$$;

-- May the signed-in person speak for this member? Yes if it is them, or if the member has no account.
create or replace function public.ta_split_speaks(gid uuid, member text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.split_members m where m.group_id = gid and m.id::text = member
                 and (m.user_id is null or m.user_id = auth.uid()));
$$;

-- Called by the app after sign-in: links invitations sent to my e-mail / mobile to my account.
create or replace function public.accept_split_invites(my_name text default '', my_upi text default '') returns setof uuid
language plpgsql security definer set search_path = public as $$
begin
  return query
  update public.split_members m
     set user_id = auth.uid(), status = 'JOINED',
         name = case when coalesce(my_name, '') <> '' then left(my_name, 60) else m.name end,
         upi_id = coalesce(my_upi, '')
   where m.contact <> '' and m.contact = any(public.ta_my_contacts())
     and (m.user_id is null or m.user_id = auth.uid()) and m.status = 'INVITED'
  returning m.group_id;
end $$;

-- ---------------------------------------------------------------- checks on every write

create or replace function public.ta_split_group_check() returns trigger language plpgsql as $$
begin
  if tg_op = 'UPDATE' and new.owner <> old.owner then raise exception 'The owner of a group cannot be changed'; end if;
  new.updated_at := clock_timestamp();
  return new;
end $$;

create or replace function public.ta_split_member_check() returns trigger language plpgsql as $$
begin
  new.updated_at := clock_timestamp();
  if auth.uid() is null then return new; end if;   -- the dashboard, or an account being deleted
  if tg_op = 'INSERT' then
    -- The app saves with "insert, or update when it exists"; the update is then checked below.
    if exists (select 1 from public.split_members m where m.id = new.id) then return new; end if;
    if not public.ta_split_owner(new.group_id) then raise exception 'Only the group owner can add people'; end if;
    if new.user_id is not null and new.user_id <> auth.uid() then raise exception 'People join a group themselves'; end if;
    return new;
  end if;
  if new.group_id <> old.group_id then raise exception 'A person cannot move to another group'; end if;
  if new.user_id is distinct from old.user_id
     and not (old.user_id is null and new.user_id = auth.uid() and old.contact = any(public.ta_my_contacts())) then
    raise exception 'The account of a person cannot be changed';
  end if;
  if old.user_id is not null and old.user_id <> auth.uid() then
    -- Otherwise a payment meant for them could be sent somewhere else.
    if new.upi_id <> old.upi_id then raise exception 'Only the person can change their own UPI ID'; end if;
    if new.contact <> old.contact or new.name <> old.name then raise exception 'Only the person can change their own details'; end if;
  end if;
  if not public.ta_split_owner(new.group_id) and new.status not in (old.status, 'JOINED') then
    raise exception 'Only the group owner can do this';
  end if;
  return new;
end $$;

-- Adds up {"member": paise, ...}; refuses unknown people, negative numbers and fractions.
create or replace function public.ta_split_sum(gid uuid, m jsonb) returns numeric
language plpgsql stable security definer set search_path = public as $$
declare k text; v jsonb; s numeric := 0;
begin
  if m is null or jsonb_typeof(m) <> 'object' then raise exception 'The split is missing'; end if;
  for k, v in select * from jsonb_each(m) loop
    if jsonb_typeof(v) <> 'number' or (v #>> '{}')::numeric < 0 or (v #>> '{}')::numeric % 1 <> 0 then raise exception 'Amounts must be whole paise'; end if;
    if not exists (select 1 from public.split_members x where x.group_id = gid and x.id::text = k) then raise exception 'Someone in the split is not in this group'; end if;
    s := s + (v #>> '{}')::numeric;
  end loop;
  return s;
end $$;

create or replace function public.ta_split_entry_check() returns trigger language plpgsql as $$
declare d jsonb := new.data; amt numeric; payer text; payee text;
begin
  new.updated_at := clock_timestamp();
  new.updated_by := auth.uid();
  if tg_op = 'INSERT' and exists (select 1 from public.split_entries e where e.id = new.id) then return new; end if;
  if tg_op = 'UPDATE' then
    if new.group_id <> old.group_id or new.kind <> old.kind then raise exception 'An entry cannot move or change its kind'; end if;
    new.created_by := old.created_by;
  end if;

  if jsonb_typeof(d) <> 'object' or jsonb_typeof(d -> 'amount') is distinct from 'number' then raise exception 'The amount is missing'; end if;
  amt := (d ->> 'amount')::numeric;

  if new.kind = 'COMMENT' then
    -- Text about one expense of this group; only its writer can change or remove it.
    if tg_op = 'UPDATE' and old.created_by is distinct from auth.uid() then raise exception 'Only the writer can change a comment'; end if;
    if amt <> 0 or coalesce(d -> 'payers', '{}') <> '{}' or coalesce(d -> 'shares', '{}') <> '{}' or new.status <> '' then raise exception 'A comment has no amount'; end if;
    if length(trim(coalesce(d ->> 'note', ''))) not between 1 and 500 or length(d::text) > 4000 then raise exception 'A comment is 1 to 500 characters'; end if;
    if not exists (select 1 from public.split_entries e where e.group_id = new.group_id and e.kind = 'EXPENSE' and e.id::text = d ->> 'ref') then raise exception 'The expense is not in this group'; end if;
    return new;
  end if;
  if amt < 1 or amt > 1000000000 or amt % 1 <> 0 then raise exception 'The amount must be between 1 paisa and 1 crore rupees'; end if;
  if public.ta_split_sum(new.group_id, d -> 'payers') <> amt then raise exception 'What people paid does not add up to the amount'; end if;
  if public.ta_split_sum(new.group_id, d -> 'shares') <> amt then raise exception 'The split does not add up to the amount'; end if;
  if not (public.ta_text_ok(d, 'title', 100) and public.ta_text_ok(d, 'note', 500) and public.ta_text_ok(d, 'ref', 60)
          and public.ta_text_ok(d, 'category', 40) and public.ta_text_ok(d, 'mode', 20)
          and public.ta_text_ok(d, 'foreignAmount', 20) and public.ta_text_ok(d, 'fxRate', 20)) or length(d::text) > 40000 then
    raise exception 'A text field is too long';
  end if;
  if coalesce(d ->> 'currency', 'INR') !~ '^[A-Z]{3}$' then raise exception 'Currency must be a 3-letter code'; end if;
  if coalesce(d ->> 'photo', '') !~ '^([0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\.jpg)?$' then raise exception 'Unknown photo name'; end if;
  if not public.ta_num_ok(d, 'date', 7305, (current_date - date '1970-01-01') + 400) then raise exception 'The date is out of range'; end if;

  if new.kind = 'EXPENSE' then
    if new.status <> '' then raise exception 'Unknown status'; end if;
    return new;
  end if;

  if (select count(*) from jsonb_object_keys(d -> 'payers')) <> 1 or (select count(*) from jsonb_object_keys(d -> 'shares')) <> 1 then
    raise exception 'A payment is between two people';
  end if;
  select k into payer from jsonb_object_keys(d -> 'payers') k;
  select k into payee from jsonb_object_keys(d -> 'shares') k;
  if payer = payee then raise exception 'A payment is between two people'; end if;

  if new.kind = 'PAYMENT' then
    if new.status not in ('SENT','CONFIRMED','REJECTED') then raise exception 'Unknown status'; end if;
    if tg_op = 'INSERT' then
      if new.status <> 'SENT' and not public.ta_split_speaks(new.group_id, payee) then raise exception 'Only the receiver can confirm a payment'; end if;
    else
      if (d -> 'amount', d -> 'payers', d -> 'shares') is distinct from (old.data -> 'amount', old.data -> 'payers', old.data -> 'shares') then
        raise exception 'A payment cannot be edited';
      end if;
      if new.status <> old.status and not public.ta_split_speaks(new.group_id, payee) then raise exception 'Only the receiver can confirm a payment'; end if;
      if new.deleted <> old.deleted and not public.ta_split_speaks(new.group_id, payee)
         and not (old.status <> 'CONFIRMED' and public.ta_split_speaks(new.group_id, payer)) then
        raise exception 'Only the receiver can remove a confirmed payment';
      end if;
    end if;
  else
    if new.status not in ('OPEN','DECLINED') then raise exception 'Unknown status'; end if;
    if new.status = 'OPEN' and (tg_op = 'INSERT' or old.status <> 'OPEN' or old.data is distinct from new.data)
       and not public.ta_split_speaks(new.group_id, payee) then
      raise exception 'Only the person who is owed can ask for a payment';
    end if;
    if new.status = 'DECLINED' and not public.ta_split_speaks(new.group_id, payer) then raise exception 'Only the person asked can decline'; end if;
  end if;
  return new;
end $$;

drop trigger if exists ta_split_check on public.split_groups;
drop trigger if exists ta_split_check on public.split_members;
drop trigger if exists ta_split_check on public.split_entries;
create trigger ta_split_check before insert or update on public.split_groups  for each row execute function public.ta_split_group_check();
create trigger ta_split_check before insert or update on public.split_members for each row execute function public.ta_split_member_check();
create trigger ta_split_check before insert or update on public.split_entries for each row execute function public.ta_split_entry_check();

-- ---------------------------------------------------------------- row-level security

alter table public.split_groups  enable row level security;
alter table public.split_members enable row level security;
alter table public.split_entries enable row level security;

drop policy if exists split_groups_select on public.split_groups;
drop policy if exists split_groups_insert on public.split_groups;
drop policy if exists split_groups_update on public.split_groups;
create policy split_groups_select on public.split_groups for select to authenticated using (owner = auth.uid() or public.ta_split_member(id));
create policy split_groups_insert on public.split_groups for insert to authenticated with check (owner = auth.uid());
create policy split_groups_update on public.split_groups for update to authenticated using (owner = auth.uid()) with check (owner = auth.uid());

drop policy if exists split_members_select on public.split_members;
drop policy if exists split_members_insert on public.split_members;
drop policy if exists split_members_update on public.split_members;
create policy split_members_select on public.split_members for select to authenticated using (public.ta_split_member(group_id));
create policy split_members_insert on public.split_members for insert to authenticated with check (public.ta_split_owner(group_id) or (user_id = auth.uid() and public.ta_split_member(group_id)));
create policy split_members_update on public.split_members for update to authenticated
  using (public.ta_split_owner(group_id) or (user_id = auth.uid() and status = 'JOINED'))
  with check (public.ta_split_owner(group_id) or user_id = auth.uid());

drop policy if exists split_entries_select on public.split_entries;
drop policy if exists split_entries_insert on public.split_entries;
drop policy if exists split_entries_update on public.split_entries;
create policy split_entries_select on public.split_entries for select to authenticated using (public.ta_split_member(group_id));
create policy split_entries_insert on public.split_entries for insert to authenticated with check (public.ta_split_member(group_id) and created_by = auth.uid());
create policy split_entries_update on public.split_entries for update to authenticated using (public.ta_split_member(group_id)) with check (public.ta_split_member(group_id));

-- ---------------------------------------------------------------- bill photos (private bucket, v2.8)

insert into storage.buckets (id, name, public, file_size_limit)
values ('split-photos', 'split-photos', false, 5242880)
on conflict (id) do update set public = false, file_size_limit = 5242880;

-- Stored as split-photos/<group id>/<file id>.jpg. Members add and see them; nobody can replace one.
drop policy if exists split_photos_read on storage.objects;
drop policy if exists split_photos_insert on storage.objects;
create policy split_photos_read on storage.objects for select to authenticated
  using (case when bucket_id = 'split-photos' and (storage.foldername(name))[1] ~ '^[0-9a-f-]{36}$' then public.ta_split_member(((storage.foldername(name))[1])::uuid) else false end);
create policy split_photos_insert on storage.objects for insert to authenticated
  with check (case when bucket_id = 'split-photos' and (storage.foldername(name))[1] ~ '^[0-9a-f-]{36}$' then public.ta_split_member(((storage.foldername(name))[1])::uuid) else false end);

-- Signed-out (anon) users get nothing; signed-in users can't delete rows, only mark them deleted.
revoke all on public.split_groups, public.split_members, public.split_entries from anon, authenticated;
grant select, insert, update on public.split_groups, public.split_members, public.split_entries to authenticated;
revoke all on function public.accept_split_invites(text, text), public.ta_split_owner(uuid), public.ta_split_member(uuid),
  public.ta_split_speaks(uuid, text), public.ta_split_sum(uuid, jsonb) from public, anon;
grant execute on function public.accept_split_invites(text, text), public.ta_split_owner(uuid), public.ta_split_member(uuid),
  public.ta_split_speaks(uuid, text), public.ta_split_sum(uuid, jsonb) to authenticated;
