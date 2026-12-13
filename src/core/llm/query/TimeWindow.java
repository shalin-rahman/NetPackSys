package core.llm.query;

import java.time.Duration;
import java.time.Instant;

public record TimeWindow(Duration relative, Instant from, Instant to) {
}
