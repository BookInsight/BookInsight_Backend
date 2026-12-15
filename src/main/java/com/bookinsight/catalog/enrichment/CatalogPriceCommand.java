package com.bookinsight.catalog.enrichment;

import com.bookinsight.catalog.model.Isbn;
import com.bookinsight.catalog.persistence.CatalogMetadataMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

@Component
@Profile("catalog-price-import")
class CatalogPriceCommand implements ApplicationRunner {
    record Price(String isbn13, String source, URI sourceUrl, String priceType, String currency,
                 BigDecimal amount, Instant observedAt) {
    }

    private final Environment env;
    private final CatalogMetadataMapper data;
    private final ObjectMapper json;

    CatalogPriceCommand(Environment env, CatalogMetadataMapper data, ObjectMapper json) {
        this.env = env;
        this.data = data;
        this.json = json;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) throws Exception {
        var path = Path.of(env.getProperty("catalog.file", "catalog-data/list-prices.json"));
        List<Price> prices = json.readValue(path.toFile(), new TypeReference<>() { });
        if (prices == null || prices.isEmpty()) {
            throw new IllegalArgumentException("Provide verified list prices in a nonempty JSON array");
        }
        var keys = new HashSet<List<Object>>();
        Instant now = Instant.now();
        for (Price price : prices) {
            if (price == null || !Isbn.isValid(price.isbn13()) || price.source() == null
                    || !price.source().matches("[A-Z][A-Z0-9_]{1,31}") || !validSource(price.sourceUrl())
                    || !"LIST".equals(price.priceType()) || !"KRW".equals(price.currency())
                    || price.amount() == null || price.amount().signum() <= 0 || price.amount().scale() > 2
                    || price.amount().compareTo(new BigDecimal("9999999999.99")) > 0
                    || price.observedAt() == null || price.observedAt().isAfter(now)
                    || !keys.add(List.of(price.isbn13(), price.source(), price.observedAt().truncatedTo(ChronoUnit.MICROS)))) {
                throw new IllegalArgumentException("Invalid or duplicate verified KRW list price for "
                        + (price == null ? "null" : price.isbn13()));
            }
        }
        for (Price price : prices.stream().sorted(Comparator.comparing(Price::isbn13)).toList()) {
            Long id = data.lockBook(price.isbn13());
            if (id == null) {
                throw new IllegalArgumentException("Price ISBN is missing from the catalog: " + price.isbn13());
            }
            data.savePrice(id, price.source(), price.sourceUrl().toASCIIString(), price.amount(),
                    LocalDateTime.ofInstant(price.observedAt(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS));
        }
        System.out.printf("Catalog list prices: %d observations%n", prices.size());
    }

    private boolean validSource(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.toASCIIString().length() <= 2048;
    }
}
