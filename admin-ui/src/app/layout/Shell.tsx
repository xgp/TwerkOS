import { useEffect } from "react";
import { NavLink, Outlet, useLocation } from "react-router";
import { NAV, GROUP_LABEL, type NavItem } from "../nav";
import { useEnvironments } from "../queries";
import { lastEnvironmentId, rememberEnvironment, useCurrentEnvironment } from "../environment";
import { EnvironmentSwitcher } from "./EnvironmentSwitcher";
import { AccountMenu } from "./AccountMenu";
import { TeamMenu } from "./TeamMenu";
import { Logo } from "./Logo";
import { cx } from "../../ui";

/** Top bar, left navigation (P1 items only), footer team menu, and the page. */
export function Shell() {
  const envs = useEnvironments();
  const current = useCurrentEnvironment();
  useEffect(() => {
    if (current) rememberEnvironment(current.id);
  }, [current]);
  const envId = current?.id ?? lastEnvironmentId();
  return (
    <div className="flex h-full">
      <aside className="flex w-60 shrink-0 flex-col border-r border-line bg-surface">
        <div className="flex h-14 items-center px-4">
          <Logo />
        </div>
        <nav aria-label="Main" className="flex-1 overflow-y-auto px-2 pb-4">
          {envId && <NavGroups envId={envId} />}
        </nav>
        <div className="border-t border-line p-2">
          <TeamMenu />
        </div>
      </aside>
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex h-14 shrink-0 items-center gap-3 border-b border-line bg-surface px-6">
          {envs.data && <EnvironmentSwitcher environments={envs.data} current={current} />}
          <div className="ml-auto">
            <AccountMenu />
          </div>
        </header>
        <main className="min-w-0 flex-1 overflow-y-auto bg-canvas">
          <div className="mx-auto max-w-6xl px-8 py-6">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  );
}

function NavGroups({ envId }: { envId: string }) {
  const groups = (["main", "products", "developer"] as const).map((g) => ({ g, items: NAV.filter((n) => n.group === g) }));
  return (
    <>
      {groups.map(({ g, items }) => (
        <div key={g} className="mt-3 first:mt-0">
          {GROUP_LABEL[g] && <div className="px-2 pb-1 text-xs font-medium text-muted">{GROUP_LABEL[g]}</div>}
          <ul className="space-y-0.5">
            {items.map((n) => (
              <NavEntry key={n.path} envId={envId} item={n} />
            ))}
          </ul>
        </div>
      ))}
    </>
  );
}

function NavEntry({ envId, item }: { envId: string; item: NavItem }) {
  const { pathname } = useLocation();
  const base = `/${envId}/${item.path}`;
  const open = pathname.startsWith(base);
  const link = (to: string, label: string, end: boolean, nested = false) => (
    <NavLink
      to={to}
      end={end}
      data-testid={`nav-${to.split("/").slice(2).join("-")}`}
      className={({ isActive }) =>
        cx(
          "block rounded-md px-2 py-1.5 text-sm",
          nested && "ml-3",
          isActive ? "bg-subtle font-medium text-ink" : "text-muted hover:bg-subtle hover:text-ink",
        )
      }
    >
      {label}
    </NavLink>
  );
  if (!item.children) return <li>{link(base, item.label, false)}</li>;
  return (
    <li>
      {link(`/${envId}/${item.children[0]!.path}`, item.label, false)}
      {open && (
        <ul className="mt-0.5 space-y-0.5">
          {item.children.map((c) => (
            <li key={c.path}>{link(`/${envId}/${c.path}`, c.label, true, true)}</li>
          ))}
        </ul>
      )}
    </li>
  );
}
