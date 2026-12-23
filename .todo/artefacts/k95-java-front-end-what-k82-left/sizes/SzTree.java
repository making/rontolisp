import java.util.*;

void main() {
    Map<String, Integer> m = new TreeMap<>();
    for (int i = 0; i < 40; i++) {
        m.put("n" + (i * 7 % 41), i);
    }
    m.remove("n7");
    for (Map.Entry<String, Integer> e : m.entrySet()) {
        IO.println(e.getKey() + " " + e.getValue());
    }
}
