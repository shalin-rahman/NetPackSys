package presenter;

import core.evidence.SqliteEvidenceStore;
import core.llm.query.CompiledQuery;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryIntent;
import core.llm.query.QueryResult;
import core.llm.query.QuerySpec;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;
import core.llm.query.ValidationResult;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic capture statistics (no LLM): protocol breakdown, top talkers, port activity, hosts and delay
 * stats. Every query runs as {@link Role#VIEWER} (statistics never touch payload fields).
 */
public final class StatsPresenter {

    private static final Role ROLE = Role.VIEWER;
    static final String LOG_CHANGED = "A different log was loaded. Pick the view again.";

    private final EvidenceSession session;
    private final QueryValidator validator = new QueryValidator();
    private final QueryCompiler compiler = new QueryCompiler();

    /** Runs one compiled query on the store's read-only connection; a seam so tests can count queries. */
    @FunctionalInterface
    interface QueryRunner {
        QueryResult run(SqliteEvidenceStore store, CompiledQuery query) throws SQLException;
    }

    private final QueryRunner runner;

    public StatsPresenter(EvidenceSession session) {
        this(session, (store, query) -> new ReadOnlyExecutor(store).run(query));
    }

    StatsPresenter(EvidenceSession session, QueryRunner runner) {
        this.session = session;
        this.runner = runner;
    }

    public record StatsTable(String title, List<String> columns, List<List<String>> rows,
                              List<Long> frameNos, String error) {
    }

    public StatsTable run(QueryIntent intent) {
        String title = title(intent);
        QuerySpec spec = buildSpec(intent);
        if (spec == null) {
            return new StatsTable(title, List.of(), List.of(), List.of(), "This view is not supported.");
        }

        ValidationResult validation = validator.validate(spec, ROLE);
        if (!validation.ok()) {
            return new StatsTable(title, List.of(), List.of(), List.of(),
                    "This view's query was rejected: " + validation.reasons());
        }

        if (!session.acquire()) {
            return new StatsTable(title, List.of(), List.of(), List.of(), LOG_CHANGED);
        }
        try {
            QueryResult result;
            try {
                CompiledQuery compiled = compiler.compile(spec, session.captureId(), Instant.now(), ROLE);
                result = runner.run(session.store(), compiled);
            } catch (SQLException | RuntimeException e) {
                UserMessages.UserMessage msg = UserMessages.fromException(UserMessages.Operation.STATS, e);
                return new StatsTable(title, List.of(), List.of(), List.of(), msg.title() + ": " + msg.what());
            }

            List<List<String>> rows = toStringRows(result);
            List<Long> frameNos = drillDownFrames(intent, result);
            return new StatsTable(title, result.columns(), rows, frameNos, null);
        } finally {
            session.release();
        }
    }

    private QuerySpec buildSpec(QueryIntent intent) {
        return switch (intent) {
            case PROTOCOL_BREAKDOWN, TOP_TALKERS, PORT_ACTIVITY, DELAY_STATS ->
                    new QuerySpec(intent, List.of(), null, List.of(), 50);
            case LIST_HOSTS -> new QuerySpec(intent, List.of(), null, List.of(), 1000);
            default -> null;
        };
    }

    private String title(QueryIntent intent) {
        return switch (intent) {
            case PROTOCOL_BREAKDOWN -> "Protocol breakdown";
            case TOP_TALKERS -> "Top talkers";
            case PORT_ACTIVITY -> "Port activity";
            case LIST_HOSTS -> "Hosts";
            case DELAY_STATS -> "Delay statistics";
            default -> "Unsupported";
        };
    }

    private List<List<String>> toStringRows(QueryResult result) {
        List<List<String>> rows = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            List<String> strRow = new ArrayList<>();
            for (Object v : row) {
                strRow.add(v == null ? "" : String.valueOf(v));
            }
            rows.add(strRow);
        }
        return rows;
    }

    /**
     * For each row, whether exactly one packet matches that row's key (host/port/protocol); the drill-down click
     * then jumps straight to it instead of only filtering. Null when ambiguous (more than one match), when the key
     * is missing, or when the intent has no natural row key (DELAY_STATS). All keys come from one grouped query
     * on one connection ({@code count(*) = 1 -> min(frame_no)}), not one query per row.
     */
    private List<Long> drillDownFrames(QueryIntent intent, QueryResult result) {
        String keyColumn = keyColumnFor(intent);
        int keyIdx = keyColumn == null ? -1 : result.columns().indexOf(keyColumn);
        Map<String, Long> singles = keyIdx < 0 || result.rows().isEmpty() ? Map.of() : singleFrames(intent);
        List<Long> frameNos = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            if (keyIdx < 0 || keyIdx >= row.size() || row.get(keyIdx) == null) {
                frameNos.add(null);
                continue;
            }
            Object key = row.get(keyIdx);
            frameNos.add(singles.get(lookupKey(keyFieldFor(intent, key), key)));
        }
        return frameNos;
    }

    private String keyColumnFor(QueryIntent intent) {
        return switch (intent) {
            case TOP_TALKERS -> "src_ip";
            case PORT_ACTIVITY -> "dst_port";
            case PROTOCOL_BREAKDOWN -> "protocol";
            case LIST_HOSTS -> "host";
            default -> null;
        };
    }

    private String keyFieldFor(QueryIntent intent, Object keyValue) {
        if (intent == QueryIntent.PROTOCOL_BREAKDOWN) {
            String v = String.valueOf(keyValue);
            return "TCP".equals(v) || "UDP".equals(v) || "ICMP".equals(v) ? "transport" : "app_proto";
        }
        return switch (intent) {
            case TOP_TALKERS, LIST_HOSTS -> "src_ip";
            case PORT_ACTIVITY -> "dst_port";
            default -> null;
        };
    }

    private static String lookupKey(String field, Object value) {
        return field + '\u0000' + value;
    }

    /** Field name to the only frame for each value that occurs in exactly one packet; empty on any error. */
    private Map<String, Long> singleFrames(QueryIntent intent) {
        List<String> fields = intent == QueryIntent.PROTOCOL_BREAKDOWN
                ? List.of("transport", "app_proto") : List.of(keyFieldFor(intent, null));
        List<String> selects = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        for (String field : fields) {
            // field comes from the fixed list above, never from user input
            selects.add("SELECT '" + field + "' AS field, p." + field + " AS key_value, min(p.frame_no) AS only_frame "
                    + "FROM packets p WHERE p.capture_id = ? AND p." + field + " IS NOT NULL "
                    + "GROUP BY p." + field + " HAVING count(*) = 1");
            params.add(session.captureId());
        }
        try {
            QueryResult result = runner.run(session.store(),
                    new CompiledQuery(String.join(" UNION ALL ", selects), params));
            Map<String, Long> singles = new HashMap<>();
            for (List<Object> row : result.rows()) {
                if (row.get(2) instanceof Number frame) {
                    singles.put(lookupKey(String.valueOf(row.get(0)), row.get(1)), frame.longValue());
                }
            }
            return singles;
        } catch (SQLException | RuntimeException e) {
            return Map.of();   // drill-down falls back to filtering; the table itself already loaded
        }
    }
}
