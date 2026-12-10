-- 취소·환불 금액 (#78)
alter table source_payment add column cancel_amount bigint not null default 0;
alter table source_order add column refund_amount bigint not null default 0;
