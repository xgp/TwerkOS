import { useMemo, useState } from "react";
import { useMutation, useQueryClient, type QueryKey } from "@tanstack/react-query";
import { apiFor, type Api } from "../api/client";
import type { components } from "../api/schema";
import { FormError, useToast } from "../ui";
import { useApp } from "./context";
import { useCurrentEnvironment } from "./environment";

export type Schemas = components["schemas"];
export type ApiError = { code?: string; message?: string; errors?: Array<{ field: string; code: string; message: string }> };

/** The dashboard API of the environment in the URL. */
export function useEnvApi(): { api: Api; realm: string; envId: string } {
  const { oidc } = useApp();
  const env = useCurrentEnvironment();
  const realm = env?.realm ?? "";
  const api = useMemo(() => apiFor(oidc, realm), [oidc, realm]);
  return { api, realm, envId: env?.id ?? "" };
}

/**
 * The data of an openapi-fetch result, or a {@link FormError} carrying the API's field errors
 * (§2.1: `errors[].field`), so a dialog shows each under its field.
 */
export function check<T>(r: { data?: T; error?: unknown; response: Response }): T {
  if (r.response.ok) return r.data as T;
  const e = (r.error ?? {}) as ApiError;
  const fields: Record<string, string> = {};
  for (const f of e.errors ?? []) if (f.field && !(f.field in fields)) fields[f.field] = f.message;
  throw new FormError(e.message ?? `${r.response.status} ${r.response.statusText}`, fields);
}

/** A write that refreshes the given queries and shows a toast; errors are thrown to the caller (dialogs). */
export function useWrite<A, R>(fn: (args: A) => Promise<R>, opts: { invalidate: QueryKey[]; success?: string }) {
  const qc = useQueryClient();
  const toast = useToast();
  return useMutation({
    mutationFn: fn,
    onSuccess: async () => {
      await Promise.all(opts.invalidate.map((k) => qc.invalidateQueries({ queryKey: k })));
      if (opts.success) toast.show(opts.success);
    },
  });
}

/** Cursor state of a list: the before/after cursor of the page shown. */
export function useCursor() {
  const [cursor, setCursor] = useState<{ before?: string; after?: string }>({});
  return {
    cursor,
    reset: () => setCursor({}),
    page: (meta: { before: string | null; after: string | null } | undefined) => ({
      hasPrevious: !!meta?.before,
      hasNext: !!meta?.after,
      onPrevious: () => setCursor({ before: meta?.before ?? undefined }),
      onNext: () => setCursor({ after: meta?.after ?? undefined }),
    }),
  };
}

export function formatDate(iso: string | null | undefined): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" });
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleString(undefined, { year: "numeric", month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });
}

/** WorkOS's names of the authentication methods. */
export const METHOD_LABEL: Record<string, string> = {
  sso: "Single Sign-On",
  "email-password": "Email + Password",
  "magic-auth": "Magic Auth",
  passkey: "Passkey",
  totp: "Authenticator app",
  "google-oauth": "Google OAuth",
  "microsoft-oauth": "Microsoft OAuth",
  "github-oauth": "GitHub OAuth",
  "apple-oauth": "Sign in with Apple",
  "gitlab-oauth": "GitLab OAuth",
  "linkedin-oauth": "LinkedIn OAuth",
};

export function methodList(slugs: string[]): string {
  const names = slugs.map((s) => METHOD_LABEL[s] ?? s);
  if (names.length <= 1) return names.join("");
  return `${names.slice(0, -1).join(", ")}, and ${names[names.length - 1]}`;
}

export function displayName(u: { first_name?: string | null; last_name?: string | null; email: string }): string {
  const n = [u.first_name, u.last_name].filter(Boolean).join(" ");
  return n || u.email;
}
