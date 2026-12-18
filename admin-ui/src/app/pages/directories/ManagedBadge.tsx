import { Link } from "react-router";
import { StatusBadge } from "../../../ui";
import { useEnvApi, type Schemas } from "../../api";

/**
 * "Directory managed" on a membership a directory provisions (plan §8.1), linking to the directory
 * when the row names it. Nothing for any other membership.
 */
export function ManagedBadge({ m }: { m: Pick<Schemas["Membership"], "directory_managed" | "directory_id" | "role_from_directory"> }) {
  const { envId } = useEnvApi();
  if (!m.directory_managed) return null;
  const title = m.role_from_directory ? "Provisioned by a directory, which also sets the role" : "Provisioned by a directory";
  const badge = <StatusBadge tone="neutral">Directory managed</StatusBadge>;
  return (
    <span data-testid="directory-managed" title={title}>
      {m.directory_id ? (
        <Link to={`/${envId}/directories/${m.directory_id}`} className="hover:underline">
          {badge}
        </Link>
      ) : (
        badge
      )}
    </span>
  );
}
