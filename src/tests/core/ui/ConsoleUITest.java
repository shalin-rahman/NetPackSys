package core.ui;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleUITest {

    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    private UserSelection run(String input) {
        try (ConsoleUI ui = new ConsoleUI(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8))) {
            return ui.collect(List.of(), List.of(), "1");
        }
    }

    private String err() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void validInputIsUsed() {
        UserSelection s = run("30\nHTTP,DNS\n");
        assertEquals("sim", s.interfaceSelection());
        assertEquals(30, s.durationSec());
        assertEquals("HTTP,DNS", s.protocolsCsv());
    }

    @Test
    void nonNumericDurationStillAsksForProtocols() {
        UserSelection s = run("abc\nTLS\n");
        assertEquals(10, s.durationSec());
        assertEquals("TLS", s.protocolsCsv());
        assertTrue(err().contains("'abc' is not a whole number"));
    }

    @Test
    void nonPositiveDurationFallsBackToDefault() {
        UserSelection s = run("-5\nUDP\n");
        assertEquals(10, s.durationSec());
        assertEquals("UDP", s.protocolsCsv());
        assertTrue(err().contains("must be a positive number"));
    }

    @Test
    void blankAnswersUseDefaults() {
        UserSelection s = run("\n\n");
        assertEquals(10, s.durationSec());
        assertEquals("ALL", s.protocolsCsv());
    }

    @Test
    void endOfInputUsesDefaultsWithoutRawError() {
        UserSelection s = run("");
        assertEquals("sim", s.interfaceSelection());
        assertEquals(10, s.durationSec());
        assertEquals("ALL", s.protocolsCsv());
        assertTrue(err().contains("No more input"));
        assertFalse(err().contains("No line found"));
        assertFalse(err().contains("Duration cannot be empty"));
    }

    @Test
    void promptHasNoMarkdownAsterisks() {
        run("5\nALL\n");
        assertFalse(outBytes.toString(StandardCharsets.UTF_8).contains("**"));
    }

    // ---- T21: traffic generator and port probe prompts

    private ConsoleUI.TrafficChoice ask(String input) {
        try (ConsoleUI ui = new ConsoleUI(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8))) {
            return ui.askTraffic();
        }
    }

    private String out() {
        return outBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void trafficYesEnablesWithoutProbe() {
        ConsoleUI.TrafficChoice c = ask("y\nn\n");
        assertTrue(c.generate());
        assertNull(c.probe());
        assertTrue(out().contains("Generate test traffic during the capture (DNS/HTTP/HTTPS to example.com)? [y/N]:"));
        assertTrue(out().contains("Also probe ports on a private host you own? [y/N]:"));
        assertFalse(out().contains("Host to probe"));
    }

    @Test
    void trafficYesWordIsAccepted() {
        assertTrue(ask("YES\n\n").generate());
    }

    @Test
    void trafficBlankOrNoOrEndOfInputDisables() {
        for (String input : new String[]{"\n", "n\n", "no\n", ""}) {
            ConsoleUI.TrafficChoice c = ask(input);
            assertFalse(c.generate(), input);
            assertNull(c.probe(), input);
        }
        assertFalse(out().contains("Also probe"), "probe is only asked after a yes");
        assertFalse(err().contains("Not recognised"));
    }

    @Test
    void trafficUnrecognisedDisablesWithMessage() {
        assertFalse(ask("maybe\n").generate());
        assertTrue(err().contains("Not recognised; not generating traffic."));
    }

    @Test
    void probeValidHostConfirmedIsSet() {
        ConsoleUI.TrafficChoice c = ask("y\ny\n192.168.1.1\ny\n");
        assertTrue(c.generate());
        assertNotNull(c.probe());
        assertEquals("192.168.1.1", c.probe().host().getHostAddress());
        assertTrue(out().contains("Host to probe (e.g. 192.168.1.1):"));
        assertTrue(out().contains("Connect to 62 ports on 192.168.1.1? Only probe hosts you own. [y/N]:"));
    }

    @Test
    void probeInvalidHostIsSkippedWithMessage() {
        ConsoleUI.TrafficChoice c = ask("y\ny\n8.8.8.8\n");
        assertTrue(c.generate());
        assertNull(c.probe());
        assertTrue(err().contains("Only private addresses (10.x, 172.16-31.x, 192.168.x, 169.254.x) can be probed;"
                + " skipping the probe."));
        assertFalse(out().contains("Connect to 62 ports"));
    }

    @Test
    void probeNotConfirmedIsSkipped() {
        for (String confirm : new String[]{"n\n", "\n", ""}) {
            ConsoleUI.TrafficChoice c = ask("y\ny\n10.0.0.1\n" + confirm);
            assertTrue(c.generate(), confirm);
            assertNull(c.probe(), confirm);
        }
    }

    @Test
    void neverAskedForSimulation() {
        run("30\nALL\n");
        assertFalse(out().contains("Generate test traffic"));
        assertFalse(ConsoleUI.asksForTraffic("sim", true));
        assertFalse(ConsoleUI.asksForTraffic(" SIM ", true));
        assertFalse(ConsoleUI.asksForTraffic("1", false));
        assertTrue(ConsoleUI.asksForTraffic("1", true));
    }

    @Test
    void blankInterfaceAnswerTakesTheSuggestion() {
        assertEquals("5", ConsoleUI.interfaceChoice("", "5"));
        assertEquals("5", ConsoleUI.interfaceChoice("   ", " 5 "));
        assertEquals("5", ConsoleUI.interfaceChoice(null, "5"));
    }

    @Test
    void typedInterfaceAnswerWinsOverTheSuggestion() {
        assertEquals("sim", ConsoleUI.interfaceChoice("sim", "5"));
        assertEquals("3", ConsoleUI.interfaceChoice(" 3 ", "5"));
    }

    @Test
    void blankInterfaceAnswerWithoutSuggestionStaysInSimulation() {
        assertEquals("sim", ConsoleUI.interfaceChoice("", null));
        assertEquals("sim", ConsoleUI.interfaceChoice("", " "));
    }

    @Test
    void selectionCarriesTrafficChoice() {
        UserSelection s = run("30\nALL\n");
        assertFalse(s.generateTraffic());
        assertNull(s.probe());
    }
}
