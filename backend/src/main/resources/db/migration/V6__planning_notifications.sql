alter table recurring_rules add column deleted_at timestamp with time zone;

create table planning_alerts (
    id bigserial primary key,
    ledger_id bigint not null references ledgers(id),
    event_key varchar(150) not null,
    kind varchar(24) not null,
    title varchar(100) not null,
    body varchar(200) not null,
    created_at timestamp with time zone not null default current_timestamp,
    unique (ledger_id,event_key)
);
create index planning_alerts_ledger_id on planning_alerts(ledger_id,id);
create table push_devices (
    token varchar(512) primary key,
    ledger_id bigint not null references ledgers(id),
    after_id bigint not null
);
create table push_deliveries (
    token varchar(512) not null references push_devices(token) on delete cascade,
    alert_id bigint not null references planning_alerts(id) on delete cascade,
    primary key (token,alert_id)
);
