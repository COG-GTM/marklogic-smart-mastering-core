package schemadiscovery;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import schemadiscovery.model.SourceFormat;
import schemadiscovery.profile.SourceDoc;

final class Fixtures {

  static final Path MODULE = Path.of("").toAbsolutePath();
  static final Path REPO_CORPUS = MODULE.resolve("corpora/repo/corpus.json");
  static final Path SYNTHETIC_CORPUS = MODULE.resolve("corpora/synthetic/corpus.json");
  static final Path REPO_DECISIONS = MODULE.resolve("corpora/repo/decisions.json");
  static final Path SYNTHETIC_DECISIONS = MODULE.resolve("corpora/synthetic/decisions.json");

  private Fixtures() {}

  static SourceDoc json(String uri, String content) {
    return new SourceDoc(uri, "t", SourceFormat.JSON, content.getBytes(StandardCharsets.UTF_8));
  }

  static SourceDoc xml(String uri, String content) {
    return new SourceDoc(uri, "t", SourceFormat.XML, content.getBytes(StandardCharsets.UTF_8));
  }
}
