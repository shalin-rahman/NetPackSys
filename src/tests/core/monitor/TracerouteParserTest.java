package core.monitor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TracerouteParserTest {

    @Test
    void windowsTracert_parsesHopsAndTimeouts_notTheHeaderTarget() {
        String out = """

                Tracing route to 1.1.1.1 over a maximum of 20 hops

                  1    <1 ms    <1 ms    <1 ms  192.168.0.1
                  2     8 ms     7 ms     9 ms  100.64.12.1
                  3     *        *        *     Request timed out.
                  4    12 ms    11 ms    13 ms  1.1.1.1

                Trace complete.
                """;
        assertEquals(List.of(new TracerouteParser.Hop(1, "192.168.0.1"), new TracerouteParser.Hop(2, "100.64.12.1"),
                new TracerouteParser.Hop(3, null), new TracerouteParser.Hop(4, "1.1.1.1")), TracerouteParser.parse(out));
    }

    @Test
    void localizedTimeoutText_isAHopWithoutAddress() {
        String out = "Routenverfolgung zu 8.8.8.8 über maximal 20 Hops\n"
                + "  1     1 ms     1 ms     1 ms  192.168.178.1\n"
                + "  2     *        *        *     Zeitüberschreitung der Anforderung.\n";
        assertEquals(List.of(new TracerouteParser.Hop(1, "192.168.178.1"), new TracerouteParser.Hop(2, null)),
                TracerouteParser.parse(out));
    }

    @Test
    void linuxTraceroute_parsesHops() {
        String out = """
                traceroute to 8.8.8.8 (8.8.8.8), 20 hops max, 60 byte packets
                 1  192.168.1.1  0.512 ms
                 2  *
                 3  72.14.215.85  9.901 ms
                10  8.8.8.8  11.2 ms
                """;
        assertEquals(List.of(new TracerouteParser.Hop(1, "192.168.1.1"), new TracerouteParser.Hop(2, null),
                new TracerouteParser.Hop(3, "72.14.215.85"), new TracerouteParser.Hop(10, "8.8.8.8")),
                TracerouteParser.parse(out));
    }

    @Test
    void noiseAndEmptyOutput_giveNoHops() {
        assertTrue(TracerouteParser.parse("").isEmpty());
        assertTrue(TracerouteParser.parse("tracert: command not found").isEmpty());
    }

    @Test
    void command_namesTargetAndHopLimit() {
        List<String> cmd = TracerouteParser.command("1.1.1.1", 15);
        assertEquals("1.1.1.1", cmd.get(cmd.size() - 1));
        assertTrue(cmd.contains("15"));
    }
}
