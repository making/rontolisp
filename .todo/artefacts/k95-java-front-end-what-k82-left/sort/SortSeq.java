import java.util.*;

// Seeded arrays of many shapes sorted by a JDK and by the candidate, each call of the
// comparator noted (which element beside which): how many sequences differ.
public class SortSeq {

    record Item(int key, int id) {
    }

    static final class Log implements Comparator<Item> {
        long hash = 1469598103934665603L;
        int calls;
        StringBuilder text;

        public int compare(Item x, Item y) {
            calls++;
            hash = (hash ^ (x.id * 1000003L + y.id)) * 1099511628211L;
            if (text != null && text.length() < 100000) {
                text.append(x.id).append(':').append(y.id).append(' ');
            }
            return Integer.compare(x.key, y.key);
        }
    }

    static Item[] make(Random r, int n, int shape) {
        Item[] a = new Item[n];
        int[] k = new int[n];
        int range = 1 + r.nextInt(r.nextBoolean() ? 5 : 2 * n + 1);
        switch (shape) {
            case 0 -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(); }
            case 1 -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(range); }
            case 2 -> { for (int i = 0; i < n; i++) k[i] = i; }
            case 3 -> { for (int i = 0; i < n; i++) k[i] = -i; }
            case 4 -> { // runs of random lengths, up and down
                int i = 0;
                while (i < n) {
                    int len = 1 + r.nextInt(r.nextInt(4) == 0 ? n : 1 + n / 8 + 40);
                    int start = r.nextInt(n + 1);
                    int step = r.nextInt(4) - 1;
                    for (int j = 0; j < len && i < n; j++) k[i++] = start + step * j;
                }
            }
            case 5 -> { // sorted, with a few exchanged
                for (int i = 0; i < n; i++) k[i] = i;
                for (int j = 0; j < 3; j++) { int x = r.nextInt(n), y = r.nextInt(n); int t = k[x]; k[x] = k[y]; k[y] = t; }
            }
            case 6 -> { // sorted, with random at the end
                for (int i = 0; i < n; i++) k[i] = i < n - 10 ? i : r.nextInt(n);
            }
            case 7 -> { // clustered blocks
                int block = 1 + r.nextInt(60);
                for (int i = 0; i < n; i++) k[i] = (i / block) % (2 + range % 5) * 100000 + i % block + r.nextInt(3);
            }
            default -> { // two sorted halves whose elements interleave in lumps
                int half = n / 2;
                int v = 0;
                int[] l = new int[n];
                for (int i = 0; i < n; i++) l[i] = i;
                int p = 0, q = half;
                boolean left = true;
                while (p < half || q < n) {
                    int lump = 1 + r.nextInt(r.nextInt(3) == 0 ? 40 : 4);
                    for (int j = 0; j < lump; j++) {
                        if (left && p < half) k[p++] = v++;
                        else if (!left && q < n) k[q++] = v++;
                    }
                    left = !left;
                }
            }
        }
        for (int i = 0; i < n; i++) a[i] = new Item(k[i], i);
        return a;
    }

    static int diff(int rounds, int most, boolean show) {
        int differ = 0;
        for (int round = 0; round < rounds; round++) {
            Random r = new Random(round);
            int n = 1 + r.nextInt(r.nextInt(3) == 0 ? most : Math.min(most, 100));
            Item[] a = make(r, n, round % 9);
            Item[] b = a.clone();
            Log jdk = new Log(), mine = new Log();
            Arrays.sort(a, jdk);
            Cand.sort(b, 0, n, mine);
            if (!Arrays.equals(a, b)) System.out.println("WRONG ORDER round " + round + " n " + n);
            if (jdk.calls != mine.calls || jdk.hash != mine.hash) {
                differ++;
                if (show && differ <= 3) {
                    System.out.println("round " + round + " n " + n + " shape " + round % 9 + " calls " + jdk.calls + " " + mine.calls);
                }
            }
        }
        return differ;
    }

    public static void main(String[] args) {
        System.out.println("as set: " + diff(9000, 3000, true));
        for (int least : new int[] {16, 32, 64}) { Cand.LEAST = least; System.out.println("least " + least + ": " + diff(2000, 3000, false)); }
        Cand.LEAST = 32;
        for (int g : new int[] {6, 7, 8}) { Cand.GALLOP = g; System.out.println("gallop " + g + ": " + diff(2000, 3000, false)); }
        Cand.GALLOP = 7;
        for (int g : new int[] {0, 1, 2, 3}) { Cand.PENALTY = g; System.out.println("penalty " + g + ": " + diff(2000, 3000, false)); }
        Cand.PENALTY = 2;
        for (boolean f : new boolean[] {false, true}) { Cand.FOUR = f; System.out.println("four " + f + ": " + diff(9000, 6000, false)); }
        for (boolean f : new boolean[] {false, true}) { Cand.FLOOR_ONE = f; System.out.println("floor " + f + ": " + diff(9000, 6000, false)); }
    }
}
