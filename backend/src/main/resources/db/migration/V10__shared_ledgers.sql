alter table ledgers add column shared boolean not null default false;

create table ledger_members (
    ledger_id bigint not null references ledgers(id),
    member_id bigint not null references members(id),
    role varchar(10) not null check (role in ('EDITOR', 'VIEWER')),
    primary key (ledger_id, member_id)
);
create index idx_ledger_members_member on ledger_members (member_id, ledger_id);

create table ledger_invitations (
    code_hash varchar(64) primary key,
    ledger_id bigint not null references ledgers(id),
    role varchar(10) not null check (role in ('EDITOR', 'VIEWER')),
    expires_at timestamp with time zone not null,
    used_by bigint references members(id)
);
