package io.smartmastering.merging.merge;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** merge-impl:objects-equal: compare all keys and values of two JSON-like structures. */
public final class ObjectsEqual {
  private ObjectsEqual() {}

  public static boolean objectsEqual(Map<String, ?> object1, Map<String, ?> object2) {
    return recursive(object1, object2);
  }

  private static boolean recursive(Object o1, Object o2) {
    if (o1 instanceof Map<?, ?> m1) {
      if (!(o2 instanceof Map<?, ?> m2) || m1.size() != m2.size()) {
        return false;
      }
      for (Map.Entry<?, ?> e : m1.entrySet()) {
        if (!recursive(e.getValue(), m2.get(e.getKey()))) {
          return false;
        }
      }
      return true;
    }
    if (o1 instanceof List<?> l1) {
      if (!(o2 instanceof List<?> l2) || l1.size() != l2.size()) {
        return false;
      }
      for (int i = 0; i < l1.size(); i++) {
        if (!recursive(l1.get(i), l2.get(i))) {
          return false;
        }
      }
      return true;
    }
    return Objects.equals(o1, o2);
  }
}
