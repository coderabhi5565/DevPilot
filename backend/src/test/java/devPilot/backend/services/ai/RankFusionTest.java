package devPilot.backend.services.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class RankFusionTest {

    private static final int K = 60;
    private static final Function<String, String> IDENTITY = Function.identity();

    record Hit(String id, String source) {
    }

    @Test
    void itemRankedWellInBothListsBeatsItemsFirstInOnlyOne() {
        // Ranks (1-based):
        //   L1 = [a, x, b]   -> a=1, x=2, b=3
        //   L2 = [c, x, d]   -> c=1, x=2, d=3
        // Scores with k=60:
        //   x = 1/62 + 1/62 = 2/62 ~= 0.03226   (rank 2 in both lists)
        //   a = 1/61        ~= 0.01639          (rank 1 in one list only)
        //   c = 1/61        ~= 0.01639          (rank 1 in one list only)
        //   b = 1/63        ~= 0.01587          (rank 3 in one list only)
        //   d = 1/63        ~= 0.01587          (rank 3 in one list only)
        // Expected order: x, then the 1/61 tie (a before c, first-seen), then b before d.
        List<List<String>> rankings = List.of(
                List.of("a", "x", "b"),
                List.of("c", "x", "d"));

        List<String> fused = RankFusion.fuse(rankings, IDENTITY, K, 10);

        assertThat(fused).containsExactly("x", "a", "c", "b", "d");
    }

    @Test
    void limitIsRespected() {
        List<List<String>> rankings = List.of(
                List.of("a", "x", "b"),
                List.of("c", "x", "d"));

        assertThat(RankFusion.fuse(rankings, IDENTITY, K, 2)).containsExactly("x", "a");
    }

    @Test
    void limitZeroReturnsEmptyList() {
        assertThat(RankFusion.fuse(List.of(List.of("a", "b")), IDENTITY, K, 0)).isEmpty();
    }

    @Test
    void emptyListAmongRankingsIsFine() {
        List<List<String>> rankings = List.of(
                List.of(),
                List.of("p", "q"));

        assertThat(RankFusion.fuse(rankings, IDENTITY, K, 10)).containsExactly("p", "q");
    }

    @Test
    void allEmptyRankingsReturnEmptyList() {
        assertThat(RankFusion.fuse(List.of(List.of(), List.of()), IDENTITY, K, 10)).isEmpty();
        assertThat(RankFusion.fuse(List.of(), IDENTITY, K, 10)).isEmpty();
    }

    @Test
    void duplicateAcrossListsIsMergedIntoOneItemKeepingFirstSeenInstance() {
        List<Hit> first = List.of(new Hit("d", "from-first-list"));
        List<Hit> second = List.of(new Hit("d", "from-second-list"));

        List<Hit> fused = RankFusion.fuse(List.of(first, second), Hit::id, K, 10);

        assertThat(fused).containsExactly(new Hit("d", "from-first-list"));
    }

    @Test
    void duplicateAcrossListsGetsSummedScore() {
        // "d" is rank 2 in both lists: 1/62 + 1/62. "e" is rank 1 in only one list: 1/61.
        // 2/62 > 1/61, so d must come before e even though e is first in L2.
        List<List<String>> rankings = List.of(
                List.of("e", "d"),
                List.of("f", "d"));

        assertThat(RankFusion.fuse(rankings, IDENTITY, K, 10))
                .containsExactly("d", "e", "f");
    }

    @Test
    void tiesKeepFirstSeenOrderDeterministically() {
        // Scores with k=60:
        //   p = 1/61 (L1 rank 1), r = 1/61 (L2 rank 1)  -> tie, p first-seen
        //   q = 1/62 (L1 rank 2), s = 1/62 (L2 rank 2)  -> tie, q first-seen
        // Expected: p, r, q, s. Repeated calls must agree.
        List<List<String>> rankings = List.of(
                List.of("p", "q"),
                List.of("r", "s"));

        List<String> first = RankFusion.fuse(rankings, IDENTITY, K, 10);
        List<String> second = RankFusion.fuse(rankings, IDENTITY, K, 10);

        assertThat(first).containsExactly("p", "r", "q", "s");
        assertThat(second).isEqualTo(first);
    }

    @Test
    void singleRankingReturnsItsOrderTruncatedToLimit() {
        List<String> ranking = List.of("a", "b", "c", "d");

        assertThat(RankFusion.fuse(List.of(ranking), IDENTITY, K, 3)).containsExactly("a", "b", "c");
        assertThat(RankFusion.fuse(List.of(ranking), IDENTITY, K, 10)).containsExactly("a", "b", "c", "d");
    }
}
