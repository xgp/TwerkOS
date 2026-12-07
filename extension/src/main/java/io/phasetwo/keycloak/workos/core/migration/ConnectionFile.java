package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationConnectionEntity;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Json;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.keycloak.models.IdentityProviderModel;

/**
 * The connection file (plan §6.6, {@code docs/migration-connection-file.md}): the IdP details
 * WorkOS's API does not return, one entry per {@code conn_} ID. Parsed in memory; each entry is kept
 * encrypted until its connection is imported, then applied to the provider and removed. The answer
 * counts entries and lists errors; it never repeats a value.
 */
public final class ConnectionFile {
  private final Ctx ctx;

  public ConnectionFile(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Validates one entry; returns the problems (empty when usable). */
  static List<String> validate(String id, Object raw) {
    List<String> errs = new ArrayList<>();
    if (!id.matches("conn_[0-9A-Z]{26}"))
      errs.add("the key is not a WorkOS connection ID (conn_ and 26 characters)");
    if (!(raw instanceof Map<?, ?> e)) {
      errs.add("the entry is not an object");
      return errs;
    }
    Object type = e.get("type");
    if ("saml".equals(type)) {
      boolean meta = isText(e.get("idp_metadata_url")) || isText(e.get("idp_metadata_xml"));
      boolean manual = isText(e.get("idp_sso_url")) && isText(e.get("idp_certificate"));
      if (!meta && !manual)
        errs.add(
            "a SAML entry needs idp_metadata_url, idp_metadata_xml, or idp_sso_url with idp_certificate");
      if (isText(e.get("idp_metadata_url")) && !url(e.get("idp_metadata_url")))
        errs.add("idp_metadata_url is not an http(s) URL");
      if (isText(e.get("acs_url")) && !url(e.get("acs_url")))
        errs.add("acs_url is not an http(s) URL");
      if (e.get("sp_signing_key_pair") != null
          && !(e.get("sp_signing_key_pair") instanceof Map<?, ?> kp
              && isText(kp.get("private_key"))
              && isText(kp.get("certificate"))))
        errs.add("sp_signing_key_pair needs private_key and certificate");
      if (e.get("sp_encryption_key_pairs") != null
          && !(e.get("sp_encryption_key_pairs") instanceof List<?>))
        errs.add("sp_encryption_key_pairs is a list");
    } else if ("oidc".equals(type)) {
      if (!url(e.get("discovery_url")))
        errs.add("an OIDC entry needs discovery_url, an http(s) URL");
      if (!isText(e.get("client_id"))) errs.add("an OIDC entry needs client_id");
      if (isText(e.get("redirect_uri")) && !url(e.get("redirect_uri")))
        errs.add("redirect_uri is not an http(s) URL");
    } else errs.add("type is saml or oidc");
    return errs;
  }

  private static boolean isText(Object o) {
    return o instanceof String s && !s.isBlank();
  }

  private static boolean url(Object o) {
    if (!isText(o)) return false;
    try {
      URI u = URI.create(((String) o).trim());
      return u.getHost() != null && ("https".equals(u.getScheme()) || "http".equals(u.getScheme()));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  /**
   * Reads a connection file. Valid entries are staged (replacing an earlier one); for a connection
   * already imported the entry is applied at once.
   */
  public Map<String, Object> upload(String json) {
    Map<String, Object> file;
    try {
      file = Json.read(json);
    } catch (Exception e) {
      throw new Migration.Refused("invalid_file", "The connection file is not a JSON object.");
    }
    if (file == null)
      throw new Migration.Refused("invalid_file", "The connection file is not a JSON object.");
    int staged = 0, applied = 0;
    List<Object> errors = new ArrayList<>();
    Directory dir = new Directory(ctx);
    for (Map.Entry<String, Object> e : file.entrySet()) {
      List<String> errs = validate(e.getKey(), e.getValue());
      if (!errs.isEmpty()) {
        errors.add(Json.obj().with("connection_id", e.getKey()).with("errors", errs));
        continue;
      }
      @SuppressWarnings("unchecked")
      Map<String, Object> entry = (Map<String, Object>) e.getValue();
      stage(e.getKey(), entry);
      IdentityProviderModel idp = dir.idpByConnectionId(e.getKey());
      if (idp != null && isMigrated(idp)) {
        // already imported: apply now, through the same path as the import
        Map<String, Object> conn = new java.util.LinkedHashMap<>(dir.connectionJson(idp));
        conn.put(
            "state",
            idp.isEnabled() || "true".equals(idp.getConfig().get(ConnectionImport.NEEDS_DETAILS))
                ? "active"
                : "inactive");
        new ConnectionImport(ctx).importConnection(conn);
        applied++;
      } else staged++;
    }
    return Json.obj()
        .with("object", "connection_file")
        .with("entries", file.size())
        .with("staged", staged)
        .with("applied", applied)
        .with("errors", errors);
  }

  private void stage(String connectionId, Map<String, Object> entry) {
    WosMigrationConnectionEntity r = new SsoTracker(ctx).row(connectionId, true);
    r.setConfigEnc(Crypto.encrypt(ctx.session, ctx.realm, Json.write(entry)));
    Object acs =
        "saml".equals(entry.get("type")) ? entry.get("acs_url") : entry.get("redirect_uri");
    if (acs instanceof String s) r.setCurrentAcsUrl(s);
    r.setUpdatedAt(ctx.now());
  }

  /** The staged entry of a connection, removed as it is taken; null when there is none. */
  public Map<String, Object> take(String connectionId) {
    WosMigrationConnectionEntity r = new SsoTracker(ctx).row(connectionId, false);
    if (r == null || r.getConfigEnc() == null) return null;
    Map<String, Object> e = Json.read(Crypto.decrypt(ctx.session, ctx.realm, r.getConfigEnc()));
    r.setConfigEnc(null);
    return e;
  }

  public long stagedCount() {
    return ctx.em
        .createQuery(
            "select count(c) from WosMigrationConnectionEntity c where c.realmId = :r and c.configEnc is not null",
            Long.class)
        .setParameter("r", ctx.realm.getId())
        .getSingleResult();
  }

  public void clearStaged() {
    ctx.em
        .createQuery(
            "update WosMigrationConnectionEntity c set c.configEnc = null where c.realmId = :r")
        .setParameter("r", ctx.realm.getId())
        .executeUpdate();
  }

  static boolean isMigrated(IdentityProviderModel idp) {
    return WorkOS.SAML_PROVIDER_ID.equals(idp.getProviderId())
        || WorkOS.OIDC_PROVIDER_ID.equals(idp.getProviderId());
  }
}
