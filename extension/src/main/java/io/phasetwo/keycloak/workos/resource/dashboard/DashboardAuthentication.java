package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Flows;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.PasswordPolicies;
import io.phasetwo.keycloak.workos.core.Providers;
import io.phasetwo.keycloak.workos.core.SignInPolicies;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.RealmModel;

/**
 * Authentication settings in the admin UI (dashboard spec §6, implementation spec §3, §4): the
 * methods (password with its policy, passkeys, Magic Auth), the social providers, and the features
 * (sign-up, invitation expiry, MFA, localization). The Settings area of §2.2: view-realm reads,
 * manage-realm writes. Each group is read and saved whole; a save is one transaction.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardAuthentication extends DashboardAuthorization {
  public DashboardAuthentication(DashboardCall call) {
    super(call);
  }

  private RealmModel realm() {
    return call.realm;
  }

  private static boolean bool(Map<String, Object> b, String k, boolean dflt) {
    Object v = b.get(k);
    return v instanceof Boolean x ? x : dflt;
  }

  private static int integer(Map<String, Object> b, String k, int dflt) {
    Object v = b.get(k);
    return v instanceof Number n ? n.intValue() : dflt;
  }

  private static DashboardError invalid(Map<String, String> problems) {
    List<DashboardError.FieldError> errs = new ArrayList<>();
    problems.forEach((f, m) -> errs.add(new DashboardError.FieldError(f, "invalid", m)));
    return DashboardError.invalid(errs);
  }

  // ------------------------------------------------------------------ methods

  private Map<String, Object> methods() {
    Flows flows = new Flows(call.ctx);
    PasswordPolicies.Settings p =
        PasswordPolicies.read(
            realm().getPasswordPolicy() == null ? null : realm().getPasswordPolicy().toString());
    return Json.obj()
        .with("object", "authentication_methods")
        .with(
            "password",
            Json.obj()
                .with("enabled", flows.enabled(Flows.PASSWORD))
                .with("preset", p.preset())
                .with("min_length", p.minLength())
                .with("require_upper", p.requireUpper())
                .with("require_lower", p.requireLower())
                .with("require_number", p.requireNumber())
                .with("require_symbol", p.requireSymbol())
                .with("min_complexity", p.minComplexity())
                .with("reject_breached", p.rejectBreached())
                .with("history_enabled", p.historyEnabled())
                .with("history_size", p.historySize()))
        .with(
            "passkeys",
            Json.obj()
                .with("enabled", flows.enabled(Flows.PASSKEY))
                .with(
                    "progressive_enrollment",
                    "true"
                        .equalsIgnoreCase(
                            realm().getAttribute(WorkOS.CONFIG_PASSKEYS_PROGRESSIVE))))
        .with("magic_auth", Json.obj().with("enabled", flows.enabled(Flows.MAGIC)))
        .with("flow_managed", realm().getFlowByAlias(Flows.FIRST_FACTOR) != null);
  }

  @GET
  @Path("settings/methods")
  public Response getMethods() {
    perms.requireViewRealm();
    return call.read(this::methods);
  }

  /** Email + Password: on/off and the policy (Strong or Custom). */
  @PUT
  @Path("settings/password")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setPassword(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          PasswordPolicies.Settings s =
              new PasswordPolicies.Settings(
                  String.valueOf(b.getOrDefault("preset", "strong")),
                  integer(b, "min_length", 10),
                  bool(b, "require_upper", false),
                  bool(b, "require_lower", false),
                  bool(b, "require_number", false),
                  bool(b, "require_symbol", false),
                  integer(b, "min_complexity", 3),
                  bool(b, "reject_breached", true),
                  bool(b, "history_enabled", false),
                  integer(b, "history_size", 5));
          Map<String, String> problems = PasswordPolicies.problems(s);
          if (!problems.isEmpty()) throw invalid(problems);
          new Flows(call.ctx).setMethods(Map.of(Flows.PASSWORD, bool(b, "enabled", true)));
          String current =
              realm().getPasswordPolicy() == null ? null : realm().getPasswordPolicy().toString();
          realm()
              .setPasswordPolicy(
                  org.keycloak.models.PasswordPolicy.parse(
                      call.session, PasswordPolicies.write(s, current)));
          return methods();
        });
  }

  @PUT
  @Path("settings/passkeys")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setPasskeys(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          new Flows(call.ctx).setMethods(Map.of(Flows.PASSKEY, bool(b, "enabled", false)));
          realm()
              .setAttribute(
                  WorkOS.CONFIG_PASSKEYS_PROGRESSIVE,
                  String.valueOf(bool(b, "progressive_enrollment", false)));
          passkeyPolicy();
          return methods();
        });
  }

  /** WebAuthn passwordless policy from the environment hostname (implementation spec §4.1). */
  private void passkeyPolicy() {
    RealmModel r = realm();
    var p = r.getWebAuthnPolicyPasswordless();
    String host = r.getAttribute(WorkOS.CONFIG_HOSTNAME);
    if (host != null) p.setRpId(host);
    p.setUserVerificationRequirement("required");
    p.setRequireResidentKey("Yes");
    p.setAttestationConveyancePreference("none");
    r.setWebAuthnPolicyPasswordless(p);
  }

  @PUT
  @Path("settings/magic-auth")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setMagicAuth(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          new Flows(call.ctx)
              .setMethods(Map.of(Flows.MAGIC, bool(call.body(raw), "enabled", true)));
          return methods();
        });
  }

  /** Creates or repairs the environment's sign-in and registration flows (UI-D7). */
  @POST
  @Path("settings/flow/repair")
  public Response repairFlow() {
    perms.requireManageRealm();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          new Flows(call.ctx).ensure();
          return methods();
        });
  }

  // ------------------------------------------------------------------ providers

  @GET
  @Path("providers")
  public Response providers() {
    perms.requireViewRealm();
    return call.read(
        () -> Json.obj().with("object", "list").with("data", new Providers(call.ctx).list()));
  }

  @GET
  @Path("providers/{slug}")
  public Response provider(@PathParam("slug") String slug) {
    perms.requireViewRealm();
    return call.read(() -> new Providers(call.ctx).json(Providers.kind(slug)));
  }

  /** Saves a provider's credentials and switch; secrets sent back as ******** are kept. */
  @PUT
  @Path("providers/{slug}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response saveProvider(@PathParam("slug") String slug, String raw) {
    perms.requireManageRealm();
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.UPDATE, 200, () -> new Providers(call.ctx).save(slug, call.body(raw)));
  }

  // ------------------------------------------------------------------ features

  private Map<String, Object> features() {
    SignInPolicies p = new SignInPolicies(call.ctx);
    RealmModel r = realm();
    return Json.obj()
        .with("object", "authentication_features")
        .with("hosted_ui", Json.obj().with("enabled", true))
        .with("signup", Json.obj().with("enabled", p.signupEnabled()))
        .with(
            "invitations", Json.obj().with("expiry_days", new Invitations(call.ctx).defaultDays()))
        .with("mfa", Json.obj().with("mode", p.mfaMode()))
        .with(
            "impersonation",
            Json.obj()
                .with(
                    "enabled",
                    new io.phasetwo.keycloak.workos.core.Impersonation(call.ctx).enabled()))
        .with(
            "localization",
            Json.obj()
                .with("enabled", r.isInternationalizationEnabled())
                .with("fallback_locale", r.getDefaultLocale() == null ? "en" : r.getDefaultLocale())
                .with("locales", locales()));
  }

  /** The locales the login theme ships message bundles for (Keycloak's locales property). */
  private List<String> locales() {
    try {
      var theme = call.session.theme().getTheme(org.keycloak.theme.Theme.Type.LOGIN);
      Set<String> out = new java.util.TreeSet<>();
      String supported = theme.getProperties().getProperty("locales");
      if (supported != null)
        for (String l : supported.split(",")) if (!l.isBlank()) out.add(l.trim());
      if (out.isEmpty()) out.add("en");
      return new ArrayList<>(out);
    } catch (Exception e) {
      return List.of("en");
    }
  }

  /** User impersonation (P2): {@code {enabled}}. */
  @PUT
  @Path("settings/impersonation")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setImpersonation(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          boolean on = bool(call.body(raw), "enabled", false);
          if (on)
            realm().setAttribute(io.phasetwo.keycloak.workos.core.Impersonation.SETTING, "true");
          else realm().removeAttribute(io.phasetwo.keycloak.workos.core.Impersonation.SETTING);
          return features();
        });
  }

  // ------------------------------------------------------------------ JWT template (P2)

  @GET
  @Path("settings/jwt-template")
  public Response jwtTemplate() {
    perms.requireViewRealm();
    return call.read(
        () ->
            Json.obj()
                .with("object", "jwt_template")
                .with(
                    "template",
                    realm().getAttribute(io.phasetwo.keycloak.workos.util.JwtTemplate.ATTR))
                .with(
                    "reserved",
                    new java.util.TreeSet<>(
                        io.phasetwo.keycloak.workos.util.JwtTemplate.RESERVED)));
  }

  /** Saves the template (validated; an empty one removes it): {@code {template}}. */
  @PUT
  @Path("settings/jwt-template")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response saveJwtTemplate(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Object t = call.body(raw).get("template");
          String template = t == null ? null : String.valueOf(t);
          try {
            io.phasetwo.keycloak.workos.util.JwtTemplate.parse(template);
          } catch (io.phasetwo.keycloak.workos.util.JwtTemplate.Invalid e) {
            throw invalid(Map.of("template", e.getMessage()));
          }
          if (template == null || template.isBlank())
            realm().removeAttribute(io.phasetwo.keycloak.workos.util.JwtTemplate.ATTR);
          else realm().setAttribute(io.phasetwo.keycloak.workos.util.JwtTemplate.ATTR, template);
          return Json.obj().with("object", "jwt_template").with("template", template);
        });
  }

  /**
   * The claims a draft template gives a user (the editor's preview): {@code {template, user_id,
   * organization_id?}}. A user is picked at random when none is given.
   */
  @POST
  @Path("settings/jwt-template/preview")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response previewJwtTemplate(String raw) {
    perms.requireViewRealm();
    perms.requireViewUsers();
    return call.read(
        () -> {
          Map<String, Object> b = call.body(raw);
          Map<String, Object> parsed;
          try {
            parsed =
                io.phasetwo.keycloak.workos.util.JwtTemplate.parse(
                    b.get("template") == null ? null : String.valueOf(b.get("template")));
          } catch (io.phasetwo.keycloak.workos.util.JwtTemplate.Invalid e) {
            throw invalid(Map.of("template", e.getMessage()));
          }
          var dir = new io.phasetwo.keycloak.workos.core.Directory(call.ctx);
          String userId = b.get("user_id") == null ? null : String.valueOf(b.get("user_id"));
          if (userId == null) {
            var any =
                new io.phasetwo.keycloak.workos.core.Users(call.ctx)
                    .source(null, null, null)
                    .fetch(null, false, 1);
            if (!any.isEmpty()) userId = dir.userId(any.get(0).item());
          }
          if (userId == null || dir.userByPublicId(userId) == null)
            throw invalid(Map.of("user_id", "Pick a user of this environment"));
          String orgId =
              b.get("organization_id") == null ? null : String.valueOf(b.get("organization_id"));
          var app = new Invitations(call.ctx).defaultApplication();
          String clientId = app == null ? null : app.getClientId();
          var vars =
              new io.phasetwo.keycloak.workos.core.Tokens(call.ctx)
                  .variables(clientId, userId, orgId);
          return Json.obj()
              .with("object", "jwt_template_preview")
              .with("user", vars.get("user"))
              .with("claims", io.phasetwo.keycloak.workos.util.JwtTemplate.render(parsed, vars));
        });
  }

  /** Authentication → Analytics (P2): active users and organizations over the last days. */
  @GET
  @Path("analytics")
  public Response analytics(
      @jakarta.ws.rs.QueryParam("range") Integer range,
      @jakarta.ws.rs.QueryParam("granularity") String granularity,
      @jakarta.ws.rs.QueryParam("q") String q) {
    perms.requireViewUsers();
    return call.read(
        () ->
            new io.phasetwo.keycloak.workos.core.Analytics(call.ctx)
                .report(range == null ? 7 : range, granularity, q));
  }

  @GET
  @Path("settings/features")
  public Response getFeatures() {
    perms.requireViewRealm();
    return call.read(this::features);
  }

  /** Sign-up: off makes the environment invite-only (the sign-up gate, §4.6). */
  @PUT
  @Path("settings/signup")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setSignup(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          boolean on = bool(call.body(raw), "enabled", true);
          new Flows(call.ctx).ensure();
          realm().setAttribute(WorkOS.CONFIG_SIGNUP_ENABLED, String.valueOf(on));
          // the sign-in theme hides its sign-up link from the branding's signupEnabled (§4.6)
          new io.phasetwo.keycloak.workos.core.Branding(call.ctx).setSignupEnabled(on);
          return features();
        });
  }

  @PUT
  @Path("settings/invitations")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setInvitations(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          int days = integer(call.body(raw), "expiry_days", 7);
          if (days < 1 || days > 30) throw invalid(Map.of("expiry_days", "Between 1 and 30 days"));
          realm().setAttribute(WorkOS.CONFIG_INVITATION_EXPIRY_DAYS, String.valueOf(days));
          return features();
        });
  }

  /** MFA: off, optional or required (§4.3). */
  @PUT
  @Path("settings/mfa")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setMfa(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          String mode = String.valueOf(call.body(raw).get("mode"));
          if (!Set.of("off", "optional", "required").contains(mode))
            throw invalid(Map.of("mode", "off, optional or required"));
          new Flows(call.ctx).ensure();
          realm().setAttribute(WorkOS.CONFIG_MFA_MODE, mode);
          return features();
        });
  }

  @PUT
  @Path("settings/localization")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setLocalization(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          boolean on = bool(b, "enabled", true);
          String fallback =
              b.get("fallback_locale") == null ? "en" : String.valueOf(b.get("fallback_locale"));
          List<String> all = locales();
          if (!all.contains(fallback)) throw invalid(Map.of("fallback_locale", "Unknown language"));
          RealmModel r = realm();
          r.setInternationalizationEnabled(on);
          r.setSupportedLocales(new HashSet<>(all));
          r.setDefaultLocale(fallback);
          return features();
        });
  }
}
