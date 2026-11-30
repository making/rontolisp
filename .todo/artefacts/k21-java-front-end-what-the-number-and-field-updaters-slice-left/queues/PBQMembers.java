import java.util.*;
import java.util.concurrent.*;

// The members of a PriorityBlockingQueue beside the heap's order: the iterator over what
// there was, its remove; the constructors' orders and comparators; the refusals; the
// capacity; the spliterator; a take that waits for a put.
public class PBQMembers {
    static String tried(java.util.function.Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }

    record Box(int v, String tag) implements Comparable<Box> {
        public int compareTo(Box o) { return Integer.compare(v, o.v); }
        public boolean equals(Object o) { return o instanceof Box b && b.v == v; }
        public int hashCode() { return v; }
        public String toString() { return v + tag; }
    }

    public static void main(String[] args) throws Exception {
        PriorityBlockingQueue<Integer> q = new PriorityBlockingQueue<>();
        for (int v : new int[] {5, 3, 8, 1, 9, 2}) {
            q.add(v);
        }
        Iterator<Integer> it = q.iterator();
        q.add(0);
        q.poll();
        StringBuilder walked = new StringBuilder();
        while (it.hasNext()) {
            int e = it.next();
            walked.append(e).append(' ');
            if (e == 8 || e == 1) {
                it.remove();
            }
        }
        System.out.println("walked " + walked + "-> " + q);
        System.out.println(tried(() -> { Iterator<Integer> i = q.iterator(); i.remove(); return "x"; }));
        System.out.println(tried(() -> { Iterator<Integer> i = q.iterator(); i.next(); i.remove(); i.remove(); return "x"; }));
        System.out.println(tried(() -> { Iterator<Integer> i = new PriorityBlockingQueue<Integer>().iterator(); return i.next(); }));
        // an equal element of another identity: which one remove takes
        PriorityBlockingQueue<Box> boxes = new PriorityBlockingQueue<>();
        Box a = new Box(1, "a");
        Box b = new Box(1, "b");
        Box c = new Box(2, "c");
        boxes.add(c);
        boxes.add(a);
        boxes.add(b);
        Iterator<Box> bi = boxes.iterator();
        System.out.println(boxes + " " + bi.next() + " " + bi.next());
        boxes.remove(a);
        boxes.add(new Box(1, "d"));
        System.out.println(boxes);
        bi.remove();
        System.out.println("after remove " + boxes + " " + bi.next());
        boxes.remove(new Box(1, "z"));
        System.out.println(boxes + " " + boxes.contains(new Box(2, "q")));
        // refusals
        System.out.println(tried(() -> new PriorityBlockingQueue<Integer>(0)));
        System.out.println(tried(() -> new PriorityBlockingQueue<Integer>(-1, null)));
        System.out.println(tried(() -> q.offer(null)));
        System.out.println(tried(() -> { q.put(null); return "x"; }));
        System.out.println(tried(() -> q.add(null)));
        PriorityBlockingQueue<Object> objects = new PriorityBlockingQueue<>();
        System.out.println(tried(() -> objects.add(new Object())));
        System.out.println(objects.size());
        objects.add("a");
        System.out.println(tried(() -> objects.add(1)));
        System.out.println(objects + " " + tried(() -> q.drainTo(q)) + " " + tried(() -> q.drainTo(null)) + " " + tried(() -> q.drainTo(new ArrayList<>(), 0)) + " " + tried(() -> q.drainTo(new ArrayList<>(), -1)));
        System.out.println(tried(() -> new PriorityBlockingQueue<Integer>(Arrays.asList(1, null, 2))));
        System.out.println(tried(() -> new PriorityBlockingQueue<Object>(List.of(new Object()))));
        System.out.println(tried(() -> new PriorityBlockingQueue<Object>(List.of(new Object(), new Object()))));
        System.out.println(tried(() -> new PriorityBlockingQueue<Object>(List.of("a", 1))));
        System.out.println(q.remainingCapacity() + " " + q.size() + " " + q.peek() + " " + q.isEmpty() + " " + q.getClass().getName());
        PriorityBlockingQueue<Integer> empty = new PriorityBlockingQueue<>();
        System.out.println(empty + " " + empty.peek() + " " + empty.poll() + " " + tried(() -> empty.element()) + " " + tried(() -> empty.remove()) + " " + Arrays.toString(empty.toArray()));
        System.out.println(empty.poll(10, TimeUnit.MILLISECONDS) + " " + empty.offer(4, 1, TimeUnit.DAYS) + " " + empty.poll(10, TimeUnit.MILLISECONDS));
        // constructors keeping an order
        Comparator<Integer> reverse = Comparator.reverseOrder();
        PriorityBlockingQueue<Integer> reversed = new PriorityBlockingQueue<>(3, reverse);
        reversed.addAll(List.of(1, 5, 2, 8, 3));
        PriorityBlockingQueue<Integer> copied = new PriorityBlockingQueue<>(reversed);
        System.out.println(reversed + " " + copied + " " + (copied.comparator() == reverse));
        PriorityQueue<Integer> pq = new PriorityQueue<>(reverse);
        pq.addAll(List.of(1, 5, 2, 8, 3));
        PriorityBlockingQueue<Integer> fromPq = new PriorityBlockingQueue<>(pq);
        System.out.println(pq + " " + fromPq + " " + fromPq.comparator());
        PriorityQueue<Integer> natural = new PriorityQueue<>(List.of(4, 2, 6));
        System.out.println(new PriorityBlockingQueue<>(natural) + " " + new PriorityBlockingQueue<>((Collection<Integer>) natural));
        SortedSet<Integer> set = new TreeSet<>(reverse);
        set.addAll(List.of(1, 5, 2));
        PriorityBlockingQueue<Integer> fromSet = new PriorityBlockingQueue<>(set);
        System.out.println(fromSet + " " + (fromSet.comparator() == reverse));
        PriorityBlockingQueue<Integer> fromSetPlain = new PriorityBlockingQueue<>(new TreeSet<>(List.of(3, 1, 2)));
        System.out.println(fromSetPlain + " " + fromSetPlain.comparator());
        // the array forms
        Integer[] small = new Integer[1];
        Integer[] large = {7, 7, 7, 7, 7, 7, 7, 7, 7, 7};
        System.out.println(Arrays.toString(q.toArray(small)) + " " + Arrays.toString(q.toArray(large)));
        Spliterator<Integer> sp = q.spliterator();
        System.out.println(sp.characteristics() + " " + sp.estimateSize() + " " + sp.hasCharacteristics(Spliterator.SIZED));
        StringBuilder streamed = new StringBuilder();
        q.stream().sorted().forEach(e -> streamed.append(e));
        System.out.println(streamed + " " + q.stream().count());
        System.out.println(q.contains(3) + " " + q.contains(null) + " " + q.remove(null) + " " + q.remove((Object) 99));
        q.clear();
        System.out.println(q + " " + q.size());
        // a take that waits for a put
        PriorityBlockingQueue<Integer> handed = new PriorityBlockingQueue<>();
        CountDownLatch waiting = new CountDownLatch(1);
        Thread taker = new Thread(() -> {
            try {
                waiting.countDown();
                System.out.println("took " + handed.take() + " " + handed.take());
            } catch (InterruptedException e) {
                System.out.println("interrupted");
            }
        });
        taker.start();
        waiting.await();
        while (taker.getState() != Thread.State.WAITING) {
            Thread.sleep(1);
        }
        handed.put(4);
        handed.offer(2, 5, TimeUnit.SECONDS);
        taker.join();
        Thread.currentThread().interrupt();
        System.out.println(tried(() -> { try { return handed.take(); } catch (InterruptedException e) { return "take interrupted"; } }));
        Thread.currentThread().interrupt();
        System.out.println(tried(() -> { try { return handed.poll(1, TimeUnit.SECONDS); } catch (InterruptedException e) { return "poll interrupted"; } }));
        Thread.currentThread().interrupt();
        handed.put(1);
        System.out.println(Thread.interrupted() + " " + handed);
        Thread.currentThread().interrupt();
        System.out.println(tried(() -> { try { return handed.take(); } catch (InterruptedException e) { return "take interrupted"; } }) + " " + Thread.interrupted());
    }
}
