package guru.junaid.directory.search;

import static java.util.Comparator.reverseOrder;
import static java.util.Map.Entry.comparingByValue;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

final class RankFusion {

    private static final double RANK_CONSTANT = 60;

    private RankFusion() {}

    static <T, K> List<T> fuse(List<List<T>> rankings, Function<T, K> identity) {
        Map<K, T> items = new HashMap<>();
        Map<K, Double> scores = new LinkedHashMap<>();

        for (List<T> ranking : rankings) {
            double rank = 0;

            for (T item : ranking) {
                rank++;
                K key = identity.apply(item);
                items.putIfAbsent(key, item);
                scores.merge(key, 1 / (RANK_CONSTANT + rank), Double::sum);
            }
        }

        return scores.entrySet().stream()
                .sorted(comparingByValue(reverseOrder()))
                .map(entry -> items.get(entry.getKey()))
                .toList();
    }
}
