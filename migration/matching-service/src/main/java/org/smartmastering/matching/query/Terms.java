package org.smartmastering.matching.query;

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

  /** fn:number: null when the text is not a number. */
  public static Double number(String text) {
    String t = text == null ? "" : text.strip();
    if (t.equals("INF")) return Double.POSITIVE_INFINITY;
    if (t.equals("-INF")) return Double.NEGATIVE_INFINITY;
    if (!t.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?")) return null;
    return Double.parseDouble(t);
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

  /** Wildcard match where * is any run of characters and ? is exactly one. */
  public static boolean wildcardMatch(String pattern, String value) {
    StringBuilder re = new StringBuilder();
    for (char c : pattern.toCharArray()) {
      if (c == '*') re.append(".*");
      else if (c == '?') re.append('.');
      else re.append(java.util.regex.Pattern.quote(String.valueOf(c)));
    }
    return value.matches(re.toString());
  }

  public static String rangeKey(IndexReference.Comparison comparison, String value) {
    return switch (comparison) {
      case CASE_AND_DIACRITIC_INSENSITIVE -> s1Key(value);
      case CASE_INSENSITIVE -> lowerKey(value);
      default -> value;
    };
  }

  public static List<Double> numbers(List<String> texts) {
    List<Double> out = new ArrayList<>();
    for (String t : texts) {
      Double d = number(t);
      if (d != null) out.add(d);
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
