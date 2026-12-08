create table refresh_sessions (
    token_hash varchar(64) primary key,
    member_id bigint not null references members(id) on delete cascade,
    expires_at timestamp with time zone not null
);
create index refresh_sessions_expiry_idx on refresh_sessions(expires_at);
