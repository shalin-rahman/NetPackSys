package core.llm;

public interface LlmClient {
    LlmResponse complete(LlmRequest req) throws LlmException;
}
