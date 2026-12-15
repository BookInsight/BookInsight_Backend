package com.bookinsight.catalog.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
public class GmsEmbeddingClient {
    public static final String MODEL = "text-embedding-3-small";
    public static final int DIMENSIONS = 1536;
    private static final URI URL = URI.create("https://gms.ssafy.io/gmsapi/api.openai.com/v1/embeddings");

    record Batch(List<JsonNode> vectors, JsonNode usage) {
    }

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    GmsEmbeddingClient(ObjectMapper json) {
        this.json = json;
    }

    public JsonNode embedOne(String key, String text) throws IOException, InterruptedException {
        return embed(key, List.of(text)).vectors().getFirst();
    }

    Batch embed(String key, List<String> text) throws IOException, InterruptedException {
        String body = json.writeValueAsString(Map.of("model", MODEL, "input", text, "encoding_format", "float"));
        var request = HttpRequest.newBuilder(URL).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (reply.statusCode() != 200) {
            throw new IOException("GMS embeddings returned HTTP " + reply.statusCode());
        }
        JsonNode root;
        try {
            root = json.readTree(reply.body());
        } catch (IOException e) {
            throw new IOException("GMS embeddings returned invalid JSON");
        }
        if (root == null || !MODEL.equals(root.path("model").asText()) || !root.path("data").isArray()
                || root.path("data").size() != text.size()) {
            throw new IOException("GMS embeddings returned an unexpected model or result count");
        }
        JsonNode[] ordered = new JsonNode[text.size()];
        for (JsonNode item : root.path("data")) {
            int index = item.path("index").asInt(-1);
            JsonNode vector = item.path("embedding");
            if (index < 0 || index >= ordered.length || ordered[index] != null
                    || !vector.isArray() || vector.size() != DIMENSIONS) {
                throw new IOException("GMS embeddings returned an invalid index or vector dimension");
            }
            double squaredNorm = 0;
            for (JsonNode coordinate : vector) {
                if (!coordinate.isNumber() || !Double.isFinite(coordinate.doubleValue())) {
                    throw new IOException("GMS embeddings returned a non-finite coordinate");
                }
                squaredNorm += coordinate.doubleValue() * coordinate.doubleValue();
            }
            if (!Double.isFinite(squaredNorm) || squaredNorm == 0) {
                throw new IOException("GMS embeddings returned an invalid vector norm");
            }
            ordered[index] = vector;
        }
        return new Batch(List.of(ordered), root.path("usage"));
    }
}
