package org.example.synthetic.rollup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs the shared scenario files in ../scenarios, the same files the MarkLogic
 * unit-test suite runs, against the Java service on a real PostgreSQL.
 */
class ScenarioTest extends PostgresTestBase {
    private static final Path SCENARIOS = Path.of("..", "scenarios");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    RecordService service;
    @Autowired
    JdbcTemplate jdbc;

    @TestFactory
    Stream<DynamicTest> sharedScenarios() throws IOException {
        List<Path> files;
        try (Stream<Path> list = Files.list(SCENARIOS)) {
            files = list.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertThat(files).as("scenario files in %s", SCENARIOS.toAbsolutePath()).hasSize(10);
        return files.stream().map(file -> DynamicTest.dynamicTest(
                file.getFileName().toString().replace(".json", ""), () -> run(file)));
    }

    private void run(Path file) throws Exception {
        JsonNode scenario = JSON.readTree(file.toFile());
        jdbc.update("TRUNCATE record");
        int pos = 0;
        for (JsonNode step : scenario.get("steps")) {
            String label = scenario.get("name").asText() + " step " + (++pos) + " (" + step.get("op").asText() + ")";
            switch (step.get("op").asText()) {
                case "put", "delete" -> write(label, step);
                case "parallel" -> parallel(label, step.get("steps"));
                case "expect" -> expect(label, step);
                default -> throw new IllegalArgumentException("Unknown op in " + label);
            }
        }
    }

    private void apply(JsonNode step) {
        String id = step.get("id").asText();
        if (step.get("op").asText().equals("delete")) {
            service.delete(id);
        } else {
            String parent = step.hasNonNull("parent") ? step.get("parent").asText() : null;
            // "clientRollup" is a rollup value sent by the client; the service has no way to accept one.
            service.put(id, parent, "Synthetic record " + id, step.get("marking").asText());
        }
    }

    private void write(String label, JsonNode step) {
        Throwable error = catchThrowable(() -> apply(step));
        if (step.has("expectError")) {
            assertThat(error).as(label + ": expected the write to be rejected").isInstanceOf(RollupException.class);
            assertThat(((RollupException) error).code()).as(label).isEqualTo(step.get("expectError").asText());
        } else {
            assertThat(error).as(label + ": unexpected error").isNull();
        }
    }

    private void parallel(String label, JsonNode steps) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(steps.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> writers = new ArrayList<>();
            for (JsonNode step : steps) {
                writers.add(pool.submit(() -> {
                    start.await();
                    apply(step);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> writer : writers) {
                writer.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private void expect(String label, JsonNode step) {
        step.get("rollup").fields().forEachRemaining(e ->
                assertThat(service.find(e.getKey()).map(RecordView::rollupMarking).orElse(null))
                        .as(label + ": rollup-marking of " + e.getKey()).isEqualTo(e.getValue().asText()));
        if (step.has("absent")) {
            step.get("absent").forEach(id ->
                    assertThat(service.find(id.asText())).as(label + ": " + id.asText() + " should not exist").isEmpty());
        }
        assertThat(service.violations()).as(label + ": records whose rollup differs from a full recompute").isEmpty();
    }
}
