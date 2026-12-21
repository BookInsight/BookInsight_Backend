package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class AnalysisInput {
    private static final List<String> BASIC_FIELDS = List.of("title", "category", "target", "purpose");
    private static final Set<String> PLAN_FIELDS = Set.of("summary", "toc", "difference");
    private static final Set<String> MANUSCRIPT_FIELDS = Set.of("manuscript_summary", "excerpts");
    private static final String EDGE_SPACES = "(?U)^[\\s\\uFEFF]+|[\\s\\uFEFF]+$";

    record Validation(Map<String, Object> payload, Map<String, String> errors) {
    }

    private AnalysisInput() {
    }

    static Validation validate(JsonNode request) {
        if (request == null || !request.isObject()) {
            return new Validation(Map.of(), Map.of("body", "JSON 객체를 보내주세요."));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, Object> payload = new LinkedHashMap<>();
        String mode = request.path("input_mode").asText();
        for (String field : BASIC_FIELDS) {
            readText(request, field, !"plan".equals(mode), payload, errors);
        }
        Set<String> allowedFields = switch (mode) {
            case "plan" -> {
                payload.put("input_mode", mode);
                readText(request, "summary", true, payload, errors);
                readText(request, "toc", false, payload, errors);
                readText(request, "difference", false, payload, errors);
                yield PLAN_FIELDS;
            }
            case "manuscript" -> {
                payload.put("input_mode", mode);
                readText(request, "manuscript_summary", true, payload, errors);
                readExcerpts(request.path("excerpts"), payload, errors);
                yield MANUSCRIPT_FIELDS;
            }
            default -> {
                errors.put("input_mode", "plan 또는 manuscript를 선택해주세요.");
                yield Set.of();
            }
        };
        request.fieldNames().forEachRemaining(field -> {
            if (BASIC_FIELDS.contains(field) || "input_mode".equals(field) || allowedFields.contains(field)) {
                return;
            }
            if (PLAN_FIELDS.contains(field) || MANUSCRIPT_FIELDS.contains(field)) {
                errors.put(field, "선택한 입력 방식에서 사용할 수 없는 항목입니다.");
            } else {
                errors.put("body", "허용된 입력 항목만 보내주세요.");
            }
        });
        return new Validation(payload, errors);
    }

    private static void readText(JsonNode request, String field, boolean required, Map<String, Object> payload,
                                 Map<String, String> errors) {
        JsonNode node = request.get(field);
        if (node == null) {
            if (required) {
                errors.put(field, "필수 항목을 입력해주세요.");
            }
            return;
        }
        if (!node.isTextual()) {
            errors.put(field, "문자열로 입력해주세요.");
            return;
        }
        String text = node.textValue().replaceAll(EDGE_SPACES, "");
        if (required && text.isEmpty()) {
            errors.put(field, "필수 항목을 입력해주세요.");
        } else if (!text.isEmpty()) {
            payload.put(field, text);
        }
    }

    private static void readExcerpts(JsonNode node, Map<String, Object> payload, Map<String, String> errors) {
        if (!node.isArray()) {
            errors.put("excerpts", "발췌를 문자열 배열로 보내주세요.");
            return;
        }
        List<String> excerpts = new ArrayList<>();
        for (JsonNode excerpt : node) {
            if (!excerpt.isTextual()) {
                errors.put("excerpts", "발췌 배열에는 문자열만 넣어주세요.");
                return;
            }
            excerpts.add(excerpt.textValue());
        }
        payload.put("excerpts", excerpts);
    }
}
