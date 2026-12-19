#!/bin/bash
# A fresh start for the Directory Sync video (record-dsync.mjs): env-ds with Acme (setup-dsync.mjs),
# and for its migration scene the rehearsal's WorkOS stand-in, seeded again on :4100, with env-m
# imported from it (stack/scripts/migration-rehearsal run.mjs prepare import). Run again before
# each recording. Needs the stack started with
# TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/local/migration-rehearsal"
mkdir -p "$OUT"
rm -f "$OUT/result.json"
node "$ROOT/stack/scripts/migration-rehearsal/seed.mjs"
pkill -f "workos-emulate.*--port 4100" 2>/dev/null || true
pkill -f "workos-standin.mjs" 2>/dev/null || true
sleep 1
nohup node "$ROOT/stack/scripts/migration-rehearsal/workos-standin.mjs" "$OUT/seed.json" 4100 \
  > "$OUT/emulator.log" 2>&1 &
for _ in $(seq 1 30); do curl -sf http://localhost:4100/health >/dev/null && break; sleep 1; done
node "$ROOT/stack/scripts/migration-rehearsal/run.mjs" prepare import
node "$ROOT/tools/media/setup-dsync.mjs"
