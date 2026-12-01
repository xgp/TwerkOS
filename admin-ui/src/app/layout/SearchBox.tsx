import { useEffect, useState } from "react";
import { useNavigate } from "react-router";
import { Popover } from "radix-ui";
import { useQuery } from "@tanstack/react-query";
import { Search } from "lucide-react";
import { apiFor } from "../../api/client";
import { useApp } from "../context";
import { check } from "../api";
import type { Environment } from "../queries";

/** Search (P2, dashboard spec §2): users, organizations and connections by name, email or ID. */
export function SearchBox({ env }: { env: Environment }) {
  const { oidc } = useApp();
  const navigate = useNavigate();
  const [q, setQ] = useState("");
  const [debounced, setDebounced] = useState("");
  const [open, setOpen] = useState(false);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(q.trim()), 250);
    return () => clearTimeout(t);
  }, [q]);
  const r = useQuery({
    queryKey: ["search", env.realm, debounced],
    enabled: debounced.length >= 2,
    queryFn: async () => check(await apiFor(oidc, env.realm).GET("/dashboard/search", { params: { query: { q: debounced } } })),
  });
  const go = (path: string) => {
    setOpen(false);
    setQ("");
    navigate(`/${env.id}/${path}`);
  };
  const groups: Array<[string, Array<{ id?: string; label: string; sub?: string | null; path: string }>]> = r.data
    ? [
        ["Users", r.data.users.map((u) => ({ id: u.id, label: u.name || u.email || u.id || "", sub: u.email, path: `users/${u.id}` }))],
        ["Organizations", r.data.organizations.map((o) => ({ id: o.id, label: o.name ?? "", sub: o.id, path: `organizations/${o.id}` }))],
        ["Connections", r.data.connections.map((c) => ({ id: c.id, label: c.name ?? "", sub: c.organization_name, path: `sso/connections/${c.id}` }))],
      ]
    : [];
  const empty = r.data && groups.every(([, items]) => items.length === 0);
  return (
    <Popover.Root open={open && debounced.length >= 2} onOpenChange={setOpen}>
      <Popover.Anchor asChild>
        <div className="relative ml-3 w-72">
          <Search size={15} strokeWidth={1.6} className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-muted" aria-hidden />
          <input
            type="search"
            aria-label="Search users, organizations and connections"
            data-testid="global-search"
            placeholder="Search"
            value={q}
            onChange={(e) => {
              setQ(e.target.value);
              setOpen(true);
            }}
            onFocus={() => setOpen(true)}
            className="h-8 w-full rounded-md border border-line bg-well pl-8 pr-2.5 text-sm outline-none focus:border-accent"
          />
        </div>
      </Popover.Anchor>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} onOpenAutoFocus={(e) => e.preventDefault()} className="z-50 w-96 rounded-xl border border-line bg-surface p-1.5 shadow-xl" data-testid="search-results">
          {r.isPending && <p className="px-2.5 py-2 text-sm text-muted">Searching…</p>}
          {empty && <p className="px-2.5 py-2 text-sm text-muted">Nothing matches “{debounced}”.</p>}
          {groups
            .filter(([, items]) => items.length > 0)
            .map(([title, items]) => (
              <div key={title} className="py-1">
                <div className="px-2.5 py-1 text-xs font-semibold text-muted">{title}</div>
                {items.map((i) => (
                  <button key={i.id} type="button" onClick={() => go(i.path)} className="flex w-full flex-col rounded-md px-2.5 py-1.5 text-left text-sm hover:bg-subtle" data-testid="search-result">
                    <span>{i.label}</span>
                    {i.sub && <span className="text-xs text-muted">{i.sub}</span>}
                  </button>
                ))}
              </div>
            ))}
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}
