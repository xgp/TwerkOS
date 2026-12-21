# authkit-spa

A single-page app on the unchanged `@workos-inc/authkit-react` 0.16.3, which runs on
`@workos-inc/authkit-js` 0.20.5, for the `authkit-js` acceptance suite
([`conformance/tests/authkit-js.test.mjs`](../../conformance/tests/authkit-js.test.mjs), D-136).
Vite 8 and React 19, at `http://localhost:5177`.

authkit-js calls the WorkOS API from the browser: the sign-in and sign-out are navigations, but the
code exchange and every refresh are a `fetch` of `POST /user_management/authenticate`. So the
application must list the app's origin in `cors_origins` (operator API, environment template or the
admin UI's CORS setting).

The suite runs it in **devMode**, the default on `localhost`: the refresh token is kept in
`localStorage`. With devMode off (any app not on `localhost`), authkit-js keeps the refresh token in a
cookie of the API's domain, which TwerkOS does not set yet (`docs/not-implemented.md`).

## Run the suite

Against the stack's env-c (`http://localhost:8090`), after `bin/poc up && bin/poc setup`:

```
(cd apps/authkit-spa && npm ci)
bin/poc test authkit-js
```

Against any other server and environment, from `conformance/`:

```
KC_URL=http://127.0.0.1:28180 AUTHKIT_ORIGIN=http://localhost:28180 AUTHKIT_REALM=akjs \
  node --test tests/authkit-js.test.mjs
```

`KC_URL` is the server's admin URL (user `admin`, password `admin`); `AUTHKIT_ORIGIN` is the
environment's origin and `AUTHKIT_REALM` its realm.

The suite creates an application (`redirect_uris` and `logout_redirect_uris`
`http://localhost:5177/`, `cors_origins` `http://localhost:5177`) and a user, starts the Vite server when port 5177 is free, drives the app in
Chrome (Playwright, `channel: 'chrome'`; `HEADED=1` to watch), and removes the application, the user
and the server after.

| Test | Checks |
|---|---|
| AJ1 | Sign-in through the hosted page; the code exchange answered 200 with `Access-Control-Allow-Origin` set to the app's origin and `Access-Control-Allow-Credentials: true`; no CORS error in the console |
| AJ2 | `getAccessToken()`: the application's issuer and a `session_…` `sid`; `forceRefresh` returns a new token and rotates the refresh token in `localStorage` |
| AJ3 | A reload signs in again from the stored refresh token |
| AJ4 | A dead refresh token: one 400 the browser can read (CORS on errors too), then signed out, not retried every second |
| AJ5 | Sign-out returns to the app signed out; signing in again shows the hosted page |

## By hand

```
cd apps/authkit-spa && npm ci && npx vite
```

Then open `http://localhost:5177/?clientId=client_…&apiHostname=localhost&port=8090&https=false`
for an application whose redirect URI, sign-out URI and CORS origin are `http://localhost:5177/`
(`http://localhost:5177` for the origin).
