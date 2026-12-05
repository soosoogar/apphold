create table receipt_records (
    id bigserial primary key,
    ledger_id bigint not null references ledgers(id),
    client_id uuid not null,
    transaction_id bigint not null references transactions(id),
    merchant varchar(255),
    amount bigint not null check (amount > 0),
    occurred_at timestamp with time zone not null,
    unique (ledger_id, client_id)
);
