-- 불일치 연속 추적과 자동 해소 (#84). 기존 Job 은 NULL 이라 이어 보지 않는다
alter table reconciliation_job add column scope_key varchar(100) default null;
create index idx_job_scope on reconciliation_job (scope_key, status);
alter table mismatch add column first_seen_job_id bigint default null;
