package io.phasetwo.twerkos.core;

import org.jboss.logging.Logger;
import org.keycloak.email.EmailSenderProvider;
import org.keycloak.models.UserModel;

/** Sends plain-text mail through the realm's SMTP settings. Failure to send is logged, not fatal. */
public final class Mail {
  private static final Logger log = Logger.getLogger(Mail.class);
  private final Ctx ctx;

  public Mail(Ctx ctx) { this.ctx = ctx; }

  public void send(UserModel user, String subject, String text) {
    if (ctx.realm.getSmtpConfig() == null || ctx.realm.getSmtpConfig().isEmpty() || user.getEmail() == null) {
      log.debugf("No SMTP configured for realm %s; not sending '%s'", ctx.realm.getName(), subject);
      return;
    }
    try {
      ctx.session.getProvider(EmailSenderProvider.class).send(ctx.realm.getSmtpConfig(), user, subject, text, null);
    } catch (Exception e) {
      log.warnf(e, "Could not send '%s' to user %s", subject, user.getId());
    }
  }
}
