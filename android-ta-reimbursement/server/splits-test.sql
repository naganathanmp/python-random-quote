-- Checks the rules in splits-setup.sql on a scratch database. Never run this on the live server.
-- Asha (a) owns the group, Ravi (b) is invited, Eve (c) is a stranger; Mina has no account.
create function pg_temp.as_user(u text) returns void language sql as $$ select set_config('app.uid', case when u='' then '' else '00000000-0000-0000-0000-00000000000'||u end, false) $$;
create function pg_temp.refused(q text, why text) returns void language plpgsql as $$
declare n int; begin
  begin execute q; get diagnostics n = row_count; exception when others then
    if position(lower(why) in lower(sqlerrm)) = 0 then raise exception 'WRONG REASON for %: %', q, sqlerrm; end if; raise notice 'ok refused: %', why; return; end;
  if n = 0 and why = 'no rows' then raise notice 'ok no rows touched'; return; end if;
  raise exception 'NOT REFUSED (% rows): %', n, q; end $$;
create function pg_temp.pay(st text, amt int, f text, t text, k text default 'PAYMENT') returns text language sql as $$
  select format('insert into split_entries(id,group_id,kind,status,data) values (gen_random_uuid(),%L,%L,%L,%L)', '10000000-0000-0000-0000-000000000001', k, st,
    jsonb_build_object('amount',amt,'payers',jsonb_build_object('20000000-0000-0000-0000-00000000000'||f,amt),'shares',jsonb_build_object('20000000-0000-0000-0000-00000000000'||t,amt))) $$;
set role authenticated;
select pg_temp.as_user('a');
insert into split_groups(id,owner,name) values ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','Goa');
insert into split_groups(id,owner,name) values ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','Goa 2') on conflict (id) do update set name=excluded.name;
insert into split_members(id,group_id,name,contact,user_id,upi_id,status) values
 ('20000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000001','Asha','asha@x.com','00000000-0000-0000-0000-00000000000a','asha@upi','JOINED'),
 ('20000000-0000-0000-0000-00000000000b','10000000-0000-0000-0000-000000000001','Ravi','ravi@x.com',null,'old@upi','INVITED'),
 ('20000000-0000-0000-0000-00000000000d','10000000-0000-0000-0000-000000000001','Mina','',null,'mina@upi','');
select pg_temp.refused($q$insert into split_members(id,group_id,name,user_id) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','Eve','00000000-0000-0000-0000-00000000000c')$q$,'join a group themselves');
-- Eve sees and does nothing.
select pg_temp.as_user('c');
do $$ begin assert (select count(*) from split_groups)+(select count(*) from split_members)+(select count(*) from split_entries)=0; assert (select count(*) from accept_split_invites('Eve','eve@upi'))=0; end $$;
select pg_temp.refused(pg_temp.pay('SENT',100,'a','b'),'');
select pg_temp.refused($q$update split_groups set name='x'$q$,'no rows');
-- Ravi sees nothing until he accepts, then joins with his own UPI ID.
select pg_temp.as_user('b');
do $$ begin assert (select count(*) from split_groups)=0; assert (select count(*) from accept_split_invites('Ravi K','ravi@upi'))=1; assert (select count(*) from split_groups)=1; assert (select upi_id from split_members where name='Ravi K')='ravi@upi'; end $$;
select pg_temp.refused($q$update split_members set upi_id='ravi@upi' where name='Asha'$q$,'no rows');
select pg_temp.refused($q$update split_members set upi_id='ravi@upi' where name='Mina'$q$,'no rows');
select pg_temp.refused($q$update split_groups set name='x'$q$,'no rows');
select pg_temp.refused($q$delete from split_groups$q$,'permission denied');
update split_members set upi_id='ravi2@upi' where name='Ravi K';
select pg_temp.refused($q$update split_members set user_id='00000000-0000-0000-0000-00000000000c' where name='Ravi K'$q$,'');
-- The app saves with upserts: Ravi may save their own row, but not add anyone.
insert into split_members(id,group_id,name,contact,user_id,upi_id,status) values ('20000000-0000-0000-0000-00000000000b','10000000-0000-0000-0000-000000000001','Ravi K','ravi@x.com','00000000-0000-0000-0000-00000000000b','ravi3@upi','JOINED')
 on conflict (id) do update set name=excluded.name,contact=excluded.contact,user_id=excluded.user_id,upi_id=excluded.upi_id,status=excluded.status;
do $$ begin assert (select upi_id from split_members where name='Ravi K')='ravi3@upi'; end $$;
select pg_temp.refused($q$insert into split_members(id,group_id,name,user_id,status) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','Twin','00000000-0000-0000-0000-00000000000b','JOINED')$q$,'Only the group owner');
select pg_temp.refused($q$insert into split_members(id,group_id,name) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','X')$q$,'Only the group owner');
-- Not even the owner can redirect Ravi's money.
select pg_temp.as_user('a');
select pg_temp.refused($q$update split_members set upi_id='asha@upi' where name='Ravi K'$q$,'own UPI ID');
select pg_temp.refused($q$update split_members set user_id=null, upi_id='asha@upi' where name='Ravi K'$q$,'account of a person');
select pg_temp.refused($q$update split_members set upi_id='not an id' where name='Asha'$q$,'violates check');
-- Expenses.
insert into split_entries(id,group_id,kind,data) values ('30000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001','EXPENSE',
 '{"amount":1000,"date":20000,"title":"Dinner","payers":{"20000000-0000-0000-0000-00000000000a":1000},"shares":{"20000000-0000-0000-0000-00000000000a":500,"20000000-0000-0000-0000-00000000000b":500}}');
select pg_temp.refused($q$update split_entries set data=jsonb_set(data,'{amount}','1001')$q$,'does not add up');
select pg_temp.refused($q$update split_entries set data=jsonb_set(data,'{shares}','{"20000000-0000-0000-0000-00000000000a":1500,"20000000-0000-0000-0000-00000000000b":-500}')$q$,'whole paise');
select pg_temp.refused($q$update split_entries set data=jsonb_set(data,'{shares}','{"20000000-0000-0000-0000-0000000000ff":1000}')$q$,'not in this group');
-- Ravi edits Asha's expense with an upsert, as the app does; the author stays Asha.
select pg_temp.as_user('b');
insert into split_entries(id,group_id,kind,status,data,deleted) select id,group_id,kind,status,jsonb_set(data,'{title}','"Dinner 2"'),deleted from split_entries
 on conflict (id) do update set data=excluded.data,status=excluded.status,deleted=excluded.deleted;
do $$ begin assert (select created_by::text||updated_by::text from split_entries)='00000000-0000-0000-0000-00000000000a00000000-0000-0000-0000-00000000000b'; end $$;
-- Comments (v2.8): any member writes, only the writer changes or removes them, and they never carry an amount.
create function pg_temp.say(txt text, about text default '30000000-0000-0000-0000-000000000001', amt int default 0) returns text language sql as $$
  select format('insert into split_entries(id,group_id,kind,data) values (gen_random_uuid(),%L,%L,%L)','10000000-0000-0000-0000-000000000001','COMMENT',jsonb_build_object('amount',amt,'note',txt,'ref',about,'payers','{}'::jsonb,'shares','{}'::jsonb)) $$;
do $$ begin execute pg_temp.say('Was this with tip?'); end $$;
select pg_temp.refused(pg_temp.say('  '),'1 to 500');
select pg_temp.refused(pg_temp.say('x','30000000-0000-0000-0000-0000000000ff'),'not in this group');
select pg_temp.refused(pg_temp.say('x',amt=>5),'no amount');
select pg_temp.as_user('a');
select pg_temp.refused($q$update split_entries set data=jsonb_set(data,'{note}','"changed"') where kind='COMMENT'$q$,'Only the writer');
select pg_temp.refused($q$update split_entries set deleted=true where kind='COMMENT'$q$,'Only the writer');
select pg_temp.as_user('b');
update split_entries set deleted=true where kind='COMMENT';
-- Foreign bills and photos.
update split_entries set data=data||'{"currency":"USD","foreignAmount":"0.12","fxRate":"83.2","photo":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg"}' where kind='EXPENSE';
select pg_temp.refused($q$update split_entries set data=data||'{"photo":"../../x.jpg"}' where kind='EXPENSE'$q$,'photo name');
select pg_temp.refused($q$update split_entries set data=data||'{"currency":"usd"}' where kind='EXPENSE'$q$,'3-letter');
insert into storage.objects(bucket_id,name) values ('split-photos','10000000-0000-0000-0000-000000000001/a.jpg');
select pg_temp.refused($q$update storage.objects set name='10000000-0000-0000-0000-000000000001/b.jpg' where bucket_id='split-photos'$q$,'no rows');
select pg_temp.refused($q$insert into storage.objects(bucket_id,name) values ('split-photos','not-a-group/a.jpg')$q$,'row-level security');
select pg_temp.as_user('c');
do $$ begin assert (select count(*) from storage.objects where bucket_id='split-photos')=0; end $$;
select pg_temp.refused($q$insert into storage.objects(bucket_id,name) values ('split-photos','10000000-0000-0000-0000-000000000001/c.jpg')$q$,'row-level security');
select pg_temp.as_user('b');
-- Payments: only the receiver confirms.
select pg_temp.refused(pg_temp.pay('CONFIRMED',500,'b','a'),'Only the receiver');
select pg_temp.refused(pg_temp.pay('SENT',500,'b','b'),'between two people');
do $$ begin execute pg_temp.pay('SENT',500,'b','a'); execute pg_temp.pay('CONFIRMED',300,'b','d'); end $$;
select pg_temp.refused($q$update split_entries set status='CONFIRMED' where status='SENT'$q$,'Only the receiver');
select pg_temp.refused($q$update split_entries set data=jsonb_set(jsonb_set(jsonb_set(data,'{amount}','1'),'{payers,20000000-0000-0000-0000-00000000000b}','1'),'{shares,20000000-0000-0000-0000-00000000000a}','1') where status='SENT'$q$,'cannot be edited');
select pg_temp.as_user('a');
update split_entries set status='CONFIRMED' where status='SENT';
select pg_temp.as_user('b');
select pg_temp.refused($q$update split_entries set deleted=true where kind='PAYMENT' and data->>'amount'='500'$q$,'remove a confirmed');
select pg_temp.refused($q$update split_entries set status='SENT' where kind='PAYMENT' and data->>'amount'='500'$q$,'Only the receiver');
-- A payment that did not arrive: the payer cannot turn it around, but can remove it (saved as an upsert).
do $$ begin execute pg_temp.pay('SENT',70,'b','a'); end $$;
select pg_temp.as_user('a'); update split_entries set status='REJECTED' where data->>'amount'='70';
select pg_temp.as_user('b');
select pg_temp.refused($q$insert into split_entries(id,group_id,kind,status,data) select id,group_id,kind,'CONFIRMED',data from split_entries where data->>'amount'='70' on conflict (id) do update set status=excluded.status$q$,'Only the receiver');
insert into split_entries(id,group_id,kind,status,data,deleted) select id,group_id,kind,status,data,true from split_entries where data->>'amount'='70' on conflict (id) do update set status=excluded.status,data=excluded.data,deleted=excluded.deleted;
do $$ begin assert (select deleted from split_entries where data->>'amount'='70'); end $$;
-- Requests: only the person who is owed asks, only the person asked declines.
select pg_temp.refused(pg_temp.pay('OPEN',500,'b','a','REQUEST'),'who is owed');
select pg_temp.as_user('a');
do $$ begin execute pg_temp.pay('OPEN',500,'b','a','REQUEST'); end $$;
select pg_temp.refused($q$update split_entries set status='DECLINED' where kind='REQUEST'$q$,'person asked');
select pg_temp.as_user('b');
update split_entries set status='DECLINED' where kind='REQUEST';
-- Removed people lose access at once. Signed-out visitors have none.
select pg_temp.as_user('a');
insert into split_members(id,group_id,name,contact,user_id,upi_id,status) select id,group_id,name,contact,user_id,upi_id,'REMOVED' from split_members where name='Ravi K'
 on conflict (id) do update set status=excluded.status,user_id=excluded.user_id,name=excluded.name,contact=excluded.contact,upi_id=excluded.upi_id;
select pg_temp.as_user('b');
do $$ begin assert (select count(*) from split_groups)+(select count(*) from split_entries)=0; assert (select count(*) from accept_split_invites('Ravi','ravi@upi'))=0; end $$;
select pg_temp.refused($q$update split_members set status='JOINED' where true$q$,'no rows');
-- Invited again: back in with the same account.
select pg_temp.as_user('a'); update split_members set status='INVITED' where name='Ravi K';
select pg_temp.as_user('b');
do $$ begin assert (select count(*) from accept_split_invites('Ravi K','ravi@upi'))=1; assert (select count(*) from split_groups)=1; end $$;
set role anon;
select pg_temp.refused($q$select * from split_groups$q$,'permission denied');
select pg_temp.refused($q$select * from accept_split_invites('','')$q$,'permission denied');
reset role;
-- Someone deletes their account: their name and history stay, and nothing blocks it.
select pg_temp.as_user('');
delete from auth.users where id='00000000-0000-0000-0000-00000000000b';
do $$ begin assert (select user_id is null from split_members where name='Ravi K'); end $$;
select 'ALL SERVER RULE CHECKS PASSED' as result;
