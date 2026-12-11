-- 재실행 시 이력 보존 (#80)
alter table reconciliation_job modify column status enum('FAILED','PENDING','RUNNING','SUCCESS','SUPERSEDED') not null;
alter table reconciliation_job add column superseded_by_job_id bigint default null;
alter table mismatch_status_history add column actor_type enum('SYSTEM','USER') not null default 'USER';
