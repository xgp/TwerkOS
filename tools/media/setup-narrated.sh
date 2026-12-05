#!/bin/bash
# Extra demo data for the narrated video (run after the container is ready): a webhook endpoint
# to webhook-receiver.mjs on port 3002, and an SSO connection for Acme.
set -euo pipefail
KC=http://localhost:8080
TOKEN=$(curl -fsS -d grant_type=password -d client_id=admin-cli -d username=admin -d password=admin \
  "$KC/realms/master/protocol/openid-connect/token" | python3 -c 'import json,sys;print(json.load(sys.stdin)["access_token"])')
AUTH="Authorization: Bearer $TOKEN"

# Allow an http:// webhook URL in Staging (the receiver is on this machine).
curl -fsS -H "$AUTH" "$KC/admin/realms/staging" > /tmp/realm-staging.$$.json
python3 - /tmp/realm-staging.$$.json <<'PY'
import json, sys
p = sys.argv[1]; r = json.load(open(p))
r.setdefault('attributes', {})['_providerConfig.workos.webhooks.allow-http'] = 'true'
json.dump({'attributes': r['attributes']}, open(p, 'w'))
PY
curl -fsS -X PUT -H "$AUTH" -H 'Content-Type: application/json' --data @/tmp/realm-staging.$$.json "$KC/admin/realms/staging"
rm /tmp/realm-staging.$$.json

# The webhook endpoint, through the WorkOS API with Staging's API key.
curl -fsS -H 'Authorization: Bearer sk_test_TwerkOSDemoStagingKeyNotASecret0000' -H 'Content-Type: application/json' \
  -d '{"endpoint_url":"http://host.docker.internal:3002/webhooks","events":["authentication.password_succeeded","session.created","user.updated","organization_membership.updated","organization.updated"]}' \
  -H 'Host: staging.localhost' "$KC/webhook_endpoints"
echo

# An OIDC SSO connection for Acme (an identity provider in the staging realm; display only, never signed in through).
curl -fsS -X POST -H "$AUTH" -H 'Content-Type: application/json' "$KC/admin/realms/staging/identity-provider/instances" -d '{
  "alias": "acme-oidc", "displayName": "Acme corporate sign-in", "providerId": "oidc", "enabled": true, "hideOnLogin": true,
  "config": {
    "issuer": "https://idp.acme.test",
    "authorizationUrl": "https://idp.acme.test/oauth2/auth",
    "tokenUrl": "https://idp.acme.test/oauth2/token",
    "jwksUrl": "https://idp.acme.test/oauth2/certs",
    "useJwksUrl": "true", "validateSignature": "true", "pkceEnabled": "true", "pkceMethod": "S256",
    "clientId": "staging-sso", "clientSecret": "demo-not-a-secret", "clientAuthMethod": "client_secret_post",
    "defaultScope": "openid email profile", "syncMode": "IMPORT", "hideOnLoginPage": "true"
  }}'
echo "identity provider created"
