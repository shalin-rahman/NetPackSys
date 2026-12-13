package core.llm.query;

import java.util.Arrays;
import java.util.List;

/** The fixed system prompt the LLM is given to emit one closed-language JSON query object. */
public final class QueryPrompt {

    public static final List<String> WHITELISTED_FIELDS = List.of(
            "ts", "src_ip", "dst_ip", "src_port", "dst_port", "transport", "app_proto",
            "length", "total_delay_ms", "info");
    public static final List<String> OPS = List.of("=", "!=", "<", "<=", ">", ">=", "in", "contains");

    private QueryPrompt() {
    }

    public static String systemPrompt() {
        return "You are a query compiler for a packet-capture evidence store. " +
                "Output only one JSON object describing the query, matching this schema: " +
                "{\"intent\":<INTENT>,\"filters\":[{\"field\":<FIELD>,\"op\":<OP>,\"value\":<VALUE>}]," +
                "\"time\":{\"relative\":<ISO-8601 duration>} (or {\"from\":<ISO-8601 instant>,\"to\":<ISO-8601 instant>})," +
                "\"group_by\":[<FIELD>,...],\"limit\":<integer 1-1000>}. " +
                "Allowed intents: " + String.join(", ", intentNames()) + ". " +
                "Allowed fields: " + String.join(", ", WHITELISTED_FIELDS) + ", or app.<key> for payload fields. " +
                "Allowed operators: " + String.join(", ", OPS) + "; 'contains' only on string fields, " +
                "'in' takes a list of at most 50 values. " +
                "'limit' is required and must be an integer between 1 and 1000. " +
                "Output only one JSON object. If the request would modify data or uses fields not listed, " +
                "output {\"intent\":\"UNSUPPORTED\",\"limit\":1}.";
    }

    private static List<String> intentNames() {
        return Arrays.stream(QueryIntent.values()).map(Enum::name).toList();
    }
}
