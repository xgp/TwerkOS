# Branding

Your users see TwerkOS's hosted pages (sign-in, sign-up, the emailed code, password reset, the
invitation page) and the emails it sends. **Branding** in the admin UI makes them look like your app:
a display name, a logo, colours, a font, a corner radius, light and dark mode, and custom CSS. It is
set per environment, previewed as you change it, and live as soon as it is saved, with no theme to
build or deploy.

[![Branding: the hosted sign-in branded as Kestrel](images/branding-video.png)](https://youtu.be/Yr8iJRtjUwE)

*A narrated tour: the branding editor, dark mode, custom CSS, the branded sign-in page and emailed code, and SMTP, two minutes. [Watch on YouTube](https://youtu.be/Yr8iJRtjUwE).*

![The hosted sign-in, branded as Kestrel](images/branding-hosted.png)

## The branding editor

**Branding → Edit** opens the editor: a preview of each hosted page on the left, and the settings on
the right.

![The branding editor, with the sign-in page's preview](images/branding-editor.png)

- **Global styles**: the display name (used on the hosted pages, in emails and in the Admin Portal),
  the preferred appearance (system, light or dark), the font, the corner radius, the logo, logo icon
  and favicon (each in a light and a dark version), and colours for the page background, buttons
  and links, with more colours under **More colours**.
- **Page settings**: the Terms of Service and Privacy Policy links shown on the hosted pages.
- **Custom CSS**: rules for anything the settings don't cover. The pages' parts carry a
  `data-element` attribute (`background`, `header`, `card`, `logo`, `primary-button`,
  `secondary-button`, `text-field`, `label`), for example
  `[data-element="card"] { box-shadow: none }`.

The preview tabs cover Sign-in, Sign-up, Magic code, Password reset, Accept invitation and Email,
each in light and dark. **Save changes** applies the branding; **Undo all** drops unsaved changes.
The **…** menu copies the branding of another environment (colours, fonts, radius, appearance, page
settings and custom CSS; not images) or resets it to the defaults.

Logos and the logo icon are PNG, JPEG or SVG, at least 160 px high and under 400 KB; the favicon is
under 100 KB. SVGs are sanitised. Use a PNG logo if your users read email in Gmail or Outlook,
which don't show SVG images.

## Emails

The emails TwerkOS sends (the invitation, the Magic Auth code, the password reset) use the same
display name, logo and colours. The editor's **Email** tab previews each one.

![The invitation email's preview](images/branding-email.png)

**Emails → Providers** sets the environment's SMTP server (host, port, from address and name, reply
to, TLS and authentication) and sends a test email. An environment without SMTP sends no email.
**Emails → Configuration** switches each email off. An app that sends its own invitations can listen
for `invitation.created` ([events-and-webhooks.md](events-and-webhooks.md)); `magic_auth.created`
and `password_reset.created` are not sent, so leave those emails on.

## What differs from WorkOS

- The hosted pages are a Keycloak login theme, `twerkos`, not AuthKit's pages; their order of steps
  is AuthKit's ([authentication.md](authentication.md)). Custom CSS targets `data-element`, not
  AuthKit's `data-hak-page` selectors.
- The Split layout and the last-used sign-in badge are not available.
- The Admin Portal takes the colours and fonts; the SSO setup wizard takes only the logo and the
  display name.
- Email goes through SMTP only; API providers such as SendGrid or Postmark are reached through their
  SMTP credentials. Custom domains for the hosted pages and email are the environment's hostname
  ([not-implemented.md](not-implemented.md)).
- A migration doesn't import branding: set it once in the editor
  ([migrating-from-workos.md](migrating-from-workos.md)).
- More in [admin-ui-differences.md](admin-ui-differences.md). Under the hood the branding is stored
  on the environment's realm and the images in the extension's asset store
  ([extension's README](../extension/README.md#branding)).
