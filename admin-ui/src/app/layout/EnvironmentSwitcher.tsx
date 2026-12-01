import { useState } from "react";
import { useNavigate } from "react-router";
import { Popover } from "radix-ui";
import type { Environment } from "../queries";
import { cx } from "../../ui";

/** A searchable list of environments with a check on the current one (dashboard spec §2). */
export function EnvironmentSwitcher({ environments, current }: { environments: Environment[]; current: Environment | undefined }) {
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  const shown = environments.filter((e) => `${e.name} ${e.hostname}`.toLowerCase().includes(q.toLowerCase()));
  return (
    <Popover.Root open={open} onOpenChange={(o) => { setOpen(o); if (!o) setQ(""); }}>
      <Popover.Trigger
        data-testid="environment-switcher"
        className="flex h-8 items-center gap-2 rounded-md border border-line bg-surface px-3 text-sm hover:bg-subtle"
      >
        <span>{current?.name ?? "Choose an environment"}</span>
        {current && <TypeBadge type={current.type} />}
        <span aria-hidden className="text-muted">▾</span>
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={4} className="z-50 w-72 rounded-md border border-line bg-surface p-1 shadow-md">
          <input
            autoFocus
            aria-label="Search environments"
            placeholder="Search environments"
            value={q}
            onChange={(e) => setQ(e.target.value)}
            className="mb-1 h-8 w-full rounded border border-line bg-surface px-2 text-sm"
          />
          <ul role="listbox" aria-label="Environments">
            {shown.map((e) => (
              <li key={e.id}>
                <button
                  type="button"
                  role="option"
                  aria-selected={e.id === current?.id}
                  data-testid="environment-option"
                  onClick={() => {
                    setOpen(false);
                    navigate(`/${e.id}`);
                  }}
                  className="flex w-full items-center gap-2 rounded px-2 py-1.5 text-left text-sm hover:bg-subtle"
                >
                  <span aria-hidden className="w-4 text-center">{e.id === current?.id ? "✓" : ""}</span>
                  <span className="flex-1">{e.name}</span>
                  <TypeBadge type={e.type} />
                </button>
              </li>
            ))}
            {shown.length === 0 && <li className="px-2 py-1.5 text-sm text-muted">No environment matches.</li>}
          </ul>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

export function TypeBadge({ type }: { type: Environment["type"] }) {
  const prod = type === "production";
  return (
    <span className={cx("rounded px-1.5 py-0.5 text-xs", prod ? "bg-warning/15 text-warning" : "bg-subtle text-muted")}>
      {prod ? "Production" : "Staging"}
    </span>
  );
}
