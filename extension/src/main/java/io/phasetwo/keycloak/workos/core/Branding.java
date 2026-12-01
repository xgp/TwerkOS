package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.theme.Theme;

/**
 * An environment's branding (implementation spec §6, UI-D9): one JSON realm attribute,
 * {@value #ATTR}, with Auth.it's field names, read by the {@code twerkos} sign-in theme (through
 * the keycloakify patch that lets exactly this attribute into the page) and by the email
 * attributes builder. A save validates every field, and also writes the realm's display name and
 * the Phase Two keys the admin portal and the SSO wizard read.
 */
public final class Branding {
  public static final String ATTR = "_providerConfig.branding.login";
  public static final String THEME = "twerkos";
  static final String V2 = "_providerConfig.assets.theme.v2.";

  public static final List<String> COLORS =
      List.of(
          "pageBackgroundLight",
          "pageBackgroundDark",
          "containerBackgroundLight",
          "containerBackgroundDark",
          "textColorLight",
          "textColorDark",
          "buttonBackgroundLight",
          "buttonBackgroundDark",
          "buttonTextLight",
          "buttonTextDark",
          "linksLight",
          "linksDark");
  public static final List<String> IMAGES =
      List.of(
          "logoLight",
          "logoDark",
          "logoIconLight",
          "logoIconDark",
          "faviconLight",
          "faviconDark",
          "pageBackgroundImageLight",
          "pageBackgroundImageDark");
  public static final Set<String> RADII = Set.of("0px", "4px", "8px", "12px", "9999px");

  /** The theme's Google Fonts allow-list, plus its generic families. */
  public static final Set<String> FONTS =
      Set.of(
          "sans",
          "serif",
          "mono",
          "Inter",
          "Roboto",
          "Open Sans",
          "Lato",
          "Montserrat",
          "Poppins",
          "Source Sans 3",
          "Nunito",
          "Work Sans",
          "IBM Plex Sans",
          "DM Sans",
          "Manrope",
          "Merriweather",
          "Playfair Display");

  private final Ctx ctx;

  public Branding(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The stored branding (only known fields), with the display name. */
  public Map<String, Object> get() {
    Map<String, Object> stored = stored();
    String dn = ctx.realm.getDisplayName();
    return Json.obj()
        .with("object", "branding")
        .with("display_name", dn == null || dn.isBlank() ? ctx.realm.getName() : dn)
        .with("login", stored)
        .with("theme_installed", themeInstalled())
        .with("theme_active", THEME.equals(ctx.realm.getLoginTheme()));
  }

  private Map<String, Object> stored() {
    String raw = ctx.realm.getAttribute(ATTR);
    if (raw == null || raw.isBlank()) return new LinkedHashMap<>();
    try {
      return new LinkedHashMap<>(Json.read(raw));
    } catch (RuntimeException e) {
      return new LinkedHashMap<>();
    }
  }

  public boolean themeInstalled() {
    try {
      return ctx.session.theme().nameSet(Theme.Type.LOGIN).contains(THEME);
    } catch (Exception e) {
      return false;
    }
  }

  /** Makes the sign-in pages and emails use the TwerkOS theme when it is installed. */
  public void useTheme() {
    if (!themeInstalled()) return;
    if (!THEME.equals(ctx.realm.getLoginTheme())) ctx.realm.setLoginTheme(THEME);
    try {
      if (ctx.session.theme().nameSet(Theme.Type.EMAIL).contains(THEME)
          && !THEME.equals(ctx.realm.getEmailTheme())) ctx.realm.setEmailTheme(THEME);
    } catch (Exception ignored) {
      // no email theme in the JAR: Keycloak's stays
    }
  }

  private static String str(Object o) {
    return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
  }

  /** Validates a draft field by field; returns the fields to store. */
  public Map<String, Object> validate(Map<String, Object> draft) {
    List<String[]> errs = new ArrayList<>();
    Map<String, Object> out = new LinkedHashMap<>();
    for (String k : COLORS) {
      String v = str(draft.get(k));
      if (v == null) continue;
      v = v.startsWith("#") ? v.substring(1) : v;
      if (!v.matches("[0-9a-fA-F]{6}")) errs.add(new String[] {k, "A six-digit hex colour"});
      else out.put(k, v.toLowerCase());
    }
    for (String k : List.of("borderRadius", "containerBorderRadius")) {
      String v = str(draft.get(k));
      if (v == null) continue;
      if (!RADII.contains(v)) errs.add(new String[] {k, "None, Small, Medium, Large or Full"});
      else out.put(k, v);
    }
    for (String k : List.of("titleFont", "textFont")) {
      String v = str(draft.get(k));
      if (v == null) continue;
      if (!FONTS.contains(v)) errs.add(new String[] {k, "Choose a font from the list"});
      else out.put(k, v);
    }
    String appearance = str(draft.get("appearance"));
    if (appearance != null) {
      if (!Set.of("system", "light", "dark").contains(appearance))
        errs.add(new String[] {"appearance", "System, Light or Dark"});
      else out.put("appearance", appearance);
    }
    String logoDisplay = str(draft.get("logoDisplay"));
    if (logoDisplay != null) {
      if (!Set.of("icon", "logo", "none").contains(logoDisplay))
        errs.add(new String[] {"logoDisplay", "Logo icon, Logo or None"});
      else out.put("logoDisplay", logoDisplay);
    }
    Assets assets = new Assets(ctx);
    for (String k : IMAGES) {
      String v = str(draft.get(k));
      if (v == null) continue;
      String id = assets.idOf(v);
      if (id == null || assets.find(id) == null)
        errs.add(new String[] {k, "Upload the image to this environment"});
      else out.put(k, assets.url(id));
    }
    for (String k : List.of("termsUrl", "privacyUrl")) {
      String v = str(draft.get(k));
      if (v == null) continue;
      if (!v.matches("https?://[^\\s\"'<>]+")) errs.add(new String[] {k, "An http(s) URL"});
      else out.put(k, v);
    }
    String css = draft.get("customCss") == null ? null : String.valueOf(draft.get("customCss"));
    if (css != null && !css.isBlank()) {
      String lc = css.toLowerCase();
      if (css.length() > 20_000) errs.add(new String[] {"customCss", "At most 20,000 characters"});
      else if (lc.contains("</")
          || lc.contains("@import")
          || lc.contains("javascript:")
          || lc.contains("expression("))
        errs.add(new String[] {"customCss", "Plain CSS rules only (no @import or markup)"});
      else out.put("customCss", css);
    }
    Object signup = stored().get("signupEnabled");
    if (signup instanceof Boolean b) out.put("signupEnabled", b); // owned by the sign-up setting
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    return out;
  }

  /** Saves the branding, the display name and the derived Phase Two keys, in one transaction. */
  public Map<String, Object> save(Map<String, Object> draft, String displayName) {
    Map<String, Object> b = validate(draft);
    if (displayName != null) {
      String dn = displayName.trim();
      if (dn.isEmpty()) throw WorkOSException.validation("display_name", "Enter a display name");
      if (dn.length() > 255)
        throw WorkOSException.validation("display_name", "At most 255 characters");
      ctx.realm.setDisplayName(dn);
      ctx.realm.setDisplayNameHtml(null);
    }
    ctx.realm.setAttribute(ATTR, Json.write(b));
    derive(b);
    useTheme();
    return get();
  }

  /** The sign-up setting keeps {@code signupEnabled} in the branding, for the theme's sign-up link. */
  public void setSignupEnabled(boolean on) {
    Map<String, Object> b = stored();
    b.put("signupEnabled", on);
    ctx.realm.setAttribute(ATTR, Json.write(b));
  }

  /** Reset to defaults: the branding and the derived keys go; the sign-up flag stays. */
  public Map<String, Object> reset() {
    Object signup = stored().get("signupEnabled");
    ctx.realm.removeAttribute(ATTR);
    if (signup instanceof Boolean s && !s) setSignupEnabled(false);
    for (String k :
        List.of(
            "background",
            "primary",
            "primaryForeground",
            "radius",
            "fontFamily",
            "darkBackground",
            "darkPrimary",
            "darkPrimaryForeground")) ctx.realm.removeAttribute(V2 + k);
    for (String k : List.of("logo", "favicon", "appicon"))
      ctx.realm.removeAttribute("_providerConfig.assets." + k + ".url");
    ctx.realm.removeAttribute("_providerConfig.wizard.appName");
    return get();
  }

  private void set(String key, Object v) {
    if (v == null) ctx.realm.removeAttribute(key);
    else ctx.realm.setAttribute(key, String.valueOf(v));
  }

  private static String hex(Object v) {
    return v == null ? null : "#" + v;
  }

  /** The keys Phase Two's admin portal and idp-wizard read (validation check 4). */
  private void derive(Map<String, Object> b) {
    set(V2 + "background", hex(b.get("pageBackgroundLight")));
    set(V2 + "primary", hex(b.get("buttonBackgroundLight")));
    set(V2 + "primaryForeground", hex(b.get("buttonTextLight")));
    set(V2 + "darkBackground", hex(b.get("pageBackgroundDark")));
    set(V2 + "darkPrimary", hex(b.get("buttonBackgroundDark")));
    set(V2 + "darkPrimaryForeground", hex(b.get("buttonTextDark")));
    set(V2 + "radius", b.get("borderRadius"));
    Object font = b.get("textFont");
    set(
        V2 + "fontFamily",
        font == null || Set.of("sans", "serif", "mono").contains(font) ? null : font);
    set("_providerConfig.assets.logo.url", b.get("logoLight"));
    set("_providerConfig.assets.favicon.url", b.get("faviconLight"));
    set("_providerConfig.assets.appicon.url", b.get("logoIconLight"));
    String dn = ctx.realm.getDisplayName();
    set("_providerConfig.wizard.appName", dn == null || dn.isBlank() ? null : dn);
  }
}
