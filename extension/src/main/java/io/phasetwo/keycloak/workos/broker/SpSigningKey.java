package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.migration.SpKeys;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.stream.Stream;
import org.keycloak.crypto.KeyStatus;
import org.keycloak.crypto.KeyUse;
import org.keycloak.crypto.KeyWrapper;
import org.keycloak.models.KeyManager;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * The SP signing key a SAML connection used on WorkOS (D-79): a session whose key manager answers
 * with that key wherever Keycloak's SAML broker asks for the realm's active RSA signing key, so the
 * broker's own code signs the connection's AuthnRequests and logout requests with it and its SP
 * metadata names its certificate. Every other call goes to the real session and key manager.
 *
 * <p>The key is the passive key component {@link SpKeys} imported, found by the component ID kept
 * on the provider. Passive keys are never chosen for anything else.
 */
final class SpSigningKey {
  private SpSigningKey() {}

  /** The imported signing key of the provider, or null when it has none (or it was removed). */
  static KeyWrapper find(KeycloakSession session, RealmModel realm, String componentId) {
    if (componentId == null || componentId.isBlank()) return null;
    return session
        .keys()
        .getKeysStream(realm)
        .filter(
            k ->
                componentId.equals(k.getProviderId())
                    && KeyUse.SIG.equals(k.getUse())
                    && k.getStatus() != KeyStatus.DISABLED
                    && k.getPrivateKey() != null
                    && k.getCertificate() != null)
        .findFirst()
        .orElse(null);
  }

  /** {@code session}, with {@code key} as the realm's active RSA signing key. */
  static KeycloakSession session(KeycloakSession session, KeyWrapper key) {
    KeyManager keys = keyManager(session.keys(), key);
    return proxy(
        KeycloakSession.class,
        session,
        (m, args) -> "keys".equals(m.getName()) && m.getParameterCount() == 0 ? keys : NEXT);
  }

  private static KeyManager keyManager(KeyManager real, KeyWrapper key) {
    return proxy(
        KeyManager.class,
        real,
        (m, args) ->
            switch (m.getName()) {
              case "getActiveRsaKey" -> new KeyManager.ActiveRsaKey(key);
              case "getActiveKey" -> rsaSig(args) ? key : NEXT;
              // the signing certificates SP metadata publishes
              case "getKeysStream" ->
                  args != null && args.length == 3 && rsaSig(args) ? Stream.of(key) : NEXT;
              default -> NEXT;
            });
  }

  /** (realm, KeyUse.SIG, an RSA signature algorithm). */
  private static boolean rsaSig(Object[] args) {
    return args != null
        && args.length == 3
        && KeyUse.SIG.equals(args[1])
        && args[2] instanceof String alg
        && (alg.startsWith("RS") || alg.startsWith("PS"));
  }

  private static final Object NEXT = new Object();

  private interface Answer {
    /** The answer, or {@link #NEXT} to call the real object. */
    Object apply(Method m, Object[] args);
  }

  @SuppressWarnings("unchecked")
  private static <T> T proxy(Class<T> type, T real, Answer answer) {
    InvocationHandler h =
        (p, m, args) -> {
          Object v = answer.apply(m, args);
          if (v != NEXT) return v;
          try {
            return m.invoke(real, args);
          } catch (InvocationTargetException e) {
            throw e.getCause();
          }
        };
    return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, h);
  }
}
