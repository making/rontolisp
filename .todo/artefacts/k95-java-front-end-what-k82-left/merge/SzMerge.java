import java.util.HashMap;
import java.util.Map;

public class SzMerge {
    public static void main(String[] args) {
        Map<String, Integer> counts = new HashMap<>();
        for (String word : "the quick the end".split(" ")) {
            counts.merge(word, 1, Integer::sum);
        }
        counts.computeIfAbsent("a", key -> 7);
        counts.computeIfPresent("the", (key, value) -> value + 1);
        System.out.println(counts);
    }
}
