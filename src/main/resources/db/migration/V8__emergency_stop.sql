-- 비상 정지 기록 (이슈 #14).
-- 추가만 하는 기록이다: 정지(active = true)와 재개(active = false)를 모두 한 줄씩 남기고,
--   현재 상태는 id가 가장 큰 줄이다. 고치거나 지우지 않으므로 언제 왜 멈추고 풀었는지 감사 기록이 된다.
-- 정지 중에는 증권사로 새 주문을 보내지 않는다(OrderDispatcher). 이 테이블을 읽지 못하면 정지로 간주한다.
create table emergency_stop (
    id         bigint generated always as identity primary key,
    active     boolean     not null,
    reason     text        not null check (length(btrim(reason)) > 0 and length(reason) <= 200),
    created_at timestamptz not null default now()
);

alter table emergency_stop enable row level security;
