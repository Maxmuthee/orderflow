-- Page 200 (rows 3,981-4,000) of one customer's orders, two ways.
\pset footer off
\timing off
\echo '== OFFSET: Postgres reads 4,000 rows and throws 3,980 away'
explain (analyze, costs off, summary on, buffers off)
select id, status, total_cents, created_at from orders
where customer_id = '00000000-0000-4000-8000-0000000b05e5'
order by created_at desc, id desc
offset 3980 limit 20;

\echo '== Keyset: seek straight to the cursor in orders_customer_created_idx'
select created_at as cur_at, id as cur_id from orders
where customer_id = '00000000-0000-4000-8000-0000000b05e5'
order by created_at desc, id desc offset 3979 limit 1 \gset
explain (analyze, costs off, summary on, buffers off)
select id, status, total_cents, created_at from orders
where customer_id = '00000000-0000-4000-8000-0000000b05e5'
  and (created_at, id) < (:'cur_at', :'cur_id')
order by created_at desc, id desc
limit 20;
