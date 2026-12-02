import type { ReactNode } from "react";

/**
 * A settings card: title, description, read-only label/value rows, then actions. `compact` fits the
 * label column to its labels, for a narrow card beside other content.
 */
export function Card({
  title,
  description,
  badge,
  rows,
  actions,
  children,
  compact,
}: {
  compact?: boolean;
  title: ReactNode;
  description?: ReactNode;
  badge?: ReactNode;
  rows?: Array<[ReactNode, ReactNode]>;
  actions?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <section className="rounded-xl border border-line bg-surface">
      <div className="flex items-start justify-between gap-4 px-5 py-4">
        <div className="space-y-1">
          <h2 className="flex items-center gap-2 text-[15px] font-semibold">
            {title}
            {badge}
          </h2>
          {description && <p className="text-sm text-muted">{description}</p>}
        </div>
        {actions && <div className="flex shrink-0 gap-2">{actions}</div>}
      </div>
      {rows && rows.length > 0 && (
        <dl className={`grid ${compact ? "grid-cols-[auto_minmax(0,1fr)] gap-x-4" : "grid-cols-[13rem_1fr] gap-x-6"} gap-y-2.5 border-t border-line px-5 py-4 text-sm`}>
          {rows.map(([k, v], i) => (
            <div key={i} className="contents">
              <dt className="text-muted">{k}</dt>
              <dd className="min-w-0 break-words">{v}</dd>
            </div>
          ))}
        </dl>
      )}
      {children && <div className="border-t border-line px-5 py-4">{children}</div>}
    </section>
  );
}
