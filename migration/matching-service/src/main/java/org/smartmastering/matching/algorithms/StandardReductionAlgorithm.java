package org.smartmastering.matching.algorithms;

import java.util.ArrayList;
import java.util.List;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.MatchOptions;
import org.smartmastering.matching.options.PropertyHelper;
import org.smartmastering.matching.query.Query;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/**
 * Port of algorithms/standard-reduction.xqy. It is also what a scoring/reduce element falls back to when its
 * algorithm-ref does not resolve (the stock options name the function "standard-reduction", which does not exist).
 */
@Component
public class StandardReductionAlgorithm implements MatchAlgorithm {

  @Override
  public String function() {
    return "standard-reduction-query";
  }

  @Override
  public List<Query> reduce(ContentDocument document, Element reduce, PropertyHelper helper) {
    return List.of(standardReductionQuery(document, reduce, helper));
  }

  /**
   * An and-query over the all-match properties, each with the source document's values. The first property
   * carries the negated reduce weight and the others carry 0, so a full match subtracts the weight once.
   */
  public static Query standardReductionQuery(ContentDocument document, Element reduce, PropertyHelper helper) {
    List<Query> queries = new ArrayList<>();
    int position = 0;
    for (Element property : Xml.children(Xml.child(reduce, "all-match"), "property")) {
      position++;
      String propertyName = property.getTextContent();
      if (!helper.hasQuery(propertyName)) continue;
      double weight = position == 1 ? -Math.abs(MatchOptions.parseNumber(reduce.getAttribute("weight"))) : 0;
      String name = helper.name(propertyName);
      List<String> values = document.named().stream()
          .filter(n -> n.name().equals(name) && !n.text().isEmpty())
          .map(ContentDocument.Named::text)
          .toList();
      queries.add(helper.toQuery(propertyName, values, weight));
    }
    return new Query.And(queries);
  }
}
