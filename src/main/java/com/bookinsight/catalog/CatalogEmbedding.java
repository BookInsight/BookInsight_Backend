package com.bookinsight.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;

@Service
@Profile("catalog-embed")
class CatalogEmbedding {
    private final CatalogDataMapper data;

    CatalogEmbedding(CatalogDataMapper data) {
        this.data = data;
    }

    static String input(CatalogDataMapper.BookText book) {
        String text = "제목: " + book.title() + "\n분류: " + (book.subject() == null ? "" : book.subject());
        if (book.description() == null || book.description().isBlank()) {
            return text;
        }
        String description = book.description().strip();
        int end = description.offsetByCodePoints(0, Math.min(1500, description.codePointCount(0, description.length())));
        return text + "\n책소개: " + description.substring(0, end);
    }

    static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    @Transactional
    public boolean save(long id, String hash, JsonNode vector) {
        var current = data.lockBookText(id);
        if (current == null || !hash(input(current)).equals(hash)) {
            return false;
        }
        data.saveEmbedding(id, GmsEmbeddingClient.MODEL, hash, vector.toString(), LocalDateTime.now(ZoneOffset.UTC));
        return true;
    }
}
