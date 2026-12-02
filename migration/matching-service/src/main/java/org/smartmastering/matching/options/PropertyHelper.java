package org.smartmastering.matching.options;

import java.util.List;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.query.IndexReference;
import org.smartmastering.matching.query.Query;
import org.w3c.dom.Element;

/**
 * Port of matcher-impl/helper-impl.xqy: resolves a property name from the match options to the node name it
 * refers to and to the query that finds a set of values for it.
 *
 * Only properties declared in property-defs are resolved. The XQuery can also resolve a property through an
 * Entity Services model (target-entity); that lookup is not migrated.
 */
public final class PropertyHelper {
  private final Element options;
  private final boolean json;

  public PropertyHelper(Element options, boolean json) {
    this.options = options;
    this.json = json;
  }

  private java.util.Map<String, Element> propertyDefs;

  public Element options() {
    return options;
  }

  public boolean json() {
    return json;
  }

  /** False when the options have no data-format, in which case the format follows each source document. */
  public boolean formatStated() {
    return Xml.child(options, "data-format") != null;
  }

  public Element propertyDef(String propertyName) {
    if (propertyDefs == null) {
      propertyDefs = new java.util.HashMap<>();
      for (Element p : Xml.children(Xml.child(options, "property-defs"), "property")) {
        propertyDefs.putIfAbsent(p.getAttribute("name"), p);
      }
    }
    return propertyDefs.get(propertyName);
  }

  /** helper-impl:property-name-to-qname, as a {namespace}localname string; null when the property is unknown. */
  public String name(String propertyName) {
    Element def = propertyDef(propertyName);
    return def == null ? null : ContentDocument.clark(def.getAttribute("namespace"), def.getAttribute("localname"));
  }

  /**
   * fn:exists(helper-impl:property-name-to-query(...)). A property that is missing from property-defs is an
   * error when the options name a target-entity: MarkLogic would resolve it through the entity model, which
   * this service cannot do, and skipping it would silently change scores.
   */
  public boolean hasQuery(String propertyName) {
    if (propertyDef(propertyName) != null) {
      // Rejects path and field references now, whether or not the source document has the property.
      references(propertyName);
      return true;
    }
    if (Xml.child(options, "target-entity") != null) {
      throw new IllegalArgumentException("Property " + propertyName + " is not declared in property-defs."
          + " Resolving properties through target-entity (Entity Services) is not supported by this service");
    }
    return false;
  }

  public List<IndexReference> references(String propertyName) {
    Element def = propertyDef(propertyName);
    if (def == null) return List.of();
    return OptionsCodec.referenceElements(def).stream().map(OptionsCodec::parseReference).toList();
  }

  /**
   * helper-impl:property-name-to-query(...)($values, $weight): a range query when the property has an index
   * reference, otherwise a case-insensitive value query. Null when the property is unknown.
   */
  public Query toQuery(String propertyName, List<String> values, double weight) {
    return toQuery(propertyName, values, weight, false);
  }

  /** As above; wildcarded value queries treat * and ? in the values as wildcards. */
  public Query toQuery(String propertyName, List<String> values, double weight, boolean wildcarded) {
    Element def = propertyDef(propertyName);
    if (def == null) return null;
    List<IndexReference> references = references(propertyName);
    if (!references.isEmpty()) return new Query.Range(references, List.copyOf(values), weight);
    return new Query.Value(name(propertyName), json, List.copyOf(values), weight, wildcarded);
  }
}
