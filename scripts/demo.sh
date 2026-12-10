#!/usr/bin/env bash
# Walks one customer through orderflow against a running `docker compose up`.
# Exits non-zero if any step does not behave as expected, so CI uses it as a smoke test.
set -euo pipefail

AUTH=${AUTH_URL:-http://localhost:8081}
ORDERS=${ORDER_URL:-http://localhost:8082}
PAYMENTS=${PAYMENT_URL:-http://localhost:8083}
RECEIPTS=${RECEIPT_URL:-http://localhost:8084}
EMAIL=${DEMO_EMAIL:-amina.wanjiru@example.co.ke}
PASSWORD=Nyama-choma-2026

bold() { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\033[31mFAILED: %s\033[0m\n' "$*"; exit 1; }
# KES 5,097.00 whatever the locale (printf's thousands flag depends on it)
kes() { printf 'KES %s.%02d' "$(echo $(( $1 / 100 )) | sed ':a;s/\B[0-9]\{3\}\>/,&/;ta')" $(( $1 % 100 )); }

bold "1. Amina signs up and logs in"
# 409 on a second run just means she already has an account
curl -s -o /dev/null "$AUTH/api/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\",\"fullName\":\"Amina Wanjiru\"}"
TOKEN=$(curl -sf "$AUTH/api/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" | jq -r .accessToken)
echo "   $EMAIL  ->  access token ${TOKEN:0:24}..."

bold "2. She browses the catalog (public, cached in Redis)"
CATALOG=$(curl -sf "$ORDERS/api/products?size=8")
echo "$CATALOG" | jq -r '.content[] | [.sku, .name, .priceCents] | @tsv' | while IFS=$'\t' read -r sku name cents; do
  printf '   %-14s  %-32s %14s\n' "$sku" "$name" "$(kes "$cents")"
done
KETTLE=$(echo "$CATALOG" | jq -r '.content[] | select(.sku=="KTL-ELEC-17") | .id')
TEA=$(echo "$CATALOG" | jq -r '.content[] | select(.sku=="TEA-KTDA-1KG") | .id')

bold "3. She orders a kettle and two packets of tea"
ORDER=$(curl -sf "$ORDERS/api/orders" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: amina-checkout-1" \
  -d "{\"items\":[{\"productId\":\"$KETTLE\",\"quantity\":1},{\"productId\":\"$TEA\",\"quantity\":2}],\"paymentToken\":\"tok_visa\"}")
ORDER_ID=$(echo "$ORDER" | jq -r .id)
echo "   order ${ORDER_ID:0:8}  total $(kes "$(echo "$ORDER" | jq .totalCents)")  status $(echo "$ORDER" | jq -r .status)"

bold "4. Payment happens in the background (Kafka); the order flips to PAID"
for _ in $(seq 1 40); do
  STATUS=$(curl -sf "$ORDERS/api/orders/$ORDER_ID" -H "Authorization: Bearer $TOKEN" | jq -r .status)
  [ "$STATUS" != PENDING_PAYMENT ] && break
  sleep 0.25
done
echo "   order ${ORDER_ID:0:8}  status $STATUS"
[ "$STATUS" = PAID ] || fail "expected PAID, got $STATUS"

bold "5. Her phone buzzes"
for _ in $(seq 1 20); do
  NOTES=$(curl -sf "$PAYMENTS/api/notifications" -H "Authorization: Bearer $TOKEN")
  [ "$(echo "$NOTES" | jq length)" -gt 0 ] && break
  sleep 0.25
done
echo "$NOTES" | jq -r '.[] | "   \(.channel): \(.message)"'

bold "6. Her card is declined on a second order"
DECLINED=$(curl -sf "$ORDERS/api/orders" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"items\":[{\"productId\":\"$TEA\",\"quantity\":1}],\"paymentToken\":\"tok_declined\"}" | jq -r .id)
for _ in $(seq 1 40); do
  STATUS=$(curl -sf "$ORDERS/api/orders/$DECLINED" -H "Authorization: Bearer $TOKEN" | jq -r .status)
  [ "$STATUS" != PENDING_PAYMENT ] && break
  sleep 0.25
done
echo "   order ${DECLINED:0:8}  status $STATUS  (stock returned to the shelf)"
[ "$STATUS" = PAYMENT_FAILED ] || fail "expected PAYMENT_FAILED, got $STATUS"

bold "7. Her orders, newest first (keyset pagination)"
curl -sf "$ORDERS/api/orders?limit=5" -H "Authorization: Bearer $TOKEN" \
  | jq -r '.items[] | [.id[0:8], .status, .itemCount, .totalCents] | @tsv' | while IFS=$'\t' read -r id st n cents; do
    printf '   %s  %-15s %s item(s) %14s\n' "$id" "$st" "$n" "$(kes "$cents")"
  done

bold "8. Guardrails"
CODE=$(curl -s -o /dev/null -w '%{http_code}' "$ORDERS/api/orders" -H 'Content-Type: application/json' -d '{}')
echo "   no token                -> $CODE"
[ "$CODE" = 401 ] || fail "expected 401"
CODE=$(curl -s -o /dev/null -w '%{http_code}' "$ORDERS/api/orders" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"items":[]}')
echo "   empty order             -> $CODE"
[ "$CODE" = 400 ] || fail "expected 400"
CODE=$(curl -s -o /dev/null -w '%{http_code}' "$ORDERS/api/admin/orders" -H "Authorization: Bearer $TOKEN")
echo "   customer on admin route -> $CODE"
[ "$CODE" = 403 ] || fail "expected 403"

bold "9. Her receipt, from the C# service"
for _ in $(seq 1 40); do
  RECEIPT=$(curl -s "$RECEIPTS/api/receipts/$ORDER_ID" -H "Authorization: Bearer $TOKEN")
  [ "$(echo "$RECEIPT" | jq -r '.number // empty')" != "" ] && break
  sleep 0.25
done
echo "$RECEIPT" | jq -r '"   \(.number)  \(.status)",
  (.lines[] | "   \(.quantity) x \(.name | .[0:30] | . + (" " * (30 - length)))  \(.lineTotal)"),
  "   total \(.total)"'
[ "$(echo "$RECEIPT" | jq -r .total)" = "KES 5,097.00" ] || fail "receipt total is wrong: $RECEIPT"
CODE=$(curl -s -o /dev/null -w '%{http_code}' "$RECEIPTS/api/receipts/$DECLINED" -H "Authorization: Bearer $TOKEN")
echo "   declined order         -> $CODE (no receipt)"
[ "$CODE" = 404 ] || fail "expected 404 for the declined order"

printf '\n\033[32mAll steps passed.\033[0m\n'
