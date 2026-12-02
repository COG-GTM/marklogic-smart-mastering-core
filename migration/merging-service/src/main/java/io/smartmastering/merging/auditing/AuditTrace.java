package io.smartmastering.merging.auditing;

import io.smartmastering.merging.merge.RequestContext;
import io.smartmastering.merging.model.PropertyDef;
import io.smartmastering.merging.model.Source;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.xml.namespace.QName;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Builds the PROV-XML audit document for a merge or rollback: port of auditing:build-audit-trace
 * (auditing/base.xqy) and merge-impl:generate-audit-attachments (survivorship/merging/base.xqy).
 */
public final class AuditTrace {
  private AuditTrace() {}

  /** The audit document and the URI it is stored under. */
  public record Built(String uri, Element provDocument) {}

  /** auditing:build-audit-trace. */
  public static Built build(RequestContext ctx, String action, List<String> previousUris, String newUri,
      List<Element> attachments) {
    String username = ctx.user();
    String newEntityId = Ns.SM_AUDIT_PREFIX + newUri;
    String activityId = Ns.SM_AUDIT_PREFIX + action + "-" + newUri + "-" + ctx.requestId();
    String userId = Ns.SM_AUDIT_PREFIX + "user-" + username;

    Element doc = Xml.element(Ns.PROV, "prov:document");
    doc.setAttributeNS(Ns.XMLNS, "xmlns:foaf", Ns.FOAF);
    doc.setAttributeNS(Ns.XMLNS, "xmlns:prov", Ns.PROV);
    doc.setAttributeNS(Ns.XMLNS, "xmlns:sm", Ns.SM_AUDIT_PREFIX);
    doc.setAttributeNS(Ns.XMLNS, "xmlns:xsd", Ns.XSD);
    doc.setAttributeNS(Ns.XMLNS, "xmlns:xsi", Ns.XSI);
    doc.setAttributeNS(Ns.XMLNS, "xmlns:auditing", Ns.AUDITING);

    Xml.add(doc, Ns.AUDITING, "auditing:new-uri", newUri);
    for (String previous : previousUris) {
      Xml.add(doc, Ns.AUDITING, "auditing:previous-uri", previous);
    }

    Element activity = Xml.add(doc, Ns.PROV, "prov:activity");
    activity.setAttributeNS(Ns.PROV, "prov:id", activityId);
    typed(Xml.add(activity, Ns.PROV, "prov:type", action), "xsd:string");
    Xml.add(activity, Ns.PROV, "prov:label", action + " by " + username);

    List<String> previousEntityIds = new ArrayList<>();
    for (String previous : previousUris) {
      Element c = Xml.add(doc, Ns.PROV, "prov:collection");
      c.setAttributeNS(Ns.PROV, "prov:id", Ns.SM_AUDIT_PREFIX + previous);
      typed(Xml.add(c, Ns.PROV, "prov:type", "contributing record for " + action), "xsd:string");
      Xml.add(c, Ns.PROV, "prov:label", previous);
      previousEntityIds.add(Ns.SM_AUDIT_PREFIX + previous);
    }
    Element newEntity = Xml.add(doc, Ns.PROV, "prov:collection");
    newEntity.setAttributeNS(Ns.PROV, "prov:id", newEntityId);
    typed(Xml.add(newEntity, Ns.PROV, "prov:type", "result of record " + action), "xsd:string");
    Xml.add(newEntity, Ns.PROV, "prov:label", newUri);

    for (String previousId : previousEntityIds) {
      Element derived = Xml.add(doc, Ns.PROV, "prov:wasDerivedFrom");
      ref(Xml.add(derived, Ns.PROV, "prov:generatedEntity"), newEntityId);
      ref(Xml.add(derived, Ns.PROV, "prov:usedEntity"), previousId);
      ref(Xml.add(derived, Ns.PROV, "prov:activity"), activityId);
    }

    Element agent = Xml.add(doc, Ns.PROV, "prov:agent");
    agent.setAttributeNS(Ns.PROV, "prov:id", userId);
    typed(Xml.add(agent, Ns.PROV, "prov:type", "foaf:OnlineAccount"), "xsd:QName");
    Xml.add(agent, Ns.FOAF, "foaf:accountName", username);

    Element attributed = Xml.add(doc, Ns.PROV, "prov:wasAttributedTo");
    ref(Xml.add(attributed, Ns.PROV, "prov:entity"), newEntityId);
    ref(Xml.add(attributed, Ns.PROV, "prov:agent"), userId);

    Element generated = Xml.add(doc, Ns.PROV, "prov:wasGeneratedBy");
    ref(Xml.add(generated, Ns.PROV, "prov:entity"), newEntityId);
    ref(Xml.add(generated, Ns.PROV, "prov:activity"), activityId);
    Xml.add(generated, Ns.PROV, "prov:time", ctx.now());

    for (Element attachment : attachments) {
      Xml.append(doc, attachment);
    }

    String uri = "/com.marklogic.smart-mastering/auditing/" + action + "/" + UUID.randomUUID() + ".xml";
    return new Built(uri, doc);
  }

  private static void typed(Element e, String type) {
    e.setAttributeNS(Ns.XSI, "xsi:type", type);
  }

  private static void ref(Element e, String ref) {
    e.setAttributeNS(Ns.PROV, "prov:ref", ref);
  }

  /**
   * merge-impl:generate-audit-attachments: for every surviving value and each of its sources, a
   * prov:entity (property, source, value), a prov:wasDerivedFrom and a prov:wasInfluencedBy naming the
   * algorithm and the options that selected it.
   */
  public static List<Element> attachments(String mergeUri, List<PropertyDef> finalProperties) {
    String generatedEntityId = Ns.SM_AUDIT_PREFIX + mergeUri;
    Document d = Xml.newDocument();
    List<Element> entities = new ArrayList<>();
    List<Element> others = new ArrayList<>();
    Set<String> agentIds = new LinkedHashSet<>();

    for (PropertyDef prop : finalProperties) {
      for (Node value : prop.values()) {
        String type = constructType(prop.name(), prop.path(), prop.nsMap());
        String valueText = HistoryValues.normalizeValueForTracing(value);
        String hash = sha512(valueText);
        String algorithmName = prop.algorithm() == null ? "" : nz(prop.algorithm().name());
        String optionsRef = prop.algorithm() == null ? "" : nz(prop.algorithm().optionsReference());
        String algorithmAgent = "algorithm:" + algorithmName + ";options:" + optionsRef;
        for (Source source : prop.sources()) {
          String usedEntityId = Ns.SM_AUDIT_PREFIX + source.documentUri() + type + hash;

          Element entity = d.createElementNS(Ns.PROV, "prov:entity");
          entity.setAttributeNS(Ns.PROV, "prov:id", usedEntityId);
          Xml.add(entity, Ns.PROV, "prov:type", type);
          Xml.add(entity, Ns.PROV, "prov:label", source.name() + ":" + type);
          Xml.add(entity, Ns.PROV, "prov:location", source.documentUri());
          Xml.add(entity, Ns.PROV, "prov:value", valueText);
          entities.add(entity);

          Element derived = d.createElementNS(Ns.PROV, "prov:wasDerivedFrom");
          ref(Xml.add(derived, Ns.PROV, "prov:generatedEntity"), generatedEntityId);
          ref(Xml.add(derived, Ns.PROV, "prov:usedEntity"), usedEntityId);
          others.add(derived);

          Element influenced = d.createElementNS(Ns.PROV, "prov:wasInfluencedBy");
          ref(Xml.add(influenced, Ns.PROV, "prov:influencee"), usedEntityId);
          ref(Xml.add(influenced, Ns.PROV, "prov:influencer"), algorithmAgent);
          others.add(influenced);
          agentIds.add(algorithmAgent);
        }
      }
    }

    List<Element> out = new ArrayList<>();
    Element hadMember = d.createElementNS(Ns.PROV, "prov:hadMember");
    ref(Xml.add(hadMember, Ns.PROV, "prov:collection"), generatedEntityId);
    for (Element e : entities) {
      hadMember.appendChild(e);
    }
    out.add(hadMember);
    out.addAll(others);
    for (String agentId : agentIds) {
      Element agent = d.createElementNS(Ns.PROV, "prov:softwareAgent");
      agent.setAttributeNS(Ns.PROV, "prov:id", agentId);
      String afterAlgorithm = substringAfter(agentId, "algorithm:");
      Xml.add(agent, Ns.PROV, "prov:label", substringBefore(afterAlgorithm, ";"));
      Xml.add(agent, Ns.PROV, "prov:location", substringAfter(agentId, "options:"));
      out.add(agent);
    }
    return out;
  }

  /**
   * merge-impl:construct-type: the property name as written, or for a path property each step in
   * xdmp:key-from-QName form joined by "/".
   */
  public static String constructType(QName name, String path, Map<String, String> nsMap) {
    if (path == null) {
      return Xml.lexical(name);
    }
    List<String> steps = new ArrayList<>();
    Map<String, String> ns = Xml.withModuleNamespaces(nsMap);
    for (String step : path.split("/")) {
      if (!step.isEmpty()) {
        steps.add(Xml.clark(Xml.resolve(step, ns)));
      }
    }
    return String.join("/", steps);
  }

  /** xdmp:sha512: lowercase hex digest of the UTF-8 bytes. */
  public static String sha512(String s) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(s.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static String substringBefore(String s, String sep) {
    int i = s.indexOf(sep);
    return i < 0 ? "" : s.substring(0, i);
  }

  static String substringAfter(String s, String sep) {
    int i = s.indexOf(sep);
    return i < 0 ? "" : s.substring(i + sep.length());
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }
}
