import java.util.*;

// SortSeq's shapes against the library's own sort (rontolisp.internal.Sorting compiled by javac).
public class SortLib {
    public static void main(String[] args) {
        int differ = 0, lost = 0, contra = 0, thrown = 0;
        for (int round = 0; round < 12000; round++) {
            Random r = new Random(round);
            int n = 1 + r.nextInt(r.nextInt(3) == 0 ? 6000 : 100);
            SortSeq.Item[] a = SortSeq.make(r, n, round % 9);
            SortSeq.Item[] b = a.clone(), a2 = a.clone(), b2 = a.clone();
            int from = round % 5 == 0 ? r.nextInt(n) : 0, to = round % 5 == 0 ? from + r.nextInt(n - from + 1) : n;
            SortSeq.Log jdk = new SortSeq.Log(), mine = new SortSeq.Log();
            Arrays.sort(a, from, to, jdk);
            rontolisp.internal.Sorting.sort(b, from, to, mine);
            if (jdk.calls != mine.calls || jdk.hash != mine.hash || !Arrays.equals(a, b)) {
                if (differ++ < 3) System.out.println("round " + round + " n " + n + " calls " + jdk.calls + " " + mine.calls + " " + Arrays.equals(a, b));
            }
            // a comparator that throws, and one that contradicts itself
            int at = 1 + r.nextInt(n * 6);
            String x = tried(a2, at, true, round), y = tried(b2, at, false, round);
            if (!x.equals(y) || !Arrays.equals(a2, b2)) lost++;
            if (x.contains("contract")) thrown++;
        }
        System.out.println("differ " + differ + ", thrown or contradicting " + lost + " (contract " + thrown + ")");
    }

    static String tried(SortSeq.Item[] a, int at, boolean jdk, int seed) {
        int[] calls = {0};
        Comparator<SortSeq.Item> c = (x, y) -> {
            calls[0]++;
            if (seed % 2 == 0) {
                if (calls[0] == at) throw new IllegalStateException();
                return Integer.compare(x.key(), y.key());
            }
            int h = x.id() * 31 + y.id() * 17 + seed;
            h ^= h >>> 7;
            return seed % 4 == 1 ? (h * 0x9E3779B9 >>> 30) - 1 : x.key() > y.key() ? 1 : -1;
        };
        try {
            if (jdk) Arrays.sort(a, c);
            else rontolisp.internal.Sorting.sort(a, 0, a.length, c);
            return "" + calls[0];
        }
        catch (RuntimeException e) {
            return calls[0] + e.toString();
        }
    }
}
