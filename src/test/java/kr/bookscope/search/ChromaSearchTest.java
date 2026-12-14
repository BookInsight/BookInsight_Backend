package kr.bookscope.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import kr.bookscope.search.SearchData.Document;

class ChromaSearchTest {
    private static final String COLLECTION = "/api/v2/tenants/default_tenant/databases/default_database/collections";
    private static final String ID = "f1ed0000-0000-4000-8000-000000000001";
    private static final String COLLECTION_RESPONSE = """
            {"id":"%s","configuration_json":{"hnsw":{"space":"cosine"}},"dimension":1536}
            """.formatted(ID);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void sendsAlignedEmbeddingsAndQueriesOnlyCurrentDocumentIds() throws IOException {
        List<JsonNode> requests = new CopyOnWriteArrayList<>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/embeddings", exchange -> {
            JsonNode request = json.readTree(exchange.getRequestBody());
            requests.add(request);
            var data = json.createArrayNode();
            for (int index = request.path("input").size() - 1; index >= 0; index--) {
                var item = data.addObject().put("index", index);
                var vector = item.putArray("embedding");
                for (int i = 0; i < 1536; i++) vector.add(index + 1);
            }
            respond(exchange, 200, json.createObjectNode().set("data", data).toString());
        });
        server.createContext(COLLECTION, exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (!exchange.getRequestMethod().equals("GET")) requests.add(json.readTree(exchange.getRequestBody()));
            if (path.endsWith("/upsert")) respond(exchange, 200, "{}");
            else if (path.endsWith("/query")) respond(exchange, 200, "{\"ids\":[[\"second\"]],\"distances\":[[0.2]]}");
            else respond(exchange, 200, COLLECTION_RESPONSE);
        });
        server.start();
        try {
            var chroma = new ChromaSearch(settings(server));
            var first = new Document(1, 3, "첫 도서", "{}", "first", "PENDING");
            var second = new Document(2, 4, "둘째 도서", "{}", "second", "INDEXED");
            chroma.upsert(chroma.createCollection(), List.of(first, second));
            var hits = chroma.query("둘째 도서 검색", List.of(second));
            assertThat(requests).hasSize(5);
            assertThat(requests.get(0).at("/configuration/hnsw/space").asText()).isEqualTo("cosine");
            assertThat(requests.get(1).path("model").asText()).isEqualTo("text-embedding-3-small");
            assertThat(requests.get(2).at("/ids/0").asText()).isEqualTo("first");
            assertThat(requests.get(2).at("/embeddings/0/0").asInt()).isEqualTo(1);
            assertThat(requests.get(2).at("/embeddings/1/0").asInt()).isEqualTo(2);
            assertThat(requests.get(4).path("ids").size()).isEqualTo(1);
            assertThat(requests.get(4).at("/ids/0").asText()).isEqualTo("second");
            assertThat(hits).containsExactly(new SearchData.Hit(second, 0.2));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void providerErrorsDoNotExposeTheProviderResponse() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(COLLECTION, exchange -> respond(exchange, 502, "{\"secret\":\"provider-details\"}"));
        server.start();
        try {
            var chroma = new ChromaSearch(settings(server));
            assertThatThrownBy(chroma::createCollection).isInstanceOf(ChromaSearch.RetrievalFailure.class)
                    .hasMessage("도서 검색 서비스에 연결할 수 없습니다.")
                    .hasNoCause();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void dropsWeakSemanticMatchesAndKeepsClosestMatchesInOrder() {
        var settings = settings("http://127.0.0.1");
        var catalog = mock(CatalogMapper.class);
        var chroma = mock(ChromaSearch.class);
        var first = new Document(1, 3, "첫 도서", "{}", "first", "INDEXED");
        var second = new Document(2, 4, "둘째 도서", "{}", "second", "INDEXED");
        var third = new Document(3, 5, "셋째 도서", "{}", "third", "INDEXED");
        when(catalog.documents(settings.collection(), "INDEXED")).thenReturn(List.of(first, second, third));
        when(chroma.query(eq("기획안"), anyCollection())).thenReturn(List.of(
                new SearchData.Hit(third, 0.7294685), new SearchData.Hit(second, 0.65),
                new SearchData.Hit(first, 0.59795785)));

        var result = new Retrieval(catalog, settings, chroma).search("기획안");

        assertThat(result).containsExactly(new SearchData.Hit(first, 0.59795785), new SearchData.Hit(second, 0.65));
    }

    private static SearchSettings settings(HttpServer server) {
        return settings("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static SearchSettings settings(String base) {
        return new SearchSettings(SearchSettings.Mode.CHROMA, "", "", false, base + "/embeddings",
                "only-for-local-test", base, "", new BigDecimal("0.85"), new BigDecimal("0.65"));
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
