package kr.bookscope.search;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import kr.bookscope.search.SearchData.Document;
import kr.bookscope.search.SearchData.Hit;
import kr.bookscope.search.SearchData.InputSnapshot;

@Service
class Retrieval {
    private static final Pattern WORDS = Pattern.compile("[\\p{L}\\p{N}]+");
    private final CatalogMapper catalog;
    private final SearchSettings settings;
    private final ChromaSearch chroma;

    Retrieval(CatalogMapper catalog, SearchSettings settings, ChromaSearch chroma) {
        this.catalog = catalog;
        this.settings = settings;
        this.chroma = chroma;
    }

    List<Hit> search(String query) {
        var books = new LinkedHashMap<Long, Document>();
        for (Document document : catalog.documents(settings.collection(), "INDEXED")) {
            books.putIfAbsent(document.bookId(), document);
        }
        if (books.isEmpty() || query.isBlank()) return List.of();
        var candidates = settings.semantic()
                ? chroma.query(query, books.values())
                : localCandidates(query, books.values());
        double maxDistance = settings.maxDistance();
        return candidates.stream()
                .filter(hit -> hit.distance() <= maxDistance && hit.distance() < 1)
                .sorted(Comparator.comparingDouble(Hit::distance).thenComparingLong(hit -> hit.document().documentId()))
                .limit(SearchSettings.TOP_K)
                .toList();
    }

    private static List<Hit> localCandidates(String query, Collection<Document> documents) {
        Set<String> queryTerms = bigrams(query);
        if (queryTerms.isEmpty()) return List.of();
        return documents.stream()
                .map(document -> new Hit(document, distance(queryTerms, bigrams(document.searchText()))))
                .toList();
    }

    static String queryText(InputSnapshot input) {
        return normalize(String.join("\n", optional(input.workingTitle()), optional(input.genre()),
                input.topicSummary(), optional(input.targetReaders()), optional(input.intent())));
    }

    static String normalize(String text) {
        String plain = HtmlUtils.htmlUnescape(text.replaceAll("(?i)<br\\s*/?>|</?p(?:\\s[^>]*)?>", " "));
        String normalized = Normalizer.normalize(plain, Normalizer.Form.NFKC).replaceAll("(?U)\\s+", " ").strip();
        return normalized.codePointCount(0, normalized.length()) <= 2000
                ? normalized : normalized.substring(0, normalized.offsetByCodePoints(0, 2000));
    }

    private static String optional(String value) {
        return value == null ? "" : value;
    }

    private static Set<String> bigrams(String text) {
        Set<String> terms = new HashSet<>();
        var words = WORDS.matcher(text.toLowerCase(Locale.ROOT));
        while (words.find()) {
            int[] letters = words.group().codePoints().toArray();
            for (int i = 0; i + 1 < letters.length; i++) {
                terms.add(new String(letters, i, 2));
            }
        }
        return terms;
    }

    private static double distance(Set<String> query, Set<String> document) {
        if (document.isEmpty()) return 1;
        long shared = query.stream().filter(document::contains).count();
        return 1 - shared / Math.sqrt((double) query.size() * document.size());
    }
}
