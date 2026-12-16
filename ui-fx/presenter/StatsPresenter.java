package presenter;

import core.llm.query.CompiledQuery;
import core.llm.query.Filter;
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
import java.util.List;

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

    public StatsPresenter(EvidenceSession session) {
        this.session = session;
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
                result = new ReadOnlyExecutor(session.store()).run(compiled);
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
     * For each row, looks up whether exactly one packet matches that row's key (host/port/protocol); the
     * drill-down click then jumps straight to it instead of only filtering. Null when ambiguous (more than
     * one match), when the key is missing, or when the intent has no natural row key (DELAY_STATS).
     */
    private List<Long> drillDownFrames(QueryIntent intent, QueryResult result) {
        String keyColumn = keyColumnFor(intent);
        int keyIdx = keyColumn == null ? -1 : result.columns().indexOf(keyColumn);
        List<Long> frameNos = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            if (keyIdx < 0 || keyIdx >= row.size() || row.get(keyIdx) == null) {
                frameNos.add(null);
                continue;
            }
            frameNos.add(singleFrameFor(keyFieldFor(intent, row.get(keyIdx)), row.get(keyIdx)));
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

    private Long singleFrameFor(String field, Object value) {
        if (field == null) {
            return null;
        }
        try {
            QuerySpec spec = new QuerySpec(QueryIntent.LIST_PACKETS, List.of(new Filter(field, "=", value)),
                    null, List.of(), 2);
            if (!validator.validate(spec, ROLE).ok()) {
                return null;
            }
            CompiledQuery compiled = compiler.compile(spec, session.captureId(), Instant.now(), ROLE);
            QueryResult result = new ReadOnlyExecutor(session.store()).run(compiled);
            return result.frameNos().size() == 1 ? result.frameNos().get(0) : null;
        } catch (SQLException | RuntimeException e) {
            return null;
        }
    }
}
