import { useQuery } from "@tanstack/react-query";
import { useApp } from "./context";

const ROLES: Array<[string, string]> = [
  ["dashboard-admin", "Admin"],
  ["dashboard-developer", "Developer"],
  ["dashboard-sandbox-developer", "Sandbox Developer"],
  ["dashboard-support", "Support"],
  ["dashboard-support-viewer", "Support Viewer"],
];

function claims(jwt: string): Record<string, unknown> {
  try {
    const part = jwt.split(".")[1] ?? "";
    return JSON.parse(atob(part.replace(/-/g, "+").replace(/_/g, "/"))) as Record<string, unknown>;
  } catch {
    return {};
  }
}

/** The team role among the access token's realm roles (UI-D3); for display only, the server decides. */
export function useTeamRole(): { label: string; isAdmin: boolean } {
  const { oidc } = useApp();
  const roles = useQuery({
    queryKey: ["team-role"],
    staleTime: Infinity,
    queryFn: async () => {
      const { accessToken } = await oidc.getTokens();
      const ra = claims(accessToken).realm_access as { roles?: string[] } | undefined;
      return ra?.roles ?? [];
    },
  });
  const found = ROLES.find(([r]) => (roles.data ?? []).includes(r));
  return { label: found?.[1] ?? "Team member", isAdmin: found?.[0] === "dashboard-admin" };
}
