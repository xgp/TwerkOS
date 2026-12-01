package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Assets;
import io.phasetwo.keycloak.workos.core.Branding;
import io.phasetwo.keycloak.workos.email.WorkOSEmailTemplateProviderFactory;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.UserModel;
import org.keycloak.storage.adapter.InMemoryUserAdapter;

/**
 * Branding in the admin UI (dashboard spec §10, implementation spec §6): the branding JSON with the
 * display name, image uploads to the asset store, reset, and a server-side email preview through
 * the same template provider and attributes builder that send the real emails. The Settings area of
 * §2.2.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardBranding {
  /** The templates the email preview can render, with their subject keys. */
  static final Map<String, String> PREVIEWS =
      Map.of(
          "workos-invitation.ftl", "workosInvitationSubject",
          "workos-code.ftl", "workosMagicAuthSubject",
          "workos-password-reset.ftl", "workosPasswordResetSubject");

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardBranding(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  @GET
  public Response get() {
    perms.requireViewRealm();
    return call.read(() -> new Branding(call.ctx).get());
  }

  /** Saves the branding: {@code {display_name, login: {…fields}}}; field errors under login fields. */
  @PUT
  @Consumes(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Response save(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          Map<String, Object> login =
              b.get("login") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
          return new Branding(call.ctx)
              .save(
                  login,
                  b.get("display_name") == null ? null : String.valueOf(b.get("display_name")));
        });
  }

  /** Reset to defaults: the branding and the keys derived for the portal and the wizard go. */
  @DELETE
  public Response reset() {
    perms.requireManageRealm();
    return call.write(OperationType.DELETE, 200, () -> new Branding(call.ctx).reset());
  }

  /** Uploads an image: {@code {kind, variant, content_type, data (base64)}}; returns its URL. */
  @POST
  @Path("assets")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response upload(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          byte[] bytes;
          try {
            bytes = Base64.getDecoder().decode(String.valueOf(b.getOrDefault("data", "")));
          } catch (IllegalArgumentException e) {
            throw WorkOSException.validation("file", "Not a valid upload");
          }
          return new Assets(call.ctx)
              .upload(
                  String.valueOf(b.get("kind")),
                  String.valueOf(b.getOrDefault("variant", "light")),
                  String.valueOf(b.get("content_type")),
                  bytes);
        });
  }

  /**
   * Renders an email with a draft branding, without sending it: {@code {template, draft}}. Uses the
   * environment's template provider, so the preview is the email.
   */
  @POST
  @Path("preview/email")
  @Consumes(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Response previewEmail(String raw) {
    perms.requireViewRealm();
    return call.read(
        () -> {
          Map<String, Object> b = call.body(raw);
          String template = String.valueOf(b.getOrDefault("template", "workos-invitation.ftl"));
          String subject = PREVIEWS.get(template);
          if (subject == null) throw WorkOSException.validation("template", "Unknown template");
          Map<String, Object> draft =
              b.get("draft") instanceof Map<?, ?> m
                  ? new Branding(call.ctx).validate((Map<String, Object>) m)
                  : null;
          EmailTemplateProvider p = call.session.getProvider(EmailTemplateProvider.class);
          if (!(p instanceof WorkOSEmailTemplateProviderFactory.Provider wp))
            throw WorkOSException.coded(
                501,
                "email_preview_unavailable",
                "Select the workos-email template provider to preview emails.");
          UserModel sample = new InMemoryUserAdapter(call.session, call.realm, "preview");
          sample.setEmail("jane@example.com");
          sample.setFirstName("Jane");
          wp.setRealm(call.realm).setUser(sample);
          Map<String, Object> attrs = new HashMap<>();
          String dn =
              call.realm.getDisplayName() == null
                  ? call.realm.getName()
                  : call.realm.getDisplayName();
          attrs.put("realmName", dn);
          attrs.put(
              "user", new org.keycloak.email.freemarker.beans.ProfileBean(sample, call.session));
          attrs.put("link", call.ctx.origin() + "/preview");
          attrs.put("target", "Acme");
          attrs.put("expires", "1 January 2027");
          attrs.put("code", "123456");
          attrs.put("minutes", 10);
          attrs.put("bodyKey", "workosMagicAuthBody");
          if (draft != null) attrs.put("branding", draft);
          try {
            Map<String, String> r = wp.preview(template, subject, List.of("Acme"), attrs);
            return Json.obj()
                .with("object", "email_preview")
                .with("subject", r.get("subject"))
                .with("html", r.get("html"))
                .with("text", r.get("text"));
          } catch (Exception e) {
            throw WorkOSException.coded(
                500, "email_preview_failed", "The email could not be rendered.");
          }
        });
  }
}
