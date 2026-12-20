package com.bookinsight.catalog.enrichment;

import com.bookinsight.catalog.persistence.CatalogMetadataMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
public class ReportCatalogRefresh {
    public enum Outcome { REFRESHED, RECENT, NO_DATA, NO_KEY, FAILED }

    private final NaruClient naru;
    private final KakaoBookClient kakao;
    private final IsbnBibliographyClient bibliography;
    private final CatalogMetadataMapper data;
    private final CatalogEnrichment store;
    private final String naruKey;
    private final String kakaoKey;
    private final String isbnKey;

    ReportCatalogRefresh(NaruClient naru, KakaoBookClient kakao, IsbnBibliographyClient bibliography,
                         CatalogMetadataMapper data, CatalogEnrichment store,
                         @Value("${DATA4LIBRARY_API_KEY:}") String naruKey,
                         @Value("${KAKAO_REST_API_KEY:}") String kakaoKey,
                         @Value("${NLK_ISBN_API_KEY:}") String isbnKey, @Value("${NLK_API_KEY:}") String nlkKey) {
        this.naru = naru;
        this.kakao = kakao;
        this.bibliography = bibliography;
        this.data = data;
        this.store = store;
        this.naruKey = naruKey;
        this.kakaoKey = kakaoKey;
        this.isbnKey = isbnKey.isBlank() ? nlkKey : isbnKey;
    }

    public boolean loansConfigured() {
        return !naruKey.isBlank();
    }

    public boolean tocConfigured() {
        return !isbnKey.isBlank();
    }

    public Outcome refreshLoans(long id, String isbn) throws InterruptedException {
        if (!loansConfigured()) {
            return Outcome.NO_KEY;
        }
        if (recent(id, NaruClient.SOURCE)) {
            return Outcome.RECENT;
        }
        try {
            var observation = naru.fetch(naruKey, isbn);
            store.save(observation);
            return observation.loans().isEmpty() ? Outcome.NO_DATA : Outcome.REFRESHED;
        } catch (IOException e) {
            return Outcome.FAILED;
        }
    }

    public Outcome refreshToc(long id, String isbn) throws InterruptedException {
        if (!tocConfigured()) {
            return Outcome.NO_KEY;
        }
        if (recent(id, IsbnBibliographyClient.SOURCE)) {
            return Outcome.RECENT;
        }
        try {
            var observation = bibliography.fetch(isbnKey, isbn);
            store.save(observation);
            return observation.tableOfContents() == null ? Outcome.NO_DATA : Outcome.REFRESHED;
        } catch (IOException e) {
            return Outcome.FAILED;
        }
    }

    public Outcome refreshPrice(long id, String isbn) throws InterruptedException {
        if (kakaoKey.isBlank()) {
            return Outcome.NO_KEY;
        }
        if (recent(id, KakaoBookClient.SOURCE)) {
            return Outcome.RECENT;
        }
        try {
            var observation = kakao.fetch(kakaoKey, isbn);
            store.save(observation);
            return observation.description() == null && observation.price() == null ? Outcome.NO_DATA : Outcome.REFRESHED;
        } catch (IOException e) {
            return Outcome.FAILED;
        }
    }

    public String kakaoDetailUrl(long id, String isbn) throws IOException, InterruptedException {
        var cached = data.kakaoDetail(id);
        if (cached != null && cached.collectedAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusDays(1))) {
            return KakaoBookClient.detailUrl(cached.url());
        }
        if (kakaoKey.isBlank()) {
            throw new IOException("Kakao book search is not configured");
        }
        var observation = kakao.fetch(kakaoKey, isbn);
        store.save(observation);
        return observation.detailUrl();
    }

    private boolean recent(long id, String source) {
        var latest = data.latestSource(id, source);
        return latest != null && latest.isAfter(LocalDateTime.now(ZoneOffset.UTC).minusDays(1));
    }
}
