-- 처리 사유 코드 (#81)
alter table mismatch add column reason enum('DUPLICATE_SOURCE','KNOWN_ISSUE','MANUAL_ADJUSTED','OTHER','TEST_ORDER','TIMING') default null;
alter table mismatch_status_history add column reason enum('DUPLICATE_SOURCE','KNOWN_ISSUE','MANUAL_ADJUSTED','OTHER','TEST_ORDER','TIMING') default null;
update mismatch set reason = 'OTHER' where status = 'IGNORED';
update mismatch_status_history set reason = 'OTHER' where to_status = 'IGNORED';
