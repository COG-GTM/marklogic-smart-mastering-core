package schemadiscovery.profile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** Which files make up a corpus and how they group into collections. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CorpusConfig(String corpus, boolean synthetic, String description, String base,
                           List<Collection> collections) {

  /**
   * @param include glob patterns relative to the corpus base directory
   * @param recordRoots alternative absolute paths of the record node; empty means "whole document"
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Collection(String name, List<String> include, List<String> exclude, List<String> recordRoots) {
    public Collection {
      include = include == null ? List.of() : include;
      exclude = exclude == null ? List.of() : exclude;
      recordRoots = recordRoots == null ? List.of() : recordRoots;
    }
  }
}
