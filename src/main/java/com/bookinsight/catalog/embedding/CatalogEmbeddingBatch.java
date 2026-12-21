package com.bookinsight.catalog.embedding;

import com.bookinsight.catalog.persistence.CatalogEmbeddingMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.function.BooleanSupplier;

@Service
public class CatalogEmbeddingBatch {
    public record Result(int selected, int saved, int calls, String tokens) {
    }

    private record Candidate(long id, String text, String hash, String previousHash) {
        static Candidate from(CatalogEmbeddingMapper.BookText book) {
            String text = CatalogEmbedding.input(book);
            return new Candidate(book.id(), text, CatalogEmbedding.hash(text), book.contentHash());
        }
    }

    private final CatalogEmbeddingMapper data;
    private final GmsEmbeddingClient client;
    private final CatalogEmbedding store;

    CatalogEmbeddingBatch(CatalogEmbeddingMapper data, GmsEmbeddingClient client, CatalogEmbedding store) {
        this.data = data;
        this.client = client;
        this.store = store;
    }

    public Result run(String key, int limit, int batchSize, boolean dryRun, BooleanSupplier keepLease)
            throws IOException, InterruptedException {
        if (limit < 1 || batchSize < 1 || batchSize > 64) {
            throw new IllegalArgumentException("Use a positive limit and an embedding batch size of 1 to 64");
        }
        var candidates = data.findBookTexts(GmsEmbeddingClient.MODEL).stream()
                .map(Candidate::from).filter(candidate -> !candidate.hash().equals(candidate.previousHash()))
                .limit(limit).toList();
        if (dryRun || candidates.isEmpty()) {
            return new Result(candidates.size(), 0, 0, "0");
        }
        if (key.isBlank()) {
            throw new IllegalArgumentException("Set GMS_API_KEY before generating embeddings");
        }
        int saved = 0;
        int calls = 0;
        long tokens = 0;
        boolean hasUsage = true;
        for (int offset = 0; offset < candidates.size() && keepLease.getAsBoolean(); offset += batchSize) {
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
        return new Result(candidates.size(), saved, calls, hasUsage ? Long.toString(tokens) : "unavailable");
    }
}
