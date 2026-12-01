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
