package org.smartmastering.matching.algorithms;

import java.util.ArrayList;
import java.util.List;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.PropertyHelper;
import org.smartmastering.matching.query.Query;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/** Port of algorithms/zip.xqy: match 5-digit ZIP codes with ZIP+4 codes and the other way round. */
@Component
public class ZipAlgorithm implements MatchAlgorithm {

  @Override
  public String function() {
    return "zip-match";
  }

  @Override
  public List<Query> expand(List<String> values, Element expand, PropertyHelper helper) {
    String propertyName = expand.getAttribute("property-name");
    double origin5 = 1;
    double origin9 = 1;
    for (Element zip : Xml.children(expand, "zip")) {
      if ("5".equals(zip.getAttribute("origin"))) origin5 = MatchAlgorithm.weight(zip, "weight");
      if ("9".equals(zip.getAttribute("origin"))) origin9 = MatchAlgorithm.weight(zip, "weight");
    }
    List<Query> out = new ArrayList<>();
    for (String value : values) {
      Query q = value.length() == 5
          ? helper.toQuery(propertyName, List.of(value + "-*"), origin5, true)
          : helper.toQuery(propertyName, List.of(value.substring(0, Math.min(5, value.length()))), origin9);
      if (q != null) out.add(q);
    }
    return out;
  }
}
