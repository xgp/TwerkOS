import { defineConfig } from "@playwright/test";

// Runs against the local stack (bin/poc up && bin/poc setup): the admin UI served by Keycloak.
export default defineConfig({
  testDir: "e2e",
  timeout: 60_000,
  retries: 0,
  reporter: [["list"]],
  use: {
    baseURL: process.env.ADMIN_UI_URL ?? "https://kc.localhost:8443/realms/master/twerkos/",
    channel: "chrome",
    headless: !process.env.HEADED,
    ignoreHTTPSErrors: true, // Caddy's local CA, in the test browser only
    screenshot: "only-on-failure",
  },
});
