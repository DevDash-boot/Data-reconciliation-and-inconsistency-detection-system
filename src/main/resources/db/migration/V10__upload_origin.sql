-- 원천 수집 (#85). 기존 배치는 CSV, verified 는 NULL(해당 없음)
alter table upload_batch add column origin varchar(10) not null default 'CSV';
alter table upload_batch add column period_from date default null;
alter table upload_batch add column period_to date default null;
alter table upload_batch add column expected_rows int default null;
alter table upload_batch add column expected_amount_sum bigint default null;
alter table upload_batch add column verified bit default null;
