import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

public class SzMerge2 {
    static BiFunction<Integer, Integer, Integer> held;

    public static void main(String[] args) {
        Map<String, Integer> counts = new HashMap<>();
        if (args.length == 0) {
            held = Integer::sum;
        }
        for (String word : "the quick the end".split(" ")) {
            counts.merge(word, 1, held);
        }
        System.out.println(counts);
    }
}
