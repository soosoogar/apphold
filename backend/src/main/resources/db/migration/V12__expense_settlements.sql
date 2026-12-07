create table expense_settlements (
    id bigserial primary key,
    ledger_id bigint not null references ledgers(id),
    transaction_id bigint not null unique references transactions(id),
    payer_id bigint not null references members(id),
    payer_name varchar(50) not null,
    title varchar(100) not null,
    amount bigint not null check (amount > 0),
    mode varchar(8) not null check (mode in ('EQUAL', 'FIXED', 'RATIO')),
    created_at timestamp with time zone not null default clock_timestamp()
);
create index idx_expense_settlements_ledger on expense_settlements (ledger_id, id desc);

create table expense_shares (
    settlement_id bigint not null references expense_settlements(id) on delete cascade,
    member_id bigint not null references members(id),
    member_name varchar(50) not null,
    amount bigint not null check (amount >= 0),
    sent_at timestamp with time zone,
    received_at timestamp with time zone,
    primary key (settlement_id, member_id),
    check (received_at is null or sent_at is not null)
);
