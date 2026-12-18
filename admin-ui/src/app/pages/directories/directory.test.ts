import { describe, expect, it } from "vitest";
import { count, directoryState, directoryUserName } from "./directory";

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
});
