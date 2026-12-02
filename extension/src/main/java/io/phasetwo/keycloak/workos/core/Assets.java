package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosAssetEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.SvgSanitizer;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;

/**
 * Branding images of an environment (implementation spec §6.1): logos and logo icons up to 400 KB
 * and at least 160 px high (icons square), favicons up to 100 KB and at least 32×32. SVG is
 * sanitised; raster images are measured when the JDK can read them (PNG, JPEG, GIF). Served at
 * {@code /realms/<realm>/workos/assets/<id>}, immutable.
 */
public final class Assets {
  public static final int LOGO_MAX = 400 * 1024;
  public static final int FAVICON_MAX = 100 * 1024;
  static final Set<String> LOGO_TYPES = Set.of("image/png", "image/jpeg", "image/svg+xml");
  static final Set<String> FAVICON_TYPES =
      Set.of(
          "image/png",
          "image/jpeg",
          "image/gif",
          "image/svg+xml",
          "image/webp",
          "image/avif",
          "image/x-icon",
          "image/vnd.microsoft.icon");

  private final Ctx ctx;

  public Assets(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The checked bytes to store for an upload, or a 422 in WorkOS's validation format naming the field "file". */
  public static byte[] check(String kind, String contentType, byte[] bytes) {
    boolean favicon = "favicon".equals(kind);
    if (!Set.of("logo", "logo_icon", "favicon").contains(kind))
      throw WorkOSException.validation("kind", "logo, logo_icon or favicon");
    Set<String> types = favicon ? FAVICON_TYPES : LOGO_TYPES;
    if (contentType == null || !types.contains(contentType))
      throw WorkOSException.validation(
          "file", favicon ? "Use PNG, JPEG, GIF, SVG, WebP, AVIF or ICO" : "Use PNG, JPEG or SVG");
    int max = favicon ? FAVICON_MAX : LOGO_MAX;
    if (bytes == null || bytes.length == 0 || bytes.length > max)
      throw WorkOSException.validation("file", "Must be under " + (max / 1024) + " KB");
    if ("image/svg+xml".equals(contentType)) {
      byte[] clean = SvgSanitizer.sanitize(bytes);
      if (clean == null) throw WorkOSException.validation("file", "Not a valid SVG image");
      return clean;
    }
    BufferedImage img = null;
    try {
      img = ImageIO.read(new ByteArrayInputStream(bytes));
    } catch (Exception ignored) {
      // the JDK reads PNG, JPEG and GIF; other favicon types are stored unmeasured
    }
    if (img == null && Set.of("image/png", "image/jpeg", "image/gif").contains(contentType))
      throw WorkOSException.validation("file", "Not a valid image");
    if (img != null) {
      if (favicon && (img.getWidth() < 32 || img.getHeight() < 32))
        throw WorkOSException.validation("file", "At least 32×32 pixels");
      if (!favicon && img.getHeight() < 160)
        throw WorkOSException.validation("file", "At least 160 pixels high");
      if ("logo_icon".equals(kind) && img.getWidth() != img.getHeight())
        throw WorkOSException.validation("file", "A logo icon is square (1:1)");
    }
    return bytes;
  }

  public Map<String, Object> upload(String kind, String variant, String contentType, byte[] raw) {
    byte[] bytes = check(kind, contentType, raw);
    WosAssetEntity a = new WosAssetEntity();
    a.setId(Ids.id("asset"));
    a.setRealmId(ctx.realm.getId());
    a.setKind(kind);
    a.setVariant("dark".equals(variant) ? "dark" : "light");
    a.setContentType(contentType);
    a.setBytes(bytes);
    a.setSha256(Ids.sha256(java.util.Base64.getEncoder().encodeToString(bytes)));
    a.setCreatedAt(ctx.now());
    ctx.em.persist(a);
    ctx.em.flush();
    return Json.obj()
        .with("object", "asset")
        .with("id", a.getId())
        .with("kind", a.getKind())
        .with("variant", a.getVariant())
        .with("content_type", contentType)
        .with("url", url(a.getId()));
  }

  /**
   * The asset's address as a host-relative path: the sign-in pages show it on the environment's
   * host and the admin UI on the admin host; emails attach it instead (cid:).
   */
  public String url(String id) {
    return "/realms/" + ctx.realm.getName() + "/workos/assets/" + id;
  }

  /** The asset with this ID in this environment, or null. */
  public WosAssetEntity find(String id) {
    WosAssetEntity a = id == null ? null : ctx.em.find(WosAssetEntity.class, id);
    return a != null && ctx.realm.getId().equals(a.getRealmId()) ? a : null;
  }

  /** The asset ID of a URL of this environment's asset store, or null. */
  public String idOf(String url) {
    String prefix = "/realms/" + ctx.realm.getName() + "/workos/assets/";
    if (url == null) return null;
    int i = url.indexOf(prefix);
    if (i < 0) return null;
    String id = url.substring(i + prefix.length());
    return id.matches("asset_[0-9A-Z]{26}") ? id : null;
  }
}
