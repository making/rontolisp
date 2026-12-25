import java.util.*;
public class Ring {
    // which elements a deque's iterator still gives after one change part-way
    static String rest(Iterator<Integer> it) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            try { if (!it.hasNext()) { out.append("."); break; } out.append(it.next()).append(' '); }
            catch (RuntimeException e) { out.append(e.getClass().getSimpleName()); break; }
        }
        return out.toString();
    }
    static ArrayDeque<Integer> made(int n, int turn) {
        ArrayDeque<Integer> d = new ArrayDeque<>();
        for (int i = 0; i < turn; i++) { d.addLast(-1); }
        for (int i = 0; i < turn; i++) { d.pollFirst(); }
        for (int i = 0; i < n; i++) d.addLast(i);
        return d;
    }
    public static void main(String[] args) {
        for (int n : new int[] {1, 2, 3, 4, 5, 6, 7, 10}) {
            for (int back = 0; back < 2; back++) for (int read = 0; read <= Math.min(n, 6); read++) for (int k = 0; k < n; k++) {
                ArrayDeque<Integer> d = made(n, n == 5 ? 13 : 0);
                Iterator<Integer> it = back == 0 ? d.iterator() : d.descendingIterator();
                for (int i = 0; i < read; i++) it.next();
                d.remove((Object) k);
                System.out.println("remove n" + n + (back == 0 ? " fwd" : " bwd") + " read" + read + " k" + k + ": " + rest(it) + " " + d);
            }
        }
        for (int n : new int[] {3, 10, 15, 16, 17, 20}) for (int back = 0; back < 2; back++) for (int kind = 0; kind < 8; kind++) {
            ArrayDeque<Integer> d = made(n, n == 10 ? 9 : 0);
            Iterator<Integer> it = back == 0 ? d.iterator() : d.descendingIterator();
            it.next(); it.next();
            switch (kind) {
                case 0 -> d.pollFirst();
                case 1 -> d.pollLast();
                case 2 -> d.addFirst(100);
                case 3 -> d.addLast(100);
                case 4 -> { for (int i = 0; i < 12; i++) d.addLast(100 + i); }
                case 5 -> { for (int i = 0; i < 12; i++) d.addFirst(100 + i); }
                case 6 -> d.clear();
                default -> { d.pollFirst(); d.pollFirst(); d.pollFirst(); }
            }
            String r = rest(it);
            String m = ""; try { if (kind < 6) { it.remove(); m = "ok"; } } catch (RuntimeException e) { m = e.getClass().getSimpleName(); }
            System.out.println("change n" + n + (back == 0 ? " fwd" : " bwd") + " kind" + kind + ": " + r + " " + m + " " + d);
        }
        for (int n : new int[] {3, 6, 10}) for (int back = 0; back < 2; back++) for (int mask = 1; mask < (1 << Math.min(n, 6)); mask += n == 3 ? 1 : 5) {
            ArrayDeque<Integer> d = made(n, n == 6 ? 14 : 0);
            Iterator<Integer> it = back == 0 ? d.iterator() : d.descendingIterator();
            StringBuilder out = new StringBuilder();
            for (int i = 0; it.hasNext(); i++) { out.append(it.next()).append(' '); if ((mask >> (i % 6) & 1) == 1) { it.remove(); try { it.remove(); out.append("twice "); } catch (IllegalStateException e) { out.append("x "); } } }
            System.out.println("own n" + n + (back == 0 ? " fwd" : " bwd") + " mask" + mask + ": " + out + d);
        }
        ArrayDeque<Integer> d = made(3, 0);
        for (int x : d) { d.addLast(x + 10); }
        System.out.println(d);
        for (int x : d) { System.out.print(x + " "); d.poll(); }
        System.out.println(d);
        d = made(4, 0);
        try { for (Integer x : d) { System.out.print(x + " "); if (x == 1) d.remove(x); } } catch (ConcurrentModificationException e) { System.out.print("CME"); }
        System.out.println(d);
        d = made(5, 0);
        Iterator<Integer> it = d.iterator();
        it.next(); d.pollFirst(); 
        try { it.forEachRemaining(x -> System.out.print(x + ",")); } catch (RuntimeException e) { System.out.print(e); }
        System.out.println(d);
        it = d.iterator(); it.next(); d.clear();
        try { it.forEachRemaining(x -> System.out.print(x + ",")); } catch (RuntimeException e) { System.out.print(e); }
        System.out.println(d);
        ArrayDeque<Integer> c = made(5, 0);
        try { c.forEach(x -> { System.out.print(x + ","); c.addLast(x); }); } catch (RuntimeException e) { System.out.print(e); }
        System.out.println(c);
        ArrayDeque<Integer> g = made(5, 0);
        try { g.forEach(x -> { System.out.print(x + ","); g.pollFirst(); }); } catch (RuntimeException e) { System.out.print(e); }
        System.out.println(g);
    }
}
