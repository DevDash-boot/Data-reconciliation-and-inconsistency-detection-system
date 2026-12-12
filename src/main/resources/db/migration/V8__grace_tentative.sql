-- 날짜 경계 유예와 보류 표시 (#83)
alter table reconciliation_job add column grace_minutes int not null default 0;
alter table mismatch add column tentative bit not null default 0;
alter table mismatch add column tentative_reason varchar(20) default null;
