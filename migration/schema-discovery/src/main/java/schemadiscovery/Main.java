package schemadiscovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.Map;
import schemadiscovery.api.ApiApplication;
import schemadiscovery.contract.DataDictionary;
import schemadiscovery.contract.JsonSchemaGenerator;
import schemadiscovery.decide.DecisionProposer;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.Loader;
import schemadiscovery.extract.OpenSearchClient;
import schemadiscovery.extract.Schema;
import schemadiscovery.profile.CorpusConfig;
import schemadiscovery.profile.CorpusReader;
import schemadiscovery.profile.ProfileMarkdown;
import schemadiscovery.profile.ProfileReport;
import schemadiscovery.profile.Profiler;

/** Command line entry point: profile | contract | ddl | load | serve. */
public final class Main {

  public static final ObjectMapper PRETTY = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

  private static final String USAGE = """
      usage:
        profile  --corpus <corpus.json> --out <dir>
                 writes profile.json, profile.md and decisions.proposed.json
        contract --profile <profile.json> --decisions <decisions.json> --out <dir>
                 writes <entity>.schema.json, <entity>.dictionary.json and <entity>.dictionary.md
        ddl      --decisions <decisions.json>
        load     --corpus <corpus.json> --decisions <decisions.json> --jdbc-url <url> --jdbc-user <user>
                 --opensearch-url <url>   (database password: environment variable SD_JDBC_PASSWORD)
        serve    [Spring Boot arguments]   starts the API
      """;

  private Main() {}

  public static void main(String[] args) throws Exception {
    String command = args.length == 0 ? "" : args[0];
    Map<String, String> opts = options(args);
    switch (command) {
      case "profile" -> profile(Path.of(need(opts, "corpus")), Path.of(need(opts, "out")));
      case "contract" -> contract(Path.of(need(opts, "profile")), Path.of(need(opts, "decisions")), Path.of(need(opts, "out")));
      case "ddl" -> Schema.ddl(Decisions.read(Path.of(need(opts, "decisions")))).forEach(s -> System.out.println(s + ";\n"));
      case "load" -> load(opts);
      case "serve" -> ApiApplication.run(java.util.Arrays.copyOfRange(args, 1, args.length));
      default -> {
        System.err.print(USAGE);
        System.exit(2);
      }
    }
  }

  public static ProfileReport profile(Path corpusFile, Path out) throws Exception {
    CorpusConfig config = CorpusReader.readConfig(corpusFile);
    ProfileReport report = Profiler.profile(config, CorpusReader.baseDir(corpusFile, config));
    Files.createDirectories(out);
    PRETTY.writeValue(out.resolve("profile.json").toFile(), report);
    String md = ProfileMarkdown.render(report);
    Files.writeString(out.resolve("profile.md"), md);
    PRETTY.writeValue(out.resolve("decisions.proposed.json").toFile(), DecisionProposer.propose(report));
    System.out.print(md);
    return report;
  }

  public static void contract(Path profileFile, Path decisionsFile, Path out) throws Exception {
    ProfileReport report = PRETTY.readValue(profileFile.toFile(), ProfileReport.class);
    Decisions decisions = Decisions.read(decisionsFile);
    Files.createDirectories(out);
    for (Decisions.Entity e : decisions.entities()) {
      DataDictionary.Dictionary d = DataDictionary.build(report, e);
      PRETTY.writeValue(out.resolve(e.entity() + ".schema.json").toFile(), JsonSchemaGenerator.generate(d, e));
      PRETTY.writeValue(out.resolve(e.entity() + ".dictionary.json").toFile(), d);
      String md = DataDictionary.markdown(d);
      Files.writeString(out.resolve(e.entity() + ".dictionary.md"), md, StandardCharsets.UTF_8);
      System.out.println(md);
    }
  }

  private static void load(Map<String, String> opts) throws Exception {
    Path corpusFile = Path.of(need(opts, "corpus"));
    CorpusConfig config = CorpusReader.readConfig(corpusFile);
    Decisions decisions = Decisions.read(Path.of(need(opts, "decisions")));
    // the password is read from the environment so that it never shows up in the process list
    String password = System.getenv("SD_JDBC_PASSWORD");
    if (password == null) {
      System.err.println("set the database password in the environment variable SD_JDBC_PASSWORD");
      System.exit(2);
    }
    try (Connection c = DriverManager.getConnection(need(opts, "jdbc-url"), need(opts, "jdbc-user"), password)) {
      Loader.Summary summary = Loader.load(config, CorpusReader.baseDir(corpusFile, config), decisions, c,
          new OpenSearchClient(need(opts, "opensearch-url")));
      System.out.println(PRETTY.writeValueAsString(summary));
    }
  }

  private static Map<String, String> options(String[] args) {
    Map<String, String> out = new HashMap<>();
    for (int i = 1; i + 1 < args.length; i += 2) {
      if (args[i].startsWith("--")) {
        out.put(args[i].substring(2), args[i + 1]);
      }
    }
    return out;
  }

  private static String need(Map<String, String> opts, String name) {
    String v = opts.get(name);
    if (v == null) {
      System.err.println("missing --" + name + "\n" + USAGE);
      System.exit(2);
    }
    return v;
  }
}
