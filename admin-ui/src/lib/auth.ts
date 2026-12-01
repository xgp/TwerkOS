import { createOidc, type Oidc } from "oidc-spa/core";
import type { AppEnv } from "./env";

export type TeamMember = { email: string; name: string };
export type SignedIn = Oidc.LoggedIn;

let oidcPromise: Promise<SignedIn> | undefined;

/** Signs the team member in through the master realm (UI-D2); resolves once a session exists. */
export function signIn(env: AppEnv): Promise<SignedIn> {
  oidcPromise ??= (async () => {
    const oidc = await createOidc({
      issuerUri: `${env.authServerUrl}/realms/${env.realm}`,
      clientId: env.clientId,
      BASE_URL: import.meta.env.BASE_URL,
      autoLogin: true,
    });
    return oidc as SignedIn;
  })();
  return oidcPromise;
}

export function teamMember(oidc: SignedIn): TeamMember {
  const t = oidc.getDecodedIdToken() as Record<string, unknown>;
  const email = typeof t.email === "string" ? t.email : String(t.preferred_username ?? "");
  const name = typeof t.name === "string" && t.name ? t.name : email;
  return { email, name };
}
