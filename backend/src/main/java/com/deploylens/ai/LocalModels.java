package com.deploylens.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Lets everything run without AWS. Embeddings match shared words, not meaning, and the "answer" only
 * lists the evidence. It is for development and tests, not for judging answer quality.
 */
@Component
@ConditionalOnProperty(name = "app.ai.provider", havingValue = "local")
class LocalModels implements AiModels {

    private static final Set<String> STOPWORDS = Set.of("a", "an", "the", "is", "are", "was", "were", "to", "of",
            "in", "on", "for", "and", "or", "it", "this", "that", "we", "our", "do", "does", "did", "how", "what",
            "why", "when", "with", "be", "by", "at", "from", "as", "i", "you", "after", "there", "any");

    @Override
    public float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];
        for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.length() < 2 || STOPWORDS.contains(word)) {
                continue;
            }
            // Crude stemming so that "timeouts" matches "timeout".
            String stem = word.length() > 3 && word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
            vector[Math.floorMod(stem.hashCode(), DIMENSIONS - 1) + 1] += 1;
        }
        double length = 0;
        for (float v : vector) {
            length += v * v;
        }
        if (length == 0) {
            vector[0] = 1; // cosine distance is undefined for a zero vector
            return vector;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= (float) Math.sqrt(length);
        }
        return vector;
    }

    @Override
    public Completion answer(String question, List<String> evidence) {
        var lines = new ArrayList<String>();
        for (int i = 0; i < Math.min(evidence.size(), 5); i++) {
            lines.add("- Possibly related: " + evidence.get(i).lines().findFirst().orElse("") + " [" + (i + 1) + "]");
        }
        return new Completion(String.join("\n", lines), 0, 0);
    }
}
