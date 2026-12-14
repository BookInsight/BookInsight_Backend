package kr.bookscope.proposal;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import kr.bookscope.auth.MemberService;
import kr.bookscope.proposal.ProposalService.ProposalPage;
import kr.bookscope.web.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/proposals")
public class ProposalController {
    private static final Map<String, Integer> BYTE_LIMITS = Map.of(
            "topicSummary", 65_535, "targetReaders", 65_535, "intent", 65_535,
            "outline", 16_777_215, "sampleText", 16_777_215);
    private static final Map<String, Integer> CHARACTER_LIMITS = Map.of("workingTitle", 255, "genre", 100);

    private final ProposalService proposals;
    private final MemberService members;

    public ProposalController(ProposalService proposals, MemberService members) {
        this.proposals = proposals;
        this.members = members;
    }

    @GetMapping
    ProposalPage list(Authentication member, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw badRequest("페이지는 0 이상, 페이지 크기는 1~100이어야 합니다.");
        }
        return proposals.list(memberId(member), page, size);
    }

    @PostMapping
    ResponseEntity<Proposal> create(Authentication member, @RequestBody JsonNode body) {
        var proposal = proposals.create(memberId(member), readFields(body, true));
        return ResponseEntity.created(URI.create("/api/proposals/" + proposal.proposalId())).body(proposal);
    }

    @GetMapping("/{proposalId}")
    Proposal get(Authentication member, @PathVariable long proposalId) {
        return proposals.get(memberId(member), proposalId);
    }

    @PatchMapping("/{proposalId}")
    Proposal update(Authentication member, @PathVariable long proposalId, @RequestBody JsonNode body) {
        return proposals.update(memberId(member), proposalId, readFields(body, false));
    }

    @DeleteMapping("/{proposalId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Authentication member, @PathVariable long proposalId) {
        proposals.delete(memberId(member), proposalId);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> proposalError(ResponseStatusException failure) {
        var status = failure.getStatusCode();
        String code = status == HttpStatus.NOT_FOUND ? "NOT_FOUND" : "VALIDATION_ERROR";
        return ResponseEntity.status(status).body(new ApiError(code, failure.getReason()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiError invalidParameter() {
        return new ApiError("VALIDATION_ERROR", "요청의 번호 형식을 확인해 주세요.");
    }

    private long memberId(Authentication member) {
        return members.publicMember(member.getName()).memberId();
    }

    private static Map<String, String> readFields(JsonNode body, boolean creating) {
        if (!body.isObject() || body.isEmpty()) {
            throw badRequest("저장할 기획안 항목을 입력해 주세요.");
        }

        Map<String, String> fields = new HashMap<>();
        body.fields().forEachRemaining(field -> {
            String name = field.getKey();
            JsonNode value = field.getValue();
            Integer characters = CHARACTER_LIMITS.get(name);
            Integer bytes = BYTE_LIMITS.get(name);
            if (characters == null && bytes == null) {
                throw badRequest("정의되지 않은 기획안 항목입니다.");
            }
            if (!value.isNull() && !value.isTextual()) {
                throw badRequest("기획안 항목은 문자열로 입력해 주세요.");
            }
            String content = value.textValue();
            if (content != null && exceedsLimit(content, characters, bytes)) {
                throw badRequest("기획안 항목이 저장 가능한 길이를 초과했습니다.");
            }
            fields.put(name, content);
        });

        if (creating || fields.containsKey("topicSummary")) {
            String summary = fields.get("topicSummary");
            if (summary == null || summary.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))) {
                throw badRequest("주제·내용 요약을 입력해 주세요.");
            }
        }
        return fields;
    }

    private static boolean exceedsLimit(String content, Integer characters, Integer bytes) {
        if (characters != null) {
            return content.codePointCount(0, content.length()) > characters;
        }
        return content.getBytes(StandardCharsets.UTF_8).length > bytes;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
