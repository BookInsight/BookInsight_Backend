package kr.bookscope.search;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import kr.bookscope.search.SearchData.DocumentSource;
import kr.bookscope.search.SearchData.Evidence;
import kr.bookscope.search.SearchData.GeneratedKey;
import kr.bookscope.search.SearchData.Hit;
import kr.bookscope.search.SearchData.InputSnapshot;
import kr.bookscope.search.SearchData.RunPage;
import kr.bookscope.search.SearchData.RunSummary;
import kr.bookscope.search.SearchData.SearchResult;
import kr.bookscope.search.SearchData.SearchRun;
import kr.bookscope.search.SearchData.RunSummaryRow;
import kr.bookscope.search.ComparisonData.ComparisonLink;
import kr.bookscope.web.ApiError;

@Service
class SearchStore {
    private final SearchRunMapper runs;
    private final SearchJson json;
    private final SearchSettings settings;
    private final ComparisonMapper comparisons;

    SearchStore(SearchRunMapper runs, SearchJson json, SearchSettings settings, ComparisonMapper comparisons) {
        this.runs = runs;
        this.json = json;
        this.settings = settings;
        this.comparisons = comparisons;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RunPage history(long memberId, long proposalId, int page, int size) {
        if (!runs.ownsProposal(memberId, proposalId)) throw notFound();
        var pageRows = runs.history(memberId, proposalId, size, (long) page * size);
        var links = comparisonLinks(pageRows.stream().map(RunSummaryRow::searchRunId).toList());
        var summaries = pageRows.stream()
                .map(run -> new RunSummary(run.searchRunId(), run.status(),
                        run.executedAt().toInstant(ZoneOffset.UTC), links.getOrDefault(run.searchRunId(), List.of())))
                .toList();
        return new RunPage(summaries, page, size, runs.countHistory(memberId, proposalId));
    }

    @Transactional
    public SearchRun save(long memberId, long proposalId, InputSnapshot input, String query,
            LocalDateTime started, List<Hit> hits, ApiError error) {
        var key = new GeneratedKey();
        var config = Map.of("collection", settings.collection(), "metric", SearchSettings.METRIC,
                "topK", SearchSettings.TOP_K, "maxDistance", settings.maxDistance(),
                "preprocessVersion", SearchSettings.PREPROCESS_VERSION);
        int inserted = runs.insertRun(memberId, proposalId, json.write(input), query, settings.model(),
                settings.dimensions(), json.write(config), error == null ? "SUCCEEDED" : "FAILED",
                error == null ? null : error.code(), started, LocalDateTime.now(ZoneOffset.UTC), key);
        if (inserted == 0) throw notFound();

        int rank = 1;
        for (Hit hit : hits) {
            Evidence evidence = json.read(hit.document().sourceRefsJson(), DocumentSource.class).evidence();
            runs.insertResult(key.getId(), hit.document().documentId(), rank++, hit.distance(),
                    SearchSettings.METRIC, json.write(evidence));
        }
        return get(memberId, key.getId());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SearchRun get(long memberId, long runId) {
        var run = runs.findRun(memberId, runId);
        if (run == null) throw notFound();
        var results = runs.results(runId).stream()
                .map(row -> new SearchResult(row.searchResultId(), row.documentId(), row.rank(), row.distance(),
                        row.metric(), json.read(row.evidenceSnapshotJson(), Evidence.class)))
                .toList();
        return new SearchRun(runId, run.proposalId(), json.read(run.inputSnapshotJson(), InputSnapshot.class),
                run.status(), run.executedAt().toInstant(ZoneOffset.UTC), results,
                comparisonLinks(List.of(runId)).getOrDefault(runId, List.of()), runError(run.errorCode()));
    }

    public Evidence evidence(long memberId, long runId, long resultId) {
        var row = runs.findEvidence(memberId, runId, resultId);
        if (row == null) throw notFound();
        return json.read(row.evidenceSnapshotJson(), Evidence.class);
    }

    static ApiError runError(String code) {
        if (code == null) return null;
        return switch (code) {
            case "SEARCH_TIMEOUT" -> new ApiError(code, "도서 검색 시간이 초과되었습니다. 잠시 후 다시 시도해 주세요.");
            default -> new ApiError(code, "도서 검색 서비스에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        };
    }

    private Map<Long, List<Long>> comparisonLinks(List<Long> runIds) {
        if (runIds.isEmpty()) return Map.of();
        return comparisons.links(runIds).stream().collect(Collectors.groupingBy(ComparisonLink::searchRunId,
                Collectors.mapping(ComparisonLink::comparisonId, Collectors.toList())));
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "요청한 검색 자료를 찾을 수 없습니다.");
    }
}
