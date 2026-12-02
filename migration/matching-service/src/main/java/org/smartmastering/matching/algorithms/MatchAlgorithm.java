package org.smartmastering.matching.algorithms;

import java.util.List;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.options.PropertyHelper;
import org.smartmastering.matching.query.Query;
import org.w3c.dom.Element;

/**
 * A match algorithm referenced from the options by &lt;algorithm name=".." function=".."/&gt;. In MarkLogic these
 * are XQuery or JavaScript functions located with fn:function-lookup; here they are Spring beans located by
 * function name, so custom algorithms have to be re-implemented as beans.
 */
public interface MatchAlgorithm {

  /** The value of algorithm/@function that selects this bean. */
  String function();

  /** Called for a scoring/expand element with the source document's values for the property. */
  default List<Query> expand(List<String> values, Element expand, PropertyHelper helper) {
    throw new IllegalArgumentException("Algorithm " + function() + " cannot be used in scoring/expand");
  }

  /** Called for a scoring/reduce element with the source document. */
  default List<Query> reduce(ContentDocument document, Element reduce, PropertyHelper helper) {
    throw new IllegalArgumentException("Algorithm " + function() + " cannot be used in scoring/reduce");
  }

  /** The %algorithms:setup function, run once for each referencing element when options are saved. */
  default void setup(Element scoringElement, PropertyHelper helper) {}

  /** $element/@weight as a number; an absent weight is the cts:query default of 1. */
  static double weight(Element e, String attribute) {
    if (e == null || !e.hasAttribute(attribute)) return 1;
    return org.smartmastering.matching.options.MatchOptions.parseNumber(e.getAttribute(attribute));
  }
}
