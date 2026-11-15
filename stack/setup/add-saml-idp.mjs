// Adds an enterprise SAML connection (Okta, Entra, ...) to an environment from the IdP's metadata URL
// and links it to an organization. Usage:
//   node stack/setup/add-saml-idp.mjs <realm> <alias> <metadata-url> <OrgName> <domain> <WorkOSConnectionType>
// e.g. node stack/setup/add-saml-idp.mjs env-c okta-saml https://<okta-org>.okta.com/app/<id>/sso/saml/metadata Okta okta-users.test OktaSAMLv2
import { kc, idFromLocation } from './kc.mjs';
const [realm, alias, metadataUrl, orgName, domain, type] = process.argv.slice(2);
if (!type) { console.error('usage: add-saml-idp.mjs <realm> <alias> <metadata-url> <OrgName> <domain> <ConnectionType>'); process.exit(1); }
const st = JSON.parse((await import('node:fs')).readFileSync(new URL('../../local/stack.json', import.meta.url)));
const env = st.envs[realm];
const O = `/realms/${realm}/orgs`;
let org = (await kc('GET', `${O}?search=${encodeURIComponent(orgName)}`)).find((o) => o.name === orgName);
const orgId = org?.id ?? await idFromLocation('POST', O, { name: orgName, displayName: orgName, domains: [domain], attributes: {} });
for (const r of ['admin', 'member']) await kc('POST', `${O}/${orgId}/roles`, { name: r }, { ok: [201, 409] });
await kc('PUT', `/realms/${realm}/workos/admin/organizations/${orgId}/domains/${domain}/verified`);
const imported = await kc('POST', `/admin/realms/${realm}/identity-provider/import-config`, { providerId: 'saml', fromUrl: metadataUrl });
await kc('DELETE', `/admin/realms/${realm}/identity-provider/instances/${alias}`, undefined, { ok: [204, 404] });
await kc('POST', `/admin/realms/${realm}/identity-provider/instances`, {
  alias, displayName: `${orgName} SSO`, providerId: 'saml', enabled: true, trustEmail: true, firstBrokerLoginFlowAlias: 'first broker login',
  config: { ...imported, entityId: `${env.origin}/realms/${realm}`, nameIDPolicyFormat: 'urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress',
    principalType: 'SUBJECT', syncMode: 'IMPORT', postBindingResponse: 'true', postBindingAuthnRequest: 'true', validateSignature: 'true',
    'home.idp.discovery.org': orgId, 'home.idp.discovery.domains': domain, 'workos.connection_type': type } });
await kc('POST', `/admin/realms/${realm}/identity-provider/instances/${alias}/mappers`, { name: 'email', identityProviderAlias: alias, identityProviderMapper: 'saml-user-attribute-idp-mapper', config: { syncMode: 'INHERIT', 'attribute.name': 'email', 'user.attribute': 'email' } });
console.log(`connection ${alias} -> organization ${orgName} (${orgId}); ACS ${env.origin}/realms/${realm}/broker/${alias}/endpoint`);
