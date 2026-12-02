import { describe, expect, it } from "vitest";
import { envLines } from "./ApplicationsPages";

describe("envLines", () => {
  it("names the port and plain HTTP separately from the hostname", () => {
    const t = envLines("client_1", "http://127.0.0.1:18080");
    expect(t).toContain("WORKOS_API_HOSTNAME=127.0.0.1\n");
    expect(t).toContain("WORKOS_API_PORT=18080");
    expect(t).toContain("WORKOS_API_HTTPS=false");
  });
  it("leaves the defaults out for https on 443", () => {
    const t = envLines("client_1", "https://auth.example.com");
    expect(t.split("\n").at(-1)).toBe("WORKOS_API_HOSTNAME=auth.example.com");
  });
});
