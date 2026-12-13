package presenter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The user manual shown by the viewer's "User Manual" window. The text is the repository's
 * {@code docs/USER_MANUAL.md}, which the ui-fx build copies onto the classpath. This class splits it into
 * sections at each {@code ## } heading and turns light Markdown into plain text. It uses no JavaFX types.
 */
public final class UserManual {

    /** Classpath location of the manual (see the resources block in src/ui-fx/pom.xml). */
    public static final String RESOURCE = "/USER_MANUAL.md";

    static final String INTRO_TITLE = "Introduction";
    static final String MISSING_TITLE = "Manual not available";
    static final String MISSING_BODY = "The user manual could not be found in this build.\n\n"
            + "Rebuild the viewer (mvn -q compile in src/ui-fx), or open docs/USER_MANUAL.md in the project folder.";

    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\(([^)]+)\\)");

    public record Section(String title, String body) {
        @Override
        public String toString() {
            return title; // shown as-is in the contents list
        }
    }

    private UserManual() {
    }

    /** Loads the manual from the classpath; a missing or unreadable resource gives one explanatory section. */
    public static List<Section> load() {
        return load(UserManual.class.getResourceAsStream(RESOURCE));
    }

    static List<Section> load(InputStream in) {
        if (in == null) {
            return missing();
        }
        try (in) {
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return missing();
        }
    }

    /**
     * Splits Markdown at each {@code ## } heading. Text before the first one becomes an "Introduction"
     * section (the {@code # } title line is dropped). Sections with neither title nor body are skipped.
     */
    public static List<Section> parse(String markdown) {
        List<Section> sections = new ArrayList<>();
        if (markdown == null || markdown.isBlank()) {
            return missing();
        }
        String title = INTRO_TITLE;
        StringBuilder body = new StringBuilder();
        for (String line : markdown.replace("\r\n", "\n").split("\n", -1)) {
            if (line.startsWith("## ")) {
                add(sections, title, body);
                title = toPlainText(line.substring(3)).trim();
                body.setLength(0);
            } else if (line.startsWith("# ")) {
                // document title: the window already shows it
            } else {
                body.append(line).append('\n');
            }
        }
        add(sections, title, body);
        return sections.isEmpty() ? missing() : sections;
    }

    /** Turns light Markdown into readable plain text: drops bold/code markers and keeps only link text. */
    public static String toPlainText(String markdown) {
        String s = LINK.matcher(markdown).replaceAll("$1");
        s = s.replace("**", "").replace("`", "");
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            if (line.startsWith("### ")) {
                String heading = line.substring(4).trim();
                out.append(heading).append('\n').append("-".repeat(heading.length())).append('\n');
            } else {
                out.append(line).append('\n');
            }
        }
        return out.toString().strip();
    }

    private static void add(List<Section> sections, String title, StringBuilder body) {
        String text = toPlainText(body.toString());
        if (!text.isEmpty()) {
            sections.add(new Section(title, text));
        }
    }

    private static List<Section> missing() {
        return List.of(new Section(MISSING_TITLE, MISSING_BODY));
    }
}
