-- 정기 대조 실행 기록 (#86). run_date UNIQUE 가 여러 서버의 중복 실행을 막는다
create table scheduled_run (
    id bigint not null auto_increment primary key,
    run_date date not null,
    status varchar(10) not null,
    job_id bigint default null,
    attempts int not null default 1,
    last_error varchar(1000) default null,
    updated_at datetime(6) not null,
    constraint uq_scheduled_run_date unique (run_date)
);
