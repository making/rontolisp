import java.util.*;

void main(String[] args) {
    Set<String> s = Set.of("a", "b", "c");
    IO.println(s.contains("b") + " " + s.contains("z") + " " + s.size());
}
