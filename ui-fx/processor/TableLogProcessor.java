package processor;

import model.PacketRecord;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Turns the analyzer log into one table row per packet.
 *
 * A packet is a block of lines ending in "----" that contains a FRAME line. Two layouts are accepted:
 *   current: FRAME, LINK, NETWORK, TRANSPORT, APP, DELAY_SUMMARY, ----
 *   older:   DELAY_SUMMARY, ----, FRAME, ..., APP, ----   (summary in its own block, before its packet)
 * A block without a FRAME line never becomes a row; a lone DELAY_SUMMARY is carried to the next packet.
 */
public class TableLogProcessor implements LogProcessor<PacketRecord> {

    @Override
    public List<PacketRecord> process(List<String> lines) {
        List<PacketRecord> records = new ArrayList<>();
        if (lines == null) return records;

        List<String> block = new ArrayList<>();
        String carriedSummary = null;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            if (!trimmed.equals("----")) {
                block.add(line);
                continue;
            }

            carriedSummary = endBlock(block, carriedSummary, records);
            block.clear();
        }
        // A log cut off mid-capture may lack the final separator.
        endBlock(block, carriedSummary, records);
        // The analyzer decodes packets in parallel and writes each block when it finishes, so the log is in
        // completion order. Frame numbers are given in capture order; sort on them (stable for duplicates).
        records.sort(Comparator.comparingLong(PacketRecord::frameNo));
        return records;
    }

    /** Emits a record if the block is a packet; returns the delay summary to carry to the next block. */
    private String endBlock(List<String> block, String carriedSummary, List<PacketRecord> records) {
        String frame = find(block, "FRAME");
        String summary = find(block, "DELAY_SUMMARY");

        if (frame == null) {
            // Older layout: a summary-only block belongs to the packet that follows it.
            return summary != null ? summary : carriedSummary;
        }

        StringBuilder raw = new StringBuilder();
        for (String l : block) raw.append(l).append('\n');
        if (summary == null && carriedSummary != null) {
            summary = carriedSummary;
            raw.append(carriedSummary).append('\n');
        }

        records.add(toRecord(frame, find(block, "NETWORK"), find(block, "TRANSPORT"),
                find(block, "APP"), summary, raw.toString()));
        return null;
    }

    private PacketRecord toRecord(String frame, String network, String transport, String app,
                                  String summary, String raw) {
        long frameNo = parseLong(frame, "FrameNo=");
        String timestamp = orEmpty(parseVal(frame, "Timestamp="));
        String len = orEmpty(parseVal(frame, "Len="));

        String src = network == null ? "" : orEmpty(parseVal(network, "SrcIP="));
        String dst = network == null ? "" : orEmpty(parseVal(network, "DstIP="));

        String proto = network == null ? null : parseVal(network, "ProtoName=");
        if (isBlank(proto) && transport != null) proto = parseVal(transport, "Proto=");

        String info = "";
        if (app != null) {
            String appProto = parseVal(app, "AppProto=");
            if (!isBlank(appProto) && !"-".equals(appProto)) {
                proto = appProto;
                info = appInfo(app, appProto);
            }
        }

        String delay = summary == null ? "" : orEmpty(parseVal(summary, "TotalNodalDelay="));
        Integer srcPort = transport == null ? null : parsePort(transport, "SrcPort=");
        Integer dstPort = transport == null ? null : parsePort(transport, "DstPort=");
        return new PacketRecord(frameNo, timestamp, src, dst, srcPort, dstPort, orEmpty(proto), len, info, delay, raw);
    }

    private Integer parsePort(String line, String key) {
        String v = parseVal(line, key);
        if (isBlank(v)) return null;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String appInfo(String app, String appProto) {
        String firstLine = parseVal(app, "FirstLine=");
        String sni = parseVal(app, "SNI=");
        String query = parseVal(app, "Query=");
        String other = parseVal(app, "Info=");

        if (firstLine != null) return firstLine;
        if (!isBlank(sni)) return "Client Hello (SNI=" + sni + ")";
        if (query != null) return "DNS Query " + query;
        if (other != null) return other;
        return appProto + " Packet";
    }

    /** First line of the block whose first tab-separated field is exactly {@code layer}. */
    private static String find(List<String> block, String layer) {
        for (String l : block) {
            String t = l.trim();
            if (t.equals(layer) || t.startsWith(layer + "\t")) return t;
        }
        return null;
    }

    /** Value of a key, matched only at the start of a tab-separated field (so "Len=" never matches "CapLen="). */
    private String parseVal(String line, String key) {
        int idx = line.startsWith(key) ? 0 : -1;
        if (idx < 0) {
            int tabIdx = line.indexOf("\t" + key);
            if (tabIdx < 0) return null;
            idx = tabIdx + 1;
        }
        int valStart = idx + key.length();
        int end = line.indexOf('\t', valStart);
        if (end == -1) end = line.length();
        return line.substring(valStart, end).trim();
    }

    private long parseLong(String line, String key) {
        String v = parseVal(line, key);
        if (isBlank(v)) return 0;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
