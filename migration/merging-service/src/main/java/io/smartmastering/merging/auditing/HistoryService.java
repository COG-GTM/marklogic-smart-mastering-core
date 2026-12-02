package io.smartmastering.merging.auditing;

import io.smartmastering.merging.store.AuditStore;
import io.smartmastering.merging.store.AuditStore.AuditRecord;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.datatype.XMLGregorianCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Element;

/** Port of auditing/history.xqy: document and property history read from the PROV-XML audit records. */
@Service
public class HistoryService {
  private final AuditStore audits;

  public HistoryService(AuditStore audits) {
    this.audits = audits;
  }

  /**
   * history:document-history: the merge and rollback activities that involve a document, most recent
   * first.
   */
  @Transactional(readOnly = true)
  public Map<String, Object> documentHistory(String docUri) {
    record Activity(XMLGregorianCalendar time, Map<String, Object> json) {}
    List<Activity> activities = new ArrayList<>();
    for (AuditRecord audit : audits.receiptsForDocHistory(docUri)) {
      Element prov = audit.provDocument();
      String timeText = Xml.string(Xml.child(Xml.child(prov, Ns.PROV, "wasGeneratedBy"), Ns.PROV, "time"));
      Element activity = Xml.child(prov, Ns.PROV, "activity");
      Map<String, Object> json = new LinkedHashMap<>();
      json.put("auditUri", audit.uri());
      json.put("type", Xml.string(Xml.child(activity, Ns.PROV, "type")));
      json.put("label", Xml.string(Xml.child(activity, Ns.PROV, "label")));
      json.put("resultUri", Xml.string(Xml.child(prov, Ns.AUDITING, "new-uri")));
      List<String> derivedFrom = new ArrayList<>();
      for (Element previous : Xml.children(prov, Ns.AUDITING, "previous-uri")) {
        derivedFrom.add(Xml.string(previous));
      }
      json.put("wasDerivedFromUris", derivedFrom);
      json.put("time", timeText);
      activities.add(new Activity(Xml.dateTime(timeText), json));
    }
    activities.sort((a, b) -> {
      if (a.time() == null || b.time() == null) {
        return a.time() == b.time() ? 0 : (a.time() == null ? 1 : -1);
      }
      return Xml.compareDateTime(b.time(), a.time());
    });
    List<Map<String, Object>> out = new ArrayList<>();
    for (Activity a : activities) {
      out.add(a.json());
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("activities", out);
    return result;
  }

  /**
   * history:property-history: for each property of a merged document, each surviving value, how many
   * sources supplied it, and for each source the document it came from and the algorithm that kept it.
   *
   * @param properties property names to report; all recorded properties when empty
   * @param propertyValues values to report; all recorded values when empty
   */
  @Transactional(readOnly = true)
  public Map<String, Object> propertyHistory(String docUri, List<String> properties, List<String> propertyValues) {
    List<Element> entities = new ArrayList<>();
    List<Element> influences = new ArrayList<>();
    for (AuditRecord audit : audits.receiptsForDocUri(docUri)) {
      for (Element hadMember : Xml.children(audit.provDocument(), Ns.PROV, "hadMember")) {
        entities.addAll(Xml.children(hadMember, Ns.PROV, "entity"));
      }
      influences.addAll(Xml.children(audit.provDocument(), Ns.PROV, "wasInfluencedBy"));
    }

    Set<String> names = new LinkedHashSet<>();
    if (properties != null && !properties.isEmpty()) {
      names.addAll(properties);
    } else {
      for (Element entity : entities) {
        for (Element type : Xml.children(entity, Ns.PROV, "type")) {
          names.add(Xml.string(type));
        }
      }
    }

    Map<String, Object> result = new LinkedHashMap<>();
    for (String property : names) {
      List<Element> details = new ArrayList<>();
      for (Element entity : entities) {
        if (property.equals(Xml.string(Xml.child(entity, Ns.PROV, "type")))) {
          details.add(entity);
        }
      }
      Set<String> values = new LinkedHashSet<>();
      if (propertyValues != null && !propertyValues.isEmpty()) {
        values.addAll(propertyValues);
      } else {
        for (Element entity : details) {
          values.add(Xml.string(Xml.child(entity, Ns.PROV, "value")));
        }
      }

      Map<String, Object> byValue = new LinkedHashMap<>();
      for (String value : values) {
        List<Element> sources = new ArrayList<>();
        for (Element entity : details) {
          if (value.equals(Xml.string(Xml.child(entity, Ns.PROV, "value")))) {
            sources.add(entity);
          }
        }
        if (sources.isEmpty()) {
          continue;
        }
        List<Object> sourceDetails = new ArrayList<>();
        for (Element source : sources) {
          String entityId = source.getAttributeNS(Ns.PROV, "id");
          List<Object> influencers = new ArrayList<>();
          for (Element influence : influences) {
            Element influencee = Xml.child(influence, Ns.PROV, "influencee");
            if (influencee == null || !entityId.equals(influencee.getAttributeNS(Ns.PROV, "ref"))) {
              continue;
            }
            for (Element influencer : Xml.children(influence, Ns.PROV, "influencer")) {
              Map<String, Object> parts = new LinkedHashMap<>();
              for (String part : influencer.getAttributeNS(Ns.PROV, "ref").split(";")) {
                String[] kv = part.split(":");
                // As in the XQuery, only the text between the first and second ":" is kept.
                parts.put(kv[0], kv.length > 1 ? kv[1] : null);
              }
              influencers.add(parts);
            }
          }
          Map<String, Object> detail = new LinkedHashMap<>();
          detail.put("propertyID", entityId);
          detail.put("sourceName",
              AuditTrace.substringBefore(Xml.string(Xml.child(source, Ns.PROV, "label")), ":" + property));
          detail.put("sourceLocation", Xml.string(Xml.child(source, Ns.PROV, "location")));
          detail.put("influencers", sequence(influencers));
          sourceDetails.add(detail);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("count", sources.size());
        entry.put("details", sequence(sourceDetails));
        byValue.put(value, entry);
      }
      result.put(property, byValue);
    }
    return result;
  }

  /**
   * A map:map entry holding a sequence serializes through xdmp:to-json as the item itself when there is
   * exactly one, as an array when there are several, and as null when empty.
   */
  private static Object sequence(List<Object> items) {
    if (items.isEmpty()) {
      return null;
    }
    return items.size() == 1 ? items.get(0) : items;
  }
}
