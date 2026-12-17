package core.llm.grounding;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ClaimVerifier {

    private static final Pattern IP_PATTERN = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    /** "port N" or "a.b.c.d:N"; a bare ":N" would also match clock times such as 12:04:10. */
    private static final Pattern PORT_PATTERN =
            Pattern.compile("(?i)\\bport\\s+(\\d+)|\\b(?:\\d{1,3}\\.){3}\\d{1,3}:(\\d+)\\b");
    private static final Pattern PROTOCOL_PATTERN = Pattern.compile("(?i)\\b(HTTP|DNS|TLS|TCP|UDP|ICMP)\\b");
    private static final Pattern COUNT_PATTERN =
            Pattern.compile("(?i)(\\d+)\\s+(packets|requests|queries|ports|hosts)\\b");
    private static final Set<String> PROTOCOL_NAMES = Set.of("HTTP", "DNS", "TLS", "TCP", "UDP", "ICMP");

    public List<VerifiedClaim> verify(GroundedAnswer answer, EvidenceBundle bundle) {
        List<VerifiedClaim> results = new ArrayList<>();
        for (Claim claim : answer.claims()) {
            results.add(verifyClaim(claim, bundle));
        }
        return results;
    }

    private VerifiedClaim verifyClaim(Claim claim, EvidenceBundle bundle) {
        List<String> ids = claim.evidence();

        if (claim.kind() == Claim.Kind.FACT && ids.isEmpty()) {
            return new VerifiedClaim(claim, ClaimLabel.UNSUPPORTED, List.of("MISSING_CITATION"));
        }

        List<EvidenceItem> cited = new ArrayList<>();
        for (String id : ids) {
            Optional<EvidenceItem> item = bundle.byId(id);
            if (item.isEmpty()) {
                return new VerifiedClaim(claim, ClaimLabel.UNSUPPORTED, List.of("UNKNOWN_ID:" + id));
            }
            cited.add(item.get());
        }

        if (claim.kind() == Claim.Kind.INTERPRETATION) {
            return new VerifiedClaim(claim, ClaimLabel.UNCHECKABLE, List.of());
        }

        return checkAtoms(claim, cited);
    }

    /**
     * Citation-free: each FACT claim's atoms are checked against every bundle item; INTERPRETATION -> UNCHECKABLE.
     * Citations in the claim are ignored, so answers that never saw evidence IDs (conditions A/B) can be scored.
     */
    public List<VerifiedClaim> verifyContent(GroundedAnswer answer, EvidenceBundle bundle) {
        List<VerifiedClaim> results = new ArrayList<>();
        for (Claim claim : answer.claims()) {
            if (claim.kind() == Claim.Kind.INTERPRETATION) {
                results.add(new VerifiedClaim(claim, ClaimLabel.UNCHECKABLE, List.of()));
            } else if (bundle.items().isEmpty()) {
                results.add(new VerifiedClaim(claim, ClaimLabel.UNSUPPORTED, List.of("NO_EVIDENCE")));
            } else {
                results.add(checkAtoms(claim, bundle.items()));
            }
        }
        return results;
    }

    private VerifiedClaim checkAtoms(Claim claim, List<EvidenceItem> cited) {
        List<String> contradicted = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        int atomCount = 0;

        Matcher ip = IP_PATTERN.matcher(claim.text());
        while (ip.find()) {
            atomCount++;
            evaluateIp(ip.group(), cited, contradicted, unsupported);
        }

        Matcher port = PORT_PATTERN.matcher(claim.text());
        while (port.find()) {
            atomCount++;
            String group = port.group(1) != null ? port.group(1) : port.group(2);
            Long value = parseNumber(group);
            if (value == null || value > 65535) {
                unsupported.add("PORT_NOT_FOUND:" + group);
            } else {
                evaluatePort(value.intValue(), cited, contradicted, unsupported);
            }
        }

        Matcher protocol = PROTOCOL_PATTERN.matcher(claim.text());
        while (protocol.find()) {
            atomCount++;
            evaluateProtocol(protocol.group(1).toUpperCase(), cited, contradicted, unsupported);
        }

        Matcher count = COUNT_PATTERN.matcher(claim.text());
        while (count.find()) {
            atomCount++;
            Long value = parseNumber(count.group(1));
            if (value == null) {
                unsupported.add("COUNT_NOT_FOUND:" + count.group(1));
            } else {
                evaluateCount(value, cited, contradicted, unsupported);
            }
        }

        if (atomCount == 0) {
            return new VerifiedClaim(claim, ClaimLabel.UNCHECKABLE, List.of());
        }
        if (!contradicted.isEmpty()) {
            return new VerifiedClaim(claim, ClaimLabel.CONTRADICTED, contradicted);
        }
        if (!unsupported.isEmpty()) {
            return new VerifiedClaim(claim, ClaimLabel.UNSUPPORTED, unsupported);
        }
        return new VerifiedClaim(claim, ClaimLabel.SUPPORTED, List.of());
    }

    private void evaluateIp(String ip, List<EvidenceItem> cited, List<String> contradicted, List<String> unsupported) {
        for (EvidenceItem item : cited) {
            for (Object value : item.fields().values()) {
                if (ip.equals(String.valueOf(value))) {
                    return;
                }
            }
        }
        for (EvidenceItem item : cited) {
            for (Object value : item.fields().values()) {
                String s = String.valueOf(value);
                if (!ip.equals(s) && IP_PATTERN.matcher(s).matches()) {
                    contradicted.add("IP_MISMATCH:" + ip);
                    return;
                }
            }
        }
        unsupported.add("IP_NOT_FOUND:" + ip);
    }

    private void evaluatePort(int port, List<EvidenceItem> cited, List<String> contradicted, List<String> unsupported) {
        String portStr = String.valueOf(port);
        for (EvidenceItem item : cited) {
            for (Map.Entry<String, Object> field : item.fields().entrySet()) {
                if (field.getKey().toLowerCase().contains("port") && portStr.equals(String.valueOf(field.getValue()))) {
                    return;
                }
            }
        }
        for (EvidenceItem item : cited) {
            for (Map.Entry<String, Object> field : item.fields().entrySet()) {
                if (field.getKey().toLowerCase().contains("port") && !portStr.equals(String.valueOf(field.getValue()))) {
                    contradicted.add("PORT_MISMATCH:" + port);
                    return;
                }
            }
        }
        unsupported.add("PORT_NOT_FOUND:" + port);
    }

    private void evaluateProtocol(String protocol, List<EvidenceItem> cited, List<String> contradicted, List<String> unsupported) {
        for (EvidenceItem item : cited) {
            for (Object value : item.fields().values()) {
                if (protocol.equalsIgnoreCase(String.valueOf(value))) {
                    return;
                }
            }
        }
        for (EvidenceItem item : cited) {
            for (Object value : item.fields().values()) {
                String s = String.valueOf(value).toUpperCase();
                if (PROTOCOL_NAMES.contains(s) && !protocol.equals(s)) {
                    contradicted.add("PROTOCOL_MISMATCH:" + protocol);
                    return;
                }
            }
        }
        unsupported.add("PROTOCOL_NOT_FOUND:" + protocol);
    }

    /** The model writes these numbers; one too long for a long is an unsupported atom, not a failed answer. */
    private static Long parseNumber(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException tooLong) {
            return null;
        }
    }

    private void evaluateCount(long count, List<EvidenceItem> cited, List<String> contradicted, List<String> unsupported) {
        for (EvidenceItem item : cited) {
            for (Object value : item.fields().values()) {
                if (value instanceof Number n && n.longValue() == count) {
                    return;
                }
            }
        }
        if (cited.size() == count) {
            return;
        }
        contradicted.add("COUNT_MISMATCH:" + count);
    }
}
