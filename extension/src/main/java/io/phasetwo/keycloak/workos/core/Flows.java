package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.AuthenticationFlowModel;
import org.keycloak.models.AuthenticatorConfigModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RequiredActionProviderModel;
import org.keycloak.services.resources.admin.AuthenticationManagementResource;

/**
 * The environment's sign-in and registration flows, which this extension owns (implementation
 * spec UI-D7, §4.6): {@code workos browser} (email step with home IdP discovery, the domain policy
 * gate, the first-factor alternatives, the conditional OTP step, the policy check) and
 * {@code workos registration} (the sign-up gate first). {@link #ensure} creates what is missing and
 * leaves the rest; a method toggle changes one execution's requirement.
 */
@JBossLog
public final class Flows {
  public static final String BROWSER = "workos browser";
  public static final String FORMS = "workos browser forms";
  public static final String FIRST_FACTOR = "workos first factor";
  public static final String REGISTRATION = "workos registration";
  public static final String HIDP = "ext-auth-home-idp-discovery";
  public static final String PASSWORD = "auth-password-form";
  public static final String PASSKEY = "webauthn-authenticator-passwordless";
  public static final String MAGIC = "ext-email-otp";
  public static final String REGISTRATION_PASSWORD = "registration-password-action";

  private final Ctx ctx;
  private final RealmModel realm;

  public Flows(Ctx ctx) {
    this.ctx = ctx;
    this.realm = ctx.realm;
  }

  private List<AuthenticationExecutionModel> executions(AuthenticationFlowModel f) {
    return realm
        .getAuthenticationExecutionsStream(f.getId())
        .sorted(Comparator.comparingInt(AuthenticationExecutionModel::getPriority))
        .toList();
  }

  private AuthenticationExecutionModel add(
      AuthenticationFlowModel parent,
      String authenticator,
      Requirement req,
      int priority,
      boolean form) {
    AuthenticationExecutionModel ex = new AuthenticationExecutionModel();
    ex.setParentFlow(parent.getId());
    ex.setAuthenticator(authenticator);
    ex.setRequirement(req);
    ex.setPriority(priority);
    ex.setAuthenticatorFlow(false);
    return realm.addAuthenticatorExecution(ex);
  }

  private AuthenticationFlowModel subflow(
      AuthenticationFlowModel parent,
      String alias,
      String description,
      Requirement req,
      int priority) {
    AuthenticationFlowModel f = new AuthenticationFlowModel();
    f.setAlias(alias);
    f.setDescription(description);
    f.setProviderId("basic-flow");
    f.setTopLevel(false);
    f.setBuiltIn(false);
    f = realm.addAuthenticationFlow(f);
    AuthenticationExecutionModel ex = new AuthenticationExecutionModel();
    ex.setParentFlow(parent.getId());
    ex.setFlowId(f.getId());
    ex.setAuthenticatorFlow(true);
    ex.setRequirement(req);
    ex.setPriority(priority);
    realm.addAuthenticatorExecution(ex);
    return f;
  }

  /**
   * Creates the environment's flows if they are missing and adds what a flow made before this
   * version lacks (the policy gate and check, the sign-up gate). Idempotent. Also enables the
   * required actions the flows use, and sets the realm's browser and registration flows.
   */
  public void ensure() {
    AuthenticationFlowModel browser = realm.getFlowByAlias(BROWSER);
    if (browser == null) browser = buildBrowser();
    AuthenticationFlowModel forms = realm.getFlowByAlias(FORMS);
    if (forms != null) repairForms(forms);
    if (!BROWSER.equals(flowAlias(realm.getBrowserFlow()))) realm.setBrowserFlow(browser);

    AuthenticationFlowModel reg = realm.getFlowByAlias(REGISTRATION);
    if (reg == null) {
      AuthenticationFlowModel builtIn = realm.getFlowByAlias("registration");
      if (builtIn != null) {
        // KC 26.8: internal API (keycloak-services). Deep copy of a flow, as the admin console's
        // "Duplicate" does; the sign-up tests fail if its behaviour changes.
        reg = AuthenticationManagementResource.copyFlow(ctx.session, realm, builtIn, REGISTRATION);
      }
    }
    if (reg != null) {
      if (executions(reg).stream()
          .noneMatch(e -> WorkOS.SIGNUP_GATE_ID.equals(e.getAuthenticator()))) {
        int first =
            executions(reg).stream()
                .mapToInt(AuthenticationExecutionModel::getPriority)
                .min()
                .orElse(10);
        add(reg, WorkOS.SIGNUP_GATE_ID, Requirement.REQUIRED, first - 1, false);
      }
      AuthenticationFlowModel form = registrationForm(reg);
      if (form != null
          && executions(form).stream()
              .noneMatch(e -> WorkOS.SIGNUP_GATE_FORM_ID.equals(e.getAuthenticator()))) {
        int last =
            executions(form).stream()
                .mapToInt(AuthenticationExecutionModel::getPriority)
                .max()
                .orElse(0);
        add(form, WorkOS.SIGNUP_GATE_FORM_ID, Requirement.REQUIRED, last + 1, true);
      }
      if (!REGISTRATION.equals(flowAlias(realm.getRegistrationFlow())))
        realm.setRegistrationFlow(reg);
    }
    if (!realm.isRegistrationAllowed())
      realm.setRegistrationAllowed(true); // the gate decides (§4.6)
    requiredAction(WorkOS.PASSKEY_PROMPT_ID, "Offer to add a passkey");
    requiredAction("webauthn-register-passwordless", "Webauthn Register Passwordless");
    ensureSsoDomainGate();
  }

  /**
   * The first execution of the realm's {@code first broker login} flow: {@code
   * ext-workos-sso-domain-gate} (D-67). keycloak-orgs 0.210 refuses an organization connection's
   * first sign-in of an email outside the organization's domains in the same flow, with its own error
   * page (GHSA-gvcc-4vw2-6wvr); this gate refuses it first, with WorkOS's error redirect. Placed
   * first, so it never depends on where keycloak-orgs put its execution. Idempotent.
   */
  public void ensureSsoDomainGate() {
    AuthenticationFlowModel fbl = realm.getFlowByAlias("first broker login");
    if (fbl == null
        || executions(fbl).stream()
            .anyMatch(e -> WorkOS.SSO_DOMAIN_GATE_ID.equals(e.getAuthenticator()))) return;
    int first =
        executions(fbl).stream()
            .mapToInt(AuthenticationExecutionModel::getPriority)
            .min()
            .orElse(10);
    add(fbl, WorkOS.SSO_DOMAIN_GATE_ID, Requirement.REQUIRED, first - 1, false);
  }

  /**
   * Switches off keycloak-orgs' {@code ext-auth-org-add-user} in its {@code post org broker login}
   * flow, the post-broker-login flow of every connection idp-wizard makes (D-131). That step makes
   * the user a member of the connection's organization with no event and before TwerkOS's
   * just-in-time rules run, so the JIT setting and the domain check never applied and no {@code
   * organization_membership.created} was sent. With it off, an organization's connection makes
   * members only through {@code core/Hosted}, as the connections TwerkOS itself makes do.
   * keycloak-orgs makes the flow once, when the realm is made, and keeps an execution it finds.
   * Idempotent.
   */
  public void ensureNoOrgAddUser() {
    AuthenticationFlowModel post = realm.getFlowByAlias("post org broker login");
    if (post == null) return;
    for (AuthenticationExecutionModel e : executions(post))
      if ("ext-auth-org-add-user".equals(e.getAuthenticator())
          && e.getRequirement() != Requirement.DISABLED) {
        e.setRequirement(Requirement.DISABLED);
        realm.updateAuthenticatorExecution(e);
      }
  }

  private static String flowAlias(AuthenticationFlowModel f) {
    return f == null ? null : f.getAlias();
  }

  private AuthenticationFlowModel registrationForm(AuthenticationFlowModel reg) {
    for (AuthenticationExecutionModel e : executions(reg))
      if (e.isAuthenticatorFlow()) {
        AuthenticationFlowModel f = realm.getAuthenticationFlowById(e.getFlowId());
        if (f != null && "form-flow".equals(f.getProviderId())) return f;
      }
    return null;
  }

  private void requiredAction(String alias, String name) {
    RequiredActionProviderModel m = realm.getRequiredActionProviderByAlias(alias);
    if (m == null) {
      m = new RequiredActionProviderModel();
      m.setAlias(alias);
      m.setProviderId(alias);
      m.setName(name);
      m.setEnabled(true);
      m.setDefaultAction(false);
      m.setPriority(100);
      realm.addRequiredActionProvider(m);
    } else if (!m.isEnabled()) {
      m.setEnabled(true);
      realm.updateRequiredActionProvider(m);
    }
  }

  /** The browser flow as the stack's setup built it, plus the policy gate and check. */
  private AuthenticationFlowModel buildBrowser() {
    AuthenticationFlowModel top = new AuthenticationFlowModel();
    top.setAlias(BROWSER);
    top.setDescription(
        "The environment's sign-in: email first, then a method (managed by keycloak-workos-compat)");
    top.setProviderId("basic-flow");
    top.setTopLevel(true);
    top.setBuiltIn(false);
    top = realm.addAuthenticationFlow(top);
    add(top, "auth-cookie", Requirement.ALTERNATIVE, 10, false);
    add(top, "identity-provider-redirector", Requirement.ALTERNATIVE, 25, false);
    AuthenticationFlowModel forms =
        subflow(top, FORMS, "Email, then a method", Requirement.ALTERNATIVE, 30);
    AuthenticationExecutionModel hidp = add(forms, HIDP, Requirement.REQUIRED, 10, false);
    AuthenticatorConfigModel cfg = new AuthenticatorConfigModel();
    cfg.setAlias(realm.getName() + "-home-idp");
    cfg.setConfig(
        new java.util.HashMap<>(
            Map.of(
                "forwardToLinkedIdp", "false",
                "bypassLoginPage", "true",
                "userAttribute", "email",
                "forwardUnlinkedUsers", "true")));
    cfg = realm.addAuthenticatorConfig(cfg);
    hidp.setAuthenticatorConfig(cfg.getId());
    realm.updateAuthenticatorExecution(hidp);
    AuthenticationFlowModel ff =
        subflow(forms, FIRST_FACTOR, "Password, passkey or emailed code", Requirement.REQUIRED, 30);
    add(ff, PASSWORD, Requirement.ALTERNATIVE, 10, false);
    add(ff, PASSKEY, Requirement.ALTERNATIVE, 20, false);
    add(ff, MAGIC, Requirement.ALTERNATIVE, 30, false);
    AuthenticationFlowModel mfa =
        subflow(
            forms,
            "workos mfa",
            "One-time code for users who have an authenticator app",
            Requirement.CONDITIONAL,
            40);
    add(mfa, "conditional-user-configured", Requirement.REQUIRED, 10, false);
    add(mfa, "auth-otp-form", Requirement.REQUIRED, 20, false);
    return top;
  }

  /** Puts the gate right after the email step and the check last, adding either if missing. */
  private void repairForms(AuthenticationFlowModel forms) {
    List<AuthenticationExecutionModel> list = new ArrayList<>(executions(forms));
    if (list.stream().noneMatch(e -> WorkOS.POLICY_GATE_ID.equals(e.getAuthenticator())))
      list.add(
          1 <= list.size() ? 1 : list.size(),
          add(forms, WorkOS.POLICY_GATE_ID, Requirement.REQUIRED, 0, false));
    if (list.stream().noneMatch(e -> WorkOS.POLICY_CHECK_ID.equals(e.getAuthenticator())))
      list.add(add(forms, WorkOS.POLICY_CHECK_ID, Requirement.REQUIRED, 0, false));
    // order: email step, gate, the rest as they were, check
    List<AuthenticationExecutionModel> ordered = new ArrayList<>();
    list.stream().filter(e -> HIDP.equals(e.getAuthenticator())).forEach(ordered::add);
    list.stream()
        .filter(e -> WorkOS.POLICY_GATE_ID.equals(e.getAuthenticator()))
        .forEach(ordered::add);
    list.stream()
        .filter(e -> !ordered.contains(e) && !WorkOS.POLICY_CHECK_ID.equals(e.getAuthenticator()))
        .forEach(ordered::add);
    list.stream()
        .filter(e -> WorkOS.POLICY_CHECK_ID.equals(e.getAuthenticator()))
        .forEach(ordered::add);
    for (int i = 0; i < ordered.size(); i++) {
      AuthenticationExecutionModel e = ordered.get(i);
      if (e.getPriority() != (i + 1) * 10) {
        e.setPriority((i + 1) * 10);
        realm.updateAuthenticatorExecution(e);
      }
    }
  }

  // ------------------------------------------------------------------ method toggles

  private AuthenticationExecutionModel firstFactor(String authenticator) {
    AuthenticationFlowModel ff = realm.getFlowByAlias(FIRST_FACTOR);
    if (ff == null) return null;
    return executions(ff).stream()
        .filter(e -> authenticator.equals(e.getAuthenticator()))
        .findFirst()
        .orElse(null);
  }

  /** Whether a first-factor method is on (its execution is ALTERNATIVE). */
  public boolean enabled(String authenticator) {
    AuthenticationExecutionModel e = firstFactor(authenticator);
    return e != null && e.getRequirement() != Requirement.DISABLED;
  }

  /**
   * Switches first-factor methods on or off, refusing to leave none
   * (422 {@code at_least_one_method}). Password off also disables the registration form's password
   * validation.
   */
  public void setMethods(Map<String, Boolean> wanted) {
    ensure();
    List<String> all = List.of(PASSWORD, PASSKEY, MAGIC);
    boolean any = all.stream().anyMatch(a -> wanted.getOrDefault(a, enabled(a)));
    if (!any)
      throw WorkOSException.coded(
          422, "at_least_one_method", "Keep at least one sign-in method enabled.");
    for (String a : all) {
      if (!wanted.containsKey(a)) continue;
      AuthenticationExecutionModel e = firstFactor(a);
      if (e == null) continue;
      Requirement r = wanted.get(a) ? Requirement.ALTERNATIVE : Requirement.DISABLED;
      if (e.getRequirement() != r) {
        e.setRequirement(r);
        realm.updateAuthenticatorExecution(e);
      }
    }
    if (wanted.containsKey(PASSWORD)) {
      AuthenticationFlowModel reg = realm.getFlowByAlias(REGISTRATION);
      AuthenticationFlowModel form = reg == null ? null : registrationForm(reg);
      if (form != null)
        for (AuthenticationExecutionModel e : executions(form))
          if (REGISTRATION_PASSWORD.equals(e.getAuthenticator())) {
            Requirement r = wanted.get(PASSWORD) ? Requirement.REQUIRED : Requirement.DISABLED;
            if (e.getRequirement() != r) {
              e.setRequirement(r);
              realm.updateAuthenticatorExecution(e);
            }
          }
    }
  }
}
