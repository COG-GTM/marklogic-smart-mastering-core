package schemadiscovery.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.Extractor;

/** JSON Schema (2020-12) of one record as the API returns it, generated from the data dictionary. */
public final class JsonSchemaGenerator {

  private static final ObjectMapper JSON = new ObjectMapper();

  private JsonSchemaGenerator() {}

  public static ObjectNode generate(DataDictionary.Dictionary dictionary, Decisions.Entity entity) {
    ObjectNode schema = JSON.createObjectNode();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("$id", "urn:schema-discovery:" + dictionary.corpus() + ":" + entity.entity());
    schema.put("title", entity.entity());
    schema.put("description", (dictionary.synthetic() ? "SYNTHETIC corpus. " : "")
        + (entity.description() == null ? "" : entity.description()));
    schema.put("type", "object");
    schema.put("additionalProperties", false);
    ArrayNode required = schema.putArray("required");
    ObjectNode props = schema.putObject("properties");

    for (String fixed : new String[] {"doc_id", "doc_uri", "source_format", "record_root"}) {
      required.add(fixed);
    }
    props.putObject("doc_id").put("type", "string").put("description", "stable identifier of the source document");
    props.putObject("doc_uri").put("type", "string").put("description", "path of the source document in the corpus");
    props.putObject("source_format").put("type", "string").putArray("enum").add("XML").add("JSON");
    props.putObject("record_root").put("type", "string")
        .put("description", "path inside the source document where the record was found");

    ObjectNode variable = JSON.createObjectNode().put("type", "object")
        .put("description", "variable parts, stored as found; see the data dictionary for the observed variants");
    ObjectNode variableProps = variable.putObject("properties");
    ObjectNode fulltext = JSON.createObjectNode().put("type", "object").put("additionalProperties", false)
        .put("description", "unstructured text, also indexed for full-text search");
    ObjectNode fulltextProps = fulltext.putObject("properties");

    for (DataDictionary.Row row : dictionary.rows()) {
      Decisions.Field field = fieldOf(entity, row);
      if (field == null) {
        continue;
      }
      ObjectNode p;
      switch (field.role()) {
        case Decisions.COLUMN -> {
          p = props.putObject(field.name());
          required.add(field.name());
          typeOf(p, row);
          if (field.type().equals(Decisions.DATE)) {
            p.put("format", "date");
          }
        }
        case Decisions.FULLTEXT -> {
          p = fulltextProps.putObject(field.name());
          p.put("type", "array").putObject("items").put("type", "string");
        }
        default -> {
          p = variableProps.putObject(field.name());
          typeOf(p, row);
        }
      }
      annotate(p, row);
    }
    variableProps.putObject(Extractor.UNMAPPED).put("type", "object")
        .put("description", "everything under the record root that no decision covers, as found");
    required.add("variable").add("fulltext");
    props.set("variable", variable);
    props.set("fulltext", fulltext);
    return schema;
  }

  private static Decisions.Field fieldOf(Decisions.Entity entity, DataDictionary.Row row) {
    String name = row.field().substring(row.field().indexOf('.') + 1);
    Decisions.Field f = entity.field(name);
    return f != null && f.paths().equals(row.sourcePaths()) ? f : null;
  }

  private static void typeOf(ObjectNode p, DataDictionary.Row row) {
    if (row.jsonTypes().size() == 1) {
      p.put("type", row.jsonTypes().get(0));
    } else {
      ArrayNode types = p.putArray("type");
      row.jsonTypes().forEach(types::add);
    }
  }

  private static void annotate(ObjectNode p, DataDictionary.Row row) {
    p.put("description", row.decision());
    ArrayNode paths = p.putArray("x-source-paths");
    row.sourcePaths().forEach(paths::add);
    p.put("x-presence-rate", row.presenceRate());
    p.put("x-classification", row.classification());
    p.put("x-trust", row.trust());
    ArrayNode amb = p.putArray("x-known-ambiguities");
    row.ambiguities().stream().map(DataDictionary.Note::code).distinct().forEach(amb::add);
  }
}
