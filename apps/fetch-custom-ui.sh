#!/usr/bin/env bash
# Recreates ./custom-ui-app: workos/workos-custom-ui-authkit-example at a pinned commit. The only change
# is the @workos-inc/node pin, 8.11.0 -> 12.3.0 (the version in scope; same rule as docs/decisions.md D-10).
# Application source is not modified; configuration is the generated .env (apps/run-custom-ui.sh).
set -euo pipefail
cd "$(dirname "$0")/.."
COMMIT=d1bc7ebfb9d35a58fadccf15993cf766602a3283
if [ ! -d custom-ui-app/.git ]; then git clone -q https://github.com/workos/workos-custom-ui-authkit-example.git custom-ui-app; fi
cd custom-ui-app
git checkout -q "$COMMIT"
git checkout -q -- package.json pnpm-lock.yaml
pnpm install --silent
pnpm add --silent --save-exact @workos-inc/node@12.3.0
echo "custom-ui-app at $COMMIT; changes against upstream:"
git diff --stat
git diff package.json
