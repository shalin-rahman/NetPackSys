package core.llm.query;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class QueryValidatorTest {

    private final QueryValidator validator = new QueryValidator();

    @Test
    public void validPortExampleIsOk() {
        String json = "{\"intent\":\"LIST_HOSTS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]," +
                "\"time\":{\"relative\":\"PT10M\"},\"group_by\":[\"src_ip\"],\"limit\":100}";

        ValidationResult result = validator.validate(json, Role.ANALYST);

        assertTrue(result.ok());
        assertTrue(result.reasons().isEmpty());
    }

    @Test
    public void realHostNamesAreNotMistakenForSql() {
        for (String host : new String[]{"xn--80ak6aa92e.com", "update.microsoft.com", "select.example.org"}) {
            String json = "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"contains\",\"value\":\""
                    + host + "\"}],\"limit\":10}";
            assertTrue(validator.validate(json, Role.ANALYST).ok(), host);
        }
        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"x' UNION SELECT 1\"}],\"limit\":10}",
                Role.ANALYST, RejectReason.SQL_FRAGMENT);
    }

    @Test
    public void limitBeyondIntIsTooHighNotWrapped() {
        assertOnlyReason("{\"intent\":\"COUNT\",\"limit\":4294967396}", Role.ANALYST, RejectReason.LIMIT_TOO_HIGH);
        assertOnlyReason("{\"intent\":\"COUNT\",\"limit\":-4294967296}", Role.ANALYST, RejectReason.LIMIT_TOO_HIGH);
        assertOnlyReason("{\"intent\":\"COUNT\",\"limit\":99999999999999999999999}", Role.ANALYST, RejectReason.LIMIT_TOO_HIGH);
    }

    @Test
    public void oneCasePerRejectReason() {
        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"limit\":10,",
                Role.ANALYST, RejectReason.MALFORMED_JSON);

        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"nonexistent_field\",\"op\":\"=\",\"value\":\"x\"}],\"limit\":10}",
                Role.ANALYST, RejectReason.UNKNOWN_FIELD);

        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"~=\",\"value\":80}],\"limit\":10}",
                Role.ANALYST, RejectReason.UNKNOWN_OP);

        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":\"not-a-number\"}],\"limit\":10}",
                Role.ANALYST, RejectReason.BAD_VALUE_TYPE);

        assertOnlyReason(
                "{\"intent\":\"COUNT\"}",
                Role.ANALYST, RejectReason.LIMIT_MISSING);

        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"limit\":5000}",
                Role.ANALYST, RejectReason.LIMIT_TOO_HIGH);

        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"x\"}],\"limit\":10}",
                Role.VIEWER, RejectReason.FORBIDDEN_FIELD_FOR_ROLE);

        assertOnlyReason(
                "{\"intent\":\"UNSUPPORTED\",\"limit\":10}",
                Role.ANALYST, RejectReason.UNSUPPORTED_INTENT);

        assertOnlyReason(
                "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"x; DROP TABLE packets\"}],\"limit\":10}",
                Role.ANALYST, RejectReason.SQL_FRAGMENT);
    }

    private void assertOnlyReason(String json, Role role, RejectReason expected) {
        ValidationResult result = validator.validate(json, role);
        assertFalse(result.ok(), "expected rejection for: " + json);
        assertEquals(java.util.List.of(expected), result.reasons(), "for: " + json);
    }

    @Test
    public void unknownTopLevelKeyIsMalformedJson() {
        String json = "{\"intent\":\"COUNT\",\"limit\":10,\"bogus\":1}";

        ValidationResult result = validator.validate(json, Role.ANALYST);

        assertFalse(result.ok());
        assertEquals(java.util.List.of(RejectReason.MALFORMED_JSON), result.reasons());
    }

    @Test
    public void containsOnNumericFieldIsUnknownOp() {
        String json = "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"contains\",\"value\":\"22\"}],\"limit\":10}";

        ValidationResult result = validator.validate(json, Role.ANALYST);

        assertFalse(result.ok());
        assertEquals(java.util.List.of(RejectReason.UNKNOWN_OP), result.reasons());
    }

    @Test
    public void inWith51ValuesIsBadValueType() {
        StringBuilder values = new StringBuilder();
        for (int i = 0; i < 51; i++) {
            if (i > 0) values.append(',');
            values.append(i);
        }
        String json = "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"in\",\"value\":[" + values + "]}],\"limit\":10}";

        ValidationResult result = validator.validate(json, Role.ANALYST);

        assertFalse(result.ok());
        assertEquals(java.util.List.of(RejectReason.BAD_VALUE_TYPE), result.reasons());
    }

    @Test
    public void unsupportedIntentIsUnsupportedIntent() {
        String json = "{\"intent\":\"UNSUPPORTED\",\"limit\":10}";

        ValidationResult result = validator.validate(json, Role.ANALYST);

        assertFalse(result.ok());
        assertEquals(java.util.List.of(RejectReason.UNSUPPORTED_INTENT), result.reasons());
    }
}
