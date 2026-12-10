-- One million orders across 20,000 customers, plus 5,000 for one busy customer.
-- Used to compare OFFSET paging with keyset paging:  psql -f scripts/bench/seed-orders.sql
insert into orders (id, customer_id, status, total_cents, currency, created_at, updated_at)
select gen_random_uuid(),
       ('00000000-0000-4000-8000-' || lpad((g % 20000)::text, 12, '0'))::uuid,
       'PAID', 100000 + (g % 900000), 'KES',
       now() - make_interval(secs => g * 30), now()
from generate_series(1, 1000000) g;

insert into orders (id, customer_id, status, total_cents, currency, created_at, updated_at)
select gen_random_uuid(), '00000000-0000-4000-8000-0000000b05e5', 'PAID', 509700, 'KES',
       now() - make_interval(secs => g * 600), now()
from generate_series(1, 5000) g;

analyze orders;
