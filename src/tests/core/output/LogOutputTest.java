package core.output;

import core.PacketProcessor;
import core.formatter.TabRowPacketFormatter;
import core.parser.FrameParser;
import core.parser.LinkParser;
import core.parser.NetworkParser;
import core.parser.TransportParser;
import core.support.TestOutputWriter;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LogOutputTest {

    @Test
    void fileWriterOverwritesPreviousCapture(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("log.txt");

        try (FileOutputWriter first = new FileOutputWriter(log.toString())) {
            first.writeRows(List.of("old-run"));
        }
        try (FileOutputWriter second = new FileOutputWriter(log.toString())) {
            second.writeRows(List.of("new-run"));
        }

        assertEquals(List.of("new-run"), Files.readAllLines(log));
    }

    @Test
    void formatterWritesOneBlockPerPacketWithSummaryLast() {
        TestOutputWriter out = new TestOutputWriter();
        var processor = new PacketProcessor(
                List.of(new FrameParser("SIM"), new LinkParser(), new NetworkParser(), new TransportParser()),
                new TabRowPacketFormatter(),
                new TestOutputWriter(),
                out,
                Set.of("ALL")
        );

        processor.process(SyntheticPacketFactory.httpRequestStub(1), 1);

        List<String> rows = out.rows();
        assertEquals(1, rows.stream().filter("----"::equals).count(), "exactly one separator per packet");
        assertEquals("----", rows.get(rows.size() - 1));
        assertTrue(rows.get(0).startsWith("FRAME\t"), "block starts with FRAME");
        assertTrue(rows.get(rows.size() - 2).startsWith("DELAY_SUMMARY\t"), "summary is the last row of the block");
    }
}
