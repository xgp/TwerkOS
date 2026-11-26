#!/usr/bin/env bash
# XP-04 routing experiment: two realms bound to two hostnames via the _providerConfig.workos.hostname attribute.
K=http://127.0.0.1:28080
T=$(./admin-token.sh)
for r in env-a env-b; do
  curl -s -o /dev/null -w "create $r %{http_code}\n" -X POST $K/admin/realms -H "authorization: Bearer $T" \
    -H 'content-type: application/json' \
    -d "{\"realm\":\"$r\",\"enabled\":true,\"attributes\":{\"_providerConfig.workos.hostname\":\"$r.localhost\",\"frontendUrl\":\"https://$r.localhost:8443\"}}"
done
for h in env-a env-b; do
  for p in "/user_management/authorize?client_id=x" "/sso/jwks/client_123" "/user_management/sessions/logout?session_id=s"; do
    echo "$h$p -> $(curl -sk https://$h.localhost:8443$p)"
  done
  echo "$h POST authenticate -> $(curl -sk -X POST https://$h.localhost:8443/user_management/authenticate -H 'content-type: application/json' -d '{"grant_type":"x"}')"
done
echo "unbound host kc.localhost /user_management/authorize -> $(curl -sk -o /dev/null -w '%{http_code}' https://kc.localhost:8443/user_management/authorize)"
echo "native realm discovery on env-a host -> $(curl -sk -o /dev/null -w '%{http_code}' https://env-a.localhost:8443/realms/env-a/.well-known/openid-configuration)"
curl -sk https://env-a.localhost:8443/realms/env-a/.well-known/openid-configuration | python3 -c 'import json,sys;d=json.load(sys.stdin);print("  issuer",d["issuer"])'
echo "admin console -> $(curl -sk -o /dev/null -w '%{http_code}' https://kc.localhost:8443/admin/master/console/)"
echo "env-a account login page -> $(curl -sk -o /dev/null -w '%{http_code}' 'https://env-a.localhost:8443/realms/env-a/account')"
