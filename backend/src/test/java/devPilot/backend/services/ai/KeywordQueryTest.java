package devPilot.backend.services.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class KeywordQueryTest {

    private static final Pattern ONLY_SAFE_CHARS = Pattern.compile("[a-z0-9 |]*");

    @Test
    void stopWordsAreRemoved() {
        assertThat(KeywordQuery.fromQuestion("How does the router decide"))
                .isEqualTo("router");
    }

    @Test
    void termsAreLowercased() {
        assertThat(KeywordQuery.fromQuestion("ROUTER Dispatcher"))
                .isEqualTo("router | dispatcher");
    }

    @Test
    void camelCaseIdentifierYieldsWholeWordAndPartsInOrder() {
        String query = KeywordQuery.fromQuestion("Where is ClientIP defined?");

        assertThat(Arrays.asList(query.split(" \\| ")))
                .containsExactly("clientip", "client", "ip");
        assertThat(query).doesNotContain("where", "is", "defined");
    }

    @Test
    void snakeCaseIdentifierIsSplitOnUnderscore() {
        String query = KeywordQuery.fromQuestion("What does max_age control?");

        assertThat(Arrays.asList(query.split(" \\| ")))
                .containsExactly("max", "age", "control");
    }

    @Test
    void wordsShorterThanTwoCharactersAreDropped() {
        assertThat(KeywordQuery.fromQuestion("a b cd x")).isEqualTo("cd");
    }

    @Test
    void duplicateTermsAreRemovedKeepingFirstOccurrence() {
        assertThat(KeywordQuery.fromQuestion("router Router ROUTER cache router"))
                .isEqualTo("router | cache");
    }

    @Test
    void duplicateFromCamelSplitIsRemoved() {
        // "client" appears as a camel part of ClientIP and as its own word.
        assertThat(KeywordQuery.fromQuestion("ClientIP client"))
                .isEqualTo("clientip | client | ip");
    }

    @Test
    void termsAreJoinedWithPipeSeparator() {
        assertThat(KeywordQuery.fromQuestion("alpha beta gamma"))
                .isEqualTo("alpha | beta | gamma");
    }

    @Test
    void nullInputReturnsEmptyString() {
        assertThat(KeywordQuery.fromQuestion(null)).isEmpty();
    }

    @Test
    void emptyInputReturnsEmptyString() {
        assertThat(KeywordQuery.fromQuestion("")).isEmpty();
    }

    @Test
    void allStopWordQuestionReturnsEmptyString() {
        assertThat(KeywordQuery.fromQuestion("How does the it is of to")).isEmpty();
    }

    @Test
    void outputContainsOnlySafeCharactersForHostileInput() {
        String hostile = "find \"quoted\" (paren) & bang! colon: it's 'single' | pipe";

        String query = KeywordQuery.fromQuestion(hostile);

        assertThat(query).isNotEmpty();
        assertThat(query).matches(ONLY_SAFE_CHARS);
        assertThat(query).doesNotContain("\"", "(", ")", "&", "!", ":", "'");
    }
}
