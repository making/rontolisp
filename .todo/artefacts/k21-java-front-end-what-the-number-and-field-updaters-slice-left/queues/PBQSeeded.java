import java.util.*;
import java.util.concurrent.*;

// A PriorityBlockingQueue against a PriorityQueue under the same seeded operations: the
// text, the array and the walk after each, the elements drained; whether the two ever
// differ. Elements of few values, so that equal ones meet.
public class PBQSeeded {
    public static void main(String[] args) {
        int differ = 0;
        int steps = 0;
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            Comparator<Integer> order = seed % 3 == 0 ? Comparator.reverseOrder() : null;
            PriorityBlockingQueue<Integer> b = order == null ? new PriorityBlockingQueue<>() : new PriorityBlockingQueue<>(11, order);
            PriorityQueue<Integer> q = order == null ? new PriorityQueue<>() : new PriorityQueue<>(order);
            for (int step = 0; step < 120; step++) {
                int op = r.nextInt(12);
                int v = r.nextInt(8);
                String x;
                String y;
                switch (op) {
                    case 0, 1, 2, 3 -> { b.offer(v); q.offer(v); x = ""; y = ""; }
                    case 4 -> { x = String.valueOf(b.poll()); y = String.valueOf(q.poll()); }
                    case 5 -> { x = String.valueOf(b.remove((Object) v)); y = String.valueOf(q.remove((Object) v)); }
                    case 6 -> { x = String.valueOf(b.removeIf(e -> e == v)); y = String.valueOf(q.removeIf(e -> e == v)); }
                    case 7 -> {
                        StringBuilder bs = new StringBuilder();
                        for (Iterator<Integer> it = b.iterator(); it.hasNext();) { int e = it.next(); bs.append(e); if (e == v) { it.remove(); } }
                        StringBuilder qs = new StringBuilder();
                        for (Iterator<Integer> it = q.iterator(); it.hasNext();) { int e = it.next(); qs.append(e); if (e == v) { it.remove(); } }
                        x = bs.toString(); y = qs.toString();
                    }
                    case 8 -> {
                        List<Integer> bl = new ArrayList<>();
                        b.drainTo(bl, v);
                        List<Integer> ql = new ArrayList<>();
                        for (int i = 0; i < v && !q.isEmpty(); i++) { ql.add(q.poll()); }
                        x = bl.toString(); y = ql.toString();
                    }
                    case 9 -> { List<Integer> l = List.of(v, 7 - v, v / 2); b.addAll(l); q.addAll(l); x = ""; y = ""; }
                    case 10 -> { x = String.valueOf(b.peek()); y = String.valueOf(q.peek()); }
                    default -> { x = String.valueOf(b.removeAll(List.of(v))); y = String.valueOf(q.removeAll(List.of(v))); }
                }
                steps++;
                String bt = b + " " + Arrays.toString(b.toArray()) + " " + x;
                String qt = q + " " + Arrays.toString(q.toArray()) + " " + y;
                if (!bt.equals(qt)) {
                    differ++;
                    if (differ < 10) {
                        System.out.println("seed " + seed + " step " + step + " op " + op + ": " + bt + " | " + qt);
                    }
                    break;
                }
            }
        }
        System.out.println("steps " + steps + " differ " + differ);
        // made of collections
        List<Integer> list = List.of(5, 1, 4, 1, 3, 9, 2, 6);
        System.out.println(new PriorityBlockingQueue<>(list) + " " + new PriorityQueue<>(list));
        TreeSet<Integer> sorted = new TreeSet<>(Comparator.reverseOrder());
        sorted.addAll(list);
        PriorityBlockingQueue<Integer> fromSorted = new PriorityBlockingQueue<>(sorted);
        System.out.println(fromSorted + " " + new PriorityQueue<>(sorted) + " " + fromSorted.comparator());
        PriorityQueue<Integer> pq = new PriorityQueue<>(Comparator.reverseOrder());
        pq.addAll(list);
        PriorityBlockingQueue<Integer> fromPq = new PriorityBlockingQueue<>(pq);
        System.out.println(fromPq + " " + pq + " " + (fromPq.comparator() == pq.comparator()));
        PriorityBlockingQueue<Integer> fromPbq = new PriorityBlockingQueue<>(fromPq);
        System.out.println(fromPbq + " " + (fromPbq.comparator() == pq.comparator()));
        fromPq.add(7);
        System.out.println(fromPq);
        ArrayDeque<Integer> deque = new ArrayDeque<>(list);
        System.out.println(new PriorityBlockingQueue<>(deque));
    }
}
