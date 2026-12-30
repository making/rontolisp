import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public class StreamProbe {

    static void tried(String what, Runnable check) {
        try {
            check.run();
            System.out.println(what + ": passed");
        }
        catch (Throwable thrown) {
            System.out.println(what + ": " + thrown.getClass().getName() + ": " + thrown.getMessage().replace("\n", "|"));
        }
    }

    public static void main(String[] args) {
        Stream<String> none = null;
        tried("containsExactly", () -> assertThat(Stream.of("a", "b")).containsExactly("a", "b").hasSize(2));
        tried("containsExactly x", () -> assertThat(Stream.of("a", "b")).containsExactly("a", "c"));
        tried("hasSize", () -> assertThat(Stream.of("a", "b")).hasSize(1));
        tried("isEmpty", () -> assertThat(Stream.of("a", "b")).isEmpty());
        tried("isEmpty passes", () -> assertThat(Stream.empty()).isEmpty());
        tried("null", () -> assertThat(none).isNull());
        tried("null contains", () -> assertThat(none).contains("a"));
        tried("extracting", () -> assertThat(Stream.of("a", "bb")).extracting(String::length).containsExactly(1, 2));
        tried("closed", () -> { Stream<String> s = Stream.of("a"); s.toList(); assertThat(s).hasSize(1); });
        tried("isEqualTo", () -> assertThat(Stream.of("a")).isEqualTo(List.of("a")));
        tried("isEqualTo other", () -> assertThat(Stream.of("a")).isEqualTo(List.of("b")));
        tried("first", () -> assertThat(Stream.of("a", "b")).first().isEqualTo("b"));
        System.out.println(assertThat(Stream.of("a")).getClass().getName());
    }

}
