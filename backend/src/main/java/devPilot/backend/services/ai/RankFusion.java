package devPilot.backend.services.ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reciprocal rank fusion (Cormack et al., 2009): score(d) = sum over rankings of 1 / (k + rank(d)),
 * with 1-based ranks. Uses only ranks, so the incomparable scales of cosine distance and
 * ts_rank_cd do not need normalising.
 */
public final class RankFusion {

    public static final int DEFAULT_K = 60;

    private RankFusion() {
    }

    /**
     * Fuses several best-first rankings and returns the top {@code limit} items, best first.
     * Ties keep first-seen order (earlier ranking lists win), so the result is deterministic.
     */
    public static <T> List<T> fuse(List<List<T>> rankings, Function<T, String> key, int k, int limit) {
        Map<String, Double> scores = new HashMap<>();
        Map<String, T> items = new LinkedHashMap<>();
        for (List<T> ranking : rankings) {
            for (int i = 0; i < ranking.size(); i++) {
                T item = ranking.get(i);
                String id = key.apply(item);
                items.putIfAbsent(id, item);
                scores.merge(id, 1.0 / (k + i + 1), Double::sum);
            }
        }
        List<String> ids = new ArrayList<>(items.keySet());
        ids.sort((a, b) -> Double.compare(scores.get(b), scores.get(a))); // stable sort
        return ids.stream().limit(limit).map(items::get).toList();
    }
}
