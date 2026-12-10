create table products (
    id          uuid primary key,
    sku         varchar(40)  not null unique,
    name        varchar(200) not null,
    price_cents bigint       not null check (price_cents > 0),
    currency    varchar(3)   not null default 'KES',
    stock       integer      not null check (stock >= 0),
    active      boolean      not null default true,
    created_at  timestamptz  not null default now(),
    updated_at  timestamptz  not null default now()
);

-- public catalog lists active products by name
create index products_active_name_idx on products (name) where active;

create table orders (
    id              uuid primary key,
    customer_id     uuid        not null,
    status          varchar(20) not null
        check (status in ('PENDING_PAYMENT', 'PAID', 'PAYMENT_FAILED', 'CANCELLED')),
    total_cents     bigint      not null check (total_cents > 0),
    currency        varchar(3)  not null,
    idempotency_key varchar(80),
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    version         integer     not null default 0
);

-- "my orders, newest first": matches the keyset cursor (created_at, id) exactly
create index orders_customer_created_idx on orders (customer_id, created_at desc, id desc);
-- admin view filtered by status
create index orders_status_created_idx on orders (status, created_at desc);
-- a retried POST with the same Idempotency-Key returns the first order instead of a duplicate
create unique index orders_customer_idempotency_uq on orders (customer_id, idempotency_key)
    where idempotency_key is not null;

create table order_items (
    id               bigint generated always as identity primary key,
    order_id         uuid         not null references orders (id) on delete cascade,
    product_id       uuid         not null references products (id),
    sku              varchar(40)  not null,
    product_name     varchar(200) not null,
    quantity         integer      not null check (quantity between 1 and 100),
    unit_price_cents bigint       not null
);

create index order_items_order_idx on order_items (order_id);

create table outbox_events (
    id           bigint generated always as identity primary key,
    aggregate_id uuid         not null,
    event_type   varchar(60)  not null,
    topic        varchar(100) not null,
    payload      jsonb        not null,
    created_at   timestamptz  not null default now(),
    published_at timestamptz
);

-- the relay only ever scans unpublished rows, so keep that index tiny
create index outbox_unpublished_idx on outbox_events (id) where published_at is null;

-- event ids this service has already handled (consumer deduplication)
create table processed_events (
    event_id     uuid primary key,
    processed_at timestamptz not null default now()
);
