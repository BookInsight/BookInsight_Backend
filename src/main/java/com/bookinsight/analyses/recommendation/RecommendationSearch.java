package com.bookinsight.analyses.recommendation;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record RecommendationSearch(String model, String metric, double minimumSimilarity, int maxCandidates,
                            int searchedBooks, Integer publicationYearFrom, Integer publicationYearTo,
                            boolean strongKeywordMatchesAllowed) {
}
