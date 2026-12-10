#!/usr/bin/env bash
# Takes every README screenshot against the running compose stack. Run from the repo root
# with an X display (Xvfb) in $DISPLAY. Output: docs/screenshots/*.png
set -euo pipefail
S=scripts/screenshots
OUT=docs/screenshots
mkdir -p "$OUT"
shot() { python3 $S/term.py "$OUT/$1.png" "$S/$1.cmds" --prompt-dir orderflow "${@:2}"; }

shot 01-demo --cols 96 --rows 60
shot 03-events --cols 150 --rows 20
python3 $S/page.py http://localhost:8082/swagger-ui/index.html "$OUT/02-swagger.png" 1400 1100 5000
shot 05-redis --cols 110 --rows 26
shot 06-refresh --cols 112 --rows 30 --setup $S/amina.sh
shot 09-receipt --cols 104 --rows 44 --setup $S/amina-receipt.sh
sleep 65   # let the per-IP sign-up bucket refill, so the next shot starts from a full one
shot 07-rate-limit --cols 112 --rows 26
shot 04-paging --cols 120 --rows 44 --timeout 600
shot 08-tests --cols 110 --rows 42 --timeout 1800
