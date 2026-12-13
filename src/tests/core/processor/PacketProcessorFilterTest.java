package core.processor;

import core.Config;
import core.PacketProcessor;
import core.PcapPacketStub;
import core.formatter.TabRowPacketFormatter;
import core.parser.FrameParser;
import core.parser.LinkParser;
import core.parser.NetworkParser;
import core.parser.TransportParser;
import core.support.TestOutputWriter;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Filter names typed by the user must match what the parsers actually emit. */
class PacketProcessorFilterTest {

    @ParameterizedTest(name = "filter {0} on {1} packet -> {2}")
    @CsvSource({
            // application-protocol filters
            "TLS,   tls,  1",
            "HTTPS, tls,  1",   // alias normalized by Config
            "tls,   tls,  1",   // case-insensitive via Config.parseProtocols
            "HTTP,  tls,  0",
            "DNS,   dns,  1",
            "HTTP,  http, 1",
            // transport-protocol filters
            "TCP,   http, 1",
            "TCP,   tls,  1",
            "TCP,   dns,  0",
            "UDP,   dns,  1",
            "UDP,   http, 0",
            "ALL,   dns,  1"
    })
    void filterMatchesEmittedLabels(String filterInput, String packetKind, long expected) {
        Set<String> protocols = new Config("sim", "SIM", 1, Config.parseProtocols(filterInput), "unused").protocols();
        var processor = new PacketProcessor(
                List.of(new FrameParser("SIM"), new LinkParser(), new NetworkParser(), new TransportParser()),
                new TabRowPacketFormatter(),
                new TestOutputWriter(),
                new TestOutputWriter(),
                protocols
        );

        processor.process(stub(packetKind).apply(1), 1);

        assertEquals(expected, processor.getFilteredPacketCount());
    }

    private static LongFunction<PcapPacketStub> stub(String kind) {
        return switch (kind) {
            case "http" -> SyntheticPacketFactory::httpRequestStub;
            case "dns" -> SyntheticPacketFactory::dnsQueryStub;
            case "tls" -> SyntheticPacketFactory::tlsClientHelloStub;
            default -> throw new IllegalArgumentException(kind);
        };
    }
}
