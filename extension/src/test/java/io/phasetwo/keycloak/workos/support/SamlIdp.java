package io.phasetwo.keycloak.workos.support;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** A test SAML IdP: signed SAML responses for the migration tests, with the JDK's XML signature. */
public final class SamlIdp {
  public final String entityId;
  public final PrivateKey key;
  public final X509Certificate cert;

  public SamlIdp(String entityId, String name) throws Exception {
    this.entityId = entityId;
    this.key = key(Path.of("src/test/resources/migration/test-" + name + ".key.pem"));
    this.cert = cert(Path.of("src/test/resources/migration/test-" + name + ".crt.pem"));
  }

  public static PrivateKey key(Path pem) throws Exception {
    String b64 =
        Files.readString(pem)
            .replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "")
            .replaceAll("\\s", "");
    return KeyFactory.getInstance("RSA")
        .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64)));
  }

  public static X509Certificate cert(Path pem) throws Exception {
    return (X509Certificate)
        CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(Files.readAllBytes(pem)));
  }

  public static String pem(Path p) throws Exception {
    return Files.readString(p);
  }

  /** The certificate, base64 DER, as an IdP config's signingCertificate. */
  public String certificateBase64() throws Exception {
    return Base64.getEncoder().encodeToString(cert.getEncoded());
  }

  /**
   * A SAML response for {@code email}, addressed to {@code destination}, for the SP {@code
   * audience}, signed by {@code signer} (this IdP's key, or another to forge one). Base64, as the
   * POST binding carries it.
   */
  public String response(
      String destination,
      String audience,
      String email,
      String inResponseTo,
      PrivateKey signer,
      X509Certificate signerCert)
      throws Exception {
    String now = Instant.now().toString();
    String later = Instant.now().plusSeconds(300).toString();
    String rid = "_" + UUID.randomUUID();
    String aid = "_" + UUID.randomUUID();
    String irt = inResponseTo == null ? "" : " InResponseTo=\"" + inResponseTo + "\"";
    String xml =
        "<samlp:Response xmlns:samlp=\"urn:oasis:names:tc:SAML:2.0:protocol\" xmlns:saml=\"urn:oasis:names:tc:SAML:2.0:assertion\""
            + " ID=\""
            + rid
            + "\" Version=\"2.0\" IssueInstant=\""
            + now
            + "\" Destination=\""
            + destination
            + "\""
            + irt
            + ">"
            + "<saml:Issuer>"
            + entityId
            + "</saml:Issuer>"
            + "<samlp:Status><samlp:StatusCode Value=\"urn:oasis:names:tc:SAML:2.0:status:Success\"/></samlp:Status>"
            + "<saml:Assertion ID=\""
            + aid
            + "\" Version=\"2.0\" IssueInstant=\""
            + now
            + "\">"
            + "<saml:Issuer>"
            + entityId
            + "</saml:Issuer>"
            + "<saml:Subject><saml:NameID Format=\"urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress\">"
            + email
            + "</saml:NameID>"
            + "<saml:SubjectConfirmation Method=\"urn:oasis:names:tc:SAML:2.0:cm:bearer\">"
            + "<saml:SubjectConfirmationData NotOnOrAfter=\""
            + later
            + "\" Recipient=\""
            + destination
            + "\""
            + irt
            + "/>"
            + "</saml:SubjectConfirmation></saml:Subject>"
            + "<saml:Conditions NotBefore=\""
            + Instant.now().minusSeconds(60)
            + "\" NotOnOrAfter=\""
            + later
            + "\">"
            + "<saml:AudienceRestriction><saml:Audience>"
            + audience
            + "</saml:Audience></saml:AudienceRestriction></saml:Conditions>"
            + "<saml:AuthnStatement AuthnInstant=\""
            + now
            + "\" SessionIndex=\""
            + aid
            + "\"><saml:AuthnContext>"
            + "<saml:AuthnContextClassRef>urn:oasis:names:tc:SAML:2.0:ac:classes:PasswordProtectedTransport</saml:AuthnContextClassRef>"
            + "</saml:AuthnContext></saml:AuthnStatement>"
            + "<saml:AttributeStatement><saml:Attribute Name=\"email\"><saml:AttributeValue>"
            + email
            + "</saml:AttributeValue></saml:Attribute></saml:AttributeStatement>"
            + "</saml:Assertion></samlp:Response>";
    DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
    dbf.setNamespaceAware(true);
    Document doc =
        dbf.newDocumentBuilder()
            .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    Element root = doc.getDocumentElement();
    root.setIdAttributeNS(null, "ID", true);
    XMLSignatureFactory f = XMLSignatureFactory.getInstance("DOM");
    Reference ref =
        f.newReference(
            "#" + rid,
            f.newDigestMethod(DigestMethod.SHA256, null),
            List.of(
                f.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null),
                f.newTransform(CanonicalizationMethod.EXCLUSIVE, (TransformParameterSpec) null)),
            null,
            null);
    SignedInfo si =
        f.newSignedInfo(
            f.newCanonicalizationMethod(
                CanonicalizationMethod.EXCLUSIVE, (C14NMethodParameterSpec) null),
            f.newSignatureMethod("http://www.w3.org/2001/04/xmldsig-more#rsa-sha256", null),
            List.of(ref));
    KeyInfoFactory kif = f.getKeyInfoFactory();
    var ki = kif.newKeyInfo(List.of(kif.newX509Data(List.of(signerCert))));
    // the signature goes after the Issuer, as SAML's schema wants it
    DOMSignContext sc =
        new DOMSignContext(
            signer,
            root,
            root.getElementsByTagNameNS("urn:oasis:names:tc:SAML:2.0:protocol", "Status").item(0));
    f.newXMLSignature(si, ki).sign(sc);
    StringWriter w = new StringWriter();
    TransformerFactory.newInstance()
        .newTransformer()
        .transform(new DOMSource(doc), new StreamResult(w));
    return Base64.getEncoder().encodeToString(w.toString().getBytes(StandardCharsets.UTF_8));
  }

  @SuppressWarnings("unused")
  private static String unused(SignatureMethod m) {
    return m.getAlgorithm();
  }
}
