package kr.bookscope.search;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("bookscope.search")
@Validated
record SearchSettings(Mode mode, String catalogFile, String catalogCapturedAt, boolean indexOnStartup,
        String embeddingUrl, String embeddingKey, String chromaUrl, String chromaToken,
        @DecimalMin("0.0") @DecimalMax("1.0") BigDecimal localMaxDistance,
        @DecimalMin("0.0") @DecimalMax("1.0") BigDecimal semanticMaxDistance) {
    static final int TOP_K = 8;
    static final String PREPROCESS_VERSION = "title-description-toc-v1";
    static final String METRIC = "cosine";

    enum Mode { LOCAL, CHROMA }

    boolean semantic() {
        return mode == Mode.CHROMA;
    }

    String model() {
        return semantic() ? "text-embedding-3-small" : "character-bigram";
    }

    int dimensions() {
        return semantic() ? 1536 : 0;
    }

    String collection() {
        return semantic() ? "bookscope-small-1536-v1" : "local-character-bigram-v1";
    }

    double maxDistance() {
        return (semantic() ? semanticMaxDistance : localMaxDistance).doubleValue();
    }
}
