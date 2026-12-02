package io.smartmastering.merging.web;

import java.util.ArrayList;
import java.util.List;
import org.springframework.util.MultiValueMap;

/** Resource extension parameters arrive as rs:{name}; the bare name is accepted too. */
final class Params {
  private Params() {}

  static List<String> all(MultiValueMap<String, String> params, String name) {
    List<String> out = new ArrayList<>();
    for (String key : new String[] {"rs:" + name, name}) {
      List<String> values = params.get(key);
      if (values != null) {
        out.addAll(values);
      }
    }
    return out;
  }

  static String first(MultiValueMap<String, String> params, String name) {
    List<String> values = all(params, name);
    return values.isEmpty() ? null : values.get(0);
  }
}
