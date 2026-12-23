import java.util.*;

void main() {
    Map<String, Integer> m = Map.of("a", 1, "b", 2);
    IO.println(m.get("a") + " " + m.containsKey("z"));
}
