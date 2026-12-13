-- 원천 데이터 보존 기간 (#87)
alter table upload_batch add column purged_at datetime(6) default null;
create table retention_run (
    run_date date not null primary key,
    batches int not null default 0,
    deleted_rows bigint not null default 0
);
