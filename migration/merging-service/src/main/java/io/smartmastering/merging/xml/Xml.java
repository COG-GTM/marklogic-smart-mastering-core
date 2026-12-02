package io.smartmastering.merging.xml;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import javax.xml.XMLConstants;
import javax.xml.datatype.DatatypeConstants;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ls.DOMImplementationLS;
import org.w3c.dom.ls.LSSerializer;
import org.xml.sax.InputSource;

/**
 * DOM helpers standing in for the XQuery data model operations the XQuery libraries rely on
 * (path steps, fn:deep-equal, fn:string, xdmp:unpath, xdmp:key-from-QName, document order).
 */
public final class Xml {
  private Xml() {}

  private static final String ORDER_KEY = "tree-order";
  /** Trees built in memory sort after stored documents, in creation order. */
  private static final AtomicLong MEMORY_ORDER = new AtomicLong(1L << 40);
  private static final Map<String, String> MODULE_NAMESPACES = Map.of(
      "es", Ns.ES, "sm", Ns.SM, "merging", Ns.MERGING, "prov", Ns.PROV);
  private static final DatatypeFactory DATATYPES;

  static {
    try {
      DATATYPES = DatatypeFactory.newInstance();
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private static DocumentBuilder builder() {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      f.setExpandEntityReferences(false);
      f.setCoalescing(true);
      return f.newDocumentBuilder();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public static Document newDocument() {
    Document d = builder().newDocument();
    d.setUserData(ORDER_KEY, MEMORY_ORDER.incrementAndGet(), null);
    return d;
  }

  public static Document parse(String xml) {
    try {
      Document d = builder().parse(new InputSource(new StringReader(xml)));
      d.setUserData(ORDER_KEY, MEMORY_ORDER.incrementAndGet(), null);
      return d;
    } catch (Exception e) {
      throw new IllegalArgumentException("Invalid XML: " + e.getMessage(), e);
    }
  }

  /** Marks a stored document with its position in cross-document order. */
  public static void setTreeOrder(Document d, long order) {
    d.setUserData(ORDER_KEY, order, null);
  }

  public static String serialize(Node node) {
    Document owner = node instanceof Document d ? d : node.getOwnerDocument();
    DOMImplementationLS ls = (DOMImplementationLS) owner.getImplementation().getFeature("LS", "3.0");
    LSSerializer s = ls.createLSSerializer();
    s.getDomConfig().setParameter("xml-declaration", false);
    return s.writeToString(node);
  }

  // ---- construction ----

  /** element { $name } { } in a fresh in-memory tree. */
  public static Element element(QName name) {
    Document d = newDocument();
    Element e = createElement(d, name);
    d.appendChild(e);
    return e;
  }

  public static Element element(String ns, String prefixedName) {
    Document d = newDocument();
    Element e = d.createElementNS(ns == null || ns.isEmpty() ? null : ns, prefixedName);
    d.appendChild(e);
    return e;
  }

  public static Element createElement(Document d, QName name) {
    String ns = name.getNamespaceURI().isEmpty() ? null : name.getNamespaceURI();
    String qn = name.getPrefix().isEmpty() || ns == null ? name.getLocalPart() : name.getPrefix() + ":" + name.getLocalPart();
    return d.createElementNS(ns, qn);
  }

  /** Appends a new child element and returns it. */
  public static Element add(Element parent, String ns, String prefixedName) {
    Element e = parent.getOwnerDocument().createElementNS(ns == null || ns.isEmpty() ? null : ns, prefixedName);
    parent.appendChild(e);
    return e;
  }

  public static Element add(Element parent, String ns, String prefixedName, String text) {
    Element e = add(parent, ns, prefixedName);
    if (text != null && !text.isEmpty()) {
      e.appendChild(parent.getOwnerDocument().createTextNode(text));
    }
    return e;
  }

  /** Copies a node (deep) under parent, as an XQuery element constructor would. */
  public static Node append(Element parent, Node child) {
    Document d = parent.getOwnerDocument();
    Node copy;
    if (child instanceof Element ce) {
      copy = d.importNode(ce, true);
      declareInScopeNamespaces(ce, (Element) copy);
    } else {
      copy = d.importNode(child, true);
    }
    return parent.appendChild(copy);
  }

  /** A copied element keeps the namespace bindings that were in scope at its original location. */
  private static void declareInScopeNamespaces(Element original, Element copy) {
    for (Map.Entry<String, String> e : prefixMap(original).entrySet()) {
      if (e.getKey().equals("xml")) {
        continue;
      }
      String attr = "xmlns:" + e.getKey();
      if (!copy.hasAttributeNS(Ns.XMLNS, e.getKey())) {
        copy.setAttributeNS(Ns.XMLNS, attr, e.getValue());
      }
    }
  }

  // ---- navigation ----

  public static List<Element> children(Node parent) {
    List<Element> out = new ArrayList<>();
    if (parent == null) {
      return out;
    }
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e) {
        out.add(e);
      }
    }
    return out;
  }

  /** Child elements matching *:local when ns is null, otherwise the exact name. */
  public static List<Element> children(Node parent, String ns, String local) {
    List<Element> out = new ArrayList<>();
    for (Element e : children(parent)) {
      if (e.getLocalName().equals(local) && (ns == null || ns.equals(nsOf(e)))) {
        out.add(e);
      }
    }
    return out;
  }

  public static Element child(Node parent, String ns, String local) {
    List<Element> c = children(parent, ns, local);
    return c.isEmpty() ? null : c.get(0);
  }

  /** Follows a chain of *:local child steps from each start node. */
  public static List<Element> path(Node start, String ns, String... locals) {
    List<Element> current = new ArrayList<>();
    if (start instanceof Document d) {
      if (d.getDocumentElement() != null && d.getDocumentElement().getLocalName().equals(locals[0])
          && (ns == null || ns.equals(nsOf(d.getDocumentElement())))) {
        current.add(d.getDocumentElement());
      }
    } else {
      current.addAll(children(start, ns, locals[0]));
    }
    for (int i = 1; i < locals.length; i++) {
      List<Element> next = new ArrayList<>();
      for (Element e : current) {
        next.addAll(children(e, ns, locals[i]));
      }
      current = next;
    }
    return current;
  }

  public static List<Element> descendants(Node root, String ns, String local) {
    List<Element> out = new ArrayList<>();
    collectDescendants(root, ns, local, out);
    return out;
  }

  private static void collectDescendants(Node n, String ns, String local, List<Element> out) {
    for (Element e : children(n)) {
      if (e.getLocalName().equals(local) && (ns == null || ns.equals(nsOf(e)))) {
        out.add(e);
      }
      collectDescendants(e, ns, local, out);
    }
  }

  /** descendant-or-self::text() in document order. */
  public static List<Node> textNodes(Node n) {
    List<Node> out = new ArrayList<>();
    collectText(n, out);
    return out;
  }

  private static void collectText(Node n, List<Node> out) {
    if (n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE) {
      out.add(n);
      return;
    }
    for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
      collectText(c, out);
    }
  }

  public static String nsOf(Node n) {
    return n.getNamespaceURI() == null ? "" : n.getNamespaceURI();
  }

  public static QName qname(Node n) {
    String prefix = n.getPrefix() == null ? "" : n.getPrefix();
    String local = n.getLocalName() == null ? n.getNodeName() : n.getLocalName();
    return new QName(nsOf(n), local, prefix);
  }

  public static boolean sameName(QName a, QName b) {
    return a.getNamespaceURI().equals(b.getNamespaceURI()) && a.getLocalPart().equals(b.getLocalPart());
  }

  /** fn:string of a QName: the lexical prefix:local form. */
  public static String lexical(QName q) {
    return q.getPrefix().isEmpty() ? q.getLocalPart() : q.getPrefix() + ":" + q.getLocalPart();
  }

  /** xdmp:key-from-QName: Clark notation, bare local name when there is no namespace. */
  public static String clark(QName q) {
    return q.getNamespaceURI().isEmpty() ? q.getLocalPart() : "{" + q.getNamespaceURI() + "}" + q.getLocalPart();
  }

  /** fn:string of a node. */
  public static String string(Node n) {
    if (n == null) {
      return "";
    }
    if (n instanceof Attr a) {
      return a.getValue();
    }
    String s = n.getTextContent();
    return s == null ? "" : s;
  }

  public static String attr(Element e, String name) {
    return e != null && e.hasAttribute(name) ? e.getAttribute(name) : null;
  }

  /** fn:normalize-space. */
  public static String normalizeSpace(String s) {
    return s == null ? "" : s.trim().replaceAll("[ \\t\\r\\n]+", " ");
  }

  public static Node root(Node n) {
    Node r = n;
    while (r.getParentNode() != null) {
      r = r.getParentNode();
    }
    return r instanceof Document || r.getOwnerDocument() == null ? r : r;
  }

  // ---- namespaces and paths ----

  /** merge-impl:build-prefix-map: in-scope prefix bindings of an element, without the default namespace. */
  public static Map<String, String> prefixMap(Element source) {
    Map<String, String> map = new LinkedHashMap<>();
    if (source == null) {
      return map;
    }
    List<Element> chain = new ArrayList<>();
    for (Node n = source; n instanceof Element e; n = n.getParentNode()) {
      chain.add(e);
    }
    Collections.reverse(chain);
    for (Element e : chain) {
      NamedNodeMap attrs = e.getAttributes();
      for (int i = 0; i < attrs.getLength(); i++) {
        Attr a = (Attr) attrs.item(i);
        if (Ns.XMLNS.equals(a.getNamespaceURI()) && !"xmlns".equals(a.getName())) {
          map.put(a.getLocalName(), a.getValue());
        }
      }
      if (e.getPrefix() != null && e.getNamespaceURI() != null) {
        map.putIfAbsent(e.getPrefix(), e.getNamespaceURI());
      }
    }
    map.put("xml", Ns.XML);
    return map;
  }

  /** xdmp:with-namespaces($ns-map, ...): the map on top of the prefixes the XQuery module declares. */
  public static Map<String, String> withModuleNamespaces(Map<String, String> nsMap) {
    Map<String, String> ns = new LinkedHashMap<>(MODULE_NAMESPACES);
    if (nsMap != null) {
      ns.putAll(nsMap);
    }
    return ns;
  }

  /** xdmp:unpath($path, $ns-map, $context). */
  public static List<Node> unpath(String path, Map<String, String> nsMap, Node context) {
    try {
      XPath xp = XPathFactory.newInstance().newXPath();
      // Prefixes declared by the XQuery module that called xdmp:unpath stay available.
      Map<String, String> ns = withModuleNamespaces(nsMap);
      xp.setNamespaceContext(new NamespaceContext() {
        @Override
        public String getNamespaceURI(String prefix) {
          String uri = ns.get(prefix);
          return uri != null ? uri : XMLConstants.NULL_NS_URI;
        }

        @Override
        public String getPrefix(String namespaceURI) {
          return null;
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceURI) {
          return Collections.emptyIterator();
        }
      });
      NodeList nl = (NodeList) xp.evaluate(path, context, XPathConstants.NODESET);
      List<Node> out = new ArrayList<>();
      for (int i = 0; i < nl.getLength(); i++) {
        out.add(nl.item(i));
      }
      return out;
    } catch (Exception e) {
      throw new IllegalArgumentException("Cannot evaluate path '" + path + "': " + e.getMessage(), e);
    }
  }

  /** xs:QName($lexical) resolved against a prefix map. */
  public static QName resolve(String lexical, Map<String, String> nsMap) {
    int i = lexical.indexOf(':');
    if (i < 0) {
      return new QName("", lexical, "");
    }
    String prefix = lexical.substring(0, i);
    String uri = nsMap == null ? null : nsMap.get(prefix);
    if (uri == null) {
      throw new IllegalArgumentException("No namespace binding for prefix '" + prefix + "'");
    }
    return new QName(uri, lexical.substring(i + 1), prefix);
  }

  // ---- comparison and order ----

  /** fn:deep-equal for the node kinds found in envelopes (elements, attributes, text). */
  public static boolean deepEqual(Node a, Node b) {
    if (a == null || b == null) {
      return a == b;
    }
    boolean aText = isText(a);
    boolean bText = isText(b);
    if (aText || bText) {
      return aText && bText && string(a).equals(string(b));
    }
    if (a.getNodeType() != b.getNodeType()) {
      return false;
    }
    if (a instanceof Attr) {
      return sameName(qname(a), qname(b)) && string(a).equals(string(b));
    }
    if (a instanceof Document) {
      return deepEqualChildren(a, b);
    }
    if (!(a instanceof Element ea) || !(b instanceof Element eb)) {
      return string(a).equals(string(b));
    }
    if (!sameName(qname(ea), qname(eb))) {
      return false;
    }
    List<Attr> aa = attributes(ea);
    List<Attr> ab = attributes(eb);
    if (aa.size() != ab.size()) {
      return false;
    }
    for (Attr x : aa) {
      boolean found = false;
      for (Attr y : ab) {
        if (deepEqual(x, y)) {
          found = true;
          break;
        }
      }
      if (!found) {
        return false;
      }
    }
    return deepEqualChildren(ea, eb);
  }

  private static boolean deepEqualChildren(Node a, Node b) {
    List<Object> ca = comparableChildren(a);
    List<Object> cb = comparableChildren(b);
    if (ca.size() != cb.size()) {
      return false;
    }
    for (int i = 0; i < ca.size(); i++) {
      Object x = ca.get(i);
      Object y = cb.get(i);
      if (x instanceof String sx) {
        if (!(y instanceof String sy) || !sx.equals(sy)) {
          return false;
        }
      } else if (!(y instanceof Node) || !deepEqual((Node) x, (Node) y)) {
        return false;
      }
    }
    return true;
  }

  /** Child elements and merged adjacent text; comments and processing instructions are ignored. */
  private static List<Object> comparableChildren(Node n) {
    List<Object> out = new ArrayList<>();
    StringBuilder text = null;
    for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
      if (isText(c)) {
        if (text == null) {
          text = new StringBuilder();
        }
        text.append(c.getNodeValue());
      } else if (c instanceof Element) {
        if (text != null) {
          out.add(text.toString());
          text = null;
        }
        out.add(c);
      }
    }
    if (text != null) {
      out.add(text.toString());
    }
    return out;
  }

  public static boolean isText(Node n) {
    return n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE;
  }

  /** Attributes without namespace declarations. */
  public static List<Attr> attributes(Element e) {
    List<Attr> out = new ArrayList<>();
    NamedNodeMap attrs = e.getAttributes();
    for (int i = 0; i < attrs.getLength(); i++) {
      Attr a = (Attr) attrs.item(i);
      if (!Ns.XMLNS.equals(a.getNamespaceURI())) {
        out.add(a);
      }
    }
    return out;
  }

  /**
   * Document order across trees. Order between nodes of different documents is implementation defined in
   * XQuery; here stored documents sort by insertion sequence and in-memory trees by creation.
   */
  public static int compareDocumentOrder(Node a, Node b) {
    if (a == b) {
      return 0;
    }
    Node ra = root(a);
    Node rb = root(b);
    if (ra != rb) {
      return Long.compare(treeOrder(ra), treeOrder(rb));
    }
    short pos = a.compareDocumentPosition(b);
    if ((pos & Node.DOCUMENT_POSITION_FOLLOWING) != 0) {
      return -1;
    }
    if ((pos & Node.DOCUMENT_POSITION_PRECEDING) != 0) {
      return 1;
    }
    return 0;
  }

  private static long treeOrder(Node root) {
    Object o = root.getUserData(ORDER_KEY);
    if (o == null && root.getOwnerDocument() != null) {
      o = root.getOwnerDocument().getUserData(ORDER_KEY);
    }
    return o instanceof Long l ? l : Long.MAX_VALUE;
  }

  public static <T extends Node> List<T> inDocumentOrder(List<T> nodes) {
    List<T> out = new ArrayList<>(nodes);
    out.sort(Xml::compareDocumentOrder);
    return out;
  }

  // ---- xs:dateTime ----

  /** "castable as xs:dateTime" then xs:dateTime(.); null when not castable. */
  public static XMLGregorianCalendar dateTime(String lexical) {
    if (lexical == null) {
      return null;
    }
    try {
      XMLGregorianCalendar c = DATATYPES.newXMLGregorianCalendar(lexical.trim());
      return DatatypeConstants.DATETIME.equals(c.getXMLSchemaType()) ? c : null;
    } catch (RuntimeException e) {
      return null;
    }
  }

  /** Comparison with the implicit timezone taken as UTC. */
  public static int compareDateTime(XMLGregorianCalendar a, XMLGregorianCalendar b) {
    return epochSeconds(a).compareTo(epochSeconds(b));
  }

  private static java.math.BigDecimal epochSeconds(XMLGregorianCalendar c) {
    XMLGregorianCalendar n = (XMLGregorianCalendar) c.clone();
    if (n.getTimezone() == DatatypeConstants.FIELD_UNDEFINED) {
      n.setTimezone(0);
    }
    java.math.BigDecimal frac = n.getFractionalSecond() == null ? java.math.BigDecimal.ZERO : n.getFractionalSecond();
    n.setFractionalSecond(null);
    return java.math.BigDecimal.valueOf(n.toGregorianCalendar().getTimeInMillis() / 1000L).add(frac);
  }

  public static XMLGregorianCalendar maxDateTime(List<XMLGregorianCalendar> values) {
    XMLGregorianCalendar max = null;
    for (XMLGregorianCalendar v : values) {
      if (v != null && (max == null || compareDateTime(v, max) > 0)) {
        max = v;
      }
    }
    return max;
  }
}
