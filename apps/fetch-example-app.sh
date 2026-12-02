#!/usr/bin/env bash
# Recreates ./example-app: workos/next-authkit-example at a pinned commit, with only the SDK
# dependency pins changed to the versions in scope (authkit-nextjs 4.6.3, @workos-inc/node 12.3.0).
# Upstream pins authkit-nextjs 2.12.0; see .dev/decisions.md D-10. Application source is not modified.
set -euo pipefail
cd "$(dirname "$0")/.."
COMMIT=fe32ebf9830735b53426b22d2d4d5cb19d0547ab
if [ ! -d example-app/.git ]; then git clone -q https://github.com/workos/next-authkit-example.git example-app; fi
cd example-app
git checkout -q "$COMMIT"
git checkout -q -- package.json package-lock.json
git apply ../apps/example-app-sdk-pins.patch
npm install --silent
echo "example-app at $COMMIT; source diff against upstream:"
git status --short
