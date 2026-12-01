import type { ReactNode } from "react";
import { DropdownMenu, Popover } from "radix-ui";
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
      {(search || filters.length > 0 || toolbar) && (
        <div className="flex flex-wrap items-center gap-2">
          {search && (
            <input
              type="search"
              aria-label="Search"
              data-testid="table-search"
              value={search.value}
              placeholder={search.placeholder ?? "Search"}
              onChange={(e) => search.onChange(e.target.value)}
              className="h-8 w-64 rounded-md border border-line bg-surface px-2.5 text-sm"
            />
          )}
          {filters.map((f) => (
            <FilterChip key={f.key} filter={f} />
          ))}
          {toolbar && <div className="ml-auto flex gap-2">{toolbar}</div>}
        </div>
      )}
      <div className="overflow-hidden rounded-lg border border-line bg-surface">
        <table className="w-full text-sm">
          <thead className="border-b border-line bg-subtle text-left text-xs text-muted">
            <tr>
              {columns.map((c) => (
                <th key={c.key} className={cx("px-4 py-2 font-medium", c.className)}>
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
                      className="inline-flex items-center gap-1 hover:text-ink"
                    >
                      {c.header}
                      <span aria-hidden>{sort?.key === c.key ? (sort.direction === "desc" ? "↓" : "↑") : ""}</span>
                    </button>
                  ) : (
                    c.header
                  )}
                </th>
              ))}
              {rowActions && <th className="w-10" aria-label="Actions" />}
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {loading && rows.length === 0 && (
              <tr>
                <td colSpan={columns.length + (rowActions ? 1 : 0)} className="px-4 py-8 text-center text-muted">
                  Loading…
                </td>
              </tr>
            )}
            {!loading && rows.length === 0 && (
              <tr>
                <td colSpan={columns.length + (rowActions ? 1 : 0)} className="px-4 py-8 text-center text-muted" data-testid="table-empty">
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
                {rowActions && (
                  <td className="px-2 text-right" onClick={(e) => e.stopPropagation()}>
                    <RowMenu row={r} actions={rowActions(r).filter((a) => !a.hidden)} />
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

function FilterChip({ filter }: { filter: Filter }) {
  const n = filter.selected.length;
  return (
    <Popover.Root>
      <Popover.Trigger
        data-testid={`filter-${filter.key}`}
        className={cx(
          "inline-flex h-8 items-center gap-1 rounded-full border px-3 text-xs",
          n > 0 ? "border-ink text-ink" : "border-dashed border-line text-muted hover:text-ink",
        )}
      >
        {filter.label}
        {n > 0 && <span className="rounded-full bg-subtle px-1.5">{n}</span>}
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={4} className="z-50 w-56 rounded-md border border-line bg-surface p-1 shadow-md">
          {filter.options.map((o) => {
            const on = filter.selected.includes(o.value);
            return (
              <label key={o.value} className="flex cursor-pointer items-center gap-2 rounded px-2 py-1.5 text-sm hover:bg-subtle">
                <input
                  type="checkbox"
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
            <button type="button" onClick={() => filter.onChange([])} className="w-full rounded px-2 py-1.5 text-left text-xs text-muted hover:bg-subtle">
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
      <DropdownMenu.Trigger aria-label="Row actions" data-testid="row-menu" className="rounded px-2 py-1 text-muted hover:bg-subtle hover:text-ink">
        …
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className="z-50 min-w-40 rounded-md border border-line bg-surface p-1 shadow-md">
          {actions.map((a) => (
            <DropdownMenu.Item
              key={a.label}
              onSelect={() => a.onSelect(row)}
              className={cx("rounded px-2 py-1.5 text-sm outline-none data-[highlighted]:bg-subtle", a.danger && "text-danger")}
            >
              {a.label}
            </DropdownMenu.Item>
          ))}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
