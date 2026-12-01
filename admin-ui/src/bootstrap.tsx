import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import "@fontsource-variable/inter";
import "./index.css";
import { loadEnv } from "./lib/env";
import { signIn, teamMember } from "./lib/auth";
import { AppContext } from "./app/context";
import { App } from "./app/App";
import { ToastProvider } from "./ui";
import { initAppearance } from "./ui/theme";

initAppearance();

const root = createRoot(document.getElementById("root")!);

async function start() {
  const env = await loadEnv();
  const oidc = await signIn(env);
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: 1, refetchOnWindowFocus: false } },
  });
  root.render(
    <StrictMode>
      <QueryClientProvider client={queryClient}>
        <AppContext.Provider value={{ env, oidc, member: teamMember(oidc) }}>
          <ToastProvider>
            <App />
          </ToastProvider>
        </AppContext.Provider>
      </QueryClientProvider>
    </StrictMode>,
  );
}

start().catch((e: unknown) => {
  root.render(
    <div role="alert" className="p-8 text-sm text-red-700">
      The admin UI could not start: {e instanceof Error ? e.message : String(e)}
    </div>,
  );
});
