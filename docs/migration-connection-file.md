# The migration connection file

The WorkOS API returns an SSO connection's ID, organization, type, name and state, but none of its
IdP configuration. The connection file supplies it: one entry per connection, keyed by its `conn_`
ID. You assemble it from the WorkOS dashboard (each connection's page) or ask WorkOS support for an
export. Its JSON Schema is [migration-connection-file.schema.json](migration-connection-file.schema.json).
How an imported connection signs users in is in [sso.md](sso.md#migrating-connections-from-workos).

Upload it on **Migration → WorkOS source** in the admin UI, or with
`POST /admin/realms/{realm}/workos/migration/connections-file`. It is read in memory. Each entry is
kept encrypted until its connection is imported, then applied and deleted. The answer counts entries
and lists problems by connection; it never repeats a value. You can upload it before or after the
import, and again to correct an entry.

## SAML

```json
{
  "conn_01HY00000000000000000000AB": {
    "type": "saml",
    "acs_url": "https://sso.example.com/sso/saml/acs/01HY00000000",
    "sp_entity_id": "https://auth.workos.com/01HY00000000",
    "idp_metadata_url": "https://idp.example/metadata.xml",
    "attribute_map": { "email": "email", "first_name": "firstName", "last_name": "lastName" }
  }
}
```

| Field | Required | Meaning |
|---|---|---|
| `type` | yes | `saml` |
| `acs_url` | recommended | The ACS URL the IdP has registered. When its host is one of the environment's hostnames (a domain of yours that moves with DNS), TwerkOS answers on it (`/sso/saml/acs/{key}`) and names it in AuthnRequests and SP metadata. Otherwise (WorkOS's host) they name the new URL on the SSO host, which the IdP admin adds |
| `sp_entity_id` | recommended | The SP entity ID the IdP has registered, kept as the provider's entity ID |
| `idp_metadata_url`, `idp_metadata_xml` | one of these, or the next two | The IdP's metadata |
| `idp_sso_url` and `idp_certificate` | | When there is no metadata. `idp_sso_url` also overrides the metadata's SSO URL |
| `idp_entity_id` | no | Overrides the metadata's |
| `sp_signing_key_pair` | no | `{private_key, certificate}` (PEM), for a connection you moved to your own key pair while on WorkOS. Turns on signed AuthnRequests |
| `sp_encryption_key_pairs` | no | A list of the same, for an IdP that encrypts assertions |
| `encrypts_assertions` | no | `true` without encryption key pairs marks the connection blocked: the IdP needs the new certificate |
| `attribute_map` | no | The IdP's attribute names for `email`, `first_name`, `last_name` |

Key pairs go into passive keys of the environment, used only for that connection. An encryption
key pair decrypts the IdP's assertions. A signing key pair signs the connection's AuthnRequests and
logout requests, and SP metadata publishes its certificate, so an IdP that checks signed requests
keeps the certificate it has. Without one, requests are signed (when signing is on) with the
environment's own key, and such an IdP needs the new certificate.

## OIDC

```json
{
  "conn_01HZ00000000000000000000CD": {
    "type": "oidc",
    "redirect_uri": "https://sso.example.com/sso/oidc/callback/01HZ00000000",
    "discovery_url": "https://idp.example/.well-known/openid-configuration",
    "client_id": "abc123",
    "client_secret": "…"
  }
}
```

| Field | Required | Meaning |
|---|---|---|
| `type` | yes | `oidc` |
| `discovery_url` | yes | The IdP's discovery document |
| `client_id` | yes | The client the IdP issued |
| `client_secret` | no | WorkOS never returns it. Without it the connection is blocked until the IdP admin issues a new one |
| `redirect_uri` | recommended | The redirect URI the IdP has registered. Used in the authorization and token requests when its host is one of the environment's hostnames; otherwise they use the new URL on the SSO host, which the IdP admin adds |

## Without an entry

A connection without an entry is imported as a disabled provider marked "needs IdP details". The
SSO connections page lists it as blocked, and cutover waits for it.
