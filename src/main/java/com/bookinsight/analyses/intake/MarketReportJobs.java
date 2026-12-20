package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

@Service
class MarketReportJobs {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int CANDIDATE_END_MONTHS = 3;
    private final MarketReportMapper mapper;
    private final ObjectMapper json;

    record Claim(String id, String inputPayload, int attempt) {
    }

    private record LoanWindow(LocalDate endMonth, List<MarketReportMapper.Loan> selected, List<Long> reference) {
        boolean supportsComparison() {
            return MarketReport.hasComparisonCoverage(MarketReport.completeTotals(selected).size(), reference.size());
        }
    }

    MarketReportJobs(MarketReportMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = JsonProcessingException.class)
    public Claim claim() throws JsonProcessingException {
        var now = utcNow();
        var job = mapper.lockNext(now);
        if (job == null) {
            return null;
        }
        if (job.attemptCount() >= 2) {
            mapper.failReport(job.id(), json.writeValueAsString(Map.of("code", "market_report_failed",
                    "message", "출간 검토 보고서를 만들지 못했습니다. 기획안을 다시 제출해주세요.")), now);
            return null;
        }
        mapper.start(job.id(), now.plus(LEASE));
        return new Claim(job.id(), job.inputPayload(), job.attemptCount() + 1);
    }

    boolean renew(Claim claim) {
        var now = utcNow();
        return mapper.renew(claim.id(), claim.attempt(), now, now.plus(LEASE)) == 1;
    }

    void retry(Claim claim) {
        var now = utcNow();
        mapper.renew(claim.id(), claim.attempt(), now, now.plusSeconds(10));
    }

    @Transactional(readOnly = true)
    public MarketReport build(Claim claim, JsonNode proposal, List<String> notes) {
        LocalDate today = LocalDate.now(KOREA);
        var books = mapper.selectedBooks(claim.id());
        var topics = mapper.commonTopics(claim.id());
        var window = selectLoanWindow(claim.id(), today.withDayOfMonth(1).minusMonths(1), topics, books.size());
        return MarketReport.build(today, books, proposal, window.endMonth(), window.selected(), window.reference(),
                mapper.selectedPrices(claim.id()), notes, topics, mapper.selectedSourceTexts(claim.id()));
    }

    private LoanWindow selectLoanWindow(String id, LocalDate latestMonth, List<String> topics, int selectedBooks) {
        var latest = loadLoanWindow(id, latestMonth, topics);
        if (topics.isEmpty() || selectedBooks < MarketReport.MIN_SELECTED_FOR_COMPARISON || latest.supportsComparison()) {
            return latest;
        }
        for (int monthsBack = 1; monthsBack < CANDIDATE_END_MONTHS; monthsBack++) {
            var older = loadLoanWindow(id, latestMonth.minusMonths(monthsBack), topics);
            if (older.supportsComparison()) {
                return older;
            }
        }
        return latest;
    }

    private LoanWindow loadLoanWindow(String id, LocalDate endMonth, List<String> topics) {
        var first = endMonth.minusMonths(MarketReport.LOAN_MONTHS - 1);
        return new LoanWindow(endMonth, mapper.selectedLoans(id, first, endMonth),
                topics.isEmpty() ? List.of() : mapper.referenceLoanTotals(id, first, endMonth, topics));
    }

    @Transactional(rollbackFor = JsonProcessingException.class)
    public void complete(Claim claim, MarketReport report) throws JsonProcessingException {
        var now = utcNow();
        if (mapper.lockRunning(claim.id(), claim.attempt(), now) == null) {
            return;
        }
        Map<String, MarketReport.Competitor> competitors = report.competitors().stream()
                .collect(java.util.stream.Collectors.toMap(MarketReport.Competitor::isbn13, book -> book));
        for (var book : mapper.selectedBooks(claim.id())) {
            var competitor = competitors.get(book.isbn13());
            if (competitor != null) {
                mapper.markCompetitor(claim.id(), book.id(), competitor.selectionReason());
            }
        }
        mapper.saveReport(claim.id(), json.writeValueAsString(report), now);
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
