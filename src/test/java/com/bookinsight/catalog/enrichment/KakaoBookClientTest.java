package com.bookinsight.catalog.enrichment;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class KakaoBookClientTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void usesTheDetailPageForTheRequestedEdition() throws Exception {
        var response = json.readTree("""
                {"documents": [
                  {"isbn": "9788996991342", "url": "https://search.daum.net/search?w=bookpage&bookId=10"},
                  {"isbn": "1169210082 9791169210089", "url": "https://search.daum.net/search?w=bookpage&bookId=11"}
                ]}
                """);

        var book = KakaoBookClient.parse("9791169210089", "https://dapi.kakao.com/v3/search/book", response);
        assertEquals("https://search.daum.net/search?w=bookpage&bookId=11", book.detailUrl());
        assertNull(KakaoBookClient.parse("9791191941029", "https://dapi.kakao.com/v3/search/book", response).detailUrl());
    }

    @Test
    void omitsInvalidDetailPages() {
        assertNull(KakaoBookClient.detailUrl("http://search.daum.net/search?w=bookpage&bookId=11"));
        assertNull(KakaoBookClient.detailUrl("https://example.org/search?w=bookpage&bookId=11"));
        assertNull(KakaoBookClient.detailUrl("https://search.daum.net/search?w=tot&bookId=11"));
        assertNull(KakaoBookClient.detailUrl("https://search.daum.net/search?w=bookpage"));
    }
}
