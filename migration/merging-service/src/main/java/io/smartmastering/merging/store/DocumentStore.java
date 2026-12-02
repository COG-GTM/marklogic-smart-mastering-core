package io.smartmastering.merging.store;

import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.sql.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Replaces fn:doc, xdmp:document-insert/-delete and the collection functions. */
@Repository
public class DocumentStore {
  private final JdbcTemplate jdbc;
  private final TripleStore triples;

  public DocumentStore(JdbcTemplate jdbc, TripleStore triples) {
    this.jdbc = jdbc;
    this.triples = triples;
  }

  /** xdmp:document-insert. Also refreshes the rows that stand in for the element and triple indexes. */
  public void insert(String uri, Node content, Collection<String> collections) {
    Element root = content instanceof Document d ? d.getDocumentElement() : (Element) content;
    String[] colls = new LinkedHashSet<>(collections).toArray(new String[0]);
    jdbc.update(con -> {
      var ps = con.prepareStatement(
          "INSERT INTO documents (uri, content, collections) VALUES (?, ?::xml, ?) "
              + "ON CONFLICT (uri) DO UPDATE SET content = EXCLUDED.content, collections = EXCLUDED.collections");
      ps.setString(1, uri);
      ps.setString(2, Xml.serialize(root));
      ps.setArray(3, con.createArrayOf("text", colls));
      return ps;
    });

    jdbc.update("DELETE FROM document_merge_uris WHERE doc_uri = ?", uri);
    Set<String> mergeUris = new LinkedHashSet<>();
    for (Element e : Xml.descendants(root, Ns.SM, "document-uri")) {
      mergeUris.add(Xml.string(e));
    }
    for (String m : mergeUris) {
      jdbc.update("INSERT INTO document_merge_uris (doc_uri, source_uri) VALUES (?, ?)", uri, m);
    }

    triples.deleteForDocument(uri);
    List<Triple> embedded = new ArrayList<>();
    for (Element t : Xml.descendants(root, Ns.SEM, "triple")) {
      Triple triple = TripleStore.fromElement(t);
      if (triple != null) {
        embedded.add(triple);
      }
    }
    triples.insert(Ns.DEFAULT_GRAPH, uri, embedded);
  }

  /** fn:doc; null when the document does not exist. */
  public StoredDocument get(String uri) {
    List<StoredDocument> rows = jdbc.query(
        "SELECT uri, seq, content::text AS content, collections FROM documents WHERE uri = ?",
        (rs, i) -> {
          Document d = Xml.parse(rs.getString("content"));
          Xml.setTreeOrder(d, rs.getLong("seq"));
          Array a = rs.getArray("collections");
          return new StoredDocument(rs.getString("uri"), rs.getLong("seq"), d, Arrays.asList((String[]) a.getArray()));
        },
        uri);
    return rows.isEmpty() ? null : rows.get(0);
  }

  /** fn:doc-available. */
  public boolean exists(String uri) {
    Integer n = jdbc.queryForObject("SELECT count(*) FROM documents WHERE uri = ?", Integer.class, uri);
    return n != null && n > 0;
  }

  /** xdmp:lock-for-update. */
  public void lockForUpdate(String uri) {
    jdbc.query("SELECT uri FROM documents WHERE uri = ? FOR UPDATE", rs -> {}, uri);
  }

  /** xdmp:document-get-collections. */
  public List<String> collections(String uri) {
    StoredDocument d = get(uri);
    return d == null ? List.of() : d.collections();
  }

  /** xdmp:document-set-collections. */
  public void setCollections(String uri, Collection<String> collections) {
    String[] colls = new LinkedHashSet<>(collections).toArray(new String[0]);
    jdbc.update(con -> {
      var ps = con.prepareStatement("UPDATE documents SET collections = ? WHERE uri = ?");
      ps.setArray(1, con.createArrayOf("text", colls));
      ps.setString(2, uri);
      return ps;
    });
  }

  /** xdmp:document-delete. */
  public void delete(String uri) {
    jdbc.update("DELETE FROM documents WHERE uri = ?", uri);
  }

  /** cts:uris((), (), cts:collection-query($collection)): URIs in ascending order. */
  public List<String> urisInCollection(String collection) {
    return jdbc.queryForList(
        "SELECT uri FROM documents WHERE ? = ANY (collections) ORDER BY uri COLLATE \"C\"", String.class, collection);
  }

  /** xdmp:collection-delete. */
  public void deleteCollection(String collection) {
    jdbc.update("DELETE FROM documents WHERE ? = ANY (collections)", collection);
  }

  /**
   * merge-impl:source-of-other-merged-doc: is the URI recorded as a source of some other document that
   * is both merged and archived?
   */
  public boolean sourceOfOtherMergedDoc(String uri, String mergeUri) {
    Integer n = jdbc.queryForObject(
        "SELECT count(*) FROM documents d JOIN document_merge_uris m ON m.doc_uri = d.uri "
            + "WHERE ? = ANY (d.collections) AND ? = ANY (d.collections) AND m.source_uri = ? AND d.uri <> ?",
        Integer.class, Ns.ARCHIVED_COLL, Ns.MERGED_COLL, uri, mergeUri);
    return n != null && n > 0;
  }
}
