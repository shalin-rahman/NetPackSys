package core.llm.query;

import java.util.List;

public record ValidationResult(boolean ok, List<RejectReason> reasons) {
}
