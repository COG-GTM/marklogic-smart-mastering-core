package schemadiscovery.model;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

/** Parses raw bytes into a {@link DocNode} tree. The synthetic root node is named "". */
public final class DocParser {

  public static final class DocParseException extends Exception {
    public DocParseException(String message) {
      super(message);
    }
  }

  private static final ObjectMapper JSON = new ObjectMapper()
      .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      // keep numbers exactly as written: 12.50 must not become 12.5
      .setNodeFactory(com.fasterxml.jackson.databind.node.JsonNodeFactory.withExactBigDecimals(true));

  private DocParser() {}

  public static DocNode parse(byte[] bytes, SourceFormat format) throws DocParseException {
    return format == SourceFormat.JSON ? parseJson(bytes) : parseXml(bytes);
  }

  private static DocNode parseJson(byte[] bytes) throws DocParseException {
    JsonNode tree;
    try {
      tree = JSON.readTree(bytes);
    } catch (Exception e) {
      throw new DocParseException("JSON: " + firstLine(e.getMessage()));
    }
    if (tree == null || tree.isMissingNode()) {
      throw new DocParseException("JSON: document is empty");
    }
    DocNode root = new DocNode("", DocNode.Kind.OBJECT, null, null);
    if (tree.isObject()) {
      for (Map.Entry<String, JsonNode> e : tree.properties()) {
        root.children.add(fromJson(e.getKey(), e.getValue()));
      }
    } else {
      root.children.add(fromJson("#root", tree));
    }
    return root;
  }

  private static DocNode fromJson(String name, JsonNode n) {
    if (n.isObject()) {
      DocNode o = new DocNode(name, DocNode.Kind.OBJECT, null, null);
      for (Map.Entry<String, JsonNode> e : n.properties()) {
        o.children.add(fromJson(e.getKey(), e.getValue()));
      }
      return o;
    }
    if (n.isArray()) {
      DocNode a = new DocNode(name, DocNode.Kind.ARRAY, null, null);
      for (JsonNode item : n) {
        a.children.add(fromJson(name, item));
      }
      return a;
    }
    if (n.isNull()) {
      return new DocNode(name, DocNode.Kind.NULL, null, null);
    }
    if (n.isBoolean()) {
      return new DocNode(name, DocNode.Kind.BOOLEAN, n.asText(), null);
    }
    if (n.isNumber()) {
      return new DocNode(name, DocNode.Kind.NUMBER, n.asText(), null);
    }
    String s = n.asText();
    return new DocNode(name, s.isBlank() ? DocNode.Kind.EMPTY : DocNode.Kind.STRING, s, null);
  }

  private static DocNode parseXml(byte[] bytes) throws DocParseException {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      f.setXIncludeAware(false);
      f.setExpandEntityReferences(false);
      DocumentBuilder b = f.newDocumentBuilder();
      b.setErrorHandler(new ErrorHandler() {
        @Override public void warning(SAXParseException e) {}
        @Override public void error(SAXParseException e) throws SAXParseException { throw e; }
        @Override public void fatalError(SAXParseException e) throws SAXParseException { throw e; }
      });
      Element rootEl = b.parse(new ByteArrayInputStream(bytes)).getDocumentElement();
      checkDepth(rootEl);
      DocNode root = new DocNode("", DocNode.Kind.OBJECT, null, null);
      root.children.add(fromXml(rootEl));
      return root;
    } catch (DocParseException e) {
      throw e;
    } catch (SAXParseException e) {
      throw new DocParseException("XML: line " + e.getLineNumber() + ": " + firstLine(e.getMessage()));
    } catch (Exception e) {
      throw new DocParseException("XML: " + firstLine(e.getMessage()));
    }
  }

  /** Deeper nesting is refused so that one document cannot exhaust the stack of the whole run. */
  public static final int MAX_XML_DEPTH = 500;

  /** Checked without recursion and before conversion, which recurses (as does DOM getTextContent). */
  private static void checkDepth(Element root) throws DocParseException {
    int depth = 1;
    Node n = root;
    while (n != null) {
      if (n.getNodeType() == Node.ELEMENT_NODE && depth > MAX_XML_DEPTH) {
        throw new DocParseException("XML: elements nested deeper than " + MAX_XML_DEPTH);
      }
      if (n.getFirstChild() != null) {
        n = n.getFirstChild();
        depth++;
        continue;
      }
      while (n != root && n.getNextSibling() == null) {
        n = n.getParentNode();
        depth--;
      }
      n = n == root ? null : n.getNextSibling();
    }
  }

  private static DocNode fromXml(Element el) throws DocParseException {
    String name = el.getLocalName();
    String ns = el.getNamespaceURI() == null ? "" : el.getNamespaceURI();
    boolean hasChildElements = false;
    StringBuilder directText = new StringBuilder();
    for (Node c = el.getFirstChild(); c != null; c = c.getNextSibling()) {
      if (c.getNodeType() == Node.ELEMENT_NODE) {
        hasChildElements = true;
      } else if (c.getNodeType() == Node.TEXT_NODE || c.getNodeType() == Node.CDATA_SECTION_NODE) {
        directText.append(c.getNodeValue());
      }
    }
    boolean hasText = !directText.toString().isBlank();
    NamedNodeMap attrs = el.getAttributes();
    int attrCount = 0;
    for (int i = 0; i < attrs.getLength(); i++) {
      if (!isNamespaceDeclaration((Attr) attrs.item(i))) {
        attrCount++;
      }
    }

    if (!hasChildElements && attrCount == 0) {
      return hasText
          ? new DocNode(name, DocNode.Kind.STRING, directText.toString().strip(), ns)
          : new DocNode(name, DocNode.Kind.EMPTY, null, ns);
    }
    DocNode node = hasChildElements && hasText
        ? new DocNode(name, DocNode.Kind.MIXED, el.getTextContent().strip().replaceAll("\\s+", " "), ns)
        : new DocNode(name, DocNode.Kind.OBJECT, null, ns);
    for (int i = 0; i < attrs.getLength(); i++) {
      Attr a = (Attr) attrs.item(i);
      if (!isNamespaceDeclaration(a)) {
        String v = a.getValue();
        node.children.add(new DocNode("@" + a.getLocalName(),
            v.isBlank() ? DocNode.Kind.EMPTY : DocNode.Kind.STRING, v, null));
      }
    }
    for (Node c = el.getFirstChild(); c != null; c = c.getNextSibling()) {
      if (c.getNodeType() == Node.ELEMENT_NODE) {
        node.children.add(fromXml((Element) c));
      }
    }
    if (!hasChildElements && hasText) {
      // element with attributes and text: the text becomes a "#text" child
      node.children.add(new DocNode("#text", DocNode.Kind.STRING, directText.toString().strip(), null));
    }
    return node;
  }

  private static boolean isNamespaceDeclaration(Attr a) {
    return XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(a.getNamespaceURI());
  }

  private static String firstLine(String s) {
    if (s == null) {
      return "unparseable";
    }
    int nl = s.indexOf('\n');
    return (nl < 0 ? s : s.substring(0, nl)).strip();
  }
}
