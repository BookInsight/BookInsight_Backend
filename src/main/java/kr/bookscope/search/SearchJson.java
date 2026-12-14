package kr.bookscope.search;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
class SearchJson {
    private final ObjectMapper json;

    SearchJson(ObjectMapper json) {
        this.json = json;
    }

    String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("검색 자료를 JSON으로 저장할 수 없습니다.", error);
        }
    }

    <T> T read(String value, Class<T> type) {
        try {
            var tree = json.readTree(value);
            // H2 represents JDBC strings inserted into JSON columns as JSON strings.
            if (tree.isTextual()) {
                tree = json.readTree(tree.textValue());
            }
            return json.treeToValue(tree, type);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("저장된 검색 자료를 읽을 수 없습니다.", error);
        }
    }
}
