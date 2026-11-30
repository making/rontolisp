import java.util.*;
import java.util.concurrent.*;

// One object put twice, and an equal one, in a PriorityBlockingQueue and a DelayQueue:
// which place an iterator's remove empties, against a PriorityQueue's removal of the
// first place holding the object itself.
public class SnapshotTwice {
    record Box(int v, String tag) implements Delayed {
        public int compareTo(Delayed o) { return Integer.compare(v, ((Box) o).v); }
        public long getDelay(TimeUnit unit) { return 0; }
        public boolean equals(Object o) { return o instanceof Box b && b.v == v; }
        public int hashCode() { return v; }
        public String toString() { return v + tag; }
    }

    public static void main(String[] args) {
        for (int seed = 0; seed < 6; seed++) {
            Random r = new Random(seed);
            Box twice = new Box(3, "t");
            List<Box> boxes = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                boxes.add(new Box(r.nextInt(6), "" + (char) ('a' + i)));
            }
            boxes.add(r.nextInt(9), twice);
            boxes.add(r.nextInt(10), twice);
            boxes.add(new Box(3, "e"));
            PriorityBlockingQueue<Box> b = new PriorityBlockingQueue<>();
            DelayQueue<Box> d = new DelayQueue<>();
            PriorityQueue<Box> q = new PriorityQueue<>();
            for (Box x : boxes) {
                b.add(x);
                d.add(x);
                q.add(x);
            }
            String before = b.toString();
            for (Iterator<Box> it = b.iterator(); it.hasNext();) {
                if (it.next() == twice) {
                    it.remove();
                    break;
                }
            }
            for (Iterator<Box> it = d.iterator(); it.hasNext();) {
                if (it.next() == twice) {
                    it.remove();
                    break;
                }
            }
            for (Iterator<Box> it = q.iterator(); it.hasNext();) {
                if (it.next() == twice) {
                    it.remove();
                    break;
                }
            }
            System.out.println(before + " -> " + b + " " + d + " " + q + " " + (b.toString().equals(q.toString()) && d.toString().equals(q.toString())));
        }
    }
}
