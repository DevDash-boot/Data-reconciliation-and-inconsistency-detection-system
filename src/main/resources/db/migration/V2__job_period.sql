-- 대조 기간 (#77)
alter table reconciliation_job add column period_from date default null;
alter table reconciliation_job add column period_to date default null;
alter table reconciliation_job add column out_of_period_a int not null default 0;
alter table reconciliation_job add column out_of_period_b int not null default 0;
