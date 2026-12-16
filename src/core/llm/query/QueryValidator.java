package core.llm.query;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates a {@link QuerySpec} the LLM emitted as JSON, rejecting anything outside the closed language. */
public final class QueryValidator {

    private static final Set<String> WHITELIST = Set.of(
            "ts", "src_ip", "dst_ip", "src_port", "dst_port", "transport", "app_proto",
            "length", "total_delay_ms", "info");
    private static final Set<String> STRING_FIELDS = Set.of("src_ip", "dst_ip", "transport", "app_proto", "info");
    private static final Set<String> ALLOWED_OPS = Set.of("=", "!=", "<", "<=", ">", ">=", "in", "contains");
    /**
     * Values are bound as SQL parameters, so this is a tripwire, not the defence. It flags only shapes no network
     * value has: a chained statement, UNION SELECT, a block comment. Bare words ("update.microsoft.com") and "--"
     * (punycode "xn--") are real traffic and pass.
     */
    private static final Pattern SQL_FRAGMENT_PATTERN = Pattern.compile(
            ";\\s*(select|insert|update|delete|drop|alter|attach|pragma)\\b|\\bunion\\s+(all\\s+)?select\\b|/\\*",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_IN_VALUES = 50;
    private static final int MAX_LIMIT = 1000;
    private static final Duration MAX_RELATIVE_WINDOW = Duration.ofDays(7);

    public ValidationResult validate(String json, Role role) {
        QuerySpec spec;
        try {
            spec = QuerySpec.fromJson(json);
        } catch (QueryParseException e) {
            return new ValidationResult(false, List.of(RejectReason.MALFORMED_JSON));
        }
        return validate(spec, role);
    }

    /** Re-validates an already-parsed spec (e.g. before compiling it to SQL) without a JSON round-trip. */
    public ValidationResult validate(QuerySpec spec, Role role) {
        if (spec.intent() == QueryIntent.UNSUPPORTED) {
            return new ValidationResult(false, List.of(RejectReason.UNSUPPORTED_INTENT));
        }

        List<RejectReason> reasons = new ArrayList<>();

        for (Filter filter : spec.filters()) {
            checkFilter(filter, role, reasons);
        }

        for (String field : spec.groupBy()) {
            if (!isWhitelisted(field)) {
                addOnce(reasons, RejectReason.UNKNOWN_FIELD);
            } else if (!AccessPolicy.isFieldAllowed(role, field)) {
                addOnce(reasons, RejectReason.FORBIDDEN_FIELD_FOR_ROLE);
            }
        }

        if (spec.time() != null && spec.time().relative() != null
                && spec.time().relative().compareTo(MAX_RELATIVE_WINDOW) > 0) {
            addOnce(reasons, RejectReason.BAD_VALUE_TYPE);
        }

        if (spec.limit() == null) {
            addOnce(reasons, RejectReason.LIMIT_MISSING);
        } else if (spec.limit() < 1 || spec.limit() > MAX_LIMIT) {
            addOnce(reasons, RejectReason.LIMIT_TOO_HIGH);
        }

        return new ValidationResult(reasons.isEmpty(), reasons);
    }

    private void checkFilter(Filter filter, Role role, List<RejectReason> reasons) {
        String field = filter.field();
        String op = filter.op();
        Object value = filter.value();

        if (!isWhitelisted(field)) {
            addOnce(reasons, RejectReason.UNKNOWN_FIELD);
            return;
        }

        if (!ALLOWED_OPS.contains(op)) {
            addOnce(reasons, RejectReason.UNKNOWN_OP);
            return;
        }

        boolean isStringField = isStringField(field);

        if ("contains".equals(op) && !isStringField) {
            addOnce(reasons, RejectReason.UNKNOWN_OP);
            return;
        }

        if ("in".equals(op)) {
            checkInValue(value, isStringField, reasons);
        } else if (!valueMatchesType(value, isStringField)) {
            addOnce(reasons, RejectReason.BAD_VALUE_TYPE);
        } else {
            checkSqlFragment(List.of(value), reasons);
        }

        if (!AccessPolicy.isFieldAllowed(role, field)) {
            addOnce(reasons, RejectReason.FORBIDDEN_FIELD_FOR_ROLE);
        }
    }

    private void checkInValue(Object value, boolean isStringField, List<RejectReason> reasons) {
        if (!(value instanceof List<?> list)) {
            addOnce(reasons, RejectReason.BAD_VALUE_TYPE);
            return;
        }
        if (list.size() > MAX_IN_VALUES) {
            addOnce(reasons, RejectReason.BAD_VALUE_TYPE);
            return;
        }
        for (Object element : list) {
            if (!valueMatchesType(element, isStringField)) {
                addOnce(reasons, RejectReason.BAD_VALUE_TYPE);
                return;
            }
        }
        checkSqlFragment(list, reasons);
    }

    private void checkSqlFragment(List<?> values, List<RejectReason> reasons) {
        for (Object v : values) {
            if (v instanceof String s && SQL_FRAGMENT_PATTERN.matcher(s).find()) {
                addOnce(reasons, RejectReason.SQL_FRAGMENT);
                return;
            }
        }
    }

    private boolean valueMatchesType(Object value, boolean isStringField) {
        if (value == null) {
            return false;
        }
        return isStringField ? value instanceof String : value instanceof Number;
    }

    private boolean isWhitelisted(String field) {
        return WHITELIST.contains(field) || (field != null && field.startsWith("app.") && field.length() > 4);
    }

    private boolean isStringField(String field) {
        return STRING_FIELDS.contains(field) || field.startsWith("app.");
    }

    private void addOnce(List<RejectReason> reasons, RejectReason reason) {
        if (!reasons.contains(reason)) {
            reasons.add(reason);
        }
    }
}
