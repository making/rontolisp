import java.util.*;
import java.util.concurrent.*;

// What the constructor of a collection refuses, and when: a null among the elements at
// each place, alone, an element that is no Comparable alone and beside others; the same
// asked of a PriorityQueue; addAll's refusals and what it leaves.
public class PBQMade {
    static String tried(java.util.function.Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getName(); }
    }

    public static void main(String[] args) {
        List<List<Object>> made = new ArrayList<>();
        made.add(Arrays.asList((Object) null));
        made.add(Arrays.asList(1, null));
        made.add(Arrays.asList(null, 1));
        made.add(Arrays.asList(1, 2, null));
        made.add(Arrays.asList(3, 2, 1, null));
        made.add(Arrays.asList(1, 2, 3, 4, null));
        made.add(Arrays.asList(new Object()));
        made.add(Arrays.asList(new Object(), 1));
        made.add(Arrays.asList(1, new Object()));
        made.add(Arrays.asList(1, 2, new Object()));
        for (List<Object> l : made) {
            String shown = l.toString().replaceAll("java.lang.Object@[0-9a-f]+", "o");
            System.out.println(shown + " pbq " + tried(() -> new PriorityBlockingQueue<>(l).size()) + " pq " + tried(() -> new PriorityQueue<>(l).size()));
        }
        PriorityBlockingQueue<Object> b = new PriorityBlockingQueue<>();
        b.add(5);
        System.out.println(tried(() -> b.addAll(Arrays.asList(3, null, 1))) + " " + b);
        System.out.println(tried(() -> b.addAll(b)) + " " + b);
        System.out.println(tried(() -> b.addAll(Arrays.asList(4, "x", 2))) + " " + b);
        PriorityQueue<Object> q = new PriorityQueue<>();
        q.add(5);
        System.out.println(tried(() -> q.addAll(Arrays.asList(3, null, 1))) + " " + q);
        System.out.println(tried(() -> q.addAll(q)) + " " + q);
    }
}
