# twerkos-dashboard

A Keycloak provider JAR that serves the TwerkOS admin UI (`../admin-ui`) at
`/realms/master/twerkos/`, and provisions the admin UI's OIDC client. The specs are in
`../.dev/admin-ui/`.

## What it does

- **Files.** The SPA's build (`../admin-ui/dist`) is packaged as the login-type theme
  `twerkos-dashboard`. The realm resource `twerkos` serves:
  - `index.html` for the root and every client-side route;
  - `assets/…` as stored, cached as immutable;
  - `env.json`, telling the SPA where to sign in.
- **Where.** It answers only on the admin realm, and only on a hostname that no environment is bound to
  (`_providerConfig.workos.hostname`); 404 otherwise.
- **Headers.** Keycloak's security-headers filter is skipped for these responses, because it would
  replace the policy. The provider sets every header itself:
  - `Content-Security-Policy: default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'`;
  - `X-Content-Type-Options`, `Referrer-Policy`, `X-Frame-Options`, `Strict-Transport-Security`,
    `X-Robots-Tag`, `Cache-Control`.
- **Client.** At start it creates the public client `twerkos` in the admin realm if it is missing:
  - standard flow with PKCE S256, no direct grants;
  - redirect URI `/realms/master/twerkos/*` under root URL `${authBaseUrl}`;
  - the `kc-admin-api` scope, which gives tokens the admin API's audience.

  An existing client is never reset; only a missing `kc-admin-api` scope is added.

The admin UI's API itself is in the extension (`../extension`, `…/workos/dashboard`).

## Build and test

```
mvn verify                 # builds ../admin-ui with Node v24.12.0 and pnpm (frozen lockfile), then
                           # packages target/twerkos-dashboard.jar and runs the container test
mvn verify -Dskip.ui=true  # packages an admin-ui/dist that is already built
../bin/poc ui              # rebuild and restart the stack's Keycloak to serve it
```

The stack mounts `target/twerkos-dashboard.jar` (`../stack/docker-compose.yml`).
