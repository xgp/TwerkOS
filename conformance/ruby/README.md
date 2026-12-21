# The Ruby `workos` gem against TwerkOS

An RSpec port of `conformance/python/test_python_sdk.py` (K3), run with the unchanged `workos` gem
against the running dev stack:

| Suite | Gem | Specs | API style |
|---|---|---|---|
| `latest` | 11.1.0 (`Gemfile`) | `spec/latest/` | `WorkOS::Client.new(...).sso.get_authorization_url(...)` |
| `v5` | 5.26.0 (`Gemfile.v5`), the version Keygen pins | `spec/v5/` | module methods, `WorkOS::SSO.authorization_url(...)` |

Both run against **env-d**, the environment that answers as `https://api.workos.com` (D-28).
Evidence goes to `conformance/evidence/ruby/`: one JSON file per example
(`<suite>_<test>.json`) and `ruby-sdk-<suite>.junit.xml`.

## Run

```
conformance/ruby/run.sh            # workos 11.1.0
conformance/ruby/run.sh v5         # workos 5.26.0
conformance/ruby/run.sh v5 spec/v5/keygen_sso_spec.rb   # one file
```

Ruby is not needed on the host: `run.sh` starts `ruby:3.4-slim` on the stack's compose network
(`twerkos_default`). Gems are installed into `$RUBY_BUNDLE_DIR` (default
`$TMPDIR/twerkos-ruby-bundle`), outside the repository.

## How the gem reaches the stack

workos 5.x builds every request as `Net::HTTP.new(WorkOS.config.api_hostname, 443)` with
`use_ssl = true` (`lib/workos/client.rb`), and `api_hostname` is `WORKOS_API_HOSTNAME` or
`api.workos.com`. Its authorization URLs are `https://<api_hostname>/sso/authorize?...`. The host can
change; the scheme and port cannot. (11.x takes a full `base_url`, so it can point at any
environment, `https://env-a.localhost:8443` included; this suite keeps env-d so both versions run the
same way.)

The stack already serves env-d as `https://api.workos.com:8443` from Caddy, signed by Caddy's local
CA (`stack/Caddyfile`). The container makes that reachable on 443 without changing the gem:

- `--add-host api.workos.com:127.0.0.1 --add-host idp.localhost:127.0.0.1`: both names resolve to
  the container itself.
- `support/forward.rb`: a plain TCP forwarder on 127.0.0.1:443 and 127.0.0.1:8443 to `caddy:8443`.
  It does not end TLS: Ruby's TLS session (SNI `api.workos.com`) goes through to Caddy, which
  presents its `api.workos.com` certificate.
- `SSL_CERT_FILE`: the system bundle plus `local/caddy-root.crt`, so OpenSSL trusts Caddy's CA.
- The stand-in IdP (`https://idp.localhost:8443`, realm `corp`) goes through the same forwarder, so
  the SSO sign-ins run inside the container too.
- The dashboard API (to make a directory) and Keycloak's admin API are called on
  `http://keycloak:8080` (`KEYCLOAK_URL`).
- Webhooks: the receiver listens on port 29100 in the container; Keycloak reaches it as
  `http://twerkos-ruby-sdk:29100/hook` (the container name).

In production none of this is needed: TwerkOS on a real hostname with a public certificate on 443
is what `WORKOS_API_HOSTNAME` expects; the environment's hostname must be that name.

## SSO sign-ins without a browser

`MiniBrowser` (`spec/spec_helper.rb`) follows redirects with a cookie jar, fills the corporate IdP's
Keycloak login form, submits SAML POST-binding pages (the stack's login theme renders them in
script, from `kcContext.samlPost`), and stops at the application callback
`http://localhost:3999/callback` (registered on env-d's application) without requesting it.
Users: `sam@globex.test` / `gina@globex.test` (Globex, OIDC) and `ian@initech.test` (Initech, SAML).

**IdP-initiated** (`spec/v5/keygen_sso_spec.rb`): the `corp` realm has no IdP-initiated URL for
env-d's SAML client, so the test sets `saml_idp_initiated_sso_url_name` on that client
(`https://api.workos.com/realms/env-d` in realm `corp`) for the duration of the test and removes it
afterwards. It also sets the client's default RelayState to `client_id=…&redirect_uri=…` (env-d's
application and the test callback), which TwerkOS reads as WorkOS does (D-135). Without it the
sign-in goes to the environment's default application, the custom-UI example. The sign-in lands on
the callback with a `code` and no `state`, and `WorkOS::SSO.profile_and_token` redeems it.

## Differences from the Python suite

- **Directory Sync expectations follow D-128/D-129**, which are newer than the Python file: the
  directory carries `domain` last, and users off a verified domain are pending members (a
  deprovisioned one is deleted), so after the directory is deleted the organization has two pending
  members, not `active, active, inactive`. The Python suite fails these two assertions on the current
  stack too.
- **Events (11.x)**: the gem's `auto_paging_each` sends the next page with both `range_start` and
  `after`, which WorkOS refuses (400, observed live, `.dev/decisions.md` D-70) and TwerkOS
  refuses the same way. The test records that 400 and pages by `after` itself.
- **Role slug conflict (11.x)**: the gem retries 409 (`RETRYABLE_STATUSES`) up to twice with the same
  `Idempotency-Key`, then raises `WorkOS::APIError` (not a conflict class) with `http_status` 409 and
  `code` `role_slug_conflict`.
- **5.26.0 has no method for**: webhook endpoints (made with a direct request), organization
  domains, metadata, environment/organization role writes, `invitation_token` on password sign-in,
  directory users and groups by directory (only `list_users`/`list_groups` with `directory:`), and
  paging helpers. Those scenarios are covered only by the 11.x suite.
