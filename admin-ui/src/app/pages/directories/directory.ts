import type { Tone } from "../../../ui";
import type { Schemas } from "../../api";

export type Directory = Schemas["DashboardDirectory"];
export type DirectoryUser = Schemas["DirectoryUser"];
export type DirectoryGroup = Schemas["DashboardDirectoryGroup"];

export const dirKeys = {
  one: (realm: string, id: string) => ["directories", realm, id] as const,
  ofOrg: (realm: string, orgId: string) => ["directories", realm, "org", orgId] as const,
};

/** WorkOS's dashboard names of the directory types TwerkOS serves. */
export const TYPE_LABEL: Record<Directory["type"], string> = {
  "generic scim v2.0": "Custom SCIM v2.0",
  "okta scim v2.0": "Okta SCIM v2.0",
  "azure scim v2.0": "Entra ID SCIM v2.0",
};

/**
 * The state the admin UI shows: a disabled directory is Inactive whatever its stored state; else
 * WorkOS's three, with "Linked" as the only green one.
 */
export function directoryState(d: Pick<Directory, "state" | "enabled">): { label: string; tone: Tone } {
  if (!d.enabled) return { label: "Inactive", tone: "neutral" };
  if (d.state === "linked") return { label: "Linked", tone: "success" };
  if (d.state === "validating") return { label: "Validating", tone: "warning" };
  return { label: "Unlinked", tone: "neutral" };
}

/** A directory user's name, else its email, else its id. */
export function directoryUserName(u: Pick<DirectoryUser, "first_name" | "last_name" | "email" | "id">): string {
  return [u.first_name, u.last_name].filter(Boolean).join(" ") || u.email || u.id;
}

/** "1 user", "2 groups". */
export function count(n: number, noun: string): string {
  return `${n} ${noun}${n === 1 ? "" : "s"}`;
}
