import { useQuery } from "@tanstack/react-query";
import { FormDialog, SelectField } from "../../../ui";
import { check, useEnvApi } from "../../api";

/**
 * Configure manually (dashboard spec §4.10, implementation spec 5.7): pick the identity provider and
 * protocol; the server makes a one-time Admin Portal link that opens Phase Two's SSO wizard at that
 * provider for this organization, in a new tab.
 */
export function ConfigureManuallyDialog({ orgId, orgName, onClose }: { orgId: string; orgName: string; onClose: () => void }) {
  const { api, realm } = useEnvApi();
  const providers = useQuery({ queryKey: ["connection-providers", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/connections/providers")) });
  const options = (providers.data?.data ?? []).flatMap((p) =>
    p.protocols.map((proto) => ({ value: `${p.id}/${proto}`, label: p.protocols.length > 1 || proto === "oidc" ? `${p.name} ${proto === "saml" ? "SAML" : "OIDC"}` : p.name })),
  );
  return (
    <FormDialog
      open
      onOpenChange={(o) => !o && onClose()}
      title="Add connection"
      description={`Connect an identity provider for Single Sign-On to ${orgName}. The setup wizard opens in a new tab; the connection appears here once it is saved there.`}
      initial={{ choice: "" }}
      saveLabel="Open setup wizard"
      onSave={async (v) => {
        const [provider, protocol] = v.choice.split("/");
        // opened before the request, so the browser treats it as the click's own window
        const tab = window.open("about:blank", "_blank");
        try {
          const r = check(
            await api.POST("/dashboard/organizations/{id}/connections/setup", {
              params: { path: { id: orgId } },
              body: { provider: provider!, protocol: protocol as "saml" | "oidc" },
            }),
          );
          if (tab) {
            tab.opener = null;
            tab.location.href = r.link;
          } else window.open(r.link, "_blank", "noopener");
        } catch (e) {
          tab?.close();
          throw e;
        }
      }}
    >
      {(d, set, errors) => (
        <SelectField
          label="Identity Provider"
          value={d.choice}
          onChange={(e) => set({ choice: e.target.value })}
          options={[{ value: "", label: "Select an identity provider" }, ...options]}
          error={errors.provider}
          data-testid="idp-select"
        />
      )}
    </FormDialog>
  );
}
