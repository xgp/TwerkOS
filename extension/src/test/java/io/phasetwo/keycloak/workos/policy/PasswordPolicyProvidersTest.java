package io.phasetwo.keycloak.workos.policy;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** zxcvbn thresholds; the breached-password check's k-anonymity request and fail-open behaviour. */
class PasswordPolicyProvidersTest {
  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  @Test
  void zxcvbnThresholds() {
    assertThat(ZxcvbnPasswordPolicyProviderFactory.score("password", List.of()), is(0));
    assertThat(ZxcvbnPasswordPolicyProviderFactory.check("password", List.of(), 1), notNullValue());
    String strong = "correct-horse-battery-staple-92!";
    assertThat(ZxcvbnPasswordPolicyProviderFactory.score(strong, List.of()), is(4));
    for (int n = 1; n <= 4; n++)
      assertThat(ZxcvbnPasswordPolicyProviderFactory.check(strong, List.of(), n), nullValue());
    // the user's own words count against the score
    String own = "dana.acme2026";
    int alone = ZxcvbnPasswordPolicyProviderFactory.score(own, List.of());
    int withUser =
        ZxcvbnPasswordPolicyProviderFactory.score(
            own, List.of("dana.acme2026@acme.test", "dana", "acme"));
    assertThat(withUser <= alone, is(true));
    assertThat(
        ZxcvbnPasswordPolicyProviderFactory.check("Tr0ub4dour", List.of(), 3).getMessage(),
        is("workosPasswordTooWeak"));
  }

  @Test
  void onlyAFiveCharacterPrefixLeavesTheServerAndTheSuffixIsMatchedLocally() throws Exception {
    String hash = PwnedPasswordPolicyProviderFactory.sha1("hunter2");
    assertThat(hash, is("F3BBBD66A63D4BF1747940578EC3D0103530E21D"));
    List<String> paths = new ArrayList<>();
    HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    stub.createContext(
        "/",
        ex -> {
          paths.add(ex.getRequestURI().getPath());
          byte[] body =
              (hash.substring(5) + ":17\r\n" + "0000000000000000000000000000000000A:0\r\n")
                  .getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    stub.start();
    try {
      String base = "http://127.0.0.1:" + stub.getAddress().getPort();
      assertThat(PwnedPasswordPolicyProviderFactory.breached(HTTP, base, "hunter2"), is(true));
      assertThat(
          PwnedPasswordPolicyProviderFactory.breached(HTTP, base, "a different password"),
          is(false));
      assertThat(paths.get(0), is("/range/F3BBB"));
      for (String p : paths) assertThat(p.length(), is("/range/".length() + 5));
    } finally {
      stub.stop(0);
    }
  }

  @Test
  void failsOpenWhenTheServiceCannotBeReached() throws Exception {
    // nothing listens on this port
    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    int port = s.getAddress().getPort();
    s.stop(0);
    assertThat(
        PwnedPasswordPolicyProviderFactory.breached(HTTP, "http://127.0.0.1:" + port, "hunter2"),
        nullValue());
    // an error status fails open too
    HttpServer err = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    err.createContext(
        "/",
        ex -> {
          ex.sendResponseHeaders(503, -1);
          ex.close();
        });
    err.start();
    try {
      assertThat(
          PwnedPasswordPolicyProviderFactory.breached(
              HTTP, "http://127.0.0.1:" + err.getAddress().getPort(), "hunter2"),
          nullValue());
    } finally {
      err.stop(0);
    }
  }
}
