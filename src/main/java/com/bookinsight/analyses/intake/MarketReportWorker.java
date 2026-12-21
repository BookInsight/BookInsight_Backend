package com.bookinsight.analyses.intake;

import com.bookinsight.catalog.enrichment.ReportCatalogRefresh;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MarketReportWorker {
    private static final Logger LOG = LoggerFactory.getLogger(MarketReportWorker.class);
    private final MarketReportJobs jobs;
    private final MarketReportMapper data;
    private final ReportCatalogRefresh refresh;
    private final MarketLanguageModel model;
    private final ObjectMapper json;

    MarketReportWorker(MarketReportJobs jobs, MarketReportMapper data, ReportCatalogRefresh refresh,
                       MarketLanguageModel model, ObjectMapper json) {
        this.jobs = jobs;
        this.data = data;
        this.refresh = refresh;
        this.model = model;
        this.json = json;
    }

    @Scheduled(fixedDelay = 1500, scheduler = "marketReportScheduler")
    void run() throws IOException {
        var claim = jobs.claim();
        if (claim == null) {
            return;
        }
        try {
            var notes = new LinkedHashSet<String>();
            LocalDate currentMonth = LocalDate.now(ZoneId.of("Asia/Seoul")).withDayOfMonth(1);
            var loans = Set.copyOf(data.missingLoanData(claim.id(), currentMonth.minusMonths(12), currentMonth));
            for (var book : data.selectedBooks(claim.id())) {
                if (loans.contains(book.isbn13())) {
                    if (!jobs.renew(claim)) {
                        return;
                    }
                    note(notes, "도서관정보나루", refresh.refreshLoans(book.id(), book.isbn13()));
                }
            }
            var priced = data.selectedPrices(claim.id()).stream().map(MarketReportMapper.Price::bookId)
                    .collect(Collectors.toSet());
            for (var book : data.selectedBooks(claim.id())) {
                if (book.tocText() == null || book.tocText().isBlank()) {
                    if (!jobs.renew(claim)) {
                        return;
                    }
                    note(notes, "국립중앙도서관 ISBN 서지", refresh.refreshToc(book.id(), book.isbn13()));
                }
                if (!priced.contains(book.id()) || book.description() == null || book.description().isBlank()) {
                    if (!jobs.renew(claim)) {
                        return;
                    }
                    note(notes, "카카오 책 검색", refresh.refreshPrice(book.id(), book.isbn13()));
                }
            }
            if (!jobs.renew(claim)) {
                return;
            }
            var proposal = json.readTree(claim.inputPayload());
            MarketReport report = jobs.build(claim, proposal, List.copyOf(notes));
            try {
                report = report.withSuggestion(model.suggest(proposal, report));
            } catch (IOException e) {
                LOG.info("Market LLM response unavailable for {}", claim.id());
            }
            jobs.complete(claim, report);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            LOG.warn("Market report attempt failed for {} ({})", claim.id(), e.getClass().getSimpleName());
            jobs.retry(claim);
        }
    }

    private static void note(Set<String> notes, String source, ReportCatalogRefresh.Outcome outcome) {
        switch (outcome) {
            case NO_KEY -> notes.add(source + " 키가 설정되지 않아 저장된 자료로 분석했습니다.");
            case FAILED -> notes.add(source + "에서 일부 자료를 받아오지 못해 확보한 자료로 분석했습니다.");
            case REFRESHED, RECENT, NO_DATA -> { }
        }
    }
}

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MarketReportScheduling {
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler marketReportScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("market-report-");
        return scheduler;
    }
}
