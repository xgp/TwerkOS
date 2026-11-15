#!/usr/bin/env bash
# Wait until the stack's Keycloak answers through the TLS proxy (max ~5 minutes).
for i in $(seq 1 100); do
  c=$(curl -sk -o /dev/null -w '%{http_code}' https://kc.localhost:8443/realms/master)
  [ "$c" = 200 ] && { echo ready; exit 0; }
  sleep 3
done
echo "keycloak not ready (last status $c)"; exit 1
