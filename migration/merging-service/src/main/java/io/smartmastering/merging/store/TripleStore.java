package io.smartmastering.merging.store;

import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.w3c.dom.Element;

/** Replaces the MarkLogic triple index and the sem: functions used by merging, blocks and auditing. */
@Repository
public class TripleStore {
  private final JdbcTemplate jdbc;

  public TripleStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Reads a sem:triple element; an object without datatype or language is an IRI. */
  public static Triple fromElement(Element triple) {
    Element s = Xml.child(triple, Ns.SEM, "subject");
    Element p = Xml.child(triple, Ns.SEM, "predicate");
    Element o = Xml.child(triple, Ns.SEM, "object");
    if (s == null || p == null || o == null) {
      return null;
    }
    String datatype = Xml.attr(o, "datatype");
    String lang = o.hasAttributeNS(Ns.XML, "lang") ? o.getAttributeNS(Ns.XML, "lang") : null;
    return new Triple(Xml.string(s), Xml.string(p), Xml.string(o), datatype == null && lang == null, datatype, lang);
  }

  /** Writes a triple as a sem:triple child of parent. */
  public static Element toElement(Element parent, Triple t) {
    Element triple = Xml.add(parent, Ns.SEM, "sem:triple");
    Xml.add(triple, Ns.SEM, "sem:subject", t.subject());
    Xml.add(triple, Ns.SEM, "sem:predicate", t.predicate());
    Element o = Xml.add(triple, Ns.SEM, "sem:object", t.object());
    if (t.datatype() != null) {
      o.setAttribute("datatype", t.datatype());
    }
    if (t.lang() != null) {
      o.setAttributeNS(Ns.XML, "xml:lang", t.lang());
    }
    return triple;
  }

  public void insert(String graph, String docUri, Collection<Triple> triples) {
    for (Triple t : triples) {
      jdbc.update(
          "INSERT INTO triples (graph, doc_uri, subject, predicate, object, object_is_iri, object_datatype, object_lang) "
              + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          graph, docUri, t.subject(), t.predicate(), t.object(), t.objectIsIri(), t.datatype(), t.lang());
    }
  }

  public void deleteForDocument(String docUri) {
    jdbc.update("DELETE FROM triples WHERE doc_uri = ?", docUri);
  }

  /** sem:graph-delete for triples that are not embedded in a document. */
  public void deleteGraph(String graph) {
    jdbc.update("DELETE FROM triples WHERE graph = ? AND doc_uri IS NULL", graph);
  }

  /**
   * merging:standard-triples: construct { ?s ?p ?o } over the given documents. Duplicates collapse and
   * rows come back in predicate, subject, object order, the order of the PSO triple index.
   */
  public List<Triple> distinctDocumentTriples(Collection<String> docUris) {
    if (docUris.isEmpty()) {
      return List.of();
    }
    return jdbc.query(con -> {
      var ps = con.prepareStatement(
          "SELECT * FROM (SELECT DISTINCT subject, predicate, object, object_is_iri, object_datatype, object_lang "
              + "FROM triples WHERE doc_uri = ANY (?)) t "
              + "ORDER BY predicate COLLATE \"C\", subject COLLATE \"C\", object COLLATE \"C\", object_datatype, object_lang");
      ps.setArray(1, con.createArrayOf("text", docUris.toArray(new String[0])));
      return ps;
    }, (rs, i) -> new Triple(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5),
        rs.getString(6)));
  }

  public List<Triple> graph(String graph) {
    return jdbc.query(
        "SELECT subject, predicate, object, object_is_iri, object_datatype, object_lang FROM triples "
            + "WHERE graph = ? AND doc_uri IS NULL ORDER BY id",
        (rs, i) -> new Triple(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5),
            rs.getString(6)),
        graph);
  }

  /** auditing:subject-not-stored. */
  public boolean subjectNotStored(String graph, String subject) {
    Integer n = jdbc.queryForObject(
        "SELECT count(*) FROM (SELECT 1 FROM triples WHERE graph = ? AND subject = ? LIMIT 1) t", Integer.class, graph,
        subject);
    return n == null || n == 0;
  }

  // ---- match blocks (matcher-impl/blocks-impl.xqy) ----

  /** blocks-impl:block-matches: block every pair of the given URIs, in both directions. */
  public void blockMatches(List<String> uris) {
    for (int i = 0; i < uris.size(); i++) {
      for (int j = i + 1; j < uris.size(); j++) {
        insert(Ns.DEFAULT_GRAPH, null, List.of(
            Triple.iri(uris.get(i), Ns.PRED_MATCH_BLOCK, uris.get(j)),
            Triple.iri(uris.get(j), Ns.PRED_MATCH_BLOCK, uris.get(i))));
      }
    }
  }

  /** blocks-impl:get-blocks: URIs blocked from matching the given URI. */
  public List<String> getBlocks(String uri) {
    return jdbc.queryForList(
        "SELECT DISTINCT subject FROM triples WHERE predicate = ? AND object = ? AND object_is_iri ORDER BY subject",
        String.class, Ns.PRED_MATCH_BLOCK, uri);
  }
}
