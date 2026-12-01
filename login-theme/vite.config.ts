// Copied from Auth.it (auth.it/apps/keycloak-theme/vite.config.ts); theme renamed twerkos.
import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { keycloakify } from "keycloakify/vite-plugin";
import tailwindcss from "@tailwindcss/vite";

export default defineConfig({
  resolve: { alias: { "branding-theme": fileURLToPath(new URL("./src/branding-theme/index.ts", import.meta.url)) } },
  plugins: [
    react({ jsxImportSource: "@emotion/react" }),
    tailwindcss(),
    keycloakify({
      accountThemeImplementation: "none",
      themeName: "twerkos",
      themeVersion: "0.1.0",
      // the provider JAR the stack mounts (stack/docker-compose.yml)
      keycloakVersionTargets: { "22-to-25": false, "all-other-versions": "twerkos-login-theme.jar" },
    }),
  ],
});
