package org.smartmastering.matching.options;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.smartmastering.matching.content.Xml;
import org.w3c.dom.Element;

/**
 * Match options as handed to the matcher: always the XML form, plus whether the caller supplied them as JSON
 * (the XQuery reads max-scan with $options//*:max-scan, which finds nothing in a JSON object node).
 */
public record MatchOptions(Element xml, boolean suppliedAsJson) {

  public static MatchOptions ofXml(Element options) {
    return new MatchOptions(options, false);
  }

  /** @param json the object that has an "options" property */
  public static MatchOptions ofJson(JsonNode json) {
    return new MatchOptions(OptionsCodec.fromJson(json), true);
  }

  /** $options//*:max-scan ! xs:integer(.) */
  public OptionalInt maxScan() {
    if (suppliedAsJson) return OptionalInt.empty();
    for (Element e : Xml.descendants(xml)) {
      if ("max-scan".equals(e.getLocalName())) {
        try {
          return OptionalInt.of(Integer.parseInt(e.getTextContent().strip()));
        } catch (NumberFormatException ex) {
          throw new IllegalArgumentException("max-scan is not an integer: " + e.getTextContent());
        }
      }
    }
    return OptionalInt.empty();
  }

  /** fn:min(thresholds/threshold/@above ! fn:number(.)) */
  public OptionalDouble minimumThreshold() {
    return Xml.children(Xml.child(xml, "thresholds"), "threshold").stream()
        .filter(t -> t.hasAttribute("above"))
        .mapToDouble(t -> parseNumber(t.getAttribute("above")))
        .min();
  }

  public static double parseNumber(String s) {
    try {
      return s == null ? Double.NaN : Double.parseDouble(s.strip());
    } catch (NumberFormatException e) {
      return Double.NaN;
    }
  }
}
