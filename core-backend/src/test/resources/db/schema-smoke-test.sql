-- Smoke test for V1 + V3. Run against an empty database after both migrations:
--   psql -d <db> -f schema-smoke-test.sql
-- Lines marked "expect ERROR" must fail; the rest must succeed.
\set ON_ERROR_STOP 0
insert into users values ('00000000-0000-0000-0000-000000000001','a@x.lt','A','h'),('00000000-0000-0000-0000-000000000002','b@x.lt','B','h'),('00000000-0000-0000-0000-000000000003','c@y.lt','C','h');
insert into workspace values ('10000000-0000-0000-0000-000000000001','W1','00000000-0000-0000-0000-000000000001'),('10000000-0000-0000-0000-000000000002','W2','00000000-0000-0000-0000-000000000003');
insert into workspace_membership(id,workspace_id,user_id,role) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000001','ADMINISTRATOR'),(gen_random_uuid(),'10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','MEMBER'),(gen_random_uuid(),'10000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-000000000003','ADMINISTRATOR');
\echo T1 create channel + manager in one tx: expect OK
begin; insert into channel(id,workspace_id,created_by_user_id,name,visibility) values ('20000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','General','PUBLIC');
insert into channel_membership(id,channel_id,workspace_id,user_id,role) values (gen_random_uuid(),'20000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','MANAGER'); commit;
\echo T2 channel without manager: expect ERROR
insert into channel(id,workspace_id,created_by_user_id,name,visibility) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','Lonely','PUBLIC');
\echo T3 duplicate name case-insensitive: expect ERROR
begin; insert into channel(id,workspace_id,created_by_user_id,name,visibility) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','general','PRIVATE'); rollback;
\echo T4 user from other workspace into channel: expect ERROR
insert into channel_membership(id,channel_id,workspace_id,user_id) values (gen_random_uuid(),'20000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000003');
\echo T5 demote last manager: expect ERROR
update channel_membership set role='MEMBER' where channel_id='20000000-0000-0000-0000-000000000001';
\echo T6 add second manager then demote first: expect OK
insert into channel_membership(id,channel_id,workspace_id,user_id,role) values (gen_random_uuid(),'20000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000001','MANAGER');
update channel_membership set role='MEMBER' where user_id='00000000-0000-0000-0000-000000000002';
\echo T7 soft delete then reuse name: expect OK
begin; update channel set deleted_at=now() where id='20000000-0000-0000-0000-000000000001';
insert into channel(id,workspace_id,created_by_user_id,name,visibility) values ('20000000-0000-0000-0000-000000000002','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','GENERAL','PUBLIC');
insert into channel_membership(id,channel_id,workspace_id,user_id,role) values (gen_random_uuid(),'20000000-0000-0000-0000-000000000002','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','MANAGER'); commit;
\echo T8 hard purge of deleted channel: expect OK
delete from channel where id='20000000-0000-0000-0000-000000000001';
\echo T9 bad settings: expect ERROR x2
insert into workspace_settings(workspace_id,audit_retention_days) values ('10000000-0000-0000-0000-000000000001',10);
insert into workspace_settings(workspace_id,fallback_admin_id) values ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000003');
\echo T10 name too long / blank: expect ERROR x2
insert into channel(id,workspace_id,created_by_user_id,name,visibility) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002',repeat('a',81),'PUBLIC');
insert into channel(id,workspace_id,created_by_user_id,name,visibility) values (gen_random_uuid(),'10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002','   ','PUBLIC');
