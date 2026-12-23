import java.util.*;

void main() {
    List<Integer> l = Arrays.asList(3, 1, 2);
    Collections.sort(l);
    IO.println(l);
    List<Integer> m = new ArrayList<>(l);
    m.removeIf(x -> x > 2);
    IO.println(m);
}
