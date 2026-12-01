/** What the server tells the SPA about where it runs (served by the dashboard module as env.json). */
export type AppEnv = {
  /** Keycloak's base URL as the browser sees it, e.g. https://kc.example.com */
  authServerUrl: string;
  /** The realm team members sign in to (master). */
  realm: string;
  /** The SPA's public OIDC client. */
  clientId: string;
  /** The team's name: the admin realm's display name, or its name. */
  teamName: string;
};

export async function loadEnv(): Promise<AppEnv> {
  const r = await fetch(`${import.meta.env.BASE_URL}env.json`, { credentials: "omit" });
  if (!r.ok) throw new Error(`env.json: ${r.status}`);
  return (await r.json()) as AppEnv;
}
