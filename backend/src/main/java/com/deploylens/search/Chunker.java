package com.deploylens.search;

import java.util.ArrayList;
import java.util.List;

/** Splits text into overlapping pieces, preferring to cut at line ends. */
final class Chunker {

    static final int SIZE = 1500;
    static final int OVERLAP = 150;

    private Chunker() {}

    static List<String> split(String text, int maxChunks) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length() && chunks.size() < maxChunks) {
            int end = Math.min(start + SIZE, text.length());
            if (end < text.length()) {
                int newline = text.lastIndexOf('\n', end);
                if (newline > start + SIZE / 2) {
                    end = newline;
                }
            }
            String chunk = text.substring(start, end).strip();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            if (end == text.length()) {
                break;
            }
            start = end - OVERLAP;
        }
        return chunks;
    }
}
