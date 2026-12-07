package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.keycloak.common.util.MultivaluedHashMap;
import org.keycloak.component.ComponentModel;
import org.keycloak.keys.KeyProvider;
import org.keycloak.models.IdentityProviderModel;

/**
 * SP key pairs a connection used on WorkOS (plan Phase 5.3, the connection file's {@code
 * sp_signing_key_pair} and {@code sp_encryption_key_pairs}). Each is stored as a <b>passive</b>
 * Keycloak key of the realm, named after the provider: passive keys are never chosen to sign
 * tokens or encrypt, but Keycloak's SAML broker tries every enabled encryption key when it decrypts
 * an assertion ({@code SAMLDecryptionKeysLocator}, KC 26.8), so the IdP keeps encrypting to the
 * certificate it has. The signing key's component ID is kept on the provider ({@link
 * #SIGNING_KID}), signed AuthnRequests are turned on, and {@code workos-saml} signs its
 * AuthnRequests and logout requests and publishes its metadata with that key (D-79).
 *
 * <p>The private keys go straight into the key components, as Keycloak stores its own; they are
 * never logged or returned.
 */
public final class SpKeys {
  /** IdP config: the component ID of the provider's own SP signing key. */
  public static final String SIGNING_KID = "workosSpSigningKid";

  /** IdP config: the IdP encrypts assertions and no encryption key pair was given. */
  public static final String NEEDS_ENCRYPTION_KEY = "workos.needs_encryption_key";

  private final Ctx ctx;

  public SpKeys(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Applies a file entry's key pairs to the provider; returns notes. */
  List<String> apply(IdentityProviderModel idp, Map<String, Object> entry) {
    List<String> notes = new ArrayList<>();
    Map<String, String> c = idp.getConfig();
    if (entry.get("sp_signing_key_pair") instanceof Map<?, ?> kp) {
      ComponentModel k =
          key(
              idp.getAlias(),
              "sig",
              "rsa",
              String.valueOf(kp.get("private_key")),
              String.valueOf(kp.get("certificate")),
              "RS256");
      c.put(SIGNING_KID, k.getId());
      // the reason to carry a signing key over: the IdP checks the requests it signs
      c.put("wantAuthnRequestsSigned", "true");
      notes.add("SP signing key pair imported; AuthnRequests are signed with it");
    }
    int enc = 0;
    if (entry.get("sp_encryption_key_pairs") instanceof List<?> l)
      for (Object x : l)
        if (x instanceof Map<?, ?> kp
            && kp.get("private_key") != null
            && kp.get("certificate") != null) {
          key(
              idp.getAlias(),
              "enc-" + enc,
              "rsa-enc",
              String.valueOf(kp.get("private_key")),
              String.valueOf(kp.get("certificate")),
              "RSA-OAEP");
          enc++;
        }
    if (enc > 0) notes.add(enc + " SP encryption key pair(s) imported");
    if (Boolean.TRUE.equals(entry.get("encrypts_assertions")) && enc == 0) {
      c.put(NEEDS_ENCRYPTION_KEY, "true");
      notes.add(
          "the IdP encrypts assertions and no encryption key pair was given: the IdP needs the new certificate");
    } else c.remove(NEEDS_ENCRYPTION_KEY);
    return notes;
  }

  /** Creates or replaces the passive key component {@code workos-sp-<alias>-<suffix>}. */
  private ComponentModel key(
      String alias, String suffix, String providerId, String pem, String cert, String alg) {
    String name = "workos-sp-" + alias + "-" + suffix;
    ComponentModel existing =
        ctx.realm
            .getComponentsStream(ctx.realm.getId(), KeyProvider.class.getName())
            .filter(m -> name.equals(m.getName()))
            .findFirst()
            .orElse(null);
    ComponentModel m = existing != null ? existing : new ComponentModel();
    m.setName(name);
    m.setParentId(ctx.realm.getId());
    m.setProviderId(providerId);
    m.setProviderType(KeyProvider.class.getName());
    MultivaluedHashMap<String, String> cfg = new MultivaluedHashMap<>();
    cfg.putSingle("priority", "0");
    cfg.putSingle("enabled", "true");
    cfg.putSingle("active", "false");
    cfg.putSingle("privateKey", pem);
    cfg.putSingle("certificate", cert);
    cfg.putSingle("algorithm", alg);
    m.setConfig(cfg);
    if (existing != null) {
      ctx.realm.updateComponent(m);
      return m;
    }
    return ctx.realm.addComponentModel(m);
  }
}
