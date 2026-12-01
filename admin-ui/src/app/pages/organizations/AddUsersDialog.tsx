import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { X } from "lucide-react";
import { FormDialog } from "../../../ui";
import { check, displayName, useEnvApi, type Schemas } from "../../api";
import type { OrganizationDetail } from "./queries";

type User = Schemas["User"];

/** Add users to organization (dashboard spec §4.7): search existing users, chips, active memberships with the default role. */
export function AddUsersDialog({
  open,
  onOpenChange,
  org,
  onAdded,
}: {
  open: boolean;
  onOpenChange: (o: boolean) => void;
  org: OrganizationDetail;
  onAdded: () => void;
}) {
  const { api, realm } = useEnvApi();
  const [q, setQ] = useState("");
  const found = useQuery({
    queryKey: ["users", realm, "search", q],
    enabled: open && !!realm,
    queryFn: async () => check(await api.GET("/dashboard/users", { params: { query: { search: q || undefined, limit: 8 } } })),
  });
  const members = useQuery({
    queryKey: ["organizations", realm, org.id, "member-ids"],
    enabled: open && !!realm,
    queryFn: async () =>
      check(await api.GET("/dashboard/organizations/{id}/members", { params: { path: { id: org.id }, query: { limit: 100, statuses: ["active", "inactive"] } } })),
  });
  const memberIds = new Set((members.data?.data ?? []).map((m) => m.user?.id));
  return (
    <FormDialog<{ users: User[] }>
      open={open}
      onOpenChange={(o) => {
        onOpenChange(o);
        if (!o) setQ("");
      }}
      title="Add users to organization"
      description={`Users are added to ${org.name} as active members with the default role.`}
      initial={{ users: [] }}
      saveLabel="Add user"
      wide
      onSave={async (v) => {
        check(await api.POST("/dashboard/organizations/{id}/members", { params: { path: { id: org.id } }, body: { user_ids: v.users.map((u) => u.id) } }));
        onAdded();
      }}
    >
      {(d, set, errors) => (
        <>
          {d.users.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {d.users.map((u) => (
                <span key={u.id} className="inline-flex items-center gap-1 rounded-md border border-line bg-subtle px-2 py-0.5 text-xs" data-testid="user-chip">
                  {u.email}
                  <button type="button" aria-label={`Remove ${u.email}`} onClick={() => set({ users: d.users.filter((x) => x.id !== u.id) })}>
                    <X size={12} />
                  </button>
                </span>
              ))}
            </div>
          )}
          <input
            type="search"
            aria-label="Search users"
            placeholder="Search by name or email"
            value={q}
            onChange={(e) => setQ(e.target.value)}
            className="h-8 w-full rounded-md border border-line bg-well px-2.5 text-sm outline-none focus:border-accent"
          />
          <ul className="max-h-64 divide-y divide-line overflow-y-auto rounded-md border border-line" data-testid="user-results">
            {(found.data?.data ?? []).map((u) => {
              const member = memberIds.has(u.id);
              const picked = d.users.some((x) => x.id === u.id);
              return (
                <li key={u.id}>
                  <button
                    type="button"
                    disabled={member}
                    onClick={() => set({ users: picked ? d.users.filter((x) => x.id !== u.id) : [...d.users, u] })}
                    className="flex w-full items-center justify-between px-3 py-2 text-left text-sm hover:bg-subtle disabled:cursor-default disabled:opacity-60"
                  >
                    <span>
                      <span className="block font-medium">{u.email}</span>
                      {displayName(u) !== u.email && <span className="block text-xs text-muted">{displayName(u)}</span>}
                    </span>
                    <span className="text-xs text-muted">{member ? "Already a member" : picked ? "Selected" : ""}</span>
                  </button>
                </li>
              );
            })}
            {found.data && found.data.data.length === 0 && <li className="px-3 py-2 text-sm text-muted">No users match.</li>}
          </ul>
          {errors.user_ids && <p className="text-xs text-danger">{errors.user_ids}</p>}
        </>
      )}
    </FormDialog>
  );
}
