package core.llm.query;

/** VIEWER may not read payload-derived fields (info, app.*); ANALYST may use all whitelisted fields. */
public final class AccessPolicy {

    private AccessPolicy() {
    }

    public static boolean isFieldAllowed(Role role, String field) {
        if (role == Role.ANALYST) {
            return true;
        }
        return !isPayloadDerived(field);
    }

    private static boolean isPayloadDerived(String field) {
        return "info".equals(field) || (field != null && field.startsWith("app."));
    }
}
