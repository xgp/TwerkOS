// Adds (or replaces) the Google social IdP in an environment from GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET.
//   GOOGLE_CLIENT_ID=… GOOGLE_CLIENT_SECRET=… node stack/setup/add-google-idp.mjs env-c
// The OAuth client's redirect URI must be <origin>/realms/<realm>/broker/google/endpoint. Google accepts
// http redirect URIs only on localhost, which is why the real client is on env-c (http://localhost:8090).
import { kc } from './kc.mjs';
const realm = process.argv[2];
const { GOOGLE_CLIENT_ID: clientId, GOOGLE_CLIENT_SECRET: clientSecret } = process.env;
if (!realm || !clientId || !clientSecret) { console.error('usage: GOOGLE_CLIENT_ID=… GOOGLE_CLIENT_SECRET=… add-google-idp.mjs <realm>'); process.exit(1); }
await kc('DELETE', `/admin/realms/${realm}/identity-provider/instances/google`, undefined, { ok: [204, 404] });
await kc('POST', `/admin/realms/${realm}/identity-provider/instances`, { alias: 'google', providerId: 'google', enabled: true, trustEmail: true,
  firstBrokerLoginFlowAlias: 'first broker login', config: { clientId, clientSecret, defaultScope: 'openid email profile', syncMode: 'IMPORT' } });
console.log(`google -> ${realm}`);
