// Targets: 'twerkos' (this stack, env-a / env-b) or 'emulator' (@workos/emulate, in-process).
import { readFileSync } from 'node:fs';
import { WorkOS } from '@workos-inc/node';
import { Wire } from './wire.mjs';

export const ROOT = new URL('../../', import.meta.url);
export const TARGET = process.env.TARGET ?? 'twerkos';
export const EVIDENCE = new URL(`../evidence/${TARGET}/`, import.meta.url);

export function stack() { return JSON.parse(readFileSync(new URL('local/stack.json', ROOT))); }

let emulator;
export async function emulatorInstance() {
  if (!emulator) {
    const { createEmulator } = await import('@workos/emulate');
    emulator = await createEmulator({ port: 0 });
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
