// Copied from Auth.it
// (authit-extensions/authit-module/src/main/java/it/auth/keycloak/email/EmailAttachment.java);
// adapted: the logo is read from the environment's asset store (data URIs are still accepted),
// and the inline parts go in a multipart/related with the HTML (D-62).
package io.phasetwo.keycloak.workos.email;

import com.fasterxml.jackson.core.type.TypeReference;
import com.google.common.base.Strings;
import com.google.common.collect.Lists;
import io.phasetwo.keycloak.email.MessageBuilderProvider;
import io.phasetwo.keycloak.workos.core.Assets;
import io.phasetwo.keycloak.workos.core.Branding;
import io.phasetwo.keycloak.workos.core.Ctx;
import jakarta.activation.DataHandler;
import jakarta.activation.DataSource;
import jakarta.mail.BodyPart;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.email.EmailException;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.util.JsonSerialization;

/**
 * Attaches the branding's light logo inline (Content-ID {@code logoLight}) to every email the
 * {@code ext-email-override} sender sends, so mail clients that block remote images still show it;
 * the templates refer to it as {@code cid:logoLight}. Other attachments can be queued in the session
 * attribute {@value #EMAIL_ATTACHMENT_KEY}.
 */
@JBossLog
public class EmailAttachment implements MessageBuilderProvider {

  public static final String EMAIL_ATTACHMENT_KEY = "ext-email-attachment.attachments";

  private final KeycloakSession session;

  public EmailAttachment(KeycloakSession session) {
    this.session = session;
  }

  @Override
  public void updateMessage(Message message, Multipart multipart) throws EmailException {
    addDefaultLogos(session);
    List<Attachment> attachments = getAttachments(session);
    session.removeAttribute(EMAIL_ATTACHMENT_KEY);
    if (attachments == null || attachments.isEmpty()) return;
    try {
      relate(message, multipart, attachments);
    } catch (Exception e) {
      log.warn("Error adding inline attachments to message", e);
    }
  }

  /**
   * Departure from Auth.it (D-62): the sender builds {@code multipart/alternative} (text, html), and
   * a third alternative would be shown by some clients instead of the HTML. The HTML part becomes a
   * {@code multipart/related} of the HTML and the inline parts, as RFC 2387 has it.
   */
  static void relate(Message message, Multipart alternative, List<Attachment> attachments)
      throws Exception {
    int html = -1;
    for (int i = 0; i < alternative.getCount(); i++) {
      if (alternative.getBodyPart(i).isMimeType("text/html")) html = i;
    }
    if (html < 0) {
      for (Attachment a : attachments) alternative.addBodyPart(a.getPart());
      message.saveChanges();
      return;
    }
    BodyPart htmlPart = alternative.getBodyPart(html);
    MimeMultipart related = new MimeMultipart("related");
    MimeBodyPart htmlCopy = new MimeBodyPart();
    htmlCopy.setContent(htmlPart.getContent(), htmlPart.getContentType());
    related.addBodyPart(htmlCopy);
    for (Attachment a : attachments) related.addBodyPart(a.getPart());
    MimeBodyPart wrapper = new MimeBodyPart();
    wrapper.setContent(related);
    alternative.removeBodyPart(html);
    alternative.addBodyPart(wrapper, html);
    message.setContent(alternative);
    message.saveChanges();
  }

  @SuppressWarnings("unchecked")
  private static List<Attachment> getAttachments(KeycloakSession session) {
    try {
      return (List<Attachment>) session.getAttribute(EMAIL_ATTACHMENT_KEY);
    } catch (Exception e) {
      log.warn("Error fetching attachments", e);
    }
    return null;
  }

  @Override
  public void close() {}

  public static void addDefaultLogos(KeycloakSession session) {
    RealmModel realm = session.getContext().getRealm();
    String attrStr = realm == null ? null : realm.getAttribute(Branding.ATTR);
    if (Strings.isNullOrEmpty(attrStr)) return;
    try {
      Map<String, String> branding =
          JsonSerialization.readValue(attrStr, new TypeReference<Map<String, Object>>() {})
              .entrySet()
              .stream()
              .filter(e -> e.getValue() instanceof String)
              .collect(
                  java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> (String) e.getValue()));
      String ll = branding.get("logoLight");
      if (Strings.isNullOrEmpty(ll)) return;
      if (ll.startsWith("data:")) {
        addAttachment(session, new Attachment("logoLight", ll));
        return;
      }
      Assets assets = new Assets(new Ctx(session, realm));
      var a = assets.find(assets.idOf(ll));
      if (a != null)
        addAttachment(session, new Attachment("logoLight", a.getBytes(), a.getContentType()));
    } catch (Exception e) {
      log.warn("error adding default logos", e);
    }
  }

  public static void addAttachment(KeycloakSession session, Attachment attachment) {
    List<Attachment> attachments = getAttachments(session);
    if (attachments == null) attachments = Lists.newArrayList();
    attachments.add(attachment);
    session.setAttribute(EMAIL_ATTACHMENT_KEY, attachments);
  }

  public static class Attachment {

    private final MimeBodyPart part;

    public Attachment(String contentId, String dataUri) throws Exception {
      String[] parts = dataUri.split(",");
      if (parts.length != 2 || !parts[0].startsWith("data:") || !parts[0].contains(";base64")) {
        throw new IllegalArgumentException("Invalid data URI");
      }
      String mimeType = parts[0].substring(5, parts[0].indexOf(";"));
      this.part = part(contentId, Base64.getDecoder().decode(parts[1]), mimeType);
    }

    public Attachment(String contentId, byte[] bytes, String mimeType) throws Exception {
      this.part = part(contentId, bytes, mimeType);
    }

    private static MimeBodyPart part(String contentId, byte[] bytes, String mimeType)
        throws Exception {
      DataSource dataSource = new ByteArrayDataSource(bytes, mimeType);
      MimeBodyPart p = new MimeBodyPart();
      p.setDataHandler(new DataHandler(dataSource));
      p.setHeader("Content-Type", mimeType);
      p.setHeader("Content-ID", "<" + contentId + ">");
      p.setFileName(contentId);
      p.setDisposition(Part.INLINE);
      return p;
    }

    public MimeBodyPart getPart() {
      return this.part;
    }
  }
}
