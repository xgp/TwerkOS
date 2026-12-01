package io.phasetwo.keycloak.workos.util;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Makes an uploaded SVG safe to serve (implementation spec §6.1): no DTD or entities, no scripts,
 * no {@code foreignObject}, no event handlers, and no references outside the document (only
 * {@code #fragment} links and {@code data:image/…} are kept). Anything that is not well-formed SVG
 * is refused.
 */
public final class SvgSanitizer {
  private SvgSanitizer() {}

  private static final Set<String> DROP_ELEMENTS =
      Set.of("script", "foreignobject", "iframe", "embed", "object", "handler", "listener");

  /** The sanitised SVG, or null when the input is not an SVG document. */
  public static byte[] sanitize(byte[] input) {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      f.setFeature("http://xml.org/sax/features/external-general-entities", false);
      f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      f.setXIncludeAware(false);
      f.setExpandEntityReferences(false);
      DocumentBuilder b = f.newDocumentBuilder();
      b.setErrorHandler(null);
      Document doc = b.parse(new ByteArrayInputStream(input));
      Element root = doc.getDocumentElement();
      if (root == null || !"svg".equalsIgnoreCase(root.getLocalName())) return null;
      clean(root);
      TransformerFactory tf = TransformerFactory.newInstance();
      tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
      Transformer t = tf.newTransformer();
      t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
      StringWriter w = new StringWriter();
      t.transform(new DOMSource(doc), new StreamResult(w));
      return w.toString().getBytes(StandardCharsets.UTF_8);
    } catch (Exception e) {
      return null;
    }
  }

  private static boolean safeRef(String v) {
    String s = v.trim().toLowerCase(Locale.ROOT);
    return s.startsWith("#")
        || s.startsWith("data:image/png")
        || s.startsWith("data:image/jpeg")
        || s.startsWith("data:image/gif");
  }

  private static void clean(Element e) {
    List<Node> drop = new ArrayList<>();
    NodeList children = e.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node n = children.item(i);
      if (n.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) drop.add(n);
      else if (n.getNodeType() == Node.ELEMENT_NODE) {
        String name = n.getLocalName() == null ? n.getNodeName() : n.getLocalName();
        if (DROP_ELEMENTS.contains(name.toLowerCase(Locale.ROOT))) drop.add(n);
        else clean((Element) n);
      }
    }
    for (Node n : drop) e.removeChild(n);
    NamedNodeMap attrs = e.getAttributes();
    List<Attr> remove = new ArrayList<>();
    for (int i = 0; i < attrs.getLength(); i++) {
      Attr a = (Attr) attrs.item(i);
      String name =
          (a.getLocalName() == null ? a.getName() : a.getLocalName()).toLowerCase(Locale.ROOT);
      String v = a.getValue() == null ? "" : a.getValue();
      String lv = v.toLowerCase(Locale.ROOT).replaceAll("\\s", "");
      if (name.startsWith("on")) remove.add(a);
      else if ((name.equals("href") || name.equals("src")) && !safeRef(v)) remove.add(a);
      else if (lv.contains("javascript:")
          || lv.contains("url(http")
          || lv.contains("url(//")
          || lv.contains("@import")) remove.add(a);
    }
    for (Attr a : remove) e.removeAttributeNode(a);
    if ("style".equalsIgnoreCase(e.getLocalName())) {
      String css =
          e.getTextContent() == null
              ? ""
              : e.getTextContent().toLowerCase(Locale.ROOT).replaceAll("\\s", "");
      if (css.contains("@import")
          || css.contains("url(http")
          || css.contains("url(//")
          || css.contains("javascript:")) e.setTextContent("");
    }
  }
}
