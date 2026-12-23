import java.util.*;

// A comparator that throws at some call: the array it leaves.
public class SortSeq4 {
    public static void main(String[] args) {
        int differ = 0, lost = 0;
        for (int round = 0; round < 4000; round++) {
            Random r = new Random(round);
            SortSeq.Item[] a = SortSeq.make(r, 2 + r.nextInt(600), round % 9);
            SortSeq.Item[] b = a.clone();
            int at = 1 + r.nextInt(a.length * 6);
            if (tried(a, at, true) != tried(b, at, false)) System.out.println("one threw");
            if (!Arrays.equals(a, b)) differ++;
            if (new HashSet<>(Arrays.asList(a)).size() != a.length) lost++;
        }
        System.out.println("another array left " + differ + ", with an element lost by a JDK " + lost);
    }

    static boolean tried(SortSeq.Item[] a, int at, boolean jdk) {
        int[] calls = {0};
        Comparator<SortSeq.Item> c = (x, y) -> {
            if (++calls[0] == at) throw new IllegalStateException();
            return Integer.compare(x.key(), y.key());
        };
        try {
            if (jdk) Arrays.sort(a, c);
            else Cand.sort(a, 0, a.length, c);
            return false;
        }
        catch (IllegalStateException e) {
            return true;
        }
    }
}
