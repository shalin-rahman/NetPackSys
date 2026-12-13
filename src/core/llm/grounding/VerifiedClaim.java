package core.llm.grounding;

import java.util.List;

public record VerifiedClaim(Claim claim, ClaimLabel label, List<String> reasons) {
}
