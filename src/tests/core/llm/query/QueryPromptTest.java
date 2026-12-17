package core.llm.query;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class QueryPromptTest {

    @Test
    public void containsEveryIntentName() {
        String prompt = QueryPrompt.systemPrompt();
        for (QueryIntent intent : QueryIntent.values()) {
            assertTrue(prompt.contains(intent.name()), "missing intent name: " + intent.name());
        }
    }

    @Test
    public void containsEveryWhitelistedField() {
        String prompt = QueryPrompt.systemPrompt();
        for (String field : QueryPrompt.WHITELISTED_FIELDS) {
            assertTrue(prompt.contains(field), "missing field: " + field);
        }
    }

    @Test
    public void containsADescriptionForEveryNonUnsupportedIntent() {
        String prompt = QueryPrompt.systemPrompt();
        assertTrue(prompt.contains("find which source IP"), "missing TOP_TALKERS description");
        assertTrue(prompt.contains("break down activity by destination port"), "missing PORT_ACTIVITY description");
        assertTrue(prompt.contains("delay") || prompt.contains("latency"), "missing DELAY_STATS description");
    }

    @Test
    public void containsAtLeastTwoWorkedExamples() {
        String prompt = QueryPrompt.systemPrompt();
        long exampleCount = java.util.regex.Pattern.compile("\"intent\":\"(?!UNSUPPORTED)[A-Z_]+\"")
                .matcher(prompt).results().count();
        assertTrue(exampleCount >= 2, "expected at least 2 non-UNSUPPORTED worked examples, found " + exampleCount);
    }

    @Test
    public void stillContainsTheUnsupportedInstruction() {
        String prompt = QueryPrompt.systemPrompt();
        assertTrue(prompt.contains("\"intent\":\"UNSUPPORTED\""));
        assertTrue(prompt.contains("modify data") || prompt.contains("fields not listed"));
    }

    @Test
    public void callsOutSniAndQueryAsDomainFields() {
        String prompt = QueryPrompt.systemPrompt();
        assertTrue(prompt.contains("app.SNI"), "missing app.SNI mention");
        assertTrue(prompt.contains("app.Query"), "missing app.Query mention");
        assertTrue(prompt.toLowerCase().contains("domain") || prompt.toLowerCase().contains("hostname")
                || prompt.toLowerCase().contains("site"),
                "app.SNI/app.Query should be framed as domain/hostname/site fields");
    }

    @Test
    public void hasWorkedExamplesForDomainLookupAndAddressContacted() {
        String prompt = QueryPrompt.systemPrompt();
        boolean hasDomainExample = prompt.contains("\"app.SNI\"") || prompt.contains("\"app.Query\"");
        assertTrue(hasDomainExample, "expected a worked example naming app.SNI or app.Query in its JSON");

        boolean hasAddressContactedExample =
                java.util.regex.Pattern.compile("\"field\":\"(dst_ip|src_ip)\",\"op\":\"=\"").matcher(prompt).find();
        assertTrue(hasAddressContactedExample, "expected a worked example filtering dst_ip or src_ip with op '='");
    }

    @Test
    public void repairPromptHasQuestionReasonsAndTrimmedPreviousOutput() {
        String previous = "{\"intent\":\"COUNT\"," + "x".repeat(3000) + "}";
        String prompt = QueryPrompt.repairPrompt("how many packets?", previous,
                java.util.List.of(RejectReason.UNKNOWN_FIELD, RejectReason.LIMIT_MISSING));

        assertTrue(prompt.contains("how many packets?"), prompt);
        assertTrue(prompt.contains("UNKNOWN_FIELD") && prompt.contains("LIMIT_MISSING"), prompt);
        assertTrue(prompt.contains("unknown field") && prompt.contains("limit"), prompt);
        assertTrue(prompt.contains(previous.substring(0, 2000)), "first 2000 chars kept");
        assertFalse(prompt.contains(previous.substring(0, 2001)), "trimmed to 2000 chars");
    }
}
