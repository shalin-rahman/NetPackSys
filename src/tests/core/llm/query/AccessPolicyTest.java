package core.llm.query;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class AccessPolicyTest {

    private final QueryValidator validator = new QueryValidator();

    @Test
    public void viewerWithInfoFilterIsForbiddenAnalystSameSpecIsOk() {
        String json = "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"x\"}],\"limit\":10}";

        ValidationResult viewerResult = validator.validate(json, Role.VIEWER);
        assertFalse(viewerResult.ok());
        assertEquals(java.util.List.of(RejectReason.FORBIDDEN_FIELD_FOR_ROLE), viewerResult.reasons());

        ValidationResult analystResult = validator.validate(json, Role.ANALYST);
        assertTrue(analystResult.ok());
        assertTrue(analystResult.reasons().isEmpty());
    }

    @Test
    public void viewerGroupByAppFieldIsForbidden() {
        String json = "{\"intent\":\"COUNT\",\"group_by\":[\"app.SNI\"],\"limit\":10}";

        ValidationResult viewerResult = validator.validate(json, Role.VIEWER);
        assertFalse(viewerResult.ok());
        assertEquals(java.util.List.of(RejectReason.FORBIDDEN_FIELD_FOR_ROLE), viewerResult.reasons());

        ValidationResult analystResult = validator.validate(json, Role.ANALYST);
        assertTrue(analystResult.ok());
    }

    @Test
    public void isFieldAllowedDirectly() {
        assertFalse(AccessPolicy.isFieldAllowed(Role.VIEWER, "info"));
        assertFalse(AccessPolicy.isFieldAllowed(Role.VIEWER, "app.SNI"));
        assertTrue(AccessPolicy.isFieldAllowed(Role.VIEWER, "dst_port"));
        assertTrue(AccessPolicy.isFieldAllowed(Role.ANALYST, "info"));
        assertTrue(AccessPolicy.isFieldAllowed(Role.ANALYST, "app.SNI"));
    }
}
