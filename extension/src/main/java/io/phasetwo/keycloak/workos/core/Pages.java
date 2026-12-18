package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthRequestEntity;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;

/** Minimal server-rendered pages for the hosted bridge: error page and organization picker. */
public final class Pages {
  private Pages() {}

  private static String esc(String s) {
    if (s == null) return "";
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;");
  }

  private static String page(String title, String body) {
    return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
        + "<title>"
        + esc(title)
        + "</title><style>body{font-family:system-ui,sans-serif;max-width:28rem;margin:4rem auto;padding:0 1rem;color:#1a1a1a}"
        + "button{display:block;width:100%;padding:.7rem;margin:.4rem 0;font-size:1rem;border:1px solid #ccc;border-radius:6px;background:#fff;cursor:pointer}"
        + "button:hover{background:#f3f3f3}code{background:#f3f3f3;padding:.1rem .3rem}</style></head><body>"
        + body
        + "</body></html>";
  }

  public static Response error(int status, String code, String message) {
    String html =
        page(
            "Sign-in error",
            "<h1>Sign-in error</h1><p>"
                + esc(message)
                + "</p><p><code>"
                + esc(code)
                + "</code></p>");
    return Response.status(status)
        .type(MediaType.TEXT_HTML_TYPE.withCharset("utf-8"))
        .header("Cache-Control", "no-store")
        .header("X-WorkOS-Error", code)
        .entity(html)
        .build();
  }

  public static Response organizationPicker(
      Ctx ctx, WosAuthRequestEntity r, List<OrganizationModel> orgs, Directory dir) {
    StringBuilder sb =
        new StringBuilder("<h1>Choose an organization</h1><form method=\"post\" action=\"")
            .append(esc(ctx.realmUrl() + "/workos/callback/organization"))
            .append("\">")
            .append("<input type=\"hidden\" name=\"request\" value=\"")
            .append(esc(r.getId()))
            .append("\">")
            .append("<input type=\"hidden\" name=\"csrf\" value=\"")
            .append(esc(r.getCsrf()))
            .append("\">");
    for (OrganizationModel o : orgs) {
      sb.append("<button type=\"submit\" name=\"organization_id\" value=\"")
          .append(esc(dir.orgId(o)))
          .append("\">")
          .append(esc(dir.orgName(o)))
          .append("</button>");
    }
    sb.append("</form>");
    return Response.ok(
            page("Choose an organization", sb.toString()),
            MediaType.TEXT_HTML_TYPE.withCharset("utf-8"))
        .header("Cache-Control", "no-store")
        .header("X-Frame-Options", "DENY")
        .build();
  }

  /** A setup link with several features: which one to set up now. */
  public static Response setupChooser(String launchUrl, String orgName, List<String> intents) {
    StringBuilder sb =
        new StringBuilder("<h1>Set up ")
            .append(esc(orgName))
            .append("</h1><p>Choose what to set up.</p>");
    for (String i : intents) {
      String label =
          switch (i) {
            case "sso" -> "Single Sign-On";
            case "dsync" -> "Directory Sync";
            case "domain_verification" -> "Domain Verification";
            default -> i;
          };
      sb.append("<form method=\"get\" action=\"")
          .append(esc(launchUrl))
          .append("\"><button type=\"submit\" name=\"intent\" value=\"")
          .append(esc(i))
          .append("\">")
          .append(esc(label))
          .append("</button></form>");
    }
    return Response.ok(
            page("Set up " + orgName, sb.toString()), MediaType.TEXT_HTML_TYPE.withCharset("utf-8"))
        .header("Cache-Control", "no-store")
        .header("X-Frame-Options", "DENY")
        .header("Referrer-Policy", "no-referrer")
        .build();
  }

  public static Response signedOut() {
    return Response.ok(
            page("Signed out", "<h1>You are signed out.</h1>"),
            MediaType.TEXT_HTML_TYPE.withCharset("utf-8"))
        .build();
  }
}
