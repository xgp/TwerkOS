package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Hostnames;
import io.phasetwo.keycloak.workos.core.migration.AppInventory;
import io.phasetwo.keycloak.workos.core.migration.ConnectionFile;
import io.phasetwo.keycloak.workos.core.migration.Cutover;
import io.phasetwo.keycloak.workos.core.migration.DirectoryTracker;
import io.phasetwo.keycloak.workos.core.migration.Migration;
import io.phasetwo.keycloak.workos.core.migration.PasswordImport;
import io.phasetwo.keycloak.workos.core.migration.SsoTracker;
import io.phasetwo.keycloak.workos.core.migration.WorkOSClient;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.keycloak.events.admin.OperationType;

/**
 * The Migration section of the admin UI (migration plan Phase 7) at {@code …/workos/dashboard/
 * migration}, and the operator API at {@code …/workos/migration} (plan §8): the same class, the same
 * service calls. Every route needs {@code manage-users} and {@code manage-realm} (plan O-7), checked
 * where the class is mounted. No answer ever carries the WorkOS key, a password hash, a private key
 * or a client secret.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardMigration {
  private final DashboardCall call;

  public DashboardMigration(DashboardCall call) {
    this.call = call;
  }

  private Migration migration() {
    return new Migration(call.ctx);
  }

  /** Maps the migration's refusals to the admin UI's error body, with their codes. */
  private Supplier<Object> guarded(Supplier<Object> op) {
    return () -> {
      try {
        return op.get();
      } catch (Migration.Refused e) {
        throw DashboardError.badRequest(e.code, e.getMessage());
      }
    };
  }

  private Response read(Supplier<Object> op) {
    return call.read(guarded(op));
  }

  private Response write(Supplier<Object> op) {
    return call.write(OperationType.UPDATE, 200, guarded(op));
  }

  private static Map<String, Object> list(List<Map<String, Object>> data) {
    return Json.obj().with("object", "list").with("data", data);
  }

  // ------------------------------------------------------------------ status, source, hostnames

  @GET
  public Response status() {
    return read(() -> migration().status());
  }

  /** Deletes a cancelled or finished migration, so another can start. */
  @DELETE
  public Response delete() {
    return call.write(
        OperationType.DELETE,
        204,
        guarded(
            () -> {
              migration().delete();
              return null;
            }));
  }

  @GET
  @Path("source")
  public Response source() {
    return read(
        () -> {
          WosMigrationEntity m = migration().row();
          return m == null
              ? Json.obj()
                  .with("object", "migration_source")
                  .with("key_stored", false)
                  .with("api_base_url", WorkOSClient.baseUrl())
              : migration().source(m);
        });
  }

  /**
   * {@code {key?, client_id?, accept_key?, new_source?, sso_host?}}: checks the key against WorkOS
   * and saves it encrypted; answers with its last four characters and fingerprint only.
   */
  @PUT
  @Path("source")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response putSource(String raw) {
    Map<String, Object> b = call.body(raw);
    return write(
        () ->
            migration()
                .putSource(
                    b.get("key") instanceof String s ? s : null,
                    b.get("client_id") instanceof String s ? s : null,
                    b.get("accept_key") instanceof Boolean x ? x : null,
                    Boolean.TRUE.equals(b.get("new_source")),
                    b.get("sso_host") instanceof String s ? s : null));
  }

  @GET
  @Path("hostnames")
  public Response hostnames() {
    return read(() -> new Hostnames(call.ctx).json());
  }

  @PUT
  @Path("hostnames")
  @Consumes(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Response putHostnames(String raw) {
    Map<String, Object> b = call.body(raw);
    return write(
        () -> {
          List<String> aliases = new ArrayList<>();
          if (b.get("aliases") instanceof List<?> l)
            for (Object x : l) aliases.add(String.valueOf(x));
          else if (b.get("aliases") != null)
            throw new IllegalArgumentException("aliases is a list of hostnames");
          return new Hostnames(call.ctx)
              .put(aliases, b.get("issuer_host") instanceof String s ? s : null);
        });
  }

  // ------------------------------------------------------------------ uploads

  /** The password CSV from WorkOS support, as the request body ({@code text/csv}). */
  @POST
  @Path("passwords")
  @Consumes({"text/csv", MediaType.TEXT_PLAIN, MediaType.APPLICATION_OCTET_STREAM})
  public Response passwords(InputStream body) {
    return write(
        () -> {
          try (BufferedReader in =
              new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            return new PasswordImport(call.ctx).upload(in);
          } catch (java.io.IOException e) {
            throw new IllegalArgumentException("the CSV could not be read");
          }
        });
  }

  @POST
  @Path("connections-file")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response connectionsFile(String raw) {
    return write(() -> new ConnectionFile(call.ctx).upload(raw));
  }

  // ------------------------------------------------------------------ data sync

  @GET
  @Path("steps")
  public Response steps() {
    return read(() -> list(migration().steps()));
  }

  /** Per-object results; {@code format=csv} for the failures CSV. */
  @GET
  @Path("items")
  @Produces({MediaType.APPLICATION_JSON, "text/csv"})
  public Response items(
      @QueryParam("status") String status,
      @QueryParam("kind") String kind,
      @QueryParam("limit") Integer limit,
      @QueryParam("format") String format) {
    if ("csv".equals(format))
      return call.read(
          guarded(
              () -> {
                StringBuilder sb = new StringBuilder("kind,workos_id,status,message\n");
                for (Map<String, Object> i :
                    migration().items(status, kind, limit == null ? 10_000 : limit))
                  sb.append(csv(i.get("kind")))
                      .append(',')
                      .append(csv(i.get("workos_id")))
                      .append(',')
                      .append(csv(i.get("status")))
                      .append(',')
                      .append(csv(i.get("message")))
                      .append('\n');
                return Response.ok(sb.toString(), "text/csv")
                    .header("Content-Disposition", "attachment; filename=\"migration-items.csv\"")
                    .header("Cache-Control", "no-store")
                    .build();
              }));
    return read(() -> list(migration().items(status, kind, limit == null ? 500 : limit)));
  }

  private static String csv(Object o) {
    String s = o == null ? "" : String.valueOf(o);
    // a leading formula character is neutralised for spreadsheets
    if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
    return s.contains(",") || s.contains("\"") || s.contains("\n")
        ? "\"" + s.replace("\"", "\"\"") + "\""
        : s;
  }

  /** Starts or re-runs the import: {@code {step?}} re-runs one step; without, every step. */
  @POST
  @Path("import")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response startImport(String raw) {
    Map<String, Object> b = call.body(raw);
    return write(
        () -> {
          migration().startImport(b.get("step") instanceof String s ? s : null);
          return migration().status();
        });
  }

  @POST
  @Path("pause")
  public Response pause() {
    return write(
        () -> {
          migration().pause();
          return migration().status();
        });
  }

  @POST
  @Path("resume")
  public Response resume() {
    return write(
        () -> {
          migration().resume();
          return migration().status();
        });
  }

  @POST
  @Path("cancel")
  public Response cancel() {
    return write(
        () -> {
          migration().cancel();
          return migration().status();
        });
  }

  @GET
  @Path("events")
  public Response events(@QueryParam("limit") Integer limit) {
    return read(() -> list(migration().events(limit == null ? 50 : limit)));
  }

  /** Skips the event the sync is stopped at. */
  @POST
  @Path("events/skip")
  public Response skipEvent() {
    return write(
        () -> {
          migration().skipFailedEvent();
          return migration().status();
        });
  }

  // ------------------------------------------------------------------ applications

  @GET
  @Path("apps")
  public Response apps() {
    return read(() -> list(new AppInventory(call.ctx).list()));
  }

  @POST
  @Path("apps")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response addApp(String raw) {
    Map<String, Object> b = call.body(raw);
    return call.write(OperationType.CREATE, 201, guarded(() -> new AppInventory(call.ctx).add(b)));
  }

  @PATCH
  @Path("apps/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response patchApp(@PathParam("id") String id, String raw) {
    Map<String, Object> b = call.body(raw);
    return write(() -> new AppInventory(call.ctx).patch(id, b));
  }

  // ------------------------------------------------------------------ SSO connections

  @GET
  @Path("connections")
  public Response connections() {
    return read(() -> list(new SsoTracker(call.ctx).list()));
  }

  @GET
  @Path("connections/{id}")
  public Response connection(@PathParam("id") String id) {
    return read(
        () -> {
          SsoTracker t = new SsoTracker(call.ctx);
          var idp = t.require(id);
          Map<String, Object> j = t.json(idp);
          j.put("message", t.message(idp));
          return j;
        });
  }

  @PATCH
  @Path("connections/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response patchConnection(@PathParam("id") String id, String raw) {
    Map<String, Object> b = call.body(raw);
    return write(() -> new SsoTracker(call.ctx).patch(id, b));
  }

  @POST
  @Path("connections/{id}/send")
  public Response send(@PathParam("id") String id) {
    return write(() -> new SsoTracker(call.ctx).send(id));
  }

  /** Sends the message for several connections: {@code {ids: [...]}}. */
  @POST
  @Path("connections/send")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response sendMany(String raw) {
    Map<String, Object> b = call.body(raw);
    return write(
        () -> {
          if (!(b.get("ids") instanceof List<?> ids) || ids.isEmpty())
            throw new Migration.Refused("invalid_ids", "ids is a non-empty list of connection IDs");
          SsoTracker t = new SsoTracker(call.ctx);
          List<Map<String, Object>> out = new ArrayList<>();
          for (Object id : ids) out.add(t.send(String.valueOf(id)));
          return list(out);
        });
  }

  // ------------------------------------------------------------------ directories

  /**
   * The directory tracker (Directory Sync plan §7.5, D-122): the directories imported from WorkOS,
   * and those the import skipped (not SCIM).
   */
  @GET
  @Path("directories")
  public Response directories() {
    return read(() -> new DirectoryTracker(call.ctx).list());
  }

  @GET
  @Path("directories/{id}")
  public Response directory(@PathParam("id") String id) {
    return read(
        () -> {
          DirectoryTracker t = new DirectoryTracker(call.ctx);
          return t.detail(t.require(id));
        });
  }

  /**
   * {@code {group_ids}}: confirms group-to-role mappings inferred from the imported memberships
   * (Directory Sync plan §7.1, D-123); answers the directory with {@code memberships_updated}.
   */
  @POST
  @Path("directories/{id}/role-mappings")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response confirmDirectoryRoles(@PathParam("id") String id, String raw) {
    Map<String, Object> b = call.body(raw);
    return write(() -> new DirectoryTracker(call.ctx).confirmRoles(id, b));
  }

  @PATCH
  @Path("directories/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response patchDirectory(@PathParam("id") String id, String raw) {
    Map<String, Object> b = call.body(raw);
    return write(() -> new DirectoryTracker(call.ctx).patch(id, b));
  }

  @POST
  @Path("directories/{id}/send")
  public Response sendDirectory(@PathParam("id") String id) {
    return write(() -> new DirectoryTracker(call.ctx).send(id));
  }

  /**
   * {@code {value}}: the IdP's WorkOS token, entered by the operator (plan §7.3 method 1, D-120):
   * checked against WorkOS before it is stored, as {@code POST /dashboard/directories/{id}/tokens}
   * does; answers the tracker row, never the value.
   */
  @POST
  @Path("directories/{id}/token")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response directoryToken(@PathParam("id") String id, String raw) {
    Map<String, Object> b = call.body(raw);
    return call.write(
        OperationType.CREATE,
        201,
        guarded(
            () -> {
              DirectoryTracker t = new DirectoryTracker(call.ctx);
              DirectoryTracker.Migrated m = t.require(id);
              DashboardDirectories.enterToken(
                  call.ctx, new Directories(call.ctx), m.org().getId(), b);
              return t.json(m);
            }));
  }

  // ------------------------------------------------------------------ cutover

  @GET
  @Path("cutover")
  public Response cutover() {
    return read(() -> new Cutover(call.ctx).view());
  }

  @PUT
  @Path("cutover")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response putCutover(String raw) {
    Map<String, Object> b = call.body(raw);
    return write(() -> new Cutover(call.ctx).put(b));
  }

  @POST
  @Path("cutover/start")
  public Response startCutover() {
    return write(() -> new Cutover(call.ctx).start());
  }

  @POST
  @Path("cutover/resend-invitations")
  public Response resendInvitations() {
    return write(() -> new Cutover(call.ctx).resendInvitations());
  }

  @POST
  @Path("finish")
  public Response finish() {
    return write(() -> new Cutover(call.ctx).finish());
  }
}
