alter table transactions add column client_id uuid;
alter table transactions add constraint uq_transactions_ledger_client_id unique (ledger_id, client_id);
