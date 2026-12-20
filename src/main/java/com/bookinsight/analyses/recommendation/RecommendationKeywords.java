package com.bookinsight.analyses.recommendation;

import com.fasterxml.jackson.databind.JsonNode;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class RecommendationKeywords {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+[+#]*");
    private static final Pattern SPACES = Pattern.compile("(?U)\\s+");
    private static final Set<String> COMMON_WORDS = Set.of(
            "도서", "위한", "대한", "통해", "있는", "사용", "활용", "설명", "방법", "이해",
            "기초", "기본", "핵심", "입문", "가이드", "처음", "초보", "한다", "실무", "실습",
            "시작", "완성", "내용", "중심", "책이다", "책으로"
    );

    record Query(String title, List<String> words) {
    }

    record Book(String title, Set<String> titleWords, Set<String> subjectWords, Set<String> keywordWords) {
    }

    record Match(boolean exactTitle, List<String> titleWords, List<String> subjectWords, List<String> keywordWords) {
        private List<String> matchedWords() {
            return Stream.of(titleWords, subjectWords, keywordWords).flatMap(List::stream).distinct().toList();
        }

        boolean strong() {
            return exactTitle || (!titleWords.isEmpty() && matchedWords().size() >= 2);
        }

        double bonus() {
            return exactTitle ? 0.10 : Math.min(3, matchedWords().size()) * 0.02;
        }

        String reason() {
            if (exactTitle) {
                return "기획안 가제와 도서명이 일치합니다.";
            }
            if (!titleWords.isEmpty()) {
                return describeMatch("도서명", titleWords);
            }
            if (!subjectWords.isEmpty()) {
                return describeMatch("도서 주제", subjectWords);
            }
            if (!keywordWords.isEmpty()) {
                return describeMatch("등록 키워드", keywordWords);
            }
            return "기획안과 도서의 임베딩 유사도로 찾았습니다.";
        }
    }

    private RecommendationKeywords() {
    }

    static Query query(String title, String summary) {
        Set<String> titleWords = words(title);
        Set<String> allWords = words(title + "\n" + summary);
        return new Query(titleWords.isEmpty() ? "" : normalize(title), allWords.stream().limit(40).toList());
    }

    static Book book(String title, String subject, JsonNode keywords) {
        Set<String> keywordWords = new LinkedHashSet<>();
        if (keywords != null && keywords.isArray()) {
            for (JsonNode keyword : keywords) {
                if (keyword.isTextual()) {
                    keywordWords.addAll(words(keyword.textValue()));
                }
            }
        }
        return new Book(normalize(title), words(title), words(subject), keywordWords);
    }

    static Match match(Query query, Book book) {
        return new Match(!query.title().isEmpty() && query.title().equals(book.title()),
                matchingWords(query.words(), book.titleWords()),
                matchingWords(query.words(), book.subjectWords()),
                matchingWords(query.words(), book.keywordWords()));
    }

    private static Set<String> words(String text) {
        Set<String> words = new LinkedHashSet<>();
        var matcher = WORD.matcher(normalize(text));
        while (matcher.find()) {
            String word = matcher.group();
            if (word.codePointCount(0, word.length()) >= 2
                    && word.codePoints().anyMatch(Character::isLetter) && !COMMON_WORDS.contains(word)) {
                words.add(word);
            }
        }
        return words;
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return SPACES.matcher(normalized).replaceAll(" ").strip();
    }

    private static List<String> matchingWords(List<String> queryWords, Set<String> bookWords) {
        return queryWords.stream().filter(bookWords::contains).toList();
    }

    private static String describeMatch(String field, List<String> words) {
        return field + "에 기획안과 겹치는 표현이 있습니다. " + String.join(" · ", words.stream().limit(3).toList());
    }
}
