package core.llm.grounding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

public record GroundedAnswer(List<Claim> claims, List<String> insufficientEvidence, boolean parseError) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static GroundedAnswer fromJson(String llmText) {
        try {
            JsonNode root = MAPPER.readTree(stripCodeFence(llmText));
            if (root == null || !root.isObject()) {
                return new GroundedAnswer(List.of(), List.of(), true);
            }

            List<Claim> claims = new ArrayList<>();
            JsonNode claimsNode = root.path("claims");
            if (claimsNode.isArray()) {
                for (JsonNode c : claimsNode) {
                    String text = c.path("text").asText("");
                    Claim.Kind kind = Claim.Kind.valueOf(c.path("kind").asText(""));
                    List<String> evidence = new ArrayList<>();
                    for (JsonNode e : c.path("evidence")) {
                        evidence.add(e.asText());
                    }
                    claims.add(new Claim(text, kind, evidence));
                }
            }

            List<String> insufficient = new ArrayList<>();
            for (JsonNode e : root.path("insufficient_evidence")) {
                insufficient.add(e.asText());
            }

            return new GroundedAnswer(claims, insufficient, false);
        } catch (Exception e) {
            return new GroundedAnswer(List.of(), List.of(), true);
        }
    }

    private static String stripCodeFence(String text) {
        String cleaned = text.strip();
        if (!cleaned.startsWith("```")) {
            return cleaned;
        }
        int firstNewline = cleaned.indexOf('\n');
        if (firstNewline == -1) {
            return cleaned;
        }
        cleaned = cleaned.substring(firstNewline + 1);
        int lastFence = cleaned.lastIndexOf("```");
        if (lastFence != -1) {
            cleaned = cleaned.substring(0, lastFence);
        }
        return cleaned.strip();
    }
}
