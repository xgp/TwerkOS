import { describe, expect, it } from "vitest";
import { countBy, phaseStates, stepTotals } from "./migration";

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
