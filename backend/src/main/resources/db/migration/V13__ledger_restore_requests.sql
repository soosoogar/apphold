create table ledger_restore_requests (
    source_ledger_id bigint not null references ledgers(id),
    client_id uuid not null,
    restored_ledger_id bigint not null references ledgers(id),
    primary key (source_ledger_id, client_id)
);
