# Run your WorkOS Go app on self-hosted Keycloak by changing its base URL

If your Go app uses the WorkOS SDK, you can run it against a server on your own machine by changing
one setting: the client's base URL. The SDK calls, the handlers and the IDs stay the same.

The server is TwerkOS: Keycloak with Phase Two's extensions, plus one more extension that answers
the WorkOS API. This tutorial builds a small `net/http` app with `github.com/workos/workos-go/v11`
(v11.0.0): AuthKit sign-in, then a list of organizations and users. It takes about ten minutes.

**Is Go supported?** Go is not in TwerkOS's certified set. Those are `@workos-inc/node`,
`@workos-inc/authkit-nextjs`, the Python `workos` and the Ruby `workos`, which run TwerkOS's test
suites. The Go SDK
calls the same API, and every call in this tutorial was checked by hand on December 16, 2026, with
workos-go v11.0.0. Other calls, and other SDK versions, have not been run.

You need Docker and Go 1.24 or later.

## 1. Start TwerkOS with a demo template

The demo template creates two environments (Staging and Production), two organizations, a few users
and an application with a known client ID and API key.

```
mkdir -p twerkos-demo/templates && cd twerkos-demo
curl -fsSL -o templates/demo.json https://raw.githubusercontent.com/xgp/TwerkOS/main/demo/templates/demo.json

docker run --name twerkos -p 8080:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro" \
  quay.io/garth/twerkos:latest start-dev
```

It is ready when the log says `Applied the template demo.json`, after about 30 seconds. Each
environment answers on its own hostname: Staging is `staging.localhost:8080`.

Every password and key in the demo template is public, so use it only to try things out.

**Port 8080 or 3000 taken?** Add `-e TWERKOS_PORT=<port>` with `-p <port>:8080`, and
`-e AUTHKIT_APP_PORT=<port>` for the app, before the first start. The template uses them in the
environment's hostname and the app's redirect URI.

## 2. Create the app

In a new folder next to `twerkos-demo`:

```
mkdir workos-go && cd workos-go
go mod init example.com/workos-go
go get github.com/workos/workos-go/v11@v11.0.0
```

Save this as `main.go`:

```go
package main

import (
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"

	"github.com/workos/workos-go/v11"
)

func main() {
	// The only TwerkOS-specific part: WithBaseURL, where the SDK sends its requests.
	client := workos.NewClient(
		os.Getenv("WORKOS_API_KEY"),
		workos.WithClientID(os.Getenv("WORKOS_CLIENT_ID")),
		workos.WithBaseURL(os.Getenv("WORKOS_BASE_URL")),
	)
	redirectURI := os.Getenv("WORKOS_REDIRECT_URI")

	http.HandleFunc("/{$}", func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `<a href="/login">Sign in</a> | <a href="/organizations">Organizations</a> | <a href="/users">Users</a>`)
	})

	http.HandleFunc("/login", func(w http.ResponseWriter, r *http.Request) {
		provider := workos.UserManagementAuthenticationProvider("authkit")
		url := client.UserManagement().GetAuthorizationURL(&workos.UserManagementGetAuthorizationURLParams{
			Provider:    &provider,
			RedirectURI: redirectURI,
		})
		http.Redirect(w, r, url, http.StatusFound)
	})

	http.HandleFunc("/callback", func(w http.ResponseWriter, r *http.Request) {
		auth, err := client.UserManagement().AuthenticateWithCode(r.Context(), &workos.UserManagementAuthenticateWithCodeParams{
			Code: r.URL.Query().Get("code"),
		})
		if err != nil {
			http.Error(w, "Sign-in failed: "+err.Error(), http.StatusBadRequest)
			return
		}
		org := "none"
		if auth.OrganizationID != nil {
			org = *auth.OrganizationID
		}
		fmt.Fprintf(w, "<p>Signed in as %s (%s), organization %s</p>", auth.User.Email, auth.User.ID, org)
	})

	http.HandleFunc("/organizations", func(w http.ResponseWriter, r *http.Request) {
		var out []map[string]string
		it := client.Organizations().List(r.Context(), &workos.OrganizationsListParams{})
		for it.Next() {
			o := it.Current()
			out = append(out, map[string]string{"id": o.ID, "name": o.Name})
		}
		writeJSON(w, out, it.Err())
	})

	http.HandleFunc("/users", func(w http.ResponseWriter, r *http.Request) {
		var out []map[string]string
		it := client.UserManagement().List(r.Context(), &workos.UserManagementListParams{})
		for it.Next() {
			u := it.Current()
			out = append(out, map[string]string{"id": u.ID, "email": u.Email})
		}
		writeJSON(w, out, it.Err())
	})

	port := os.Getenv("PORT")
	if port == "" {
		port = "3000"
	}
	log.Printf("Listening on http://localhost:%s", port)
	log.Fatal(http.ListenAndServe(":"+port, nil))
}

func writeJSON(w http.ResponseWriter, v any, err error) {
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadGateway)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(v)
}
```

This is the same code you would write for WorkOS, with one line added: `workos.WithBaseURL`. The Go
SDK does not read the API host from an environment variable, so the app passes it in. Without that
option it talks to `https://api.workos.com`. If your app has no such line yet, this is the one code
change; after it, moving between WorkOS and TwerkOS is configuration.

## 3. Point it at TwerkOS

Create `.env`:

```
export WORKOS_API_KEY=sk_test_TwerkOSDemoStagingKeyNotASecret0000
export WORKOS_CLIENT_ID=client_01DEM0STAG1NG0000000000000
export WORKOS_REDIRECT_URI=http://localhost:3000/callback
export WORKOS_BASE_URL=http://staging.localhost:8080
```

The last line is the whole difference from running against WorkOS.

## 4. Sign in

```
source .env
go run .
```

Open http://localhost:3000 and choose **Sign in**. The app sends you to TwerkOS's hosted sign-in
page. Sign in as `dana@acme.test` with the password `correct horse battery staple`. Dana belongs to
two organizations, so the page asks which one. Choose Acme, and the app shows:

```
Signed in as dana@acme.test (user_01…), organization org_01…
```

![The hosted page asking Dana to choose an organization](images/authkit-organization.png)

Then open http://localhost:3000/organizations for Acme and Globex, and
http://localhost:3000/users for the three Staging users. The same key works with curl:

```
curl -H "Authorization: Bearer sk_test_TwerkOSDemoStagingKeyNotASecret0000" \
  http://staging.localhost:8080/organizations
```

## What was checked

This app was run on December 16, 2026, with workos-go v11.0.0, against the
published `latest` TwerkOS image: the sign-in link redirected to the hosted page, a scripted
sign-in as Dana went through the password and organization pages and back to `/callback`,
`AuthenticateWithCode` returned Dana with Acme's ID, and both lists returned the demo data. That is
the whole of what has been run with Go. Anything else in the Go SDK is untested against TwerkOS;
if you try it, the [issues](https://github.com/xgp/TwerkOS/issues) are the place to say how it went.

## What changes for a real deployment?

- Run TwerkOS with Postgres and your own hostname, with HTTPS
  ([docker.md](docker.md)). Then `WORKOS_BASE_URL` becomes
  `https://<your hostname>`.
- Use an API key and client ID of your own environment, and register your real redirect URI on the
  application in the admin UI.
- This example skips what a real app needs after `AuthenticateWithCode`: a `state` check and a
  session.
- TwerkOS covers the operations listed in
  [supported operations](supported-operations.md). Anything else answers
  501, and those are listed in [not implemented](not-implemented.md).
  Feature guides: [sign-in methods](authentication.md), [single sign-on](sso.md),
  [organizations](organizations.md), [roles and permissions](roles-and-permissions.md),
  [Directory Sync](directory-sync.md), [events and webhooks](events-and-webhooks.md) and
  [branding](branding.md).

## Already have users on WorkOS?

The admin UI has a Migration section that imports a WorkOS environment with every ID kept, so the
`user_…` and `org_…` IDs in your database still match, and your app keeps its client ID. Users keep
their passwords. Sessions do not move, so users sign in again once. With *Also accept this key*,
your app can keep its `WORKOS_API_KEY` too, and then the base URL is the only setting that changes.
It only reads from WorkOS with your API key and writes nothing there, so you can try it in a spare environment and delete it
afterwards. The [migration guide](migrating-from-workos.md) and a
[4.5 minute video](https://youtu.be/PWrVoE1HgZk) cover it.

## Clean up

```
docker rm -f twerkos
```

Next: the [quickstart](quickstart.md) has the admin UI and more to try. Questions and issues are
welcome on [GitHub](https://github.com/xgp/TwerkOS/issues).
