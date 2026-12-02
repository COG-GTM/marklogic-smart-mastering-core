package schemadiscovery.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Format-neutral document tree. XML and JSON are both parsed into this so one profiler and one
 * extractor can treat them alike while still remembering which format a value came from.
 */
public final class DocNode {

  public enum Kind { OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, NULL, EMPTY, MIXED }

  public final String name;
  public final Kind kind;
  /** Lexical value for scalars; flattened text for MIXED. */
  public final String text;
  /** XML namespace URI of the element, or null for JSON and attributes. */
  public final String namespace;
  public final List<DocNode> children = new ArrayList<>();

  public DocNode(String name, Kind kind, String text, String namespace) {
    this.name = name;
    this.kind = kind;
    this.text = text;
    this.namespace = namespace;
  }

  public boolean isScalar() {
    return kind == Kind.STRING || kind == Kind.NUMBER || kind == Kind.BOOLEAN;
  }

  public boolean isAbsentValue() {
    return kind == Kind.NULL || kind == Kind.EMPTY;
  }

  public List<DocNode> childrenNamed(String childName) {
    List<DocNode> out = new ArrayList<>();
    for (DocNode c : children) {
      if (c.name.equals(childName)) {
        out.add(c);
      }
    }
    return out;
  }

  /**
   * Resolves a slash-separated path of names below this node. JSON arrays are transparent: a path
   * step that lands on an array continues into each of its items.
   */
  /** The node itself, or the non-array items of an array at any nesting depth. */
  private static List<DocNode> items(DocNode n) {
    if (n.kind != Kind.ARRAY) {
      return List.of(n);
    }
    List<DocNode> out = new ArrayList<>();
    n.children.forEach(c -> out.addAll(items(c)));
    return out;
  }

  public List<DocNode> resolve(String relativePath) {
    List<DocNode> current = List.of(this);
    for (String step : relativePath.split("/")) {
      if (step.isEmpty()) {
        continue;
      }
      List<DocNode> next = new ArrayList<>();
      for (DocNode n : current) {
        for (DocNode container : items(n)) {
          next.addAll(container.childrenNamed(step));
        }
      }
      current = next;
    }
    return current;
  }
}
