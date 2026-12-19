import { describe, expect, it } from "vitest";
import { count, directoryState, directoryUserName, effectiveMappings, mappingsBody, overrideRows, overridesBody, roleEditable } from "./directory";
import { laterOf } from "../developer/EventsPages";

describe("directory", () => {
  it("shows a disabled directory as inactive whatever its stored state", () => {
    expect(directoryState({ state: "linked", enabled: false })).toEqual({ label: "Inactive", tone: "neutral" });
    expect(directoryState({ state: "linked", enabled: true })).toEqual({ label: "Linked", tone: "success" });
    expect(directoryState({ state: "validating", enabled: true }).label).toBe("Validating");
    expect(directoryState({ state: "unlinked", enabled: true }).label).toBe("Unlinked");
  });

  it("names a directory user by name, then email, then id", () => {
    expect(directoryUserName({ id: "directory_user_1", first_name: "Ada", last_name: "Lovelace", email: "ada@example.com" })).toBe("Ada Lovelace");
    expect(directoryUserName({ id: "directory_user_1", first_name: null, last_name: null, email: "ada@example.com" })).toBe("ada@example.com");
    expect(directoryUserName({ id: "directory_user_1", first_name: null, last_name: null, email: null })).toBe("directory_user_1");
  });

  it("counts", () => {
    expect(count(1, "user")).toBe("1 user");
    expect(count(0, "group")).toBe("0 groups");
  });

  it("round-trips a directory's overrides through the editor's rows", () => {
    const stored = [{ name: "department", path: "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department" }, { name: "job_title" }, { name: "cost_center", path: null }];
    const rows = overrideRows(stored);
    expect(rows).toEqual([
      { name: "department", path: "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department", remove: false },
      { name: "job_title", path: "", remove: false },
      { name: "cost_center", path: "", remove: true },
    ]);
    expect(overridesBody(rows)).toEqual(stored);
    expect(overridesBody([{ name: "  ", path: "x", remove: false }, { name: " team ", path: " title ", remove: false }])).toEqual([{ name: "team", path: "title" }]);
  });

  it("applies a directory's overrides to the environment's mappings as the server does", () => {
    const env = [{ name: "department", path: "department" }, { name: "cost_center", path: "costCenter" }, { name: "job_title" }];
    const overrides = [{ name: "department", path: "urn:x:department" }, { name: "cost_center", path: null }, { name: "employee_id", path: "employeeNumber" }, { name: "unmapped", path: null }];
    expect(effectiveMappings(env, overrides, { job_title: "title" })).toEqual([
      { name: "department", path: "urn:x:department", source: "directory" },
      { name: "job_title", path: "title", source: "environment" },
      { name: "employee_id", path: "employeeNumber", source: "directory" },
    ]);
    expect(effectiveMappings(env, [], {})).toHaveLength(3);
  });

  it("starts the Events tab at the later of the chosen range and the directory's creation", () => {
    const created = "2026-12-18T10:00:00.000Z";
    expect(laterOf(undefined, created)).toBe(created);
    expect(laterOf("2026-12-01T00:00:00.000Z", created)).toBe(created);
    expect(laterOf("2026-12-18T11:00:00.000Z", created)).toBe("2026-12-18T11:00:00.000Z");
    expect(laterOf(undefined, undefined)).toBeUndefined();
  });

  it("locks a membership's role only when its directory maps groups to roles", () => {
    expect(roleEditable({ status: "active", directory_managed: false, role_from_directory: false })).toBe(true);
    expect(roleEditable({ status: "active", directory_managed: true, role_from_directory: false })).toBe(true);
    expect(roleEditable({ status: "inactive", directory_managed: true, role_from_directory: true })).toBe(false);
    expect(roleEditable({ status: "pending" })).toBe(false);
    expect(roleEditable({ status: "active" })).toBe(true);
  });

  it("sends the environment's mappings with blank paths left out", () => {
    expect(
      mappingsBody([
        { name: " department ", path: "" },
        { name: "cost_center", path: " urn:x:costCenter " },
        { name: "  ", path: "ignored" },
      ]),
    ).toEqual([{ name: "department" }, { name: "cost_center", path: "urn:x:costCenter" }]);
  });
});
