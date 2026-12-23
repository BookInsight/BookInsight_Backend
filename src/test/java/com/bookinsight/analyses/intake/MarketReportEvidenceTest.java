package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketReportEvidenceTest {
    private static final LocalDateTime COLLECTED = LocalDateTime.of(2026, 12, 20, 1, 0);
    private static final String ISBN = "9791169210089";
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void keepsKoreanWordsWholeAtBothExcerptBoundaries() {
        String before = "수업 준비부터 평가, 학급 운영, 생활기록부 ";
        String match = "작성";
        String after = " " + "가".repeat(109) + " 업무까지";
        String text = "책소개입니다. " + before + match + after + " 다룹니다.";
        int start = text.indexOf(match);

        assertEquals("…" + before + match + after + "…",
                MarketBookEvidence.excerpt(text, start, start + match.length()));
    }

    @Test
    void findsProposalTopicsInAnAdditionalSourcedDescription() {
        String introduction = "SQL로 주문 데이터를 처리하는 예제를 다룹니다.";
        var source = new MarketReportMapper.SourceText(1, "KAKAO_BOOK", COLLECTED, introduction, null);
        var report = build(proposal("SQL과 주문 데이터로 월별 매출을 분석"), List.of(book(1, "일반적인 입문서 소개")),
                List.of(source));

        var competitor = report.competitors().getFirst();
        var topic = competitor.topicEvidence();
        assertEquals(List.of("SQL로", "주문", "데이터를"), topic.matchedTerms());
        assertEquals(introduction, topic.passage().quote());
        assertEquals("KAKAO_BOOK", topic.passage().source());
        assertEquals(COLLECTED, topic.passage().observedAt());
        assertEquals("SQL과 주문 데이터로 월별 매출을 분석", topic.proposalExcerpt());
        assertEquals(topic.passage(), competitor.evidence());
        assertTrue(report.suggestion().rationale().contains("주문"));
        assertEquals(competitor.isbn13(), report.suggestion().evidenceIsbn());
    }

    @Test
    void topicMatchDoesNotConfirmAnExactDifferenceOrAudience() {
        var proposal = proposal("SQL 주문 데이터 실습");
        proposal.put("target", "쇼핑몰에 입사한 비전공 기획자");
        proposal.put("purpose", "주문 매출 보고서를 자동으로 만들기");
        proposal.put("difference", "월별 매출과 재구매율 실습");
        var source = new MarketReportMapper.SourceText(1, "NLK_ISBN", COLLECTED, null,
                "1장 개요\n2장 SQL 주문 데이터 집계");
        var competitor = build(proposal, List.of(book(1, null)), List.of(source)).competitors().getFirst();

        assertEquals("phrase_not_found", competitor.differenceStatus());
        assertNull(competitor.targetEvidence());
        assertNull(competitor.purposeEvidence());
        assertEquals("toc", competitor.evidence().field());
        assertEquals("2장 SQL 주문 데이터 집계", competitor.evidence().quote());
    }

    @Test
    void distinguishesGeneralIntroductionAndMissingContentFromTopicEvidence() {
        var proposal = proposal("SQL SQL 주문 데이터 분석 입문");
        var books = List.of(book(1, null), book(2, "SQL에 관한 입문서입니다. 기초부터 활용까지 다룹니다."));
        var competitors = build(proposal, books, List.of()).competitors();

        assertEquals("2", competitors.getFirst().isbn13());
        assertNotNull(competitors.getFirst().evidence());
        assertNull(competitors.getFirst().evidence().source());
        assertNull(competitors.getFirst().topicEvidence());
        assertNull(competitors.getLast().evidence());
    }

    @Test
    void usesOneConcretePassageFromEachSideInsteadOfCombiningMarketingBullets() {
        var proposal = proposal("AI 업무 자동화를 소개합니다. 월별 매출을 집계하는 SQL 보고서 실습을 제시합니다.");
        var source = new MarketReportMapper.SourceText(1, "KAKAO_BOOK", COLLECTED,
                "★ AI 업무 자동화 ★ SQL 보고서 기능 ★ 월별 매출 실무 안내", null);
        var book = build(proposal, List.of(book(1, null)), List.of(source)).competitors().getFirst();

        assertEquals("월별 매출을 집계하는 SQL 보고서 실습을 제시합니다.", book.topicEvidence().proposalExcerpt());
        assertEquals("월별 매출 실무 안내", book.topicEvidence().passage().quote());
        assertEquals(List.of("월별", "매출"), book.topicEvidence().matchedTerms());
    }

    @Test
    void broadTopicWordsAloneKeepTheBookAsAReference() {
        var proposal = proposal("AI로 문서 업무를 자동화합니다. 월별 매출 보고서를 만드는 책입니다.");
        var source = new MarketReportMapper.SourceText(1, "KAKAO_BOOK", COLLECTED,
                "AI 문서 업무 자동화 도구를 소개합니다.", null);
        var book = build(proposal, List.of(book(1, null)), List.of(source)).competitors().getFirst();

        assertNull(book.topicEvidence());
        assertEquals("유사 도서 검색 순위를 기준으로 참고 도서에 포함했습니다.", book.selectionReason());
        assertEquals("AI 문서 업무 자동화 도구를 소개합니다.", book.evidence().quote());
    }

    @Test
    void modelMustCiteAnExactExcerptFromTheNamedSourcedBook() {
        var proposal = proposal("SQL 주문 데이터");
        proposal.put("difference", "쇼핑몰 주문 테이블");
        var source = new MarketReportMapper.SourceText(1, "NLK_ISBN", COLLECTED,
                "쇼핑몰 주문 테이블로 결과물을 작성합니다.", "2장 SQL 주문 데이터 집계");
        var report = build(proposal, List.of(book(1, null)), List.of(source));
        var competitor = report.competitors().getFirst();
        var topic = competitor.topicEvidence().passage();
        assertEquals("phrase_found", competitor.differenceStatus());
        assertEquals("description", competitor.evidence().field());

        var model = json.createObjectNode().put("action", "집계 과제를 추가하세요.")
                .put("rationale", "목차에서 주문 집계를 확인했습니다.").put("evidence_isbn", ISBN)
                .put("evidence_quote", topic.quote());
        assertEquals(topic, MarketLanguageModel.validated(model, report).evidence());
        assertEquals("llm", MarketLanguageModel.validated(model, report).method());
        model.put("evidence_isbn", "9791191941029");
        assertSame(report.suggestion(), MarketLanguageModel.validated(model, report));
        model.put("evidence_isbn", ISBN).put("evidence_quote", topic.quote() + " 근거 밖 문장");
        assertSame(report.suggestion(), MarketLanguageModel.validated(model, report));

        var legacy = build(proposal, List.of(book(1, "쇼핑몰 주문 테이블로 결과물을 작성합니다.")), List.of());
        model.put("evidence_quote", legacy.competitors().getFirst().evidence().quote());
        assertSame(legacy.suggestion(), MarketLanguageModel.validated(model, legacy));
    }

    @Test
    void comparisonSummariesRequireSourcedQuotesFromTheirOwnBook() {
        var report = build(proposal("SQL 주문 데이터"), List.of(book(1, null), book(2, null), book(3, "출처 없는 소개")),
                List.of(new MarketReportMapper.SourceText(1, "NLK_ISBN", COLLECTED, null, "2장 SQL 주문 데이터 집계"),
                        new MarketReportMapper.SourceText(2, "KAKAO_BOOK", COLLECTED, "문서 작성 실습을 소개합니다.", null)));
        var first = report.competitors().stream().filter(book -> book.isbn13().equals(ISBN)).findFirst().orElseThrow();
        var second = report.competitors().stream().filter(book -> book.isbn13().equals("2")).findFirst().orElseThrow();
        var third = report.competitors().stream().filter(book -> book.isbn13().equals("3")).findFirst().orElseThrow();
        var response = json.createObjectNode();
        var comparisons = response.putArray("comparisons");
        comparisons.addObject().put("isbn13", ISBN).put("summary", "주문 데이터 집계를 다룹니다.")
                .put("evidence_quote", first.evidence().quote());
        comparisons.addObject().put("isbn13", "2").put("summary", "다른 도서의 발췌입니다.")
                .put("evidence_quote", first.evidence().quote());
        comparisons.addObject().put("isbn13", "3").put("summary", "출처 없는 발췌입니다.")
                .put("evidence_quote", third.evidence().quote());
        comparisons.addObject().put("isbn13", "unknown").put("summary", "선택 목록 밖의 도서입니다.")
                .put("evidence_quote", second.evidence().quote());

        var enriched = MarketLanguageModel.validatedReport(response, report);
        var explanation = enriched.competitors().stream().filter(book -> book.isbn13().equals(ISBN))
                .findFirst().orElseThrow().comparisonExplanation();
        assertEquals("주문 데이터 집계를 다룹니다.", explanation.summary());
        assertEquals(first.evidence(), explanation.evidence());
        assertEquals(1, enriched.competitors().stream().filter(book -> book.comparisonExplanation() != null).count());
        assertSame(report.suggestion(), enriched.suggestion());
        assertEquals(report.competitors(), MarketLanguageModel.validatedReport(json.createObjectNode(), report).competitors());
    }

    private ObjectNode proposal(String summary) {
        return json.createObjectNode().put("input_mode", "plan").put("summary", summary);
    }

    private static MarketReportMapper.Book book(int id, String description) {
        return new MarketReportMapper.Book(id, id == 1 ? ISBN : Integer.toString(id), "도서 " + id, "출판사",
                "데이터 분석", 2026, description, null, id);
    }

    private static MarketReport build(ObjectNode proposal, List<MarketReportMapper.Book> books,
                                      List<MarketReportMapper.SourceText> sources) {
        return MarketReport.build(COLLECTED.toLocalDate(), books, proposal, LocalDate.of(2026, 11, 1),
                List.of(), List.of(), List.of(), List.of(), List.of(), sources);
    }
}
