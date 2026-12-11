-- 업로드 중복 방지 (#79). 기존 배치와 force 업로드는 NULL (UNIQUE 는 NULL 을 여러 개 허용)
alter table upload_batch add column content_hash varchar(64) default null;
alter table upload_batch add constraint uq_batch_type_hash unique (type, content_hash);
