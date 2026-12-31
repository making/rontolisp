import static org.assertj.core.api.Assertions.*;
import java.util.*;
import java.util.function.Predicate;
public class GroupChecks {
  interface Run { void run(); }
  static void check(String name, Run r) {
    try { r.run(); System.out.println("== " + name + "\nPASSED"); }
    catch (Throwable t) { System.out.println("== " + name + "\n" + t.getClass().getName() + ": " + t.getMessage()); }
  }
  public static void main(String[] a) {
    check("list contains", () -> assertThat(List.of(1, 2)).contains(3));
    check("list containsOnly", () -> assertThat(List.of(1, 2)).containsOnly(1, 3));
    check("list containsAll", () -> assertThat(List.of(1, 2)).containsAll(List.of(3)));
    check("list containsAnyOf", () -> assertThat(List.of(1, 2)).containsAnyOf(3, 4));
    check("list containsExactly", () -> assertThat(List.of(1, 2)).containsExactly(1, 3));
    check("list containsExactlyInAnyOrder", () -> assertThat(List.of(1, 2)).containsExactlyInAnyOrder(1, 3));
    check("list containsSequence", () -> assertThat(List.of(1, 2)).containsSequence(2, 1));
    check("list containsSubsequence", () -> assertThat(List.of(1, 2)).containsSubsequence(2, 1));
    check("list allMatch", () -> assertThat(List.of(1, 2)).allMatch(x -> x > 5));
    check("list anyMatch", () -> assertThat(List.of(1, 2)).anyMatch(x -> x > 5));
    check("list noneMatch", () -> assertThat(List.of(1, 2)).noneMatch(x -> x > 0));
    check("array contains", () -> assertThat(new int[]{1,2}).contains(3));
    check("array containsOnly", () -> assertThat(new int[]{1,2}).containsOnly(1,3));
    check("array containsAnyOf", () -> assertThat(new int[]{1,2}).containsAnyOf(3,4));
    check("array containsExactly", () -> assertThat(new int[]{1,2}).containsExactly(1,3));
    check("array containsExactlyInAnyOrder", () -> assertThat(new int[]{1,2}).containsExactlyInAnyOrder(1,3));
    check("obj array contains", () -> assertThat(new String[]{"a","b"}).contains("c"));
    check("obj array containsOnly", () -> assertThat(new String[]{"a","b"}).containsOnly("a","c"));
    check("obj array containsExactly", () -> assertThat(new String[]{"a","b"}).containsExactly("a","c"));
    check("obj array containsExactlyInAnyOrder", () -> assertThat(new String[]{"a","b"}).containsExactlyInAnyOrder("a","c"));
    check("map contains", () -> assertThat(Map.of("k",1)).contains(entry("j",1)));
    check("map containsOnly", () -> assertThat(Map.of("k",1)).containsOnly(entry("j",1)));
    check("map containsOnlyKeys", () -> assertThat(Map.of("k",1)).containsOnlyKeys("j"));
    check("map containsExactly", () -> assertThat(Map.of("k",1)).containsExactly(entry("j",1)));
    check("map containsAnyOf", () -> assertThat(Map.of("k",1)).containsAnyOf(entry("j",1)));
    check("optional contains", () -> assertThat(Optional.of("a")).contains("b"));
    check("iterable contains", () -> assertThat((Iterable<Integer>) List.of(1,2)).contains(3));
  }
}
