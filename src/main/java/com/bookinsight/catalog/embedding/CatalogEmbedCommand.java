package com.bookinsight.catalog.embedding;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("catalog-embed")
class CatalogEmbedCommand implements ApplicationRunner {
    private final Environment env;
    private final CatalogEmbeddingBatch embeddings;

    CatalogEmbedCommand(Environment env, CatalogEmbeddingBatch embeddings) {
        this.env = env;
        this.embeddings = embeddings;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        int limit = env.getProperty("catalog.limit", Integer.class, 100);
        int batchSize = env.getProperty("catalog.embedding-batch-size", Integer.class, 16);
        boolean dryRun = env.getProperty("catalog.dry-run", Boolean.class, false);
        var result = embeddings.run(env.getProperty("GMS_API_KEY", ""), limit, batchSize, dryRun, () -> true);
        if (dryRun) {
            System.out.printf("Catalog embeddings eligible within limit: %d%n", result.selected());
            return;
        }
        System.out.printf("Catalog embedding: selected=%d, saved=%d, calls=%d, tokens=%s%n",
                result.selected(), result.saved(), result.calls(), result.tokens());
    }
}
