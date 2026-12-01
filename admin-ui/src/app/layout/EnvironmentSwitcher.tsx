import { useState } from "react";
import { useNavigate } from "react-router";
import { Popover } from "radix-ui";
import type { Environment } from "../queries";
import { Check, ChevronsUpDown, CircleDashed, Search } from "lucide-react";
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
        className="flex h-9 items-center gap-2 rounded-lg px-2.5 text-[15px] font-medium hover:bg-subtle data-[state=open]:bg-subtle"
      >
        <CircleDashed size={17} strokeWidth={1.6} className="text-muted" aria-hidden />
        <span>{current?.name ?? "Choose an environment"}</span>
        {current && <TypeBadge type={current.type} />}
        <ChevronsUpDown size={15} strokeWidth={1.6} className="text-muted" aria-hidden />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} className="z-50 w-80 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
          <div className="relative mb-1">
            <Search size={15} strokeWidth={1.6} className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-muted" aria-hidden />
            <input
              autoFocus
              aria-label="Search environments"
              placeholder="Search environments"
              value={q}
              onChange={(e) => setQ(e.target.value)}
              className="h-9 w-full rounded-lg border border-line bg-well pl-8 pr-2 text-[15px] outline-none focus:border-accent"
            />
          </div>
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
                  className="flex w-full items-center gap-2 rounded-md px-2.5 py-2 text-left text-[15px] hover:bg-subtle"
                >
                  <span aria-hidden className="w-4">{e.id === current?.id && <Check size={16} strokeWidth={1.8} />}</span>
                  <span className="flex-1">{e.name}</span>
                  <TypeBadge type={e.type} />
                </button>
              </li>
            ))}
            {shown.length === 0 && <li className="px-2.5 py-2 text-[15px] text-muted">No environment matches.</li>}
          </ul>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

export function TypeBadge({ type }: { type: Environment["type"] }) {
  const prod = type === "production";
  return (
    <span className={cx("rounded-md px-1.5 py-0.5 text-xs font-medium", prod ? "bg-warning/15 text-warning" : "bg-subtle text-muted")}>
      {prod ? "Production" : "Staging"}
    </span>
  );
}
