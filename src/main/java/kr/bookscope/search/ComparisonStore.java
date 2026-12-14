package kr.bookscope.search;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import kr.bookscope.search.ComparisonData.Comparison;
import kr.bookscope.search.ComparisonData.Context;
import kr.bookscope.search.ComparisonData.Report;
import kr.bookscope.search.SearchData.GeneratedKey;
import kr.bookscope.search.SearchData.SearchRun;
import kr.bookscope.search.SearchData.InputSnapshot;
import kr.bookscope.web.ApiError;

@Service
class ComparisonStore {
    private final ComparisonMapper comparisons;
    private final SearchJson json;
    private final ComparisonSettings settings;

    ComparisonStore(ComparisonMapper comparisons, SearchJson json, ComparisonSettings settings) {
        this.comparisons = comparisons;
        this.json = json;
        this.settings = settings;
    }

    @Transactional
    public Comparison save(long memberId, SearchRun run, Context context, LocalDateTime started, Report report, ApiError error) {
        var key = new GeneratedKey();
        String config = json.write(Map.of("maxOutputTokens", ComparisonSettings.maxTokens(context.books().size()),
                "responseFormat", "json_object", "reasoningEffort", settings.reasoningEffort(),
                "proposalContext", context.proposal()));
        int inserted = comparisons.insertRun(memberId, run.searchRunId(), json.write(run.inputSnapshot()),
                settings.model(), ComparisonSettings.PROMPT_VERSION, config, ComparisonSettings.SCHEMA_VERSION,
                report == null ? null : json.write(report), error == null ? "SUCCEEDED" : "FAILED",
                error == null ? null : error.code(), started, LocalDateTime.now(ZoneOffset.UTC), key);
        if (inserted == 0) throw notFound();
        int order = 1;
        for (var book : context.books()) {
            comparisons.insertSource(key.getId(), book.searchResultId(), order++, json.write(book));
        }
        return get(memberId, key.getId());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Comparison get(long memberId, long comparisonId) {
        var row = comparisons.find(memberId, comparisonId);
        if (row == null) throw notFound();
        return new Comparison(comparisonId, row.searchRunId(), json.read(row.inputSnapshotJson(), InputSnapshot.class),
                comparisons.selectedResultIds(comparisonId), row.status(), row.model(), row.executedAt().toInstant(ZoneOffset.UTC),
                row.reportJson() == null ? null : json.read(row.reportJson(), Report.class), error(row.errorCode()));
    }

    static ApiError error(String code) {
        if (code == null) return null;
        return switch (code) {
            case "COMPARISON_TIMEOUT" -> new ApiError(code, "도서 비교 시간이 초과되었습니다.");
            case "COMPARISON_INVALID_REPORT" -> new ApiError(code, "모델이 반환한 비교 결과의 근거를 확인할 수 없습니다.");
            default -> new ApiError(code, "도서 비교 서비스에 연결할 수 없습니다.");
        };
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "요청한 비교 자료를 찾을 수 없습니다.");
    }
}
