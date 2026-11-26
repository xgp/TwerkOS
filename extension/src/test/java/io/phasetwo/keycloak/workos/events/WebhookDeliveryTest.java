package io.phasetwo.keycloak.workos.events;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.Testcontainers;

/** Webhook delivery from the outbox: signed as WorkOS signs, and retried after a failure. */
class WebhookDeliveryTest extends AbstractTestBase {
  private record Delivery(String signature, String body) {}

  private static HttpServer receiver;
  private static final AtomicReference<Delivery> received = new AtomicReference<>();
  private static final AtomicInteger failuresLeft = new AtomicInteger();
  private static final AtomicInteger attempts = new AtomicInteger();

  @BeforeAll
  static void startReceiver() throws Exception {
    receiver = HttpServer.create(new InetSocketAddress(0), 0);
    receiver.createContext(
        "/hook",
        exchange -> {
          String body =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          attempts.incrementAndGet();
          if (failuresLeft.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            exchange.sendResponseHeaders(500, -1);
          } else {
            received.set(
                new Delivery(exchange.getRequestHeaders().getFirst("WorkOS-Signature"), body));
            exchange.sendResponseHeaders(200, -1);
          }
          exchange.close();
        });
    receiver.start();
    Testcontainers.exposeHostPorts(receiver.getAddress().getPort());
  }

  @AfterAll
  static void stopReceiver() {
    if (receiver != null) receiver.stop(0);
  }

  private String hookUrl() {
    return "http://host.testcontainers.internal:" + receiver.getAddress().getPort() + "/hook";
  }

  private Env environmentWithHttpWebhooks() {
    Env env = createEnvironment();
    admin(env.realm(), "config")
        .body(
            Map.of("config", Map.of("webhooks.allow-http", "true", "webhooks.retry-seconds", "1")))
        .put()
        .then()
        .statusCode(204);
    await(
        "routing of " + env.host(),
        Duration.ofSeconds(20),
        () -> workos(env, "organizations").get().statusCode() == 200 ? Boolean.TRUE : null);
    return env;
  }

  @Test
  void deliversASignedEventAndRetriesAfterAFailure() throws Exception {
    Env env = environmentWithHttpWebhooks();
    received.set(null);
    attempts.set(0);
    failuresLeft.set(1); // the first attempt fails; the retry must arrive

    Response endpoint =
        workos(env, "webhook_endpoints")
            .body(Map.of("endpoint_url", hookUrl(), "events", List.of("organization.created")))
            .post();
    assertThat(endpoint.statusCode(), is(201));
    String secret = endpoint.path("secret");

    String orgId =
        workos(env, "organizations")
            .body(Map.of("name", "Hooked"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");

    Delivery d = await("the webhook", Duration.ofSeconds(40), () -> received.getAndSet(null));
    assertThat("one failed attempt, then the retry", attempts.get(), is(2));

    JsonNode event = objectMapper.readTree(d.body());
    assertThat(event.get("event").asText(), equalTo("organization.created"));
    assertThat(event.get("data").get("id").asText(), equalTo(orgId));

    // WorkOS-Signature: t=<ms>, v1=<hex HMAC-SHA256 of "t.body" with the endpoint secret>
    assertThat(d.signature(), containsString(", v1="));
    String t = d.signature().substring(2, d.signature().indexOf(','));
    String v1 = d.signature().substring(d.signature().indexOf("v1=") + 3);
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    String expected =
        HexFormat.of()
            .formatHex(mac.doFinal((t + "." + d.body()).getBytes(StandardCharsets.UTF_8)));
    assertThat(v1, equalTo(expected));
  }

  @Test
  void httpEndpointsAreRefusedUnlessTheEnvironmentAllowsThem() {
    Env env = createEnvironment();
    await(
        "routing of " + env.host(),
        Duration.ofSeconds(20),
        () -> workos(env, "organizations").get().statusCode() == 200 ? Boolean.TRUE : null);
    int status =
        workos(env, "webhook_endpoints")
            .body(Map.of("endpoint_url", hookUrl(), "events", List.of("organization.created")))
            .post()
            .statusCode();
    assertThat(status / 100, is(4));
  }
}
