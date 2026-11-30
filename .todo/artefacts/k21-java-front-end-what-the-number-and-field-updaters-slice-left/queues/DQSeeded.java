import java.util.*;
import java.util.concurrent.*;

// A DelayQueue against a PriorityQueue under the same seeded operations, the delays told
// by a clock of the program's own: the text, the array and the walk after each, what
// poll, peek, drainTo and remove answer; whether the two ever differ.
public class DQSeeded {
    static long now;

    static final class Item implements Delayed {
        final long due;
        final int id;

        Item(long due, int id) {
            this.due = due;
            this.id = id;
        }

        public long getDelay(TimeUnit unit) {
            return unit.convert(due - now, TimeUnit.NANOSECONDS);
        }

        public int compareTo(Delayed o) {
            return Long.compare(due, ((Item) o).due);
        }

        public String toString() {
            return due + "/" + id;
        }
    }

    public static void main(String[] args) {
        int differ = 0;
        int steps = 0;
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            now = 0;
            DelayQueue<Item> d = new DelayQueue<>();
            PriorityQueue<Item> q = new PriorityQueue<>();
            int ids = 0;
            for (int step = 0; step < 120; step++) {
                int op = r.nextInt(12);
                int v = r.nextInt(8);
                String x;
                String y;
                switch (op) {
                    case 0, 1, 2, 3 -> { Item item = new Item(now + v - 2, ids++); d.offer(item); q.offer(item); x = ""; y = ""; }
                    case 4 -> {
                        x = String.valueOf(d.poll());
                        Item head = q.peek();
                        y = String.valueOf(head != null && head.getDelay(TimeUnit.NANOSECONDS) <= 0 ? q.poll() : null);
                    }
                    case 5 -> { now += v; x = ""; y = ""; }
                    case 6 -> {
                        Item any = q.isEmpty() ? new Item(0, -1) : q.toArray(new Item[0])[v % q.size()];
                        x = String.valueOf(d.remove(any)); y = String.valueOf(q.remove(any));
                    }
                    case 7 -> {
                        StringBuilder ds = new StringBuilder();
                        for (Iterator<Item> it = d.iterator(); it.hasNext();) { ds.append(it.next()).append(' '); }
                        StringBuilder qs = new StringBuilder();
                        for (Iterator<Item> it = q.iterator(); it.hasNext();) { qs.append(it.next()).append(' '); }
                        x = ds.toString(); y = qs.toString();
                    }
                    case 8 -> {
                        List<Item> dl = new ArrayList<>();
                        int n = d.drainTo(dl, v);
                        List<Item> ql = new ArrayList<>();
                        while (ql.size() < v && !q.isEmpty() && q.peek().getDelay(TimeUnit.NANOSECONDS) <= 0) { ql.add(q.poll()); }
                        x = n + " " + dl; y = ql.size() + " " + ql;
                    }
                    case 9 -> { x = String.valueOf(d.peek()); y = String.valueOf(q.peek()); }
                    case 10 -> { x = d.size() + ""; y = q.size() + ""; }
                    default -> {
                        List<Item> dl = new ArrayList<>();
                        d.drainTo(dl);
                        List<Item> ql = new ArrayList<>();
                        while (!q.isEmpty() && q.peek().getDelay(TimeUnit.NANOSECONDS) <= 0) { ql.add(q.poll()); }
                        x = dl.toString(); y = ql.toString();
                    }
                }
                steps++;
                String dt = d + " " + Arrays.toString(d.toArray()) + " " + x;
                String qt = q + " " + Arrays.toString(q.toArray()) + " " + y;
                if (!dt.equals(qt)) {
                    differ++;
                    if (differ < 10) {
                        System.out.println("seed " + seed + " step " + step + " op " + op + ": " + dt + " | " + qt);
                    }
                    break;
                }
            }
        }
        System.out.println("steps " + steps + " differ " + differ);
    }
}
