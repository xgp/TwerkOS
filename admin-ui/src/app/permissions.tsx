import type { ReactNode } from "react";
import type { components } from "../api/schema";
import { useCurrentEnvironment } from "./environment";
import { usePing } from "./queries";

export type Permission = keyof components["schemas"]["Permissions"];

/**
 * The caller's permission areas in the current environment, from GET /dashboard/ping. Only for
 * hiding controls: every write is checked again by the server.
 */
export function usePermissions(): Partial<Record<Permission, boolean>> {
  const env = useCurrentEnvironment();
  const ping = usePing(env?.realm);
  return ping.data?.permissions ?? {};
}

/** Renders its children only when the caller has the permission (marked data-write for tests). */
export function Can({ permission, children }: { permission: Permission; children: ReactNode }) {
  const p = usePermissions();
  if (!p[permission]) return null;
  return <span data-write={permission} className="contents">{children}</span>;
}
