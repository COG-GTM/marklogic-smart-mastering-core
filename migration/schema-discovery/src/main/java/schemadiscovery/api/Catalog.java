package schemadiscovery.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import schemadiscovery.contract.DataDictionary;
import schemadiscovery.contract.JsonSchemaGenerator;
import schemadiscovery.decide.Decisions;
import schemadiscovery.profile.ProfileReport;

/** The entities this API serves, with their generated contract. Built once at startup. */
@Component
public class Catalog {

  public record Entry(Decisions.Entity entity, DataDictionary.Dictionary dictionary, ObjectNode schema) {}

  private final Map<String, Entry> entries = new LinkedHashMap<>();

  public Catalog(@Value("${sd.profiles}") List<String> profiles, @Value("${sd.decisions}") List<String> decisions) {
    if (profiles.size() != decisions.size()) {
      throw new IllegalArgumentException("sd.profiles and sd.decisions must list the same number of files");
    }
    ObjectMapper json = new ObjectMapper();
    for (int i = 0; i < profiles.size(); i++) {
      ProfileReport report;
      try {
        report = json.readValue(Path.of(profiles.get(i).strip()).toFile(), ProfileReport.class);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      for (Decisions.Entity e : Decisions.read(Path.of(decisions.get(i).strip())).entities()) {
        DataDictionary.Dictionary d = DataDictionary.build(report, e);
        if (entries.put(e.entity(), new Entry(e, d, JsonSchemaGenerator.generate(d, e))) != null) {
          throw new IllegalArgumentException("entity defined twice: " + e.entity());
        }
      }
    }
  }

  public Map<String, Entry> entries() {
    return entries;
  }

  public Entry get(String entity) {
    Entry e = entries.get(entity);
    if (e == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown entity '" + entity + "'; known: " + entries.keySet());
    }
    return e;
  }
}
