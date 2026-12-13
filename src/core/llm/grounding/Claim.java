package core.llm.grounding;

import java.util.List;

public record Claim(String text, Kind kind, List<String> evidence) {

    public enum Kind { FACT, INTERPRETATION }
}
