-- V1 baseline (#76): ddl-auto 로 만들던 스키마를 MySQL 8.0 에서 덤프한 것. 인덱스·제약 이름을 그대로 둔다.
-- 이미 테이블이 있는 DB 는 baseline-on-migrate 로 이 파일을 건너뛴다. 이 파일은 수정하지 말고 V2 부터 추가한다.

create table app_user (
    id bigint not null auto_increment,
    created_at datetime(6) not null,
    password varchar(100) not null,
    role enum('ADMIN','USER') not null,
    username varchar(30) not null,
    primary key (id),
    constraint uq_app_user_username unique (username)
);

create table upload_batch (
    id bigint not null auto_increment,
    created_at datetime(6) not null,
    error_rows int not null,
    file_name varchar(255) not null,
    total_rows int not null,
    type enum('ORDER','PAYMENT') not null,
    valid_rows int not null,
    primary key (id)
);

create table source_payment (
    id bigint not null auto_increment,
    amount bigint not null,
    merchant_uid varchar(100) not null,
    paid_at datetime(6) not null,
    payment_id varchar(100) not null,
    row_no int not null,
    status varchar(20) not null,
    batch_id bigint not null,
    primary key (id),
    constraint FKvp5x7vhrnjw84w1iwumvy1fm foreign key (batch_id) references upload_batch (id)
);
create index idx_payment_batch_key on source_payment (batch_id, merchant_uid);

create table source_order (
    id bigint not null auto_increment,
    order_no varchar(100) not null,
    ordered_at datetime(6) not null,
    row_no int not null,
    status varchar(20) not null,
    total_amount bigint not null,
    batch_id bigint not null,
    primary key (id),
    constraint FK3cdkrqyuyljlktnmg89yrgt9d foreign key (batch_id) references upload_batch (id)
);
create index idx_order_batch_key on source_order (batch_id, order_no);

create table reconciliation_job (
    id bigint not null auto_increment,
    active_key varchar(100) default null,
    created_at datetime(6) not null,
    duplicate_count int not null,
    error_message varchar(1000) default null,
    excluded_a int not null,
    excluded_b int not null,
    finished_at datetime(6) default null,
    job_key varchar(100) default null,
    missing_in_a_count int not null,
    missing_in_b_count int not null,
    started_at datetime(6) default null,
    status enum('FAILED','PENDING','RUNNING','SUCCESS') not null,
    strategy varchar(50) not null,
    total_a int not null,
    total_b int not null,
    value_diff_count int not null,
    order_batch_id bigint not null,
    payment_batch_id bigint not null,
    primary key (id),
    constraint uq_job_active_key unique (active_key),
    constraint FK3kmigj70as7nx4e4ro51pq92j foreign key (order_batch_id) references upload_batch (id),
    constraint FKmuxe44ubw22n34dmb8sw23ox foreign key (payment_batch_id) references upload_batch (id)
);
create index idx_job_key on reconciliation_job (job_key);

create table mismatch (
    id bigint not null auto_increment,
    created_at datetime(6) not null,
    diff_detail varchar(2000) default null,
    match_key varchar(100) not null,
    memo varchar(500) default null,
    resolved_at datetime(6) default null,
    resolved_by varchar(50) default null,
    status enum('IGNORED','OPEN','RESOLVED') not null,
    type enum('DUPLICATE','MISSING_IN_A','MISSING_IN_B','VALUE_DIFF') not null,
    job_id bigint not null,
    primary key (id),
    constraint uq_mismatch_job_key unique (job_id, match_key),
    constraint FKfjqrh1ft0p4rv1jt7r9uxwv73 foreign key (job_id) references reconciliation_job (id)
);
create index idx_mismatch_job_type on mismatch (job_id, type);
create index idx_mismatch_job_status on mismatch (job_id, status);

create table mismatch_status_history (
    id bigint not null auto_increment,
    changed_at datetime(6) not null,
    changed_by varchar(50) not null,
    from_status enum('IGNORED','OPEN','RESOLVED') not null,
    memo varchar(500) default null,
    mismatch_id bigint not null,
    to_status enum('IGNORED','OPEN','RESOLVED') not null,
    primary key (id)
);
create index idx_history_mismatch on mismatch_status_history (mismatch_id);

create table mismatch_ai_analysis (
    id bigint not null auto_increment,
    analyzed_at datetime(6) not null,
    analyzed_by varchar(50) not null,
    cause varchar(1000) not null,
    confidence enum('HIGH','LOW','MEDIUM') not null,
    evidence varchar(2000) default null,
    mismatch_id bigint not null,
    recommendation enum('IGNORED','KEEP_OPEN','RESOLVED') not null,
    primary key (id),
    constraint uq_ai_analysis_mismatch unique (mismatch_id)
);

create table mismatch_group_label (
    id bigint not null auto_increment,
    description varchar(500) default null,
    generated_at datetime(6) not null,
    group_key varchar(300) not null,
    job_id bigint not null,
    name varchar(100) not null,
    recommendation enum('IGNORED','KEEP_OPEN','RESOLVED') not null,
    primary key (id),
    constraint uq_group_label_job_key unique (job_id, group_key)
);

create table job_ai_summary (
    id bigint not null auto_increment,
    generated_at datetime(6) not null,
    generated_by varchar(50) not null,
    headline varchar(300) not null,
    job_id bigint not null,
    previous_job_id bigint default null,
    summary varchar(2000) not null,
    watch_points varchar(1000) default null,
    primary key (id),
    constraint uq_job_ai_summary_job unique (job_id)
);
