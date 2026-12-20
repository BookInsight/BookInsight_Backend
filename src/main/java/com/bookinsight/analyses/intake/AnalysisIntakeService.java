package com.bookinsight.analyses.intake;

import com.bookinsight.analyses.recommendation.RecommendationSearch;
import com.bookinsight.support.Sha256;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AnalysisIntakeService {
    private static final Pattern BEARER = Pattern.compile("(?i:Bearer) ([A-Za-z0-9_-]{43})");
    private final SecureRandom random = new SecureRandom();
    private final AnalysisJobMapper jobs;
    private final MarketReportMapper market;
    private final ObjectMapper json;
    private final Duration ttl;
    private final int maxPendingJobs;

    record Receipt(UUID id, String token, Instant expiresAt) {
    }

    record StatusView(String id, String status, Instant expiresAt, RecommendationSearch search,
                      List<AnalysisJobMapper.CandidateRow> candidates, List<String> selectedIsbns,
                      MarketReport marketReport, JsonNode error) {
    }

    record Selection(String status, SelectionIssue issue) {
    }

    enum SelectionIssue { NOT_FOUND, NOT_READY, INVALID_BOOKS, SELECTION_CHANGED }

    private record Authorized(String id, AnalysisJobMapper.Status job) {
    }

    AnalysisIntakeService(AnalysisJobMapper jobs, MarketReportMapper market, ObjectMapper json,
                          @Value("${bookscope.analyses.ttl}") Duration ttl,
                          @Value("${bookscope.analyses.max-pending-jobs}") int maxPendingJobs) {
        if (ttl.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("Analysis retention must be at least one second");
        }
        if (maxPendingJobs < 1) {
            throw new IllegalArgumentException("The analysis queue limit must be positive");
        }
        this.jobs = jobs;
        this.market = market;
        this.json = json;
        this.ttl = ttl;
        this.maxPendingJobs = maxPendingJobs;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = JsonProcessingException.class)
    public Receipt accept(Map<String, Object> payload) throws JsonProcessingException {
        jobs.lockQueueAdmission();
        LocalDateTime now = utcNow();
        if (jobs.countPending(now) >= maxPendingJobs) {
            return null;
        }
        byte[] entropy = new byte[32];
        random.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        UUID id = UUID.randomUUID();
        LocalDateTime expiry = now.plus(ttl).truncatedTo(ChronoUnit.MICROS);
        jobs.insertQueued(id.toString(), digest(token), json.writeValueAsString(payload), now, expiry);
        return new Receipt(id, token, expiry.toInstant(ZoneOffset.UTC));
    }

    @Transactional(readOnly = true)
    public StatusView find(String id, String authorization) throws JsonProcessingException {
        Authorized access = authorize(id, authorization, false);
        if (access == null) {
            return null;
        }
        var job = access.job();
        RecommendationSearch search = job.searchJson() == null ? null
                : json.readValue(job.searchJson(), RecommendationSearch.class);
        List<AnalysisJobMapper.CandidateRow> candidates = search == null ? List.of() : jobs.findCandidates(access.id());
        MarketReport report = job.marketReportJson() == null ? null : json.readValue(job.marketReportJson(), MarketReport.class);
        List<String> selected = report == null ? market.selectedIsbns(access.id()) : report.selectedIsbns();
        JsonNode error = job.errorJson() == null ? null : json.readTree(job.errorJson());
        return new StatusView(access.id(), job.status(), job.expiresAt().toInstant(ZoneOffset.UTC), search, candidates,
                selected, report, error);
    }

    @Transactional(readOnly = true)
    public Long findCandidateBookId(String id, String authorization, String isbn) {
        var access = authorize(id, authorization, false);
        return access == null ? null : jobs.findCandidateBookId(access.id(), isbn);
    }

    @Transactional
    public Selection select(String id, String authorization, List<String> isbns) {
        Authorized access = authorize(id, authorization, true);
        if (access == null) {
            return new Selection(null, SelectionIssue.NOT_FOUND);
        }
        Set<String> requested = Set.copyOf(isbns);
        String status = access.job().status();
        if (!"awaiting_selection".equals(status)) {
            List<String> selected = market.selectedIsbns(access.id());
            if (selected.isEmpty()) {
                return new Selection(null, SelectionIssue.NOT_READY);
            }
            return requested.equals(new HashSet<>(selected)) ? new Selection(status, null)
                    : new Selection(null, SelectionIssue.SELECTION_CHANGED);
        }
        Set<String> candidates = new HashSet<>(jobs.findCandidates(access.id()).stream()
                .map(AnalysisJobMapper.CandidateRow::isbn13).toList());
        if (!candidates.containsAll(requested)) {
            return new Selection(null, SelectionIssue.INVALID_BOOKS);
        }
        market.selectBooks(access.id(), isbns);
        if (market.queueReport(access.id()) != 1) {
            throw new IllegalStateException("The locked analysis could not be queued");
        }
        return new Selection("analysis_queued", null);
    }

    private Authorized authorize(String id, String authorization, boolean lock) {
        String token = readBearerToken(authorization);
        String jobId = canonicalJobId(id);
        if (token == null || jobId == null) {
            return null;
        }
        var job = jobs.findActive(jobId, utcNow(), lock);
        if (job == null || !MessageDigest.isEqual(job.tokenDigest(), digest(token))) {
            return null;
        }
        return new Authorized(jobId, job);
    }

    private static String readBearerToken(String authorization) {
        if (authorization == null) {
            return null;
        }
        var bearer = BEARER.matcher(authorization);
        return bearer.matches() ? bearer.group(1) : null;
    }

    private static String canonicalJobId(String id) {
        try {
            String canonical = UUID.fromString(id).toString();
            return canonical.equalsIgnoreCase(id) ? canonical : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Scheduled(fixedDelayString = "${bookscope.analyses.cleanup-interval}")
    void removeExpiredJobs() {
        jobs.deleteExpired(utcNow());
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }

    private static byte[] digest(String token) {
        return Sha256.digest(token.getBytes(StandardCharsets.US_ASCII));
    }
}
