#!/usr/bin/env bash
# Runs the example app against one environment: apps/run-example-app.sh env-a 3000
# Writes example-app/.env.local from local/stack.json (configuration only) and starts `next dev`.
set -euo pipefail
cd "$(dirname "$0")/.."
ENV=${1:-env-a}; PORT=${2:-3000}; DIR=${3:-example-app}
ROOT=$(pwd)
node -e '
const st = require(process.argv[1]); const e = st.envs[process.argv[2]]; const port = process.argv[3];
const crypto = require("crypto");
const lines = [
  `WORKOS_CLIENT_ID=${e.clientId}`,
  `WORKOS_API_KEY=${e.apiKey}`,
  `NEXT_PUBLIC_WORKOS_REDIRECT_URI=http://localhost:${port}/callback`,
  `WORKOS_COOKIE_PASSWORD=${crypto.randomBytes(24).toString("hex")}`,
  `WORKOS_API_HOSTNAME=${e.host}`,
  `WORKOS_API_PORT=${e.port ?? 8443}`,
  `WORKOS_API_HTTPS=${e.https === false ? "false" : "true"}`,
  `WORKOS_ISSUER=${e.issuer}`,
];
require("fs").writeFileSync(process.argv[4] + "/.env.local", lines.join("\n") + "\n");
' "$ROOT/local/stack.json" "$ENV" "$PORT" "$ROOT/$DIR"
cd "$ROOT/$DIR"
export NODE_EXTRA_CA_CERTS="$ROOT/local/caddy-root.crt"
mkdir -p "$ROOT/local/outbound"
export OUTBOUND_LOG="$ROOT/local/outbound/$PORT.jsonl" TOKENS_LOG="$ROOT/local/outbound/$PORT-tokens.jsonl"
export NEXT_TELEMETRY_DISABLED=1
export NODE_OPTIONS="--require $ROOT/apps/outbound-log.cjs"
exec npx next dev -p "$PORT"
