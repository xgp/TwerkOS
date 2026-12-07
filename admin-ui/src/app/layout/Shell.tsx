import { useEffect, useState } from "react";
import { Link, NavLink, Outlet, useLocation, useParams } from "react-router";
import { PanelLeft } from "lucide-react";
import { NAV, GROUP_LABEL, entryOf, sectionOf, type NavItem } from "../nav";
import { usePermissions } from "../permissions";
import { useMigrationBadge } from "../pages/migration/badge";
import { useEnvironments } from "../queries";
import { lastEnvironmentId, rememberEnvironment, useCurrentEnvironment } from "../environment";
import { EnvironmentSwitcher } from "./EnvironmentSwitcher";
import { AccountMenu } from "./AccountMenu";
import { SearchBox } from "./SearchBox";
import { TeamMenu } from "./TeamMenu";
import { Logo } from "./Logo";
import { cx } from "../../ui";

const NAV_KEY = "twerkos.nav";

function useNavOpen(): [boolean, () => void] {
  const [open, setOpen] = useState(() => {
    try {
      return localStorage.getItem(NAV_KEY) !== "closed";
    } catch {
      return true;
    }
  });
  const toggle = () =>
    setOpen((o) => {
      try {
        localStorage.setItem(NAV_KEY, o ? "closed" : "open");
      } catch {
        /* ignore */
      }
      return !o;
    });
  return [open, toggle];
}

/**
 * The frame: a hideable left navigation (logo and toggle on top, team menu at the bottom), the top
 * bar, a second column for sections with sub-pages, and the page.
 */
export function Shell() {
  const envs = useEnvironments();
  const current = useCurrentEnvironment();
  const [navOpen, toggleNav] = useNavOpen();
  useEffect(() => {
    if (current) rememberEnvironment(current.id);
  }, [current]);
  const envId = current?.id ?? lastEnvironmentId();
  const { pathname } = useLocation();
  const { environmentId } = useParams();
  const relative = environmentId ? pathname.replace(new RegExp(`^.*?/${environmentId}/?`), "") : "";
  const section = environmentId ? sectionOf(relative) : undefined;

  const toggle = (
    <button
      type="button"
      onClick={toggleNav}
      aria-label={navOpen ? "Hide navigation" : "Show navigation"}
      data-testid="nav-toggle"
      className="rounded-md p-1.5 text-muted hover:bg-subtle hover:text-ink"
    >
      <PanelLeft size={16} strokeWidth={1.6} />
    </button>
  );

  return (
    <div className="flex h-full">
      {navOpen && (
        <aside className="flex w-52 shrink-0 flex-col border-r border-line bg-chrome" data-testid="sidebar">
          <div className="flex h-14 shrink-0 items-center justify-between border-b border-line pl-4 pr-2.5">
            <Logo />
            {toggle}
          </div>
          <nav aria-label="Main" className="flex-1 overflow-y-auto px-2 py-3">
            {envId && <NavGroups envId={envId} active={section} />}
          </nav>
          <div className="px-2 pb-2.5">
            <TeamMenu />
          </div>
        </aside>
      )}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex h-14 shrink-0 items-center gap-1.5 border-b border-line bg-canvas px-4">
          {!navOpen && (
            <>
              {toggle}
              <span className="mr-2">
                <Logo />
              </span>
            </>
          )}
          {envs.data && <EnvironmentSwitcher environments={envs.data} current={current} />}
          {current && <SearchBox env={current} />}
          <div className="ml-auto">
            <AccountMenu />
          </div>
        </header>
        <div className="flex min-h-0 flex-1">
          {envId && section?.children && <SectionColumn envId={envId} section={section} />}
          <main className="min-w-0 flex-1 overflow-y-auto bg-canvas">
            <div className="mx-auto max-w-6xl px-6 pb-10 pt-7">
              <Outlet />
            </div>
          </main>
        </div>
      </div>
    </div>
  );
}

const itemClass = (active: boolean) =>
  cx(
    "flex items-center gap-2.5 rounded-md px-2 py-1.5 text-[13px] leading-[19px]",
    active ? "bg-subtle font-medium text-ink" : "text-ink/85 hover:bg-subtle/70 hover:text-ink",
  );

function NavGroups({ envId, active }: { envId: string; active: NavItem | undefined }) {
  const perms = usePermissions();
  const migration = useMigrationBadge(perms.migration === true);
  const groups = (["main", "products", "developer"] as const).map((g) => ({ g, items: NAV.filter((n) => n.group === g && (!n.requires || perms[n.requires])) }));
  return (
    <>
      {groups.map(({ g, items }) => (
        <div key={g} className="mb-4">
          {GROUP_LABEL[g] && <div className="px-2 pb-1.5 pt-1 text-xs font-medium text-muted">{GROUP_LABEL[g]}</div>}
          <ul>
            {items.map((n) => {
              const Icon = n.icon;
              return (
                <li key={n.path}>
                  <Link to={`/${envId}/${entryOf(n)}`} data-testid={`nav-${n.path}`} aria-current={active === n ? "page" : undefined} className={itemClass(active === n)}>
                    <Icon size={16} strokeWidth={1.6} aria-hidden />
                    {n.label}
                    {n.path === "migration" && migration && (
                      <span data-testid="nav-migration-badge" className="ml-auto rounded bg-subtle px-1.5 text-[11px] text-muted">
                        {migration}
                      </span>
                    )}
                  </Link>
                </li>
              );
            })}
          </ul>
        </div>
      ))}
    </>
  );
}

/** A section's own column: its title, its sub-pages, then related sections (WorkOS layout). */
function SectionColumn({ envId, section }: { envId: string; section: NavItem }) {
  const related = (section.related ?? []).map((p) => NAV.find((n) => n.path === p)).filter((n): n is NavItem => !!n);
  return (
    <nav aria-label={section.label} data-testid="section-column" className="w-56 shrink-0 overflow-y-auto bg-canvas px-3 pt-7">
      <div className="px-2 pb-3 text-lg font-semibold tracking-tight">{section.label}</div>
      <ul>
        {section.children!.map((c) => (
          <li key={c.path}>
            <NavLink to={`/${envId}/${c.path}`} end data-testid={`sub-${c.path.replace(/\//g, "-")}`} className={({ isActive }) => itemClass(isActive)}>
              {c.label}
            </NavLink>
          </li>
        ))}
      </ul>
      {related.length > 0 && (
        <>
          <div className="px-2 pb-1.5 pt-5 text-xs font-medium text-muted">Related</div>
          <ul>
            {related.map((r) => (
              <li key={r.path}>
                <Link to={`/${envId}/${entryOf(r)}`} className={itemClass(false)}>
                  {r.label}
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
    </nav>
  );
}
