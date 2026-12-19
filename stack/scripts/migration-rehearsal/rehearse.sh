#!/usr/bin/env bash
# The migration rehearsal (.dev/migration-implementation-plan.md §10), start to finish, against the
# development stack and the WorkOS emulator. Results: local/migration-rehearsal/result.json.
#
# Needs the stack started with the emulator as the migration's WorkOS API:
#   TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100 bin/poc up && bin/poc setup
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="$ROOT/local/migration-rehearsal"
mkdir -p "$OUT"
rm -f "$OUT/result.json"

node "$ROOT/stack/scripts/migration-rehearsal/seed.mjs"

# a fresh WorkOS stand-in (the emulator with Directory Sync's routes and SCIM endpoint) with the
# seed, on the host where the stack's Keycloak reaches it
pkill -f "workos-emulate.*--port 4100" 2>/dev/null || true
pkill -f "workos-standin.mjs" 2>/dev/null || true
(cd "$ROOT/.dev/emulator" && [ -d node_modules ] || npm install --silent)
nohup node "$ROOT/stack/scripts/migration-rehearsal/workos-standin.mjs" "$OUT/seed.json" 4100 \
  > "$OUT/emulator.log" 2>&1 &
for _ in $(seq 1 30); do curl -sf http://localhost:4100/health >/dev/null && break; sleep 1; done

node "$ROOT/stack/scripts/migration-rehearsal/run.mjs" prepare
# step 2 in the admin UI: connect, upload, import
(cd "$ROOT/admin-ui" && pnpm exec playwright test e2e/migration.spec.ts --reporter=line)
node "$ROOT/stack/scripts/migration-rehearsal/run.mjs" imported sync directories signin sdk cutover
node -e '
const r = require(process.argv[1]);
let pass = 0, fail = 0;
for (const s of Object.values(r)) for (const v of Object.values(s)) v.ok ? pass++ : fail++;
console.log(`rehearsal: ${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);
' "$OUT/result.json"
