-- TA Reimburse v2.2 - team sync server (Supabase / PostgreSQL)
-- Run once in your Supabase project: Dashboard > SQL Editor > New query > paste > Run.
-- Safe to re-run. Every table has row-level security: a person only ever sees projects they
-- own or joined, and the bills, files and chat of those projects.

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------- tables

create table if not exists public.projects (
  id          uuid primary key,
  owner       uuid not null default auth.uid() references auth.users(id) on delete cascade,
  data        jsonb not null default '{}'::jsonb,       -- claim details, travellers, client entities
  deleted     boolean not null default false,
  updated_by  uuid default auth.uid(),
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);

create table if not exists public.project_members (
  project_id    uuid not null references public.projects(id) on delete cascade,
  contact       text not null,                          -- lower-case e-mail or +countrycode mobile
  user_id       uuid references auth.users(id) on delete set null,
  display_name  text not null default '',
  traveller_uid uuid,
  role          text not null default 'MEMBER' check (role in ('OWNER','MEMBER')),
  status        text not null default 'INVITED' check (status in ('INVITED','JOINED','REMOVED')),
  invited_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  primary key (project_id, contact)
);
create index if not exists project_members_user on public.project_members(user_id);

create table if not exists public.expenses (
  id          uuid primary key,
  project_id  uuid not null references public.projects(id) on delete cascade,
  data        jsonb not null,
  deleted     boolean not null default false,
  created_by  uuid default auth.uid(),
  updated_by  uuid default auth.uid(),
  updated_at  timestamptz not null default now()
);
create index if not exists expenses_project_updated on public.expenses(project_id, updated_at);

create table if not exists public.attachments (
  id           uuid primary key,
  project_id   uuid not null references public.projects(id) on delete cascade,
  expense_id   uuid not null references public.expenses(id) on delete cascade,
  storage_path text not null,
  sha256       text not null default '',
  data         jsonb not null default '{}'::jsonb,
  deleted      boolean not null default false,
  created_by   uuid default auth.uid(),
  updated_by   uuid default auth.uid(),
  updated_at   timestamptz not null default now()
);
create index if not exists attachments_project_updated on public.attachments(project_id, updated_at);

create table if not exists public.messages (
  id          uuid primary key,
  project_id  uuid not null references public.projects(id) on delete cascade,
  expense_id  uuid,
  author      uuid not null default auth.uid(),
  author_name text not null default '',
  body        text not null check (length(body) between 1 and 4000),
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);
create index if not exists messages_project_updated on public.messages(project_id, updated_at);

-- ---------------------------------------------------------------- server clock for sync cursors

create or replace function public.ta_touch() returns trigger language plpgsql as $$
begin
  new.updated_at := clock_timestamp();
  if tg_table_name <> 'project_members' and tg_table_name <> 'messages' then
    new.updated_by := auth.uid();
  end if;
  return new;
end $$;

do $$ declare t text; begin
  foreach t in array array['projects','project_members','expenses','attachments','messages'] loop
    execute format('drop trigger if exists ta_touch on public.%I', t);
    execute format('create trigger ta_touch before insert or update on public.%I for each row execute function public.ta_touch()', t);
  end loop;
end $$;

-- ---------------------------------------------------------------- membership helpers

create or replace function public.ta_is_member(pid uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.projects p where p.id = pid and p.owner = auth.uid())
      or exists (select 1 from public.project_members m where m.project_id = pid and m.user_id = auth.uid() and m.status = 'JOINED');
$$;

create or replace function public.ta_is_owner(pid uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.projects p where p.id = pid and p.owner = auth.uid());
$$;

-- My sign-in identities (e-mail and/or phone) in the form used for invites.
create or replace function public.ta_my_contacts() returns text[]
language sql stable security definer set search_path = public, auth as $$
  select array_remove(array[lower(u.email), case when u.phone is null or u.phone = '' then null else '+' || ltrim(u.phone, '+') end], null)
  from auth.users u where u.id = auth.uid();
$$;

-- Called by the app after sign-in: links every invitation sent to my e-mail / mobile to my account.
create or replace function public.accept_invites(my_name text default '') returns setof uuid
language plpgsql security definer set search_path = public as $$
begin
  return query
  update public.project_members m
     set user_id = auth.uid(), status = 'JOINED',
         display_name = case when coalesce(my_name, '') <> '' then my_name else m.display_name end
   where m.contact = any(public.ta_my_contacts())
     and (m.user_id is null or m.user_id = auth.uid())
     and m.status <> 'REMOVED'
  returning m.project_id;
end $$;

revoke all on function public.accept_invites(text) from public, anon;
grant execute on function public.accept_invites(text) to authenticated;

-- ---------------------------------------------------------------- row-level security

alter table public.projects        enable row level security;
alter table public.project_members enable row level security;
alter table public.expenses        enable row level security;
alter table public.attachments     enable row level security;
alter table public.messages        enable row level security;

drop policy if exists projects_select on public.projects;
drop policy if exists projects_insert on public.projects;
drop policy if exists projects_update on public.projects;
-- "owner = auth.uid()" also lets the owner's first upsert pass (Postgres checks the read rule on the new row of an upsert).
create policy projects_select on public.projects for select to authenticated using (owner = auth.uid() or public.ta_is_member(id));
create policy projects_insert on public.projects for insert to authenticated with check (owner = auth.uid());
create policy projects_update on public.projects for update to authenticated using (owner = auth.uid()) with check (owner = auth.uid());

drop policy if exists members_select on public.project_members;
drop policy if exists members_write on public.project_members;
create policy members_select on public.project_members for select to authenticated
  using (public.ta_is_member(project_id) or user_id = auth.uid() or contact = any(public.ta_my_contacts()));
-- Only the project owner invites, changes or removes members.
create policy members_write on public.project_members for all to authenticated
  using (public.ta_is_owner(project_id)) with check (public.ta_is_owner(project_id));

-- Every member sees and adds bills; a bill can be changed only by the person who added it or the owner.
do $$ declare t text; begin
  foreach t in array array['expenses','attachments'] loop
    execute format('drop policy if exists %1$s_rw on public.%1$I', t);
    execute format('drop policy if exists %1$s_select on public.%1$I', t);
    execute format('drop policy if exists %1$s_insert on public.%1$I', t);
    execute format('drop policy if exists %1$s_update on public.%1$I', t);
    execute format('create policy %1$s_select on public.%1$I for select to authenticated using (public.ta_is_member(project_id))', t);
    execute format('create policy %1$s_insert on public.%1$I for insert to authenticated with check (public.ta_is_member(project_id) and created_by = auth.uid())', t);
    execute format('create policy %1$s_update on public.%1$I for update to authenticated using (public.ta_is_member(project_id) and (created_by = auth.uid() or public.ta_is_owner(project_id))) with check (public.ta_is_member(project_id))', t);
  end loop;
end $$;

drop policy if exists messages_select on public.messages;
drop policy if exists messages_insert on public.messages;
create policy messages_select on public.messages for select to authenticated using (public.ta_is_member(project_id));
create policy messages_insert on public.messages for insert to authenticated
  with check (public.ta_is_member(project_id) and author = auth.uid());

-- ---------------------------------------------------------------- server-side checks (v2.2)
-- The app checks every bill, but anyone with a valid sign-in could call this API directly. These
-- triggers re-check what is written, so the server never stores nonsense even if the app is bypassed.
-- They check types and ranges only; claim rules such as "remarks are mandatory" stay in the app.

create or replace function public.ta_num_ok(d jsonb, k text, lo numeric, hi numeric) returns boolean
language sql immutable as $$
  select case when d -> k is null or jsonb_typeof(d -> k) = 'null' then true
              when jsonb_typeof(d -> k) <> 'number' then false
              else (d ->> k)::numeric between lo and hi end
$$;

create or replace function public.ta_text_ok(d jsonb, k text, maxlen int) returns boolean
language sql immutable as $$
  select d -> k is null or jsonb_typeof(d -> k) = 'null' or (jsonb_typeof(d -> k) = 'string' and length(d ->> k) <= maxlen)
$$;

create or replace function public.ta_validate_expense() returns trigger language plpgsql as $$
declare d jsonb := new.data;
begin
  if tg_op = 'UPDATE' then
    if new.project_id <> old.project_id then raise exception 'A bill cannot move to another project'; end if;
    if new.created_by is distinct from old.created_by then raise exception 'The creator of a bill cannot be changed'; end if;
  end if;
  if new.deleted then return new; end if;
  if jsonb_typeof(d) <> 'object' then raise exception 'Bill data must be an object'; end if;
  if not public.ta_num_ok(d, 'amount', 0, 100000000) then raise exception 'Bill amount must be a number from 0 to 10 crore'; end if;
  if not public.ta_num_ok(d, 'foreignAmount', 0, 100000000) then raise exception 'Foreign amount must be 0 or more'; end if;
  if not public.ta_num_ok(d, 'exchangeRate', 0, 100000) then raise exception 'Exchange rate must be 0 or more'; end if;
  if not public.ta_num_ok(d, 'km', 0, 100000) then raise exception 'Kilometres must be 0 or more'; end if;
  if not public.ta_num_ok(d, 'rate', 0, 10000) then raise exception 'Rate per km must be 0 or more'; end if;
  if not public.ta_num_ok(d, 'toll', 0, 1000000) then raise exception 'Toll must be 0 or more'; end if;
  -- Bill date as days since 1 Jan 1970: from 1990 to about a year ahead.
  if not public.ta_num_ok(d, 'date', 7305, (current_date - date '1970-01-01') + 400) then raise exception 'Bill date is out of range'; end if;
  if coalesce(d ->> 'currency', 'INR') !~ '^[A-Z]{3}$' then raise exception 'Currency must be a 3-letter code'; end if;
  if d ->> 'category' is not null and d ->> 'category' not in
     ('AIR_FARE','BUS_FARE','EXPENSES_DURING_TRAVEL','TRAIN_FARE','PICKUP_DROP','BOARDING','LAUNDRY',
      'LOCAL_CONVEYANCE','OTHER','TELEPHONE','VISA','INSURANCE','CAR_HIRE','CAR_PARKING') then
    raise exception 'Unknown accounting head';
  end if;
  if not (public.ta_text_ok(d, 'vendor', 300) and public.ta_text_ok(d, 'billNo', 100) and public.ta_text_ok(d, 'remarks', 2000)
          and public.ta_text_ok(d, 'mode', 100) and public.ta_text_ok(d, 'ocrText', 20000)) then
    raise exception 'A text field is too long';
  end if;
  return new;
end $$;

drop trigger if exists ta_validate on public.expenses;
create trigger ta_validate before insert or update on public.expenses for each row execute function public.ta_validate_expense();

create or replace function public.ta_validate_project() returns trigger language plpgsql as $$
declare d jsonb := new.data;
begin
  if tg_op = 'UPDATE' and new.owner <> old.owner then raise exception 'The owner of a project cannot be changed'; end if;
  if d is null or new.deleted then return new; end if;
  if jsonb_typeof(d) <> 'object' then raise exception 'Project data must be an object'; end if;
  if not public.ta_num_ok(d, 'advance', 0, 100000000) then raise exception 'Advance must be 0 or more'; end if;
  if coalesce(d ->> 'status', 'DRAFT') not in ('DRAFT','SUBMITTED','APPROVED','PAID','REJECTED') then raise exception 'Unknown claim status'; end if;
  if (d ->> 'start') is not null and (d ->> 'end') is not null and (d ->> 'end')::numeric < (d ->> 'start')::numeric then
    raise exception 'Trip end date is before the start date';
  end if;
  return new;
end $$;

drop trigger if exists ta_validate on public.projects;
create trigger ta_validate before insert or update on public.projects for each row execute function public.ta_validate_project();

alter table public.messages drop constraint if exists messages_body_len;
alter table public.messages add constraint messages_body_len check (length(body) between 1 and 4000) not valid;

-- ---------------------------------------------------------------- edit-conflict check (v2.2)
-- Saves a bill only if nobody changed it since this phone last saw it (expected = that updated_at).
-- Returns the new updated_at, or null when it was changed meanwhile (the app then shows both versions)
-- or when row-level security refused it. Runs with the caller's rights, so the policies above apply.
create or replace function public.ta_update_expense(p_id uuid, p_expected timestamptz, p_data jsonb, p_deleted boolean)
returns timestamptz language plpgsql security invoker set search_path = public as $$
declare v timestamptz;
begin
  update public.expenses set data = p_data, deleted = p_deleted
   where id = p_id and updated_at = p_expected
  returning updated_at into v;
  return v;
end $$;
grant execute on function public.ta_update_expense(uuid, timestamptz, jsonb, boolean) to authenticated;

-- No access at all for signed-out (anon) users.
revoke all on public.projects, public.project_members, public.expenses, public.attachments, public.messages from anon;
grant select, insert, update on public.projects, public.project_members, public.expenses, public.attachments to authenticated;
grant delete on public.project_members to authenticated;
grant select, insert on public.messages to authenticated;

-- ---------------------------------------------------------------- bill files (private bucket)

insert into storage.buckets (id, name, public, file_size_limit)
values ('bills', 'bills', false, 209715200)
on conflict (id) do update set public = false;

-- Files are stored as bills/<project id>/<file id>.<ext>
drop policy if exists bills_read on storage.objects;
drop policy if exists bills_insert on storage.objects;
drop policy if exists bills_update on storage.objects;
create policy bills_read on storage.objects for select to authenticated
  using (bucket_id = 'bills' and public.ta_is_member(((storage.foldername(name))[1])::uuid));
create policy bills_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'bills' and public.ta_is_member(((storage.foldername(name))[1])::uuid));
create policy bills_update on storage.objects for update to authenticated
  using (bucket_id = 'bills' and public.ta_is_member(((storage.foldername(name))[1])::uuid));
