#!/bin/bash
# A fresh start for the migration video: the rehearsal's WorkOS emulator, seeded again on :4100, and
# a new env-m (stack/scripts/migration-rehearsal run.mjs prepare). Run again before each recording.
# Needs the stack started with TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/local/migration-rehearsal"
rm -f "$OUT/result.json"
node "$ROOT/stack/scripts/migration-rehearsal/seed.mjs"
pkill -f "workos-emulate.*--port 4100" 2>/dev/null || true
sleep 1
(cd "$ROOT/.dev/emulator" && nohup node node_modules/.bin/workos-emulate --host 0.0.0.0 --port 4100 \
  --requests-per-minute 100000 --seed "$OUT/seed.json" > "$OUT/emulator.log" 2>&1 &) > /dev/null 2>&1
for _ in $(seq 1 30); do curl -sf http://localhost:4100/health >/dev/null && break; sleep 1; done
node "$ROOT/stack/scripts/migration-rehearsal/run.mjs" prepare
