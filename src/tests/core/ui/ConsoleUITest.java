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
}
