package core.llm;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tries an ordered list of clients (primary keys, then each fallback profile's keys). On a rate-limit, overload or
 * auth failure it moves on to the next entry and retries the same request; any other failure is rethrown. The move is
 * sticky: later calls start at the new entry and never go back to an earlier one.
 */
public final class FailoverLlmClient implements LlmClient {

    /** One (profile, key) client; {@code label} names the env var, never the key itself. */
    public record Entry(String label, LlmClient client) {
    }

    private static final Set<Integer> SWITCH_STATUSES = Set.of(429, 503, 529, 401, 403);

    private final List<Entry> entries;
    private final Consumer<String> notice;
    private final AtomicInteger current = new AtomicInteger();

    public FailoverLlmClient(List<Entry> entries) {
        this(entries, System.err::println);
    }

    FailoverLlmClient(List<Entry> entries, Consumer<String> notice) {
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("FailoverLlmClient needs at least one entry");
        }
        this.entries = List.copyOf(entries);
        this.notice = notice;
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        LlmException last = null;
        for (int i = current.get(); i < entries.size(); i++) {
            try {
                return entries.get(i).client().complete(req);
            } catch (LlmException e) {
                if (!SWITCH_STATUSES.contains(e.statusCode())) {
                    throw e;
                }
                last = e;
                if (i + 1 < entries.size()) {
                    current.accumulateAndGet(i + 1, Math::max);
                    notice.accept("LLM: " + entries.get(i).label() + " failed with HTTP " + e.statusCode()
                            + "; switching to " + entries.get(i + 1).label());
                }
            }
        }
        throw last; // non-null: current never passes the last entry, so the loop ran and every entry failed
    }
}
