package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import io.restassured.path.json.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Admin UI step 3: organizations, domains, policies, JIT, members, invitations and setup links
 * through {@code /dashboard/organizations}, and the sign-in rules the policies drive (D-14
 * replaced). SSO JIT through a real connection is in the acceptance suite (providers P7), which has
 * the stand-in corporate IdP.
 */
class DashboardOrganizationsTest extends AbstractDashboardTest {
  private List<String> memberOrgs(Env env, String userId) {
    return workos(env, "user_management/organization_memberships")
        .queryParam("user_id", userId)
        .queryParam("statuses", "active")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("data.organization_id");
  }

  private List<String> eventNames(Env env) {
    return workos(env, "events")
        .queryParam(
            "events",
            "organization.created,organization.updated,organization_domain.created,organization_domain.deleted,organization_membership.created,organization_membership.updated,organization_membership.deleted,invitation.created,invitation.resent,invitation.revoked,organization.deleted")
        .queryParam("limit", 100)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("data.event");
  }

  // ------------------------------------------------------------------ CRUD, validation, events

  @Test
  void createEditMetadataAndDeleteWithConfirmation() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    JsonPath org = createOrg(admin, env, "Org " + t, "org-" + t + ".com");
    String id = org.getString("id");
    assertThat(id, startsWith("org_"));
    assertThat(org.getString("domains[0].state"), is("verified"));
    assertThat(org.getList("domain_policy.included_domains"), contains("org-" + t + ".com"));
    assertThat(org.getBoolean("domain_policy.auto_membership"), is(false));
    assertThat(org.getBoolean("jit.sso_jit"), is(true));
    assertThat(org.getBoolean("organization_policy.guest_sso_required"), is(false));

    // domain validation: field errors under the field
    JsonPath bad =
        dashboard(admin, env.realm(), "organizations")
            .body(Map.of("name", "", "domain", "acme.test"))
            .post()
            .then()
            .statusCode(422)
            .extract()
            .jsonPath();
    assertThat(bad.getList("errors.field"), containsInAnyOrder("name", "domain"));
    assertThat(bad.getList("errors.code"), hasItem("reserved_domain"));
    dashboard(admin, env.realm(), "organizations/" + id + "/domains")
        .body(Map.of("domains", List.of("gmail.com")))
        .post()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("domains.0"))
        .body("errors[0].code", is("consumer_domain"));

    dashboard(admin, env.realm(), "organizations/" + id)
        .body(Map.of("name", "Renamed " + t, "external_id", "ext-" + t))
        .put()
        .then()
        .statusCode(200)
        .body("name", is("Renamed " + t))
        .body("external_id", is("ext-" + t));

    dashboard(admin, env.realm(), "organizations/" + id + "/metadata")
        .body(Map.of("metadata", Map.of("tier", "gold", "region", "eu")))
        .put()
        .then()
        .statusCode(200)
        .body("metadata.tier", is("gold"));
    dashboard(admin, env.realm(), "organizations/" + id + "/metadata")
        .body(Map.of("metadata", Map.of("tier", "silver")))
        .put()
        .then()
        .statusCode(200)
        .body("metadata.region", nullValue())
        .body("metadata.tier", is("silver"));
    Map<String, String> eleven = new java.util.HashMap<>();
    for (int i = 0; i < 11; i++) eleven.put("k" + i, "v");
    dashboard(admin, env.realm(), "organizations/" + id + "/metadata")
        .body(Map.of("metadata", eleven))
        .put()
        .then()
        .statusCode(422);

    // list and search
    createOrg(admin, env, "Other " + t, null);
    JsonPath list =
        dashboard(admin, env.realm(), "organizations")
            .queryParam("search", "renamed " + t)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(list.getList("data.id"), contains(id));
    assertThat(list.getInt("data[0].user_count"), is(0));

    // delete needs the phrase in the body
    dashboard(admin, env.realm(), "organizations/" + id)
        .body(Map.of("confirm", "delete"))
        .delete()
        .then()
        .statusCode(400)
        .body("code", is("confirmation_required"));
    dashboard(admin, env.realm(), "organizations/" + id)
        .body(Map.of("confirm", "DELETE ORGANIZATION"))
        .delete()
        .then()
        .statusCode(204);
    dashboard(admin, env.realm(), "organizations/" + id).get().then().statusCode(404);

    assertThat(
        eventNames(env),
        hasItems(
            "organization.created",
            "organization_domain.created",
            "organization.updated",
            "organization.deleted"));
    // every write is an admin event under workos/dashboard
    List<String> paths =
        getAdminEvents(env.realm()).then().extract().jsonPath().getList("resourcePath");
    assertThat(paths, hasItem("workos/dashboard/organizations/" + id + "/metadata"));
  }

  @Test
  void domainsAreAddedVerifiedAndDeletedWithConfirmation() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    String id = createOrg(admin, env, "Org " + t, null).getString("id");
    JsonPath org =
        dashboard(admin, env.realm(), "organizations/" + id + "/domains")
            .body(Map.of("domains", List.of("a-" + t + ".com", "B-" + t + ".com")))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertThat(org.getList("domains.state"), contains("verified", "verified"));
    String domainId = org.getString("domains[0].id");
    // the WorkOS API sees the same verified domain
    workos(env, "organization_domains/" + domainId)
        .get()
        .then()
        .statusCode(200)
        .body("state", is("verified"));
    // a second organization cannot add a domain this one verified (uniqueness on)
    String other = createOrg(admin, env, "Other " + t, null).getString("id");
    dashboard(admin, env.realm(), "organizations/" + other + "/domains")
        .body(Map.of("domains", List.of("a-" + t + ".com")))
        .post()
        .then()
        .statusCode(409)
        .body("code", is("domain_verified_by_another_organization"));
    dashboard(admin, env.realm(), "organizations/" + id + "/domains/" + domainId)
        .body(Map.of("confirm", "DELETE"))
        .delete()
        .then()
        .statusCode(400);
    dashboard(admin, env.realm(), "organizations/" + id + "/domains/" + domainId)
        .body(Map.of("confirm", "DELETE DOMAIN"))
        .delete()
        .then()
        .statusCode(200)
        .body("domains.domain", contains("b-" + t + ".com"));
  }

  // ------------------------------------------------------------------ permissions

  @Test
  void aSupportViewerReadsAndCannotWrite() {
    Env env = environment();
    String t = tag();
    String id = createOrg(getAdminAccessToken(), env, "Org " + t, null).getString("id");
    String viewer = supportViewer(env.realm());
    dashboard(viewer, env.realm(), "organizations").get().then().statusCode(200);
    dashboard(viewer, env.realm(), "organizations/" + id).get().then().statusCode(200);
    dashboard(viewer, env.realm(), "organizations/" + id + "/members").get().then().statusCode(200);
    dashboard(viewer, env.realm(), "organizations")
        .body(Map.of("name", "x"))
        .post()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "organizations/" + id + "/jit")
        .body(Map.of("sso_jit", false))
        .put()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "organizations/" + id + "/invitations")
        .body(Map.of("email", "x-" + t + "@example.com"))
        .post()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "organizations/" + id)
        .body(Map.of("confirm", "DELETE ORGANIZATION"))
        .delete()
        .then()
        .statusCode(403);
    // Support manages users and organizations
    String support = support(env.realm());
    dashboard(support, env.realm(), "organizations/" + id + "/organization-policy")
        .body(
            Map.of("domain_sso_required", false, "guest_sso_required", false, "mfa_required", true))
        .put()
        .then()
        .statusCode(200)
        .body("organization_policy.mfa_required", is(true));
    dashboard(null, env.realm(), "organizations").get().then().statusCode(401);
  }

  // ------------------------------------------------------------------ policies and sign-in

  @Test
  void domainPolicyConflictAndMethodValidation() {
    Env env = environment();
    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("domain-uniqueness", "off")))
        .put()
        .then()
        .statusCode(204);
    String admin = getAdminAccessToken();
    String t = tag();
    String domain = "shared-" + t + ".com";
    String a = createOrg(admin, env, "A " + t, domain).getString("id");
    String b = createOrg(admin, env, "B " + t, domain).getString("id");
    Map<String, Object> policy =
        Map.of(
            "included_domains",
            List.of(domain),
            "mfa_required",
            false,
            "auto_membership",
            true,
            "allowed_methods",
            List.of("email-password", "magic-auth"));
    // A includes it by default, so B cannot
    dashboard(admin, env.realm(), "organizations/" + b + "/domain-policy")
        .body(policy)
        .put()
        .then()
        .statusCode(409)
        .body("code", is("domain_policy_conflict"));
    // A drops it; then B may take it, and A may not take it back
    dashboard(admin, env.realm(), "organizations/" + a + "/domain-policy")
        .body(
            Map.of(
                "included_domains",
                List.of(),
                "mfa_required",
                false,
                "auto_membership",
                false,
                "allowed_methods",
                List.of("email-password")))
        .put()
        .then()
        .statusCode(200)
        .body("domain_policy.included_domains", empty());
    dashboard(admin, env.realm(), "organizations/" + b + "/domain-policy")
        .body(policy)
        .put()
        .then()
        .statusCode(200)
        .body("domain_policy.allowed_methods", contains("email-password", "magic-auth"))
        .body("domain_policy.mfa_required", is(false));
    dashboard(admin, env.realm(), "organizations/" + a + "/domain-policy")
        .body(policy)
        .put()
        .then()
        .statusCode(409);
    // methods: SSO needs a connection; unknown slugs and an empty list are refused
    dashboard(admin, env.realm(), "organizations/" + b + "/domain-policy")
        .body(
            Map.of(
                "included_domains",
                List.of(domain),
                "mfa_required",
                true,
                "auto_membership",
                true,
                "allowed_methods",
                List.of("sso")))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("allowed_methods"));
    dashboard(admin, env.realm(), "organizations/" + b + "/domain-policy")
        .body(
            Map.of(
                "included_domains",
                List.of(domain),
                "mfa_required",
                true,
                "auto_membership",
                true,
                "allowed_methods",
                List.of("carrier-pigeon")))
        .put()
        .then()
        .statusCode(422);
    // a domain that is not the organization's is refused
    dashboard(admin, env.realm(), "organizations/" + b + "/domain-policy")
        .body(
            Map.of(
                "included_domains",
                List.of("elsewhere-" + t + ".com"),
                "mfa_required",
                false,
                "auto_membership",
                true,
                "allowed_methods",
                List.of("email-password")))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("included_domains"));
  }

  @Test
  void automaticMembershipOnAndOff() {
    Env env = environment();
    String clientId = application(env);
    String admin = getAdminAccessToken();
    String t = tag();
    String domain = "auto-" + t + ".com";
    String org = createOrg(admin, env, "Auto " + t, domain).getString("id");

    // off (the default): signing in creates no membership
    String first = apiUser(env, "first@" + domain);
    passwordSignIn(env, clientId, "first@" + domain).then().statusCode(200);
    assertThat(memberOrgs(env, first), empty());

    // on: the next sign-in of a verified user of the domain joins with the default role
    Map<String, Object> on =
        Map.of(
            "included_domains",
            List.of(domain),
            "mfa_required",
            false,
            "auto_membership",
            true,
            "allowed_methods",
            List.of("email-password", "magic-auth", "passkey"));
    dashboard(admin, env.realm(), "organizations/" + org + "/domain-policy")
        .body(on)
        .put()
        .then()
        .statusCode(200);
    JsonPath signedIn =
        passwordSignIn(env, clientId, "first@" + domain)
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(signedIn.getString("organization_id"), is(org));
    assertThat(memberOrgs(env, first), contains(org));
    JsonPath members =
        dashboard(admin, env.realm(), "organizations/" + org + "/members")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(members.getString("data[0].role.slug"), is("member"));
    assertThat(members.getString("data[0].status"), is("active"));

    // a domain left out of the policy does not auto-join
    dashboard(admin, env.realm(), "organizations/" + org + "/domain-policy")
        .body(
            Map.of(
                "included_domains",
                List.of(),
                "mfa_required",
                false,
                "auto_membership",
                true,
                "allowed_methods",
                List.of("email-password")))
        .put()
        .then()
        .statusCode(200);
    String second = apiUser(env, "second@" + domain);
    passwordSignIn(env, clientId, "second@" + domain).then().statusCode(200);
    assertThat(memberOrgs(env, second), empty());
    assertThat(eventNames(env), hasItem("organization_membership.created"));
  }

  @Test
  void guestAndDomainSsoRequired() {
    Env env = environment();
    String clientId = application(env);
    String admin = getAdminAccessToken();
    String t = tag();
    String domain = "sso-" + t + ".com";
    String org = createOrg(admin, env, "Sso " + t, domain).getString("id");
    // a connection owned by the organization (home IdP discovery's organization key)
    String p2Id =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + env.realm() + "/orgs")
            .queryParam("search", "Sso " + t)
            .auth()
            .oauth2(admin)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("[0].id");
    org.keycloak.representations.idm.IdentityProviderRepresentation idp =
        new org.keycloak.representations.idm.IdentityProviderRepresentation();
    idp.setAlias("idp-" + t);
    idp.setProviderId("oidc");
    idp.setEnabled(true);
    idp.setHideOnLogin(true);
    idp.setConfig(
        Map.of(
            "authorizationUrl", "https://idp.invalid/auth",
            "tokenUrl", "https://idp.invalid/token",
            "clientId", "x",
            "clientSecret", "x",
            "home.idp.discovery.org", p2Id));
    keycloak.realms().realm(env.realm()).identityProviders().create(idp).close();

    String member = apiUser(env, "member@" + domain);
    String guest = apiUser(env, "guest-" + t + "@elsewhere.com");
    for (String u : List.of(member, guest))
      workos(env, "user_management/organization_memberships")
          .body(Map.of("user_id", u, "organization_id", org))
          .post()
          .then()
          .statusCode(201);

    // nothing required: both sign in with a password into the organization
    passwordSignIn(env, clientId, "member@" + domain).then().statusCode(200);
    passwordSignIn(env, clientId, "guest-" + t + "@elsewhere.com").then().statusCode(200);

    // guests must use SSO; domain members need not
    dashboard(admin, env.realm(), "organizations/" + org + "/organization-policy")
        .body(
            Map.of("domain_sso_required", false, "guest_sso_required", true, "mfa_required", false))
        .put()
        .then()
        .statusCode(200);
    passwordSignIn(env, clientId, "member@" + domain).then().statusCode(200);
    passwordSignIn(env, clientId, "guest-" + t + "@elsewhere.com")
        .then()
        .statusCode(400)
        .body("error", is("sso_required"));

    // domain members must use SSO; guests need not
    dashboard(admin, env.realm(), "organizations/" + org + "/organization-policy")
        .body(
            Map.of("domain_sso_required", true, "guest_sso_required", false, "mfa_required", false))
        .put()
        .then()
        .statusCode(200);
    passwordSignIn(env, clientId, "member@" + domain)
        .then()
        .statusCode(400)
        .body("error", is("sso_required"));
    passwordSignIn(env, clientId, "guest-" + t + "@elsewhere.com").then().statusCode(200);

    // JIT off is stored and shown (the sign-in through the connection is in the acceptance suite)
    dashboard(admin, env.realm(), "organizations/" + org + "/jit")
        .body(Map.of("sso_jit", false))
        .put()
        .then()
        .statusCode(200)
        .body("jit.sso_jit", is(false))
        .body("connections[0].state", is("active"));
  }

  @Test
  void legacyRequireSsoAttributeIsReadOnce() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    // an organization made in Phase Two with the legacy attribute, first seen afterwards
    given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + env.realm() + "/orgs")
        .auth()
        .oauth2(admin)
        .contentType("application/json")
        .body(
            Map.of(
                "name",
                "Legacy " + t,
                "displayName",
                "Legacy " + t,
                "attributes",
                Map.of("workos.require_sso", List.of("true"))))
        .post()
        .then()
        .statusCode(201);
    JsonPath list =
        dashboard(admin, env.realm(), "organizations")
            .queryParam("search", "Legacy " + t)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    String id = list.getString("data[0].id");
    dashboard(admin, env.realm(), "organizations/" + id)
        .get()
        .then()
        .statusCode(200)
        .body("organization_policy.domain_sso_required", is(true))
        .body("organization_policy.guest_sso_required", is(true));
    // from now on the policy is the only source
    dashboard(admin, env.realm(), "organizations/" + id + "/organization-policy")
        .body(
            Map.of(
                "domain_sso_required", false, "guest_sso_required", false, "mfa_required", false))
        .put()
        .then()
        .statusCode(200);
    dashboard(admin, env.realm(), "organizations/" + id)
        .get()
        .then()
        .body("organization_policy.domain_sso_required", is(false));
  }

  // ------------------------------------------------------------------ members and invitations

  @Test
  void membersInvitationsAndPendingRows() {
    Env env = environment();
    application(env);
    String admin = getAdminAccessToken();
    String t = tag();
    String org = createOrg(admin, env, "Members " + t, null).getString("id");

    // invite an address with no account: a pending row, built from the invitation (D-31)
    JsonPath inv =
        dashboard(admin, env.realm(), "organizations/" + org + "/invitations")
            .body(Map.of("email", "new-" + t + "@example.com"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String invitationId = inv.getString("id");
    assertThat(inv.getString("state"), is("pending"));
    assertThat(inv.getString("token"), nullValue());
    dashboard(admin, env.realm(), "organizations/" + org + "/invitations")
        .body(Map.of("email", "new-" + t + "@example.com"))
        .post()
        .then()
        .statusCode(400)
        .body("code", is("email_already_invited_to_organization"));
    JsonPath rows =
        dashboard(admin, env.realm(), "organizations/" + org + "/members")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(rows.getList("data.status"), contains("pending"));
    assertThat(rows.getString("data[0].email"), is("new-" + t + "@example.com"));
    assertThat(rows.getString("data[0].user"), nullValue());
    assertThat(rows.getString("data[0].invitation_id"), is(invitationId));

    dashboard(admin, env.realm(), "invitations/" + invitationId + "/resend")
        .post()
        .then()
        .statusCode(200)
        .body("state", is("pending"));
    dashboard(admin, env.realm(), "invitations/" + invitationId + "/revoke")
        .post()
        .then()
        .statusCode(200)
        .body("state", is("revoked"));
    dashboard(admin, env.realm(), "invitations/" + invitationId + "/revoke")
        .post()
        .then()
        .statusCode(400);
    assertThat(
        dashboard(admin, env.realm(), "organizations/" + org + "/members")
            .queryParam("statuses", "pending")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data"),
        empty());

    // add existing users: active, default role; edit role; deactivate; reactivate; remove
    workos(env, "authorization/roles")
        .body(Map.of("slug", "admin", "name", "Admin"))
        .post()
        .then()
        .statusCode(201);
    String u1 = apiUser(env, "one-" + t + "@example.com");
    String u2 = apiUser(env, "two-" + t + "@example.com");
    JsonPath added =
        dashboard(admin, env.realm(), "organizations/" + org + "/members")
            .body(Map.of("user_ids", List.of(u1, u2)))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertThat(added.getList("data.status"), contains("active", "active"));
    assertThat(added.getList("data.role.slug"), contains("member", "member"));
    String m1 = added.getString("data[0].id");
    // adding again skips existing members
    dashboard(admin, env.realm(), "organizations/" + org + "/members")
        .body(Map.of("user_ids", List.of(u1)))
        .post()
        .then()
        .statusCode(201)
        .body("data", empty());
    dashboard(admin, env.realm(), "organizations/" + org + "/members/" + m1)
        .body(Map.of("role_slugs", List.of("admin")))
        .put()
        .then()
        .statusCode(200)
        .body("role.slug", is("admin"));
    dashboard(admin, env.realm(), "organizations/" + org + "/members/" + m1 + "/deactivate")
        .post()
        .then()
        .statusCode(200)
        .body("status", is("inactive"));
    dashboard(admin, env.realm(), "organizations/" + org + "/members/" + m1 + "/reactivate")
        .post()
        .then()
        .statusCode(200)
        .body("status", is("active"));
    JsonPath search =
        dashboard(admin, env.realm(), "organizations/" + org + "/members")
            .queryParam("search", "two-" + t)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(search.getList("data.user.id"), contains(u2));
    assertThat(search.getList("data[0].user.authentication_methods"), hasItem("email-password"));
    assertThat(search.getString("data[0].user.status"), is("inactive"));
    dashboard(admin, env.realm(), "organizations/" + org + "/members/" + m1)
        .delete()
        .then()
        .statusCode(204);
    // a membership of another organization is not reachable through this one
    String other = createOrg(admin, env, "Other " + t, null).getString("id");
    String m2 = added.getString("data[1].id");
    dashboard(admin, env.realm(), "organizations/" + other + "/members/" + m2 + "/deactivate")
        .post()
        .then()
        .statusCode(404);

    // invitation of an existing user: their pending membership
    dashboard(admin, env.realm(), "organizations/" + other + "/invitations")
        .body(Map.of("email", "one-" + t + "@example.com", "role_slug", "admin"))
        .post()
        .then()
        .statusCode(201);
    JsonPath pending =
        dashboard(admin, env.realm(), "organizations/" + other + "/members")
            .get()
            .then()
            .extract()
            .jsonPath();
    assertThat(pending.getList("data.status"), contains("pending"));
    assertThat(pending.getString("data[0].user.id"), is(u1));
    assertThat(pending.getString("data[0].role.slug"), is("admin"));
    // removing the pending row revokes the invitation
    dashboard(
            admin,
            env.realm(),
            "organizations/" + other + "/members/" + pending.getString("data[0].id"))
        .delete()
        .then()
        .statusCode(204);
    assertThat(
        eventNames(env),
        hasItems(
            "invitation.created",
            "invitation.resent",
            "invitation.revoked",
            "organization_membership.created",
            "organization_membership.updated",
            "organization_membership.deleted"));

    // roles a member can hold
    JsonPath roles =
        dashboard(admin, env.realm(), "organizations/" + org + "/roles")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(roles.getList("data.slug"), hasItems("member", "admin"));
    assertThat(roles.getBoolean("multiple_roles"), is(true));
  }

  @Test
  void setupLinkIsShownOnceAndRevocable() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    String org = createOrg(admin, env, "Setup " + t, null).getString("id");
    dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
        .get()
        .then()
        .statusCode(200)
        .body("state", is("none"));
    dashboard(admin, env.realm(), "organizations/" + org + "/setup-link/invite")
        .body(Map.of("email", "it@example.com"))
        .post()
        .then()
        .statusCode(400)
        .body("code", is("setup_link_missing"));
    JsonPath created =
        dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
            .body(Map.of("intents", List.of("sso", "domain_verification")))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertThat(
        created.getString("link"), startsWith("http://" + env.host() + ":8080/portal/launch/"));
    assertThat(created.getList("intents"), contains("sso", "domain_verification"));
    // later reads never show the link
    JsonPath read =
        dashboard(admin, env.realm(), "organizations/" + org)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(read.getString("setup_link.state"), is("active"));
    assertThat(read.getString("setup_link.link"), nullValue());
    dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
        .body(Map.of("intents", List.of("sso")))
        .post()
        .then()
        .statusCode(409)
        .body("code", is("setup_link_exists"));
    dashboard(admin, env.realm(), "organizations/" + org + "/setup-link/invite")
        .body(Map.of("email", "it@example.com"))
        .post()
        .then()
        .statusCode(200);
    // the link offers a choice of features, and keeps working until revoked
    String path = created.getString("link").replaceFirst("^http://[^/]+/", "");
    String page = workos(env.host(), null, path).get().then().statusCode(200).extract().asString();
    assertThat(page.contains("Single Sign-On"), is(true));
    assertThat(page.contains("Domain Verification"), is(true));
    workos(env.host(), null, path).get().then().statusCode(200);
    dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
        .delete()
        .then()
        .statusCode(204);
    workos(env.host(), null, path).get().then().statusCode(400);
    // the admin event does not carry the link
    String events = getAdminEvents(env.realm()).then().extract().asString();
    assertThat(events.contains("/portal/launch/"), is(false));
    assertThat(
        getAdminEvents(env.realm()).then().extract().jsonPath().getList("resourcePath"),
        not(empty()));
  }

  private static io.restassured.specification.RequestSpecification given() {
    return io.restassured.RestAssured.given();
  }
}
