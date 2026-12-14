package kr.bookscope.search;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SearchSettings.class)
class CatalogStartup {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogStartup.class);

    @Bean
    ApplicationRunner prepareCatalog(SearchSettings settings, CatalogImport catalogImport, CatalogMapper catalog,
            ChromaSearch chroma) {
        return args -> {
            if (!settings.catalogFile().isBlank()) {
                Instant fallback = settings.catalogCapturedAt().isBlank() ? null : Instant.parse(settings.catalogCapturedAt());
                int books = catalogImport.load(settings.catalogFile(), fallback);
                LOG.info("도서 자료 {}권 확인", books);
            }
            if (!settings.semantic() || !settings.indexOnStartup()) return;

            var pending = catalog.documents(settings.collection(), "PENDING");
            if (pending.isEmpty()) return;
            String collectionId = chroma.createCollection();
            for (int offset = 0; offset < pending.size(); offset += 32) {
                var batch = pending.subList(offset, Math.min(offset + 32, pending.size()));
                chroma.upsert(collectionId, batch);
                LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                batch.forEach(document -> catalog.markIndexed(document.documentId(), now));
            }
            LOG.info("Chroma 도서 검색 문서 {}건 색인", pending.size());
        };
    }
}
