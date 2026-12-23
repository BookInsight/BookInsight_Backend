package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketReportDemandTest {
    private static final LocalDate FIRST_MONTH = LocalDate.of(2026, 1, 1);
    private static final LocalDate LAST_MONTH = FIRST_MONTH.plusMonths(11);

    @Test
    void addsLoansForTheSameCompleteBooksInEveryMonth() {
        var loans = new ArrayList<MarketReportMapper.Loan>();
        for (int month = 0; month < 12; month++) {
            var date = FIRST_MONTH.plusMonths(month);
            loans.add(new MarketReportMapper.Loan(1, date, month));
            loans.add(new MarketReportMapper.Loan(2, date, month * 2));
            if (month != 6) {
                loans.add(new MarketReportMapper.Loan(3, date, 100));
            }
        }

        var demand = demand(loans);

        assertEquals(3, demand.observedBookCount());
        assertEquals(2, demand.completeBookCount());
        assertEquals(12, demand.monthlyTrend().size());
        for (int month = 0; month < 12; month++) {
            assertEquals(new MarketReport.Month(FIRST_MONTH.plusMonths(month), month * 3L, 2),
                    demand.monthlyTrend().get(month));
        }
    }

    @Test
    void reportsNoComparableTotalsWhenOnlyPartialLoanDataExists() {
        var demand = demand(List.of(new MarketReportMapper.Loan(1, FIRST_MONTH, 100)));

        assertEquals(1, demand.observedBookCount());
        assertEquals(0, demand.completeBookCount());
        assertEquals(12, demand.monthlyTrend().size());
        assertTrue(demand.monthlyTrend().stream().allMatch(month ->
                month.loanCount() == null && month.observedBookCount() == 0));
    }

    private static MarketReport.Demand demand(List<MarketReportMapper.Loan> loans) {
        var books = List.of(book(1), book(2), book(3));
        return MarketReport.build(LAST_MONTH.plusMonths(1), books, new ObjectMapper().createObjectNode(),
                LAST_MONTH, loans, List.of(), List.of(), List.of(), List.of(), List.of()).demand();
    }

    private static MarketReportMapper.Book book(int id) {
        return new MarketReportMapper.Book(id, Integer.toString(id), "도서 " + id, "출판사", "데이터 분석",
                2026, null, null, id);
    }
}
