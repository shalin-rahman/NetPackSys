package core.llm.query;

import java.util.List;

public record CompiledQuery(String sql, List<Object> params) {
}
