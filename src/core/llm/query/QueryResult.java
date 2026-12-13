package core.llm.query;

import java.util.List;

public record QueryResult(List<String> columns, List<List<Object>> rows, List<Long> frameNos, long dbMillis) {
}
