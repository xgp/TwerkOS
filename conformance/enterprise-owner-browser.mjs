// P1/P3 for a vendor connection (Okta, Entra), and P2 for Google (provider=GoogleOAuth), completed in the owner's own browser, which already
// holds the IdP session. Same checks and evidence as tests/enterprise-idps.test.mjs, split in two so
// the sign-in can happen in any browser:
//   node conformance/enterprise-owner-browser.mjs start Entra      -> prints the authorize URL and starts a
//        one-shot listener on localhost:3999 that saves the callback URL to local/owner-callback.txt
//   (open the URL in the browser that holds the IdP session and sign in)
//   node conformance/enterprise-owner-browser.mjs finish Entra ['<callback URL>']
// Run with NODE_EXTRA_CA_CERTS=local/caddy-root.crt. Nothing here handles IdP credentials.
import assert from 'node:assert/strict';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { environment, EVIDENCE } from './lib/env.mjs';
import { Wire } from './lib/wire.mjs';
import { verifyAccessToken } from './lib/checks.mjs';

const CB = 'http://localhost:3999/callback';
const VENDORS = { Okta: /^Okta/, Entra: /^Azure|^Entra|^Microsoft/, Google: null, Microsoft: null, GitHub: null };
// social providers (provider=…OAuth): Google (P2) and, in the next scope, Microsoft and GitHub (X4)
const SOCIAL = { Google: 'GoogleOAuth', Microsoft: 'MicrosoftOAuth', GitHub: 'GitHubOAuth' };
const [step, vendor, callback] = process.argv.slice(2);
const google = vendor in SOCIAL; // any social provider
if (!(vendor in VENDORS) || !['start', 'finish'].includes(step)) { console.error('usage: start|finish Okta|Entra|Google|Microsoft|GitHub [callback URL]'); process.exit(1); }
const stateFile = new URL(`../local/owner-browser-${vendor}.json`, import.meta.url);
const wire = new Wire();
const env = await environment('env-c', { wire });
const conn = google ? null : (await env.workos.sso.listConnections({ limit: 100 })).data.find((c) => VENDORS[vendor].test(c.type));
assert.ok(google || conn, `${vendor} connection configured`);

if (step === 'start') {
  const { url, codeVerifier } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ ...(google ? { provider: SOCIAL[vendor] } : { connectionId: conn.id }), redirectUri: CB, clientId: env.clientId });
  writeFileSync(stateFile, JSON.stringify({ codeVerifier, url, startWire: wire.entries }));
  // A listener on localhost:3999 that keeps each callback by its `state`, for 30 minutes: several sign-ins can be
  // pending at once, and a callback of something else on this machine (the test suites use the same URL) is not mistaken for it.
  const dir = fileURLToPath(new URL('../local/', import.meta.url));
  spawn(process.execPath, ['-e', `require("http").createServer((q,r)=>{if(!q.url.startsWith("/callback")){r.statusCode=404;return r.end()}
    const s=new URL(q.url,"http://localhost:3999").searchParams.get("state")||"none";
    require("fs").writeFileSync(${JSON.stringify(dir)}+"owner-callback-"+s.replace(/[^A-Za-z0-9_-]/g,"")+".txt","http://localhost:3999"+q.url);r.end("callback captured; you can close this tab");
    }).on("error",()=>process.exit(0)).listen(3999,"127.0.0.1");setTimeout(()=>process.exit(0),1800000)`], { detached: true, stdio: 'ignore' }).unref();
  console.log(url);
} else {
  const st = JSON.parse(readFileSync(stateFile));
  const landed = new URL(callback ?? readFileSync(new URL(`../local/owner-callback-${new URL(st.url).searchParams.get('state')}.txt`, import.meta.url), 'utf8'));
  assert.equal(landed.origin + landed.pathname, CB, 'browser returned to the registered redirect URI');
  const res = await env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code: landed.searchParams.get('code'), codeVerifier: st.codeVerifier });
  assert.equal(res.authenticationMethod, google ? SOCIAL[vendor] : 'SSO');
  assert.equal(res.user.emailVerified, true);
  await verifyAccessToken(env, res.accessToken);
  const m = (await env.workos.userManagement.listOrganizationMemberships({ userId: res.user.id })).data;
  if (!google) {
    assert.equal(res.organizationId, conn.organizationId);
    assert.ok(m.some((x) => x.organizationId === conn.organizationId && x.status === 'active'), 'active member of the connection organization');
  }
  mkdirSync(new URL('providers/', EVIDENCE), { recursive: true });
  const out = new URL(vendor === 'Google' ? 'providers/P2-Google-signin.json' : google ? `extras/X4-${vendor}-signin.json` : `providers/P1-P3-${vendor}.json`, EVIDENCE);
  mkdirSync(new URL('extras/', EVIDENCE), { recursive: true });
  const who = res.user.email, masked = '<redacted>@' + who.split('@')[1];
  writeFileSync(out, JSON.stringify({
    vendor, connection: conn ? { id: conn.id, type: conn.type, organizationId: conn.organizationId } : { provider: SOCIAL[vendor] },
    authorizeUrl: st.url, browser: "owner's Chrome (existing IdP session)", callback: landed.origin + landed.pathname + '?code=<redacted>&state=' + (landed.searchParams.get('state') ?? ''),
    result: { user: '<redacted>@' + res.user.email.split('@')[1], emailVerified: res.user.emailVerified, organizationId: res.organizationId, authenticationMethod: res.authenticationMethod, memberships: m.length },
    wire: [...st.startWire, ...wire.entries],
  }, null, 2).split(who).join(masked).split(`"name": ${JSON.stringify([res.user.firstName, res.user.lastName].filter(Boolean).join(' '))}`).join('"name": "<redacted>"')
    .replace(/"(first_name|last_name|profile_picture_url)": "[^"]*"/g, '"$1": "<redacted>"'));
  console.log(`${vendor === 'Google' ? 'P2' : google ? 'X4' : 'P1/P3'} ${vendor}: passed; evidence ${out.pathname}`);
}
