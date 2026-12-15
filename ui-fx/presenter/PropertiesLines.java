package presenter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Updates a {@code .properties} file's lines in place so hand-written comments and unrelated keys survive a save.
 */
public final class PropertiesLines {

    private static final Pattern ACTIVE_KEY = Pattern.compile("^\\s*([A-Za-z0-9_.\\-]+)\\s*[=:]");

    private PropertiesLines() {
    }

    /**
     * For each key in {@code values} (in order): its first active line is replaced with {@code key=value}, later
     * duplicates are dropped, and a {@code null} value removes the key. Keys not yet present are appended.
     */
    public static List<String> update(List<String> lines, Map<String, String> values) {
        Map<String, String> pending = new LinkedHashMap<>(values);
        Set<String> written = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            Matcher m = ACTIVE_KEY.matcher(line);
            if (!m.find() || !values.containsKey(m.group(1))) {
                out.add(line);
                continue;
            }
            String key = m.group(1);
            String value = values.get(key);
            if (value != null && written.add(key)) {
                out.add(key + "=" + escape(value));
            }
            pending.remove(key);
        }
        pending.forEach((key, value) -> {
            if (value != null) {
                out.add(key + "=" + escape(value));
            }
        });
        return out;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\");
    }
}
