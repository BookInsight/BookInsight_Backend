package kr.bookscope.search;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import kr.bookscope.proposal.Proposal;
import kr.bookscope.web.ApiError;

final class SearchData {
    private SearchData() {}

    record InputSnapshot(String topicSummary, String workingTitle, String genre, String targetReaders,
            String intent, String outline, String sampleText) {
        static InputSnapshot from(Proposal proposal) {
            return new InputSnapshot(proposal.topicSummary(), proposal.workingTitle(), proposal.genre(),
                    proposal.targetReaders(), proposal.intent(), proposal.outline(), proposal.sampleText());
        }
    }

    record SourceRef(String provider, String field, Instant retrievedAt, String sourceRecordKey) {}

    record Evidence(long bookId, String title, String description, String toc, SourceRef descriptionSource,
            SourceRef tocSource) {}

    record DocumentSource(Evidence evidence, long descriptionSourceId, Long tocSourceId) {}

    record Document(long documentId, long bookId, String searchText, String sourceRefsJson, String chromaId,
            String indexStatus) {}

    record Hit(Document document, double distance) {}

    record SearchResult(long searchResultId, long documentId, int rank, double distance, String metric,
            Evidence evidence) {}

    record SearchRun(long searchRunId, long proposalId, InputSnapshot inputSnapshot, String status,
            Instant createdAt, List<SearchResult> results, List<Long> comparisonIds, ApiError error) {}

    record RunSummary(long searchRunId, String status, Instant createdAt, List<Long> comparisonIds) {}

    record RunPage(List<RunSummary> items, int page, int size, long totalElements) {}

    record RunSummaryRow(long searchRunId, String status, LocalDateTime executedAt) {}

    record RunRow(long searchRunId, long proposalId, String inputSnapshotJson, String status, String errorCode,
            LocalDateTime executedAt) {}

    record ResultRow(long searchResultId, long documentId, int rank, double distance, String metric,
            String evidenceSnapshotJson) {}

    static class GeneratedKey {
        private long id;

        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }
    }
}
