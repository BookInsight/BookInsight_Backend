package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.stream.Collectors;

import static com.bookinsight.analyses.intake.MarketBookEvidence.excerpt;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record MarketReport(List<String> selectedIsbns, Scope scope, Demand demand, List<Competitor> competitors,
                    Suggestion suggestion, Prices prices, List<String> dataNotes) {
    static final int LOAN_MONTHS = 12;
    static final int MIN_SELECTED_FOR_COMPARISON = 3;
    private static final int MIN_REFERENCE_FOR_COMPARISON = 5;
    private static final BigDecimal PRICE_BAND_WIDTH = BigDecimal.valueOf(5_000);

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Scope(LocalDate asOf, int selectedBookCount, Integer publicationYearFrom, Integer publicationYearTo,
                 Map<Integer, Long> countsByYear) {
        long knownPublicationYears() {
            return countsByYear == null ? 0 : countsByYear.values().stream().mapToLong(Long::longValue).sum();
        }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Demand(String assessment, String source, LocalDate periodFrom, LocalDate periodTo, int observedBookCount,
                  int completeBookCount, int referenceBookCount, BigDecimal medianLoans, BigDecimal referenceMedianLoans,
                  Integer booksAboveReference, BigDecimal top3SharePct, List<Month> monthlyTrend,
                  List<String> referenceTopics, boolean usedEarlierWindow) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Month(LocalDate month, Long loanCount, int observedBookCount) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Competitor(String isbn13, String title, String publisher, Integer publicationYear, String subject,
                      String selectionReason, Evidence evidence, String differenceStatus,
                      Evidence targetEvidence, Evidence purposeEvidence,
                      @JsonProperty("loans_12m") Long loans12m, BigDecimal listPrice, TopicEvidence topicEvidence,
                      @JsonInclude(JsonInclude.Include.NON_NULL) ComparisonExplanation comparisonExplanation) {
        Competitor withComparisonExplanation(ComparisonExplanation explanation) {
            return new Competitor(isbn13, title, publisher, publicationYear, subject, selectionReason, evidence,
                    differenceStatus, targetEvidence, purposeEvidence, loans12m, listPrice, topicEvidence, explanation);
        }

        int confirmedCriteria() {
            return (targetEvidence == null ? 0 : 1) + (purposeEvidence == null ? 0 : 1);
        }

        int matchedTopicTerms() {
            return topicEvidence == null ? 0 : topicEvidence.matchedTerms().size();
        }

        List<Evidence> passages() {
            return java.util.stream.Stream.of(evidence, targetEvidence, purposeEvidence,
                            topicEvidence == null ? null : topicEvidence.passage())
                    .filter(java.util.Objects::nonNull).distinct().toList();
        }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Evidence(String field, String quote, String source, LocalDateTime observedAt) {
    }

    record ComparisonExplanation(String summary, Evidence evidence) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record TopicEvidence(Evidence passage, List<String> matchedTerms, String proposalExcerpt) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Suggestion(String action, String rationale, String proposalExcerpt, String evidenceIsbn, Evidence evidence,
                      String method) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Prices(String currency, int includedBookCount, BigDecimal minPrice, BigDecimal medianPrice,
                  BigDecimal maxPrice, List<PriceBand> bands, List<PricePoint> books) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PriceBand(BigDecimal fromInclusive, BigDecimal toExclusive, int bookCount) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PricePoint(String isbn13, String title, BigDecimal amount, String source, LocalDateTime observedAt) {
    }

    static MarketReport build(LocalDate asOf, List<MarketReportMapper.Book> books, JsonNode proposal,
                              LocalDate lastMonth, List<MarketReportMapper.Loan> loans, List<Long> reference,
                              List<MarketReportMapper.Price> prices, List<String> dataNotes, List<String> referenceTopics,
                              List<MarketReportMapper.SourceText> sourceTexts) {
        var years = books.stream().map(MarketReportMapper.Book::publicationYear).filter(year -> year != null)
                .mapToInt(Integer::intValue).summaryStatistics();
        var scope = new Scope(asOf, books.size(), years.getCount() == 0 ? null : years.getMin(),
                years.getCount() == 0 ? null : years.getMax(),
                books.stream().filter(book -> book.publicationYear() != null).collect(java.util.stream.Collectors
                        .groupingBy(MarketReportMapper.Book::publicationYear, java.util.TreeMap::new,
                                java.util.stream.Collectors.counting())));
        Map<Long, Long> completeTotals = completeTotals(loans);
        Map<Long, MarketReportMapper.Price> pricesByBook = new HashMap<>();
        prices.forEach(price -> pricesByBook.put(price.bookId(), price));

        String difference = proposal.path("difference").asText("").strip();
        String target = proposal.path("target").asText("").strip();
        String purpose = proposal.path("purpose").asText("").strip();
        var proposalPassages = MarketBookEvidence.proposalPassages(proposal);
        var sources = sourceTexts.stream().collect(Collectors.groupingBy(MarketReportMapper.SourceText::bookId));
        List<Competitor> competitors = books.stream().sorted(Comparator.comparingInt(MarketReportMapper.Book::candidateRank))
                .map(book -> competitor(book, new MarketBookEvidence(book, sources.getOrDefault(book.id(), List.of())),
                        difference, target, purpose, proposalPassages, completeTotals.get(book.id()), pricesByBook.get(book.id())))
                .sorted(Comparator.comparingInt(Competitor::confirmedCriteria)
                        .thenComparing(book -> "phrase_found".equals(book.differenceStatus()))
                        .thenComparingInt(Competitor::matchedTopicTerms)
                        .thenComparing(book -> book.evidence() != null).reversed())
                .limit(3).toList();
        return new MarketReport(books.stream().map(MarketReportMapper.Book::isbn13).toList(), scope,
                demand(asOf, lastMonth, loans, completeTotals, reference, referenceTopics), competitors,
                suggestion(proposal, difference, competitors), priceSummary(books, pricesByBook), dataNotes);
    }

    boolean isPartial() {
        return "insufficient_data".equals(demand.assessment()) || prices.includedBookCount() < scope.selectedBookCount()
                || scope.knownPublicationYears() < scope.selectedBookCount()
                || competitorsWithEvidence() < competitors.size();
    }

    long competitorsWithEvidence() {
        return competitors.stream().filter(book -> book.evidence() != null).count();
    }

    MarketReport withModelAnalysis(Suggestion improved, List<Competitor> explained) {
        return new MarketReport(selectedIsbns, scope, demand, explained, improved, prices, dataNotes);
    }

    static Map<Long, Long> completeTotals(List<MarketReportMapper.Loan> loans) {
        Map<Long, LongSummaryStatistics> byBook = new HashMap<>();
        for (var loan : loans) {
            byBook.computeIfAbsent(loan.bookId(), key -> new LongSummaryStatistics()).accept(loan.loanCount());
        }
        Map<Long, Long> complete = new HashMap<>();
        byBook.forEach((id, stats) -> {
            if (stats.getCount() == LOAN_MONTHS) {
                complete.put(id, stats.getSum());
            }
        });
        return complete;
    }

    static boolean hasComparisonCoverage(int selectedCount, int referenceCount) {
        return selectedCount >= MIN_SELECTED_FOR_COMPARISON && referenceCount >= MIN_REFERENCE_FOR_COMPARISON;
    }

    private static Demand demand(LocalDate asOf, LocalDate lastMonth, List<MarketReportMapper.Loan> loans,
                                 Map<Long, Long> complete, List<Long> reference, List<String> referenceTopics) {
        LocalDate firstMonth = lastMonth == null ? null : lastMonth.minusMonths(LOAN_MONTHS - 1);
        Map<LocalDate, LongSummaryStatistics> byMonth = new HashMap<>();
        for (var loan : loans) {
            if (complete.containsKey(loan.bookId())) {
                byMonth.computeIfAbsent(loan.loanMonth(), key -> new LongSummaryStatistics()).accept(loan.loanCount());
            }
        }
        List<Month> trend = new ArrayList<>();
        if (firstMonth != null) {
            for (int offset = 0; offset < LOAN_MONTHS; offset++) {
                LocalDate month = firstMonth.plusMonths(offset);
                var stats = byMonth.get(month);
                trend.add(new Month(month, stats == null ? null : stats.getSum(), stats == null ? 0 : (int) stats.getCount()));
            }
        }
        BigDecimal median = median(complete.values().stream().map(BigDecimal::valueOf).sorted().toList());
        BigDecimal referenceMedian = median(reference.stream().map(BigDecimal::valueOf).sorted().toList());
        String assessment = "insufficient_data";
        Integer aboveReference = null;
        if (hasComparisonCoverage(complete.size(), reference.size())) {
            int comparison = median.compareTo(referenceMedian);
            assessment = comparison > 0 ? "above_reference" : comparison < 0 ? "below_reference" : "at_reference";
            aboveReference = (int) complete.values().stream()
                    .filter(count -> BigDecimal.valueOf(count).compareTo(referenceMedian) > 0).count();
        }
        long total = complete.values().stream().mapToLong(Long::longValue).sum();
        long top3 = complete.values().stream().sorted(Comparator.reverseOrder()).limit(3).mapToLong(Long::longValue).sum();
        BigDecimal top3Share = complete.size() > 3 && total > 0
                ? BigDecimal.valueOf(top3).multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP)
                : null;
        return new Demand(assessment, "DATA4LIBRARY", firstMonth,
                lastMonth == null ? null : lastMonth.plusMonths(1).minusDays(1),
                (int) loans.stream().map(MarketReportMapper.Loan::bookId).distinct().count(),
                complete.size(), reference.size(), median, referenceMedian, aboveReference, top3Share, List.copyOf(trend),
                referenceTopics, lastMonth != null && lastMonth.isBefore(asOf.withDayOfMonth(1).minusMonths(1)));
    }

    private static Competitor competitor(MarketReportMapper.Book book, MarketBookEvidence material,
                                         String difference, String target, String purpose,
                                         List<MarketBookEvidence.ProposalPassage> proposalPassages,
                                         Long loans, MarketReportMapper.Price price) {
        Evidence differenceEvidence = material.phrase(difference);
        Evidence targetEvidence = material.phrase(target);
        Evidence purposeEvidence = material.phrase(purpose);
        TopicEvidence topic = material.topic(proposalPassages);
        Evidence evidence = differenceEvidence;
        if (evidence == null) {
            evidence = topic != null ? topic.passage() : targetEvidence;
        }
        if (evidence == null) {
            evidence = purposeEvidence != null ? purposeEvidence : material.introduction();
        }
        String status = difference.isEmpty() ? "not_requested" : differenceEvidence != null ? "phrase_found"
                : evidence == null ? "unavailable" : "phrase_not_found";
        String reason = selectionReason(targetEvidence, purposeEvidence, differenceEvidence, topic);
        return new Competitor(book.isbn13(), book.title(), book.publisher(), book.publicationYear(), book.subject(),
                reason, evidence, status, targetEvidence, purposeEvidence, loans, price == null ? null : price.amount(), topic, null);
    }

    private static String selectionReason(Evidence target, Evidence purpose, Evidence difference, TopicEvidence topic) {
        if (target != null || purpose != null) {
            String criterion = target == null ? "출판 목적" : purpose == null ? "목표 독자" : "목표 독자와 출판 목적";
            return "기획안의 " + criterion + " 문구가 도서 자료에 나옵니다.";
        }
        if (difference != null) {
            return "기획안에 쓴 차별점 문구가 도서 자료에 나옵니다.";
        }
        if (topic != null) {
            String field = "toc".equals(topic.passage().field()) ? "목차" : "책소개";
            return "기획안과 " + field + "에 겹치는 표현이 있습니다. " + String.join(" · ", topic.matchedTerms());
        }
        return "유사 도서 검색 순위를 기준으로 참고 도서에 포함했습니다.";
    }

    private static Suggestion suggestion(JsonNode proposal, String difference, List<Competitor> competitors) {
        var overlap = competitors.stream().filter(book -> "phrase_found".equals(book.differenceStatus())).findFirst();
        if (overlap.isPresent()) {
            var book = overlap.get();
            return new Suggestion("차별점을 실제 사례나 결과물로 구체화하세요.",
                    "비교 도서의 공개 자료에서 기획안에 적은 표현이 확인됐습니다. 독자가 완성할 과제나 결과물을 적고 다시 비교하세요.",
                    excerpt(difference, 0, 0), book.isbn13(), book.evidence(), "rules");
        }
        var known = competitors.stream().filter(book -> book.evidence() != null).findFirst().orElse(null);
        if (!difference.isEmpty()) {
            return new Suggestion("대표 사례나 실습을 한 쪽 분량의 샘플로 만들어 비교하세요.",
                    known == null ? "선택한 도서의 공개 소개와 목차를 추가로 확보하면 이 차별점을 비교할 수 있습니다."
                            : "확보한 비교 도서의 자료에서 입력 문구를 그대로 찾지 못했습니다. 샘플로 구체화하면 비교 지점이 선명해집니다.",
                    excerpt(difference, 0, 0), known == null ? null : known.isbn13(), known == null ? null : known.evidence(), "rules");
        }
        String target = proposal.path("target").asText("").strip();
        if (known != null && known.topicEvidence() != null) {
            String terms = String.join(" · ", known.topicEvidence().matchedTerms());
            return new Suggestion("겹치는 주제를 어떤 독자와 실습 결과물로 좁힐지 기획서에 적어보세요.",
                    "비교 도서의 공개 자료에 " + terms + " 표현이 함께 나옵니다. 기획안의 사례와 완성할 결과물을 이 범위와 대조하세요.",
                    known.topicEvidence().proposalExcerpt(), known.isbn13(), known.topicEvidence().passage(), "rules");
        }
        return new Suggestion("독자와 그 독자가 책을 읽고 완성할 일을 한 문장으로 적어보세요.",
                known == null ? "이 문장을 첫 장의 사례와 연결하고, 비교 도서의 소개나 목차를 확보해 겹치는 범위를 확인하세요."
                        : "비교 도서의 공개 소개나 목차에서 다루는 범위와 대조해 기획서에 자신만의 사례를 명시하세요.",
                target.isEmpty() ? null : excerpt(target, 0, 0), known == null ? null : known.isbn13(),
                known == null ? null : known.evidence(), "rules");
    }

    private static Prices priceSummary(List<MarketReportMapper.Book> books, Map<Long, MarketReportMapper.Price> prices) {
        List<PricePoint> points = books.stream().filter(book -> prices.containsKey(book.id())).map(book -> {
            var price = prices.get(book.id());
            return new PricePoint(book.isbn13(), book.title(), price.amount(), price.source(), price.observedAt());
        }).sorted(Comparator.comparing(PricePoint::amount).thenComparing(PricePoint::isbn13)).toList();
        List<BigDecimal> amounts = points.stream().map(PricePoint::amount).toList();
        Map<BigDecimal, Integer> counts = new java.util.TreeMap<>();
        amounts.forEach(amount -> counts.merge(amount.divideToIntegralValue(PRICE_BAND_WIDTH).multiply(PRICE_BAND_WIDTH),
                1, Integer::sum));
        List<PriceBand> bands = counts.entrySet().stream()
                .map(range -> new PriceBand(range.getKey(), range.getKey().add(PRICE_BAND_WIDTH), range.getValue())).toList();
        return new Prices("KRW", points.size(), points.isEmpty() ? null : amounts.getFirst(), median(amounts),
                points.isEmpty() ? null : amounts.getLast(), bands, points);
    }

    private static BigDecimal median(List<BigDecimal> sorted) {
        int count = sorted.size();
        if (count == 0) {
            return null;
        }
        return count % 2 == 1 ? sorted.get(count / 2)
                : sorted.get(count / 2 - 1).add(sorted.get(count / 2)).divide(BigDecimal.valueOf(2));
    }
}
