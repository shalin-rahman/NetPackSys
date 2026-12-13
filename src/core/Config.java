package core;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

public record Config(String iface, String usedNetwork, int durationSec, Set<String> protocols, String outFile) {
    public Config {
        // Filter names must match the labels the parsers emit. TlsParser labels port-443 traffic "TLS",
        // so the user-friendly alias "HTTPS" is normalized to "TLS".
        if (protocols != null && protocols.contains("HTTPS")) {
            Set<String> mutable = new HashSet<>(protocols);
            mutable.remove("HTTPS");
            mutable.add("TLS");
            protocols = Collections.unmodifiableSet(mutable);
        }
    }

    public static Set<String> parseProtocols(String csv) {
        if (csv == null || csv.trim().isEmpty() || "ALL".equalsIgnoreCase(csv.trim())) {
            return Collections.singleton("ALL");
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(String::toUpperCase)
                .collect(Collectors.toSet());
    }
}
