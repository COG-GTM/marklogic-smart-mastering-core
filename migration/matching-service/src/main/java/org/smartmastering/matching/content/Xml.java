package org.smartmastering.matching.content;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Small DOM helpers standing in for the XPath steps used by the XQuery modules. */
public final class Xml {
  private Xml() {}

  public static List<Element> children(Element parent) {
    List<Element> out = new ArrayList<>();
    if (parent == null) return out;
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e) out.add(e);
    }
    return out;
  }

  public static List<Element> children(Element parent, String localName) {
    List<Element> out = new ArrayList<>();
    for (Element e : children(parent)) {
      if (localName.equals(e.getLocalName())) out.add(e);
    }
    return out;
  }

  public static Element child(Element parent, String localName) {
    List<Element> c = children(parent, localName);
    return c.isEmpty() ? null : c.get(0);
  }

  public static List<Element> descendants(Element root) {
    List<Element> out = new ArrayList<>();
    for (Element c : children(root)) {
      out.add(c);
      out.addAll(descendants(c));
    }
    return out;
  }

  /** Attribute value, or null when the attribute is absent. */
  public static String attr(Element e, String name) {
    return e != null && e.hasAttribute(name) ? e.getAttribute(name) : null;
  }

  public static String serialize(Element e) {
    try {
      Transformer t = TransformerFactory.newInstance().newTransformer();
      t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
      StringWriter w = new StringWriter();
      t.transform(new DOMSource(e), new StreamResult(w));
      return w.toString();
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }
}
