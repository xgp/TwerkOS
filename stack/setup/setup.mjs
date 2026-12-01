// Builds the local environments from scratch. Run: node stack/setup/setup.mjs
// Writes untracked local/stack.json with client IDs, API keys and fixture IDs.
import { writeFileSync, mkdirSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import { kc, idFromLocation, createUser, userId, KC } from './kc.mjs';

const PW = 'correct horse battery staple';
const ENVS = [
  { realm: 'env-a', host: 'env-a.localhost', clientId: 'client_01TWERK0SENVA0000000000AAA', appPort: 3000, harnessPort: 3002 },
  { realm: 'env-b', host: 'env-b.localhost', clientId: 'client_01TWERK0SENVB0000000000BBB', appPort: 3001, harnessPort: 3003 },
  // plain-HTTP environment for Okta / Entra sign-in in a browser without the local CA. Bound to plain
  // `localhost` because Entra accepts http reply URLs only for localhost (docs/decisions.md D-19)
  { realm: 'env-c', host: 'localhost', clientId: 'client_01TWERK0SENVC0000000000CCC', appPort: 3004, harnessPort: 3005, http: true },
  // env-d answers as api.workos.com itself, for an unchanged app that cannot be told another API host (the
  // custom-UI example: @workos-inc/node reads no host from the environment). Its traffic reaches the stack
  // through stack/workos-proxy.mjs (docs/decisions.md D-28).
  { realm: 'env-d', host: 'api.workos.com', clientId: 'client_01TWERK0SENVD0000000000DDD', appPort: 5176, customUi: true },
];
const HTTP_HOSTS = new Set(['localhost']);
const origin = (h) => h === 'api.workos.com' ? 'https://api.workos.com' : HTTP_HOSTS.has(h) ? `http://${h}:8090` : `https://${h}:8443`;
const out = { password: PW, envs: {} };
// Local-only environment settings: webhooks may post to plain http receivers on this machine and retry fast; DNS TXT
// lookups for domain verification go to the test resolver the conformance suite starts (docs/user-guide.md).
const LOCAL_SETTINGS = { 'webhooks.allow-http': 'true', 'webhooks.retry-seconds': '2,2,4', 'dns-resolver': 'dns://host.docker.internal:5354' };
// The WorkOS API of an environment, reached on Keycloak's direct port with the environment's host forwarded.
async function wos(env, key, method, path, body, { ok = [200, 201, 204] } = {}) {
  const u = new URL(origin(env.host));
  const r = await fetch(`${KC}/realms/${env.realm}/workos${path}`, { method,
    headers: { authorization: `Bearer ${key}`, 'x-forwarded-host': u.hostname, 'x-forwarded-proto': u.protocol.slice(0, -1), 'x-forwarded-port': u.port || (u.protocol === 'https:' ? '443' : '80'), ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined });
  if (!ok.includes(r.status)) throw new Error(`${method} ${path} -> ${r.status} ${(await r.text()).slice(0, 300)}`);
  return r.status === 204 ? null : r.json().catch(() => null);
}
// The roles the PoC had as a static table, now environment roles with permissions (NS-06)
const PERMISSIONS = { 'organization:read': 'Read the organization', 'organization:manage': 'Manage the organization', 'members:read': 'Read members', 'members:manage': 'Manage members', 'billing:manage': 'Manage billing' };
const ROLE_PERMISSIONS = { admin: Object.keys(PERMISSIONS), member: ['organization:read', 'members:read'] };

async function recreateRealm(realm, attrs = {}) {
  await kc('DELETE', `/admin/realms/${realm}`, undefined, { ok: [204, 404] });
  await kc('POST', '/admin/realms', {
    realm, enabled: true, loginWithEmailAllowed: true, registrationEmailAsUsername: true, registrationAllowed: true,
    verifyEmail: true, resetPasswordAllowed: true,
    passwordPolicy: 'length(10) and notEmail(undefined) and notUsername(undefined) and maxLength(72)',
    bruteForceProtected: true, failureFactor: 5, permanentLockout: false, waitIncrementSeconds: 60, maxFailureWaitSeconds: 900, quickLoginCheckMilliSeconds: 0,
    smtpServer: { host: 'mailpit', port: '1025', from: `noreply@${realm}.localhost`, fromDisplayName: realm },
    attributes: attrs,
  });
}

// ---------------------------------------------------------------- corporate IdP stand-in
console.log('corp IdP realm');
await recreateRealm('corp', { frontendUrl: origin('idp.localhost') });
await kc('PUT', '/admin/realms/corp', { verifyEmail: false, registrationAllowed: false, bruteForceProtected: false });
const corpUsers = {
  sam: { email: 'sam@globex.test', first: 'Sam', last: 'Globex' },
  dana: { email: 'dana@acme.test', first: 'Dana', last: 'Corp' },
  olly: { email: 'olly@outside.test', first: 'Olly', last: 'Outside' },
  ian: { email: 'ian@initech.test', first: 'Ian', last: 'Initech' },
  gina: { email: 'gina@globex.test', first: 'Gina', last: 'Globex' },
};
for (const u of Object.values(corpUsers)) await createUser('corp', { ...u, password: PW });

for (const env of ENVS) {
  console.log(`environment ${env.realm}`);
  const e = { realm: env.realm, host: env.host, origin: origin(env.host), port: env.http ? 8090 : env.customUi ? 443 : 8443, https: !env.http, clientId: env.clientId, issuer: `${origin(env.host)}/user_management/${env.clientId}` };
  out.envs[env.realm] = e;
  // env-a uses a 60-second access token (a WorkOS dashboard setting) so refresh behaviour can be observed in minutes
  await recreateRealm(env.realm, { frontendUrl: origin(env.host) });
  const W = `/admin/realms/${env.realm}/workos`;
  await kc('PUT', `${W}/environment`, { hostname: env.host, origin: origin(env.host) });
  await kc('PUT', `${W}/config`, { config: { ...LOCAL_SETTINGS, 'password-reset-url': `http://localhost:${env.appPort}/reset-password`,
    ...(env.realm === 'env-a' || env.customUi ? { 'access-token-seconds': '60' } : {}) } });
  await kc('POST', `${W}/applications`, env.customUi ? {
    client_id: env.clientId, name: `Custom UI example (${env.realm})`,
    redirect_uris: [`http://localhost:${env.appPort}/api/auth/callback`, `http://localhost:3999/callback`],
    logout_redirect_uris: [`http://localhost:${env.appPort}/`],
    initiate_login_uri: `http://localhost:${env.appPort}/api/auth/initiate`,
  } : {
    client_id: env.clientId, name: `Example app (${env.realm})`,
    redirect_uris: [`http://localhost:${env.appPort}/callback`, `http://localhost:${env.harnessPort}/callback`, `http://localhost:3999/callback`],
    logout_redirect_uris: [`http://localhost:${env.appPort}/`, `http://localhost:${env.harnessPort}/`],
    initiate_login_uri: `http://localhost:${env.harnessPort}/login`,
  });
  e.apiKey = (await kc('POST', `${W}/api-keys`, { name: 'default' })).value;

  // environment roles and permissions, through the WorkOS API itself; `member` exists from the environment call
  for (const [slug, name] of Object.entries(PERMISSIONS)) await wos(env, e.apiKey, 'POST', '/authorization/permissions', { slug, name });
  await wos(env, e.apiKey, 'POST', '/authorization/roles', { slug: 'admin', name: 'Admin', description: 'Organization administrator' });
  for (const [slug, permissions] of Object.entries(ROLE_PERMISSIONS)) await wos(env, e.apiKey, 'PUT', `/authorization/roles/${slug}/permissions`, { permissions });

  // organizations (Phase Two) with the two fixed roles
  const O = `/realms/${env.realm}/orgs`;
  const orgs = {};
  for (const [key, def] of Object.entries({
    acme: { name: 'Acme', domains: ['acme.test'] },
    umbrella: { name: 'Umbrella', domains: ['umbrella.test'] },
    globex: { name: 'Globex', domains: ['globex.test'], attributes: { 'workos.require_sso': ['true'] } },
    initech: { name: 'Initech', domains: ['initech.test'] },
  })) {
    const id = await idFromLocation('POST', O, { name: def.name, displayName: def.name, domains: def.domains, attributes: def.attributes ?? {} });
    for (const role of ['admin', 'member']) await kc('POST', `${O}/${id}/roles`, { name: role }, { ok: [201, 409] });
    for (const d of def.domains) await kc('PUT', `${W}/organizations/${id}/domains/${d}/verified`);
    orgs[key] = id;
  }
  e.orgs = orgs;
  const member = async (orgKey, uid, role) => {
    await kc('PUT', `${O}/${orgs[orgKey]}/members/${uid}`, undefined, { ok: [201, 204, 409] });
    await kc('PUT', `${O}/${orgs[orgKey]}/roles/${role}/users/${uid}`, undefined, { ok: [201, 204] });
  };

  // users
  const users = {};
  users.dana = await createUser(env.realm, { email: 'dana@acme.test', password: PW, first: 'Dana', last: 'Acme' });
  await member('acme', users.dana, 'admin');
  await member('umbrella', users.dana, 'member');
  await member('globex', users.dana, 'member');
  users.solo = await createUser(env.realm, { email: 'solo@umbrella.test', password: PW, first: 'Solo', last: 'Umbrella' });
  await member('umbrella', users.solo, 'admin');
  users.nobody = await createUser(env.realm, { email: 'nobody@example.test', password: PW, first: 'No', last: 'Org' });
  e.users = users;

  // identity providers: generic OIDC (Globex) and generic SAML (Initech) against the corp realm
  const I = `/admin/realms/${env.realm}/identity-provider/instances`;
  const brokerBase = `${origin(env.host)}/realms/${env.realm}/broker`;
  // corp-side clients
  const oidcClientId = `${env.realm}-globex-oidc`;
  await kc('POST', '/admin/realms/corp/clients', {
    clientId: oidcClientId, protocol: 'openid-connect', publicClient: false, secret: `${env.realm}-corp-secret`, standardFlowEnabled: true,
    redirectUris: [`${brokerBase}/globex-oidc/endpoint`], attributes: { 'pkce.code.challenge.method': 'S256' } });
  await kc('POST', I, {
    alias: 'globex-oidc', displayName: 'Globex SSO', providerId: 'oidc', enabled: true, trustEmail: true, storeToken: false,
    firstBrokerLoginFlowAlias: 'first broker login',
    config: {
      authorizationUrl: `${origin('idp.localhost')}/realms/corp/protocol/openid-connect/auth`,
      tokenUrl: `${KC.includes('127.0.0.1') ? 'http://keycloak:8080' : KC}/realms/corp/protocol/openid-connect/token`,
      userInfoUrl: 'http://keycloak:8080/realms/corp/protocol/openid-connect/userinfo',
      jwksUrl: 'http://keycloak:8080/realms/corp/protocol/openid-connect/certs', useJwksUrl: 'true', validateSignature: 'true',
      issuer: `${origin('idp.localhost')}/realms/corp`, clientId: oidcClientId, clientSecret: `${env.realm}-corp-secret`,
      clientAuthMethod: 'client_secret_post', syncMode: 'IMPORT', defaultScope: 'openid email profile', pkceEnabled: 'true', pkceMethod: 'S256',
      'home.idp.discovery.org': orgs.globex, 'home.idp.discovery.domains': 'globex.test', 'workos.connection_type': 'GenericOIDC',
    } });
  // SAML: import the corp realm's IdP descriptor
  const samlClientId = `${origin(env.host)}/realms/${env.realm}`;
  await kc('POST', '/admin/realms/corp/clients', {
    clientId: samlClientId, protocol: 'saml', enabled: true, frontchannelLogout: true,
    redirectUris: [`${brokerBase}/initech-saml/endpoint`],
    attributes: { 'saml_assertion_consumer_url_post': `${brokerBase}/initech-saml/endpoint`, 'saml.server.signature': 'true', 'saml.client.signature': 'false',
      'saml.assertion.signature': 'true', 'saml_name_id_format': 'email', 'saml.force.name.id.format': 'true' },
    protocolMappers: [
      { name: 'email', protocol: 'saml', protocolMapper: 'saml-user-property-mapper', config: { 'user.attribute': 'email', 'attribute.name': 'email', 'attribute.nameformat': 'Basic' } },
      { name: 'firstName', protocol: 'saml', protocolMapper: 'saml-user-property-mapper', config: { 'user.attribute': 'firstName', 'attribute.name': 'firstName', 'attribute.nameformat': 'Basic' } },
      { name: 'lastName', protocol: 'saml', protocolMapper: 'saml-user-property-mapper', config: { 'user.attribute': 'lastName', 'attribute.name': 'lastName', 'attribute.nameformat': 'Basic' } },
    ] });
  const imported = await kc('POST', `/admin/realms/${env.realm}/identity-provider/import-config`, { providerId: 'saml', fromUrl: 'http://keycloak:8080/realms/corp/protocol/saml/descriptor' });
  await kc('POST', I, {
    alias: 'initech-saml', displayName: 'Initech SSO', providerId: 'saml', enabled: true, trustEmail: true,
    firstBrokerLoginFlowAlias: 'first broker login',
    config: { ...imported, entityId: samlClientId, nameIDPolicyFormat: 'urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress', principalType: 'SUBJECT',
      syncMode: 'IMPORT', postBindingResponse: 'true', postBindingAuthnRequest: 'true', validateSignature: 'true', wantAssertionsSigned: 'true',
      'home.idp.discovery.org': orgs.initech, 'home.idp.discovery.domains': 'initech.test', 'workos.connection_type': 'GenericSAML' } });
  for (const [attr, name] of [['email', 'email'], ['firstName', 'firstName'], ['lastName', 'lastName']])
    await kc('POST', `${I}/initech-saml/mappers`, { name, identityProviderAlias: 'initech-saml', identityProviderMapper: 'saml-user-attribute-idp-mapper', config: { syncMode: 'INHERIT', 'attribute.name': attr, 'user.attribute': attr } });

  // Dana's corp identity is linked to her account by hand (she uses it to enter SSO-only Globex)
  const corpDana = await userId('corp', 'dana@acme.test');
  await kc('POST', `/admin/realms/${env.realm}/users/${users.dana}/federated-identity/globex-oidc`, { identityProvider: 'globex-oidc', userId: corpDana, userName: 'dana@acme.test' });

  // The sign-in flow 'workos browser' (email step with Phase Two home-IdP discovery, then a password, a
  // passkey or an emailed code, the conditional OTP step and the policy checks) is made by the
  // extension when the environment is bound (admin UI UI-D7). The code below builds the same flow
  // for an extension that does not make it yet.
  const flowsNow = await kc('GET', `/admin/realms/${env.realm}/authentication/flows`);
  if (!flowsNow.some((f) => f.alias === 'workos browser')) {
    // Browser flow with Phase Two home-IdP discovery: an email in an SSO organization's verified domain goes to its IdP
    await kc('POST', `/admin/realms/${env.realm}/authentication/flows/browser/copy`, { newName: 'workos browser' });
    const F = `/admin/realms/${env.realm}/authentication/flows`;
    let execs = await kc('GET', `${F}/workos%20browser/executions`);
    const forms = execs.find((x) => x.displayName === 'workos browser forms');
    const formsAlias = encodeURIComponent('workos browser forms');
    for (const x of await kc('GET', `${F}/${formsAlias}/executions`)) if (x.level === 0 && x.providerId === 'auth-username-password-form') await kc('DELETE', `/admin/realms/${env.realm}/authentication/executions/${x.id}`);
    await kc('POST', `${F}/${formsAlias}/executions/execution`, { provider: 'ext-auth-home-idp-discovery' });
    await kc('POST', `${F}/${formsAlias}/executions/execution`, { provider: 'auth-password-form' });
    execs = await kc('GET', `${F}/${formsAlias}/executions`);
    // order: home-idp-discovery, password, then the conditional OTP subflow
    for (const p of ['auth-password-form', 'ext-auth-home-idp-discovery']) {
      let list = await kc('GET', `${F}/${formsAlias}/executions`);
      let x = list.find((y) => y.providerId === p && y.level === 0);
      while (list.filter((y) => y.level === 0).indexOf(x) > 0) {
        await kc('POST', `/admin/realms/${env.realm}/authentication/executions/${x.id}/raise-priority`);
        list = await kc('GET', `${F}/${formsAlias}/executions`); x = list.find((y) => y.providerId === p && y.level === 0);
      }
    }
    for (const x of await kc('GET', `${F}/${formsAlias}/executions`)) {
      if (x.level === 0 && (x.providerId === 'ext-auth-home-idp-discovery' || x.providerId === 'auth-password-form')) {
        await kc('PUT', `${F}/${formsAlias}/executions`, { ...x, requirement: 'REQUIRED' });
        if (x.providerId === 'ext-auth-home-idp-discovery')
          await kc('POST', `/admin/realms/${env.realm}/authentication/executions/${x.id}/config`, { alias: `${env.realm}-home-idp`, config: { forwardToLinkedIdp: 'false', bypassLoginPage: 'true', userAttribute: 'email', forwardUnlinkedUsers: 'true' } });
      }
    }
    // First factor (NS-15): after the email step, a password, a passkey or a code sent by email (hosted Magic Auth).
    // Keycloak shows the first one the user can use and offers the others under "Try another way".
    for (const x of await kc('GET', `${F}/${formsAlias}/executions`)) if (x.level === 0 && x.providerId === 'auth-password-form') await kc('DELETE', `/admin/realms/${env.realm}/authentication/executions/${x.id}`);
    await kc('POST', `${F}/${formsAlias}/executions/flow`, { alias: 'workos first factor', type: 'basic-flow', description: 'Password, passkey or emailed code', provider: 'registration-page-form' });
    const ffAlias = encodeURIComponent('workos first factor');
    for (const provider of ['auth-password-form', 'webauthn-authenticator-passwordless', 'ext-email-otp']) await kc('POST', `${F}/${ffAlias}/executions/execution`, { provider });
    for (const x of await kc('GET', `${F}/${ffAlias}/executions`)) await kc('PUT', `${F}/${ffAlias}/executions`, { ...x, requirement: 'ALTERNATIVE' });
    {
      let list = await kc('GET', `${F}/${formsAlias}/executions`);
      let x = list.find((y) => y.displayName === 'workos first factor');
      await kc('PUT', `${F}/${formsAlias}/executions`, { ...x, requirement: 'REQUIRED' });
      while (list.filter((y) => y.level === 0).indexOf(x) > 1) { // directly after the email step, before the conditional second factor
        await kc('POST', `/admin/realms/${env.realm}/authentication/executions/${x.id}/raise-priority`);
        list = await kc('GET', `${F}/${formsAlias}/executions`); x = list.find((y) => y.displayName === 'workos first factor');
      }
    }
  }
  await kc('PUT', `/admin/realms/${env.realm}`, { browserFlow: 'workos browser' });
}

// Google social provider placeholder in env-a (credentials come from the owner; see docs/needs-owner.md)
const google = process.env.GOOGLE_CLIENT_ID ? { clientId: process.env.GOOGLE_CLIENT_ID, clientSecret: process.env.GOOGLE_CLIENT_SECRET } : { clientId: 'PLACEHOLDER-google-client-id', clientSecret: 'PLACEHOLDER' };
for (const realm of ['env-a', 'env-d'])
  await kc('POST', `/admin/realms/${realm}/identity-provider/instances`, { alias: 'google', providerId: 'google', enabled: true, trustEmail: true, firstBrokerLoginFlowAlias: 'first broker login', config: { ...google, defaultScope: 'openid email profile', syncMode: 'IMPORT' } });
out.googleConfigured = !!process.env.GOOGLE_CLIENT_ID;
// Microsoft, GitHub and Apple placeholders in env-b, for the routing checks (real clients go on env-c: local/vendor-idps.sh, docs/needs-owner.md).
// env-a keeps Google alone, as the proof of concept's hosted-page checks expect.
// Keycloak has no Apple provider of its own: Apple is OpenID Connect, marked as a social provider with workos.connection_type.
for (const realm of ['env-b']) {
  const I = `/admin/realms/${realm}/identity-provider/instances`;
  await kc('POST', I, { alias: 'microsoft', providerId: 'microsoft', enabled: true, trustEmail: true, firstBrokerLoginFlowAlias: 'first broker login', config: { clientId: 'PLACEHOLDER-microsoft-client-id', clientSecret: 'PLACEHOLDER', syncMode: 'IMPORT' } });
  await kc('POST', I, { alias: 'github', providerId: 'github', enabled: true, trustEmail: true, firstBrokerLoginFlowAlias: 'first broker login', config: { clientId: 'PLACEHOLDER-github-client-id', clientSecret: 'PLACEHOLDER', syncMode: 'IMPORT' } });
  await kc('POST', I, { alias: 'apple', displayName: 'Apple', providerId: 'oidc', enabled: true, trustEmail: true, firstBrokerLoginFlowAlias: 'first broker login',
    config: { authorizationUrl: 'https://appleid.apple.com/auth/authorize', tokenUrl: 'https://appleid.apple.com/auth/token', jwksUrl: 'https://appleid.apple.com/auth/keys', useJwksUrl: 'true', validateSignature: 'true',
      issuer: 'https://appleid.apple.com', clientId: 'PLACEHOLDER-apple-services-id', clientSecret: 'PLACEHOLDER', clientAuthMethod: 'client_secret_post', defaultScope: 'openid email name', syncMode: 'IMPORT', 'workos.connection_type': 'AppleOAuth' } });
}

// Team members of the admin UI (docs/admin-ui): master-realm users holding the team roles that binding
// the environments created (dashboard-*). The password is random per setup and kept in local/ only.
const teamPassword = randomBytes(18).toString('base64url');
// the team's name in the admin UI is the master realm's display name (dashboard spec §15)
// team invitations are Keycloak execute-actions emails from the master realm (admin UI step 10)
await kc('PUT', '/admin/realms/master', {
  displayName: 'TwerkOS (local)',
  smtpServer: { host: 'mailpit', port: '1025', from: 'team@kc.localhost', fromDisplayName: 'TwerkOS' },
});
out.team = { password: teamPassword, url: 'https://kc.localhost:8443/realms/master/twerkos/', members: {} };
for (const [email, role] of [['admin@team.test', 'dashboard-admin'], ['viewer@team.test', 'dashboard-support-viewer']]) {
  const old = await userId('master', email);
  if (old) await kc('DELETE', `/admin/realms/master/users/${old}`);
  const id = await createUser('master', { email, password: teamPassword, first: role === 'dashboard-admin' ? 'Ada' : 'Vic', last: role === 'dashboard-admin' ? 'Admin' : 'Viewer' });
  await kc('POST', `/admin/realms/master/users/${id}/role-mappings/realm`, [await kc('GET', `/admin/realms/master/roles/${role}`)]);
  out.team.members[role] = email;
}

mkdirSync(new URL('../../local/', import.meta.url), { recursive: true });
writeFileSync(new URL('../../local/stack.json', import.meta.url), JSON.stringify(out, null, 2));
console.log('wrote local/stack.json');
