package kr.bookscope.search;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import kr.bookscope.search.SearchData.Document;
import kr.bookscope.search.SearchData.Hit;

@Component
class ChromaSearch {
    private static final String COLLECTIONS = "/api/v2/tenants/default_tenant/databases/default_database/collections";
    private final SearchSettings settings;
    private final RestClient embeddings;
    private final RestClient chroma;

    ChromaSearch(SearchSettings settings) {
        this.settings = settings;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(10));
        embeddings = RestClient.builder().requestFactory(factory).defaultHeaders(headers -> {
            if (!settings.embeddingKey().isBlank()) headers.setBearerAuth(settings.embeddingKey());
        }).build();
        chroma = RestClient.builder().baseUrl(settings.chromaUrl()).requestFactory(factory).defaultHeaders(headers -> {
            if (!settings.chromaToken().isBlank()) headers.set("x-chroma-token", settings.chromaToken());
        }).build();
    }

    String createCollection() {
        JsonNode collection = postToChroma(COLLECTIONS, Map.of(
                "name", settings.collection(),
                "get_or_create", true,
                "configuration", Map.of("hnsw", Map.of("space", SearchSettings.METRIC))));
        return collectionId(collection);
    }

    void upsert(String collectionId, List<Document> documents) {
        var vectors = embed(documents.stream().map(Document::searchText).toList());
        postToChroma(COLLECTIONS + "/" + collectionId + "/upsert",
                Map.of("ids", documents.stream().map(Document::chromaId).toList(), "embeddings", vectors));
    }

    List<Hit> query(String query, Collection<Document> documents) {
        try {
            JsonNode collection = chroma.get().uri(COLLECTIONS + "/" + settings.collection())
                    .retrieve().body(JsonNode.class);
            String id = collectionId(collection);
            Map<String, Document> allowed = new HashMap<>();
            documents.forEach(document -> allowed.put(document.chromaId(), document));
            JsonNode result = postToChroma(COLLECTIONS + "/" + id + "/query", Map.of(
                    "ids", allowed.keySet(),
                    "query_embeddings", embed(List.of(query)),
                    "n_results", Math.min(SearchSettings.TOP_K, allowed.size()),
                    "include", List.of("distances")));
            JsonNode ids = result.path("ids").path(0);
            JsonNode distances = result.path("distances").path(0);
            if (!ids.isArray() || !distances.isArray() || ids.size() != distances.size()) throw unavailable();

            List<Hit> hits = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                Document document = allowed.remove(ids.get(i).asText());
                JsonNode value = distances.get(i);
                if (document == null || !value.isNumber() || !Double.isFinite(value.asDouble())) throw unavailable();
                hits.add(new Hit(document, value.asDouble()));
            }
            return hits;
        } catch (RestClientException error) {
            throw translate(error);
        }
    }

    private List<JsonNode> embed(List<String> texts) {
        if (settings.embeddingKey().isBlank()) throw unavailable();
        try {
            JsonNode response = embeddings.post().uri(URI.create(settings.embeddingUrl()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("model", settings.model(), "input", texts, "dimensions", settings.dimensions()))
                    .retrieve().body(JsonNode.class);
            if (response == null || !response.path("data").isArray() || response.path("data").size() != texts.size()) {
                throw unavailable();
            }
            JsonNode[] vectors = new JsonNode[texts.size()];
            for (JsonNode item : response.path("data")) {
                int index = item.path("index").asInt(-1);
                JsonNode vector = item.path("embedding");
                if (index < 0 || index >= vectors.length || vectors[index] != null
                        || !vector.isArray() || vector.size() != settings.dimensions()) {
                    throw unavailable();
                }
                for (JsonNode number : vector) {
                    if (!number.isNumber() || !Double.isFinite(number.asDouble())) throw unavailable();
                }
                vectors[index] = vector;
            }
            return List.of(vectors);
        } catch (RestClientException error) {
            throw translate(error);
        }
    }

    private JsonNode postToChroma(String path, Object body) {
        try {
            JsonNode response = chroma.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
            if (response == null) throw unavailable();
            return response;
        } catch (RestClientException error) {
            throw translate(error);
        }
    }

    private String collectionId(JsonNode collection) {
        if (collection == null) throw unavailable();
        String space = collection.at("/configuration_json/hnsw/space").asText(
                collection.at("/schema/defaults/float_list/vector_index/config/space").asText());
        int dimension = collection.path("dimension").asInt(settings.dimensions());
        if (!SearchSettings.METRIC.equals(space) || dimension != settings.dimensions()) throw unavailable();
        try {
            return UUID.fromString(collection.path("id").asText()).toString();
        } catch (IllegalArgumentException error) {
            throw unavailable();
        }
    }

    private static RetrievalFailure translate(RestClientException error) {
        boolean timeout = error instanceof ResourceAccessException && error.getCause() instanceof SocketTimeoutException;
        return new RetrievalFailure(timeout);
    }

    private static RetrievalFailure unavailable() {
        return new RetrievalFailure(false);
    }

    static class RetrievalFailure extends RuntimeException {
        private final boolean timeout;

        RetrievalFailure(boolean timeout) {
            super(timeout ? "도서 검색 시간이 초과되었습니다." : "도서 검색 서비스에 연결할 수 없습니다.");
            this.timeout = timeout;
        }

        boolean timeout() {
            return timeout;
        }
    }
}
