import { describe, expect, it } from "vitest";
import { DIRECTORY_STEPS, confirmedRolesLabel, countBy, directoriesCsv, inferredRolesSummary, directoryTone, idpChangeLabel, phaseStates, stepTotals, tokenStatusLabel, tokenTone } from "./migration";

const base = { object: "migration", state: "draft", source: { key_stored: true }, blockers: [] } as never;

describe("migration phase rail", () => {
  it("connected but not imported", () => {
    const p = phaseStates(base);
    expect(p.connect).toBe("done");
    expect(p.import).toBe("todo");
    expect(p.cutover).toBe("todo");
  });
  it("syncing with a blocked SSO connection", () => {
    const p = phaseStates({ ...(base as object), state: "syncing", blockers: [{ id: "sso", label: "x", status: "blocking" }] } as never);
    expect(p.import).toBe("done");
    expect(p.sync).toBe("active");
    expect(p.sso).toBe("active");
    expect(p.apps).toBe("done");
  });
  it("finished", () => {
    const p = phaseStates({ ...(base as object), state: "finished", source: { key_stored: false } } as never);
    expect(Object.values(p).every((v) => v === "done")).toBe(true);
  });
});

describe("helpers", () => {
  it("step bar percentages leave out unchanged objects", () => {
    const t = stepTotals({ step: "users", state: "done", source_count: 10, ok: 6, note: 2, failed: 2, skipped: 90 });
    expect(t.okPct).toBe(60);
    expect(t.failedPct).toBe(20);
  });
  it("counts by key", () => {
    expect(countBy([{ s: "a" }, { s: "b" }, { s: "a" }], (r) => r.s)).toEqual({ a: 2, b: 1 });
  });
});

describe("directory tracker", () => {
  const dir = {
    id: "directory_01",
    organization_name: 'Acme, "Inc"',
    type: "okta scim v2.0",
    status: "sent",
    workos_url: "https://api.workos.com/scim/v2.0/abc",
    new_url: "https://sso.example.com/scim/v2.0/abc",
    idp_change: "base_url",
    token_status: "known",
    users_mapped: 3,
    users_total: 4,
    groups_mapped: 1,
    groups_total: 1,
    contact_email: null,
  } as never;
  it("the operator cannot set verified", () => {
    expect(DIRECTORY_STEPS.map((s) => s.id)).toEqual(["not_started", "sent", "url_changed"]);
    expect(directoryTone("verified")).toBe("success");
  });
  it("labels every IdP change and token status of the API", () => {
    for (const c of ["none", "base_url", "base_url_new_token_full_sync"] as const) expect(idpChangeLabel(c)).not.toBe(c);
    for (const t of ["known", "checked_on_first_use", "generated", "unknown"] as const) expect(tokenStatusLabel(t)).not.toBe(t);
    expect(tokenTone("unknown")).toBe("danger");
  });
  it("CSV quotes cells with commas and quotes", () => {
    const [head, row] = directoriesCsv([dir]).split("\n");
    expect(head!.split(",")[0]).toBe("directory_id");
    expect(row).toBe('directory_01,"Acme, ""Inc""",okta scim v2.0,https://api.workos.com/scim/v2.0/abc,https://sso.example.com/scim/v2.0/abc,base_url,known,3,4,1,1,sent,');
  });
  it("the inferred roles' summary speaks of all of them, and says when only some are ticked", () => {
    const inferred = { mappings: [{ group_id: "g1", role_slug: "admin", members: 2 }, { group_id: "g2", role_slug: "viewer", members: 1 }], memberships_changed: 1 };
    expect(inferredRolesSummary(inferred, 2)).toBe("Confirming them all changes the roles of 1 membership.");
    expect(inferredRolesSummary({ ...inferred, memberships_changed: 3 }, 1)).toBe("Confirming them all changes the roles of 3 memberships. 1 of 2 ticked.");
    expect(inferredRolesSummary({ ...inferred, memberships_changed: 0 }, 2)).toMatch(/no membership's roles/);
    expect(confirmedRolesLabel(2, 1)).toBe("2 groups mapped, 1 membership updated");
    expect(confirmedRolesLabel(1, undefined)).toBe("1 group mapped, 0 memberships updated");
  });
});
