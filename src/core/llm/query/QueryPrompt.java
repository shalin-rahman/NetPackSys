package core.llm.query;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The fixed system prompt the LLM is given to emit one closed-language JSON query object. */
public final class QueryPrompt {

    public static final List<String> WHITELISTED_FIELDS = List.of(
            "ts", "src_ip", "dst_ip", "src_port", "dst_port", "transport", "app_proto",
            "length", "total_delay_ms", "info");
    public static final List<String> OPS = List.of("=", "!=", "<", "<=", ">", ">=", "in", "contains");

    private static final Map<QueryIntent, String> INTENT_DESCRIPTIONS = buildIntentDescriptions();

    private QueryPrompt() {
    }

    private static Map<QueryIntent, String> buildIntentDescriptions() {
        Map<QueryIntent, String> m = new LinkedHashMap<>();
        m.put(QueryIntent.LIST_PACKETS, "list matching raw packets");
        m.put(QueryIntent.LIST_HOSTS, "list distinct hosts (IPs) seen, or distinct values of a group_by field such as app.SNI/app.Query for domains visited");
        m.put(QueryIntent.COUNT, "count how many packets/rows match");
        m.put(QueryIntent.TOP_TALKERS, "find which source IP(s) sent the most traffic/packets");
        m.put(QueryIntent.PORT_ACTIVITY, "break down activity by destination port");
        m.put(QueryIntent.PROTOCOL_BREAKDOWN, "break down traffic by protocol/app_proto");
        m.put(QueryIntent.DELAY_STATS, "find delay/latency outliers or statistics (total_delay_ms)");
        return m;
    }

    public static String systemPrompt() {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a query compiler for a packet-capture evidence store. ")
                .append("Output only one JSON object describing the query, matching this schema: ")
                .append("{\"intent\":<INTENT>,\"filters\":[{\"field\":<FIELD>,\"op\":<OP>,\"value\":<VALUE>}],")
                .append("\"time\":{\"relative\":<ISO-8601 duration>} (or {\"from\":<ISO-8601 instant>,\"to\":<ISO-8601 instant>}),")
                .append("\"group_by\":[<FIELD>,...],\"limit\":<integer 1-1000>}. ")
                .append("Allowed intents: ").append(String.join(", ", intentNames())).append(". ")
                .append("What each intent answers: ");
        for (QueryIntent intent : QueryIntent.values()) {
            String description = INTENT_DESCRIPTIONS.get(intent);
            if (description != null) {
                sb.append(intent.name()).append(" = ").append(description).append("; ");
            }
        }
        sb.append("Allowed fields: ").append(String.join(", ", WHITELISTED_FIELDS))
                .append(", or app.<key> for payload fields. ")
                .append("app.SNI (the TLS server name / domain a host connected to) and app.Query ")
                .append("(the DNS hostname a host looked up) are the fields that hold a visited ")
                .append("domain/hostname/site — use them, not src_ip/dst_ip, when asked what sites, ")
                .append("domains or hosts(names) were visited. ")
                .append("Allowed operators: ").append(String.join(", ", OPS))
                .append("; 'contains' only on string fields, 'in' takes a list of at most 50 values. ")
                .append("'limit' is required and must be an integer between 1 and 1000. ")
                .append("Worked examples: ")
                .append("Q: \"Which IP address sent the most packets?\" -> ")
                .append("{\"intent\":\"TOP_TALKERS\",\"filters\":[],\"group_by\":[\"src_ip\"],\"limit\":10}; ")
                .append("Q: \"Which flow had unusually high delay?\" -> ")
                .append("{\"intent\":\"DELAY_STATS\",\"filters\":[],\"limit\":10}; ")
                .append("Q: \"What domains did 10.0.0.5 visit?\" -> ")
                .append("{\"intent\":\"LIST_HOSTS\",\"filters\":[{\"field\":\"src_ip\",\"op\":\"=\",\"value\":\"10.0.0.5\"}],")
                .append("\"group_by\":[\"app.SNI\"],\"limit\":100}; ")
                .append("Q: \"What DNS names were looked up?\" -> ")
                .append("{\"intent\":\"LIST_HOSTS\",\"filters\":[],\"group_by\":[\"app.Query\"],\"limit\":100}; ")
                .append("Q: \"Was 8.8.8.8 contacted?\" -> ")
                .append("{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"dst_ip\",\"op\":\"=\",\"value\":\"8.8.8.8\"}],\"limit\":1}. ")
                .append("Output only one JSON object. If the request would modify data or uses fields not listed, ")
                .append("output {\"intent\":\"UNSUPPORTED\",\"limit\":1}.");
        return sb.toString();
    }

    private static List<String> intentNames() {
        return Arrays.stream(QueryIntent.values()).map(Enum::name).toList();
    }
}
