package devPilot.backend.services.ai;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a natural-language question into a Postgres {@code to_tsquery('simple', ...)} string.
 *
 * <p>Identifiers are split the same way the indexed {@code content_tsv} column splits them:
 * camelCase gets a word break ({@code ClientIP} gives {@code client}, {@code ip}) and the full
 * identifier is kept as well; snake_case is split by the Postgres parser itself.
 * Stop words are dropped and the remaining terms are OR-ed, so ranking ({@code ts_rank_cd})
 * rather than strict AND decides which chunks come first.
 */
public final class KeywordQuery {

    private static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z0-9]*");
    private static final Pattern CAMEL = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "can", "do", "does", "did", "for",
            "from", "how", "i", "if", "in", "into", "is", "it", "its", "of", "on", "or", "so",
            "that", "the", "their", "them", "then", "there", "these", "this", "to", "was", "what",
            "when", "where", "which", "who", "why", "will", "with", "would", "should", "could",
            "you", "your", "we", "our", "they", "has", "have", "had", "not", "no", "any", "all",
            "used", "use", "uses", "using", "get", "gets", "set", "sets", "after", "before",
            "about", "between", "than", "other", "such", "some", "one", "only", "also", "way",
            "happens", "happen", "decide", "decides", "work", "works", "make", "makes", "done",
            "code", "function", "method", "file", "implemented", "defined", "framework");

    private KeywordQuery() {
    }

    /** Returns an OR-ed tsquery string, or an empty string if no useful terms remain. */
    public static String fromQuestion(String question) {
        if (question == null) {
            return "";
        }
        Set<String> terms = new LinkedHashSet<>();
        Matcher m = WORD.matcher(question);
        while (m.find()) {
            String word = m.group();
            add(terms, word);
            for (String part : CAMEL.split(word)) {
                add(terms, part);
            }
        }
        return String.join(" | ", terms);
    }

    private static void add(Set<String> terms, String raw) {
        String t = raw.toLowerCase(Locale.ROOT);
        if (t.length() >= 2 && !STOP_WORDS.contains(t)) {
            terms.add(t);
        }
    }
}
