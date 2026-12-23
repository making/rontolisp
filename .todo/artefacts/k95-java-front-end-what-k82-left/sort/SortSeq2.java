import java.util.*;

// What SortSeq's shapes do not tell apart: the invariant asked of the fourth run, and how low
// the count that starts the galloping falls.
public class SortSeq2 {

    static SortSeq.Item[] runs(int... lengths) {
        int n = 0;
        for (int l : lengths) n += l;
        SortSeq.Item[] a = new SortSeq.Item[n];
        int i = 0;
        for (int l : lengths) {
            for (int j = 0; j < l; j++, i++) a[i] = new SortSeq.Item(j * 7 % 1000003 + (l % 5), i);
        }
        return a;
    }

    static boolean same(SortSeq.Item[] a) {
        SortSeq.Item[] b = a.clone();
        SortSeq.Log jdk = new SortSeq.Log(), mine = new SortSeq.Log();
        Arrays.sort(a, jdk);
        Cand.sort(b, 0, b.length, mine);
        if (!Arrays.equals(a, b)) System.out.println("WRONG ORDER");
        return jdk.calls == mine.calls && jdk.hash == mine.hash;
    }

    static int four(int rounds) {
        int differ = 0;
        for (int round = 0; round < rounds; round++) {
            Random r = new Random(round);
            int[] l = new int[3 + r.nextInt(12)];
            for (int i = 0; i < l.length; i++) l[i] = 40 + r.nextInt(r.nextInt(3) == 0 ? 2000 : 300);
            if (!same(runs(l))) differ++;
        }
        return differ;
    }

    // lumps longer than the gallop's least, over many merges
    static int lumps(int rounds) {
        int differ = 0;
        for (int round = 0; round < rounds; round++) {
            Random r = new Random(round);
            int n = 200 + r.nextInt(6000);
            int lump = 8 + r.nextInt(60);
            int parts = 2 + r.nextInt(9);
            SortSeq.Item[] a = new SortSeq.Item[n];
            int part = n / parts + 1;
            for (int i = 0; i < n; i++) {
                int p = i / part, at = i % part;
                int key = (at / lump * parts + p) * lump + at % lump;
                if (r.nextInt(200) == 0) key += r.nextInt(200) - 100;
                a[i] = new SortSeq.Item(key, i);
            }
            if (!same(a)) differ++;
        }
        return differ;
    }

    public static void main(String[] args) {
        System.out.println("120 80 25 20 30 (times 40): " + same(runs(4800, 3200, 1000, 800, 1200)));
        for (boolean f : new boolean[] {false, true}) { Cand.FOUR = f; System.out.println("four " + f + ": " + four(4000) + " " + same(runs(4800, 3200, 1000, 800, 1200))); }
        for (boolean f : new boolean[] {false, true}) { Cand.FLOOR_ONE = f; System.out.println("floor " + f + ": " + lumps(4000)); }
        Cand.FLOOR_ONE = true;
        for (int p : new int[] {1, 2, 3}) { Cand.PENALTY = p; System.out.println("penalty " + p + ": " + lumps(4000)); }
    }
}
