package presenter;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UserManualTest {

    @Test
    void parseSplitsAtLevelTwoHeadingsAndKeepsIntro() {
        List<UserManual.Section> s = UserManual.parse("# Title\n\nWelcome text.\n\n## 1. First\nBody one\n\n## 2. Second\nBody two\n");
        assertEquals(3, s.size());
        assertEquals(UserManual.INTRO_TITLE, s.get(0).title());
        assertEquals("Welcome text.", s.get(0).body());
        assertEquals("1. First", s.get(1).title());
        assertEquals("Body one", s.get(1).body());
        assertEquals("2. Second", s.get(2).toString());
    }

    @Test
    void parseSkipsEmptyIntroAndHandlesCrlf() {
        List<UserManual.Section> s = UserManual.parse("# Title\r\n\r\n## Only\r\nText\r\n");
        assertEquals(1, s.size());
        assertEquals("Only", s.get(0).title());
        assertEquals("Text", s.get(0).body());
    }

    @Test
    void blankOrNullMarkdownGivesMissingSection() {
        assertEquals(UserManual.MISSING_TITLE, UserManual.parse(null).get(0).title());
        assertEquals(UserManual.MISSING_TITLE, UserManual.parse("  \n").get(0).title());
        assertEquals(UserManual.MISSING_TITLE, UserManual.parse("# Only a title\n").get(0).title());
    }

    @Test
    void toPlainTextStripsMarkupAndUnderlinesSubheadings() {
        String text = UserManual.toPlainText("### Setup\nRun `mvn` **now**, see [the spec](specs/T13.md).");
        assertEquals("Setup\n-----\nRun mvn now, see the spec.", text);
    }

    @Test
    void loadReadsStreamAndHandlesNullOrBrokenStream() {
        InputStream ok = new ByteArrayInputStream("## A\nb".getBytes(StandardCharsets.UTF_8));
        assertEquals("A", UserManual.load(ok).get(0).title());

        assertEquals(UserManual.MISSING_TITLE, UserManual.load(null).get(0).title());

        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("boom");
            }
        };
        List<UserManual.Section> s = UserManual.load(broken);
        assertEquals(UserManual.MISSING_TITLE, s.get(0).title());
        assertFalse(s.get(0).body().contains("boom"));
    }

    @Test
    void bundledManualIsOnTheClasspathAndHasSections() {
        List<UserManual.Section> s = UserManual.load();
        assertTrue(s.size() > 5, "expected the real manual, got: " + s);
        assertTrue(s.stream().anyMatch(x -> x.title().contains("Security")));
    }
}
