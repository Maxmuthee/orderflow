create table payments (
    id             uuid primary key,
    -- one payment per order: a redelivered OrderCreated can never charge twice
    order_id       uuid        not null unique,
    customer_id    uuid        not null,
    amount_cents   bigint      not null,
    currency       varchar(3)  not null,
    status         varchar(20) not null check (status in ('SUCCEEDED', 'FAILED', 'REFUNDED')),
    failure_reason varchar(60),
    created_at     timestamptz not null,
    updated_at     timestamptz not null
);

create index payments_customer_idx on payments (customer_id, created_at desc);

create table notifications (
    id          bigint generated always as identity primary key,
    customer_id uuid         not null,
    order_id    uuid         not null,
    channel     varchar(20)  not null,
    recipient   varchar(254),
    message     varchar(500) not null,
    created_at  timestamptz  not null default now()
);

create index notifications_customer_idx on notifications (customer_id, created_at desc);

create table outbox_events (
    id           bigint generated always as identity primary key,
    aggregate_id uuid         not null,
    event_type   varchar(60)  not null,
    topic        varchar(100) not null,
    payload      jsonb        not null,
    created_at   timestamptz  not null default now(),
    published_at timestamptz
);

create index outbox_unpublished_idx on outbox_events (id) where published_at is null;

create table processed_events (
    event_id     uuid primary key,
    processed_at timestamptz not null default now()
);
