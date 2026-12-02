package org.smartmastering.matching.algorithms;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.PropertyHelper;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/** Port of algorithms/base.xqy: algorithms:build-algorithms-map and algorithms:setup-algorithms. */
@Component
public class AlgorithmRegistry {
  private final Map<String, MatchAlgorithm> byFunction = new HashMap<>();

  public AlgorithmRegistry(List<MatchAlgorithm> algorithms) {
    algorithms.forEach(a -> byFunction.put(a.function(), a));
  }

  /**
   * Maps each algorithm name in the options to its implementation. A name whose function is not available maps
   * to nothing, as when fn:function-lookup returns the empty sequence.
   */
  public Map<String, MatchAlgorithm> buildAlgorithmsMap(Element options) {
    Map<String, MatchAlgorithm> out = new HashMap<>();
    for (Element a : Xml.children(Xml.child(options, "algorithms"), "algorithm")) {
      // algorithm/@at names an XQuery or JavaScript module; those cannot run here, whatever the function is called.
      if (!a.getAttribute("at").isEmpty()) continue;
      MatchAlgorithm impl = byFunction.get(a.getAttribute("function"));
      if (impl != null) out.put(a.getAttribute("name"), impl);
    }
    return out;
  }

  /** True when the named algorithm is implemented by a module in the MarkLogic modules database. */
  public static boolean isCustomModule(Element options, String algorithmName) {
    return Xml.children(Xml.child(options, "algorithms"), "algorithm").stream()
        .anyMatch(a -> algorithmName.equals(a.getAttribute("name")) && !a.getAttribute("at").isEmpty());
  }

  /** algorithms:setup-algorithms */
  public void setupAlgorithms(Element options) {
    Map<String, MatchAlgorithm> map = buildAlgorithmsMap(options);
    Element dataFormat = Xml.child(options, "data-format");
    PropertyHelper helper =
        new PropertyHelper(options, dataFormat != null && "json".equals(dataFormat.getTextContent().strip()));
    for (Element e : Xml.descendants(options)) {
      if (!e.hasAttribute("algorithm-ref")) continue;
      MatchAlgorithm impl = map.get(e.getAttribute("algorithm-ref"));
      if (impl != null) impl.setup(e, helper);
    }
  }
}
