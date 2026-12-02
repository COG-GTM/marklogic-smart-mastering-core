package org.smartmastering.matching.store;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.search.SearchIndex;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL replacement for the MarkLogic content database: fn:doc, xdmp:document-insert, xdmp:document-delete,
 * collections, and the value lexicon read by cts:values. Every write is mirrored to the OpenSearch index.
 */
@Service
public class DocumentStore {
  private final JdbcTemplate jdbc;
  private final SearchIndex searchIndex;

  public DocumentStore(JdbcTemplate jdbc, SearchIndex searchIndex) {
    this.jdbc = jdbc;
    this.searchIndex = searchIndex;
  }

  /** xdmp:document-insert($uri, $content, (), $collections) */
  @Transactional
  public void insert(String uri, String content, Collection<String> collections) {
    ContentDocument doc = ContentDocument.parse(uri, content);
    lock(uri);
    jdbc.update("INSERT INTO documents(uri, format, content) VALUES (?, ?, ?) "
        + "ON CONFLICT (uri) DO UPDATE SET format = EXCLUDED.format, content = EXCLUDED.content",
        uri, doc.isJson() ? "json" : "xml", content);
    jdbc.update("DELETE FROM document_collections WHERE uri = ?", uri);
    jdbc.update("DELETE FROM document_values WHERE uri = ?", uri);
    Set<String> distinct = new LinkedHashSet<>(collections);
    for (String c : distinct) {
      jdbc.update("INSERT INTO document_collections(uri, collection) VALUES (?, ?)", uri, c);
    }
    jdbc.batchUpdate("INSERT INTO document_values(uri, name, value) VALUES (?, ?, ?)",
        doc.leaves().stream().map(l -> new Object[] {uri, l.name(), l.text()}).toList());
    // Last, so that a failed index call rolls the row back.
    searchIndex.index(doc, distinct);
  }

  /** fn:doc($uri) */
  public Optional<String> content(String uri) {
    List<String> rows = jdbc.queryForList("SELECT content FROM documents WHERE uri = ?", String.class, uri);
    return rows.stream().findFirst();
  }

  public Optional<ContentDocument> document(String uri) {
    return content(uri).map(c -> ContentDocument.parse(uri, c));
  }

  /** xdmp:document-delete($uri); deleting a missing document is not an error here. */
  @Transactional
  public void delete(String uri) {
    lock(uri);
    jdbc.update("DELETE FROM documents WHERE uri = ?", uri);
    searchIndex.delete(uri);
  }

  /** Orders concurrent writes to one URI, so the index always ends up reflecting the last committed write. */
  private void lock(String uri) {
    jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, uri);
  }

  /** cts:values over an element or JSON property reference: the distinct values of every
   * element (XML documents) or property (JSON documents) with that name. */
  public List<String> values(String name, boolean json) {
    return jdbc.queryForList("SELECT DISTINCT v.value FROM document_values v JOIN documents d ON d.uri = v.uri "
        + "WHERE v.name = ? AND d.format = ? ORDER BY v.value", String.class, name, json ? "json" : "xml");
  }
}
