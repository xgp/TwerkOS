// Helpers around the running Next.js apps (example app :3000/:3001, switch harness :3002).
import { readFileSync, existsSync } from 'node:fs';
import { createRequire } from 'node:module';
import { ROOT, SDK_SET } from './env.mjs';

// the app directories of the SDK set under test (bin/poc apps starts the same ones)
export const APP_DIRS = SDK_SET === 'latest'
  ? { 3000: 'local/latest/example-app', 3001: 'local/latest/example-app-b', 3002: 'local/latest/switch-harness', 3004: 'local/latest/example-app-c', 5176: 'local/latest/custom-ui-app' }
  : { 3000: 'example-app', 3001: 'local/example-app-b', 3002: 'apps/switch-harness', 3004: 'local/example-app-c', 5176: 'custom-ui-app' };

export function appEnv(port) {
  const text = readFileSync(new URL(`${APP_DIRS[port]}/.env.local`, ROOT), 'utf8');
  return Object.fromEntries(text.trim().split('\n').map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]));
}

function jsonl(file) {
  const f = new URL(file, ROOT);
  return existsSync(f) ? readFileSync(f, 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l)) : [];
}
/** Outbound requests made by an app server (observation-only preload, apps/outbound-log.cjs). */
export const outbound = (port) => jsonl(`local/outbound/${port}.jsonl`);
/** Raw authenticate responses seen by an app server (local, untracked). */
export const tokens = (port) => jsonl(`local/outbound/${port}-tokens.jsonl`);

/** Seals a session cookie exactly as authkit-nextjs does (iron-session, the app's cookie password). */
export async function sealSession(port, session) {
  const req = createRequire(new URL(`${APP_DIRS[port]}/package.json`, ROOT));
  const { sealData } = await import(req.resolve('iron-session'));
  return sealData(session, { password: appEnv(port).WORKOS_COOKIE_PASSWORD, ttl: 0 });
}
