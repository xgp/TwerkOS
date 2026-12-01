package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.phasetwo.keycloak.workos.resource.WorkOSAdminResource;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * Every admin UI route (the {@code dashboard} sub-resource and {@code environments}) is described
 * in {@code openapi/dashboard.yaml}, and the file describes no route that does not exist. The SPA's
 * client is generated from that file.
 */
class DashboardContractTest {
  private static final Map<Class<? extends Annotation>, String> VERBS =
      Map.of(
          GET.class, "get",
          POST.class, "post",
          PUT.class, "put",
          DELETE.class, "delete",
          PATCH.class, "patch");

  @Test
  void everyRouteIsInTheOpenApiFileAndNothingElse() throws Exception {
    Set<String> code = new TreeSet<>();
    walk(WorkOSAdminResource.class, "", code, 0);
    code.removeIf(
        r ->
            !(r.contains(" /dashboard")
                || r.contains(" /environments")
                || r.endsWith(" /team")
                || r.contains(" /team/")));

    Set<String> spec = new TreeSet<>();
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
                            if (VERBS.containsValue(m)) spec.add(m + " " + p.getKey());
                          }));
    }

    Set<String> missing = new TreeSet<>(code);
    missing.removeAll(spec);
    Set<String> extra = new TreeSet<>(spec);
    extra.removeAll(code);
    assertThat("routes not in dashboard.yaml", missing, is(empty()));
    assertThat("dashboard.yaml routes with no code", extra, is(empty()));
  }

  /** Collects "verb /path" for resource methods, following sub-resource locators. */
  private static void walk(Class<?> type, String prefix, Set<String> out, int depth) {
    if (depth > 6) return;
    for (Method m :
        type.getMethods()) { // public, inherited included (settings classes extend each other)
      Path p = m.getAnnotation(Path.class);
      String path = p == null ? prefix : join(prefix, p.value());
      String verb = null;
      for (var e : VERBS.entrySet()) if (m.isAnnotationPresent(e.getKey())) verb = e.getValue();
      if (verb != null) out.add(verb + " " + (path.isEmpty() ? "/" : path));
      else if (p != null) walk(m.getReturnType(), path, out, depth + 1);
    }
  }

  private static String join(String prefix, String segment) {
    if (segment.isEmpty() || segment.equals("/"))
      return prefix; // a locator for several first segments
    String s = segment.startsWith("/") ? segment : "/" + segment;
    if (s.endsWith("/") && s.length() > 1) s = s.substring(0, s.length() - 1);
    return prefix + s;
  }
}
