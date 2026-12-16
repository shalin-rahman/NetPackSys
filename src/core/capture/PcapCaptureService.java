package core.capture;

import core.PcapPacketStub;

import org.pcap4j.core.PcapHandle;
import org.pcap4j.core.PcapNativeException;
import org.pcap4j.core.PcapNetworkInterface;
import org.pcap4j.core.Pcaps;

import java.io.EOFException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

public final class PcapCaptureService implements CaptureService {
    /** The blocking read, separate from the handle so the loop can be tested without Npcap. */
    interface PacketSource {
        Captured next() throws Exception;
    }

    /** A packet and its pcap header time; {@code ts} is null when the header carries none. */
    record Captured(org.pcap4j.packet.Packet packet, Instant ts) {
    }

    private final PcapHandle handle;
    private final PacketSource source;
    private final AtomicLong frameCounter = new AtomicLong(0);
    private volatile boolean shouldStop = false;

    public PcapCaptureService(String iface) throws PcapNativeException {
        PcapNetworkInterface nif = Pcaps.getDevByName(iface);
        if (nif == null) throw new PcapNativeException("Interface not found: " + iface);
        this.handle = nif.openLive(65536, PcapNetworkInterface.PromiscuousMode.PROMISCUOUS, 50);
        // getNextPacket() returns null for a read error as well as a timeout; only the Ex read tells them apart.
        this.source = () -> {
            org.pcap4j.packet.Packet packet = handle.getNextPacketEx();
            Timestamp ts = handle.getTimestamp();
            return new Captured(packet, ts == null ? null : ts.toInstant());
        };
    }

    PcapCaptureService(PacketSource source) {
        this.handle = null;
        this.source = source;
    }

    @Override
    public void startCapture(PacketHandler handler, int maxSeconds) throws Exception {
        final long startTime = System.currentTimeMillis();
        final long timeoutMs = maxSeconds * 1000L;

        try {
            while (!shouldStop && (System.currentTimeMillis() - startTime) < timeoutMs) {
                Captured captured;
                try {
                    captured = source.next();
                } catch (TimeoutException e) {
                    Thread.sleep(10);
                    continue;
                } catch (EOFException e) {
                    break;
                }

                final long frameNo = frameCounter.incrementAndGet();
                final org.pcap4j.packet.Packet packet = captured.packet();
                final byte[] rawData = packet.getRawData();
                // The pcap header time, not the read time: Npcap hands packets over in bursts.
                final Instant timestamp = captured.ts() != null ? captured.ts() : Instant.now();

                final PcapPacketStub stub = new PcapPacketStub(
                        frameNo,
                        rawData,
                        timestamp,
                        packet.length(),
                        rawData.length
                );

                if (!handler.handle(stub)) {
                    break;
                }
            }
        } catch (InterruptedException e) {
            // A deliberate stop, not a failure.
            Thread.currentThread().interrupt();
            System.out.println("Capture interrupted by user");
        } catch (Exception e) {
            // T16: any other error propagates, so the caller reports a failed (or partial) capture. The one exception
            // is an error raised because close() was called mid-read (shouldStop is set first): that is a stop too.
            if (!shouldStop) {
                throw e;
            }
        }
    }

    @Override
    public void close() {
        shouldStop = true;
        if (handle != null && handle.isOpen()) {
            handle.close();
        }
    }
}


