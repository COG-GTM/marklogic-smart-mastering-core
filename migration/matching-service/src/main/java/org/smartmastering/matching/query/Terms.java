package org.smartmastering.matching.query;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.smartmastering.matching.content.ContentDocument;

/**
 * Value normalization shared by the OpenSearch indexer, the OpenSearch query builder and the in-memory evaluator,
 * so that all three agree on what "equal" means.
 */
public final class Terms {
  private Terms() {}

  /** Key for "case-insensitive" value queries: whitespace runs collapsed, lower-cased. */
  public static String valueKey(String text) {
    return ContentDocument.normalizeSpace(text).toLowerCase(Locale.ROOT);
  }

  /** Key for a strength-1 collation: lower-cased with diacritics removed. */
  public static String s1Key(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
  }

  public static String lowerKey(String text) {
    return text.toLowerCase(Locale.ROOT);
  }

  static final int MAX_NUMBER_CHARS = 1_000;

  /**
   * Canonical key of a numeric value, null when the text is not a number. Two texts have the same key exactly
   * when they denote the same number ("1.0" and "1"), without the rounding a double would apply to large
   * integers.
   */
  public static String numberKey(String text) {
    String t = text == null ? "" : text.strip();
    if (t.equals("INF") || t.equals("-INF")) return t;
    // Longer digit strings are compared as text: converting them costs time quadratic in their length.
    if (t.length() > MAX_NUMBER_CHARS) return null;
    if (!t.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?")) return null;
    BigDecimal d;
    try {
      d = new BigDecimal(t);
    } catch (NumberFormatException e) {
      return null;
    }
    if (d.signum() == 0) return "0";
    d = d.stripTrailingZeros();
    // Plain notation for ordinary numbers; huge exponents stay in scientific notation to keep the key short.
    return Math.abs(d.scale()) <= 30 ? d.toPlainString() : d.toString();
  }

  /** "castable as xs:boolean" followed by xs:boolean(): null when not castable. */
  public static Boolean bool(String text) {
    return switch (text == null ? "" : text.strip()) {
      case "true", "1" -> Boolean.TRUE;
      case "false", "0" -> Boolean.FALSE;
      default -> null;
    };
  }

  public static boolean hasWildcard(String key) {
    return key.indexOf('*') >= 0 || key.indexOf('?') >= 0;
  }

  /** Wildcard match where * is any run of characters and ? is exactly one. Linear, no backtracking blow-up. */
  public static boolean wildcardMatch(String pattern, String value) {
    int p = 0;
    int v = 0;
    int star = -1;
    int resume = 0;
    while (v < value.length()) {
      if (p < pattern.length() && pattern.charAt(p) == '*') {
        star = p++;
        resume = v;
      } else if (p < pattern.length() && (pattern.charAt(p) == '?' || pattern.charAt(p) == value.charAt(v))) {
        p++;
        v++;
      } else if (star >= 0) {
        p = star + 1;
        v = ++resume;
      } else {
        return false;
      }
    }
    while (p < pattern.length() && pattern.charAt(p) == '*') p++;
    return p == pattern.length();
  }

  public static String rangeKey(IndexReference.Comparison comparison, String value) {
    return switch (comparison) {
      case CASE_AND_DIACRITIC_INSENSITIVE -> s1Key(value);
      case CASE_INSENSITIVE -> lowerKey(value);
      default -> value;
    };
  }

  public static List<String> numberKeys(List<String> texts) {
    List<String> out = new ArrayList<>();
    for (String t : texts) {
      String k = numberKey(t);
      if (k != null) out.add(k);
    }
    return out;
  }

  public static List<Boolean> booleans(List<String> texts) {
    List<Boolean> out = new ArrayList<>();
    for (String t : texts) {
      Boolean b = bool(t);
      if (b != null) out.add(b);
    }
    return out;
  }
}
