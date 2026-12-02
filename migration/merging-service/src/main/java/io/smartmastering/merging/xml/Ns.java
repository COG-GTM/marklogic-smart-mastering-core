package io.smartmastering.merging.xml;

/** Namespaces and constants from constants.xqy, base.xqy and auditing/base.xqy. */
public final class Ns {
  private Ns() {}

  public static final String ES = "http://marklogic.com/entity-services";
  public static final String SM = "http://marklogic.com/smart-mastering";
  public static final String MERGING = "http://marklogic.com/smart-mastering/merging";
  public static final String AUDITING = "http://marklogic.com/smart-mastering/auditing";
  public static final String SEM = "http://marklogic.com/semantics";
  public static final String PROV = "http://www.w3.org/ns/prov#";
  public static final String FOAF = "http://xmlns.com/foaf/0.1/";
  public static final String SM_AUDIT_PREFIX = "http://marklogic.com/smart-mastering/auditing#";
  public static final String RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";
  public static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
  public static final String XSD = "http://www.w3.org/2001/XMLSchema";
  public static final String XSI = "http://www.w3.org/2001/XMLSchema-instance";
  public static final String XML = "http://www.w3.org/XML/1998/namespace";
  public static final String XMLNS = "http://www.w3.org/2000/xmlns/";

  public static final String ARCHIVED_COLL = "mdm-archived";
  public static final String AUDITING_COLL = "mdm-auditing";
  public static final String CONTENT_COLL = "mdm-content";
  public static final String MERGED_COLL = "mdm-merged";
  public static final String NOTIFICATION_COLL = "mdm-notification";

  public static final String MERGE_ACTION = "merge";
  public static final String ROLLBACK_ACTION = "rollback";

  public static final String ON_MERGE_EVENT = "on-merge";
  public static final String ON_NO_MATCH = "on-no-match";
  public static final String ON_NOTIFICATION_EVENT = "on-notification";
  public static final String ON_ARCHIVE_EVENT = "on-archive";

  public static final String PRED_MATCH_BLOCK = "http://marklogic.com/smart-mastering/match-block";
  public static final String DEFAULT_GRAPH = "http://marklogic.com/semantics#default-graph";

  public static final String MERGED_DIR = "/com.marklogic.smart-mastering/merged/";
  public static final String MERGING_OPTIONS_DIR = "/com.marklogic.smart-mastering/options/merging/";
  public static final String USAGE_COUNT = "smartmastering.usage.count";
}
