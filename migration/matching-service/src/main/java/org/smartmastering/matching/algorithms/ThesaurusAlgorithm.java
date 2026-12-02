package org.smartmastering.matching.algorithms;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.PropertyHelper;
import org.smartmastering.matching.query.Query;
import org.smartmastering.matching.store.DocumentStore;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/**
 * Port of algorithms/thesaurus.xqy. The thesaurus is an XML document in the MarkLogic thesaurus schema
 * (thesaurus/entry/term and entry/synonym/term), read from the document store by URI.
 *
 * thsr:expand is replaced by an or-query of the original value query and one query for all synonyms, both with
 * the expand weight. The expand element's filter child is ignored.
 */
@Component
public class ThesaurusAlgorithm implements MatchAlgorithm {
  private final DocumentStore documents;

  public ThesaurusAlgorithm(DocumentStore documents) {
    this.documents = documents;
  }

  @Override
  public String function() {
    return "thesaurus";
  }

  @Override
  public List<Query> expand(List<String> values, Element expand, PropertyHelper helper) {
    List<Element> thesauri = Xml.children(expand, "thesaurus");
    if (thesauri.isEmpty()) return List.of();
    String propertyName = expand.getAttribute("property-name");
    double weight = MatchAlgorithm.weight(expand, "weight");
    List<Query> out = new ArrayList<>();
    for (String value : values) {
      Set<String> synonyms = new LinkedHashSet<>();
      for (Element t : thesauri) synonyms.addAll(lookup(t.getTextContent(), value.toLowerCase(Locale.ROOT)));
      if (synonyms.isEmpty()) continue;
      Query original = helper.toQuery(propertyName, List.of(value), weight);
      if (original == null) continue;
      out.add(new Query.Or(List.of(original, helper.toQuery(propertyName, new ArrayList<>(synonyms), weight))));
    }
    return out;
  }

  /** thsr:lookup: synonyms of every entry whose term equals $term. */
  private List<String> lookup(String thesaurusUri, String term) {
    List<String> out = new ArrayList<>();
    String content = documents.content(thesaurusUri).orElse(null);
    if (content == null || content.stripLeading().startsWith("{")) return out;
    Element root;
    try {
      root = ContentDocument.parseXml(content);
    } catch (Exception e) {
      return out;
    }
    for (Element entry : Xml.children(root, "entry")) {
      Element entryTerm = Xml.child(entry, "term");
      if (entryTerm == null || !entryTerm.getTextContent().equals(term)) continue;
      for (Element synonym : Xml.children(entry, "synonym")) {
        Element synonymTerm = Xml.child(synonym, "term");
        if (synonymTerm != null) out.add(synonymTerm.getTextContent());
      }
    }
    return out;
  }
}
