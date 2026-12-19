import type { Tone } from "../../../ui";
import type { components } from "../../../api/schema";

type Status = components["schemas"]["MigrationStatus"];
type Step = components["schemas"]["MigrationStep"];

/** The phase rail of the Status page (migration plan Phase 7), each linking to its page. */
export const PHASES = [
  { id: "connect", label: "Connect", page: "migration/source" },
  { id: "import", label: "Bulk import", page: "migration/data" },
  { id: "sync", label: "Live sync", page: "migration/data" },
  { id: "apps", label: "Integrations", page: "migration/apps" },
  { id: "sso", label: "SSO connections", page: "migration/sso" },
  { id: "cutover", label: "Cutover", page: "migration/cutover" },
] as const;

export type PhaseState = "done" | "active" | "todo";

/** Where each phase stands, from the migration's state and its blockers. */
export function phaseStates(s: Status): Record<(typeof PHASES)[number]["id"], PhaseState> {
  const st = s.state;
  const blocked = (id: string) => (s.blockers ?? []).some((b) => b.id === id);
  const synced = ["syncing", "cutover", "finished"].includes(st) || (st === "paused" && s.paused_from === "syncing");
  return {
    connect: s.source?.key_stored || st === "finished" ? "done" : "active",
    import: synced ? "done" : st === "importing" || (st === "paused" && s.paused_from === "importing") || st === "failed" ? "active" : "todo",
    sync: st === "finished" ? "done" : synced ? "active" : "todo",
    apps: !synced ? "todo" : blocked("apps") ? "active" : "done",
    sso: !synced ? "todo" : blocked("sso") ? "active" : "done",
    cutover: st === "finished" ? "done" : st === "cutover" ? "active" : "todo",
  };
}

export function stateLabel(state: string): string {
  return (
    {
      none: "Not started",
      draft: "Connected",
      importing: "Importing",
      syncing: "Live sync",
      paused: "Paused",
      cutover: "Cutover: tail running",
      finished: "Finished",
      failed: "Needs attention",
      cancelled: "Cancelled",
    }[state] ?? state
  );
}

export function stateTone(state: string): Tone {
  if (state === "failed") return "danger";
  if (state === "syncing" || state === "finished") return "success";
  if (state === "importing" || state === "cutover" || state === "paused") return "warning";
  return "neutral";
}

export function appTone(status: string): Tone {
  return status === "ok" ? "success" : status === "blocking" ? "danger" : "warning";
}

export function connectionTone(status: string): Tone {
  if (status === "verified" || status === "no_change") return "success";
  if (status === "blocked") return "danger";
  if (status === "sent" || status === "url_added") return "warning";
  return "neutral";
}

type Dir = components["schemas"]["MigrationDirectory"];

/** The tracker statuses an operator sets; `verified` comes only from the IdP's first request here. */
export const DIRECTORY_STEPS = [
  { id: "not_started", label: "Not started" },
  { id: "sent", label: "Sent" },
  { id: "url_changed", label: "URL changed" },
] as const;

export function directoryTone(status: string): Tone {
  if (status === "verified") return "success";
  if (status === "sent" || status === "url_changed") return "warning";
  return "neutral";
}

/** The row of the Directory Sync plan's §7.4 table that applies: what the IdP admin changes. */
export function idpChangeLabel(change: Dir["idp_change"]): string {
  return (
    {
      none: "Nothing: the SCIM URL's host moves here with DNS",
      base_url: "The base URL only",
      base_url_new_token_full_sync: "The base URL, a new token, and a full sync",
    }[change] ?? change
  );
}

export function tokenStatusLabel(status: Dir["token_status"]): string {
  return (
    {
      known: "Known: the IdP's WorkOS token is accepted here",
      checked_on_first_use: "Checked against WorkOS on the IdP's first request",
      generated: "Only a token generated here: the IdP needs it",
      unknown: "Unknown: enter the IdP's token, or give it a new one",
    }[status] ?? status
  );
}

export function tokenTone(status: Dir["token_status"]): Tone {
  return status === "known" ? "success" : status === "unknown" ? "danger" : "warning";
}

function memberships(n: number): string {
  return n === 1 ? "1 membership" : `${n} memberships`;
}

/**
 * What confirming the inferred group-to-role mappings does (plan §7.1, D-123). The server counts the
 * memberships for all of them, so the text speaks of all; `selected` says when only some are ticked.
 */
export function inferredRolesSummary(inferred: Dir["inferred_roles"], selected: number): string {
  const total = inferred?.mappings?.length ?? 0;
  const changed = inferred?.memberships_changed ?? 0;
  const all = changed === 0 ? "Confirming them all changes no membership's roles: the members already hold them." : `Confirming them all changes the roles of ${memberships(changed)}.`;
  return selected === total ? all : `${all} ${selected} of ${total} ticked.`;
}

/** The toast after a confirmation, from the answer's `memberships_updated`. */
export function confirmedRolesLabel(groups: number, updated: number | undefined): string {
  return `${groups === 1 ? "1 group" : `${groups} groups`} mapped, ${memberships(updated ?? 0)} updated`;
}

function csvCell(v: unknown): string {
  const s = v == null ? "" : String(v);
  return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

/** The tracker as CSV, one row per directory (never a token). */
export function directoriesCsv(rows: Dir[]): string {
  const head = ["directory_id", "organization", "type", "workos_url", "new_url", "idp_change", "token_status", "users_mapped", "users_total", "groups_mapped", "groups_total", "status", "contact_email"];
  return [
    head.join(","),
    ...rows.map((r) => [r.id, r.organization_name, r.type, r.workos_url, r.new_url, r.idp_change, r.token_status, r.users_mapped, r.users_total, r.groups_mapped, r.groups_total, r.status, r.contact_email].map(csvCell).join(",")),
  ].join("\n");
}

/** Percentages of a step's results for its bar (unchanged objects are not drawn). */
export function stepTotals(s: Step) {
  const total = Math.max(1, s.ok + s.note + s.failed);
  return { okPct: (100 * s.ok) / total, notePct: (100 * s.note) / total, failedPct: (100 * s.failed) / total };
}

export function countBy<T>(rows: T[], key: (r: T) => string): Record<string, number> {
  const out: Record<string, number> = {};
  for (const r of rows) out[key(r)] = (out[key(r)] ?? 0) + 1;
  return out;
}
