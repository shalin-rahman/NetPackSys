package presenter;

import core.capture.CaptureFailedException;
import core.capture.GeneratorOptions;
import core.capture.GeneratorReport;
import core.llm.LlmException;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** Turns an exception or operation result into a message a user can act on, never a raw stack trace. */
public final class UserMessages {

    private static final int MAX_CHAIN_DEPTH = 10;
    private static final int MAX_DETAILS_LENGTH = 300;
    private static final String LOG_FILE =
            Path.of(System.getProperty("user.home", "."), ".netpacksys", "ui.log").toString();

    private UserMessages() {
    }

    public enum Operation { STARTUP, LOAD_LOG, LIST_INTERFACES, CAPTURE, OPEN_EXTERNAL, EXPORT, SECURITY_SCAN, STATS, ASK }

    public enum Level { INFO, SUCCESS, WARNING, ERROR }

    public record UserMessage(Level level, String title, String what, String hint, String details) {
    }

    public static UserMessage fromException(Operation op, Throwable t) {
        UserMessage msg = classifyChain(t);
        return msg != null ? msg : unexpected(t);
    }

    /**
     * One line for the Ask tab when the LLM client can't be built from the configuration: the classified title
     * (e.g. a bad timeout), or a generic "not configured" pointing at the settings dialog.
     */
    public static String askConfigError(Throwable t) {
        UserMessage msg = classifyChain(t);
        String title = msg != null ? msg.title() : "LLM not configured";
        return title + " — check Tools → LLM Settings";
    }

    /** The first classifiable throwable in {@code t}'s cause chain, or null when none is recognized. */
    private static UserMessage classifyChain(Throwable t) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = t;
        for (int depth = 0; depth < MAX_CHAIN_DEPTH && current != null && seen.add(current); depth++) {
            UserMessage msg = classify(current);
            if (msg != null) {
                return msg;
            }
            current = current.getCause();
        }
        return null;
    }

    /**
     * T16: true if the chain holds a {@link CaptureFailedException}, so the interface was open and the log was being
     * written. A failure to open the interface is never wrapped in one.
     */
    public static boolean captureWasRunning(Throwable t) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = t;
        for (int depth = 0; depth < MAX_CHAIN_DEPTH && current != null && seen.add(current); depth++) {
            if (current instanceof CaptureFailedException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static UserMessage classify(Throwable t) {
        if (t instanceof CaptureFailedException cfe) {
            return warning("Capture stopped early",
                    cfe.packetsBeforeFailure() > 0
                            ? "Captured " + formatCount(cfe.packetsBeforeFailure())
                                    + " packets before the capture failed; the log is incomplete."
                            : "The capture failed before any packet was recorded.",
                    // The capture was running, so the driver is installed: never the cause's install/path hint.
                    "Check the network adapter and try again.",
                    cfe.getCause() != null ? cfe.getCause() : cfe);
        }
        if (t instanceof NoSuchFileException || t instanceof FileNotFoundException) {
            return error("File not found", "The log file could not be found.",
                    "Check the path, or pick the file again with Open Log.", t);
        }
        if (t instanceof AccessDeniedException) {
            return error("Permission denied", "The file could not be accessed.",
                    "The file is open in another program, or choose a folder you can write to.", t);
        }
        if (t instanceof org.pcap4j.core.PcapNativeException || isPcapLinkError(t)) {
            return error("Capture driver unavailable", "The packet capture driver could not be used.",
                    "Install Npcap (WinPcap-compatible mode), run as Administrator, or use Simulation Mode.", t);
        }
        if (t instanceof ConnectException || t instanceof UnknownHostException) {
            return error("Can't reach the LLM provider", "The LLM provider could not be reached.",
                    "Check the internet connection or proxy.", t);
        }
        if (t instanceof HttpTimeoutException) {
            return warning("LLM took too long", "The request to the LLM took too long.",
                    "Try again or ask a narrower question.", t);
        }
        if (t instanceof LlmException llmException) {
            return classifyLlm(llmException);
        }
        if (t instanceof SQLException && t.getMessage() != null && t.getMessage().contains("PRIMARY KEY")) {
            return error("Duplicate frame numbers in this log", "This log has rows with the same frame number, "
                    + "usually from more than one capture appended to the same file.",
                    "Try a different log, or run a fresh capture.", t);
        }
        if (t instanceof SQLException) {
            return error("Evidence database error", "The evidence database reported an error.",
                    "Reload the log; check free space in the temp folder.", t);
        }
        if ((t instanceof IllegalStateException || t instanceof IllegalArgumentException)
                && t.getMessage() != null && t.getMessage().contains("NPS_LLM_TIMEOUT_SECONDS")) {
            return error("LLM timeout setting invalid",
                    "NPS_LLM_TIMEOUT_SECONDS (timeout_seconds in llm.properties) must be a whole number of seconds above 0.",
                    "Fix it in Tools → LLM Settings…, then restart the app.", t);
        }
        if (t instanceof IllegalStateException && t.getMessage() != null && t.getMessage().contains("NPS_LLM_")) {
            return error("LLM not configured",
                    "An LLM setting (an NPS_LLM_* variable or llm.properties) is missing or invalid.",
                    "Check them in Tools → LLM Settings…, then restart the app.", t);
        }
        if (t instanceof InterruptedException || t instanceof CancellationException) {
            return new UserMessage(Level.INFO, "Cancelled", "The operation was cancelled.", "", details(t));
        }
        if (t instanceof OutOfMemoryError) {
            return error("Not enough memory", "The application ran out of memory.",
                    "Try a smaller log or start with a larger -Xmx.", t);
        }
        if (t instanceof IOException) {
            return error("Couldn't read/write the file", "The file could not be read or written.",
                    "Check the path and free disk space.", t);
        }
        return null;
    }

    private static UserMessage classifyLlm(LlmException e) {
        int status = e.statusCode();
        if (status == 401 || status == 403) {
            return error("API key rejected", "The LLM provider rejected the API key.",
                    "Check NPS_LLM_API_KEY (User environment), then restart the app.", e);
        }
        if (status == 404) {
            return error("Model not found", "The configured LLM model was not found.",
                    "Check NPS_LLM_MODEL.", e);
        }
        if (status == 429) {
            return warning("Rate limit reached", "The LLM provider's rate limit was reached.",
                    "Wait about a minute, then ask again.", e);
        }
        if (status >= 500) {
            return warning("LLM provider unavailable", "The LLM provider could not complete the request.",
                    "The provider is having problems; try again later.", e);
        }
        return null;
    }

    private static boolean isPcapLinkError(Throwable t) {
        if (!(t instanceof UnsatisfiedLinkError) && !(t instanceof NoClassDefFoundError)) {
            return false;
        }
        String message = t.getMessage();
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("pcap") || lower.contains("wpcap") || lower.contains("packet");
    }

    private static UserMessage error(String title, String what, String hint, Throwable t) {
        return new UserMessage(Level.ERROR, title, what, hint, details(t));
    }

    private static UserMessage warning(String title, String what, String hint, Throwable t) {
        return new UserMessage(Level.WARNING, title, what, hint, details(t));
    }

    private static UserMessage unexpected(Throwable t) {
        return new UserMessage(Level.ERROR, "Unexpected error",
                "Something went wrong that wasn't recognized.",
                "Details were written to " + LOG_FILE + "; include them if you report this.",
                details(t));
    }

    private static String details(Throwable t) {
        String message = t.getMessage();
        if (message == null) {
            message = "(no message)";
        }
        String oneLine = message.replace("\r", " ").replace("\n", " ");
        String d = t.getClass().getSimpleName() + ": " + oneLine;
        if (d.length() > MAX_DETAILS_LENGTH) {
            d = d.substring(0, MAX_DETAILS_LENGTH);
        }
        return d;
    }

    public static UserMessage loadResult(String fileName, int packets, int skippedBlocks, long millis) {
        if (packets == 0 && skippedBlocks == 0) {
            return new UserMessage(Level.WARNING, "No packets found",
                    "No packets were found in " + fileName + ".",
                    "This file doesn't look like a NetPackSys log (tab-row format).", "");
        }
        if (skippedBlocks > 0) {
            String blockWord = skippedBlocks == 1 ? "block" : "blocks";
            return new UserMessage(Level.WARNING,
                    "Loaded " + formatCount(packets) + " packets, skipped " + skippedBlocks + " unreadable " + blockWord,
                    "Loaded " + formatCount(packets) + " packets from " + fileName + ", but skipped "
                            + skippedBlocks + " unreadable " + blockWord + ".",
                    "The rest of the log loaded normally.", "");
        }
        return new UserMessage(Level.SUCCESS, "Log loaded",
                "Loaded " + formatCount(packets) + " packets from " + fileName + " in " + formatSeconds(millis) + " s.",
                "", "");
    }

    /** T13d: a seeded demo scenario was loaded. The data is synthetic, and the message says so. */
    public static UserMessage demoLoaded(String scenario, int packets) {
        return new UserMessage(Level.SUCCESS, "Demo loaded",
                "Loaded demo " + scenario + ": " + formatCount(packets) + " synthetic packets",
                "This is generated example data, not a capture.", "");
    }

    public static UserMessage captureResult(long packets, int durationSec, String protocolsCsv, String outFile) {
        if (packets == 0) {
            return new UserMessage(Level.WARNING, "No packets captured",
                    "The capture finished but recorded no packets.",
                    "No " + protocolsCsv + " traffic in " + durationSec
                            + " s, the wrong interface, or missing capture permission"
                            + " — try ALL, a longer duration, or run as Administrator.", "");
        }
        return new UserMessage(Level.SUCCESS, "Capture complete",
                "Captured " + formatCount(packets) + " packets to " + outFile + ".", "", "");
    }

    /**
     * T21: {@link #captureResult(long, int, String, String)} plus what the traffic generator did. {@code report}
     * null or all zeros adds nothing; {@code probeHost} is null when no probe ran.
     */
    public static UserMessage captureResult(long packets, int durationSec, String protocolsCsv, String outFile,
                                            GeneratorReport report, String probeHost) {
        UserMessage base = captureResult(packets, durationSec, protocolsCsv, outFile);
        if (report == null) {
            return base;
        }
        String what = base.what() + generatorSummary(report, probeHost);
        String hint = report.sent() == 0 && report.failed() > 0
                ? "No generated request got through — check the network connection or firewall"
                        + " (or set " + GeneratorOptions.DNS_ENV + " to your router)."
                : base.hint();
        return new UserMessage(base.level(), base.title(), what, hint, base.details());
    }

    /**
     * T21: {@code msg} (e.g. a T16 capture failure) with the traffic generator summary appended to its {@code what},
     * the same text {@link #captureResult(long, int, String, String, GeneratorReport, String)} adds.
     */
    public static UserMessage withGeneratorSummary(UserMessage msg, GeneratorReport report, String probeHost) {
        if (report == null) {
            return msg;
        }
        return new UserMessage(msg.level(), msg.title(), msg.what() + generatorSummary(report, probeHost),
                msg.hint(), msg.details());
    }

    private static String generatorSummary(GeneratorReport report, String probeHost) {
        StringBuilder what = new StringBuilder();
        if (report.sent() + report.failed() > 0) {
            what.append(" · generated ").append(formatCount(report.sent())).append(" requests");
            if (report.failed() > 0) {
                what.append(", ").append(formatCount(report.failed())).append(" failed");
            }
        }
        if (probeHost != null && report.probed() > 0) {
            what.append(" · probed ").append(report.probed()).append(" ports on ").append(probeHost)
                    .append(" (").append(report.openPorts()).append(" open)");
        }
        return what.toString();
    }

    public static String fileSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format(Locale.ROOT, "%.1f MB", mb);
    }

    private static String formatCount(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static String formatSeconds(long millis) {
        return String.format(Locale.ROOT, "%.1f", millis / 1000.0);
    }
}
