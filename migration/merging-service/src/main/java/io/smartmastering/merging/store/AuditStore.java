package io.smartmastering.merging.store;

import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import javax.xml.datatype.XMLGregorianCalendar;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.w3c.dom.Element;

/** Replaces the PROV-XML documents of the mdm-auditing collection and the searches over them. */
@Repository
public class AuditStore {
  /** An audit document and its URI (xdmp:node-uri). */
  public record AuditRecord(String uri, Element provDocument) {}

  private final JdbcTemplate jdbc;

  public AuditStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void insert(String uri, Element prov) {
    String newUri = Xml.string(Xml.child(prov, Ns.AUDITING, "new-uri"));
    String action = Xml.string(Xml.child(Xml.child(prov, Ns.PROV, "activity"), Ns.PROV, "type"));
    String time = Xml.string(Xml.child(Xml.child(prov, Ns.PROV, "wasGeneratedBy"), Ns.PROV, "time"));
    XMLGregorianCalendar cal = Xml.dateTime(time);
    Timestamp ts = Timestamp.from(cal == null
        ? OffsetDateTime.now().toInstant()
        : cal.toGregorianCalendar().toInstant());
    jdbc.update(
        "INSERT INTO audit_records (uri, action, new_uri, activity_time, content) VALUES (?, ?, ?, ?, ?::xml)",
        uri, action, newUri, ts, Xml.serialize(prov));
    int ord = 0;
    for (Element previous : Xml.children(prov, Ns.AUDITING, "previous-uri")) {
      jdbc.update("INSERT INTO audit_previous_uris (audit_uri, ord, previous_uri) VALUES (?, ?, ?)", uri, ord++,
          Xml.string(previous));
    }
  }

  /** fn:doc($audit-uri): the PROV-XML of one audit record, or null. */
  public Element get(String uri) {
    List<Element> found = jdbc.query("SELECT content::text FROM audit_records WHERE uri = ?",
        (rs, i) -> Xml.parse(rs.getString(1)).getDocumentElement(), uri);
    return found.isEmpty() ? null : found.get(0);
  }

  /** auditing:auditing-receipts-for-doc-uri: records whose auditing:new-uri is the URI. */
  public List<AuditRecord> receiptsForDocUri(String docUri) {
    return jdbc.query(
        "SELECT uri, content::text FROM audit_records WHERE new_uri = ? ORDER BY seq",
        (rs, i) -> new AuditRecord(rs.getString(1), Xml.parse(rs.getString(2)).getDocumentElement()), docUri);
  }

  /** auditing:auditing-receipts-for-doc-history: records naming the URI as new-uri or previous-uri. */
  public List<AuditRecord> receiptsForDocHistory(String docUri) {
    return jdbc.query(
        "SELECT a.uri, a.content::text FROM audit_records a WHERE a.new_uri = ? "
            + "OR EXISTS (SELECT 1 FROM audit_previous_uris p WHERE p.audit_uri = a.uri AND p.previous_uri = ?) "
            + "ORDER BY a.seq",
        (rs, i) -> new AuditRecord(rs.getString(1), Xml.parse(rs.getString(2)).getDocumentElement()), docUri, docUri);
  }

  public void delete(String uri) {
    jdbc.update("DELETE FROM audit_records WHERE uri = ?", uri);
  }

  public void deleteAll() {
    jdbc.update("DELETE FROM audit_records");
  }

  public int count() {
    Integer n = jdbc.queryForObject("SELECT count(*) FROM audit_records", Integer.class);
    return n == null ? 0 : n;
  }
}
