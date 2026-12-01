import { describe, expect, it } from "vitest";
import { countEvents, httpStatus, stateLabel, stateTone, toggleEvents } from "./webhooks";

describe("webhook helpers", () => {
  it("names delivery states as WorkOS does", () => {
    expect(stateLabel("in_progress")).toBe("In Progress");
    expect(stateLabel("canceled")).toBe("Canceled");
    expect(stateTone("delivered")).toBe("success");
    expect(stateTone("failed")).toBe("danger");
    expect(stateTone("scheduled")).toBe("warning");
  });
  it("shows the HTTP status with its reason", () => {
    expect(httpStatus(405)).toBe("HTTP 405 Method Not Allowed");
    expect(httpStatus(299)).toBe("HTTP 299");
  });
  it("checks a whole group and unchecks it again, keeping the rest", () => {
    const group = ["user.created", "user.deleted"];
    const on = toggleEvents(["organization.created", "user.created"], group, true);
    expect(on.sort()).toEqual(["organization.created", "user.created", "user.deleted"]);
    expect(toggleEvents(on, group, false)).toEqual(["organization.created"]);
  });
  it("counts events", () => {
    expect(countEvents(1)).toBe("1 Event");
    expect(countEvents(3)).toBe("3 Events");
  });
});
