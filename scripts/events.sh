#!/usr/bin/env bash
# Prints the events on a Kafka topic, one line each:  ./scripts/events.sh orders.events
# Uses the Kafka CLI image on the compose network, so nothing needs installing.
set -euo pipefail
TOPIC=${1:?usage: events.sh TOPIC}
NET=$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}' "$(docker compose ps -q kafka)")
docker run --rm --network "$NET" apache/kafka:4.4.0 /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server kafka:9092 --topic "$TOPIC" --from-beginning --timeout-ms 4000 \
    --formatter-property print.partition=true --formatter-property print.headers=true \
    --formatter-property print.key=true --formatter-property key.separator=$'\t' \
    --formatter-property headers.separator=, 2>/dev/null \
  | grep '^Partition:' \
  | while IFS=$'\t' read -r partition headers key value; do
      printf '%-12s %-26s order %s  %s\n' "${partition}" "${headers#event-type:}" "${key:0:8}" \
        "$(echo "$value" | jq -c 'del(.eventId, .orderId, .customerId, .paymentId, .occurredAt, .customerEmail, .items)')"
    done
