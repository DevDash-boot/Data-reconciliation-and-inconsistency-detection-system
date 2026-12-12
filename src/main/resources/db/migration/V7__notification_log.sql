-- 알림 중복 방지와 전송 기록 (#82)
create table notification_log (
    id bigint not null auto_increment,
    rule varchar(40) not null,
    job_id bigint not null,
    channel varchar(10) not null,
    status varchar(10) not null,
    message varchar(1000) not null,
    created_at datetime(6) not null,
    primary key (id),
    constraint uq_notification_rule_job unique (rule, job_id)
);
