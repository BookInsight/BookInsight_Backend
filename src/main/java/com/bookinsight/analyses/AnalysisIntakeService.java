package com.bookinsight.analyses;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AnalysisIntakeService {
    private static final Pattern BEARER = Pattern.compile("(?i:Bearer) ([A-Za-z0-9_-]{43})");
    private final SecureRandom random = new SecureRandom();
    private final AnalysisJobMapper jobs;
    private final RecommendationMapper recommendations;
    private final ObjectMapper json;
    private final Duration ttl;

    record Receipt(UUID id, String token, Instant expiresAt) {
    }

    record StatusView(String id, String status, Instant expiresAt, RecommendationSearch search,
                      List<RecommendationMapper.CandidateRow> candidates, JsonNode error) {
    }

    AnalysisIntakeService(AnalysisJobMapper jobs, RecommendationMapper recommendations, ObjectMapper json,
                          @Value("${bookscope.analyses.ttl}") Duration ttl) {
        if (ttl.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("Analysis retention must be at least one second");
        }
        this.jobs = jobs;
        this.recommendations = recommendations;
        this.json = json;
        this.ttl = ttl;
    }

    Receipt accept(Map<String, Object> payload) throws JsonProcessingException {
        byte[] entropy = new byte[32];
        random.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        UUID id = UUID.randomUUID();
        LocalDateTime now = utcNow();
        LocalDateTime expiry = now.plus(ttl).truncatedTo(ChronoUnit.MICROS);
        jobs.insertQueued(id.toString(), digest(token), json.writeValueAsString(payload), now, expiry);
        return new Receipt(id, token, expiry.toInstant(ZoneOffset.UTC));
    }

    @Transactional(readOnly = true)
    public StatusView find(String id, String authorization) throws JsonProcessingException {
        if (authorization == null) {
            return null;
        }
        var bearer = BEARER.matcher(authorization);
        if (!bearer.matches()) {
            return null;
        }
        UUID jobId;
        try {
            jobId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!jobId.toString().equalsIgnoreCase(id)) {
            return null;
        }
        var job = jobs.findActive(jobId.toString(), utcNow());
        if (job == null || !MessageDigest.isEqual(job.tokenDigest(), digest(bearer.group(1)))) {
            return null;
        }
        RecommendationSearch search = job.searchJson() == null ? null : json.readValue(job.searchJson(), RecommendationSearch.class);
        List<RecommendationMapper.CandidateRow> candidates = search == null ? List.of() : recommendations.findCandidates(jobId.toString());
        JsonNode error = job.errorJson() == null ? null : json.readTree(job.errorJson());
        return new StatusView(jobId.toString(), job.status(), job.expiresAt().toInstant(ZoneOffset.UTC), search, candidates, error);
    }

    @Scheduled(fixedDelayString = "${bookscope.analyses.cleanup-interval}")
    void removeExpiredJobs() {
        jobs.deleteExpired(utcNow());
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
