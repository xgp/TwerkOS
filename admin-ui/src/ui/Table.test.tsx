import { describe, expect, it, vi } from "vitest";
import { useState } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { Table, type Sort } from "./Table";

type Row = { id: string; n: number };
const ALL: Row[] = Array.from({ length: 25 }, (_, i) => ({ id: `r${i}`, n: i }));

function Paged() {
  const [page, setPage] = useState(0);
  const [sort, setSort] = useState<Sort>({ key: "n", direction: "asc" });
  const sorted = [...ALL].sort((a, b) => (sort.direction === "asc" ? a.n - b.n : b.n - a.n));
  return (
    <Table
      columns={[{ key: "n", header: "Number", sortable: true, render: (r) => String(r.n) }]}
      rows={sorted.slice(page * 10, page * 10 + 10)}
      rowKey={(r) => r.id}
      sort={sort}
      onSortChange={setSort}
      page={{ hasPrevious: page > 0, hasNext: (page + 1) * 10 < ALL.length, onPrevious: () => setPage(page - 1), onNext: () => setPage(page + 1) }}
    />
  );
}

const cells = () => screen.getAllByTestId("table-row").map((r) => r.textContent);

describe("Table", () => {
  it("pages forward and back, and disables the ends", () => {
    render(<Paged />);
    expect(cells()[0]).toBe("0");
    expect(screen.getByTestId("page-previous")).toHaveProperty("disabled", true);
    fireEvent.click(screen.getByTestId("page-next"));
    expect(cells()[0]).toBe("10");
    fireEvent.click(screen.getByTestId("page-next"));
    expect(cells()).toEqual(["20", "21", "22", "23", "24"]);
    expect(screen.getByTestId("page-next")).toHaveProperty("disabled", true);
    fireEvent.click(screen.getByTestId("page-previous"));
    expect(cells()[0]).toBe("10");
  });

  it("toggles sort direction on the sortable column", () => {
    render(<Paged />);
    fireEvent.click(screen.getByTestId("sort-n"));
    expect(cells()[0]).toBe("24");
  });

  it("shows the empty state and calls row clicks", () => {
    const click = vi.fn();
    const { rerender } = render(<Table columns={[{ key: "n", header: "N", render: (r: Row) => String(r.n) }]} rows={[]} rowKey={(r) => r.id} empty="Nothing" />);
    expect(screen.getByTestId("table-empty").textContent).toBe("Nothing");
    rerender(<Table columns={[{ key: "n", header: "N", render: (r: Row) => String(r.n) }]} rows={[ALL[3]!]} rowKey={(r) => r.id} onRowClick={click} />);
    fireEvent.click(screen.getByTestId("table-row"));
    expect(click).toHaveBeenCalledWith(ALL[3]);
  });
});
