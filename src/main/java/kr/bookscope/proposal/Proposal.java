package kr.bookscope.proposal;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;

public record Proposal(
        long proposalId,
        String topicSummary,
        String workingTitle,
        String genre,
        String targetReaders,
        String intent,
        String outline,
        String sampleText,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'") LocalDateTime createdAt,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'") LocalDateTime updatedAt) {}
