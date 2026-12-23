import java.util.*;
import java.util.stream.*;

// Collector.of given a finisher.
public class SzCollOf {
    public static void main(String[] args) {
        Collector<String, StringBuilder, String> joined = Collector.of(StringBuilder::new, StringBuilder::append, StringBuilder::append, StringBuilder::toString);
        System.out.println(Stream.of("a", "bb", "c").collect(joined));
        System.out.println(Stream.of("a", "bb", "c").collect(Collectors.groupingBy(String::length, joined)));
    }
}
