package org.smartmastering.matching.algorithms;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.apache.commons.codec.language.DoubleMetaphone;

/**
 * Stand-in for spell:suggest($dictionary, $word, <distance-threshold>). MarkLogic's suggestion distance is not
 * published, so this is an approximation: a dictionary word is a suggestion when it shares a double-metaphone key
 * with the input, and its distance is 9 per Levenshtein edit.
 */
public final class SpellSuggest {
  /** spell:suggest returns at most 10 suggestions by default. */
  public static final int MAXIMUM = 10;
  static final int DISTANCE_PER_EDIT = 9;
  private static final DoubleMetaphone METAPHONE = new DoubleMetaphone();

  static {
    METAPHONE.setMaxCodeLen(100);
  }

  private SpellSuggest() {}

  public static List<String> suggest(Collection<String> dictionary, String word, int distanceThreshold) {
    String lower = word.toLowerCase(Locale.ROOT);
    String p = METAPHONE.doubleMetaphone(word, false);
    String a = METAPHONE.doubleMetaphone(word, true);
    record Scored(String word, int distance) {}
    List<Scored> scored = new ArrayList<>();
    for (String candidate : dictionary) {
      String cp = METAPHONE.doubleMetaphone(candidate, false);
      String ca = METAPHONE.doubleMetaphone(candidate, true);
      if (cp == null || p == null || !(cp.equals(p) || cp.equals(a) || ca.equals(p) || ca.equals(a))) continue;
      int edits = levenshtein(lower, candidate.toLowerCase(Locale.ROOT), distanceThreshold / DISTANCE_PER_EDIT);
      if (edits >= 0) scored.add(new Scored(candidate, DISTANCE_PER_EDIT * edits));
    }
    scored.sort(Comparator.comparingInt(Scored::distance).thenComparing(Scored::word));
    return scored.stream().limit(MAXIMUM).map(Scored::word).toList();
  }

  /** The edit distance, or -1 when it is above maxEdits; rows are abandoned once they cannot come back under. */
  static int levenshtein(String s, String t, int maxEdits) {
    if (maxEdits < 0 || Math.abs(s.length() - t.length()) > maxEdits) return -1;
    int[] prev = new int[t.length() + 1];
    for (int j = 0; j <= t.length(); j++) prev[j] = j;
    for (int i = 1; i <= s.length(); i++) {
      int[] cur = new int[t.length() + 1];
      cur[0] = i;
      int best = i;
      for (int j = 1; j <= t.length(); j++) {
        int cost = s.charAt(i - 1) == t.charAt(j - 1) ? 0 : 1;
        cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
        best = Math.min(best, cur[j]);
      }
      if (best > maxEdits) return -1;
      prev = cur;
    }
    return prev[t.length()] <= maxEdits ? prev[t.length()] : -1;
  }
}
