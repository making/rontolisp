import java.util.*;
import java.util.stream.*;

public class SzSplitAsked {
    public static void main(String[] args) {
        Spliterator<Integer> s = List.of(1, 2, 3).stream().filter(x -> x > 1).map(x -> x * 2).spliterator();
        System.out.println(s.characteristics() + " " + s.estimateSize());
        s.forEachRemaining(System.out::println);
    }
}
