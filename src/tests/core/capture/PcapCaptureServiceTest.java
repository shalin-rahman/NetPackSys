package core.capture;

import org.junit.jupiter.api.Test;
import org.pcap4j.core.PcapNativeException;
import org.pcap4j.packet.Packet;
import org.pcap4j.packet.UnknownPacket;

import java.io.EOFException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The read loop of the live capture service, driven by a scripted packet source (no Npcap needed). */
class PcapCaptureServiceTest {

    private static final Packet PACKET = UnknownPacket.newPacket(new byte[]{1, 2, 3}, 0, 3);

    /** Each step is a Packet to return or an Exception to throw. */
    private static PcapCaptureService scripted(Object... steps) {
        Deque<Object> script = new ArrayDeque<>(List.of(steps));
        return new PcapCaptureService(() -> {
            Object step = script.remove();
            if (step instanceof Exception e) {
                throw e;
            }
            return (Packet) step;
        });
    }

    @Test
    void readErrorPropagatesAfterThePacketsBeforeIt() {
        PcapNativeException gone = new PcapNativeException("The device has been removed");
        AtomicInteger handled = new AtomicInteger();

        try (PcapCaptureService capture = scripted(PACKET, PACKET, gone)) {
            Exception thrown = assertThrows(PcapNativeException.class,
                    () -> capture.startCapture(stub -> handled.incrementAndGet() > 0, 5));
            assertSame(gone, thrown);
        }
        assertEquals(2, handled.get());
    }

    @Test
    void readTimeoutIsNotAFailure() throws Exception {
        AtomicInteger handled = new AtomicInteger();

        try (PcapCaptureService capture = scripted(new TimeoutException(), PACKET)) {
            capture.startCapture(stub -> handled.incrementAndGet() < 1, 5);
        }
        assertEquals(1, handled.get());
    }

    @Test
    void endOfInputStopsNormally() throws Exception {
        AtomicInteger handled = new AtomicInteger();

        try (PcapCaptureService capture = scripted(PACKET, new EOFException())) {
            capture.startCapture(stub -> handled.incrementAndGet() > 0, 5);
        }
        assertEquals(1, handled.get());
    }
}
