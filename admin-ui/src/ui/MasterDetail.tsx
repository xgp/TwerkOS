import type { ReactNode } from "react";
import { useSearchParams } from "react-router";
import { cx } from "./cx";

/**
 * A list on the left and the selected item's detail on the right; the selection is a query parameter
 * (e.g. ?eventId=), so it survives a reload and can be linked.
 */
export function MasterDetail<T>({
  items,
  idOf,
  param,
  renderRow,
  renderDetail,
  empty,
}: {
  items: T[];
  idOf: (item: T) => string;
  param: string;
  renderRow: (item: T) => ReactNode;
  renderDetail: (item: T) => ReactNode;
  empty?: ReactNode;
}) {
  const [params, setParams] = useSearchParams();
  const selectedId = params.get(param);
  const selected = items.find((i) => idOf(i) === selectedId);
  return (
    <div className="grid min-h-80 grid-cols-[minmax(16rem,2fr)_3fr] overflow-hidden rounded-xl border border-line bg-well">
      <ul className="divide-y divide-line overflow-auto border-r border-line">
        {items.length === 0 && <li className="p-4 text-[15px] text-muted">{empty ?? "Nothing here yet."}</li>}
        {items.map((i) => (
          <li key={idOf(i)}>
            <button
              type="button"
              onClick={() => {
                params.set(param, idOf(i));
                setParams(params);
              }}
              className={cx("w-full px-4 py-3 text-left text-[15px] hover:bg-subtle", idOf(i) === selectedId && "bg-subtle")}
            >
              {renderRow(i)}
            </button>
          </li>
        ))}
      </ul>
      <div className="overflow-auto p-4">
        {selected ? renderDetail(selected) : <p className="text-[15px] text-muted">Select an item to see its detail.</p>}
      </div>
    </div>
  );
}
