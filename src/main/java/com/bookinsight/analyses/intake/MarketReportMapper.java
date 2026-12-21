package com.bookinsight.analyses.intake;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface MarketReportMapper {
    record Job(String id, String inputPayload, int attemptCount) {
    }

    record Book(long id, String isbn13, String title, String publisher, String subject, Integer publicationYear,
                String description, String tocText, int candidateRank) {
    }

    record SourceText(long bookId, String source, LocalDateTime collectedAt, String description, String tocText) {
    }

    record Loan(long bookId, LocalDate loanMonth, long loanCount) {
    }

    record Price(long bookId, BigDecimal amount, String source, LocalDateTime observedAt) {
    }

    void selectBooks(@Param("id") String id, @Param("isbns") List<String> isbns);

    List<String> selectedIsbns(@Param("id") String id);

    List<Book> selectedBooks(@Param("id") String id);
    List<SourceText> selectedSourceTexts(@Param("id") String id);

    List<String> missingLoanData(@Param("id") String id, @Param("from") LocalDate from, @Param("before") LocalDate before);

    int queueReport(@Param("id") String id);

    Job lockNext(@Param("now") LocalDateTime now);

    void start(@Param("id") String id, @Param("lease") LocalDateTime lease);

    int renew(@Param("id") String id, @Param("attempt") int attempt, @Param("now") LocalDateTime now,
              @Param("lease") LocalDateTime lease);

    String lockRunning(@Param("id") String id, @Param("attempt") int attempt, @Param("now") LocalDateTime now);

    List<Loan> selectedLoans(@Param("id") String id, @Param("from") LocalDate from, @Param("to") LocalDate to);

    List<String> commonTopics(@Param("id") String id);

    List<Long> referenceLoanTotals(@Param("id") String id, @Param("from") LocalDate from, @Param("to") LocalDate to,
                                   @Param("topics") List<String> topics);

    List<Price> selectedPrices(@Param("id") String id);

    void markCompetitor(@Param("id") String id, @Param("bookId") long bookId, @Param("reason") String reason);

    void saveReport(@Param("id") String id, @Param("report") String report, @Param("now") LocalDateTime now);

    void failReport(@Param("id") String id, @Param("error") String error, @Param("now") LocalDateTime now);
}
