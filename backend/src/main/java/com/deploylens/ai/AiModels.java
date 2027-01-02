package com.deploylens.ai;

import java.util.List;

/** The two things DeployLens asks of a model: Amazon Bedrock in production, a deterministic stand-in locally. */
public interface AiModels {

    int DIMENSIONS = 1024;

    record Completion(String text, int inputTokens, int outputTokens) {}

    float[] embed(String text);

    /** @param evidence one text per source; the answer cites them as [1], [2], ... */
    Completion answer(String question, List<String> evidence);
}
