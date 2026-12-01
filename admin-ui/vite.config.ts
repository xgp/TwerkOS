/// <reference types="vitest/config" />
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";

// Served by Keycloak at /realms/master/twerkos/ (dashboard/ module). In development, Vite serves the
// same base path and proxies Keycloak (the local stack's admin host) for everything else.
const KEYCLOAK = process.env.KEYCLOAK_URL ?? "https://kc.localhost:8443";

export default defineConfig({
  base: "/realms/master/twerkos/",
  plugins: [react(), tailwindcss()],
  build: { outDir: "dist", assetsDir: "assets", sourcemap: false },
  server: {
    port: 5180,
    proxy: {
      "^/realms/master/twerkos/env\\.json": { target: KEYCLOAK, changeOrigin: true, secure: false },
      "^/realms/(?!master/twerkos/).*": { target: KEYCLOAK, changeOrigin: true, secure: false },
      "/admin": { target: KEYCLOAK, changeOrigin: true, secure: false },
      "/resources": { target: KEYCLOAK, changeOrigin: true, secure: false },
    },
  },
  test: { environment: "jsdom", include: ["src/**/*.test.{ts,tsx}"], setupFiles: ["src/test-setup.ts"] },
});
