package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.events.admin.OperationType;

/**
 * Invitations of the environment (the Users page's Invitations tab): list, invite, and by ID resend
 * and revoke (pending only; otherwise 400 as the WorkOS API answers).
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardInvitations {
  private final DashboardCall call;

  public DashboardInvitations(DashboardCall call) {
    this.call = call;
  }

  /** Newest first; {@code search} is an exact email, {@code organization_id} narrows to one organization. */
  @GET
  public Response list(
      @QueryParam("search") String search,
      @QueryParam("organization_id") String organizationId,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    call.permissions.requireViewUsers();
    return call.read(
        () -> {
          Invitations inv = new Invitations(call.ctx);
          Directory dir = new Directory(call.ctx);
          OrganizationModel o =
              organizationId == null || organizationId.isBlank()
                  ? null
                  : dir.requireOrg(organizationId);
          String email = search == null || search.isBlank() ? null : search.trim().toLowerCase();
          return call.page(
              inv.source(email, o),
              i -> {
                Map<String, Object> j = DashboardOrganizations.withoutToken(inv.json(i));
                OrganizationModel org =
                    i.getOrgId() == null
                        ? null
                        : dir.orgs().getOrganizationById(call.realm, i.getOrgId());
                j.put("organization_name", org == null ? null : dir.orgName(org));
                return j;
              },
              limit,
              before,
              after,
              order);
        });
  }

  /** Invite user at the environment level: an email and an optional organization, no role (as WorkOS). */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response invite(String raw) {
    call.permissions.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          String email = b.get("email") instanceof String s ? s.trim().toLowerCase() : "";
          if (!Users.validEmail(email))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError(
                        "email", "invalid", "Enter a valid email address")));
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("email", email);
          if (b.get("organization_id") instanceof String o && !o.isBlank())
            in.put("organization_id", o);
          return DashboardOrganizations.withoutToken(new Invitations(call.ctx).send(in));
        });
  }

  @POST
  @Path("{id}/resend")
  public Response resend(@PathParam("id") String id) {
    call.permissions.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> DashboardOrganizations.withoutToken(new Invitations(call.ctx).resend(id)));
  }

  @POST
  @Path("{id}/revoke")
  public Response revoke(@PathParam("id") String id) {
    call.permissions.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> DashboardOrganizations.withoutToken(new Invitations(call.ctx).revoke(id)));
  }
}
