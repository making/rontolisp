import java.util.*;

void main() {
    List<Integer> l = new ArrayList<>(List.of(3, 1, 2));
    Iterator<Integer> i = l.iterator();
    while (i.hasNext()) {
        if (i.next() == 1) {
            i.remove();
        }
    }
    IO.println(l);
}
