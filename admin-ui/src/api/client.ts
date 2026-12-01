import createClient, { type Middleware } from "openapi-fetch";
import type { paths } from "./schema";
import type { SignedIn } from "../lib/auth";

/**
 * The dashboard API of one realm: /admin/realms/{realm}/workos (generated from dashboard.yaml).
 * Every call carries the team member's master-realm access token.
 */
export function apiFor(oidc: SignedIn, realm: string) {
  const client = createClient<paths>({ baseUrl: `/admin/realms/${encodeURIComponent(realm)}/workos` });
  const auth: Middleware = {
    async onRequest({ request }) {
      const { accessToken } = await oidc.getTokens();
      request.headers.set("Authorization", `Bearer ${accessToken}`);
      return request;
    },
  };
  client.use(auth);
  return client;
}

export type Api = ReturnType<typeof apiFor>;

/** Throws the API's error body as an Error, so TanStack Query reports it. */
export function unwrap<T>(r: { data?: T; error?: unknown; response: Response }): T {
  if (r.data !== undefined) return r.data;
  const e = r.error as { code?: string; message?: string } | undefined;
  throw new Error(e?.message ?? `${r.response.status} ${r.response.statusText}`);
}
