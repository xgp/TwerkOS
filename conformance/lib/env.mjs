// Targets: 'twerkos' (this stack, env-a / env-b) or 'emulator' (@workos/emulate, in-process).
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { Wire } from './wire.mjs';

export const ROOT = new URL('../../', import.meta.url);
export const TARGET = process.env.TARGET ?? 'twerkos';
// Which unchanged SDK set the suites run through (NS-04, NS-05): the regression pins in this package
// (@workos-inc/node 12.3.0), or the latest set in sdk-latest/ (12.4.0). Evidence is kept per set.
export const SDK_SET = process.env.SDK_SET ?? 'pins';
const sdkRequire = createRequire(new URL(SDK_SET === 'latest' ? '../sdk-latest/package.json' : '../package.json', import.meta.url));
export const { WorkOS } = sdkRequire('@workos-inc/node');
export const SDK_VERSION = sdkRequire('@workos-inc/node/package.json').version;

/**
 * TWERKOS_ENVS=env-a=env-m runs the suites' env-a against another environment (migration plan §10
 * step 5: a migrated environment, with the WorkOS key and client ID). The target's entry is read
 * from local/stack.json or, for env-m, from local/migration-rehearsal/env-m.json (run.mjs writes it).
 */
const ENV_MAP = Object.fromEntries((process.env.TWERKOS_ENVS ?? '').split(',').filter(Boolean).map((p) => p.split('=')));
// a mapped run keeps its evidence apart: evidence/twerkos-env-m/
const MAPPED = [...new Set(Object.values(ENV_MAP))].join('-');
export const EVIDENCE = new URL(`../evidence/${TARGET}${MAPPED ? '-' + MAPPED : ''}${SDK_SET === 'latest' ? '-latest' : ''}/`, import.meta.url);
export function stack() {
  const s = JSON.parse(readFileSync(new URL('local/stack.json', ROOT)));
  for (const [from, to] of Object.entries(ENV_MAP)) {
    s.envs[from] = s.envs[to] ?? JSON.parse(readFileSync(new URL(`local/migration-rehearsal/${to}.json`, ROOT)));
  }
  return s;
}

let emulator, emulatorSeed;
/** Data the emulator starts with (its only way to get a directory); set before the suite's first environment(). */
export function seedEmulator(seed) { emulatorSeed = seed; }
export async function emulatorInstance() {
  if (!emulator) {
    const { createEmulator } = await import('@workos/emulate');
    emulator = await createEmulator({ port: 0, ...(emulatorSeed ? { seed: emulatorSeed } : {}) });
  }
  return emulator;
}
export async function closeEmulator() { if (emulator) { await emulator.close(); emulator = undefined; } }

/** An environment handle: SDK client (with wire log), ids and fixtures adapter. */
export async function environment(name = 'env-a', { wire = new Wire(), apiKey } = {}) {
  if (TARGET === 'emulator') {
    const emu = await emulatorInstance();
    const u = new URL(emu.url);
    const clientId = name === 'env-a' ? 'client_01EMULATORENVA0000000000AA' : 'client_01EMULATORENVB0000000000BB';
    const workos = new WorkOS({ apiKey: apiKey ?? emu.apiKey, clientId, apiHostname: u.hostname, port: +u.port, https: false, fetchFn: wire.fetchFn });
    const { emulatorFixtures } = await import('./fixtures-emulator.mjs');
    return { target: 'emulator', name, clientId, apiKey: emu.apiKey, origin: emu.url, issuer: `${emu.url}/user_management/${clientId}`, workos, wire, fx: emulatorFixtures(workos, emu) };
  }
  const e = stack().envs[name];
  const workos = new WorkOS({ apiKey: apiKey ?? e.apiKey, clientId: e.clientId, apiHostname: e.host, port: e.port ?? 8443, https: e.https !== false, fetchFn: wire.fetchFn });
  const { twerkosFixtures } = await import('./fixtures-twerkos.mjs');
  return { target: 'twerkos', name, clientId: e.clientId, apiKey: e.apiKey, origin: e.origin, issuer: e.issuer, workos, wire, e, fx: twerkosFixtures(e) };
}

export const PASSWORD = 'correct horse battery staple';
let n = 0;
export function uniqueEmail(prefix, domain = 'example.test') { return `${prefix}-${Date.now().toString(36)}${(n++).toString(36)}@${domain}`; }

/** Runs fn and returns the thrown SDK error (or fails if none). */
export async function rejects(fn) {
  try { await fn(); } catch (e) { return e; }
  throw new Error('expected the call to fail');
}
