import { useQuery } from "@tanstack/react-query";
import { apiFor, unwrap } from "../api/client";
import type { components } from "../api/schema";
import { useApp } from "./context";

export type Environment = components["schemas"]["Environment"];
export type Ping = components["schemas"]["DashboardPing"];
export type Team = components["schemas"]["Team"];

/** The environments the team member can see (master realm). */
export function useEnvironments() {
  const { oidc, env } = useApp();
  return useQuery({
    queryKey: ["environments"],
    queryFn: async () => unwrap(await apiFor(oidc, env.realm).GET("/environments")).data,
  });
}

/** The environment and the caller's permissions in it. */
export function usePing(realm: string | undefined) {
  const { oidc } = useApp();
  return useQuery({
    queryKey: ["ping", realm],
    enabled: !!realm,
    queryFn: async () => unwrap(await apiFor(oidc, realm!).GET("/dashboard/ping")),
  });
}

/** The team (name and member count), for the team menu. */
export function useTeam() {
  const { oidc, env } = useApp();
  return useQuery({
    queryKey: ["team"],
    queryFn: async () => unwrap(await apiFor(oidc, env.realm).GET("/team")),
  });
}
