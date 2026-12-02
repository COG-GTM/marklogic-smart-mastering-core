package org.smartmastering.matching.algorithms;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.PropertyHelper;
import org.smartmastering.matching.query.IndexReference;
import org.smartmastering.matching.query.Query;
import org.smartmastering.matching.store.DictionaryStore;
import org.smartmastering.matching.store.DocumentStore;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/** Port of algorithms/double-metaphone.xqy. */
@Component
public class DoubleMetaphoneAlgorithm implements MatchAlgorithm {
  private final DictionaryStore dictionaries;
  private final DocumentStore documents;

  public DoubleMetaphoneAlgorithm(DictionaryStore dictionaries, DocumentStore documents) {
    this.dictionaries = dictionaries;
    this.documents = documents;
  }

  @Override
  public String function() {
    return "double-metaphone";
  }

  @Override
  public List<Query> expand(List<String> values, Element expand, PropertyHelper helper) {
    List<Element> dictionaryElements = Xml.children(expand, "dictionary");
    if (dictionaryElements.isEmpty()) return List.of();
    int threshold = 100;
    Element thresholdElement = Xml.child(expand, "distance-threshold");
    if (thresholdElement != null && thresholdElement.getTextContent().strip().matches("[+-]?\\d+")) {
      threshold = Integer.parseInt(thresholdElement.getTextContent().strip());
    }
    Set<String> words = new LinkedHashSet<>();
    for (Element d : dictionaryElements) words.addAll(dictionaries.words(d.getTextContent()));
    List<String> expanded = new ArrayList<>();
    for (String value : values) {
      for (String suggestion : SpellSuggest.suggest(words, value, threshold)) {
        if (!suggestion.equalsIgnoreCase(value)) expanded.add(suggestion);
      }
    }
    if (expanded.isEmpty()) return List.of();
    Query q = helper.toQuery(expand.getAttribute("property-name"), expanded, MatchAlgorithm.weight(expand, "weight"));
    return q == null ? List.of() : List.of(q);
  }

  /**
   * algorithms:setup-double-metaphone: build each missing dictionary from the values currently stored for the
   * property. MarkLogic does this in a spawned task; here it is done before save-options returns.
   */
  @Override
  public void setup(Element expand, PropertyHelper helper) {
    String propertyName = expand.getAttribute("property-name");
    for (Element d : Xml.children(expand, "dictionary")) {
      String uri = d.getTextContent();
      if (dictionaries.exists(uri)) continue;
      Set<String> words = new LinkedHashSet<>();
      List<IndexReference> references = helper.references(propertyName);
      for (IndexReference ref : references) {
        words.addAll(documents.values(ref.name(), ref.kind() != IndexReference.Kind.ELEMENT));
      }
      if (references.isEmpty() && helper.name(propertyName) != null) {
        // Without data-format the format is only known per request, from the source document.
        if (helper.formatStated()) {
          words.addAll(documents.values(helper.name(propertyName), helper.json()));
        } else {
          words.addAll(documents.values(helper.name(propertyName), false));
          words.addAll(documents.values(helper.name(propertyName), true));
        }
      }
      dictionaries.save(uri, words);
    }
  }
}
