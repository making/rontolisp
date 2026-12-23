import java.util.*;
import java.util.stream.*;

// The natural order, a part of an array, List.sort, Collections.sort and Stream.sorted; and an
// order that contradicts itself: what a JDK throws and when.
public class SortSeq3 {

    static StringBuilder log = new StringBuilder();

    static final class Own implements Comparable<Own> {
        final int key;
        final int id;

        Own(int key, int id) {
            this.key = key;
            this.id = id;
        }

        public int compareTo(Own o) {
            log.append(id).append(':').append(o.id).append(' ');
            return Integer.compare(key, o.key);
        }
    }

    static Own[] own(SortSeq.Item[] a) {
        Own[] b = new Own[a.length];
        for (int i = 0; i < b.length; i++) b[i] = new Own(a[i].key(), a[i].id());
        return b;
    }

    static String taken() {
        String s = log.toString();
        log.setLength(0);
        return s;
    }

    static int natural(int rounds) {
        int differ = 0;
        for (int round = 0; round < rounds; round++) {
            Random r = new Random(round);
            Own[] a = own(SortSeq.make(r, 1 + r.nextInt(600), round % 9));
            Own[] b = a.clone(), d = a.clone(), e = a.clone(), f = a.clone();
            Arrays.sort(a);
            String jdk = taken();
            Cand.sort(b, 0, b.length, null);
            String mine = taken();
            List<Own> l = new ArrayList<>(Arrays.asList(d));
            l.sort(null);
            String list = taken();
            Collections.sort(new LinkedList<>(Arrays.asList(e)));
            String linked = taken();
            Stream.of(f).sorted().toList();
            String stream = taken();
            if (!jdk.equals(mine) || !jdk.equals(list) || !jdk.equals(linked) || !jdk.equals(stream)) differ++;
        }
        return differ;
    }

    static int part(int rounds) {
        int differ = 0;
        for (int round = 0; round < rounds; round++) {
            Random r = new Random(round);
            SortSeq.Item[] a = SortSeq.make(r, 1 + r.nextInt(600), round % 9);
            SortSeq.Item[] b = a.clone();
            int from = r.nextInt(a.length), to = from + r.nextInt(a.length - from + 1);
            SortSeq.Log jdk = new SortSeq.Log(), mine = new SortSeq.Log();
            Arrays.sort(a, from, to, jdk);
            Cand.sort(b, from, to, mine);
            if (jdk.calls != mine.calls || jdk.hash != mine.hash || !Arrays.equals(a, b)) differ++;
        }
        return differ;
    }

    static String[] contradicting(int rounds, int kind) {
        int differ = 0, thrown = 0, mineThrown = 0, order = 0;
        String words = "";
        for (int round = 0; round < rounds; round++) {
            Random r = new Random(round);
            SortSeq.Item[] a = SortSeq.make(r, 1 + r.nextInt(3000), round % 9);
            SortSeq.Item[] b = a.clone();
            StringBuilder jdk = new StringBuilder(), mine = new StringBuilder();
            boolean t1 = false, t2 = false;
            try {
                Arrays.sort(a, wrong(jdk, kind, round));
            }
            catch (IllegalArgumentException e) {
                t1 = true;
                words = e.toString();
            }
            try {
                Cand.sort(b, 0, b.length, wrong(mine, kind, round));
            }
            catch (IllegalArgumentException e) {
                t2 = true;
            }
            if (t1) thrown++;
            if (t2) mineThrown++;
            if (!jdk.toString().equals(mine.toString()) || t1 != t2) differ++;
            else if (!Arrays.equals(a, b)) order++;
        }
        return new String[] {"kind " + kind + " differ " + differ + " thrown " + thrown + " mine " + mineThrown + " other order " + order, words};
    }

    static Comparator<SortSeq.Item> wrong(StringBuilder log, int kind, int seed) {
        return (x, y) -> {
            log.append(x.id()).append(':').append(y.id()).append(' ');
            switch (kind) {
                case 0: { // an answer of its own for each pair
                    int h = x.id() * 31 + y.id() * 17 + seed;
                    h ^= h >>> 7;
                    return (h * 0x9E3779B9 >>> 30) - 1;
                }
                case 1: // never equal, never less but for one way
                    return x.key() > y.key() ? 1 : -1;
                case 2:
                    return x.key() > y.key() ? 1 : 0;
                default: // overflows
                    return x.key() * 0x7fffff - y.key() * 0x7fffff;
            }
        };
    }

    public static void main(String[] args) {
        System.out.println("natural differ " + natural(2000));
        System.out.println("part differ " + part(4000));
        for (int k = 0; k < 4; k++) System.out.println(Arrays.toString(contradicting(3000, k)));
    }
}
