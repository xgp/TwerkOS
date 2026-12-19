import { useState } from "react";
import { useNavigate } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, FormDialog, SelectField, StatusBadge, TextField } from "../../../ui";
import { Can } from "../../permissions";
import { check, formatDateTime, useEnvApi, useWrite } from "../../api";
import type { OrganizationDetail } from "../organizations/queries";
import { TYPE_LABEL, count, directoryState, dirKeys, type Directory } from "./directory";

/**
 * The Directory Sync card of an organization's Features tab (plan §8.1): the directory's name, type,
 * state, counts and last request, or "Set up" to make one in TwerkOS. An IT contact can set one up
 * through a setup link with Directory Sync (the IT contact card, P5.4).
 */
export function DirectorySyncCard({ org }: { org: OrganizationDetail }) {
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const [creating, setCreating] = useState(false);
  const key = dirKeys.ofOrg(realm, org.id);
  const dir = useQuery({
    queryKey: key,
    enabled: !!realm,
    queryFn: async () => {
      const r = await api.GET("/dashboard/organizations/{id}/directory", { params: { path: { id: org.id } } });
      // 404: the organization has no directory
      return r.response.status === 404 ? null : check(r);
    },
  });
  const create = useWrite(async (body: { name: string; type: Directory["type"] }) => check(await api.POST("/dashboard/organizations/{id}/directory", { params: { path: { id: org.id } }, body })), {
    invalidate: [key],
    success: "Directory created",
  });
  const d = dir.data;
  const state = d ? directoryState(d) : null;
  return (
    <>
      <Card
        title="Directory Sync"
        badge={state && <StatusBadge tone={state.tone}>{state.label}</StatusBadge>}
        description={
          dir.isPending
            ? "Loading…"
            : dir.isError
              ? <span className="text-danger">{dir.error.message}</span>
              : d
                ? `Users and groups are provisioned through ${d.name} (${TYPE_LABEL[d.type] ?? d.type}).`
                : "Invite an IT contact to set up a SCIM directory in the Admin Portal, or set it up manually, so that this organization's identity provider provisions its users and groups."
        }
        actions={
          d ? (
            <Button size="sm" onClick={() => navigate(`/${envId}/directories/${d.id}`)} data-testid="view-directory">
              View directory
            </Button>
          ) : (
            !dir.isPending &&
            !dir.isError && (
              <Can permission="manage_identity_providers">
                <Button size="sm" onClick={() => setCreating(true)} data-testid="set-up-directory">
                  Set up
                </Button>
              </Can>
            )
          )
        }
        rows={
          d
            ? [
                ["Users", <span key="u" data-testid="directory-user-count">{count(d.user_count, "user")}</span>],
                ["Groups", <span key="g" data-testid="directory-group-count">{count(d.group_count, "group")}</span>],
                ["Last request", <span key="l" className="text-muted">{formatDateTime(d.last_request_at)}</span>],
              ]
            : undefined
        }
      />
      <FormDialog
        open={creating}
        onOpenChange={setCreating}
        title="Set up Directory Sync"
        description="The directory starts unlinked. Generate a bearer token on its page and give it, with the endpoint URL, to the identity provider."
        initial={{ name: org.name, type: "generic scim v2.0" as Directory["type"] }}
        alwaysSavable
        saveLabel="Create directory"
        onSave={async (v) => {
          const made = await create.mutateAsync(v);
          navigate(`/${envId}/directories/${made.id}`);
        }}
      >
        {(v, set, errors) => (
          <>
            <TextField label="Name" value={v.name} onChange={(e) => set({ ...v, name: e.target.value })} error={errors.name} data-testid="directory-name" />
            <SelectField
              label="Directory provider"
              value={v.type}
              onChange={(e) => set({ ...v, type: e.target.value as Directory["type"] })}
              options={Object.entries(TYPE_LABEL).map(([value, label]) => ({ value, label }))}
              error={errors.type}
              data-testid="directory-type-select"
            />
          </>
        )}
      </FormDialog>
    </>
  );
}
