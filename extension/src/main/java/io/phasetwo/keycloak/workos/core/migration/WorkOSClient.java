package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.util.Json;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.jbosslog.JBossLog;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpRequestBase;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.util.EntityUtils;
import org.keycloak.connections.httpclient.HttpClientProvider;
import org.keycloak.models.KeycloakSession;

/**
 * A client of the WorkOS API that can only read (plan §4): every method issues a {@code GET},
 * except {@link #authenticatePassword}, the password fallback's check, which changes no WorkOS
 * data; {@link #scimTokenStatus} reads a directory's SCIM endpoint with the IdP's token instead of
 * the key. Pages with WorkOS's {@code after} cursor and {@code limit=100}, honours {@code Retry-After}
 * on 429 and backs off on 5xx, times out after 10 s, and keeps to a per-environment request rate.
 * The key is sent only in the {@code Authorization} header and never logged.
 */
@JBossLog
public final class WorkOSClient {
  public static final String DEFAULT_BASE_URL = "https://api.workos.com";
  private static final RequestConfig REQUEST =
      RequestConfig.custom()
          .setConnectTimeout(10_000)
          .setConnectionRequestTimeout(10_000)
          .setSocketTimeout(10_000)
          .build();
  private static final RequestConfig AUTH_REQUEST =
      RequestConfig.custom()
          .setConnectTimeout(5_000)
          .setConnectionRequestTimeout(5_000)
          .setSocketTimeout(5_000)
          .build();
  private static final int MAX_TRIES = 5;

  /** The base URL of the WorkOS API; server-wide, so no environment can point its key elsewhere. */
  private static volatile String baseUrl = DEFAULT_BASE_URL;

  private static volatile int requestsPerSecond = 20;

  private static final Map<String, long[]> buckets = new ConcurrentHashMap<>();

  public static void configure(String base, int rps) {
    if (base != null && !base.isBlank()) baseUrl = base.replaceAll("/+$", "");
    if (rps > 0) requestsPerSecond = rps;
  }

  public static String baseUrl() {
    return baseUrl;
  }

  private final KeycloakSession session;
  private final String key;
  private final String bucket;

  /**
   * @param bucket the rate limit's key (the environment)
   */
  public WorkOSClient(KeycloakSession session, String key, String bucket) {
    this.session = session;
    this.key = key;
    this.bucket = bucket;
  }

  /** A WorkOS error answer: its status and body. */
  public static class ApiError extends RuntimeException {
    public final int status;
    public final Map<String, Object> body;

    public ApiError(int status, Map<String, Object> body, String path) {
      super("WorkOS answered " + status + " to GET " + path.replaceAll("\\?.*", ""));
      this.status = status;
      this.body = body;
    }
  }

  /** One page of a list: its objects and the cursor of the next page (null at the end). */
  public record Page(List<Map<String, Object>> data, String after) {}

  /** {@code GET path} with the query parameters given (values may be lists: repeated). */
  public Map<String, Object> get(String path, Map<String, ?> query) {
    String url = baseUrl + path + query(query);
    String body = send(new HttpGet(url), path, REQUEST);
    if (body == null || body.isBlank()) return Map.of();
    if (body.trim().startsWith("["))
      return Map.of("data", Json.MAPPER.convertValue(read(body, List.class), List.class));
    return Json.read(body);
  }

  public Map<String, Object> get(String path) {
    return get(path, Map.of());
  }

  /** A list page: {@code limit=100}, oldest first, after the cursor. */
  @SuppressWarnings("unchecked")
  public Page page(String path, Map<String, ?> query, String after) {
    Map<String, Object> q = new java.util.LinkedHashMap<>(query);
    q.putIfAbsent("limit", 100);
    if (after != null) q.put("after", after);
    Map<String, Object> r = get(path, q);
    List<Map<String, Object>> data =
        r.get("data") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
    String next = null;
    if (r.get("list_metadata") instanceof Map<?, ?> lm && lm.get("after") instanceof String a)
      next = a;
    return new Page(data, next);
  }

  /** Every page of a list, for small lists (roles, an organization's roles, its IT contacts). */
  public List<Map<String, Object>> all(String path, Map<String, ?> query) {
    List<Map<String, Object>> out = new ArrayList<>();
    String after = null;
    for (int i = 0; i < 1000; i++) {
      Page p = page(path, query, after);
      out.addAll(p.data());
      if (p.after() == null || p.data().isEmpty()) break;
      after = p.after();
    }
    return out;
  }

  /** The answer of {@code POST /user_management/authenticate}: its status and body. */
  public record AuthAnswer(int status, Map<String, Object> body) {}

  /**
   * The password fallback's check (plan Phase 4, D-71): {@code POST /user_management/authenticate}
   * with the password grant. 5 s timeout; no retry. Null on a network error or timeout.
   */
  public AuthAnswer authenticatePassword(String clientId, String email, String password) {
    HttpPost post = new HttpPost(baseUrl + "/user_management/authenticate");
    post.setConfig(AUTH_REQUEST);
    post.setHeader("Content-Type", "application/json");
    post.setHeader("User-Agent", "TwerkOS-Migration/1.0");
    Map<String, Object> b = new java.util.LinkedHashMap<>();
    b.put("client_id", clientId);
    b.put("client_secret", key);
    b.put("grant_type", "password");
    b.put("email", email);
    b.put("password", password);
    post.setEntity(new ByteArrayEntity(Json.write(b).getBytes(StandardCharsets.UTF_8)));
    try (CloseableHttpResponse res =
        session.getProvider(HttpClientProvider.class).getHttpClient().execute(post)) {
      String body = res.getEntity() == null ? "" : EntityUtils.toString(res.getEntity());
      Map<String, Object> m;
      try {
        m = body.isBlank() ? Map.of() : Json.read(body);
      } catch (Exception e) {
        m = Map.of();
      }
      return new AuthAnswer(res.getStatusLine().getStatusCode(), m);
    } catch (IOException e) {
      log.debugf("WorkOS password check failed: %s", e.getClass().getSimpleName());
      return null;
    }
  }

  /**
   * The directory token check (plan §7.3, D-4): {@code GET {scimUrl}/Users?count=1} with the IdP's
   * bearer token, which reads and changes nothing on WorkOS (Phase 0.3). Returns WorkOS's status, or
   * 0 on a network error or timeout. 5 s timeout, no retry; the token goes only in the header and is
   * never logged.
   */
  public static int scimTokenStatus(KeycloakSession session, String scimUrl, String token) {
    HttpGet get = new HttpGet(scimUrl.replaceAll("/+$", "") + "/Users?count=1");
    get.setConfig(AUTH_REQUEST);
    get.setHeader("Authorization", "Bearer " + token);
    get.setHeader("Accept", "application/scim+json");
    get.setHeader("User-Agent", "TwerkOS-Migration/1.0");
    try (CloseableHttpResponse res =
        session.getProvider(HttpClientProvider.class).getHttpClient().execute(get)) {
      if (res.getEntity() != null) EntityUtils.consume(res.getEntity());
      return res.getStatusLine().getStatusCode();
    } catch (IOException e) {
      log.debugf("WorkOS SCIM token check failed: %s", e.getClass().getSimpleName());
      return 0;
    }
  }

  /** An answer of a directory's WorkOS SCIM endpoint: its status (0: no answer) and JSON body. */
  public record ScimAnswer(int status, Map<String, Object> body) {}

  /**
   * {@code GET {scimUrl}{pathAndQuery}} with the IdP's bearer token (plan §7.3's id mapping: {@code
   * /Users}, {@code /Groups}, one resource by id), which changes nothing on WorkOS. 10 s timeout, no
   * retry; the token goes only in the header and is never logged. Status 0 on a network error,
   * timeout or a body that is not JSON.
   */
  public static ScimAnswer scimGet(
      KeycloakSession session, String scimUrl, String token, String pathAndQuery) {
    HttpGet get = new HttpGet(scimUrl.replaceAll("/+$", "") + pathAndQuery);
    get.setConfig(REQUEST);
    get.setHeader("Authorization", "Bearer " + token);
    get.setHeader("Accept", "application/scim+json");
    get.setHeader("User-Agent", "TwerkOS-Migration/1.0");
    try (CloseableHttpResponse res =
        session.getProvider(HttpClientProvider.class).getHttpClient().execute(get)) {
      String body = res.getEntity() == null ? "" : EntityUtils.toString(res.getEntity());
      int status = res.getStatusLine().getStatusCode();
      Map<String, Object> m;
      try {
        m = body.isBlank() ? Map.of() : Json.read(body);
      } catch (Exception e) {
        if (status == 200) return new ScimAnswer(0, Map.of());
        m = Map.of();
      }
      return new ScimAnswer(status, m);
    } catch (IOException e) {
      log.debugf("WorkOS SCIM read failed: %s", e.getClass().getSimpleName());
      return new ScimAnswer(0, Map.of());
    }
  }

  private String send(HttpRequestBase req, String path, RequestConfig cfg) {
    req.setConfig(cfg);
    req.setHeader("Authorization", "Bearer " + key);
    req.setHeader("Accept", "application/json");
    req.setHeader("User-Agent", "TwerkOS-Migration/1.0");
    long backoff = 500;
    for (int attempt = 1; ; attempt++) {
      throttle();
      int status;
      String body;
      String retryAfter = null;
      try (CloseableHttpResponse res =
          session.getProvider(HttpClientProvider.class).getHttpClient().execute(req)) {
        status = res.getStatusLine().getStatusCode();
        body = res.getEntity() == null ? "" : EntityUtils.toString(res.getEntity());
        if (res.getFirstHeader("Retry-After") != null)
          retryAfter = res.getFirstHeader("Retry-After").getValue();
      } catch (IOException e) {
        if (attempt >= MAX_TRIES)
          throw new ApiError(0, Map.of("message", e.getClass().getSimpleName()), path);
        sleep(backoff);
        backoff *= 2;
        continue;
      }
      if (status >= 200 && status < 300) return body;
      if ((status == 429 || status >= 500) && attempt < MAX_TRIES) {
        long wait = backoff;
        if (retryAfter != null)
          try {
            wait = Math.min(60_000, Long.parseLong(retryAfter.trim()) * 1000);
          } catch (NumberFormatException ignored) {
          }
        log.debugf(
            "WorkOS answered %s to GET %s; retrying in %s ms",
            (Object) status, path, (Object) wait);
        sleep(wait);
        backoff *= 2;
        continue;
      }
      Map<String, Object> m;
      try {
        m = body.isBlank() ? Map.of() : Json.read(body);
      } catch (Exception e) {
        m = Map.of("message", "not JSON");
      }
      throw new ApiError(status, m, path);
    }
  }

  /** At most {@code requestsPerSecond} requests per second per environment. */
  private void throttle() {
    long[] b = buckets.computeIfAbsent(bucket, k -> new long[] {0, 0});
    while (true) {
      long wait;
      synchronized (b) {
        long now = System.currentTimeMillis();
        long second = now / 1000;
        if (b[0] != second) {
          b[0] = second;
          b[1] = 0;
        }
        if (b[1] < requestsPerSecond) {
          b[1]++;
          return;
        }
        wait = (second + 1) * 1000 - now;
      }
      sleep(wait);
    }
  }

  private static void sleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrupted");
    }
  }

  private static String query(Map<String, ?> q) {
    if (q == null || q.isEmpty()) return "";
    StringBuilder sb = new StringBuilder();
    q.forEach(
        (k, v) -> {
          if (v == null) return;
          List<?> vs = v instanceof List<?> l ? l : List.of(v);
          for (Object x : vs)
            sb.append(sb.length() == 0 ? '?' : '&')
                .append(URLEncoder.encode(k, StandardCharsets.UTF_8))
                .append('=')
                .append(URLEncoder.encode(String.valueOf(x), StandardCharsets.UTF_8));
        });
    return sb.toString();
  }

  private static <T> T read(String body, Class<T> type) {
    try {
      return Json.MAPPER.readValue(body, type);
    } catch (IOException e) {
      throw new IllegalStateException("not JSON");
    }
  }
}
