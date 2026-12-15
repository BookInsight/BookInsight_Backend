package com.bookinsight.catalog.ingestion;

import com.bookinsight.catalog.model.CatalogSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

@Component
@Profile("catalog-import")
class CatalogImportCommand implements ApplicationRunner {
    private final Environment env;
    private final ObjectMapper json;
    private final CatalogImportService importer;

    CatalogImportCommand(Environment env, ObjectMapper json, CatalogImportService importer) {
        this.env = env;
        this.json = json;
        this.importer = importer;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Path path = Path.of(env.getProperty("catalog.file", "catalog-data/nlk.json"));
        CatalogSnapshot snapshot = json.readValue(path.toFile(), CatalogSnapshot.class);
        long total = importer.importCatalog(snapshot);
        System.out.printf("Catalog import: %d snapshot books, %d total books%n", snapshot.books().size(), total);
    }
}
