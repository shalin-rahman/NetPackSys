package core.llm.grounding;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class ClaimVerifierTest {

    private final ClaimVerifier verifier = new ClaimVerifier();

    private static EvidenceItem item(String id, Map<String, Object> fields) {
        return new EvidenceItem(id, "cap1", 1L, fields);
    }

    private static EvidenceBundle bundle(EvidenceItem... items) {
        return new EvidenceBundle("q", null, List.of(items), false);
    }

    private static VerifiedClaim verifyOne(ClaimVerifier v, Claim claim, EvidenceBundle b) {
        List<VerifiedClaim> result = v.verify(new GroundedAnswer(List.of(claim), List.of(), false), b);
        assertEquals(1, result.size());
        return result.get(0);
    }

    @Test
    public void correctIpAndPortCitedIsSupported() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.5", "dst_port", 443)));
        Claim claim = new Claim("Host 10.0.0.5 connected on port 443", Claim.Kind.FACT, List.of("E1"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.SUPPORTED, v.label());
    }

    @Test
    public void clockTimeIsNotReadAsPort() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.5", "dst_port", 53, "app_proto", "DNS")));
        Claim claim = new Claim("10.0.0.5 sent DNS queries to port 53 at 12:04:10", Claim.Kind.FACT, List.of("E1"));

        assertEquals(ClaimLabel.SUPPORTED, verifyOne(verifier, claim, b).label());
    }

    @Test
    public void ipColonPortIsStillChecked() {
        EvidenceBundle b = bundle(item("E1", Map.of("dst_ip", "10.0.0.6", "dst_port", 53)));
        Claim claim = new Claim("Traffic went to 10.0.0.6:80", Claim.Kind.FACT, List.of("E1"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.CONTRADICTED, v.label());
        assertTrue(v.reasons().contains("PORT_MISMATCH:80"));
    }

    @Test
    public void hugeNumbersAreUnsupportedInsteadOfThrowing() {
        EvidenceBundle b = bundle(item("E1", Map.of("dst_port", 443, "count", 5)));
        Claim port = new Claim("Traffic on port 99999999999", Claim.Kind.FACT, List.of("E1"));
        Claim count = new Claim("Saw 123456789012345678901234 packets", Claim.Kind.FACT, List.of("E1"));

        assertEquals(ClaimLabel.UNSUPPORTED, verifyOne(verifier, port, b).label());
        assertEquals(ClaimLabel.UNSUPPORTED, verifyOne(verifier, count, b).label());
    }

    @Test
    public void factWithoutCitationsIsUnsupportedMissingCitation() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.5")));
        Claim claim = new Claim("Something happened on the network", Claim.Kind.FACT, List.of());

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.UNSUPPORTED, v.label());
        assertTrue(v.reasons().stream().anyMatch(r -> r.contains("MISSING_CITATION")));
    }

    @Test
    public void unknownCitedIdIsUnsupportedUnknownId() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.5")));
        Claim claim = new Claim("Something referencing E9", Claim.Kind.FACT, List.of("E9"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.UNSUPPORTED, v.label());
        assertTrue(v.reasons().stream().anyMatch(r -> r.contains("UNKNOWN_ID")));
    }

    @Test
    public void portMismatchIsContradicted() {
        EvidenceBundle b = bundle(item("E1", Map.of("dst_port", 22)));
        Claim claim = new Claim("Connected on port 23", Claim.Kind.FACT, List.of("E1"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.CONTRADICTED, v.label());
    }

    @Test
    public void countMismatchAgainstAggregateIsContradicted() {
        EvidenceBundle b = bundle(item("E1", Map.of("cnt", 40)));
        Claim claim = new Claim("The scan touched 48 ports", Claim.Kind.FACT, List.of("E1"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.CONTRADICTED, v.label());
    }

    @Test
    public void ipNotInEvidenceWithNoConflictIsUnsupported() {
        EvidenceBundle b = bundle(item("E1", Map.of("dst_port", 443)));
        Claim claim = new Claim("Host 10.0.0.9 connected", Claim.Kind.FACT, List.of("E1"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.UNSUPPORTED, v.label());
    }

    @Test
    public void interpretationWithValidCitationIsUncheckable() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.5")));
        Claim claim = new Claim("This looks like a port scan from 10.0.0.5", Claim.Kind.INTERPRETATION, List.of("E1"));

        VerifiedClaim v = verifyOne(verifier, claim, b);

        assertEquals(ClaimLabel.UNCHECKABLE, v.label());
    }

    @Test
    public void invalidJsonLlmTextYieldsEmptyClaimsAndParseError() {
        GroundedAnswer answer = GroundedAnswer.fromJson("this is not json");

        assertTrue(answer.claims().isEmpty());
        assertTrue(answer.parseError());
    }

    @Test
    public void jsonWrappedInCodeFenceParsesSuccessfully() {
        String text = "```json\n"
                + "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected\",\"kind\":\"FACT\",\"evidence\":[\"E1\"]}],"
                + "\"insufficient_evidence\":[]}\n"
                + "```";

        GroundedAnswer answer = GroundedAnswer.fromJson(text);

        assertFalse(answer.parseError());
        assertEquals(1, answer.claims().size());
        assertEquals(Claim.Kind.FACT, answer.claims().get(0).kind());
        assertEquals(List.of("E1"), answer.claims().get(0).evidence());
    }

    private static VerifiedClaim contentOne(Claim claim, EvidenceBundle b) {
        List<VerifiedClaim> result = new ClaimVerifier()
                .verifyContent(new GroundedAnswer(List.of(claim), List.of(), false), b);
        assertEquals(1, result.size());
        return result.get(0);
    }

    @Test
    public void verifyContentIpInBundleWithoutCitationIsSupported() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.9")),
                item("E2", Map.of("src_ip", "10.0.0.5", "dst_port", 22)));
        Claim claim = new Claim("Host 10.0.0.5 was active", Claim.Kind.FACT, List.of());

        assertEquals(ClaimLabel.SUPPORTED, contentOne(claim, b).label());
    }

    @Test
    public void verifyContentWrongPortIsContradictedLikeVerify() {
        EvidenceBundle b = bundle(item("E1", Map.of("dst_port", 22)), item("E2", Map.of("src_port", 443)));
        Claim claim = new Claim("Traffic went to port 8080", Claim.Kind.FACT, List.of());

        VerifiedClaim v = contentOne(claim, b);

        assertEquals(ClaimLabel.CONTRADICTED, v.label());
        assertTrue(v.reasons().contains("PORT_MISMATCH:8080"));
    }

    @Test
    public void verifyContentAbsentAtomUnsupportedInterpretationUncheckableEmptyBundleNoEvidence() {
        EvidenceBundle b = bundle(item("E1", Map.of("frame_no", 1L)));
        Claim absentIp = new Claim("Host 10.0.0.5 was active", Claim.Kind.FACT, List.of());
        assertEquals(ClaimLabel.UNSUPPORTED, contentOne(absentIp, b).label());

        Claim interp = new Claim("This looks like a port scan from 10.0.0.5", Claim.Kind.INTERPRETATION, List.of());
        assertEquals(ClaimLabel.UNCHECKABLE, contentOne(interp, b).label());

        VerifiedClaim empty = contentOne(absentIp, bundle());
        assertEquals(ClaimLabel.UNSUPPORTED, empty.label());
        assertEquals(List.of("NO_EVIDENCE"), empty.reasons());
    }

    @Test
    public void verifyContentIgnoresCitationsAndFactWithoutAtomsIsUncheckable() {
        EvidenceBundle b = bundle(item("E1", Map.of("src_ip", "10.0.0.5")));
        Claim bogusCitation = new Claim("Host 10.0.0.5 was active", Claim.Kind.FACT, List.of("E99"));
        assertEquals(ClaimLabel.SUPPORTED, contentOne(bogusCitation, b).label());

        Claim noAtoms = new Claim("Some traffic was observed", Claim.Kind.FACT, List.of());
        assertEquals(ClaimLabel.UNCHECKABLE, contentOne(noAtoms, b).label());
    }
}
