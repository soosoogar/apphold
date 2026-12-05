alter table payment_methods
    add column linked_account_id bigint references payment_methods(id),
    add constraint payment_method_link_type check (linked_account_id is null or type = 'DEBIT_CARD');

alter table transactions
    add column debit_account_id bigint references payment_methods(id);
