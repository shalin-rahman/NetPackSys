package core.llm.grounding;

import core.llm.query.CompiledQuery;
import core.llm.query.QueryResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class EvidenceBundleTest {

    private static CompiledQuery sampleQuery() {
        return new CompiledQuery("SELECT * FROM packets WHERE capture_id = ?", List.of("cap1"));
    }

    @Test
    public void idsAssignedInOrderAndFrameNosCarried() {
        QueryResult r = new QueryResult(
                List.of("frame_no", "src_ip"),
                List.of(
                        List.of(1L, "1.1.1.1"),
                        List.of(2L, "2.2.2.2"),
                        List.of(3L, "3.3.3.3")),
                List.of(1L, 2L, 3L),
                5L);

        EvidenceBundle bundle = EvidenceBundle.from("who talked?", "cap1", sampleQuery(), r, 50);

        assertEquals(3, bundle.items().size());
        assertEquals(List.of("E1", "E2", "E3"),
                bundle.items().stream().map(EvidenceItem::id).toList());
        assertTrue(bundle.byId("E2").isPresent());
        assertEquals(2L, bundle.byId("E2").get().frameNo());
        assertEquals("2.2.2.2", bundle.byId("E2").get().fields().get("src_ip"));
        assertFalse(bundle.truncated());
    }

    @Test
    public void truncatesAt50() {
        List<List<Object>> rows = new ArrayList<>();
        List<Long> frameNos = new ArrayList<>();
        for (long i = 1; i <= 80; i++) {
            rows.add(List.of(i));
            frameNos.add(i);
        }
        QueryResult r = new QueryResult(List.of("frame_no"), rows, frameNos, 5L);

        EvidenceBundle bundle = EvidenceBundle.from("list packets", "cap1", sampleQuery(), r, 50);

        assertEquals(50, bundle.items().size());
        assertTrue(bundle.truncated());
    }

    @Test
    public void aggregateResultHasNullFrameNo() {
        QueryResult r = new QueryResult(List.of("cnt"), List.of(List.of(42)), List.of(), 5L);

        EvidenceBundle bundle = EvidenceBundle.from("how many?", "cap1", sampleQuery(), r, 50);

        assertEquals(1, bundle.items().size());
        assertNull(bundle.items().get(0).frameNo());
        assertEquals(42, bundle.items().get(0).fields().get("cnt"));
    }
}
