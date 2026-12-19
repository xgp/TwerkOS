// Records the sign-in methods video (about three and a half minutes): the Authentication section's
// methods and password policy, a sign-up refused then accepted, Magic Auth with the code from the
// stack's Mailpit, a passkey added after sign-in and used, social providers, required MFA with an
// authenticator app (a TOTP code computed here), and a session revoked. The app is Kestrel
// (demo-app.mjs); the browser has a virtual authenticator for the passkey.
//   node tools/media/narrate.mjs local/media/auth tools/media/auth-narration.json
//   node tools/media/setup-auth.mjs                                  # before every take
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/demo-app.mjs &
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-auth.mjs local/media/auth
//   node tools/media/assemble-narrated.mjs local/media/auth auth
// See README.md.
import { createRequire } from 'node:module';
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { DANA, JORDAN, PASSWORD, SAM } from './setup-auth.mjs';
import { APP } from './setup-feature.mjs';

const require = createRequire(new URL('../../conformance/package.json', import.meta.url));
const { authenticator } = require('otplib');
const MAILPIT = 'http://127.0.0.1:18025';
const DIR = process.argv[2] ?? 'local/media/auth';
const r = await recorder({ dir: DIR, narration: 'auth-narration.json', name: 'auth' });
const { scene, at, click, point, type, pause, card, row, scrollTo } = r;
const page = () => r.page;

// the browser's own authenticator, for the passkey
const cdp = await r.context.newCDPSession(r.page);
await cdp.send('WebAuthn.enable');
await cdp.send('WebAuthn.addVirtualAuthenticator', { options: { protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true } });
r.page.on('dialog', (d) => d.accept('This Mac'));

await r.adminSignIn();
const base = await r.environment('Sign-in demo');

const signOut = async () => {
  if (await page().getByTestId('sign-out').count()) {
    await click(page().getByTestId('sign-out'), { wait: 200 });
    await page().getByTestId('sign-in').waitFor();
  }
};
/** From the app, the hosted page's email step. */
async function email(address, delay = 35) {
  await page().goto(APP);
  await signOut();
  await click(page().getByTestId('sign-in'));
  await page().waitForSelector('#username', { timeout: 30_000 });
  await type(page().locator('#username'), address, delay);
  await click(page().locator('#kc-login'));
}
async function anotherWay(label) {
  await click(page().locator('#try-another-way'));
  await click(page().getByRole('button', { name: new RegExp(`^${label}`) }).first());
}
const landed = async () => {
  await page().waitForURL(`${APP}/`);
  await point(page().getByTestId('method'), { wait: 900 });
};
/** The newest email to an address, from Mailpit. */
async function mail(to) {
  for (let i = 0; i < 40; i++) {
    const list = await (await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:${to}`)}&limit=1`)).json();
    if (list.messages?.length) return (await fetch(`${MAILPIT}/api/v1/message/${list.messages[0].ID}`)).json();
    await pause(250);
  }
  throw new Error(`no email to ${to}`);
}
/** The email, as Mailpit has it, in a panel over the page; returns its six-digit code. */
async function inbox(to) {
  const m = await mail(to);
  await page().evaluate(({ subject, from, html }) => {
    const host = document.createElement('div');
    host.id = '__media_inbox';
    host.style.cssText = 'position:fixed;top:24px;right:24px;width:520px;max-height:620px;overflow:hidden;z-index:2147483646;background:#fff;border-radius:14px;box-shadow:0 18px 50px rgba(0,0,0,.28);border:1px solid #e5e7eb;font:14px system-ui,sans-serif';
    host.innerHTML = `<div style="background:#1f2937;color:#fff;padding:10px 16px;font-weight:600">Mailpit · the development stack's mail catcher</div><div style="padding:10px 16px;border-bottom:1px solid #e5e7eb;color:#374151"><b>${subject}</b><br><span style="color:#6b7280">From ${from}</span></div><div id="__media_inbox_body"></div>`;
    document.documentElement.appendChild(host);
    host.querySelector('#__media_inbox_body').attachShadow({ mode: 'open' }).innerHTML = `<div style="transform:scale(.82);transform-origin:top left;width:122%">${html}</div>`;
  }, { subject: m.Subject, from: m.From.Address, html: m.HTML || `<pre>${m.Text}</pre>` });
  return (m.Text.match(/\b\d{6}\b/) || [])[0];
}

await scene('title', () => card(cards.title({ name: 'Sign-in methods', sub: "AuthKit's hosted sign-in, served from Keycloak", note: 'Password · Magic Auth · Passkeys · Social sign-in · MFA · SSO' })));
await scene('what', () => card(cards.tiles({
  heading: 'One hosted page, the methods you choose',
  items: [
    { who: 'Admin UI', title: 'Authentication', items: ['Methods and password policy', 'Social providers', 'Multi-factor authentication'], at: 0 },
    { who: 'Your users', title: 'Hosted sign-in', items: ['Email first, then a method', 'Passkey, code or password', 'Your branding'], at: 1 },
    { who: 'Your app', title: 'Unchanged', items: ['<code>getAuthorizationUrl</code>', '<code>authenticateWithCode</code>', '<code>authenticationMethod</code>'], at: 2 },
  ],
})));

await scene('methods', async () => {
  await page().goto(`${base}/authentication/methods`);
  await page().getByTestId('manage-password').waitFor();
  await pause(500);
  for (const t of ['Single Sign-On', 'Email + Password', 'Passkeys', 'Magic Auth']) await point(page().locator('h2', { hasText: t }).first(), { wait: 450 });
  await at(1);
  await point(page().getByTestId('manage-magic-auth'), { wait: 1200 });
  await at(2);
  await click(page().getByTestId('manage-password'));
  await click(page().getByTestId('preset-strong'), { wait: 400 });
  await point(page().getByText(/Minimum length 10/).first(), { wait: 1400 });
  await click(page().getByRole('button', { name: 'Save' }));
  await page().getByTestId('toast').waitFor();
});

await scene('password', async () => {
  await page().goto(APP);
  await page().getByTestId('sign-in').waitFor();
  await at(0);
  await click(page().getByRole('link', { name: 'Sign up' }));
  await page().locator('#email').waitFor();
  await type(page().locator('#email'), SAM.email, 30);
  await type(page().locator('#password'), 'password123', 45);
  await type(page().locator('#password-confirm'), 'password123', 30);
  await type(page().locator('#firstName'), SAM.first, 40);
  await type(page().locator('#lastName'), SAM.last, 40);
  await click(page().getByRole('button', { name: 'Register' }));
  await at(1);
  const error = page().locator('#input-error-password, .kc-feedback-text, [class*="alert"]').first();
  await point(error, { wait: 1500 });
  await at(2);
  const strong = 'otters paddle upstream at dawn';
  await type(page().locator('#password'), strong, 30);
  await type(page().locator('#password-confirm'), strong, 20);
  await click(page().getByRole('button', { name: 'Register' }));
  await landed();
  await at(3);
  await point(page().getByTestId('method'), { wait: 600 });
});

await scene('magic', async () => {
  await email(DANA.email);
  await page().locator('#password').waitFor();
  await anotherWay('Email OTP');
  await page().locator('#otp').waitFor();
  await at(1);
  const code = await inbox(DANA.email);
  await pause(800);
  await page().mouse.move(1000, 300, { steps: 12 });
  await pause(1500);
  await at(2);
  await page().evaluate(() => document.getElementById('__media_inbox')?.remove());
  await type(page().locator('#otp'), code, 120);
  await click(page().locator('#kc-submit'));
  await landed();
  await at(3);
});

await scene('passkey', async () => {
  await page().goto(`${base}/authentication/methods`);
  await click(page().getByTestId('manage-passkeys'));
  await click(page().getByTestId('passkeys-progressive'), { wait: 500 });
  await click(page().getByRole('button', { name: 'Save' }));
  await page().getByTestId('toast').waitFor();
  await at(1);
  await email(DANA.email, 25);
  await type(page().locator('#password'), PASSWORD, 18);
  await click(page().locator('#kc-login'));
  await click(page().locator('#workos-passkey-add'), { wait: 700 });
  await click(page().locator('#registerWebAuthn'), { wait: 500 });
  await page().waitForURL(`${APP}/`);
  await pause(600);
  await at(2);
  await email(DANA.email, 25);
  await page().locator('#password').waitFor();
  await anotherWay('Passkey');
  await click(page().getByRole('button', { name: /Sign in with Passkey/i }).or(page().locator('#authenticateWebAuthnButton')).first());
  await landed();
  await at(3);
});

await scene('social', async () => {
  await page().goto(`${base}/authentication/oauth-providers`);
  const google = page().getByTestId('provider-google');
  await google.waitFor();
  for (const p of ['google', 'microsoft', 'github', 'apple']) await point(page().getByTestId(`provider-${p}`), { wait: 250 });
  await at(1);
  await click(google.getByRole('button'));
  const dialog = page().getByRole('dialog');
  await type(dialog.getByLabel(/Client ID/i).first(), '204871-kestrel.apps.googleusercontent.com', 18);
  await type(dialog.getByLabel(/Client secret/i).first(), 'GOCSPX-kestrel-demo', 18);
  await click(dialog.getByRole('button', { name: 'Save' }));
  await page().getByTestId('toast').waitFor();
  await page().goto(APP);
  await signOut();
  await click(page().getByTestId('sign-in'));
  await page().waitForSelector('#username');
  await point(page().getByText(/Sign in with Google/).first(), { wait: 1200 });
});

await scene('mfa', async () => {
  await page().goto(`${base}/authentication/features`);
  await click(page().getByTestId('manage-mfa'));
  await click(page().getByTestId('mfa-required'), { wait: 600 });
  await click(page().getByRole('button', { name: 'Save' }));
  await page().getByTestId('toast').waitFor();
  await at(1);
  await email(JORDAN.email, 25);
  await type(page().locator('#password'), PASSWORD, 18);
  await click(page().locator('#kc-login'));
  await page().locator('#totp').waitFor();
  await point(page().locator('img[src^="data:image"], #kc-totp-secret-qr-code').first(), { wait: 1500 });
  await at(2);
  const raw = await page().locator('#totpSecret').inputValue();
  const secret = (await page().locator('#kc-totp-secret-key').count()) ? (await page().locator('#kc-totp-secret-key').textContent()).replace(/\s/g, '') : base32(raw);
  await type(page().locator('#totp'), authenticator.generate(secret), 110);
  const label = page().locator('#userLabel');
  if (await label.count()) await type(label, 'Phone', 50);
  await click(page().locator('#saveTOTPBtn'));
  // the passkey prompt is on since the passkey scene
  const later = page().locator('#workos-passkey-later');
  await Promise.race([later.waitFor(), page().waitForURL(`${APP}/`)]);
  if (await later.count()) await click(later);
  await landed();
});

await scene('sessions', async () => {
  await page().goto(`${base}/users`);
  await click(row(JORDAN.email));
  await click(page().getByRole('link', { name: 'Sessions', exact: true }).or(page().getByRole('tab', { name: 'Sessions' })).first());
  const session = page().getByTestId('table-row').first();
  await point(session, { wait: 1200 });
  await at(1);
  await click(session.getByTestId('row-menu'));
  await click(page().getByRole('menuitem', { name: 'Revoke session' }));
  await click(page().getByRole('button', { name: 'Revoke' }));
  await page().getByTestId('toast').waitFor();
  await page().goto(APP);
  await click(page().getByTestId('refresh'));
  await point(page().getByTestId('ended'), { wait: 1200 });
});

await scene('end', () => card(cards.end({ name: 'Sign-in methods', sub: 'Chosen in the admin UI. The same AuthKit for your app.', doc: 'docs/authentication.md' })));
await r.finish();

/** RFC 4648 base32 of the secret's bytes: the key an authenticator app is given. */
function base32(s) {
  const A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '', out = '';
  for (const b of Buffer.from(s, 'utf8')) bits += b.toString(2).padStart(8, '0');
  for (let i = 0; i < bits.length; i += 5) out += A[parseInt(bits.slice(i, i + 5).padEnd(5, '0'), 2)];
  return out;
}
