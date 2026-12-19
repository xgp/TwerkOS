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

export type Mapping = Schemas["CustomAttributeMapping"];

/** A row of the Attributes tab's editor: a path, the predefined default (blank path), or removed here. */
export type OverrideRow = { name: string; path: string; remove: boolean };

/**
 * The editor's rows from the stored overrides: `"path": null` removes the environment's mapping in
 * this directory; a left-out path is the predefined name's default.
 */
export function overrideRows(stored: Mapping[]): OverrideRow[] {
  return stored.map((m) => ({ name: m.name, path: m.path ?? "", remove: "path" in m && m.path === null }));
}

/** The PATCH body's `custom_attributes` from the editor's rows (blank names dropped). */
export function overridesBody(rows: OverrideRow[]): Mapping[] {
  return rows
    .filter((r) => r.name.trim())
    .map((r) => (r.remove ? { name: r.name.trim(), path: null } : r.path.trim() ? { name: r.name.trim(), path: r.path.trim() } : { name: r.name.trim() }));
}

/** A row of the environment's custom attribute editor: a blank path is the predefined default. */
export type MappingRow = { name: string; path: string };

/** The settings PUT's `custom_attributes` from the editor's rows (blank names dropped, blank paths left out). */
export function mappingsBody(rows: MappingRow[]): Mapping[] {
  return rows.filter((r) => r.name.trim()).map((r) => (r.path.trim() ? { name: r.name.trim(), path: r.path.trim() } : { name: r.name.trim() }));
}

/** Where an effective mapping comes from. */
export type MappingSource = "environment" | "directory";

/**
 * The mappings a directory applies, as the server's `DirectoryUserFields.merge`: an override replaces
 * the path of the name it names, a null path removes it, a new name goes at the end. A left-out path
 * is the predefined default.
 */
export function effectiveMappings(env: Mapping[], overrides: Mapping[], predefined: Record<string, string>): Array<{ name: string; path: string; source: MappingSource }> {
  const path = (m: Mapping) => m.path ?? predefined[m.name] ?? "";
  const out: Array<{ name: string; path: string; source: MappingSource }> = env.map((m) => ({ name: m.name, path: path(m), source: "environment" }));
  for (const o of overrides) {
    const i = out.findIndex((m) => m.name === o.name);
    if ("path" in o && o.path === null) {
      if (i >= 0) out.splice(i, 1);
    } else if (i >= 0) {
      out[i] = { name: o.name, path: path(o), source: "directory" };
    } else {
      out.push({ name: o.name, path: path(o), source: "directory" });
    }
  }
  return out;
}

/** Where a token came from, as the Tokens tab says it. */
export const TOKEN_SOURCE: Record<Schemas["DirectoryToken"]["source"], string> = {
  generated: "Generated here",
  entered: "Entered by an operator",
  workos: "From WorkOS",
};

/** What a membership row needs to say whether a directory manages it (plan §8.1). */
export type ManagedMembership = Pick<Schemas["Membership"], "status" | "directory_managed" | "role_from_directory">;

/**
 * Whether the admin UI lets a team member change the membership's role: not for a pending one, and
 * not when the managing directory maps groups to roles (it would set them back on its next write,
 * D-99).
 */
export function roleEditable(m: ManagedMembership): boolean {
  return m.status !== "pending" && !(m.directory_managed && m.role_from_directory);
}

/** "1 user", "2 groups". */
export function count(n: number, noun: string): string {
  return `${n} ${noun}${n === 1 ? "" : "s"}`;
}
