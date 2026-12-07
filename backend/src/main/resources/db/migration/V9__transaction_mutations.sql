create table transaction_mutations (
    transaction_id bigint not null references transactions(id),
    client_id uuid not null,
    operation varchar(8) not null,
    primary key (transaction_id, client_id, operation)
);
