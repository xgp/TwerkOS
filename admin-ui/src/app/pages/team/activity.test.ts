import { describe, expect, it } from "vitest";
import { activityAction } from "./activity";

describe("activity action names", () => {
  it("maps dashboard writes to WorkOS's observed names", () => {
    expect(activityAction("CREATE", "workos/dashboard/organizations")).toBe("user.created_organization");
    expect(activityAction("CREATE", "workos/dashboard/organizations/org_1/domains")).toBe("user.added_organization_domain");
    expect(activityAction("DELETE", "workos/dashboard/organizations/org_1/domains/od_1")).toBe("user.deleted_organization_domain");
    expect(activityAction("CREATE", "workos/dashboard/api-keys")).toBe("user.created_api_key");
    expect(activityAction("CREATE", "workos/dashboard/webhooks")).toBe("user.created_webhook_endpoint");
    expect(activityAction("DELETE", "workos/dashboard/webhooks/we_1")).toBe("user.deleted_webhook_endpoint");
    expect(activityAction("CREATE", "workos/dashboard/organizations/org_1/invitations")).toBe("user.sent_authkit_invitation");
    expect(activityAction("CREATE", "workos/dashboard/organizations/org_1/setup-link")).toBe("user.created_portal_setup_link");
    expect(activityAction("ACTION", "workos/dashboard/organizations/org_1/connections/setup")).toBe("user.created_connection");
    expect(activityAction("UPDATE", "workos/dashboard/settings/mfa")).toBe("user.updated_authkit_settings");
    expect(activityAction("UPDATE", "workos/dashboard/applications/client_1/redirects")).toBe("user.updated_redirect_uris");
    expect(activityAction("CREATE", "workos/dashboard/invitations")).toBe("user.sent_authkit_invitation");
    expect(activityAction("ACTION", "workos/dashboard/something-new/x")).toBe("user.action_something_new");
  });
  it("names team and environment actions", () => {
    expect(activityAction("CREATE", "workos/team/members")).toBe("user.invited_team_members");
    expect(activityAction("UPDATE", "workos/team/members/u1/role")).toBe("user.changed_team_member_role");
    expect(activityAction("CREATE", "workos/environments")).toBe("user.created_environment");
  });
  it("names Keycloak's own admin events by operation and type", () => {
    expect(activityAction("UPDATE", "users/abc", "USER")).toBe("keycloak.update_user");
    expect(activityAction("CREATE", "clients", "CLIENT")).toBe("keycloak.create_client");
  });
});
