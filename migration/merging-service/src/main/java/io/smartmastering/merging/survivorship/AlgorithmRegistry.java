package io.smartmastering.merging.survivorship;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Replaces fun-ext:function-lookup / xdmp:function. MarkLogic loads the function named by
 * (@function, @namespace, @at) from the modules database at run time; here a custom function must be
 * registered as Java code under the same three values.
 */
@Component
public class AlgorithmRegistry {
  private final Map<String, MergeAlgorithm> merge = new ConcurrentHashMap<>();
  private final Map<String, TripleMergeAlgorithm> triples = new ConcurrentHashMap<>();

  public AlgorithmRegistry() {
    merge.put(key("standard", "", ""), StandardAlgorithm::standard);
    merge.put(key("name", "", ""), StandardAlgorithm::standard);
  }

  private static String key(String function, String namespace, String at) {
    return nz(at) + "|" + nz(namespace) + "|" + nz(function);
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }

  public void register(String function, String namespace, String at, MergeAlgorithm algorithm) {
    merge.put(key(function, namespace, at), algorithm);
  }

  public void registerTriples(String function, String namespace, String at, TripleMergeAlgorithm algorithm) {
    triples.put(key(function, namespace, at), algorithm);
  }

  /**
   * @return the algorithm, or null when no module location is given and the name is not a built-in
   *     (the caller then falls back to the standard algorithm, as the XQuery does)
   */
  public MergeAlgorithm lookup(String function, String namespace, String at) {
    if (!nz(at).isEmpty()) {
      MergeAlgorithm a = merge.get(key(function, namespace, at));
      if (a == null) {
        throw new IllegalStateException("No merge algorithm registered for function '" + function + "' in namespace '"
            + nz(namespace) + "' at '" + at + "'");
      }
      return a;
    }
    return merge.get(key(nz(function).isEmpty() ? "standard" : function, "", ""));
  }

  /** @return the registered triple merge function, or null for the built-in standard-triples */
  public TripleMergeAlgorithm lookupTriples(String function, String namespace, String at) {
    if (!nz(at).isEmpty()) {
      TripleMergeAlgorithm a = triples.get(key(function, namespace, at));
      if (a == null) {
        throw new IllegalStateException("No triple merge algorithm registered for function '" + function
            + "' in namespace '" + nz(namespace) + "' at '" + at + "'");
      }
      return a;
    }
    if (nz(function).isEmpty() || function.equals("standard-triples")) {
      return null;
    }
    throw new IllegalStateException("Unknown triple merge function '" + function + "'");
  }
}
