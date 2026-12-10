# Registers Amina once and signs her in, straight against auth-service.
curl -s localhost:8081/api/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"amina.wanjiru@example.co.ke","password":"Nyama-choma-2026","fullName":"Amina Wanjiru"}' >/dev/null
