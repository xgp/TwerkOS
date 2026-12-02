// The `data` schema of each event type in WorkOS's published OpenAPI document (@workos/openapi-spec,
// MIT), as { properties, required } key sets.
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { parse } from 'yaml';

const require = createRequire(import.meta.url);
const file = require.resolve('@workos/openapi-spec/spec');

export function eventSchemas() {
  const spec = parse(readFileSync(file, 'utf8'));
  const schemas = spec.components.schemas;
  const deref = (s) => (s?.$ref ? deref(schemas[s.$ref.split('/').pop()]) : s);
  const out = {};
  const walk = (o) => {
    if (!o || typeof o !== 'object') return;
    const name = o.properties?.event?.const;
    if (name && o.properties.data) {
      const d = deref(o.properties.data);
      out[name] = { properties: new Set(Object.keys(d?.properties ?? {})), required: new Set(d?.required ?? []) };
    }
    for (const v of Object.values(o)) walk(v);
  };
  walk(spec.components);
  return out;
}

export const SPEC_VERSION = require('@workos/openapi-spec/package.json').version;
