package core.monitor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * T26: runs an operating-system command (route table, traceroute) and returns its output; a seam so the parsers are
 * tested with captured text. Never throws: a missing command, a failure or a timeout gives {@code ""}.
 */
@FunctionalInterface
public interface CommandRunner {

    int MAX_OUTPUT_BYTES = 64 * 1024;

    String run(List<String> command, Duration timeout);

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    /** The real runner: stdout and stderr merged, output capped at {@link #MAX_OUTPUT_BYTES}, killed on timeout. */
    static CommandRunner system() {
        return (command, timeout) -> {
            Process process;
            try {
                process = new ProcessBuilder(command).redirectErrorStream(true).start();
            } catch (IOException | SecurityException e) {
                return "";   // command not installed or not allowed
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            Thread reader = Thread.ofVirtual().name("nps-monitor-cmd").start(() -> {
                try (InputStream in = process.getInputStream()) {
                    byte[] chunk = new byte[4096];
                    int n;
                    while ((n = in.read(chunk)) != -1) {
                        synchronized (buf) {
                            if (buf.size() < MAX_OUTPUT_BYTES) {
                                buf.write(chunk, 0, Math.min(n, MAX_OUTPUT_BYTES - buf.size()));
                            }
                        }
                    }
                } catch (IOException e) {
                    // the process was killed on timeout: keep what was read
                }
            });
            try {
                if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                }
                reader.join(Duration.ofSeconds(2));
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            }
            synchronized (buf) {
                // Only ASCII (IP addresses, digits) is parsed, so a one-byte charset never fails on any code page.
                return buf.toString(StandardCharsets.ISO_8859_1);
            }
        };
    }
}
