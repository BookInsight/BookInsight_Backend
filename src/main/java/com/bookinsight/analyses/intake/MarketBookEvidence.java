package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.databind.JsonNode;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class MarketBookEvidence {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+[+#]*");
    private static final Pattern SENTENCE_BREAK = Pattern.compile("\\R+|★+|(?<=[.!?。！？])\\s+");
    private static final Pattern PARTICLE = Pattern.compile(
            "(?<=.{2})(?:으로|에서|에게|부터|까지|처럼|은|는|이|가|을|를|와|과|의|도|로|에)$");
    private static final Set<String> COMMON_WORDS = Set.of(
            "도서", "위한", "대한", "통해", "사용", "활용", "설명", "방법", "이해", "책이다",
            "기초", "기본", "핵심", "입문", "가이드", "처음", "초보", "한다", "실무", "실습",
            "시작", "완성", "내용", "중심", "배우는", "만드는", "대상", "쉽게", "있다");
    private static final int MIN_MATCHES = 2;
    private static final int MAX_MATCHES = 4;
    private static final Set<String> BROAD_WORDS = Set.of(
            "ai", "chatgpt", "챗gpt", "sql", "생성형", "인공지능", "업무", "데이터", "분석", "문서", "자동화");

    record ProposalPassage(String value, Set<String> words) {
    }

    private record Text(String field, String value, String source, LocalDateTime collectedAt) {
        MarketReport.Evidence evidence(String quote) {
            return new MarketReport.Evidence(field, quote, source, collectedAt);
        }
    }

    private record Hit(int start, int end, String key, String word) {
    }

    private final List<Text> texts = new ArrayList<>();

    MarketBookEvidence(MarketReportMapper.Book book, List<MarketReportMapper.SourceText> sources) {
        for (var source : sources) {
            add("description", source.description(), source.source(), source.collectedAt());
            add("toc", source.tocText(), source.source(), source.collectedAt());
        }
        add("description", book.description(), null, null);
        add("toc", book.tocText(), null, null);
    }

    private void add(String field, String value, String source, LocalDateTime collectedAt) {
        if (value != null && !value.isBlank() && texts.stream().noneMatch(
                text -> text.field().equals(field) && text.value().equals(value))) {
            texts.add(new Text(field, value, source, collectedAt));
        }
    }

    MarketReport.Evidence introduction() {
        return texts.stream().filter(text -> "description".equals(text.field())).findFirst()
                .or(() -> texts.stream().findFirst())
                .map(text -> text.evidence(excerpt(text.value(), 0, 0))).orElse(null);
    }

    MarketReport.Evidence phrase(String input) {
        for (String phrase : input.lines().map(String::strip).filter(line -> line.length() >= 3 && line.length() <= 90)
                .limit(8).toList()) {
            Pattern literal = Pattern.compile(Pattern.quote(phrase), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            for (Text text : texts) {
                var match = literal.matcher(text.value());
                if (match.find()) {
                    return text.evidence(excerpt(text.value(), match.start(), match.end()));
                }
            }
        }
        return null;
    }

    MarketReport.TopicEvidence topic(List<ProposalPassage> proposalPassages) {
        MarketReport.TopicEvidence best = null;
        int bestScore = 0;
        for (Text text : texts) {
            for (String passage : SENTENCE_BREAK.split(text.value())) {
                var hits = WORD.matcher(passage).results()
                        .map(word -> new Hit(word.start(), word.end(), key(word.group()), word.group()))
                        .filter(hit -> !hit.key().isEmpty()).toList();
                for (var proposal : proposalPassages) {
                    var matching = hits.stream().filter(hit -> proposal.words().contains(hit.key())).toList();
                    for (int start = 0; start < matching.size(); start++) {
                        Hit first = matching.get(start);
                        int limit = offset(passage, first.start(), 108);
                        var terms = new LinkedHashMap<String, Hit>();
                        for (int index = start; index < matching.size() && matching.get(index).end() <= limit; index++) {
                            Hit hit = matching.get(index);
                            terms.putIfAbsent(hit.key(), hit);
                        }
                        var chosen = terms.values().stream()
                                .sorted(java.util.Comparator.comparing(hit -> BROAD_WORDS.contains(hit.key())))
                                .limit(MAX_MATCHES).toList();
                        int score = matchScore(chosen);
                        if (score > bestScore) {
                            int end = chosen.stream().mapToInt(Hit::end).max().orElseThrow();
                            var excerpt = text.evidence(excerpt(passage, first.start(), end));
                            var words = chosen.stream().sorted(java.util.Comparator.comparingInt(Hit::start))
                                    .map(Hit::word).toList();
                            best = new MarketReport.TopicEvidence(excerpt, words, proposal.value());
                            bestScore = score;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static int matchScore(List<Hit> terms) {
        int specific = (int) terms.stream().filter(hit -> !BROAD_WORDS.contains(hit.key())).count();
        return terms.size() < MIN_MATCHES || specific == 0 ? 0 : 3 * specific + terms.size();
    }

    static List<ProposalPassage> proposalPassages(JsonNode proposal) {
        List<ProposalPassage> passages = new ArrayList<>();
        for (String field : List.of("summary", "manuscript_summary", "purpose", "toc", "target", "difference", "title")) {
            String value = proposal.path(field).asText("");
            for (String sentence : SENTENCE_BREAK.split(value.substring(0, offset(value, 0, 1_500)))) {
                String text = sentence.strip();
                int end = offset(text, 0, 220);
                String slice = text.substring(0, end);
                Set<String> words = WORD.matcher(slice).results().map(word -> key(word.group()))
                        .filter(word -> !word.isEmpty()).collect(Collectors.toSet());
                if (words.size() >= MIN_MATCHES) {
                    passages.add(new ProposalPassage(end < text.length() ? slice + "…" : slice, words));
                }
            }
        }
        return passages;
    }

    private static String key(String word) {
        String normalized = Normalizer.normalize(word, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String stem = PARTICLE.matcher(normalized).replaceFirst("");
        return stem.length() < 2 || stem.codePoints().noneMatch(Character::isLetter)
                || COMMON_WORDS.contains(normalized) || COMMON_WORDS.contains(stem) ? "" : stem;
    }

    static String excerpt(String text, int start, int end) {
        int excerptStart = text.offsetByCodePoints(start, -Math.min(24, text.codePointCount(0, start)));
        int excerptEnd = offset(text, end, 112);
        var words = WORD.matcher(text);
        while (words.find() && words.start() < excerptEnd) {
            if (words.start() < excerptStart && excerptStart < words.end()) {
                excerptStart = words.start();
            }
            if (excerptEnd < words.end()) {
                excerptEnd = words.end();
            }
        }
        return (excerptStart > 0 ? "…" : "") + text.substring(excerptStart, excerptEnd).strip()
                + (excerptEnd < text.length() ? "…" : "");
    }

    private static int offset(String text, int start, int length) {
        return text.offsetByCodePoints(start, Math.min(length, text.codePointCount(start, text.length())));
    }
}
