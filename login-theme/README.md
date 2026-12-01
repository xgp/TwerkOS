# login-theme

The TwerkOS sign-in and email theme (`twerkos`), built with Keycloakify 11.

## Origin

Copied from Auth.it (owner decision 2026-12-01, implementation spec §6), Apache-2.0 like the rest of
this repository:

- `src/login`, `src/email` from `auth.it/apps/keycloak-theme`;
- `src/branding-theme` from `auth.it/libs/branding-theme` (imported as `branding-theme`);
- `patches/keycloakify@11.11.3.patch`, which lets only the realm attribute
  `_providerConfig.branding.login` through `kcContext.realm.attributes`. Keycloakify is pinned at
  11.11.3 for it. `DashboardBrandingTest.theSignInPageSeesOnlyTheBrandingAttribute` checks the patch
  still holds.

Every copied file carries a header line naming its source. Changes made here:

- the theme is named `twerkos` (`vite.config.ts`);
- fields Auth.it lacked: `appearance`, `logoDisplay`, `logoIconLight/Dark`, `termsUrl`, `privacyUrl`,
  `customCss`, `signupEnabled`, and Google fonts from an allow-list (`src/login/theme.tsx`);
- `data-element` attributes on the page background, card, header, logo, buttons, text fields and
  labels, for custom CSS (the names the admin UI's editor lists);
- the sign-up link is hidden when sign-up is off (`signupEnabled: false`, written by the admin UI's
  sign-up setting);
- identity-provider buttons are labelled "Sign in with <provider>", with the icon, one per row (Auth.it showed
  icons only on the username page);
- small TypeScript fixes, and the passkey register button keeps Keycloak's id `registerWebAuthn`.

The branding JSON is written by the extension (`core/Branding`, the admin UI's Branding page).
Images are URLs of the environment's asset store (`/realms/<realm>/workos/assets/<id>`).

## Build

```
pnpm install --frozen-lockfile    # applies the patch; postinstall syncs the email extension
pnpm build-keycloak-theme         # dist_keycloak/twerkos-login-theme.jar
```

`bin/poc up` and `bin/poc ui` build it; the stack mounts the JAR, and the extension's container tests
load it when it is built. `src/email/html/template.ftl` is owned (`keycloakify own`), so
`sync-extensions` leaves it alone.
