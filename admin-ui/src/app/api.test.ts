import { describe, expect, it } from "vitest";
import { check, methodList } from "./api";
import { FormError } from "../ui";

const res = (status: number) => ({ ok: status < 400, status, statusText: "x" }) as Response;

describe("check", () => {
  it("returns the data of a success", () => {
    expect(check({ data: { id: "org_1" }, response: res(200) })).toEqual({ id: "org_1" });
  });

  it("turns the dashboard's field errors into a FormError keyed by field", () => {
    try {
      check({
        error: {
          code: "validation_failed",
          message: "Invalid domain",
          errors: [
            { field: "domains.0", code: "reserved_domain", message: "Reserved domains such as .example and .test cannot be added" },
            { field: "name", code: "required", message: "Enter a name" },
          ],
        },
        response: res(422),
      });
      expect.unreachable();
    } catch (e) {
      expect(e).toBeInstanceOf(FormError);
      expect((e as FormError).fields).toEqual({
        "domains.0": "Reserved domains such as .example and .test cannot be added",
        name: "Enter a name",
      });
    }
  });

  it("keeps the message of an error without fields", () => {
    expect(() => check({ error: { code: "domain_policy_conflict", message: "Taken" }, response: res(409) })).toThrow("Taken");
  });
});

describe("methodList", () => {
  it("names methods as WorkOS does", () => {
    expect(methodList(["email-password", "google-oauth", "magic-auth"])).toBe("Email + Password, Google OAuth, and Magic Auth");
    expect(methodList(["sso"])).toBe("Single Sign-On");
  });
});
