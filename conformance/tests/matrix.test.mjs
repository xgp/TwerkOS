// K1, K2: which SDK versions this run actually went through (docs/next-scope-criteria.md §7).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { ROOT, SDK_SET, SDK_VERSION, environment } from '../lib/env.mjs';
import { APP_DIRS } from '../lib/apps.mjs';
import { suite } from '../lib/suite.mjs';

const S = suite('matrix');
const EXPECT = { pins: '12.3.0', latest: '12.4.0' }[SDK_SET];
const version = (dir, pkg) => JSON.parse(readFileSync(new URL(`${dir}/node_modules/${pkg}/package.json`, ROOT), 'utf8')).version;

test(`${SDK_SET === 'latest' ? 'K1' : 'K2'} the suites and the apps run on the ${SDK_SET} SDK set, unchanged`, async () => {
  assert.equal(SDK_VERSION, EXPECT, 'the SDK the suites load');
  const env = await environment('env-a');
  assert.equal(env.workos.version ?? SDK_VERSION, EXPECT);
  const running = existsSync(new URL('local/apps-sdk-set', ROOT)) ? readFileSync(new URL('local/apps-sdk-set', ROOT), 'utf8').trim() : 'pins';
  assert.equal(running, SDK_SET, 'the apps were started with the same SDK_SET (bin/poc apps)');
  const apps = {};
  for (const [port, dir] of Object.entries(APP_DIRS)) {
    apps[port] = { dir, '@workos-inc/node': version(dir, '@workos-inc/node'), ...(port === '5176' ? {} : { '@workos-inc/authkit-nextjs': version(dir, '@workos-inc/authkit-nextjs') }) };
    assert.equal(apps[port]['@workos-inc/node'], EXPECT, `${dir}: @workos-inc/node`);
    if (port !== '5176') assert.equal(apps[port]['@workos-inc/authkit-nextjs'], '4.6.3', `${dir}: @workos-inc/authkit-nextjs`);
  }
  // unchanged: the installed package is the published one (npm records the registry tarball and its integrity)
  const lock = JSON.parse(readFileSync(new URL(`${SDK_SET === 'latest' ? 'sdk-latest/' : ''}package-lock.json`, new URL('conformance/', ROOT)), 'utf8'));
  const entry = lock.packages['node_modules/@workos-inc/node'];
  assert.equal(entry.version, EXPECT);
  assert.match(entry.resolved, /^https:\/\/registry\.npmjs\.org\/@workos-inc\/node\/-\/node-/);
  S.save(SDK_SET === 'latest' ? 'K1' : 'K2', { sdkSet: SDK_SET, suites: { '@workos-inc/node': SDK_VERSION, resolved: entry.resolved, integrity: entry.integrity }, apps });
});
