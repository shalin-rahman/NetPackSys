package presenter;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PropertiesLinesTest {

    @Test
    void replacesActiveKeysKeepsCommentsAndUnrelatedLines() {
        List<String> lines = List.of(
                "# header",
                "provider=ANTHROPIC",
                "#model=commented-out",
                "  model : old",
                "other=keep",
                "model=duplicate");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("provider", "GROQ");
        values.put("model", "openai/gpt-oss-120b");

        assertEquals(List.of(
                "# header",
                "provider=GROQ",
                "#model=commented-out",
                "model=openai/gpt-oss-120b",
                "other=keep"), PropertiesLines.update(lines, values));
    }

    @Test
    void nullRemovesKeyAndMissingKeysAreAppended() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("url", null);
        values.put("api_key_env", null);
        values.put("timeout_seconds", "90");
        values.put("path", "C:\\dir");

        assertEquals(List.of("# c", "timeout_seconds=90", "path=C:\\\\dir"),
                PropertiesLines.update(List.of("# c", "url=http://x"), values));
    }
}
