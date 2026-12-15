package com.bookinsight.catalog.embedding;

import com.bookinsight.catalog.persistence.CatalogEmbeddingMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Profile("catalog-embed")
class CatalogEmbedCommand implements ApplicationRunner {
    private record Candidate(long id, String text, String hash, String previousHash) {
        static Candidate from(CatalogEmbeddingMapper.BookText book) {
            String text = CatalogEmbedding.input(book);
            return new Candidate(book.id(), text, CatalogEmbedding.hash(text), book.contentHash());
        }
    }

    private final Environment env;
    private final CatalogEmbeddingMapper data;
    private final GmsEmbeddingClient client;
    private final CatalogEmbedding store;

    CatalogEmbedCommand(Environment env, CatalogEmbeddingMapper data, GmsEmbeddingClient client, CatalogEmbedding store) {
        this.env = env;
        this.data = data;
        this.client = client;
        this.store = store;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        int limit = env.getProperty("catalog.limit", Integer.class, 100);
        int batchSize = env.getProperty("catalog.embedding-batch-size", Integer.class, 16);
        if (limit < 1 || batchSize < 1 || batchSize > 64) {
            throw new IllegalArgumentException("Use a positive limit and an embedding batch size of 1–64");
        }
        List<Candidate> candidates = data.findBookTexts(GmsEmbeddingClient.MODEL).stream()
                .map(Candidate::from).filter(candidate -> !candidate.hash().equals(candidate.previousHash()))
                .limit(limit).toList();
        if (env.getProperty("catalog.dry-run", Boolean.class, false)) {
            System.out.printf("Catalog embeddings eligible within limit: %d%n", candidates.size());
            return;
        }
        String key = env.getProperty("GMS_API_KEY", "");
        if (!candidates.isEmpty() && key.isBlank()) {
            throw new IllegalArgumentException("Set GMS_API_KEY before generating embeddings");
        }
        int saved = 0;
        int calls = 0;
        long tokens = 0;
        boolean hasUsage = true;
        for (int offset = 0; offset < candidates.size(); offset += batchSize) {
            var batch = candidates.subList(offset, Math.min(offset + batchSize, candidates.size()));
            var reply = client.embed(key, batch.stream().map(Candidate::text).toList());
            calls++;
            long batchTokens = reply.usage().path("total_tokens").asLong(-1);
            hasUsage &= batchTokens >= 0;
            tokens += Math.max(0, batchTokens);
            for (int i = 0; i < batch.size(); i++) {
                var candidate = batch.get(i);
                if (store.save(candidate.id(), candidate.hash(), reply.vectors().get(i))) {
                    saved++;
                }
            }
        }
        System.out.printf("Catalog embedding: selected=%d, saved=%d, calls=%d, tokens=%s%n",
                candidates.size(), saved, calls, hasUsage ? Long.toString(tokens) : "unavailable");
    }
}
