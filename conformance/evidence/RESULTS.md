# Acceptance results

Generated 2026-11-15T17:30:43.273Z by `conformance/report.mjs` from the JUnit output of the last run.

This stack: 8 passed, 0 failed, 0 skipped.

## environments

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| E1 two environments, each with its own hostname, API key, client ID, signing key and issuer | passed | not run |
| E2 the same email in both environments is two unrelated users; user and organization lists never cross | passed | not run |
| E3 an application configured for env-a rejects an access token minted by env-b | passed | not run |
| N-E API key of one environment with the client ID of the other: refused | passed | not run |
| N-E refresh token, authorization code and pending token from one environment are refused by the other | passed | not run |
| N-E one environment's client ID on the other's hostname: authorize, JWKS and discovery are not found | passed | not run |
| env-c (plain HTTP, for Okta/Entra in the owner's browser): hosted sign-in works with issuer validation on | passed | not run |
| R4 unsupported operations return a clear error through the SDK (no partial or silent behaviour) | passed | not run |
