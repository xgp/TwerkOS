package io.phasetwo.keycloak.workos.core.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import io.phasetwo.keycloak.workos.util.Json;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.junit.jupiter.api.Test;

/** Migration: hash formats, PHC decoding, the connection file, CSV parsing, external keys. */
class MigrationUnitTest {

  @Test
  void hashFormats() {
    assertThat(
        PasswordHashes.format("$2b$10$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS"),
        is("bcrypt"));
    assertThat(
        PasswordHashes.format("$2a$12$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS"),
        is("bcrypt"));
    assertThat(
        PasswordHashes.format("$2y$10$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS"),
        is("bcrypt"));
    assertThat(
        PasswordHashes.format(
            "$argon2id$v=19$m=65536,t=3,p=4$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g"),
        is("argon2id"));
    assertThat(PasswordHashes.format("$pbkdf2-sha256$i=27500$c2FsdA$aGFzaA"), is("pbkdf2"));
    for (String x :
        List.of(
            "$scrypt$ln=16,r=8,p=1$c2FsdA$aGFzaA",
            "$firebase-scrypt$x",
            "$bcrypt-pbkdf2-sha512$x",
            "plain",
            "$2b$10$short")) assertThat(x, PasswordHashes.format(x), is("unsupported"));
    assertThat(PasswordHashes.credential("$scrypt$whatever"), nullValue());
  }

  @Test
  void bcryptCredentialCarriesTheCost() {
    var c =
        PasswordHashes.credential("$2b$12$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS");
    Map<String, Object> data = Json.read(c.credentialData());
    assertThat(data.get("algorithm"), is("bcrypt"));
    assertThat(data.get("hashIterations"), is(12));
    assertThat(
        Json.read(c.secretData()).get("value"),
        is("$2b$12$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void argon2PhcDecodesToKeycloaksParameters() {
    byte[] salt = "saltsaltsaltsalt".getBytes();
    byte[] hash = new byte[32];
    for (int i = 0; i < hash.length; i++) hash[i] = (byte) i;
    String phc =
        "$argon2id$v=19$m=65536,t=3,p=4$"
            + Base64.getEncoder().withoutPadding().encodeToString(salt)
            + "$"
            + Base64.getEncoder().withoutPadding().encodeToString(hash);
    var c = PasswordHashes.credential(phc);
    Map<String, Object> data = Json.read(c.credentialData());
    assertThat(data.get("algorithm"), is("argon2"));
    assertThat(data.get("hashIterations"), is(3));
    Map<String, List<String>> add = (Map<String, List<String>>) data.get("additionalParameters");
    assertThat(add.get("type"), is(List.of("id")));
    assertThat(add.get("version"), is(List.of("1.3")));
    assertThat(add.get("memory"), is(List.of("65536")));
    assertThat(add.get("parallelism"), is(List.of("4")));
    assertThat(add.get("hashLength"), is(List.of("32")));
    Map<String, Object> secret = Json.read(c.secretData());
    assertThat(secret.get("value"), is(Base64.getEncoder().encodeToString(hash)));
    assertThat(secret.get("salt"), is(Base64.getEncoder().encodeToString(salt)));
  }

  @Test
  void pbkdf2PhcDecodesToAKeycloakCredentialThatVerifies() throws Exception {
    byte[] salt = "0123456789abcdef".getBytes();
    byte[] dk =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(new PBEKeySpec("correct horse".toCharArray(), salt, 1000, 256))
            .getEncoded();
    String phc =
        "$pbkdf2-sha256$i=1000$"
            + Base64.getEncoder().withoutPadding().encodeToString(salt)
            + "$"
            + Base64.getEncoder().withoutPadding().encodeToString(dk);
    var c = PasswordHashes.credential(phc);
    Map<String, Object> data = Json.read(c.credentialData());
    assertThat(data.get("algorithm"), is("pbkdf2-sha256"));
    assertThat(data.get("hashIterations"), is(1000));
    Map<String, Object> secret = Json.read(c.secretData());
    // what Keycloak's provider computes: the key size from the stored value, the salt as stored
    byte[] again =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(
                new PBEKeySpec(
                    "correct horse".toCharArray(),
                    Base64.getDecoder().decode((String) secret.get("salt")),
                    1000,
                    Base64.getDecoder().decode((String) secret.get("value")).length * 8))
            .getEncoded();
    assertThat(Base64.getEncoder().encodeToString(again), is(secret.get("value")));
  }

  @Test
  void connectionFileValidation() {
    String id = "conn_01HY0000000000000000000000";
    assertThat(
        ConnectionFile.validate(
            id, Map.of("type", "saml", "idp_metadata_url", "https://idp.example/md")),
        is(empty()));
    assertThat(
        ConnectionFile.validate(
            id,
            Map.of(
                "type",
                "saml",
                "idp_sso_url",
                "https://idp.example/sso",
                "idp_certificate",
                "MIIB")),
        is(empty()));
    assertThat(
        ConnectionFile.validate(id, Map.of("type", "saml")),
        hasItem(containsString("a SAML entry needs")));
    assertThat(
        ConnectionFile.validate(id, Map.of("type", "saml", "idp_metadata_url", "ftp://x")),
        hasItem(containsString("idp_metadata_url")));
    assertThat(
        ConnectionFile.validate(
            id,
            Map.of(
                "type",
                "saml",
                "idp_metadata_url",
                "https://x/md",
                "sp_signing_key_pair",
                Map.of("certificate", "c"))),
        hasItem(containsString("sp_signing_key_pair")));
    assertThat(
        ConnectionFile.validate(
            id,
            Map.of(
                "type",
                "oidc",
                "discovery_url",
                "https://idp.example/.well-known/openid-configuration",
                "client_id",
                "c")),
        is(empty()));
    assertThat(ConnectionFile.validate(id, Map.of("type", "oidc")), not(empty()));
    assertThat(
        ConnectionFile.validate(
            "not-a-conn", Map.of("type", "oidc", "discovery_url", "https://x", "client_id", "c")),
        hasItem(containsString("conn_")));
    assertThat(ConnectionFile.validate(id, "string"), hasItem(containsString("not an object")));
    assertThat(
        ConnectionFile.validate(id, Map.of("type", "ldap")),
        hasItem(containsString("saml or oidc")));
  }

  @Test
  void csvFields() {
    assertThat(
        PasswordImport.fields("a@x.example,$2b$10$abc,First,Last"),
        is(List.of("a@x.example", "$2b$10$abc", "First", "Last")));
    assertThat(
        PasswordImport.fields("\"a,b@x.example\",\"say \"\"hi\"\"\",,"),
        is(List.of("a,b@x.example", "say \"hi\"", "", "")));
  }

  @Test
  void externalKeysAndAliases() {
    assertThat(
        ConnectionImport.externalKey("https://auth.workos.com/sso/saml/acs/01HYABC?x=1"),
        is("01HYABC"));
    assertThat(
        ConnectionImport.externalKey("https://sso.example.com/sso/oidc/callback/abc"), is("abc"));
    assertThat(ConnectionImport.externalKey(null), nullValue());
    assertThat(ConnectionImport.alias("conn_01HYABC"), is("conn-01hyabc"));
    assertThat(ConnectionImport.isSaml("OktaSAML"), is(true));
    assertThat(ConnectionImport.isOidc("EntraIdOIDC"), is(true));
    assertThat(ConnectionImport.isOidc("AdpOidc"), is(true));
    assertThat(
        ConnectionImport.isSaml("GoogleOAuth") || ConnectionImport.isOidc("GoogleOAuth"),
        is(false));
  }
}
