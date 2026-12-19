package io.phasetwo.keycloak.workos;

import static io.restassured.RestAssured.given;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jboss.shrinkwrap.resolver.api.maven.Maven;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.RealmRepresentation;
import org.testcontainers.utility.MountableFile;

/**
 * Starts Keycloak with this extension (from {@code target/classes}) and the sibling extensions it
 * runs beside, and gives tests a realm bound as a WorkOS environment.
 *
 * <p>The server has no context path: {@code /auth} is one of the WorkOS root paths the extension
 * serves ({@code /auth/factors}). An environment is reached by its hostname, so requests carry a
 * {@code Host} header naming it.
 */
public abstract class AbstractTestBase {
  public static final String KEYCLOAK_VERSION = System.getProperty("keycloak-version", "26.8.3");
  public static final String KEYCLOAK_IMAGE =
      String.format("quay.io/phasetwo/keycloak-crdb:%s", KEYCLOAK_VERSION);
  public static final String REALM = "master";
  public static final String ADMIN_CLI = "admin-cli";
  public static final ObjectMapper objectMapper =
      new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

  /**
   * groupId:artifactId of the libraries the server needs beside this extension: keycloak-orgs and
   * what it needs in turn. Each must be declared in pom.xml; resolution is non-transitive.
   */
  static final String[] deps = {
    "io.phasetwo.keycloak:keycloak-orgs",
    "io.phasetwo.keycloak:keycloak-scim-server",
    "io.phasetwo.keycloak:keycloak-events",
    "dnsjava:dnsjava",
    "com.nulab-inc:zxcvbn",
    "io.phasetwo.keycloak:keycloak-themes",
    "org.wildfly.client:wildfly-client-config",
    "org.jboss.resteasy:resteasy-client",
    "org.jboss.resteasy:resteasy-client-api",
    "org.keycloak:keycloak-admin-client"
  };

  /** The TwerkOS sign-in theme, when it has been built (../login-theme: pnpm build-keycloak-theme). */
  public static final File LOGIN_THEME =
      new File("../login-theme/dist_keycloak/twerkos-login-theme.jar");

  /**
   * Third-party providers that are not on Maven Central, fetched by the build into {@code
   * target/test-providers} with a pinned digest (pom.xml): keycloak-bcrypt (D-69).
   */
  public static final File TEST_PROVIDERS = new File("target/test-providers");

  public static List<File> getDeps(String... more) {
    List<File> out = new ArrayList<>();
    for (String d : deps) out.addAll(resolve(d));
    for (String d : more) out.addAll(resolve(d));
    if (LOGIN_THEME.isFile()) out.add(LOGIN_THEME);
    File[] extra = TEST_PROVIDERS.listFiles((dir, name) -> name.endsWith(".jar"));
    if (extra == null || extra.length == 0)
      throw new IllegalStateException(
          "target/test-providers is empty: run the build through generate-test-resources"
              + " (mvn test) so keycloak-bcrypt is fetched");
    for (File f : extra) {
      // the server runs as another user and reads the file as it was written (umask)
      f.setReadable(true, false);
      out.add(f);
    }
    return out;
  }

  private static List<File> resolve(String dep) {
    List<File> files =
        Maven.resolver()
            .loadPomFromFile("./pom.xml")
            .resolve(dep)
            .withoutTransitivity()
            .asList(File.class);
    // the server runs as another user, and Maven writes the jars with the host's umask
    for (File f : files) f.setReadable(true, false);
    return files;
  }

  /**
   * The WorkOS API stand-in for the migration tests (support/WorkOSStub), started before any
   * container so its port can be the server's migration base URL.
   */
  public static final io.phasetwo.keycloak.workos.support.WorkOSStub workosStub = startStub();

  private static io.phasetwo.keycloak.workos.support.WorkOSStub startStub() {
    try {
      return new io.phasetwo.keycloak.workos.support.WorkOSStub();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Keycloak keycloak;
  public static final KeycloakContainer container =
      configure(new KeycloakContainer(KEYCLOAK_IMAGE));

  /** Settings every Keycloak container of these tests shares. */
  public static KeycloakContainer configure(KeycloakContainer c) {
    c =
        c.withProviderClassesFrom("target/classes")
            .withProviderLibsFrom(getDeps())
            // Phase Two organizations replace Keycloak's own
            .withFeaturesDisabled("organization")
            // the outbox and host bindings at test speed
            .withEnv("KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_HOST_RELOAD_SECONDS", "2")
            .withEnv("KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_OUTBOX_INTERVAL_MILLIS", "500")
            // migrations read the WorkOS stub, at test speed
            .withEnv(
                "KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_MIGRATION_BASE_URL",
                "http://host.testcontainers.internal:" + workosStub.port())
            .withEnv("KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_MIGRATION_TICK_MILLIS", "500")
            // the email providers the stack selects (stack/docker-compose.yml, admin UI step 8)
            .withEnv("KC_SPI_EMAIL_TEMPLATE__PROVIDER", "workos-email")
            .withEnv("KC_SPI_EMAIL_SENDER__PROVIDER", "ext-email-override")
            .withEnv("KC_SPI_ATTRIBUTES_BUILDER__PROVIDER", "ext-email-attribute")
            .withEnv("KC_SPI_MESSAGE_BUILDER__PROVIDER", "ext-email-attachment")
            .withAccessToHost(true)
            .withLogConsumer(
                f -> {
                  String m = f.getUtf8String();
                  if (m.contains("ERROR")) System.out.print("[KC] " + m);
                });
    if (isJacocoPresent()) {
      c =
          c.withCopyFileToContainer(
                  MountableFile.forHostPath(Path.of("target/jacoco-agent/"), 0755), "/jacoco-agent")
              .withEnv(
                  "JAVA_OPTS_APPEND",
                  "-javaagent:/jacoco-agent/org.jacoco.agent-runtime.jar=destfile=/tmp/jacoco.exec");
    }
    return c;
  }

  public static boolean isJacocoPresent() {
    return Files.exists(Path.of("target/jacoco-agent/org.jacoco.agent-runtime.jar"));
  }

  /** Stops a container, first collecting coverage when the agent is attached. */
  public static void stop(KeycloakContainer c) throws IOException {
    if (isJacocoPresent()) { // stop first: the agent writes on JVM exit
      String id = c.getContainerId();
      String shortId = id.length() > 12 ? id.substring(0, 12) : id;
      c.getDockerClient().stopContainerCmd(id).exec();
      Files.createDirectories(Path.of("target", "jacoco-report"));
      c.copyFileFromContainer(
          "/tmp/jacoco.exec", "./target/jacoco-report/jacoco-%s.exec".formatted(shortId));
    }
    c.stop();
  }

  @BeforeAll
  public static void beforeAll() {
    org.testcontainers.Testcontainers.exposeHostPorts(workosStub.port());
    container.start();
    keycloak = adminClient(container);
  }

  /** The master realm's admin client for a started container, once it can get a token. */
  public static Keycloak adminClient(KeycloakContainer c) {
    return adminClient(c.getAuthServerUrl(), c.getAdminUsername(), c.getAdminPassword());
  }

  /**
   * A master realm admin-cli client that has got its first token. The container's readiness check
   * can pass a moment before the master realm's token endpoint answers: two full-suite runs (P2.8,
   * P8.2) lost every test of a class to a 404 on the first admin token, each test failing within
   * milliseconds of the start. So the first token is awaited here, and any wait is logged.
   */
  public static Keycloak adminClient(String url, String username, String password) {
    String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    Keycloak k = Keycloak.getInstance(base, REALM, username, password, ADMIN_CLI);
    long start = System.nanoTime();
    String[] first = {null};
    await(
        "the admin token endpoint at " + base,
        Duration.ofSeconds(60),
        () -> {
          try {
            return k.tokenManager().getAccessTokenString();
          } catch (RuntimeException e) {
            if (first[0] == null) first[0] = String.valueOf(e);
            return null;
          }
        });
    if (first[0] != null)
      System.out.printf(
          "[test] admin token at %s after %d ms; first failure: %s%n",
          base, (System.nanoTime() - start) / 1_000_000, first[0]);
    return k;
  }

  @AfterAll
  public static void tearDown() throws IOException {
    stop(container);
  }

  public static String getAuthUrl() {
    String url = container.getAuthServerUrl();
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  public static String getAdminAccessToken() {
    return keycloak.tokenManager().getAccessTokenString();
  }

  // ------------------------------------------------------------------ realms and environments

  private final List<String> createdRealms = new ArrayList<>();

  /** Creates an empty realm that is removed after the test. */
  protected String createRealm() {
    String name = "t-" + UUID.randomUUID().toString().substring(0, 8);
    RealmRepresentation rep = new RealmRepresentation();
    rep.setRealm(name);
    rep.setEnabled(true);
    rep.setAdminEventsEnabled(true);
    rep.setAdminEventsDetailsEnabled(true);
    keycloak.realms().create(rep);
    createdRealms.add(name);
    return name;
  }

  @AfterEach
  void cleanupRealms() {
    for (String r : List.copyOf(createdRealms)) {
      try {
        keycloak.realms().realm(r).remove();
      } catch (Exception e) {
        System.out.println("Could not remove realm " + r + ": " + e);
      }
    }
    createdRealms.clear();
  }

  /** A realm bound as a WorkOS environment, with an API key. */
  public record Env(String realm, String host, String apiKey) {}

  /** Creates a realm, binds it to its own hostname and creates an API key. */
  protected Env createEnvironment() {
    String realm = createRealm();
    String host = realm + ".test";
    admin(realm, "environment")
        .body(Map.of("hostname", host, "origin", "http://" + host + ":8080"))
        .put()
        .then()
        .statusCode(204);
    String key =
        admin(realm, "api-keys")
            .body(Map.of("name", "test"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("value");
    // the pre-matching filter learns of a binding on its timer; the bind call also reloads it
    return new Env(realm, host, key);
  }

  // ------------------------------------------------------------------ requests

  /** A request to the operator API of a realm, as the master admin. */
  protected RequestSpecification admin(String realm, String... paths) {
    return adminAs(getAdminAccessToken(), realm, paths);
  }

  protected RequestSpecification adminAs(String token, String realm, String... paths) {
    RequestSpecification spec =
        given()
            .baseUri(getAuthUrl())
            .basePath("admin/realms/" + realm + "/workos/" + String.join("/", paths))
            .contentType("application/json");
    return token == null ? spec : spec.auth().oauth2(token);
  }

  /** A WorkOS API request to an environment: its hostname, a root path, its API key. */
  protected RequestSpecification workos(Env env, String path) {
    return workos(env.host(), env.apiKey(), path);
  }

  protected RequestSpecification workos(String host, String apiKey, String path) {
    RequestSpecification spec =
        given()
            .baseUri(getAuthUrl())
            .basePath(path)
            .header("Host", host + ":8080")
            .contentType("application/json");
    return apiKey == null ? spec : spec.auth().oauth2(apiKey);
  }

  protected Response getAdminEvents(String realm) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("admin/realms/" + realm + "/admin-events")
        .auth()
        .oauth2(getAdminAccessToken())
        .get();
  }

  /** Polls until the supplier returns a value, or fails after the deadline. Never sleep-then-assert. */
  protected static <T> T await(String what, Duration within, Supplier<T> probe) {
    long deadline = System.nanoTime() + within.toNanos();
    while (System.nanoTime() < deadline) {
      T v = probe.get();
      if (v != null) return v;
      try {
        Thread.sleep(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError("Interrupted awaiting " + what);
      }
    }
    throw new AssertionError("Timed out awaiting " + what);
  }
}
