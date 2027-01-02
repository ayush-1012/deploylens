package com.deploylens.ai;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "app.ai.provider", havingValue = "bedrock")
class BedrockModels implements AiModels {

    private final BedrockRuntimeClient bedrock;
    private final JsonMapper json;
    private final String chatModel;
    private final String embeddingModel;

    BedrockModels(JsonMapper json, @Value("${app.aws.region}") String region,
                  @Value("${app.ai.chat-model}") String chatModel,
                  @Value("${app.ai.embedding-model}") String embeddingModel) {
        if (chatModel.isBlank()) {
            throw new IllegalStateException("Set BEDROCK_CHAT_MODEL to a model id enabled in your account");
        }
        this.bedrock = BedrockRuntimeClient.builder().region(Region.of(region))
                .httpClientBuilder(UrlConnectionHttpClient.builder()).build();
        this.json = json;
        this.chatModel = chatModel;
        this.embeddingModel = embeddingModel;
    }

    @Override
    public float[] embed(String text) {
        var response = bedrock.invokeModel(r -> r.modelId(embeddingModel).body(SdkBytes.fromByteArray(
                json.writeValueAsBytes(Map.of("inputText", text, "dimensions", DIMENSIONS, "normalize", true)))));
        var values = json.readTree(response.body().asByteArray()).path("embedding");
        float[] vector = new float[DIMENSIONS];
        for (int i = 0; i < DIMENSIONS; i++) {
            vector[i] = (float) values.get(i).asDouble();
        }
        return vector;
    }

    @Override
    public Completion answer(String question, List<String> evidence) {
        ConverseResponse response = bedrock.converse(r -> r.modelId(chatModel)
                .system(SystemContentBlock.fromText(Prompt.SYSTEM))
                .messages(Message.builder().role(ConversationRole.USER)
                        .content(ContentBlock.fromText(Prompt.user(question, evidence))).build())
                .inferenceConfig(c -> c.maxTokens(1500).temperature(0f)));
        String text = response.output().message().content().stream()
                .map(ContentBlock::text).filter(t -> t != null).reduce("", String::concat);
        return new Completion(text, response.usage().inputTokens(), response.usage().outputTokens());
    }
}
