package com.bookinsight.analyses.recommendation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
@Profile("recommendation-worker")
class RecommendationJobStore {
    private static final int MAX_ATTEMPTS = 2;
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    private static final Failure FAILURE = new Failure("recommendation_failed", "유사 도서 탐색을 완료하지 못했습니다. 다시 요청해주세요.");

    record Claim(String id, String inputPayload, int attempt) {
    }

    record Failure(String code, String message) {
    }

    private final RecommendationMapper mapper;
    private final ObjectMapper json;

    RecommendationJobStore(RecommendationMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = JsonProcessingException.class)
    public Claim claimNext() throws JsonProcessingException {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var job = mapper.lockNext(now);
        if (job == null) {
            return null;
        }
        if (job.attemptCount() >= MAX_ATTEMPTS) {
            mapper.failAbandoned(job.id(), now, json.writeValueAsString(FAILURE));
            return null;
        }
        mapper.start(job.id(), now, now.plus(LEASE));
        return new Claim(job.id(), job.inputPayload(), job.attemptCount() + 1);
    }

    boolean renew(Claim claim) {
        return renew(claim, LEASE);
    }

    private boolean renew(Claim claim, Duration duration) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return mapper.renew(claim.id(), claim.attempt(), now, now.plus(duration)) == 1;
    }

    @Transactional(rollbackFor = JsonProcessingException.class)
    public void complete(Claim claim, RecommendationSearch search, List<RecommendationMapper.Match> matches)
            throws JsonProcessingException {
        String status = matches.isEmpty() ? "no_candidates" : "awaiting_selection";
        int updated = mapper.finish(claim.id(), claim.attempt(), LocalDateTime.now(ZoneOffset.UTC), status,
                json.writeValueAsString(search), null);
        if (updated == 1 && !matches.isEmpty()) {
            mapper.insertMatches(claim.id(), matches);
        }
    }

    void retry(Claim claim) throws JsonProcessingException {
        if (claim.attempt() < MAX_ATTEMPTS) {
            renew(claim, RETRY_DELAY);
        } else {
            fail(claim, FAILURE);
        }
    }

    void fail(Claim claim, Failure failure) throws JsonProcessingException {
        mapper.finish(claim.id(), claim.attempt(), LocalDateTime.now(ZoneOffset.UTC), "failed", null,
                json.writeValueAsString(failure));
    }
}
