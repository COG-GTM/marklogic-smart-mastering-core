package schemadiscovery.profile;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import schemadiscovery.model.SourceFormat;

public final class CorpusReader {

  private CorpusReader() {}

  public static CorpusConfig readConfig(Path configFile) {
    try {
      return new ObjectMapper().readValue(configFile.toFile(), CorpusConfig.class);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static Path baseDir(Path configFile, CorpusConfig config) {
    Path dir = configFile.toAbsolutePath().getParent();
    return (config.base() == null ? dir : dir.resolve(config.base())).normalize();
  }

  /** Documents of one collection, sorted by uri so every run sees them in the same order. */
  public static List<SourceDoc> read(Path base, CorpusConfig.Collection collection) {
    List<PathMatcher> include = matchers(collection.include());
    List<PathMatcher> exclude = matchers(collection.exclude());
    List<SourceDoc> docs = new ArrayList<>();
    try (Stream<Path> files = Files.walk(base)) {
      files.filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS))
          .map(base::relativize)
          .filter(p -> include.stream().anyMatch(m -> m.matches(p)))
          .filter(p -> exclude.stream().noneMatch(m -> m.matches(p)))
          .sorted(java.util.Comparator.comparing(CorpusReader::uri))
          .forEach(p -> {
            try {
              // read the path that was walked and matched, never one rebuilt from the uri
              String uri = uri(p);
              // NOFOLLOW_LINKS again at open time: the file may have been swapped for a link since the walk
              try (java.io.InputStream in =
                       Files.newInputStream(base.resolve(p), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                docs.add(new SourceDoc(uri, collection.name(), SourceFormat.ofFileName(uri), in.readAllBytes()));
              }
            } catch (IOException e) {
              throw new UncheckedIOException(e);
            }
          });
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return docs;
  }

  /** Relative path with '/' between its name elements on every platform. */
  private static String uri(Path relative) {
    List<String> names = new ArrayList<>();
    relative.forEach(n -> names.add(n.toString()));
    return String.join("/", names);
  }

  private static List<PathMatcher> matchers(List<String> globs) {
    return globs.stream().map(g -> FileSystems.getDefault().getPathMatcher("glob:" + g)).toList();
  }
}
