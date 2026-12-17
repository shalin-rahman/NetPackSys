package core.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import core.evidence.SqliteEvidenceStore;
import core.llm.query.CompiledQuery;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryResult;
import core.llm.query.QuerySpec;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;
import core.llm.query.ValidationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** T24: every case in eval/grounded-answer/cases.jsonl carries a gold_query that gives a non-empty oracle bundle. */
public class GroundedCasesGoldQueryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path CASES = Path.of("eval/grounded-answer/cases.jsonl");

    private static List<JsonNode> cases() throws Exception {
        List<JsonNode> nodes = new ArrayList<>();
        for (String line : Files.readAllLines(CASES, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                nodes.add(MAPPER.readTree(line));
            }
        }
        return nodes;
    }

    @Test
    public void everyCaseHasGoldQueryNullExactlyWhenUnanswerable() throws Exception {
        List<JsonNode> cases = cases();
        assertEquals(52, cases.size());
        for (JsonNode c : cases) {
            String id = c.path("id").asText();
            assertTrue(c.has("gold_query"), id + " has no gold_query key");
            boolean answerable = c.path("answerable").asBoolean();
            assertEquals(!answerable, c.get("gold_query").isNull(), id);
        }
    }

    @Test
    public void everyGoldQueryParsesAndPassesTheValidatorForItsRole() throws Exception {
        QueryValidator validator = new QueryValidator();
        for (JsonNode c : cases()) {
            JsonNode gold = c.get("gold_query");
            if (gold == null || gold.isNull()) {
                continue;
            }
            String id = c.path("id").asText();
            QuerySpec spec = assertDoesNotThrow(() -> QuerySpec.fromJson(gold.toString()), id);
            ValidationResult result = validator.validate(spec, Role.valueOf(c.path("role").asText()));
            assertTrue(result.ok(), id + " " + result.reasons());
        }
    }

    @Test
    public void everyGoldQueryReturnsAtLeastOneRowOnTheSeededScenarios(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            for (ScenarioDatasets.Scenario scenario : ScenarioDatasets.all(42L)) {
                store.insertAll(scenario.rows());
            }
            QueryCompiler compiler = new QueryCompiler();
            ReadOnlyExecutor executor = new ReadOnlyExecutor(store);
            for (JsonNode c : cases()) {
                JsonNode gold = c.get("gold_query");
                if (gold == null || gold.isNull()) {
                    continue;
                }
                String id = c.path("id").asText();
                String captureId = c.path("scenario").asText() + "-42";
                Instant anchor = store.latestTimestamp(captureId).orElseThrow();
                CompiledQuery compiled = compiler.compile(QuerySpec.fromJson(gold.toString()), captureId, anchor,
                        Role.valueOf(c.path("role").asText()));
                QueryResult result = executor.run(compiled);
                assertFalse(result.rows().isEmpty(), id + " gives an empty oracle bundle");
                if (result.columns().equals(List.of("count"))) {
                    assertTrue(((Number) result.rows().get(0).get(0)).longValue() > 0, id + " counts 0 rows");
                }
            }
        }
    }
}
