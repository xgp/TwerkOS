import type { ReactNode } from "react";
import { Link } from "react-router";
import { CopyChip } from "./CopyChip";

export function initials(name: string): string {
  const parts = name.replace(/@.*/, "").split(/[\s._-]+/).filter(Boolean);
  return ((parts[0]?.[0] ?? "?") + (parts[1]?.[0] ?? "")).toUpperCase();
}

/** Breadcrumb, avatar initials, title, an ID chip that copies, extra chips and actions. */
export function DetailHeader({
  crumbs,
  title,
  id,
  chips,
  actions,
}: {
  crumbs: Array<{ label: string; to?: string }>;
  title: string;
  id?: string;
  chips?: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <header className="space-y-3">
      <nav aria-label="Breadcrumb" className="text-[15px] text-muted">
        {crumbs.map((c, i) => (
          <span key={i}>
            {i > 0 && <span className="mx-1.5">/</span>}
            {c.to ? (
              <Link to={c.to} className="hover:text-ink">
                {c.label}
              </Link>
            ) : (
              <span className="text-ink">{c.label}</span>
            )}
          </span>
        ))}
      </nav>
      <div className="flex items-center gap-3">
        <div className="flex h-12 w-12 shrink-0 items-center justify-center rounded-lg border border-line bg-well text-base font-semibold">
          {initials(title)}
        </div>
        <div className="min-w-0 flex-1">
          <h1 className="truncate text-2xl font-semibold tracking-tight">{title}</h1>
          <div className="mt-1 flex flex-wrap items-center gap-2">
            {id && <CopyChip value={id} label="ID" />}
            {chips}
          </div>
        </div>
        {actions && <div className="flex shrink-0 gap-2">{actions}</div>}
      </div>
    </header>
  );
}
