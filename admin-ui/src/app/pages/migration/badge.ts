import { useQuery } from "@tanstack/react-query";
import { check, useEnvApi } from "../../api";
import { stateLabel } from "./migration";

/** The migration's state for the navigation badge; null when there is none or it is not shown. */
export function useMigrationBadge(enabled: boolean): string | null {
  const { api, realm } = useEnvApi();
  const q = useQuery({
    queryKey: ["migration", realm],
    enabled: enabled && !!realm,
    queryFn: async () => check(await api.GET("/dashboard/migration")),
    staleTime: 30_000,
  });
  const s = q.data?.state;
  return !s || s === "none" ? null : stateLabel(s);
}
