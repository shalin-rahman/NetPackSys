package core.llm.grounding;

import core.llm.query.CompiledQuery;
import core.llm.query.QueryResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public record EvidenceBundle(String question, CompiledQuery provenance, List<EvidenceItem> items, boolean truncated) {

    private static final int DEFAULT_MAX_ITEMS = 50;

    public static EvidenceBundle from(String question, String captureId, CompiledQuery q, QueryResult r) {
        return from(question, captureId, q, r, DEFAULT_MAX_ITEMS);
    }

    public static EvidenceBundle from(String question, String captureId, CompiledQuery q, QueryResult r, int maxItems) {
        List<String> columns = r.columns();
        List<List<Object>> rows = r.rows();
        List<Long> frameNos = r.frameNos();
        boolean truncated = rows.size() > maxItems;
        int limit = Math.min(rows.size(), maxItems);

        List<EvidenceItem> items = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            List<Object> row = rows.get(i);
            Map<String, Object> fields = new LinkedHashMap<>();
            for (int c = 0; c < columns.size(); c++) {
                fields.put(columns.get(c), row.get(c));
            }
            Long frameNo = i < frameNos.size() ? frameNos.get(i) : null;
            items.add(new EvidenceItem("E" + (i + 1), captureId, frameNo, fields));
        }
        return new EvidenceBundle(question, q, items, truncated);
    }

    public Optional<EvidenceItem> byId(String id) {
        return items.stream().filter(item -> item.id().equals(id)).findFirst();
    }
}
