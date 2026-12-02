package schemadiscovery.model;

import java.util.List;

/** Finds the record node inside a document, given the alternative root paths that were decided on. */
public final class RecordLocator {

  public record Located(DocNode record, String rootPath, String failure, String detail) {
    public boolean found() {
      return record != null;
    }
  }

  public static final String NO_RECORD_ROOT = "NO_RECORD_ROOT";
  public static final String MULTIPLE_RECORD_ROOTS = "MULTIPLE_RECORD_ROOTS";

  private RecordLocator() {}

  public static Located locate(DocNode docRoot, List<String> recordRoots) {
    if (recordRoots.isEmpty()) {
      return new Located(docRoot, "/", null, null);
    }
    DocNode found = null;
    String foundPath = null;
    int matches = 0;
    for (String path : recordRoots) {
      List<DocNode> nodes = docRoot.resolve(path);
      matches += nodes.size();
      if (found == null && !nodes.isEmpty()) {
        found = nodes.get(0);
        foundPath = path;
      }
    }
    if (matches == 0) {
      return new Located(null, null, NO_RECORD_ROOT,
          "none of " + recordRoots + " exists; document starts with " + topLevel(docRoot));
    }
    if (matches > 1) {
      return new Located(null, null, MULTIPLE_RECORD_ROOTS,
          matches + " nodes match the record roots " + recordRoots + "; expected exactly one");
    }
    if (found.kind != DocNode.Kind.OBJECT && found.kind != DocNode.Kind.MIXED) {
      return new Located(null, null, NO_RECORD_ROOT,
          foundPath + " exists but is " + found.kind + ", not an object");
    }
    return new Located(found, foundPath, null, null);
  }

  public static String topLevel(DocNode docRoot) {
    StringBuilder sb = new StringBuilder();
    for (DocNode c : docRoot.children) {
      if (!c.name.startsWith("@")) {
        sb.append(sb.length() == 0 ? "/" : ", /").append(c.name);
      }
    }
    return sb.length() == 0 ? "(empty)" : sb.toString();
  }
}
