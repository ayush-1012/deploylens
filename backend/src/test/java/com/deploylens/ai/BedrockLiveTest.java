package com.deploylens.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls real Amazon Bedrock, with your AWS credentials, and costs a few cents. Skipped unless asked for:
 * BEDROCK_CHAT_MODEL=<model id> AWS_REGION=<region> ./mvnw test -Dtest=BedrockLiveTest
 */
@EnabledIfEnvironmentVariable(named = "BEDROCK_CHAT_MODEL", matches = ".+")
class BedrockLiveTest {

    @Test
    void embedsAndAnswersWithCitations() {
        var models = new BedrockModels(new JsonMapper(), System.getenv().getOrDefault("AWS_REGION", "eu-central-1"),
                System.getenv("BEDROCK_CHAT_MODEL"), "amazon.titan-embed-text-v2:0");

        assertThat(models.embed("payment timeout")).hasSize(AiModels.DIMENSIONS);
        var answer = models.answer("Why did payments fail?", List.of(
                "Deploy checkout 2.4\nLowered the payment provider timeout from 30 to 3 seconds.",
                "Payment failures\nCard payments time out for many customers, starting just after the deploy."));
        assertThat(answer.text()).containsPattern("\\[[12]]");
        System.out.println(answer);
    }
}
