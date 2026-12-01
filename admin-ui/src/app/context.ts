import { createContext, useContext } from "react";
import type { AppEnv } from "../lib/env";
import type { SignedIn, TeamMember } from "../lib/auth";

export type AppContextValue = { env: AppEnv; oidc: SignedIn; member: TeamMember };

export const AppContext = createContext<AppContextValue | null>(null);

export function useApp(): AppContextValue {
  const v = useContext(AppContext);
  if (!v) throw new Error("AppContext missing");
  return v;
}
