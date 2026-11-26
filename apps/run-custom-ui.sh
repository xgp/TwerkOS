#!/usr/bin/env bash
# Runs the unchanged custom-UI example against env-d (api.workos.com -> this stack). Configuration only:
#  - .env from local/stack.json (API key, client ID, cookie password, ports)
#  - the API server reaches "api.workos.com" through stack/workos-proxy.mjs (strict, :3128) via Node's
#    built-in proxy support, and trusts Caddy's local CA; the outbound observer records its sockets
#  - the Vite frontend (:5176) proxies /api to the server (:3007), as upstream
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
node -e '
const e = require(process.argv[1]).envs["env-d"]; const crypto = require("crypto");
require("fs").writeFileSync(process.argv[2], [
  `WORKOS_API_KEY=${e.apiKey}`, `WORKOS_CLIENT_ID=${e.clientId}`,
  `WORKOS_COOKIE_PASSWORD=${crypto.randomBytes(32).toString("base64")}`,
  "NODE_ENV=development", "FRONTEND_PORT=5176", "PORT=3007"].join("\n") + "\n");
' "$ROOT/local/stack.json" "$ROOT/${CUSTOM_UI_DIR:-custom-ui-app}/.env"
mkdir -p "$ROOT/local/outbound" "$ROOT/local/logs"
cd "$ROOT/${CUSTOM_UI_DIR:-custom-ui-app}"
NODE_USE_ENV_PROXY=1 HTTPS_PROXY=http://127.0.0.1:3128 NO_PROXY=localhost,127.0.0.1 \
  NODE_EXTRA_CA_CERTS="$ROOT/local/caddy-root.crt" \
  OUTBOUND_LOG="$ROOT/local/outbound/3007.jsonl" TOKENS_LOG="$ROOT/local/outbound/3007-tokens.jsonl" \
  NODE_OPTIONS="--require $ROOT/apps/outbound-log.cjs" \
  npx tsx server.ts > "$ROOT/local/logs/custom-ui-server.log" 2>&1 &
exec npx vite --port 5176 --strictPort
