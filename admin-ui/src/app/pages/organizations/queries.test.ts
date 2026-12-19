import { describe, expect, it } from "vitest";
import { intentList } from "./queries";

describe("intentList", () => {
  it("names a setup link's features in words, Directory Sync included", () => {
    expect(intentList([])).toBe("");
    expect(intentList(["dsync"])).toBe("Directory Sync");
    expect(intentList(["sso", "domain_verification"])).toBe("Single Sign-On and Domain Verification");
    expect(intentList(["domain_verification", "sso", "dsync"])).toBe("Domain Verification, Single Sign-On and Directory Sync");
    expect(intentList(["other"])).toBe("other");
  });
});
