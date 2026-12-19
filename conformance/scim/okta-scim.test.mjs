// Okta's SCIM 2.0 test files (developer.okta.com/standards/SCIM/SCIMFiles/), ported to node:test
// (Directory Sync plan §10.3, P6.3). Okta publishes them as Runscope exports for an ISV to run
// against its SCIM server before listing an integration; here the server is a TwerkOS directory.
//
// - "Okta SCIM 2.0 SPEC Test" (OS1): its twelve requests, headers and assertions as Okta wrote them,
//   against a new generic directory. Okta's file expects the app to hold a user before it starts
//   (its first step reads `Resources[0]`), so one is provisioned first.
// - "Okta SCIM 2.0 CRUD Test" (OS2): its steps call Okta's own API (create a user in Okta, assign it
//   to the app, change its first name, deactivate, reactivate, unassign) and read the result back
//   from the SCIM server. With no Okta tenant here, each Okta step is replaced by the SCIM requests
//   Okta sends for it (`.dev/captures/dsync/okta-to-workos.json` and Okta's SCIM 2.0 guide: a
//   `userName eq` lookup then `POST` on assignment, `GET` then a full `PUT` on a profile change, a
//   pathless `PATCH` of `active` on deactivation, reactivation and unassignment), with Okta's
//   `User-Agent` and an Okta user ID as `externalId`, against a new Okta directory. Okta's read-back
//   steps and assertions are kept as written. The pauses are dropped: they wait for Okta's own
//   provisioning.
//
// Where WorkOS's answer goes beyond Okta's assertion (the case of `userName eq`, the error bodies),
// the extra assertion is WorkOS's, from a run of this file against WorkOS's test directories:
//
//   node --env-file=../local/conformance.env --test scim/okta-scim.test.mjs       # the stack (env-a), from conformance/
//   node --env-file=../local/okta-scim-workos.env --test scim/okta-scim.test.mjs  # WorkOS (OKTA_SCIM_TARGET=workos)
//
// The stack target makes two organizations of env-a and a directory for each through the dashboard
// API, and deletes the directories at the end. The WorkOS target needs WORKOS_API_KEY (.env) and
// local/workos-scim-test.{dir,token} and local/workos-scim-okta.{dir,token}, and skips without
// them; it deletes the users it made and writes the answers, trimmed and without ids or secrets, to
// .dev/captures/dsync/workos-okta-scim-files.json.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createHash } from 'node:crypto';

const ROOT = new URL('../../', import.meta.url);
const WORKOS = process.env.OKTA_SCIM_TARGET === 'workos';
const local = (f) => new URL(`local/${f}`, ROOT);
const LIST = 'urn:ietf:params:scim:api:messages:2.0:ListResponse';
const ERROR = 'urn:ietf:params:scim:api:messages:2.0:Error';
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const PATCH_OP = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
/** The SPEC file's headers on its reads; its creates send only Content-Type, Authorization and Accept. */
const SPEC_HEADERS = { 'accept-charset': 'utf-8', 'content-type': 'application/scim+json; charset=utf-8', accept: 'application/scim+json', 'user-agent': 'OKTA SCIM Integration' };
const SPEC_CREATE_HEADERS = { 'content-type': 'application/json', accept: 'application/scim+json; charset=utf-8' };
/** What Okta's SCIM client sends (okta-to-workos.json). */
const OKTA_HEADERS = { 'content-type': 'application/scim+json; charset=utf-8', accept: 'application/scim+json', 'user-agent': 'Okta SCIM Client 1.0.0' };
/** An Okta user ID (`00u` and 17 letters or digits): an Okta directory takes no other externalId (D-113). */
const oktaId = (s) => '00u' + createHash('sha256').update(s).digest('hex').slice(0, 17);
const T = `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 5)}`;

/** A value at a Runscope property path such as `Resources[0].name.familyName`. */
const prop = (o, path) => path.split('.').flatMap((p) => p.split(/\[(\d+)\]/).filter(Boolean)).reduce((x, k) => (x == null ? undefined : x[k]), o);
/** Runscope's `not_empty`: present and not an empty string, array or object (`false` counts as a value). */
function notEmpty(body, path) {
  const v = prop(body, path);
  assert.ok(v !== undefined && v !== null && v !== '' && !(Array.isArray(v) && v.length === 0) && !(typeof v === 'object' && !Array.isArray(v) && Object.keys(v).length === 0),
    `${path} is empty in ${JSON.stringify(body)}`);
}
/** Runscope's `equal`: the value's text equals the expected text. */
const equal = (body, path, expected) => assert.equal(String(prop(body, path)), String(expected), `${path} in ${JSON.stringify(body)}`);
/** Runscope's `has_value` and `contains` on an array. */
const hasValue = (body, path, value) => assert.ok(Array.isArray(prop(body, path)) && prop(body, path).includes(value), `${path} has ${value} in ${JSON.stringify(body)}`);
const isNumber = (body, path) => assert.equal(typeof prop(body, path), 'number', `${path} is a number in ${JSON.stringify(body)}`);

// ---- the targets: a SCIM base URL and bearer token per directory ----

const targets = {}; // spec, crud: { base, token, secrets[], cleanup() }
const made = { spec: [], crud: [] }; // SCIM user ids to delete on WorkOS
const record = []; // WorkOS's answers, for the capture
let skip = false;

async function stackTargets() {
  const { kc } = await import('../../stack/setup/kc.mjs');
  const env = JSON.parse(fs.readFileSync(local('stack.json'))).envs['env-a'];
  const dashboard = `/admin/realms/${env.realm}/workos/dashboard`;
  const api = async (method, path, body) => {
    const r = await fetch(env.origin + path, { method, headers: { authorization: `Bearer ${env.apiKey}`, 'content-type': 'application/json' }, body: JSON.stringify(body) });
    if (!r.ok) throw new Error(`${method} ${path} -> ${r.status} ${await r.text()}`);
    return r.json();
  };
  for (const [k, type] of [['spec', 'generic scim v2.0'], ['crud', 'okta scim v2.0']]) {
    const org = await api('POST', '/organizations', { name: `Okta SCIM ${k} ${T}` });
    const d = await kc('POST', `${dashboard}/organizations/${org.id}/directory`, { name: `Okta SCIM ${k} ${T}`, type });
    const token = (await kc('POST', `${dashboard}/directories/${d.id}/tokens`)).value;
    targets[k] = { base: `${env.origin}/scim/v2.0/${d.external_key}`, token, secrets: [token],
      cleanup: () => kc('DELETE', `${dashboard}/directories/${d.id}`, { confirm: 'DELETE DIRECTORY' }) };
  }
}

function workosTargets() {
  const files = ['test', 'okta'].flatMap((x) => [`workos-scim-${x}.dir`, `workos-scim-${x}.token`]);
  const envFile = new URL('.env', ROOT);
  const hasKey = process.env.WORKOS_API_KEY || (fs.existsSync(envFile) && /^\s*WORKOS_API_KEY\s*=\s*\S/m.test(fs.readFileSync(envFile, 'utf8')));
  if (!hasKey || files.some((f) => !fs.existsSync(local(f)))) return false;
  for (const [k, x] of [['spec', 'test'], ['crud', 'okta']]) {
    const base = fs.readFileSync(local(`workos-scim-${x}.dir`), 'utf8').trim().split(/\s+/)[1].replace(/\/+$/, '');
    const token = fs.readFileSync(local(`workos-scim-${x}.token`), 'utf8').trim();
    targets[k] = { base, token, secrets: [token, base.split('/').pop()], cleanup: async () => {} };
  }
  return true;
}

before(async () => {
  if (WORKOS) skip = !workosTargets();
  else await stackTargets();
});
after(async () => {
  for (const k of ['spec', 'crud']) {
    if (!targets[k]) continue;
    if (WORKOS) for (const id of made[k]) await scim(k, 'DELETE', `Users/${id}`, undefined, OKTA_HEADERS, null);
    await targets[k].cleanup();
  }
  if (WORKOS && record.length) {
    const ids = new Map();
    let text = JSON.stringify({ captured_at: new Date().toISOString().slice(0, 10),
      source: 'conformance/scim/okta-scim.test.mjs with OKTA_SCIM_TARGET=workos: Okta\'s SCIM 2.0 SPEC and CRUD files against WorkOS\'s generic and Okta test directories',
      requests: record }, null, 2);
    for (const k of ['spec', 'crud']) for (const s of targets[k].secrets) text = text.split(s).join('<redacted>');
    text = text.replace(/(scim_user|scim_group|directory_user|directory_group|directory|organization)_[0-9A-Z]{26}/g, (m, p) => {
      if (!ids.has(m)) ids.set(m, `${p}_<${ids.size + 1}>`);
      return ids.get(m);
    });
    fs.writeFileSync(new URL('.dev/captures/dsync/workos-okta-scim-files.json', ROOT), text + '\n');
  }
});

/**
 * One request to a directory's SCIM URL. `auth` is the Authorization header as Okta's file sends
 * it (`Bearer <token>` by default; the SPEC file's 401 step sends `non-token`). Returns { status,
 * body, ms }; the token never reaches a message or the capture.
 */
async function scim(k, method, path, body, headers, step, auth) {
  const t = targets[k];
  const started = Date.now();
  const res = await fetch(`${t.base}/${path}`, { method, headers: { ...headers, authorization: auth ?? `Bearer ${t.token}` },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const ms = Date.now() - started;
  const text = await res.text();
  let parsed = text; try { parsed = JSON.parse(text); } catch { /* not JSON */ }
  if (step) record.push({ file: k === 'spec' ? 'SPEC' : 'CRUD', step, method, path, status: res.status, ...(body !== undefined ? { request: body } : {}), response: parsed });
  return { status: res.status, body: parsed, ms };
}
const q = (filter) => `Users?filter=${encodeURIComponent(filter)}`;

test('OS1 Okta SCIM 2.0 SPEC Test: the twelve requests and assertions of Okta\'s file, on a generic directory', async (t) => {
  if (skip) return t.skip('no WorkOS key or test directories (local/workos-scim-*)');
  const spec = (method, path, body, headers, step, auth) => scim('spec', method, path, body, headers ?? SPEC_HEADERS, step, auth);
  // Runscope's initial variables, as Okta's setup guide names them
  const randomGivenName = `Okta${T}`, randomFamilyName = 'Specuser';
  const randomUsername = `okta-spec-${T}@example.test`, randomEmail = `okta-spec-${T}-mail@example.test`;
  const randomUsernameCaps = randomUsername.toUpperCase();
  const InvalidUserEmail = `okta-spec-invalid-${T}@example.test`;
  const UserIdThatDoesNotExist = `010101001010101010${T}`;

  // the user Okta's file expects the app to hold before it starts
  const seedEmail = `okta-spec-seed-${T}@example.test`;
  const seed = await spec('POST', 'Users', { schemas: [USER], userName: seedEmail, name: { givenName: 'Seed', familyName: 'Specuser' },
    emails: [{ primary: true, value: seedEmail, type: 'work' }], displayName: 'Seed Specuser', active: true }, SPEC_CREATE_HEADERS, 'seed: a user in the app');
  assert.equal(seed.status, 201, JSON.stringify(seed.body));
  made.spec.push(seed.body.id);

  // Required Test: Test Users endpoint
  let r = await spec('GET', 'Users?count=1&startIndex=1', undefined, undefined, 'Required Test: Test Users endpoint');
  assert.equal(r.status, 200);
  notEmpty(r.body, 'Resources');
  hasValue(r.body, 'schemas', LIST);
  for (const p of ['itemsPerPage', 'startIndex', 'totalResults']) isNumber(r.body, p);
  for (const p of ['Resources[0].id', 'Resources[0].name.familyName', 'Resources[0].name.givenName', 'Resources[0].userName', 'Resources[0].active', 'Resources[0].emails[0].value']) notEmpty(r.body, p);
  const ISVUserid = prop(r.body, 'Resources[0].id');

  // Required Test: Get Users/{{id}}
  r = await spec('GET', `Users/${ISVUserid}`, undefined, undefined, 'Required Test: Get Users/{{id}}');
  assert.equal(r.status, 200);
  for (const p of ['id', 'name.familyName', 'name.givenName', 'userName', 'active', 'emails[0].value']) notEmpty(r.body, p);
  equal(r.body, 'id', ISVUserid);

  // Required Test: Test invalid User by username
  r = await spec('GET', q(`userName eq "${InvalidUserEmail}"`), undefined, undefined, 'Required Test: Test invalid User by username');
  assert.equal(r.status, 200);
  hasValue(r.body, 'schemas', LIST);
  equal(r.body, 'totalResults', 0);

  // Required Test: Test invalid User by ID
  r = await spec('GET', `Users/${UserIdThatDoesNotExist}`, undefined, undefined, 'Required Test: Test invalid User by ID');
  assert.equal(r.status, 404);
  notEmpty(r.body, 'detail');
  hasValue(r.body, 'schemas', ERROR);

  // Required Test: Make sure random user doesn't exist
  r = await spec('GET', q(`userName eq "${randomEmail}"`), undefined, undefined, 'Required Test: Make sure random user doesn\'t exist');
  assert.equal(r.status, 200);
  equal(r.body, 'totalResults', 0);
  hasValue(r.body, 'schemas', LIST);

  // Required Test: Create Okta user with realistic values
  r = await spec('POST', 'Users', { schemas: [USER], userName: randomUsername, name: { givenName: randomGivenName, familyName: randomFamilyName },
    emails: [{ primary: true, value: randomEmail, type: 'work' }], displayName: `${randomGivenName} ${randomFamilyName}`, active: true },
  SPEC_CREATE_HEADERS, 'Required Test: Create Okta user with realistic values');
  assert.equal(r.status, 201, JSON.stringify(r.body));
  made.spec.push(r.body.id);
  equal(r.body, 'active', true);
  notEmpty(r.body, 'id');
  equal(r.body, 'name.familyName', randomFamilyName);
  equal(r.body, 'name.givenName', randomGivenName);
  hasValue(r.body, 'schemas', USER);
  equal(r.body, 'userName', randomUsername);
  const idUserOne = r.body.id;
  assert.equal(prop(r.body, 'emails[0].value'), randomEmail, 'the file keeps emails[0].value as randomUserEmail');

  // Required Test: Verify that user was created
  r = await spec('GET', `Users/${idUserOne}`, undefined, undefined, 'Required Test: Verify that user was created');
  assert.equal(r.status, 200);
  equal(r.body, 'userName', randomUsername);
  equal(r.body, 'name.familyName', randomFamilyName);
  equal(r.body, 'name.givenName', randomGivenName);

  // Required Test: Expect failure when recreating user with same values
  r = await spec('POST', 'Users', { schemas: [USER], userName: randomUsername, name: { givenName: randomGivenName, familyName: randomFamilyName },
    emails: [{ primary: true, value: randomUsername, type: 'work' }], displayName: `${randomGivenName} ${randomFamilyName}`, active: true },
  SPEC_CREATE_HEADERS, 'Required Test: Expect failure when recreating user with same values');
  if (r.status === 201) made.spec.push(r.body.id);
  assert.equal(r.status, 409, JSON.stringify(r.body));

  // Required Test: Username Case Sensitivity Check (Okta asserts only the 200; WorkOS finds the user)
  r = await spec('GET', q(`userName eq "${randomUsernameCaps}"`), undefined, undefined, 'Required Test: Username Case Sensitivity Check');
  assert.equal(r.status, 200);
  assert.equal(r.body.totalResults, 1, `WorkOS matches userName case-insensitively: ${JSON.stringify(r.body)}`);
  assert.equal(prop(r.body, 'Resources[0].id'), idUserOne);

  // Optional Test: Verify Groups endpoint (its script: totalResults 0, or Resources an array)
  r = await spec('GET', 'Groups', undefined, undefined, 'Optional Test: Verify Groups endpoint');
  assert.equal(r.status, 200);
  assert.ok(r.ms < 600, `answered in ${r.ms} ms, Okta's limit is 600`);
  assert.ok(r.body.totalResults === 0 || Array.isArray(r.body.Resources), JSON.stringify(r.body));

  // Required Test: Check status 401
  r = await spec('GET', q(`userName eq "${randomUsernameCaps}"`), undefined, undefined, 'Required Test: Check status 401', 'non-token');
  assert.equal(r.status, 401);
  notEmpty(r.body, 'detail');
  equal(r.body, 'status', 401);
  hasValue(r.body, 'schemas', ERROR);

  // Required Test: Check status 404
  r = await spec('GET', 'Users/00919288221112222', undefined, undefined, 'Required Test: Check status 404');
  assert.equal(r.status, 404);
  notEmpty(r.body, 'detail');
  equal(r.body, 'status', 404);
  hasValue(r.body, 'schemas', ERROR);
});

test('OS2 Okta SCIM 2.0 CRUD Test: assign, update, deactivate, reactivate and unassign as Okta\'s client sends them, read back as Okta\'s file reads them, on an Okta directory', async (t) => {
  if (skip) return t.skip('no WorkOS key or test directories (local/workos-scim-*)');
  const okta = (method, path, body, step) => scim('crud', method, path, body, OKTA_HEADERS, step);
  /** Okta's file reads back with only Authorization and Accept. */
  const read = (path, step) => scim('crud', 'GET', path, undefined, { accept: 'application/scim+json' }, step);
  const email = `okta-crud-${T}@example.test`;
  const first = `Okta${T}`, last = 'Cruduser', firstUpdate = `Okta${T}Updated`;
  const externalId = oktaId(email);
  const user = (givenName, extra = {}) => ({ schemas: [USER], userName: email, name: { givenName, familyName: last },
    emails: [{ primary: true, value: email, type: 'work' }], displayName: `${givenName} ${last}`, locale: 'en-US', externalId, groups: [], active: true, ...extra });
  const pathless = (active) => ({ schemas: [PATCH_OP], Operations: [{ op: 'replace', value: { active } }] });

  // "Assign user to SCIM App": Okta looks the user up by userName, then creates it
  let r = await okta('GET', `${q(`userName eq "${email}"`)}&startIndex=1&count=100`, undefined, 'assign: Okta\'s lookup by userName');
  assert.equal(r.status, 200);
  assert.equal(r.body.totalResults, 0);
  r = await okta('POST', 'Users', user(first), 'assign: Okta\'s create');
  assert.equal(r.status, 201, JSON.stringify(r.body));
  made.crud.push(r.body.id);

  // Verify if user is created in SCIM App
  r = await read(q(`userName eq "${email}"`), 'Verify if user is created in SCIM App');
  assert.equal(r.status, 200);
  equal(r.body, 'Resources[0].userName', email);
  equal(r.body, 'Resources[0].emails[0].value', email);
  equal(r.body, 'Resources[0].name.familyName', last);
  equal(r.body, 'Resources[0].name.givenName', first);
  const scimId = prop(r.body, 'Resources[0].id');

  // "Update user firstname": Okta reads the user, then sends it whole with the change
  r = await okta('GET', `Users/${scimId}`, undefined, 'update: Okta\'s read');
  assert.equal(r.status, 200);
  r = await okta('PUT', `Users/${scimId}`, { ...r.body, ...user(firstUpdate), id: scimId }, 'update: Okta\'s PUT');
  assert.equal(r.status, 200, JSON.stringify(r.body));

  // Verify firstname update in SCIM App
  r = await read(`Users/${scimId}`, 'Verify firstname update in SCIM App');
  assert.equal(r.status, 200);
  equal(r.body, 'name.givenName', firstUpdate);

  // "Deactivate user in Okta"
  r = await okta('PATCH', `Users/${scimId}`, pathless(false), 'deactivate: Okta\'s PATCH');
  assert.equal(r.status, 200, JSON.stringify(r.body));

  // Verify if user is deactivated in SCIM App. Okta's file expects 200 with `active: false`; an Okta
  // directory on WorkOS removes a deactivated user from SCIM instead, as a DELETE would (D-114:
  // 404, and the filters no longer find it), so WorkOS fails this step of Okta's file and TwerkOS
  // answers as WorkOS does.
  r = await read(`Users/${scimId}`, 'Verify if user is deactivated in SCIM App');
  assert.equal(r.status, 404, `WorkOS's Okta directory forgets a deactivated user: ${JSON.stringify(r.body)}`);
  hasValue(r.body, 'schemas', ERROR);
  r = await read(q(`userName eq "${email}"`), 'deactivated: the userName filter');
  equal(r.body, 'totalResults', 0);

  // "Reactivate user in okta": Okta's PATCH to the id it holds finds nothing on WorkOS
  r = await okta('PATCH', `Users/${scimId}`, pathless(true), 'reactivate: Okta\'s PATCH');
  assert.equal(r.status, 404, JSON.stringify(r.body));
  // "Assign user to SCIM App" again: Okta's lookup by userName finds nothing, so it creates the user
  r = await okta('GET', `${q(`userName eq "${email}"`)}&startIndex=1&count=100`, undefined, 'assign again: Okta\'s lookup by userName');
  assert.equal(r.status, 200);
  equal(r.body, 'totalResults', 0);
  r = await okta('POST', 'Users', user(firstUpdate), 'assign again: Okta\'s create');
  assert.equal(r.status, 201, JSON.stringify(r.body));
  made.crud.push(r.body.id);
  assert.notEqual(r.body.id, scimId, 'a new SCIM user');
  const again = r.body.id;

  // Verify if user is reactivated in SCIM App (the new SCIM user)
  r = await read(`Users/${again}`, 'Verify if user is reactivated in SCIM App');
  assert.equal(r.status, 200);
  equal(r.body, 'active', true);
  equal(r.body, 'name.givenName', firstUpdate);

  // "Removes an assignment for a user in Okta"
  r = await okta('PATCH', `Users/${again}`, pathless(false), 'unassign: Okta\'s PATCH');
  assert.equal(r.status, 200, JSON.stringify(r.body));
  equal(r.body, 'active', false);

  // Verify if user is deactivated in SCIM App: on WorkOS, as after the first deactivation, gone
  r = await read(`Users/${again}`, 'Verify if user is deactivated in SCIM App (after unassignment)');
  assert.equal(r.status, 404, JSON.stringify(r.body));
});
