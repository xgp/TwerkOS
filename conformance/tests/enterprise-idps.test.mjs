// P1 and P3 for the vendor connections (Okta, Microsoft Entra ID) on env-c.
// Runs when the connections exist (stack/setup/add-saml-idp.mjs) and OWNER_SIGNIN=1: the owner signs
// in at the IdP in the fresh headed browser that opens; nothing here types IdP credentials. Without
// OWNER_SIGNIN the tests skip, so an unattended run does not wait on a sign-in. The recorded runs used
// conformance/enterprise-owner-browser.mjs (same checks, sign-in in the owner's own browser).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { environment, EVIDENCE } from '../lib/env.mjs';
import { Wire } from '../lib/wire.mjs';
import { verifyAccessToken } from '../lib/checks.mjs';
import { writeFileSync, mkdirSync } from 'node:fs';

const CB = 'http://localhost:3999/callback';
const VENDORS = [['Okta', /^Okta/], ['Microsoft Entra ID', /^Azure|^Entra|^Microsoft/]];
const env = await environment('env-c');
const conns = (await env.workos.sso.listConnections({ limit: 100 })).data;

for (const [vendor, typeRe] of VENDORS) {
  const conn = conns.find((c) => typeRe.test(c.type));
  test(`P1 P3 (${vendor}) connection_id sends the browser to ${vendor}; first sign-in creates a verified member, method SSO`,
    { skip: !conn ? `${vendor} connection not configured (stack/setup/add-saml-idp.mjs)`
      : !process.env.OWNER_SIGNIN && `needs the owner to sign in at ${vendor}: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json)`, timeout: 300_000 }, async () => {
      const wire = new Wire(); const e = await environment('env-c', { wire });
      const { url, codeVerifier } = await e.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: conn.id, redirectUri: CB, clientId: e.clientId });
      const browser = await chromium.launch({ channel: 'chrome', headless: false });
      const ctx = await browser.newContext(); const page = await ctx.newPage();
      const navs = []; let landed;
      ctx.on('request', (r) => { if (r.isNavigationRequest()) navs.push(new URL(r.url()).origin + new URL(r.url()).pathname); if (r.url().startsWith(CB)) landed = new URL(r.url()); });
      await page.goto(url);
      console.log(`Sign in at ${vendor} in the browser window that opened (5 minutes).`);
      for (let i = 0; i < 3000 && !landed; i++) await new Promise((r) => setTimeout(r, 100));
      await browser.close();
      assert.ok(navs.some((n) => !n.includes('localhost')), `reached ${vendor}`);
      assert.ok(landed?.searchParams.get('code'), `code issued: ${landed}`);
      const res = await e.workos.userManagement.authenticateWithCode({ clientId: e.clientId, code: landed.searchParams.get('code'), codeVerifier });
      assert.equal(res.authenticationMethod, 'SSO');
      assert.equal(res.user.emailVerified, true);
      assert.equal(res.organizationId, conn.organizationId);
      await verifyAccessToken(e, res.accessToken);
      mkdirSync(new URL('providers/', EVIDENCE), { recursive: true });
      writeFileSync(new URL(`providers/P1-P3-${vendor.split(' ')[0]}.json`, EVIDENCE), JSON.stringify({ navigations: navs, wire: wire.entries }, null, 2));
    });
}
