// Adds (or replaces) a Microsoft or GitHub social IdP in an environment from the owner's OAuth app.
//   MICROSOFT_CLIENT_ID=… MICROSOFT_CLIENT_SECRET=… MICROSOFT_TENANT_ID=… node stack/setup/add-social-idp.mjs env-c microsoft
//   GITHUB_CLIENT_ID=… GITHUB_CLIENT_SECRET=… node stack/setup/add-social-idp.mjs env-c github
// The app's redirect URI must be <origin>/realms/<realm>/broker/<provider>/endpoint. Both vendors accept http only on
// localhost, which is why the real clients are on env-c (http://localhost:8090).
import { kc } from './kc.mjs';
const [realm, provider] = process.argv.slice(2);
const P = (provider ?? '').toUpperCase();
const clientId = process.env[`${P}_CLIENT_ID`], clientSecret = process.env[`${P}_CLIENT_SECRET`], tenant = process.env[`${P}_TENANT_ID`];
if (!realm || !['microsoft', 'github'].includes(provider) || !clientId || !clientSecret) { console.error('usage: <PROVIDER>_CLIENT_ID=… <PROVIDER>_CLIENT_SECRET=… add-social-idp.mjs <realm> microsoft|github'); process.exit(1); }
await kc('DELETE', `/admin/realms/${realm}/identity-provider/instances/${provider}`, undefined, { ok: [204, 404] });
await kc('POST', `/admin/realms/${realm}/identity-provider/instances`, { alias: provider, providerId: provider, enabled: true, trustEmail: true,
  firstBrokerLoginFlowAlias: 'first broker login', config: { clientId, clientSecret, syncMode: 'IMPORT', ...(tenant ? { tenantId: tenant } : {}) } });
console.log(`${provider} -> ${realm}`);
