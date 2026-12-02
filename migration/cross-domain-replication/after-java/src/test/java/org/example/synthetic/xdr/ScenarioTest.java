package org.example.synthetic.xdr;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Runs the shared scenario files in ../scenarios, the same files the MarkLogic
 * unit-test suite runs against Flexible Replication, against the outbox relay
 * and two real PostgreSQL servers.
 */
class ScenarioTest extends TwoDomainsTestBase {
    private static final Path SCENARIOS = Path.of("..", "scenarios");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TARGET = "domain-b";

    @TestFactory
    Stream<DynamicTest> sharedScenarios() throws IOException {
        List<Path> files;
        try (Stream<Path> list = Files.list(SCENARIOS)) {
            files = list.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertThat(files).as("scenario files in %s", SCENARIOS.toAbsolutePath()).hasSize(9);
        return files.stream().map(file -> DynamicTest.dynamicTest(
                file.getFileName().toString().replace(".json", ""), () -> run(file)));
    }

    private void run(Path file) throws Exception {
        JsonNode scenario = JSON.readTree(file.toFile());
        reset(); // dynamic tests share one @BeforeEach
        int pos = 0;
        for (JsonNode step : scenario.get("steps")) {
            String label = scenario.get("name").asText() + " step " + (++pos) + " (" + step.get("op").asText() + ")";
            switch (step.get("op").asText()) {
                case "put" -> records.put(step.get("id").asText(), "Synthetic record " + step.get("id").asText(),
                        step.get("marking").isNull() ? null : step.get("marking").asText(),
                        step.path("hold").asBoolean(false), step.hasNonNull("notes") ? step.get("notes").asText() : null);
                case "delete" -> records.delete(step.get("id").asText());
                case "link" -> {
                    if (step.get("up").asBoolean()) {
                        LINK.up();
                    } else {
                        LINK.down();
                    }
                }
                case "expect" -> expect(label, step);
                default -> throw new IllegalArgumentException("Unknown op in " + label);
            }
        }
    }

    /** Replication is asynchronous on both platforms: run the relay and re-check until the step holds. */
    private void expect(String label, JsonNode step) throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        List<String> mismatches;
        do {
            relay.runOnce();
            mismatches = mismatches(step);
            if (mismatches.isEmpty()) {
                return;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError(label + ": " + String.join("; ", mismatches));
    }

    private List<String> mismatches(JsonNode step) {
        List<String> out = new ArrayList<>();
        step.path("onTarget").fields().forEachRemaining(e -> {
            List<String> marking = DOMAIN_B_DIRECT.queryForList("SELECT marking FROM record WHERE id = ?",
                    String.class, e.getKey());
            if (marking.isEmpty()) {
                out.add(e.getKey() + " is not in domain B");
            } else if (!marking.get(0).equals(e.getValue().get("marking").asText())) {
                out.add(e.getKey() + " in domain B has marking " + marking.get(0));
            }
        });
        step.path("absentOnTarget").forEach(id -> {
            if (DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record WHERE id = ?", Integer.class,
                    id.asText()) > 0) {
                out.add(id.asText() + " is in domain B");
            }
        });
        step.path("lastAudit").fields().forEachRemaining(e -> {
            String last = lastAudit(e.getKey(), true);
            String want = e.getValue().get("outcome").asText() + "/" + e.getValue().get("rule").asText();
            if (!want.equals(last)) {
                out.add(e.getKey() + " last audit entry is " + last);
            }
        });
        step.path("auditAtLeast").fields().forEachRemaining(e -> {
            int count = domainA.queryForObject("SELECT count(*) FROM release_audit WHERE record_id = ? AND target = ?",
                    Integer.class, e.getKey(), TARGET);
            if (count < e.getValue().asInt()) {
                out.add(e.getKey() + " has " + count + " audit entries");
            }
        });
        step.path("neverReleased").forEach(id -> {
            int released = domainA.queryForObject(
                    "SELECT count(*) FROM release_audit WHERE record_id = ? AND outcome = 'RELEASED'", Integer.class,
                    id.asText());
            int applied = DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM applied_change WHERE record_id = ?",
                    Integer.class, id.asText());
            if (released + applied > 0) {
                out.add(id.asText() + " was released");
            }
        });
        step.path("delivery").fields().forEachRemaining(e -> {
            String state = delivery(e.getKey());
            if (!state.equals(e.getValue().asText())) {
                out.add(e.getKey() + " delivery is " + state);
            }
        });
        step.path("attemptsAtLeast").fields().forEachRemaining(e -> {
            int attempts = domainA.queryForObject("SELECT COALESCE(MAX(attempts), 0) FROM outbox WHERE record_id = ?",
                    Integer.class, e.getKey());
            if (attempts < e.getValue().asInt()) {
                out.add(e.getKey() + " has had " + attempts + " delivery attempts");
            }
        });
        return out;
    }

    private String lastAudit(String id, boolean withRule) {
        return domainA.query("""
                SELECT outcome, rule FROM release_audit WHERE record_id = ? AND target = ? ORDER BY id DESC LIMIT 1
                """, (rs, n) -> withRule ? rs.getString(1) + "/" + rs.getString(2) : rs.getString(1), id, TARGET)
                .stream().findFirst().orElse("none");
    }

    /** The same three states the MarkLogic runner derives from the Flexible Replication status. */
    private String delivery(String id) {
        Map<String, Object> last = domainA.queryForList(
                "SELECT status, last_error FROM outbox WHERE record_id = ? ORDER BY seq DESC LIMIT 1", id)
                .stream().findFirst().orElse(null);
        if (last == null) {
            return "pending";
        }
        if (last.get("last_error") != null) {
            return "retrying";
        }
        return "DONE".equals(last.get("status")) ? "delivered" : "pending";
    }
}
