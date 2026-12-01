import type { ReactNode } from "react";
import { DropdownMenu, Popover } from "radix-ui";
import { ChevronRight, Ellipsis, Plus, Search, X } from "lucide-react";
import { Button } from "./Button";
import { cx } from "./cx";

export type Column<T> = {
  key: string;
  header: string;
  render: (row: T) => ReactNode;
  sortable?: boolean;
  className?: string;
};

export type Filter = {
  key: string;
  label: string;
  options: Array<{ value: string; label: string }>;
  selected: string[];
  onChange: (selected: string[]) => void;
};

export type Sort = { key: string; direction: "asc" | "desc" };

export type RowAction<T> = { label: string; onSelect: (row: T) => void; danger?: boolean; hidden?: boolean };

/**
 * A server-driven list: the parent owns search, filters, sort and the cursor; the table renders them.
 * Pagination is by cursor (Previous/Next), as in the dashboard API's list_metadata.
 */
export function Table<T>({
  columns,
  rows,
  rowKey,
  search,
  filters = [],
  sort,
  onSortChange,
  page,
  onRowClick,
  rowActions,
  empty,
  loading,
  toolbar,
}: {
  columns: Array<Column<T>>;
  rows: T[];
  rowKey: (row: T) => string;
  search?: { value: string; onChange: (v: string) => void; placeholder?: string };
  filters?: Filter[];
  sort?: Sort;
  onSortChange?: (s: Sort) => void;
  page?: { hasPrevious: boolean; hasNext: boolean; onPrevious: () => void; onNext: () => void };
  onRowClick?: (row: T) => void;
  rowActions?: (row: T) => Array<RowAction<T>>;
  empty?: ReactNode;
  loading?: boolean;
  toolbar?: ReactNode;
}) {
  return (
    <div className="space-y-3">
      <ListToolbar search={search} filters={filters} toolbar={toolbar} />
      <div className="overflow-hidden rounded-xl border border-line bg-well">
        <table className="w-full text-sm">
          <thead className="border-b border-line bg-surface text-left">
            <tr>
              {columns.map((c) => (
                <th key={c.key} className={cx("px-4 py-2.5 font-semibold", c.className)}>
                  {c.sortable && onSortChange ? (
                    <button
                      type="button"
                      data-testid={`sort-${c.key}`}
                      onClick={() =>
                        onSortChange({
                          key: c.key,
                          direction: sort?.key === c.key && sort.direction === "desc" ? "asc" : "desc",
                        })
                      }
                      className="inline-flex items-center gap-1.5 hover:text-muted"
                    >
                      {c.header}
                      <span aria-hidden className="text-muted">{sort?.key === c.key ? (sort.direction === "desc" ? "↓" : "↑") : ""}</span>
                    </button>
                  ) : (
                    c.header
                  )}
                </th>
              ))}
              {(rowActions || onRowClick) && <th className="w-12" aria-label="Actions" />}
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {loading && rows.length === 0 && (
              <tr>
                <td colSpan={columns.length + (rowActions || onRowClick ? 1 : 0)} className="px-5 py-10 text-center text-muted">
                  Loading…
                </td>
              </tr>
            )}
            {!loading && rows.length === 0 && (
              <tr>
                <td colSpan={columns.length + (rowActions || onRowClick ? 1 : 0)} className="px-5 py-10 text-center text-muted" data-testid="table-empty">
                  {empty ?? "No results"}
                </td>
              </tr>
            )}
            {rows.map((r) => (
              <tr
                key={rowKey(r)}
                data-testid="table-row"
                onClick={onRowClick ? () => onRowClick(r) : undefined}
                className={cx(onRowClick && "cursor-pointer hover:bg-subtle")}
              >
                {columns.map((c) => (
                  <td key={c.key} className={cx("px-4 py-2.5", c.className)}>
                    {c.render(r)}
                  </td>
                ))}
                {(rowActions || onRowClick) && (
                  <td className="px-3 text-right text-muted" onClick={rowActions ? (e) => e.stopPropagation() : undefined}>
                    {rowActions ? <RowMenu row={r} actions={rowActions(r).filter((a) => !a.hidden)} /> : <ChevronRight size={15} strokeWidth={1.6} className="ml-auto" aria-hidden />}
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {page && (
        <div className="flex justify-end gap-2">
          <Button size="sm" disabled={!page.hasPrevious} onClick={page.onPrevious} data-testid="page-previous">
            Previous
          </Button>
          <Button size="sm" disabled={!page.hasNext} onClick={page.onNext} data-testid="page-next">
            Next
          </Button>
        </div>
      )}
    </div>
  );
}

/** Search, filter chips and actions above a list (a table, or a master–detail list). */
export function ListToolbar({
  search,
  filters = [],
  toolbar,
}: {
  search?: { value: string; onChange: (v: string) => void; placeholder?: string };
  filters?: Filter[];
  toolbar?: ReactNode;
}) {
  if (!search && filters.length === 0 && !toolbar) return null;
  return (
        <div className="flex flex-wrap items-center gap-2">
          {search && (
            <div className="relative w-72">
              <Search size={15} strokeWidth={1.6} className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-muted" aria-hidden />
              <input
                type="search"
                aria-label="Search"
                data-testid="table-search"
                value={search.value}
                placeholder={search.placeholder ?? "Search"}
                onChange={(e) => search.onChange(e.target.value)}
                className="h-8 w-full rounded-md border border-line bg-well pl-8 pr-2.5 text-sm outline-none focus:border-accent"
              />
            </div>
          )}
          {filters.map((f) => (
            <FilterChip key={f.key} filter={f} />
          ))}
          {toolbar && <div className="ml-auto flex gap-2">{toolbar}</div>}
        </div>
  );
}

function FilterChip({ filter }: { filter: Filter }) {
  const n = filter.selected.length;
  return (
    <Popover.Root>
      <Popover.Trigger
        data-testid={`filter-${filter.key}`}
        className={cx(
          "inline-flex h-8 items-center gap-1.5 rounded-md border bg-well px-2.5 text-sm",
          n > 0 ? "border-accent text-ink" : "border-line text-ink/85 hover:bg-subtle",
        )}
      >
        {n > 0 ? <X size={15} strokeWidth={1.7} aria-hidden /> : <Plus size={16} strokeWidth={1.6} aria-hidden />}
        {filter.label}
        {n > 0 && <span className="rounded-md bg-accent/15 px-1.5 text-xs text-accent">{n}</span>}
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} className="z-50 w-60 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
          {filter.options.map((o) => {
            const on = filter.selected.includes(o.value);
            return (
              <label key={o.value} className="flex cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-sm hover:bg-subtle">
                <input
                  type="checkbox"
                  className="accent-accent"
                  checked={on}
                  onChange={() =>
                    filter.onChange(on ? filter.selected.filter((v) => v !== o.value) : [...filter.selected, o.value])
                  }
                />
                {o.label}
              </label>
            );
          })}
          {n > 0 && (
            <button type="button" onClick={() => filter.onChange([])} className="w-full rounded-md px-2.5 py-2 text-left text-xs text-muted hover:bg-subtle">
              Clear
            </button>
          )}
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

function RowMenu<T>({ row, actions }: { row: T; actions: Array<RowAction<T>> }) {
  if (actions.length === 0) return null;
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger aria-label="Row actions" data-testid="row-menu" className="rounded-md p-1.5 text-muted hover:bg-subtle hover:text-ink">
        <Ellipsis size={15} strokeWidth={1.6} />
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className="z-50 min-w-44 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
          {actions.map((a) => (
            <DropdownMenu.Item
              key={a.label}
              onSelect={() => a.onSelect(row)}
              className={cx("rounded-md px-2 py-1.5 text-sm outline-none data-[highlighted]:bg-subtle", a.danger && "text-danger")}
            >
              {a.label}
            </DropdownMenu.Item>
          ))}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
