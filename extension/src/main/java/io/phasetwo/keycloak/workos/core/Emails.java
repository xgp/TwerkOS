package io.phasetwo.keycloak.workos.core;

import com.google.common.base.Strings;
import io.phasetwo.keycloak.workos.email.WorkOSEmailTemplateProviderFactory;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.email.EmailException;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.email.freemarker.beans.ProfileBean;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.storage.adapter.InMemoryUserAdapter;

/**
 * Sends the extension's emails: one-time codes, password resets and invitations.
 *
 * <p>Every email is a template pair under {@code theme-resources/templates/{html,text}} with its
 * strings in {@code theme-resources/messages}, sent through Keycloak's {@link EmailTemplateProvider},
 * so realm themes, the recipient's locale and a replaced sender all apply.
 *
 * <p>Nothing is sent on the request thread: {@link #send} queues the email on the request's
 * transaction ({@link Background#afterCommit}). An email for a request that rolls back is never
 * sent. A failure to send is logged, not raised: the object the email is about already exists.
 */
@JBossLog
public final class Emails {
  private Emails() {}

  /**
   * @param userId the recipient's Keycloak user ID, or null when the recipient is not a user yet
   * @param email the recipient's address; used when {@code userId} is null
   */
  public static void send(
      Ctx ctx,
      String userId,
      String email,
      String template,
      String subjectKey,
      List<Object> subjectAttrs,
      Map<String, Object> body) {
    if (ctx.realm.getSmtpConfig() == null || ctx.realm.getSmtpConfig().isEmpty()) {
      log.debugf("No SMTP configured for realm %s; not sending %s", ctx.realm.getName(), template);
      return;
    }
    // decided when the email is asked for: a toggle changed before the background send runs does
    // not change it (the template provider checks again at send time for Keycloak's own emails)
    String type = WorkOSEmailTemplateProviderFactory.typeOf(template, subjectKey);
    if (!WorkOSEmailTemplateProviderFactory.enabled(ctx.realm, type)) {
      log.debugf("Email %s is switched off in %s; not sent", type, ctx.realm.getName());
      EmailLog.record(ctx.session, ctx.realm, type, template, email, "not_sent", null);
      return;
    }
    String realmId = ctx.realm.getId();
    Map<String, Object> attrs = new HashMap<>(body);
    Background.afterCommit(
        ctx.session,
        s -> deliver(s, realmId, userId, email, template, subjectKey, subjectAttrs, attrs));
  }

  private static void deliver(
      KeycloakSession session,
      String realmId,
      String userId,
      String email,
      String template,
      String subjectKey,
      List<Object> subjectAttrs,
      Map<String, Object> body) {
    RealmModel realm = session.realms().getRealm(realmId);
    if (realm == null) return;
    session.getContext().setRealm(realm);
    UserModel user = userId == null ? null : session.users().getUserById(realm, userId);
    if (user == null) {
      if (Strings.isNullOrEmpty(email)) return;
      InMemoryUserAdapter mem = new InMemoryUserAdapter(session, realm, "recipient-" + email);
      mem.setEmail(email);
      mem.setUsername(email);
      user = mem;
    }
    if (Strings.isNullOrEmpty(user.getEmail())) return;
    String realmName =
        Strings.isNullOrEmpty(realm.getDisplayName()) ? realm.getName() : realm.getDisplayName();
    body.put("realmName", realmName);
    body.put("user", new ProfileBean(user, session));
    try {
      session
          .getProvider(EmailTemplateProvider.class)
          .setRealm(realm)
          .setUser(user)
          .setAttribute("realmName", realmName)
          .send(subjectKey, subjectAttrs, template, body);
    } catch (EmailException e) {
      log.warnf(e, "Could not send %s to user %s", template, user.getId());
    }
  }
}
