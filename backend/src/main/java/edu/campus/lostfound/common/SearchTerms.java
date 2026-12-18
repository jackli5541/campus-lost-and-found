package edu.campus.lostfound.common;

import java.util.Arrays;
import java.util.Comparator;

public final class SearchTerms {
    private SearchTerms() {}

    /**
     * A substring containing whitespace can cross adjacent public fields. Each non-space token
     * must appear within an individual field; using the longest one as a candidate preserves
     * the original phrase semantics when the final ILIKE predicate checks the complete input.
     */
    public static String candidate(String query) {
        return Arrays.stream(query.split("(?U)\\s+"))
                .filter(token -> !token.isEmpty())
                .max(Comparator.comparingInt(token -> token.codePointCount(0, token.length())))
                .orElse("");
    }
}
