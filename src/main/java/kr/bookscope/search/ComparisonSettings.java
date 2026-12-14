package kr.bookscope.search;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("bookscope.comparison")
record ComparisonSettings(String url, String key, String model, String reasoningEffort) {
    static final String PROMPT_VERSION = "proposal-book-evidence-v2";
    static final String SCHEMA_VERSION = "book-comparison-v1";

    static int maxTokens(int books) {
        return 900 * books;
    }
}
