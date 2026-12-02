package io.smartmastering.merging.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.namespace.QName;
import org.w3c.dom.Node;

/**
 * The map:map built by property-definition.xqy / merge-impl:wrap-revision-info: a property name, its
 * value(s), the sources they came from, and optional path, namespace map and algorithm information.
 */
public final class PropertyDef {
  private QName name;
  private List<Node> values = new ArrayList<>();
  private List<Source> sources = new ArrayList<>();
  private String path;
  private Map<String, String> nsMap;
  private AlgorithmInfo algorithm;
  private Boolean retainArray;

  public PropertyDef() {}

  public PropertyDef(QName name, Node value, List<Source> sources) {
    this.name = name;
    if (value != null) {
      this.values.add(value);
    }
    this.sources = new ArrayList<>(sources);
  }

  /** Shallow copy, as map:new(($prop, ...)) does. */
  public PropertyDef copy() {
    PropertyDef p = new PropertyDef();
    p.name = name;
    p.values = new ArrayList<>(values);
    p.sources = new ArrayList<>(sources);
    p.path = path;
    p.nsMap = nsMap == null ? null : new LinkedHashMap<>(nsMap);
    p.algorithm = algorithm;
    p.retainArray = retainArray;
    return p;
  }

  public QName name() {
    return name;
  }

  public PropertyDef withName(QName name) {
    this.name = name;
    return this;
  }

  public List<Node> values() {
    return values;
  }

  public Node value() {
    return values.isEmpty() ? null : values.get(0);
  }

  public PropertyDef withValues(List<? extends Node> values) {
    this.values = new ArrayList<>(values);
    return this;
  }

  public List<Source> sources() {
    return sources;
  }

  public PropertyDef withSources(List<Source> sources) {
    this.sources = new ArrayList<>(sources);
    return this;
  }

  public String path() {
    return path;
  }

  public PropertyDef withPath(String path, Map<String, String> nsMap) {
    this.path = path;
    this.nsMap = nsMap;
    return this;
  }

  public Map<String, String> nsMap() {
    return nsMap;
  }

  public AlgorithmInfo algorithm() {
    return algorithm;
  }

  public PropertyDef withAlgorithm(AlgorithmInfo algorithm) {
    this.algorithm = algorithm;
    return this;
  }

  public Boolean retainArray() {
    return retainArray;
  }

  public PropertyDef withRetainArray(Boolean retainArray) {
    this.retainArray = retainArray;
    return this;
  }
}
