package kr.bookscope.search;

import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import kr.bookscope.auth.MemberService;
import kr.bookscope.proposal.ProposalService;
import kr.bookscope.search.ChromaSearch.RetrievalFailure;
import kr.bookscope.search.SearchData.Evidence;
import kr.bookscope.search.SearchData.Hit;
import kr.bookscope.search.SearchData.InputSnapshot;
import kr.bookscope.search.SearchData.RunPage;
import kr.bookscope.search.SearchData.SearchRun;
import kr.bookscope.web.ApiError;

@RestController
class SearchController {
    private final MemberService members;
    private final ProposalService proposals;
    private final Retrieval retrieval;
    private final SearchStore search;

    SearchController(MemberService members, ProposalService proposals, Retrieval retrieval, SearchStore search) {
        this.members = members;
        this.proposals = proposals;
        this.retrieval = retrieval;
        this.search = search;
    }

    @GetMapping("/api/proposals/{proposalId}/search-runs")
    RunPage history(Authentication member, @PathVariable long proposalId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "페이지는 0 이상, 페이지 크기는 1~100이어야 합니다.");
        }
        return search.history(memberId(member), proposalId, page, size);
    }

    @PostMapping("/api/proposals/{proposalId}/search-runs")
    ResponseEntity<?> create(Authentication member, @PathVariable long proposalId) {
        long memberId = memberId(member);
        var input = InputSnapshot.from(proposals.get(memberId, proposalId));
        LocalDateTime started = LocalDateTime.now(ZoneOffset.UTC);
        String query = Retrieval.queryText(input);
        List<Hit> matches;
        try {
            matches = retrieval.search(query);
        } catch (RetrievalFailure failure) {
            String code = failure.timeout() ? "SEARCH_TIMEOUT" : "SEARCH_UNAVAILABLE";
            ApiError error = SearchStore.runError(code);
            var run = search.save(memberId, proposalId, input, query, started, List.of(), error);
            return ResponseEntity.status(failure.timeout() ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("code", code, "message", error.message(), "runId", run.searchRunId()));
        }
        var run = search.save(memberId, proposalId, input, query, started, matches, null);
        return ResponseEntity.created(URI.create("/api/search-runs/" + run.searchRunId())).body(run);
    }

    @GetMapping("/api/search-runs/{runId}")
    SearchRun run(Authentication member, @PathVariable long runId) {
        return search.get(memberId(member), runId);
    }

    @GetMapping("/api/search-runs/{runId}/results/{resultId}")
    Evidence evidence(Authentication member, @PathVariable long runId, @PathVariable long resultId) {
        return search.evidence(memberId(member), runId, resultId);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> searchError(ResponseStatusException failure) {
        var status = failure.getStatusCode();
        String code = status == HttpStatus.NOT_FOUND ? "NOT_FOUND" : "VALIDATION_ERROR";
        return ResponseEntity.status(status).body(new ApiError(code, failure.getReason()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> invalidParameter() {
        return ResponseEntity.badRequest().body(new ApiError("VALIDATION_ERROR", "요청의 번호 형식을 확인해 주세요."));
    }

    private long memberId(Authentication member) {
        return members.publicMember(member.getName()).memberId();
    }
}
