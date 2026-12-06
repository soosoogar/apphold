create table monthly_budgets (
    ledger_id bigint not null references ledgers(id),
    budget_month varchar(7) not null,
    scope_id bigint not null,
    amount bigint not null check (amount > 0),
    warning_percent integer not null check (warning_percent between 51 and 99),
    primary key (ledger_id, budget_month, scope_id)
);

create table recurring_rules (
    id bigserial primary key,
    ledger_id bigint not null references ledgers(id),
    transaction_type varchar(20) not null check (transaction_type in ('INCOME','EXPENSE')),
    amount bigint not null check (amount > 0),
    category_id bigint not null references categories(id),
    payment_id bigint not null references payment_methods(id),
    title varchar(100) not null,
    cadence varchar(20) not null,
    interval_days integer not null,
    anchor_date date not null,
    next_date date not null,
    end_date date,
    mode varchar(12) not null check (mode in ('AUTO','CONFIRM')),
    active boolean not null
);
create index recurring_due_idx on recurring_rules (active, mode, next_date);

create table recurring_occurrences (
    rule_id bigint not null references recurring_rules(id),
    occurrence_date date not null,
    transaction_id bigint not null references transactions(id),
    primary key (rule_id, occurrence_date)
);
