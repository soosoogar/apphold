create table shared_transaction_audit (
    id bigserial primary key,
    ledger_id bigint not null references ledgers(id),
    transaction_id bigint not null references transactions(id),
    actor_id bigint references members(id),
    actor_name varchar(50) not null,
    operation varchar(12) not null check (operation in ('CREATE', 'UPDATE', 'DELETE', 'ATTACH')),
    recorded_at timestamp with time zone not null default clock_timestamp(),
    before_state jsonb,
    after_state jsonb,
    attachment jsonb
);
create index idx_shared_transaction_audit_ledger on shared_transaction_audit (ledger_id, id desc);
