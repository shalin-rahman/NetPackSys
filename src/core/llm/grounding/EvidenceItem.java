package core.llm.grounding;

import java.util.Map;

public record EvidenceItem(String id, String captureId, Long frameNo, Map<String, Object> fields) {
}
