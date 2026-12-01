import { NavLink } from "react-router";
import { cx } from "./cx";

/** Tabs that are links: the selected tab is part of the URL. */
export function RouteTabs({ tabs }: { tabs: Array<{ label: string; to: string; end?: boolean }> }) {
  return (
    <nav role="tablist" className="flex gap-6 border-b border-line">
      {tabs.map((t) => (
        <NavLink
          key={t.to}
          to={t.to}
          end={t.end ?? true}
          role="tab"
          className={({ isActive }) =>
            cx(
              "-mb-px border-b-2 px-0.5 pb-2.5 text-[15px]",
              isActive ? "border-ink font-medium text-ink" : "border-transparent text-muted hover:text-ink",
            )
          }
        >
          {t.label}
        </NavLink>
      ))}
    </nav>
  );
}
