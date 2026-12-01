import type { ReactNode } from "react";

/** A settings card: title, description, read-only label/value rows, then actions. */
export function Card({
  title,
  description,
  badge,
  rows,
  actions,
  children,
}: {
  title: ReactNode;
  description?: ReactNode;
  badge?: ReactNode;
  rows?: Array<[ReactNode, ReactNode]>;
  actions?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <section className="rounded-xl border border-line bg-surface">
      <div className="flex items-start justify-between gap-4 p-6">
        <div className="space-y-1">
          <h2 className="flex items-center gap-2 text-lg font-semibold tracking-tight">
            {title}
            {badge}
          </h2>
          {description && <p className="text-[15px] text-muted">{description}</p>}
        </div>
        {actions && <div className="flex shrink-0 gap-2">{actions}</div>}
      </div>
      {rows && rows.length > 0 && (
        <dl className="grid grid-cols-[14rem_1fr] gap-x-6 gap-y-3 border-t border-line px-6 py-5 text-[15px]">
          {rows.map(([k, v], i) => (
            <div key={i} className="contents">
              <dt className="text-muted">{k}</dt>
              <dd className="min-w-0 break-words">{v}</dd>
            </div>
          ))}
        </dl>
      )}
      {children && <div className="border-t border-line p-6">{children}</div>}
    </section>
  );
}
