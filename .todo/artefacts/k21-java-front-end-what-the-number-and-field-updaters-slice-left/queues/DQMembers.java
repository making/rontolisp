import java.util.*;
import java.util.concurrent.*;

// The members of a DelayQueue beside the heap's order: which getDelay calls each makes,
// remove() and element() of a head not due, the iterator and its remove, the refusals,
// the capacity, the spliterator; a take that waits for the head's delay, one woken by an
// element due sooner, a poll whose limit ends first.
public class DQMembers {
    static long now;
    static final List<String> asked = new ArrayList<>();

    static String tried(java.util.function.Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }

    static final class Item implements Delayed {
        final long due;
        final String name;

        Item(long due, String name) {
            this.due = due;
            this.name = name;
        }

        public long getDelay(TimeUnit unit) {
            asked.add(name + ":" + unit);
            return unit.convert(due - now, TimeUnit.NANOSECONDS);
        }

        public int compareTo(Delayed o) {
            return Long.compare(due, ((Item) o).due);
        }

        public String toString() {
            return name;
        }
    }

    static String calls() {
        String s = asked.toString();
        asked.clear();
        return s;
    }

    // a delay on the clock of the host
    static final class Timed implements Delayed {
        final long at;
        final String name;

        Timed(long millis, String name) {
            this.at = System.nanoTime() + millis * 1_000_000L;
            this.name = name;
        }

        public long getDelay(TimeUnit unit) {
            return unit.convert(at - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        public int compareTo(Delayed o) {
            return Long.compare(at, ((Timed) o).at);
        }

        public String toString() {
            return name;
        }
    }

    public static void main(String[] args) throws Exception {
        DelayQueue<Item> d = new DelayQueue<>();
        Item a = new Item(5, "a");
        Item b = new Item(2, "b");
        Item c = new Item(9, "c");
        d.add(a);
        d.offer(b);
        d.put(c);
        System.out.println(d + " " + calls());
        System.out.println(d.peek() + " " + calls());
        System.out.println(d.poll() + " " + calls());
        System.out.println(tried(() -> d.remove()) + " " + calls());
        System.out.println(tried(() -> d.element()) + " " + calls());
        System.out.println(d.size() + " " + d.remainingCapacity() + " " + d.isEmpty() + " " + calls());
        now = 3;
        System.out.println(d.poll() + " " + calls());
        now = 10;
        List<Item> drained = new ArrayList<>();
        System.out.println(d.drainTo(drained, 1) + " " + drained + " " + calls());
        d.add(b);
        now = 4;
        System.out.println(d.drainTo(drained) + " " + drained + " " + d + " " + calls());
        System.out.println(d.drainTo(drained, 0) + " " + d.drainTo(drained, -1) + " " + calls());
        now = 100;
        System.out.println(tried(() -> d.remove()) + " " + calls());
        System.out.println(tried(() -> d.remove()) + " " + tried(() -> d.element()) + " " + calls());
        now = 0;
        // the iterator
        Item e = new Item(1, "e");
        Item f = new Item(7, "f");
        Item g = new Item(3, "g");
        d.addAll(List.of(e, f, g));
        Iterator<Item> it = d.iterator();
        d.add(new Item(0, "h"));
        d.remove(g);
        StringBuilder walked = new StringBuilder();
        while (it.hasNext()) {
            Item x = it.next();
            walked.append(x).append(' ');
            if (x == f || x == g) {
                it.remove();
            }
        }
        System.out.println("walked " + walked + "-> " + d + " " + calls());
        System.out.println(tried(() -> { Iterator<Item> i = d.iterator(); i.remove(); return "x"; }));
        System.out.println(tried(() -> { Iterator<Item> i = d.iterator(); i.next(); i.remove(); i.remove(); return "x"; }));
        System.out.println(tried(() -> new DelayQueue<Item>().iterator().next()));
        System.out.println(tried(() -> d.offer(null)) + " " + tried(() -> d.add(null)) + " " + tried(() -> { d.put(null); return "x"; }));
        System.out.println(tried(() -> d.drainTo(d)) + " " + tried(() -> d.drainTo(null)) + " " + tried(() -> d.drainTo(null, 0)));
        System.out.println(tried(() -> new DelayQueue<Item>(Arrays.asList(a, null))) + " " + new DelayQueue<>(List.of(c, a, b)) + " " + calls());
        Item[] small = new Item[0];
        Item[] large = {c, c, c, c, c};
        System.out.println(Arrays.toString(d.toArray(small)) + " " + Arrays.toString(d.toArray(large)) + " " + d.getClass().getName());
        Spliterator<Item> sp = d.spliterator();
        System.out.println(sp.characteristics() + " " + sp.estimateSize() + " " + calls());
        System.out.println(d.contains(e) + " " + d.contains(null) + " " + d.remove(null) + " " + d.remove(new Item(1, "e")) + " " + calls());
        d.clear();
        System.out.println(d + " " + d.size() + " " + d.poll() + " " + d.peek() + " " + calls());
        // waiting on the host's clock
        DelayQueue<Timed> timed = new DelayQueue<>();
        long start = System.nanoTime();
        timed.add(new Timed(60, "sixty"));
        System.out.println(timed.poll() + " " + timed.poll(10, TimeUnit.MILLISECONDS));
        Timed took = timed.take();
        long waited = (System.nanoTime() - start) / 1_000_000;
        System.out.println(took + " " + (waited >= 60));
        timed.add(new Timed(60_000, "minute"));
        CountDownLatch ready = new CountDownLatch(1);
        Thread taker = new Thread(() -> {
            try {
                ready.countDown();
                System.out.println("took " + timed.take() + " " + timed.size());
            } catch (InterruptedException ex) {
                System.out.println("interrupted");
            }
        });
        taker.start();
        ready.await();
        while (taker.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);
        }
        timed.put(new Timed(0, "now"));
        taker.join();
        Thread waiter = new Thread(() -> {
            try {
                timed.take();
                System.out.println("took");
            } catch (InterruptedException ex) {
                System.out.println("interrupted " + timed.size());
            }
        });
        waiter.start();
        while (waiter.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);
        }
        waiter.interrupt();
        waiter.join();
        System.out.println(timed.poll(20, TimeUnit.MILLISECONDS) + " " + timed.size());
        timed.clear();
        Thread empty = new Thread(() -> {
            try {
                System.out.println("took " + timed.take());
            } catch (InterruptedException ex) {
                System.out.println("interrupted");
            }
        });
        empty.start();
        while (empty.getState() != Thread.State.WAITING) {
            Thread.sleep(1);
        }
        timed.offer(new Timed(0, "later"), 1, TimeUnit.SECONDS);
        empty.join();
    }
}
