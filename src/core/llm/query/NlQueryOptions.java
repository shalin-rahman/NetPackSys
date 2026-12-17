package core.llm.query;

/**
 * How {@link NlQueryService} asks: {@code jsonOutput} requests the provider's JSON mode, {@code maxRepairs}
 * (clamped to 0 or 1) allows one repair call after a rejection that is not a safety refusal.
 */
public record NlQueryOptions(boolean jsonOutput, int maxRepairs) {

    public NlQueryOptions {
        maxRepairs = Math.max(0, Math.min(1, maxRepairs));
    }

    public static NlQueryOptions baseline() {
        return new NlQueryOptions(false, 0);
    }

    public static NlQueryOptions jsonOnly() {
        return new NlQueryOptions(true, 0);
    }

    public static NlQueryOptions jsonRepair() {
        return new NlQueryOptions(true, 1);
    }
}
