create table users (
    id            uuid primary key,
    email         varchar(254) not null unique,
    password_hash varchar(100) not null,
    full_name     varchar(100) not null,
    role          varchar(20)  not null check (role in ('CUSTOMER', 'ADMIN')),
    created_at    timestamptz  not null default now()
);

-- admin user list is sorted newest first
create index users_created_at_idx on users (created_at desc);

create table refresh_tokens (
    id          uuid primary key,
    user_id     uuid        not null references users (id) on delete cascade,
    token_hash  char(64)    not null unique,
    family_id   uuid        not null,
    expires_at  timestamptz not null,
    revoked_at  timestamptz,
    replaced_by uuid,
    created_at  timestamptz not null default now()
);

create index refresh_tokens_family_idx on refresh_tokens (family_id);
create index refresh_tokens_user_idx on refresh_tokens (user_id);
