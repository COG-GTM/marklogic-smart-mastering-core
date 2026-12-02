package schemadiscovery.profile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

/** The profiler's machine-readable output. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProfileReport(String corpus, boolean synthetic, String description,
                            List<CollectionProfile> collections) {

  public static final String STRUCTURED = "structured";
  public static final String SEMI_STRUCTURED = "semi-structured";
  public static final String UNSTRUCTURED = "unstructured";

  public CollectionProfile collection(String name) {
    return collections.stream().filter(c -> c.name().equals(name)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("no profiled collection named " + name));
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record CollectionProfile(String name, int documents, Map<String, Integer> documentsByFormat,
                                  int duplicateContentDocuments,
                                  List<String> recordRoots, int recordsProfiled,
                                  Map<String, Integer> recordsByFormat,
                                  List<RootShape> rootShapes, List<Skipped> notProfiled,
                                  Map<String, Integer> fieldsByClassification,
                                  Map<String, Integer> ambiguitiesByCode, List<FieldProfile> fields) {

    public FieldProfile field(String path) {
      return fields.stream().filter(f -> f.path().equals(path)).findFirst().orElse(null);
    }
  }

  /** Top-level shape of the documents: which root element or key they start with. */
  public record RootShape(String root, String format, int documents, String example) {}

  /** A document that could not be profiled as a record, and why. */
  public record Skipped(String uri, String reason, String detail) {}

  /**
   * @param path relative to the record root, or absolute (leading "/") for content outside it
   * @param container true when the path only ever holds nested objects
   * @param presenceRate documentsPresent / records profiled
   * @param cardinality values per record: "1", "0..1", "1..n" or "0..n"
   * @param jsonArrayDocuments documents where the value is a JSON array
   * @param types observed type label to number of occurrences
   * @param formats value format (date format or character shape) to number of occurrences
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record FieldProfile(String path, String classification, boolean container, int documentsPresent,
                             double presenceRate, String cardinality, int occurrences,
                             int jsonArrayDocuments,
                             Map<String, Integer> types, Map<String, Map<String, Integer>> typesByFormat,
                             Map<String, Integer> formats, int distinctValues, boolean distinctValuesCapped,
                             Integer minLength, Integer maxLength, List<String> examples,
                             List<String> namespaces, List<Ambiguity> ambiguities) {

    public boolean has(String code) {
      return ambiguities.stream().anyMatch(a -> a.code().equals(code));
    }

    public Ambiguity ambiguity(String code) {
      return ambiguities.stream().filter(a -> a.code().equals(code)).findFirst().orElse(null);
    }
  }

  /** @param severity WARN = a decision is needed before typing the field; INFO = worth knowing */
  public record Ambiguity(String code, String severity, String detail, List<Evidence> evidence) {}

  public record Evidence(String uri, String value) {}
}
