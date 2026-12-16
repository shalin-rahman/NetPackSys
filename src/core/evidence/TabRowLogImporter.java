package core.evidence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TabRowLogImporter {

    private static final String BLOCK_END = "----";
    private static final String NOT_TERMINATED = "Last block not terminated by ---- (log may be truncated)";

    public record Result(List<PacketEvidence> rows, int skippedBlocks, List<String> warnings) {}

    public Result parse(String captureId, List<String> lines) {
        return parseLines(captureId, lines.iterator());
    }

    public Result importFile(String captureId, Path log, SqliteEvidenceStore store) throws IOException {
        Result result;
        try (var lines = Files.lines(log)) {
            result = parseLines(captureId, lines.iterator());
        }
        try {
            store.insertAll(result.rows());
        } catch (SQLException e) {
            throw new IOException(e);
        }
        return result;
    }

    private Result parseLines(String captureId, Iterator<String> lines) {
        Blocks blocks = new Blocks(captureId);
        Map<String, Map<String, String>> block = new LinkedHashMap<>();

        while (lines.hasNext()) {
            String line = lines.next();
            if (BLOCK_END.equals(line)) {
                blocks.end(block);
                block = new LinkedHashMap<>();
                continue;
            }
            if (line.isEmpty()) {
                continue;
            }

            int tab = line.indexOf('\t');
            String layerName = tab < 0 ? line : line.substring(0, tab);
            String rest = tab < 0 ? "" : line.substring(tab + 1);

            Map<String, String> fields = block.computeIfAbsent(layerName, k -> new LinkedHashMap<>());
            if (!rest.isEmpty()) {
                for (String kv : rest.split("\t")) {
                    int eq = kv.indexOf('=');
                    if (eq < 0) {
                        continue;
                    }
                    fields.put(kv.substring(0, eq), kv.substring(eq + 1));
                }
            }
        }

        // A log cut off mid-capture may lack the final separator (TableLogProcessor reads it the same way).
        if (!block.isEmpty()) {
            int before = blocks.rows.size();
            blocks.end(block);
            if (blocks.rows.size() > before) {
                blocks.warnings.add(NOT_TERMINATED);
            }
        }

        return new Result(blocks.rows, blocks.skippedBlocks, blocks.warnings);
    }

    /** Per-parse state: rows so far, skipped blocks, and an older-layout DELAY_SUMMARY waiting for its packet. */
    private final class Blocks {
        private final String captureId;
        private final List<PacketEvidence> rows = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private int skippedBlocks;
        private Map<String, String> carriedSummary;

        private Blocks(String captureId) {
            this.captureId = captureId;
        }

        private void end(Map<String, Map<String, String>> block) {
            Map<String, String> summary = block.get("DELAY_SUMMARY");
            if (!block.containsKey("FRAME") && summary != null) {
                // Older layout: a summary-only block belongs to the packet that follows it.
                carriedSummary = summary;
                return;
            }
            if (block.containsKey("FRAME")) {
                if (summary == null && carriedSummary != null) {
                    block.put("DELAY_SUMMARY", carriedSummary);
                }
                carriedSummary = null;
            }
            PacketEvidence row = buildRow(captureId, block);
            if (row == null) {
                skippedBlocks++;
                warnings.add("Skipped block without FRAME.FrameNo");
            } else {
                rows.add(row);
            }
        }
    }

    private PacketEvidence buildRow(String captureId, Map<String, Map<String, String>> block) {
        Map<String, String> frame = block.get("FRAME");
        String frameNoStr = frame == null ? null : frame.get("FrameNo");
        if (frameNoStr == null) {
            return null;
        }

        long frameNo;
        try {
            frameNo = Long.parseLong(frameNoStr);
        } catch (NumberFormatException e) {
            return null;
        }

        Instant ts = parseTimestamp(frame.get("Timestamp"));
        int length = parseIntOr(frame.get("Len"), 0);

        Map<String, String> network = block.get("NETWORK");
        String srcIp = network == null ? null : network.get("SrcIP");
        String dstIp = network == null ? null : network.get("DstIP");

        Map<String, String> transport = block.get("TRANSPORT");
        Integer srcPort = transport == null ? null : parseIntNullable(transport.get("SrcPort"));
        Integer dstPort = transport == null ? null : parseIntNullable(transport.get("DstPort"));
        // ICMP (and other non-TCP/UDP traffic) has no TRANSPORT layer; keep its IP protocol name so statistics and
        // Ask can still count it. Unknown(n) protocols stay null.
        String transportProto = transport != null ? transport.get("Proto")
                : network == null ? null : knownNetworkProto(network.get("ProtoName"));

        Map<String, String> app = block.get("APP");
        String appProto = null;
        Map<String, String> appFields = new LinkedHashMap<>();
        String info = "";
        if (app != null) {
            appProto = app.get("AppProto");
            for (Map.Entry<String, String> e : app.entrySet()) {
                if (!"AppProto".equals(e.getKey())) {
                    appFields.put(e.getKey(), e.getValue());
                }
            }
            info = switch (appProto == null ? "" : appProto) {
                case "HTTP" -> app.getOrDefault("FirstLine", "");
                case "DNS" -> app.getOrDefault("Query", "");
                case "TLS" -> app.getOrDefault("SNI", "");
                default -> "";
            };
        }

        Map<String, String> delaySummary = block.get("DELAY_SUMMARY");
        Double totalDelayMs = delaySummary == null ? null : parseDelayMs(delaySummary.get("TotalNodalDelay"));

        return new PacketEvidence(captureId, frameNo, ts, srcIp, dstIp, srcPort, dstPort,
                transportProto, appProto, length, totalDelayMs, info, appFields);
    }

    private static String knownNetworkProto(String protoName) {
        return protoName == null || protoName.startsWith("Unknown") ? null : protoName;
    }

    private static Instant parseTimestamp(String raw) {
        if (raw == null) {
            return Instant.EPOCH;
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException e) {
            return Instant.EPOCH;
        }
    }

    private static int parseIntOr(String raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Integer parseIntNullable(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double parseDelayMs(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.endsWith("ms")) {
            s = s.substring(0, s.length() - 2).trim();
        }
        s = s.replace(',', '.');
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
