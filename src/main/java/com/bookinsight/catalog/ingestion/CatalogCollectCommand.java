package com.bookinsight.catalog.ingestion;

import com.bookinsight.catalog.model.CatalogSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Year;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

@Component
@Profile("catalog-collect")
class CatalogCollectCommand implements ApplicationRunner {
    private static final String DEFAULT_QUERIES = "생성형 AI,챗GPT,ChatGPT,프롬프트,업무 자동화,파이썬,Python,"
            + "SQL,데이터 분석,데이터베이스,머신러닝,딥러닝,자바,Java,스프링,자바스크립트,리액트,도커,쿠버네티스,알고리즘";

    private final Environment env;
    private final ObjectMapper json;
    private final NationalLibraryCatalogCollector collector;

    CatalogCollectCommand(Environment env, ObjectMapper json, NationalLibraryCatalogCollector collector) {
        this.env = env;
        this.json = json;
        this.collector = collector;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        String key = env.getProperty("NLK_API_KEY", "");
        if (key.isBlank()) {
            throw new IllegalArgumentException("Set NLK_API_KEY before collecting the catalog");
        }
        int thisYear = Year.now(ZoneId.of("Asia/Seoul")).getValue();
        int toYear = env.getProperty("catalog.to-year", Integer.class, thisYear);
        int fromYear = env.getProperty("catalog.from-year", Integer.class, toYear - 4);
        int maxPages = env.getProperty("catalog.max-pages", Integer.class, 4);
        List<String> queries = Arrays.stream(env.getProperty("catalog.queries", DEFAULT_QUERIES).split(","))
                .map(String::strip).filter(query -> !query.isEmpty()).distinct().toList();
        if (queries.isEmpty() || fromYear < 1000 || fromYear > toYear || toYear > thisYear
                || maxPages < 1 || maxPages > 10) {
            throw new IllegalArgumentException("Provide queries, a valid year range and 1–10 pages per query");
        }
        Path path = Path.of(env.getProperty("catalog.file", "catalog-data/nlk.json")).toAbsolutePath();
        CatalogSnapshot snapshot = collector.collect(key, queries, fromYear, toYear, maxPages);
        Files.createDirectories(path.getParent());
        Path staging = Files.createTempFile(path.getParent(), "nlk-", ".json");
        try {
            json.writerWithDefaultPrettyPrinter().writeValue(staging.toFile(), snapshot);
            Files.move(staging, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging);
        }
        System.out.printf("NLK catalog: %d unique books (%d–%d), exclusions=%s, file=%s%n",
                snapshot.books().size(), fromYear, toYear, snapshot.rejected(), path);
    }
}
