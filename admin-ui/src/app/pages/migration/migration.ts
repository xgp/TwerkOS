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
