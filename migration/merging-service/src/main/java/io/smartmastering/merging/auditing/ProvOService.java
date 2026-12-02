package io.smartmastering.merging.auditing;

import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.store.TripleStore;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.w3c.dom.Element;

/**
 * Port of auditing:build-semantic-info and its helpers (auditing/base.xqy): the PROV-O triples for an
 * audit record. Triples describing agents and entities are "managed": they are inserted once into the
 * mdm-auditing graph. The remaining activity triples are returned to the caller.
 *
 * <p>In the XQuery this function is defined but never called from the merge or rollback path.
 */
@Service
public class ProvOService {
  public static final String AUDITING_GRAPH = "mdm-auditing";
  private static final String XS_STRING = "http://www.w3.org/2001/XMLSchema#string";
  private static final String XS_DATETIME = "http://www.w3.org/2001/XMLSchema#dateTime";
  private static final String RDF_TYPE = Ns.RDF + "type";
  private static final String RDFS_LABEL = Ns.RDFS + "label";

  private final TripleStore triples;

  public ProvOService(TripleStore triples) {
    this.triples = triples;
  }

  /** auditing:build-semantic-info. */
  public List<Triple> buildSemanticInfo(Element prov) {
    Element agent = Xml.child(prov, Ns.PROV, "agent");
    String agentIri = agent.getAttributeNS(Ns.PROV, "id");
    String username = Xml.string(Xml.child(agent, Ns.FOAF, "accountName"));
    Element activity = Xml.child(prov, Ns.PROV, "activity");
    String dateTime = Xml.string(Xml.child(Xml.child(prov, Ns.PROV, "wasGeneratedBy"), Ns.PROV, "time"));

    List<Element> entities = new ArrayList<>();
    for (Element e : Xml.children(prov)) {
      boolean entityKind = Ns.PROV.equals(e.getNamespaceURI())
          && (e.getLocalName().equals("collection") || e.getLocalName().equals("entity") || e.getLocalName().equals("bundle"));
      if (entityKind && e.hasAttributeNS(Ns.PROV, "id")) {
        entities.add(e);
      }
    }

    List<Triple> managed = new ArrayList<>(agentTriples(agentIri, username, Xml.children(prov, Ns.PROV, "softwareAgent")));
    for (Element entity : entities) {
      managed.addAll(entityManagedTriples(entity, prov));
    }
    if (!managed.isEmpty()) {
      triples.insert(AUDITING_GRAPH, null, managed);
    }
    return provOTriples(agentIri, username, activity, dateTime, entities, Xml.children(prov, Ns.PROV, "wasInfluencedBy"));
  }

  /** auditing:_build-agent-triples. */
  private List<Triple> agentTriples(String agentIri, String username, List<Element> softwareAgents) {
    List<Triple> out = new ArrayList<>();
    if (triples.subjectNotStored(AUDITING_GRAPH, agentIri)) {
      out.add(Triple.iri(agentIri, RDF_TYPE, Ns.FOAF + "OnlineAccount"));
      out.add(Triple.literal(agentIri, Ns.FOAF + "accountName", username, XS_STRING));
      out.add(Triple.literal(agentIri, RDFS_LABEL, username, XS_STRING));
    }
    for (Element softwareAgent : softwareAgents) {
      String iri = softwareAgent.getAttributeNS(Ns.PROV, "id");
      if (!triples.subjectNotStored(AUDITING_GRAPH, iri) || containsSubject(out, iri)) {
        continue;
      }
      out.add(Triple.iri(iri, RDF_TYPE, Ns.PROV + "SoftwareAgent"));
      out.add(Triple.literal(iri, RDFS_LABEL, Xml.string(Xml.child(softwareAgent, Ns.PROV, "label")), XS_STRING));
      out.add(Triple.literal(iri, Ns.PROV + "atLocation", Xml.string(Xml.child(softwareAgent, Ns.PROV, "location")),
          XS_STRING));
    }
    return out;
  }

  private static boolean containsSubject(List<Triple> list, String subject) {
    for (Triple t : list) {
      if (t.subject().equals(subject)) {
        return true;
      }
    }
    return false;
  }

  /** auditing:_build-entity-managed-triples. */
  private List<Triple> entityManagedTriples(Element entity, Element prov) {
    List<Triple> out = new ArrayList<>();
    String entityId = entity.getAttributeNS(Ns.PROV, "id");
    if (!triples.subjectNotStored(AUDITING_GRAPH, entityId)) {
      return out;
    }
    if (entity.getLocalName().equals("collection")) {
      for (Element hadMember : Xml.children(prov, Ns.PROV, "hadMember")) {
        Element collection = Xml.child(hadMember, Ns.PROV, "collection");
        if (collection == null || !entityId.equals(collection.getAttributeNS(Ns.PROV, "ref"))) {
          continue;
        }
        for (Element member : Xml.children(hadMember, Ns.PROV, "entity")) {
          for (String attr : new String[] {"ref", "id"}) {
            if (member.hasAttributeNS(Ns.PROV, attr)) {
              out.add(Triple.iri(entityId, Ns.PROV + "hadMember", member.getAttributeNS(Ns.PROV, attr)));
            }
          }
        }
      }
      out.add(Triple.iri(entityId, RDF_TYPE, Ns.PROV + "Collection"));
    }
    String label = Xml.string(Xml.child(entity, Ns.PROV, "label"));
    out.add(Triple.iri(entityId, RDF_TYPE, Ns.PROV + "Entity"));
    out.add(Triple.literal(entityId, Ns.SM_AUDIT_PREFIX + "document-uri", label, XS_STRING));
    out.add(Triple.literal(entityId, RDFS_LABEL, label, XS_STRING));
    return out;
  }

  /** auditing:_build-prov-o-triples. */
  private List<Triple> provOTriples(String agentIri, String username, Element activity, String dateTime,
      List<Element> entities, List<Element> influences) {
    String attributionIri = Ns.SM_AUDIT_PREFIX + "attribution-" + username + "-" + UUID.randomUUID();
    String activityIri = activity.getAttributeNS(Ns.PROV, "id");
    String action = Xml.string(Xml.child(activity, Ns.PROV, "type"));
    List<String> previousIris = new ArrayList<>();
    String newEntityIri = "";
    for (Element entity : entities) {
      String type = Xml.string(Xml.child(entity, Ns.PROV, "type"));
      if (type.startsWith("contributing record for ")) {
        previousIris.add(entity.getAttributeNS(Ns.PROV, "id"));
      } else if (type.startsWith("result of record ")) {
        newEntityIri = entity.getAttributeNS(Ns.PROV, "id");
      }
    }

    List<Triple> out = new ArrayList<>();
    out.add(Triple.iri(attributionIri, RDF_TYPE, Ns.PROV + "Attribution"));
    out.add(Triple.iri(attributionIri, Ns.PROV + "agent", agentIri));
    out.add(Triple.literal(attributionIri, RDF_TYPE, "authorship", XS_STRING));
    out.add(Triple.iri(activityIri, RDF_TYPE, Ns.PROV + "Activity"));
    out.add(Triple.literal(activityIri, RDFS_LABEL, action + " by " + username, XS_STRING));
    out.add(Triple.literal(activityIri, Ns.PROV + "atTime", dateTime, XS_DATETIME));
    out.add(Triple.iri(activityIri, Ns.PROV + "wasAssociatedWith", agentIri));
    out.add(Triple.iri(newEntityIri, Ns.PROV + "wasGeneratedBy", activityIri));
    for (Element influence : influences) {
      String influencee = Xml.child(influence, Ns.PROV, "influencee").getAttributeNS(Ns.PROV, "ref");
      String influencer = Xml.child(influence, Ns.PROV, "influencer").getAttributeNS(Ns.PROV, "ref");
      out.add(Triple.iri(influencee, Ns.PROV + "wasInfluencedBy", influencer));
      out.add(Triple.iri(influencer, Ns.PROV + "influenced", influencee));
    }
    for (String previousIri : previousIris) {
      out.add(Triple.iri(newEntityIri, Ns.PROV + "wasDerivedFrom", previousIri));
      out.add(Triple.iri(previousIri, Ns.PROV + "wasInvalidatedBy", activityIri));
    }
    out.add(Triple.iri(newEntityIri, Ns.PROV + "wasAttributedTo", agentIri));
    return out;
  }
}
