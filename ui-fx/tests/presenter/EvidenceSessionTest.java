package presenter;

import core.evidence.PacketEvidence;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenceSessionTest {

    private static PacketEvidence row(long frameNo) {
        return new PacketEvidence("cap", frameNo, Instant.now(), "10.0.0.1", "10.0.0.2", 1234, 80,
                "TCP", "HTTP", 100, 1.0, "GET /", Map.of());
    }

    @Test
    void open_withThreeRows_countMatches() throws Exception {
        try (EvidenceSession session = EvidenceSession.open("cap", List.of(row(1), row(2), row(3)))) {
            assertEquals(3, session.store().count(session.captureId()));
        }
    }

    @Test
    void close_deletesTempFile_andSecondCloseDoesNotThrow() throws Exception {
        EvidenceSession session = EvidenceSession.open("cap", List.of(row(1)));
        Path dbFile = session.dbFile();
        assertTrue(Files.exists(dbFile));

        session.close();

        assertFalse(Files.exists(dbFile));
        assertDoesNotThrow(session::close);
    }
}
