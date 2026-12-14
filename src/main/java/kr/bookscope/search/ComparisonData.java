package kr.bookscope.search;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import kr.bookscope.search.SearchData.Evidence;
import kr.bookscope.search.SearchData.InputSnapshot;
import kr.bookscope.web.ApiError;

final class ComparisonData {
    private ComparisonData() {}

    record BookContext(long searchResultId, Evidence evidence) {}

    record Context(InputSnapshot proposal, List<BookContext> books) {}

    record ProposalEvidence(String sourceField, String quote) {}

    record EvidenceQuote(long searchResultId, String sourceField, String quote) {}

    record Finding(String point, List<EvidenceQuote> evidence) {}

    record Item(String axis, List<ProposalEvidence> proposalEvidence, List<Finding> overlaps,
            List<Finding> confirmedDifferences, List<String> differentiationSuggestions,
            List<String> reviewQuestions, List<String> insufficientEvidence) {}

    record BookComparison(long searchResultId, List<Item> items) {}

    record Report(List<BookComparison> bookComparisons) {}

    record Comparison(long comparisonId, long searchRunId, InputSnapshot inputSnapshot, List<Long> selectedResultIds,
            String status, String model, Instant createdAt, Report report, ApiError error) {}

    record ComparisonRow(long comparisonId, long searchRunId, String inputSnapshotJson, String status,
            String model, LocalDateTime executedAt, String reportJson, String errorCode) {}

    record ComparisonLink(long searchRunId, long comparisonId) {}
}
