package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Acceptance criterion 4 of the admin UI (build plan): a Support Viewer can read and cannot write,
 * enforced by the server. Every write route of {@code openapi/dashboard.yaml} (each one checks its
 * permission area first) answers 403 to a Support Viewer, whatever the IDs in its path.
 */
class SupportViewerWritesTest extends AbstractDashboardTest {
  private static final Set<String> WRITES = Set.of("post", "put", "patch", "delete");

  /** POSTs that change nothing: the email and JWT-template previews render a draft (reads). */
  private static final Set<String> READ_POSTS =
      Set.of(
          "post /dashboard/branding/preview/email",
          "post /dashboard/settings/jwt-template/preview");

  @Test
  void everyWriteRouteRefusesASupportViewer() throws Exception {
    Env env = createEnvironment();
    String viewer = supportViewer(env.realm());
    String teamViewer = teamMemberWithRole("dashboard-support-viewer");
    List<String> routes = new ArrayList<>();
    try (InputStream in = getClass().getResourceAsStream("/openapi/dashboard.yaml")) {
      JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(in);
      root.get("paths")
          .fields()
          .forEachRemaining(
              p ->
                  p.getValue()
                      .fieldNames()
                      .forEachRemaining(
                          m -> {
                            String r = m + " " + p.getKey();
                            if (WRITES.contains(m) && !READ_POSTS.contains(r)) routes.add(r);
                          }));
    }
    assertThat(routes.size() > 60, is(true));
    List<String> wrong = new ArrayList<>();
    for (String r : routes) {
      String method = r.substring(0, r.indexOf(' '));
      String path = r.substring(r.indexOf(' ') + 2).replaceAll("\\{[^}]+}", "x_unknown");
      boolean master = path.startsWith("team") || path.startsWith("environments");
      var req =
          adminAs(master ? teamViewer : viewer, master ? REALM : env.realm(), path)
              .body(Map.of("confirm", "x"));
      int status = req.request(method.toUpperCase()).statusCode();
      if (status != 403) wrong.add(r + " -> " + status);
    }
    assertThat("write routes a Support Viewer is not refused", wrong, is(empty()));
  }
}
