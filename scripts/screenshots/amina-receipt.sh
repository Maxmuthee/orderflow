# Amina (from the demo) signs in; her paid order is the one with the receipt. Otieno is someone else.
TOKEN=$(curl -s localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"amina.wanjiru@example.co.ke","password":"Nyama-choma-2026"}' | jq -r .accessToken)
ORDER=$(curl -s 'localhost:8082/api/orders?limit=10' -H "Authorization: Bearer $TOKEN" \
  | jq -r '[.items[] | select(.status=="PAID")][0].id')
curl -s localhost:8081/api/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"otieno.ochieng@example.co.ke","password":"Ugali-na-sukuma-1","fullName":"Otieno Ochieng"}' >/dev/null
OTHER=$(curl -s localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"otieno.ochieng@example.co.ke","password":"Ugali-na-sukuma-1"}' | jq -r .accessToken)
export TOKEN ORDER OTHER
