package schemadiscovery.decide;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * The reviewed answer to "what do we do with each field". The profiler proposes a draft; a person
 * edits it; extraction and the consumer contract are both generated from this one file.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Decisions(String corpus, List<Entity> entities) {

  /** Names every entity table already uses; a decision may not reuse them. */
  public static final Set<String> RESERVED =
      Set.of("doc_id", "doc_uri", "source_format", "record_root", "variable", "fulltext");

  public static final String COLUMN = "column";
  public static final String JSONB = "jsonb";
  public static final String FULLTEXT = "fulltext";

  public static final String TEXT = "text";
  public static final String INTEGER = "integer";
  public static final String DECIMAL = "decimal";
  public static final String DATE = "date";

  /** Date format names a "date" column may accept. */
  public static final String SLASH_UNAMBIGUOUS = "slash-unambiguous";

  private static final Set<String> ROLES = Set.of(COLUMN, JSONB, FULLTEXT);
  private static final Set<String> TYPES = Set.of(TEXT, INTEGER, DECIMAL, DATE);

  public Entity entity(String name) {
    return entities.stream().filter(e -> e.entity().equals(name)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("no entity named " + name));
  }

  /** @param collection the profiled collection this entity is loaded from */
  @JsonIgnoreProperties(ignoreUnknown = true)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Entity(String entity, String collection, String description, List<Field> fields) {

    public String table() {
      return "sd_" + entity;
    }

    public List<Field> fieldsWithRole(String role) {
      return fields.stream().filter(f -> f.role().equals(role)).toList();
    }

    public Field field(String name) {
      return fields.stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
    }
  }

  /**
   * @param name column name, or key inside the variable / fulltext JSONB
   * @param paths alternative source paths; relative to the record root unless they start with "/"
   * @param role column, jsonb or fulltext
   * @param type for columns: text, integer, decimal or date
   * @param dateFormats for date columns: accepted formats; anything else is rejected
   * @param rationale why this decision was made, in the reviewer's words
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Field(String name, List<String> paths, String role, String type, Boolean required,
                      List<String> dateFormats, String rationale) {

    public boolean isRequired() {
      return Boolean.TRUE.equals(required);
    }
  }

  public static Decisions read(Path file) {
    try {
      Decisions d = new ObjectMapper().readValue(file.toFile(), Decisions.class);
      d.validate();
      return d;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public void validate() {
    for (Entity e : entities) {
      requireIdentifier(e.entity());
      Set<String> names = new java.util.HashSet<>(RESERVED);
      for (Field f : e.fields()) {
        requireIdentifier(f.name());
        if (!names.add(f.name())) {
          throw new IllegalArgumentException(e.entity() + ": duplicate or reserved field name " + f.name());
        }
        if (!ROLES.contains(f.role())) {
          throw new IllegalArgumentException(e.entity() + "." + f.name() + ": unknown role " + f.role());
        }
        if (f.role().equals(COLUMN) && !TYPES.contains(f.type())) {
          throw new IllegalArgumentException(e.entity() + "." + f.name() + ": unknown column type " + f.type());
        }
        if (!f.role().equals(COLUMN) && f.isRequired()) {
          // only columns are checked for presence; a required flag elsewhere would be an unkept promise
          throw new IllegalArgumentException(e.entity() + "." + f.name() + ": only a column can be required");
        }
        if (f.paths() == null || f.paths().isEmpty()) {
          throw new IllegalArgumentException(e.entity() + "." + f.name() + ": no source path");
        }
      }
    }
  }

  /** Names end up in DDL, so they are restricted rather than quoted. */
  private static void requireIdentifier(String name) {
    if (name == null || !name.matches("[a-z][a-z0-9_]{0,40}")) {
      throw new IllegalArgumentException("not a safe lower_snake_case identifier: " + name);
    }
  }
}
