package core.llm.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * The closed, JSON-based query language the LLM must emit. Parsing is strict: any unknown
 * key, at any level, is a {@link QueryParseException} rather than being silently ignored.
 */
public record QuerySpec(QueryIntent intent, List<Filter> filters, TimeWindow time, List<String> groupBy,
        Integer limit) {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> TOP_LEVEL_KEYS = Set.of("intent", "filters", "time", "group_by", "limit");
    private static final Set<String> FILTER_KEYS = Set.of("field", "op", "value");
    private static final Set<String> TIME_KEYS = Set.of("relative", "from", "to");

    public static QuerySpec fromJson(String json) throws QueryParseException {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (IOException e) {
            throw new QueryParseException("Invalid JSON: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw new QueryParseException("Root must be a JSON object");
        }

        rejectUnknownKeys(root, TOP_LEVEL_KEYS, "top-level");

        QueryIntent intent = parseIntent(root.get("intent"));
        List<Filter> filters = parseFilters(root.get("filters"));
        TimeWindow time = parseTime(root.get("time"));
        List<String> groupBy = parseGroupBy(root.get("group_by"));
        Integer limit = parseLimit(root.get("limit"));

        return new QuerySpec(intent, filters, time, groupBy, limit);
    }

    private static void rejectUnknownKeys(JsonNode node, Set<String> allowed, String where)
            throws QueryParseException {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            String key = names.next();
            if (!allowed.contains(key)) {
                throw new QueryParseException("Unknown " + where + " key: " + key);
            }
        }
    }

    private static QueryIntent parseIntent(JsonNode node) throws QueryParseException {
        if (node == null || !node.isTextual()) {
            throw new QueryParseException("Missing or invalid 'intent'");
        }
        try {
            return QueryIntent.valueOf(node.asText());
        } catch (IllegalArgumentException e) {
            throw new QueryParseException("Unknown intent: " + node.asText());
        }
    }

    private static List<Filter> parseFilters(JsonNode node) throws QueryParseException {
        List<Filter> filters = new ArrayList<>();
        if (node == null) {
            return filters;
        }
        if (!node.isArray()) {
            throw new QueryParseException("'filters' must be an array");
        }
        for (JsonNode filterNode : node) {
            if (!filterNode.isObject()) {
                throw new QueryParseException("Each filter must be an object");
            }
            rejectUnknownKeys(filterNode, FILTER_KEYS, "filter");

            JsonNode fieldNode = filterNode.get("field");
            JsonNode opNode = filterNode.get("op");
            JsonNode valueNode = filterNode.get("value");
            if (fieldNode == null || !fieldNode.isTextual() || opNode == null || !opNode.isTextual()
                    || valueNode == null) {
                throw new QueryParseException("Filter requires 'field', 'op', and 'value'");
            }
            filters.add(new Filter(fieldNode.asText(), opNode.asText(), jsonNodeToValue(valueNode)));
        }
        return filters;
    }

    private static TimeWindow parseTime(JsonNode node) throws QueryParseException {
        if (node == null) {
            return null;
        }
        if (!node.isObject()) {
            throw new QueryParseException("'time' must be an object");
        }
        rejectUnknownKeys(node, TIME_KEYS, "time");

        Duration relative = parseDuration(node.get("relative"));
        Instant from = parseInstant(node.get("from"), "from");
        Instant to = parseInstant(node.get("to"), "to");
        return new TimeWindow(relative, from, to);
    }

    private static Duration parseDuration(JsonNode node) throws QueryParseException {
        if (node == null) {
            return null;
        }
        if (!node.isTextual()) {
            throw new QueryParseException("'relative' must be a string");
        }
        try {
            return Duration.parse(node.asText());
        } catch (DateTimeParseException e) {
            throw new QueryParseException("Invalid 'relative' duration: " + node.asText());
        }
    }

    private static Instant parseInstant(JsonNode node, String name) throws QueryParseException {
        if (node == null) {
            return null;
        }
        if (!node.isTextual()) {
            throw new QueryParseException("'" + name + "' must be a string");
        }
        try {
            return Instant.parse(node.asText());
        } catch (DateTimeParseException e) {
            throw new QueryParseException("Invalid '" + name + "' instant: " + node.asText());
        }
    }

    private static List<String> parseGroupBy(JsonNode node) throws QueryParseException {
        List<String> groupBy = new ArrayList<>();
        if (node == null) {
            return groupBy;
        }
        if (!node.isArray()) {
            throw new QueryParseException("'group_by' must be an array");
        }
        for (JsonNode g : node) {
            if (!g.isTextual()) {
                throw new QueryParseException("'group_by' entries must be strings");
            }
            groupBy.add(g.asText());
        }
        return groupBy;
    }

    private static Integer parseLimit(JsonNode node) throws QueryParseException {
        if (node == null) {
            return null;
        }
        if (!node.isIntegralNumber()) {
            throw new QueryParseException("'limit' must be an integer");
        }
        if (!node.canConvertToInt()) {
            // asInt() would wrap (4294967396 → 100) and slip past the 1..1000 check; saturate so it is rejected.
            return node.bigIntegerValue().signum() > 0 ? Integer.MAX_VALUE : Integer.MIN_VALUE;
        }
        return node.asInt();
    }

    private static Object jsonNodeToValue(JsonNode node) {
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isIntegralNumber()) {
            long l = node.asLong();
            return (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) ? (Object) (int) l : (Object) l;
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode child : node) {
                list.add(jsonNodeToValue(child));
            }
            return list;
        }
        return null;
    }
}
