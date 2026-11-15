#!/usr/bin/env bash
# XP-04 item 5: per-environment hostnames with TLS terminated at Keycloak (no proxy headers).
set -uo pipefail
cd "$(dirname "$0")/.."
docker compose -f docker-compose.yml -f docker-compose.tls-direct.yml up -d keycloak-tls >/dev/null 2>&1
for i in $(seq 1 80); do c=$(curl -sk -o /dev/null -w '%{http_code}' https://env-a.localhost:9443/realms/master); [ "$c" = 200 ] && break; sleep 3; done
sleep 20 # host bindings reload
CID=$(python3 -c 'import json;print(json.load(open("../local/stack.json"))["envs"]["env-a"]["clientId"])')
CIDB=$(python3 -c 'import json;print(json.load(open("../local/stack.json"))["envs"]["env-b"]["clientId"])')
echo "1. SNI env-a, Host env-a (normal client):        $(curl -sk -o /dev/null -w '%{http_code}' https://env-a.localhost:9443/sso/jwks/$CID)"
echo "2. SNI env-b, Host env-b (normal client):        $(curl -sk -o /dev/null -w '%{http_code}' https://env-b.localhost:9443/sso/jwks/$CIDB)"
echo "3. SNI env-a, Host env-b (coalesced connection): $(curl -sk -o /dev/null -w '%{http_code}' -H 'Host: env-b.localhost:9443' https://env-a.localhost:9443/sso/jwks/$CID)"
echo "4. Node SDK-style clients (one TLS connection per host), via the SDK paths:"
NODE_TLS_REJECT_UNAUTHORIZED=0 node -e '
const [a,b,ca,cb]=process.argv.slice(1);
Promise.all([fetch(`https://env-a.localhost:9443/sso/jwks/${ca}`),fetch(`https://env-b.localhost:9443/sso/jwks/${cb}`),fetch(`https://env-a.localhost:9443/user_management/${ca}/.well-known/openid-configuration`)]).then(r=>console.log("   "+r.map(x=>x.status).join(" ")))' x x "$CID" "$CIDB" 2>/dev/null
docker compose -f docker-compose.yml -f docker-compose.tls-direct.yml stop keycloak-tls >/dev/null 2>&1
docker compose -f docker-compose.yml -f docker-compose.tls-direct.yml rm -f keycloak-tls >/dev/null 2>&1
