import java.util.*;
import java.util.stream.*;

// The library's collectors alone.
public class SzColl {
    public static void main(String[] args) {
        System.out.println(Stream.of("a", "bb", "c").collect(Collectors.joining()));
        System.out.println(Stream.of("a", "bb", "c").collect(Collectors.groupingBy(String::length, Collectors.joining())));
        System.out.println(Stream.of("a", "bb", "c").collect(Collectors.partitioningBy(s -> s.length() > 1)));
    }
}
