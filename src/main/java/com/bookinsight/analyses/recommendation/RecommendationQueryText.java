package com.bookinsight.analyses.recommendation;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;

final class RecommendationQueryText {
    private static final int MAX_INPUT_BYTES = 7500;
    private static final int MAX_EXCERPT_LENGTH = 1000;

    private RecommendationQueryText() {
    }

    static String from(JsonNode payload) {
        if (isPlan(payload)) {
            return fitEmbeddingRequest(section("도서 내용 요약", payload.path("summary"), 1800)
                    + section("출판 목적", payload.path("purpose"), 400));
        }
        String bookDetails = section("제목", payload.path("title"), 250)
                + section("분류", payload.path("category"), 150)
                + section("독자", payload.path("target"), 350)
                + section("출판 목적", payload.path("purpose"), 400);
        return fitEmbeddingRequest(bookDetails + manuscriptContent(payload));
    }

    static boolean isPlan(JsonNode payload) {
        return "plan".equals(payload.path("input_mode").asText());
    }

    static RecommendationKeywords.Query keywords(JsonNode payload) {
        String title = clip(payload.path("title").asText(""), 250);
        String summary = clip(payload.path("summary").asText(""), 1800);
        return RecommendationKeywords.query(title, summary);
    }

    private static String manuscriptContent(JsonNode payload) {
        StringBuilder excerpts = new StringBuilder();
        for (JsonNode excerpt : payload.path("excerpts")) {
            excerpts.append(clip(excerpt.asText(), MAX_EXCERPT_LENGTH)).append('\n');
            if (excerpts.length() >= MAX_EXCERPT_LENGTH) {
                break;
            }
        }
        return section("원고 요약", payload.path("manuscript_summary"), 1800)
                + "확인한 발췌: " + clip(excerpts.toString(), MAX_EXCERPT_LENGTH);
    }

    private static String fitEmbeddingRequest(String text) {
        // 요청 크기는 UTF-8 바이트로 제한하고 문자열은 유니코드 문자 단위로 자른다.
        while (text.getBytes(StandardCharsets.UTF_8).length > MAX_INPUT_BYTES) {
            int codePoints = text.codePointCount(0, text.length());
            text = clip(text, Math.max(0, codePoints - 128));
        }
        return text.strip();
    }

    private static String section(String label, JsonNode value, int limit) {
        String text = value.asText("").strip();
        return text.isEmpty() ? "" : label + ": " + clip(text, limit) + "\n";
    }

    private static String clip(String text, int limit) {
        int codePoints = Math.min(limit, text.codePointCount(0, text.length()));
        return text.substring(0, text.offsetByCodePoints(0, codePoints));
    }
}
