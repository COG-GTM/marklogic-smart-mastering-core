package org.smartmastering.matching.query;

import java.util.Set;
import org.smartmastering.matching.content.ContentDocument;

/**
 * Replaces a cts:reference (element or JSON property range index reference). There is no range index in the new
 * stack: the reference only selects which named values are compared and how (scalar type and collation).
 */
public record IndexReference(Kind kind, String namespace, String localname, String scalarType, String collation,
                             boolean nullable) {
  public enum Kind { ELEMENT, JSON_PROPERTY }

  /** How values are compared for equality. */
  public enum Comparison { NUMERIC, CASE_AND_DIACRITIC_INSENSITIVE, CASE_INSENSITIVE, EXACT }

  private static final Set<String> NUMERIC =
      Set.of("int", "unsignedInt", "long", "unsignedLong", "float", "double", "decimal");

  public String name() {
    return ContentDocument.clark(kind == Kind.ELEMENT ? namespace : "", localname);
  }

  public Comparison comparison() {
    if (NUMERIC.contains(scalarType)) return Comparison.NUMERIC;
    if ("string".equals(scalarType) && collation != null) {
      // MarkLogic collation URIs carry the strength as a path step: /S1 ignores case and diacritics, /S2 ignores case.
      if (hasStep("/S1")) return Comparison.CASE_AND_DIACRITIC_INSENSITIVE;
      if (hasStep("/S2")) return Comparison.CASE_INSENSITIVE;
    }
    return Comparison.EXACT;
  }

  private boolean hasStep(String step) {
    return collation.endsWith(step) || collation.contains(step + "/");
  }
}
