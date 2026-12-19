import { useQuery } from "@tanstack/react-query";
import { check, useEnvApi, type Schemas } from "../../api";

export type Organization = Schemas["Organization"];
export type OrganizationDetail = Schemas["OrganizationDetail"];
export type Membership = Schemas["Membership"];
export type Invitation = Schemas["Invitation"];

export const orgKeys = {
  all: (realm: string) => ["organizations", realm] as const,
  one: (realm: string, id: string) => ["organizations", realm, id] as const,
};

/** The setup link's features (intents) as the admin UI names them. */
export const INTENT_LABELS: Record<string, string> = {
  sso: "Single Sign-On",
  dsync: "Directory Sync",
  domain_verification: "Domain Verification",
};

/** The setup link's features in words: "Single Sign-On, Directory Sync and Domain Verification". */
export function intentList(intents: string[]): string {
  const words = intents.map((i) => INTENT_LABELS[i] ?? i);
  return words.length < 2 ? words.join("") : `${words.slice(0, -1).join(", ")} and ${words[words.length - 1]}`;
}

export function useOrganization(id: string) {
  const { api, realm } = useEnvApi();
  return useQuery({
    queryKey: orgKeys.one(realm, id),
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/organizations/{id}", { params: { path: { id } } })),
  });
}

export function useOrgRoles(id: string) {
  const { api, realm } = useEnvApi();
  return useQuery({
    queryKey: [...orgKeys.one(realm, id), "roles"],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/organizations/{id}/roles", { params: { path: { id } } })),
  });
}
