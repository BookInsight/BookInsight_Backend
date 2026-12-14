package kr.bookscope.search;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import kr.bookscope.search.ComparisonData.BookContext;
import kr.bookscope.search.ComparisonData.Context;
import kr.bookscope.search.ComparisonData.Finding;
import kr.bookscope.search.ComparisonData.Item;
import kr.bookscope.search.ComparisonData.Report;
import kr.bookscope.search.SearchData.Evidence;
import kr.bookscope.search.SearchData.InputSnapshot;

final class ComparisonValidation {
    private ComparisonValidation() {}

    static void verify(Context context, Report report) {
        require(report != null && report.bookComparisons() != null);
        Map<Long, BookContext> selected = context.books().stream()
                .collect(Collectors.toMap(BookContext::searchResultId, Function.identity()));
        var seen = new HashSet<Long>();
        for (var result : report.bookComparisons()) {
            require(result != null && selected.containsKey(result.searchResultId()) && seen.add(result.searchResultId()));
            require(result.items() != null && !result.items().isEmpty());
            for (var item : result.items()) {
                verifyItem(context.proposal(), selected.get(result.searchResultId()), item);
            }
        }
        require(seen.equals(selected.keySet()));
    }

    private static void verifyItem(InputSnapshot proposal, BookContext book, Item item) {
        require(item != null && hasText(item.axis()) && item.proposalEvidence() != null);
        require(item.overlaps() != null && item.confirmedDifferences() != null
                && validTextList(item.differentiationSuggestions()) && validTextList(item.reviewQuestions())
                && validTextList(item.insufficientEvidence()));
        for (var reference : item.proposalEvidence()) {
            require(reference != null && reference.sourceField() != null
                    && containsQuote(proposalField(proposal, reference.sourceField()), reference.quote()));
        }
        boolean hasFindings = !item.overlaps().isEmpty() || !item.confirmedDifferences().isEmpty();
        require(hasFindings ? !item.proposalEvidence().isEmpty() : !item.insufficientEvidence().isEmpty());
        verifyFindings(book, item.overlaps());
        verifyFindings(book, item.confirmedDifferences());
    }

    private static void verifyFindings(BookContext book, List<Finding> findings) {
        for (var finding : findings) {
            require(finding != null && hasText(finding.point()) && finding.evidence() != null && !finding.evidence().isEmpty());
            for (var quote : finding.evidence()) {
                require(quote != null && quote.searchResultId() == book.searchResultId() && quote.sourceField() != null
                        && containsQuote(bookField(book.evidence(), quote.sourceField()), quote.quote()));
            }
        }
    }

    private static String proposalField(InputSnapshot proposal, String field) {
        return switch (field) {
            case "topicSummary" -> proposal.topicSummary();
            case "workingTitle" -> proposal.workingTitle();
            case "genre" -> proposal.genre();
            case "targetReaders" -> proposal.targetReaders();
            case "intent" -> proposal.intent();
            case "outline" -> proposal.outline();
            case "sampleText" -> proposal.sampleText();
            default -> null;
        };
    }

    private static String bookField(Evidence book, String field) {
        return switch (field) {
            case "description" -> book.description();
            case "toc" -> book.toc();
            default -> null;
        };
    }

    private static boolean containsQuote(String source, String quote) {
        return hasText(quote) && source != null && source.contains(quote);
    }

    private static boolean validTextList(List<String> values) {
        return values != null && values.stream().allMatch(ComparisonValidation::hasText);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("비교 형식 또는 원문 인용이 유효하지 않습니다.");
    }
}
