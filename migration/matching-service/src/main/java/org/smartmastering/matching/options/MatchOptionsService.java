package org.smartmastering.matching.options;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import org.smartmastering.matching.algorithms.AlgorithmRegistry;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.store.DictionaryStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Element;

/**
 * Port of the storage half of matcher-impl/options-impl.xqy. Options documents
 * (/com.marklogic.smart-mastering/options/algorithms/{name}.xml in the mdm-match-options collection) become rows
 * of the match_options table, still stored as XML.
 */
@Service
public class MatchOptionsService {
  private final JdbcTemplate jdbc;
  private final AlgorithmRegistry algorithms;
  private final DictionaryStore dictionaries;

  public MatchOptionsService(JdbcTemplate jdbc, AlgorithmRegistry algorithms, DictionaryStore dictionaries) {
    this.jdbc = jdbc;
    this.algorithms = algorithms;
    this.dictionaries = dictionaries;
  }

  /** opt-impl:save-options with XML options. */
  @Transactional
  public void saveOptions(String name, Element options) {
    Element root = "options".equals(options.getLocalName()) ? options : Xml.child(options, "options");
    if (root == null || !OptionsCodec.MATCHER_NS.equals(root.getNamespaceURI())) {
      throw new IllegalArgumentException(
          "Match options must have an options element in the " + OptionsCodec.MATCHER_NS + " namespace");
    }
    algorithms.setupAlgorithms(root);
    String content = Xml.serialize(root);
    // Options converted from JSON can nest deeper than the XML parser accepts; refuse what could not be read back.
    OptionsCodec.parseXml(content);
    jdbc.update("INSERT INTO match_options(name, content) VALUES (?, ?) "
        + "ON CONFLICT (name) DO UPDATE SET content = EXCLUDED.content", name, content);
  }

  /** opt-impl:save-options with JSON options ({"options": {...}}). */
  @Transactional
  public void saveOptions(String name, JsonNode options) {
    saveOptions(name, OptionsCodec.fromJson(options));
  }

  @Transactional
  public void saveOptions(String name, String xmlOrJson) {
    if (xmlOrJson.stripLeading().startsWith("{")) {
      try {
        saveOptions(name, org.smartmastering.matching.content.Json.MAPPER.readTree(xmlOrJson));
      } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
        throw new IllegalArgumentException("Match options are not well-formed JSON: " + e.getOriginalMessage(), e);
      }
    } else {
      saveOptions(name, OptionsCodec.parseXml(xmlOrJson));
    }
  }

  /** opt-impl:get-options-as-xml */
  public Optional<Element> getOptionsAsXml(String name) {
    List<String> rows = jdbc.queryForList("SELECT content FROM match_options WHERE name = ?", String.class, name);
    return rows.stream().findFirst().map(OptionsCodec::parseXml)
        .filter(e -> "options".equals(e.getLocalName()) && OptionsCodec.MATCHER_NS.equals(e.getNamespaceURI()));
  }

  /** opt-impl:get-options-as-json */
  public Optional<ObjectNode> getOptionsAsJson(String name) {
    return getOptionsAsXml(name).map(OptionsCodec::toJson);
  }

  /** opt-impl:get-option-names-as-xml / -as-json: the names, in URI order as cts:uris returns them. */
  public List<String> getOptionNames() {
    return jdbc.queryForList("SELECT name FROM match_options ORDER BY name COLLATE \"C\"", String.class);
  }

  /** xdmp:collection-delete($const:OPTIONS-COLL): match options and the dictionaries built for them. */
  @Transactional
  public void deleteAll() {
    jdbc.update("DELETE FROM match_options");
    dictionaries.deleteAll();
  }
}
