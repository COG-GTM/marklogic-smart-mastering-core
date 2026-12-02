package schemadiscovery.extract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import schemadiscovery.decide.Decisions;
import schemadiscovery.model.DocNode;
import schemadiscovery.model.DocParser;
import schemadiscovery.model.RecordLocator;
import schemadiscovery.model.ValueTyper;
import schemadiscovery.profile.SourceDoc;

/**
 * Applies the decisions to one document. The result is either a record that fits, or the complete
 * list of reasons it does not. A value is only accepted when the conversion is lossless; anything
 * else is a reject, never a guess.
 */
public final class Extractor {

  public static final String PARSE_ERROR = "PARSE_ERROR";
  public static final String MISSING_REQUIRED = "MISSING_REQUIRED";
  public static final String AMBIGUOUS_SOURCE = "AMBIGUOUS_SOURCE";
  public static final String CARDINALITY = "CARDINALITY";
  public static final String SHAPE_MISMATCH = "SHAPE_MISMATCH";
  public static final String TYPE_MISMATCH = "TYPE_MISMATCH";
  public static final String AMBIGUOUS_DATE = "AMBIGUOUS_DATE";
  public static final String UNSUPPORTED_DATE_FORMAT = "UNSUPPORTED_DATE_FORMAT";

  public static final String UNSUPPORTED_CHARACTER = "UNSUPPORTED_CHARACTER";

  public static final String UNMAPPED = "_unmapped";

  private static final JsonNodeFactory JSON = JsonNodeFactory.withExactBigDecimals(true);
  private static final int OFFENDING_VALUE_LENGTH = 200;

  public record Reject(String reasonCode, String field, String sourcePath, String offendingValue, String detail) {}

  /** @param columns column name to Long, BigDecimal, LocalDate, String or null, in decision order */
  public record Extracted(String recordRoot, Map<String, Object> columns, ObjectNode variable, ObjectNode fulltext) {}

  public record Result(SourceDoc doc, Extracted record, List<Reject> rejects) {
    public boolean loaded() {
      return record != null;
    }
  }

  private Extractor() {}

  public static Result extract(SourceDoc doc, Decisions.Entity entity, List<String> recordRoots) {
    DocNode root;
    try {
      root = DocParser.parse(doc.bytes(), doc.format());
    } catch (DocParser.DocParseException e) {
      return rejected(doc, new Reject(PARSE_ERROR, null, null, null, e.getMessage()));
    }
    if (containsNul(root)) {
      return rejected(doc, new Reject(UNSUPPORTED_CHARACTER, null, null, null,
          "contains the character U+0000, which PostgreSQL text and JSONB cannot store"));
    }
    RecordLocator.Located located = RecordLocator.locate(root, recordRoots);
    if (!located.found()) {
      return rejected(doc, new Reject(located.failure(), null, null, null, located.detail()));
    }
    DocNode record = located.record();

    List<Reject> rejects = new ArrayList<>();
    Set<DocNode> consumed = Collections.newSetFromMap(new IdentityHashMap<>());
    Map<String, Object> columns = new LinkedHashMap<>();
    ObjectNode variable = JSON.objectNode();
    ObjectNode fulltext = JSON.objectNode();

    for (Decisions.Field field : entity.fields()) {
      String usedPath = null;
      List<DocNode> nodes = List.of();
      List<String> present = new ArrayList<>();
      for (String path : field.paths()) {
        List<DocNode> found = path.startsWith("/") ? root.resolve(path) : record.resolve(path);
        if (!found.isEmpty()) {
          present.add(path);
          if (usedPath == null) {
            usedPath = path;
            nodes = found;
          }
        }
      }
      if (present.size() > 1) {
        rejects.add(new Reject(AMBIGUOUS_SOURCE, field.name(), String.join(" | ", present), null,
            "more than one of the alternative source paths is present; cannot tell which one wins"));
        continue;
      }
      consumed.addAll(nodes);
      switch (field.role()) {
        case Decisions.COLUMN -> columns.put(field.name(), column(field, usedPath, nodes, rejects));
        case Decisions.FULLTEXT -> {
          ArrayNode texts = fullText(field, usedPath, nodes, rejects);
          if (!texts.isEmpty()) {
            fulltext.set(field.name(), texts);
          }
        }
        default -> {
          if (nodes.size() == 1) {
            variable.set(field.name(), toJson(nodes.get(0), Set.of()));
          } else if (nodes.size() > 1) {
            ArrayNode all = variable.putArray(field.name());
            nodes.forEach(n -> all.add(toJson(n, Set.of())));
          }
        }
      }
    }
    if (!rejects.isEmpty()) {
      return new Result(doc, null, rejects);
    }
    JsonNode unmapped = toJson(record, consumed);
    if (unmapped != null && !unmapped.isEmpty()) {
      variable.set(UNMAPPED, unmapped);
    }
    return new Result(doc, new Extracted(located.rootPath(), columns, variable, fulltext), List.of());
  }

  private static boolean containsNul(DocNode n) {
    if (n.name.indexOf('\u0000') >= 0 || (n.text != null && n.text.indexOf('\u0000') >= 0)) {
      return true;
    }
    return n.children.stream().anyMatch(Extractor::containsNul);
  }

  private static Result rejected(SourceDoc doc, Reject reject) {
    return new Result(doc, null, List.of(reject));
  }

  private static Object column(Decisions.Field field, String path, List<DocNode> found, List<Reject> rejects) {
    List<DocNode> nodes = expandArrays(found);
    if (nodes.size() > 1) {
      rejects.add(new Reject(CARDINALITY, field.name(), path, nodes.size() + " values",
          "a single-valued column was decided, but the document carries " + nodes.size() + " values"));
      return null;
    }
    DocNode n = nodes.isEmpty() ? null : nodes.get(0);
    if (n == null || n.isAbsentValue()) {
      if (field.isRequired()) {
        rejects.add(new Reject(MISSING_REQUIRED, field.name(), String.join(" | ", field.paths()), null,
            n == null ? "required field is absent" : "required field is present but null or empty"));
      }
      return null;
    }
    if (!n.isScalar()) {
      rejects.add(new Reject(SHAPE_MISMATCH, field.name(), path, describe(n),
          "expected a single " + field.type() + " value, found " + n.kind.name().toLowerCase()));
      return null;
    }
    String v = n.text.strip();
    boolean number = n.kind == DocNode.Kind.NUMBER;
    boolean string = n.kind == DocNode.Kind.STRING;
    try {
      switch (field.type()) {
        case Decisions.TEXT:
          if (string || number) {
            return string ? n.text : v;
          }
          break;
        case Decisions.INTEGER:
          if ((number || string) && v.matches("-?(0|[1-9]\\d*)")) {
            return Long.parseLong(v);
          }
          break;
        case Decisions.DECIMAL:
          if (number || (string && v.matches("-?(0|[1-9]\\d*)(\\.\\d+)?"))) {
            return new BigDecimal(v);
          }
          break;
        case Decisions.DATE:
          if (string) {
            return date(field, path, v, rejects);
          }
          break;
        default:
          throw new IllegalStateException("unknown column type " + field.type());
      }
    } catch (NumberFormatException e) {
      // falls through to TYPE_MISMATCH
    }
    rejects.add(new Reject(TYPE_MISMATCH, field.name(), path, describe(n),
        "not a lossless " + field.type() + ": " + n.kind.name().toLowerCase() + " value " + describe(n)));
    return null;
  }

  private static LocalDate date(Decisions.Field field, String path, String v, List<Reject> rejects) {
    List<String> accepted = field.dateFormats() == null ? List.of(ValueTyper.ISO_DATE) : field.dateFormats();
    for (String format : accepted) {
      Optional<LocalDate> parsed = format.equals(Decisions.SLASH_UNAMBIGUOUS)
          ? ValueTyper.parseUnambiguousSlash(v) : ValueTyper.parseDate(v, format);
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    ValueTyper.Typed typed = ValueTyper.type(v);
    if (ValueTyper.slashOrder(v) == ValueTyper.SlashOrder.AMBIGUOUS) {
      rejects.add(new Reject(AMBIGUOUS_DATE, field.name(), path, v,
          "valid both as month/day and as day/month; the corpus contains both orders, so neither is assumed"));
    } else if (typed.logicalType().equals(ValueTyper.DATE)) {
      rejects.add(new Reject(UNSUPPORTED_DATE_FORMAT, field.name(), path, v,
          "looks like a " + typed.format() + " date, which is not among the accepted formats " + accepted));
    } else {
      rejects.add(new Reject(TYPE_MISMATCH, field.name(), path, v,
          "not a date in any accepted format " + accepted));
    }
    return null;
  }

  private static ArrayNode fullText(Decisions.Field field, String path, List<DocNode> found, List<Reject> rejects) {
    ArrayNode out = JSON.arrayNode();
    for (DocNode n : expandArrays(found)) {
      if (n.isAbsentValue()) {
        continue;
      }
      if (n.kind == DocNode.Kind.STRING || n.kind == DocNode.Kind.MIXED) {
        out.add(n.text);
        continue;
      }
      List<DocNode> text = n.kind == DocNode.Kind.OBJECT ? n.childrenNamed("#text") : List.of();
      if (text.size() == 1 && text.get(0).kind == DocNode.Kind.STRING) {
        out.add(text.get(0).text);
      } else {
        rejects.add(new Reject(SHAPE_MISMATCH, field.name(), path, describe(n),
            "expected text, found " + n.kind.name().toLowerCase()));
      }
    }
    return out;
  }

  private static List<DocNode> expandArrays(List<DocNode> nodes) {
    List<DocNode> out = new ArrayList<>();
    for (DocNode n : nodes) {
      if (n.kind == DocNode.Kind.ARRAY) {
        out.addAll(expandArrays(n.children));
      } else {
        out.add(n);
      }
    }
    return out;
  }

  /**
   * JSON rendering of a subtree for the JSONB column, leaving out consumed nodes. XML has no arrays
   * or types, so repeated elements become arrays and every XML leaf stays a string. Returns null when
   * the node itself was consumed, or held children that were all consumed.
   */
  static JsonNode toJson(DocNode n, Set<DocNode> consumed) {
    if (consumed.contains(n)) {
      return null;
    }
    switch (n.kind) {
      case STRING:
        return JSON.textNode(n.text);
      case NUMBER:
        return JSON.numberNode(new BigDecimal(n.text));
      case BOOLEAN:
        return JSON.booleanNode(Boolean.parseBoolean(n.text));
      case NULL:
        return JSON.nullNode();
      case EMPTY:
        return n.text == null ? JSON.nullNode() : JSON.textNode(n.text);
      case ARRAY: {
        ArrayNode a = JSON.arrayNode();
        for (DocNode item : n.children) {
          JsonNode j = toJson(item, consumed);
          if (j != null) {
            a.add(j);
          }
        }
        return a;
      }
      default: {
        ObjectNode o = JSON.objectNode();
        if (n.kind == DocNode.Kind.MIXED) {
          o.put("#text", n.text);
        }
        Map<String, List<JsonNode>> byName = new LinkedHashMap<>();
        for (DocNode c : n.children) {
          JsonNode j = toJson(c, consumed);
          if (j != null) {
            byName.computeIfAbsent(c.name, k -> new ArrayList<>()).add(j);
          }
        }
        byName.forEach((name, values) -> {
          if (values.size() == 1) {
            o.set(name, values.get(0));
          } else {
            o.putArray(name).addAll(values);
          }
        });
        return o.isEmpty() && !n.children.isEmpty() ? null : o;
      }
    }
  }

  private static String describe(DocNode n) {
    String s = switch (n.kind) {
      case OBJECT -> "{" + String.join(", ", n.children.stream().map(c -> c.name).distinct().toList()) + "}";
      case ARRAY -> "[array of " + n.children.size() + "]";
      case NULL, EMPTY -> "null";
      default -> n.text;
    };
    return s.length() <= OFFENDING_VALUE_LENGTH ? s : s.substring(0, OFFENDING_VALUE_LENGTH) + "...";
  }
}
