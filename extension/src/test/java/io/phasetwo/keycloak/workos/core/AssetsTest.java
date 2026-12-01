package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.keycloak.workos.util.SvgSanitizer;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Asset limits and SVG sanitising (implementation spec §6.1). */
class AssetsTest {
  private static byte[] png(int w, int h) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", out);
    return out.toByteArray();
  }

  private static String svg(String body) {
    return new String(
        SvgSanitizer.sanitize(
            ("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\"10\" height=\"10\">"
                    + body
                    + "</svg>")
                .getBytes(StandardCharsets.UTF_8)),
        StandardCharsets.UTF_8);
  }

  @Test
  void limits() throws Exception {
    Assets.check("logo", "image/png", png(400, 160));
    Assets.check("logo_icon", "image/png", png(200, 200));
    Assets.check("favicon", "image/png", png(32, 32));
    assertThrows(WorkOSException.class, () -> Assets.check("logo", "image/png", png(400, 100)));
    assertThrows(
        WorkOSException.class, () -> Assets.check("logo_icon", "image/png", png(300, 200)));
    assertThrows(WorkOSException.class, () -> Assets.check("favicon", "image/png", png(16, 16)));
    assertThrows(WorkOSException.class, () -> Assets.check("logo", "image/gif", png(400, 200)));
    assertThrows(
        WorkOSException.class, () -> Assets.check("favicon", "image/png", new byte[101 * 1024]));
    assertThrows(
        WorkOSException.class, () -> Assets.check("logo", "image/png", new byte[401 * 1024]));
    assertThrows(
        WorkOSException.class, () -> Assets.check("logo", "image/png", "not an image".getBytes()));
    assertThrows(WorkOSException.class, () -> Assets.check("banner", "image/png", png(400, 200)));
  }

  @Test
  void svgLosesScriptsHandlersAndExternalReferences() {
    String s =
        svg(
            "<script>alert(1)</script><rect width=\"5\" height=\"5\" onload=\"alert(2)\" fill=\"red\"/>"
                + "<a href=\"javascript:alert(3)\"><text>x</text></a>"
                + "<image xlink:href=\"https://evil.example/x.png\"/><use href=\"#ok\"/>"
                + "<foreignObject><div>html</div></foreignObject>"
                + "<style>@import url(https://evil.example/x.css);</style>"
                + "<rect style=\"fill:url(https://evil.example/f)\"/>");
    assertThat(s, not(containsString("script")));
    assertThat(s, not(containsString("onload")));
    assertThat(s, not(containsString("javascript:")));
    assertThat(s, not(containsString("evil.example")));
    assertThat(s, not(containsString("foreignObject")));
    assertThat(s, containsString("fill=\"red\""));
    assertThat(s, containsString("href=\"#ok\""));
  }

  @Test
  void svgWithAnEntityOrNotSvgIsRefused() {
    String xxe =
        "<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><svg xmlns=\"http://www.w3.org/2000/svg\">&x;</svg>";
    assertThat(SvgSanitizer.sanitize(xxe.getBytes(StandardCharsets.UTF_8)), nullValue());
    assertThat(SvgSanitizer.sanitize("<html/>".getBytes(StandardCharsets.UTF_8)), nullValue());
    assertThrows(
        WorkOSException.class,
        () -> Assets.check("logo", "image/svg+xml", xxe.getBytes(StandardCharsets.UTF_8)));
  }
}
