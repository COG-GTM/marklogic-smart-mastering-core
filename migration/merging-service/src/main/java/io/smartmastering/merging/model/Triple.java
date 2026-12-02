package io.smartmastering.merging.model;

/** A sem:triple. The object is an IRI or a literal with an optional datatype or language. */
public record Triple(String subject, String predicate, String object, boolean objectIsIri, String datatype, String lang) {

  public static Triple iri(String subject, String predicate, String objectIri) {
    return new Triple(subject, predicate, objectIri, true, null, null);
  }

  public static Triple literal(String subject, String predicate, String value, String datatype) {
    return new Triple(subject, predicate, value, false, datatype, null);
  }

  public static Triple string(String subject, String predicate, String value) {
    return literal(subject, predicate, value, "http://www.w3.org/2001/XMLSchema#string");
  }
}
