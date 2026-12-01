import { useParams } from "react-router";
import { useEnvironments, type Environment } from "./queries";

const LAST = "twerkos.environment";

/** The environment named by the URL (/:environmentId/…), or undefined while loading or unknown. */
export function useCurrentEnvironment(): Environment | undefined {
  const { environmentId } = useParams();
  const envs = useEnvironments();
  const id = environmentId ?? lastEnvironmentId();
  return envs.data?.find((e) => e.id === id);
}

export function rememberEnvironment(id: string) {
  try {
    sessionStorage.setItem(LAST, id);
  } catch {
    /* ignore */
  }
}

export function lastEnvironmentId(): string | undefined {
  try {
    return sessionStorage.getItem(LAST) ?? undefined;
  } catch {
    return undefined;
  }
}
