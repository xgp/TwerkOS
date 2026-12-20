# Screenshots and the demo video

The docs' screenshots (`docs/images/*.png`) and the README's demo (`docs/images/demo.gif`, linked to
`docs/images/demo.mp4`) are made by two scripts that drive the quickstart's demo with Playwright and
Google Chrome. Re-run them whenever the admin UI or the sign-in pages change.

## Set up the demo

As in [the quickstart](../../docs/quickstart.md), with a fresh container: the video changes Staging's
branding, so it must start from the template's state.

```
docker rm -f twerkos
docker run -d --name twerkos -p 8080:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  -v "$PWD/demo/templates:/opt/keycloak/data/twerkos-import:ro" \
  quay.io/garth/twerkos:latest start-dev      # ready at "Applied the template demo.json"
node demo/oidc-app/server.mjs &               # http://localhost:3001
# the AuthKit Next.js example on http://localhost:3000, set up as in quickstart.md §5
```

Ports 3000 and 3001 must be free: stop the development stack's apps first (`bin/poc stop-apps`). The
scripts use `conformance/`'s Playwright (`npm install` there) and the installed Google Chrome.

## Record

```
node tools/media/record-demo.mjs local/media      # local/media/demo.webm, about a minute
node tools/media/screenshots.mjs                  # docs/images/*.png; works on a fresh or a recorded demo
```

Then encode the video (ffmpeg):

```
cd local/media
ffmpeg -i demo.webm -c:v libx264 -preset slow -crf 24 -pix_fmt yuv420p -movflags +faststart demo.mp4
ffmpeg -i demo.webm -vf "setpts=PTS/1.5,fps=8,scale=800:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=128:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle" demo.gif
cp demo.mp4 demo.gif ../../docs/images/
```

The GIF plays inline in the README (about 3 MB); the MP4 is the full-quality, normal-speed version.

## What they show

Only TwerkOS, the demo template's data (Staging and Production, Acme and Globex, Dana), a logo made for
the demo (`BRAND` and `LOGO` in `lib.mjs`), and the two example apps. The AuthKit example's
screenshot is cropped to the app's own card. Recordings do not show the mouse, so the video draws a
cursor and a caption into each page.

## The narrated walkthrough

A three-minute walkthrough with a voice, posted on YouTube ([the walkthrough](https://youtu.be/geaFM2q8nUs)); the video is not kept in the repository. The script
is `narration.json`, one entry per scene; the voice is set in `voice.json`: ElevenLabs (the key as
`ELEVENLABS_API_KEY` in `local/.env`) or macOS's `say`, each with its own respellings in `words`.

Set up the demo as above, then add a webhook endpoint and an SSO connection, with a receiver for the
webhooks:

```
node tools/media/webhook-receiver.mjs &          # http://localhost:3002
tools/media/setup-narrated.sh
```

The AuthKit example must use the container on port 8080 (`WORKOS_API_PORT=8080` in its `.env.local`).
Then:

```
node tools/media/narrate.mjs local/media/narration            # the voice, one file per sentence
node tools/media/record-narrated.mjs local/media/narration    # walkthrough.webm and cues.json
node tools/media/assemble-narrated.mjs local/media/narration  # walkthrough.mp4
```

The recording is timed by the voice, so record again after any change to the voice or the script.
Playwright's video does not keep wall-clock time, so the recorder draws the number of the current
sentence in the bottom 6px of each frame; the assembler reads it to place each sentence's audio, then
crops it off.

## The migration video

About four and a half minutes, for an admin of a WorkOS environment: the Migration section, run for
real against the development stack. The rehearsal's WorkOS emulator (`@workos/emulate`, seeded by
`stack/scripts/migration-rehearsal/seed.mjs`) stands in for WorkOS, and the video says so. The script
is `migration-narration.json`; it names its own ElevenLabs voice. It is posted on YouTube
([the migration video](https://youtu.be/PWrVoE1HgZk)), and its status-page frame is `docs/images/admin-migration.png`.

The stack must use the emulator as the migration's WorkOS API
(`TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100 bin/poc up && bin/poc setup`). Then:

```
node tools/media/narrate.mjs local/media/migration tools/media/migration-narration.json
tools/media/setup-migration.sh                                # a fresh emulator and env-m; before every take
node tools/media/record-migration.mjs local/media/migration   # migration.webm and cues.json
node tools/media/assemble-narrated.mjs local/media/migration migration   # migration.mp4
```

`ONLY=scene-n,…` makes `narrate.mjs` speak just those sentences again.

## The Directory Sync video

About three and a half minutes, for a developer or admin of an app on WorkOS: a directory set up in
the admin UI, the IT admin's setup link and idp-wizard's Okta SCIM wizard, Okta's changes arriving
(pending members, roles from groups, a rename, a deactivation, the events), and a directory migrated
from WorkOS. `okta-standin.mjs` sends Okta's own SCIM requests (as captured in
`.dev/captures/dsync/okta-to-workos.json`) in place of Okta, and the rehearsal's WorkOS stand-in
(`stack/scripts/migration-rehearsal/workos-standin.mjs`) stands in for WorkOS; the video says so.
The script is `dsync-narration.json`, in the migration video's ElevenLabs voice; the cards are
`dsync-cards.mjs`. It is posted on YouTube ([the Directory Sync video](https://youtu.be/KTgUUGqxK2Y)),
and its thumbnail is `docs/images/directory-sync-video.png`.

The stack must use the stand-in as the migration's WorkOS API, as for the migration video, and serve
`env-ds.localhost` (in `stack/Caddyfile`). Then:

```
node tools/media/narrate.mjs local/media/dsync tools/media/dsync-narration.json
tools/media/setup-dsync.sh            # env-ds with Acme, the stand-in and an imported env-m; before every take
NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-dsync.mjs local/media/dsync
node tools/media/assemble-narrated.mjs local/media/dsync dsync    # dsync.mp4
```

`NODE_EXTRA_CA_CERTS` lets the Okta stand-in reach the stack's HTTPS hostnames.

The website's clips (`site/assets/clips/`) are cut from these videos by `site/clips.sh`.

## The feature videos

Narrated tours of one feature each, about three and a half minutes, in the Directory Sync video's
voice, for the YouTube playlist. They run on the development stack in one environment,
**env-demo** (`https://env-demo.localhost:8443`, in `stack/Caddyfile`), made again before every take
by the feature's setup script through `setup-feature.mjs`, and sign in to **Kestrel**
(`demo-app.mjs`, `http://localhost:3010`), a small app on the unchanged `@workos-inc/node` that shows
the user, the organization, the access token's role and permissions and the sign-in method. The
recorders share `rec.mjs` (scenes timed by the voice, the overlay, pointing and typing) and
`feature-cards.mjs`. After a take, `feature-shots.mjs <feature>` takes the docs' screenshots
(`docs/images/<feature>-*.png`) from the state it left, and `site/clips.sh` cuts the landing page's
clip.

```
NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/demo-app.mjs &     # Kestrel, for every feature
node tools/media/narrate.mjs local/media/<feature> tools/media/<feature>-narration.json
node tools/media/setup-<feature>.mjs                                          # before every take
NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-<feature>.mjs local/media/<feature>
node tools/media/assemble-narrated.mjs local/media/<feature> <feature>       # <feature>.mp4
NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/feature-shots.mjs <feature>
```

`ENGINE=say` voices a draft with macOS's voice, for a take while the ElevenLabs quota is spent;
narrate again without it, then record again, since the scenes follow the voice's timings.

| Feature | Shows | Stand-ins |
|---|---|---|
| `sso` | An SSO connection set up through the IT admin's setup link and idp-wizard's Keycloak SAML wizard, the connection's page, a first sign-in by email domain with just-in-time provisioning, the organization policy, the events, connections migrated from WorkOS | The customer's IdP is the stack's corporate IdP realm `corp` (`https://idp.localhost:8443`), which Keycloak reads as `http://idp.localhost:8080` inside the stack (a network alias in `stack/docker-compose.yml`); `setup-sso.mjs` adds the IdP's SAML app once the wizard shows its ACS URL. The video says so |
| `auth` (screenshots: `feature-shots.mjs authentication`) | The Methods page and the Strong password policy, a sign-up refused for a breached password then accepted, Magic Auth with the code from the email, a passkey added after sign-in and used, a social provider enabled and its button, MFA required with an authenticator app set up, a session revoked and Kestrel signed out | Mailpit's email is shown in a panel over the page; the passkey is Chrome's virtual authenticator (DevTools' WebAuthn); the authenticator app's codes are computed with `otplib`; the Google client ID is made up, so the video stops at the button |
| `orgs` (screenshots: `feature-shots.mjs organizations`) | The organization list and a new organization, an invitation sent from the admin UI and accepted from its email with the sign-up page filled in, a role changed and Kestrel's token following it at refresh, a user of two organizations choosing one and switching, automatic membership by a verified domain, a membership deactivated and Kestrel signed out, the events | Mailpit's email is shown in a panel over the page; Kestrel names the organization from the user's active memberships |
| `rbac` (screenshots: `feature-shots.mjs roles-and-permissions`) | A permission created, the Admin role given it, a member made Admin and Kestrel's token and billing page following it at refresh, an organization's own Finance role added to another member next to Member, the token's role by priority, the priority lists, the multiple roles setting | Kestrel's billing page needs `billing:manage` |
| `events` (screenshots: `feature-shots.mjs events-and-webhooks`) | The Events page and an event's JSON, a webhook endpoint made for Kestrel, a delivery verified with the SDK's `constructEvent`, Kestrel failing on purpose and the retries until delivered, a test event, the Events API | Kestrel's endpoint is `kestrel-webhooks.mjs` (`http://localhost:3011`, reached by Keycloak as `host.docker.internal`); the recorder gives it the signing secret through the admin API, never on screen; the environment allows plain HTTP and retries after 2, 4 and 8 seconds |
| `branding` (screenshots: `feature-shots.mjs branding`, after a take) | Kestrel's hosted sign-in with the default look, the branding editor (display name, logo, colours, radius), its page, dark mode and email previews, custom CSS, the saved branding on the hosted page and in Dana's emailed code, SMTP and the email switches | The logo is `assets/kestrel-logo.png`, rendered from `kestrel-logo.svg` (email clients don't show SVG); `mailpit.mjs` inlines an email's `cid:` images |

## The use-case videos

Two videos of about two and a half minutes, made of cards and a terminal that runs real commands
(`term-cards.mjs`): TwerkOS in CI (`record-ci.mjs`) and self-hosted and air-gapped
(`record-airgap.mjs`). Neither needs the development stack; both need `npm ci` in `demo/ci`.

```
node tools/media/narrate.mjs local/media/ci tools/media/ci-narration.json
node tools/media/record-ci.mjs local/media/ci          # starts TwerkOS on port 8080, which must be free
node tools/media/assemble-narrated.mjs local/media/ci ci

node tools/media/narrate.mjs local/media/airgap tools/media/airgap-narration.json
node tools/media/record-airgap.mjs local/media/airgap  # runs demo/air-gapped's Compose project
node tools/media/assemble-narrated.mjs local/media/airgap airgap
```

The CI video signs Alice in on the hosted page in the recorded browser and answers the app's
callback in the browser itself, so nothing needs to listen on port 3000. `EXTRA_MOUNT` (CI) and
`COMPOSE_OVERRIDE` (air-gapped) add a mount or a Compose file that the video does not show, to try an
extension jar the published image does not have yet. The terminal shows the commands without them.

