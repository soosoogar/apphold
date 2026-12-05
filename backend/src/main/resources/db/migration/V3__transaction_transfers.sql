alter table transactions
    add column destination_payment_method_id bigint references payment_methods(id),
    add column fee_amount bigint not null default 0,
    add constraint transactions_transfer_fields check (
        (type = 'TRANSFER' and destination_payment_method_id is not null
            and destination_payment_method_id <> payment_method_id and category_id is null and fee_amount >= 0)
        or (type <> 'TRANSFER' and destination_payment_method_id is null and fee_amount = 0)
    );
