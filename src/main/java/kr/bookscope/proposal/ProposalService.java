package kr.bookscope.proposal;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProposalService {
    private final ProposalMapper proposals;

    public ProposalService(ProposalMapper proposals) {
        this.proposals = proposals;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ProposalPage list(long memberId, int page, int size) {
        return new ProposalPage(proposals.findPage(memberId, size, (long) page * size),
                page, size, proposals.countByMember(memberId));
    }

    public Proposal get(long memberId, long proposalId) {
        Proposal proposal = proposals.find(memberId, proposalId);
        if (proposal == null) {
            throw notFound();
        }
        return proposal;
    }

    @Transactional
    public Proposal create(long memberId, Map<String, String> fields) {
        var key = new ProposalMapper.GeneratedKey();
        proposals.insert(memberId, fields, timestamp(), key);
        return get(memberId, key.getId());
    }

    @Transactional
    public Proposal update(long memberId, long proposalId, Map<String, String> fields) {
        proposals.update(memberId, proposalId, fields, timestamp());
        return get(memberId, proposalId);
    }

    public void delete(long memberId, long proposalId) {
        if (proposals.delete(memberId, proposalId) == 0) {
            throw notFound();
        }
    }

    private static LocalDateTime timestamp() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "기획안을 찾을 수 없습니다.");
    }

    public record ProposalPage(List<Proposal> items, int page, int size, long totalElements) {}
}
