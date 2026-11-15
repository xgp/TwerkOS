#!/usr/bin/env bash
# Prints a master-realm admin access token for the local stack.
curl -s http://127.0.0.1:28080/realms/master/protocol/openid-connect/token \
  -d grant_type=password -d client_id=admin-cli -d username=admin -d password=admin \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["access_token"])'
