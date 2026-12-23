import java.util.*;
import java.util.function.*;
import java.util.stream.*;

// A collector of the program's own class, and one groupingBy holds.
public class SzOwnColl {
    static final class Joined implements Collector<String, StringBuilder, String> {
        public Supplier<StringBuilder> supplier() {
            return StringBuilder::new;
        }

        public BiConsumer<StringBuilder, String> accumulator() {
            return StringBuilder::append;
        }

        public BinaryOperator<StringBuilder> combiner() {
            return StringBuilder::append;
        }

        public Function<StringBuilder, String> finisher() {
            return StringBuilder::toString;
        }

        public Set<Characteristics> characteristics() {
            return Set.of();
        }
    }

    public static void main(String[] args) {
        System.out.println(Stream.of("a", "bb", "c").collect(new Joined()));
        System.out.println(Stream.of("a", "bb", "c").collect(Collectors.groupingBy(String::length, new Joined())));
    }
}
