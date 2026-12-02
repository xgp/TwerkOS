import { useState } from "react";
import { useNavigate } from "react-router";
import { Popover } from "radix-ui";
import { useQueryClient } from "@tanstack/react-query";
import { useTeam, type Environment } from "../queries";
import { Check, ChevronsUpDown, CircleDashed, Plus, Search } from "lucide-react";
import { FormDialog, SelectField, TextField, cx } from "../../ui";
import { apiFor } from "../../api/client";
import { useApp } from "../context";
import { check } from "../api";

/** A searchable list of environments with a check on the current one (dashboard spec §2). */
export function EnvironmentSwitcher({ environments, current }: { environments: Environment[]; current: Environment | undefined }) {
  const navigate = useNavigate();
  const team = useTeam();
  const [creating, setCreating] = useState(false);
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  const shown = environments.filter((e) => `${e.name} ${e.hostname}`.toLowerCase().includes(q.toLowerCase()));
  return (
    <>
    <Popover.Root open={open} onOpenChange={(o) => { setOpen(o); if (!o) setQ(""); }}>
      <Popover.Trigger
        data-testid="environment-switcher"
        className="flex h-8 items-center gap-2 rounded-md px-2 text-sm font-medium hover:bg-subtle data-[state=open]:bg-subtle"
      >
        <CircleDashed size={15} strokeWidth={1.6} className="text-muted" aria-hidden />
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
              className="h-8 w-full rounded-md border border-line bg-well pl-8 pr-2 text-sm outline-none focus:border-accent"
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
                  className="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-subtle"
                >
                  <span aria-hidden className="w-4">{e.id === current?.id && <Check size={16} strokeWidth={1.8} />}</span>
                  <span className="flex-1">{e.name}</span>
                  <TypeBadge type={e.type} />
                </button>
              </li>
            ))}
            {shown.length === 0 && <li className="px-2.5 py-2 text-sm text-muted">No environment matches.</li>}
          </ul>
          {team.data?.can_create_environments && (
            <>
              <div className="my-1.5 h-px bg-line" />
              <button
                type="button"
                data-testid="create-environment"
                onClick={() => {
                  setOpen(false);
                  setCreating(true);
                }}
                className="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-subtle"
              >
                <Plus size={16} strokeWidth={1.6} aria-hidden /> Create environment
              </button>
            </>
          )}
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
    {creating && <CreateEnvironmentDialog onClose={() => setCreating(false)} />}
    </>
  );
}

/** Create environment (Admin): a realm bound as an environment, with its team roles and flows. */
export function CreateEnvironmentDialog({ onClose }: { onClose: () => void }) {
  const { oidc, env } = useApp();
  const qc = useQueryClient();
  const navigate = useNavigate();
  return (
    <FormDialog
      open
      onOpenChange={(o) => !o && onClose()}
      title="Create environment"
      description="A new environment is a Keycloak realm with its own users, organizations, settings and hostname. Point the hostname's DNS at this server's proxy."
      initial={{ name: "", type: "staging", hostname: "", origin: "" }}
      saveLabel="Create environment"
      onSave={async (v) => {
        const created = check(
          await apiFor(oidc, env.realm).POST("/environments", {
            body: { name: v.name, type: v.type as "staging", hostname: v.hostname, origin: v.origin || undefined },
          }),
        );
        await qc.invalidateQueries({ queryKey: ["environments"] });
        // the first environment of an empty team makes its creator the team's Admin (D-68)
        await qc.invalidateQueries({ queryKey: ["team"] });
        onClose();
        navigate(`/${created.id}/get-started`);
      }}
    >
      {(d, set, errors) => (
        <>
          <TextField label="Name" placeholder="Production" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name ?? errors.realm} autoFocus data-testid="environment-name" />
          <SelectField
            label="Type"
            value={d.type}
            onChange={(e) => set({ ...d, type: e.target.value })}
            options={[
              { value: "staging", label: "Staging" },
              { value: "production", label: "Production" },
            ]}
            error={errors.type}
          />
          <TextField label="Hostname" placeholder="auth.example.com" value={d.hostname} onChange={(e) => set({ ...d, hostname: e.target.value })} error={errors.hostname} data-testid="environment-hostname" />
          <TextField
            label="Origin"
            hint="The public URL of the hostname. Default: https://<hostname>."
            placeholder={d.hostname ? `https://${d.hostname}` : "https://auth.example.com"}
            value={d.origin}
            onChange={(e) => set({ ...d, origin: e.target.value })}
            error={errors.origin}
          />
        </>
      )}
    </FormDialog>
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
