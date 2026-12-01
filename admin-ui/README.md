# TwerkOS admin UI

The single-page app of the admin UI. It is served by Keycloak from the master realm (`../dashboard`)
and talks to the extension's dashboard API. Specs: `../docs/admin-ui/`.

Stack: React 19, Vite, TypeScript (strict), Tailwind 4, Radix UI, React Router 7, TanStack Query,
and `openapi-fetch` with types generated from `../extension/src/main/resources/openapi/dashboard.yaml`.
Sign-in uses `oidc-spa` against realm `master`, client `twerkos`.

```
pnpm install
pnpm build        # generates src/api/schema.d.ts, type-checks, builds dist/
pnpm test         # unit tests (Vitest)
pnpm e2e          # Playwright against the local stack (bin/poc up && bin/poc setup && bin/poc ui)
pnpm dev          # Vite on :5180, proxying the stack's admin host
```

For `pnpm dev` to sign in, the local stack's `twerkos` client also needs the redirect URI
`http://localhost:5180/realms/master/twerkos/*` and web origin `http://localhost:5180`. Add them in the
admin console of your local stack only. The built app served by Keycloak needs neither.

The team members `bin/poc setup` creates (an Admin and a Support Viewer) and their password are in
the untracked `../local/stack.json`.
