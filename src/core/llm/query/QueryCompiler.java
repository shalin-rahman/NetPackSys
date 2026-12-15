package core.llm.query;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Turns a validated {@link QuerySpec} into parameterised SQL against the T01 `packets`/`app_fields` schema. */
public final class QueryCompiler {

    private static final Map<String, String> COLUMN_MAP = Map.ofEntries(
            Map.entry("ts", "ts_ms"),
            Map.entry("src_ip", "src_ip"),
            Map.entry("dst_ip", "dst_ip"),
            Map.entry("src_port", "src_port"),
            Map.entry("dst_port", "dst_port"),
            Map.entry("transport", "transport"),
            Map.entry("app_proto", "app_proto"),
            Map.entry("length", "length"),
            Map.entry("total_delay_ms", "total_delay_ms"),
            Map.entry("info", "info"));

    private final QueryValidator validator = new QueryValidator();

    public CompiledQuery compile(QuerySpec validated, String captureId, Instant anchor, Role role) {
        ValidationResult result = validator.validate(validated, role);
        if (!result.ok()) {
            throw new IllegalArgumentException("QuerySpec failed re-validation: " + result.reasons());
        }

        List<Object> selectParams = new ArrayList<>();
        List<Object> whereParams = new ArrayList<>();
        List<String> whereClauses = new ArrayList<>();
        whereClauses.add("p.capture_id = ?");
        whereParams.add(captureId);

        for (Filter filter : validated.filters()) {
            whereClauses.add(buildFilterClause(filter, whereParams));
        }

        addTimeWindow(validated.time(), anchor, whereClauses, whereParams);

        String where = String.join(" AND ", whereClauses);
        String sql = buildSelect(validated, role, where, selectParams);

        List<Object> params = new ArrayList<>(selectParams);
        params.addAll(whereParams);
        params.add(validated.limit());

        return new CompiledQuery(sql, params);
    }

    private String buildSelect(QuerySpec spec, Role role, String where, List<Object> selectParams) {
        String body = switch (spec.intent()) {
            case LIST_PACKETS -> "SELECT p.frame_no, p.ts_ms, p.src_ip, p.dst_ip, p.src_port, p.dst_port, " +
                    "p.transport, p.app_proto, p.length, p.total_delay_ms, " + infoColumn(role) + " FROM packets p WHERE " + where;
            case LIST_HOSTS -> buildListHostsSelect(spec, where, selectParams);
            case COUNT -> "SELECT count(*) AS count FROM packets p WHERE " + where;
            case TOP_TALKERS -> "SELECT p.src_ip, count(*) AS count FROM packets p WHERE " + where +
                    " GROUP BY p.src_ip ORDER BY count DESC";
            case PORT_ACTIVITY -> "SELECT p.dst_port, count(*) AS count FROM packets p WHERE " + where +
                    " GROUP BY p.dst_port ORDER BY count DESC";
            case PROTOCOL_BREAKDOWN -> "SELECT coalesce(nullif(p.app_proto, 'UNKNOWN'), p.transport, p.app_proto) AS protocol, " +
                    "count(*) AS count " +
                    "FROM packets p WHERE " + where + " GROUP BY protocol ORDER BY count DESC";
            case DELAY_STATS -> "SELECT min(p.total_delay_ms) AS min_delay, avg(p.total_delay_ms) AS avg_delay, " +
                    "max(p.total_delay_ms) AS max_delay FROM packets p WHERE " + where;
            case UNSUPPORTED -> throw new IllegalStateException("UNSUPPORTED intent should have failed re-validation");
        };
        return body + " LIMIT ?";
    }

    /** VIEWER keeps the {@code info} column (same row shape) but never sees its payload-derived value. */
    private String infoColumn(Role role) {
        return AccessPolicy.isFieldAllowed(role, "info") ? "p.info" : "NULL AS info";
    }

    private String buildListHostsSelect(QuerySpec spec, String where, List<Object> selectParams) {
        String appKey = appGroupByKey(spec);
        if (appKey != null) {
            selectParams.add(appKey);
            return "SELECT DISTINCT af.value AS host FROM packets p " +
                    "JOIN app_fields af ON af.capture_id = p.capture_id AND af.frame_no = p.frame_no AND af.key = ? " +
                    "WHERE " + where;
        }
        return "SELECT DISTINCT " + groupByColumn(spec, "p.src_ip") + " AS host FROM packets p WHERE " + where;
    }

    private String appGroupByKey(QuerySpec spec) {
        if (spec.groupBy() == null || spec.groupBy().isEmpty()) {
            return null;
        }
        String field = spec.groupBy().get(0);
        if (field.startsWith("app.") && field.length() > 4) {
            return field.substring(4);
        }
        return null;
    }

    private String groupByColumn(QuerySpec spec, String fallback) {
        if (spec.groupBy() == null || spec.groupBy().isEmpty()) {
            return fallback;
        }
        String field = spec.groupBy().get(0);
        if (field.startsWith("app.") || !COLUMN_MAP.containsKey(field)) {
            return fallback;
        }
        return "p." + COLUMN_MAP.get(field);
    }

    private void addTimeWindow(TimeWindow time, Instant anchor, List<String> whereClauses, List<Object> params) {
        if (time == null) {
            return;
        }
        Instant start;
        Instant end;
        if (time.relative() != null) {
            end = anchor;
            start = anchor.minus(time.relative());
        } else {
            start = time.from();
            end = time.to();
        }
        if (start != null) {
            whereClauses.add("p.ts_ms >= ?");
            params.add(start.toEpochMilli());
        }
        if (end != null) {
            whereClauses.add("p.ts_ms <= ?");
            params.add(end.toEpochMilli());
        }
    }

    private String buildFilterClause(Filter filter, List<Object> params) {
        String field = filter.field();
        String op = filter.op();
        Object value = filter.value();

        if (field.startsWith("app.")) {
            return buildAppFieldClause(field.substring(4), op, value, params);
        }

        String column = "p." + COLUMN_MAP.get(field);
        return buildPlainClause(column, op, value, params);
    }

    private String buildPlainClause(String column, String op, Object value, List<Object> params) {
        if ("in".equals(op)) {
            List<?> values = (List<?>) value;
            params.addAll(values);
            return column + " IN (" + placeholders(values.size()) + ")";
        }
        if ("contains".equals(op)) {
            params.add("%" + escapeLike((String) value) + "%");
            return column + " LIKE ? ESCAPE '\\'";
        }
        params.add(value);
        return column + " " + sqlOperator(op) + " ?";
    }

    private String buildAppFieldClause(String key, String op, Object value, List<Object> params) {
        String base = "EXISTS (SELECT 1 FROM app_fields af WHERE af.capture_id = p.capture_id " +
                "AND af.frame_no = p.frame_no AND af.key = ? AND af.value ";
        if ("in".equals(op)) {
            List<?> values = (List<?>) value;
            params.add(key);
            params.addAll(values);
            return base + "IN (" + placeholders(values.size()) + "))";
        }
        if ("contains".equals(op)) {
            params.add(key);
            params.add("%" + escapeLike((String) value) + "%");
            return base + "LIKE ? ESCAPE '\\')";
        }
        params.add(key);
        params.add(value);
        return base + sqlOperator(op) + " ?)";
    }

    private String sqlOperator(String op) {
        return switch (op) {
            case "=" -> "=";
            case "!=" -> "!=";
            case "<" -> "<";
            case "<=" -> "<=";
            case ">" -> ">";
            case ">=" -> ">=";
            default -> throw new IllegalArgumentException("Unsupported operator: " + op);
        };
    }

    private String placeholders(int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(i -> "?").collect(Collectors.joining(","));
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
