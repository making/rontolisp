// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package rontolisp.internal;

import java.util.Arrays;
import java.util.Comparator;

// The sort of objects: the adaptive merge sort Tim Peters's listsort.txt describes, what it
// leaves open settled by the pairs a JDK's comparator is asked about. In a program that can
// tell which pairs those are (Arrays.asked()).
public final class Sorting {

    // elements in order, from lo to hi: a part of the array, or a copy of one
    private static final class Run {

        final Object[] held;

        int lo;

        int hi;

        Run(Object[] held, int lo, int hi) {
            this.held = held;
            this.lo = lo;
            this.hi = hi;
        }

        int size() {
            return hi - lo;
        }
    }

    private final Object[] a;

    private final Comparator c;

    // how many elements in a row from one run start the galloping
    private int enough = 7;

    // the merge at hand: from the left or from the right, the run taken out of the array
    // and the one left in it
    private boolean up;

    private Run out;

    private Run in;

    private Sorting(Object[] a, Comparator c) {
        this.a = a;
        this.c = c;
    }

    public static void sort(Object[] a, int from, int to, Comparator c) {
        if (to - from > 1) {
            new Sorting(a, c).sort(from, to);
        }
    }

    private int order(Object x, Object y) {
        return c == null ? ((Comparable) x).compareTo(y) : c.compare(x, y);
    }

    private void sort(int from, int to) {
        int least = to - from;
        int odd = 0;
        while (least > 31) {
            odd |= least & 1;
            least >>= 1;
        }
        least += odd;
        // the runs' starts, and the end of the last
        int[] edges = new int[50];
        int last = 0;
        edges[0] = from;
        while (from < to) {
            from = run(from, to, Math.min(from + least, to));
            edges[++last] = from;
            // the lengths of the last four runs, z the last: x > y + z, y > z
            while (last > 1) {
                int z = edges[last] - edges[last - 1];
                int y = edges[last - 1] - edges[last - 2];
                int x = last > 2 ? edges[last - 2] - edges[last - 3] : Integer.MAX_VALUE;
                if (from < to && y > z && x - z > y && (last < 4 || edges[last - 3] - edges[last - 4] - y > x)) {
                    break;
                }
                int middle = x < z ? last - 2 : last - 1;
                merge(edges[middle - 1], edges[middle], edges[middle + 1]);
                edges[middle] = edges[middle + 1];
                edges[--last] = from;
            }
        }
    }

    // Puts the run starting at lo in order, up to least at least; its end.
    private int run(int lo, int hi, int least) {
        int end = lo + 1;
        if (end < hi) {
            boolean down = order(a[end], a[lo]) < 0;
            while (++end < hi && order(a[end], a[end - 1]) < 0 == down) {
            }
            if (down) {
                for (int i = lo, j = end - 1; i < j; i++, j--) {
                    Object held = a[i];
                    a[i] = a[j];
                    a[j] = held;
                }
            }
        }
        for (; end < least; end++) {
            Object moved = a[end];
            int at = place(moved, a, lo, end, true, 0);
            System.arraycopy(a, at, a, at + 1, end - at);
            a[at] = moved;
        }
        return end;
    }

    // Where key goes among the elements of run from lo to hi: after those equal to it or
    // before them, looked for from one end by steps that double (step 1 or -1), then by halves.
    private int place(Object key, Object[] run, int lo, int hi, boolean after, int step) {
        int at = step < 0 ? hi - 1 : lo;
        while (lo < hi) {
            if (at < lo || at >= hi) {
                step = 0;
            }
            if (step == 0) {
                at = lo + hi >> 1;
            }
            int order = order(key, run[at]);
            if (order > 0 || after && order == 0) {
                lo = at + 1;
                if (step < 0) {
                    step = 0;
                }
            }
            else {
                hi = at;
                if (step > 0) {
                    step = 0;
                }
            }
            at += step;
            step *= 2;
        }
        return lo;
    }

    // Merges the runs lo to middle and middle to hi of the array.
    private void merge(int lo, int middle, int hi) {
        lo = place(a[middle], a, lo, middle, true, 1);
        if (lo == middle) {
            return;
        }
        hi = place(a[middle - 1], a, middle, hi, false, -1);
        if (hi == middle) {
            return;
        }
        up = middle - lo <= hi - middle;
        Run first = new Run(a, lo, middle);
        Run second = new Run(a, middle, hi);
        in = up ? second : first;
        out = up ? new Run(Arrays.copyOfRange(a, lo, middle), 0, middle - lo)
                : new Run(Arrays.copyOfRange(a, middle, hi), 0, hi - middle);
        if (up) {
            first = out;
        }
        else {
            second = out;
        }
        if (!take(in, 1)) {
            merged(first, second);
        }
        if (enough < 1) {
            enough = 1;
        }
        if (out.size() == 0) {
            throw new IllegalArgumentException("Comparison method violates its general contract!");
        }
        take(in, in.size());
        take(out, out.size());
    }

    private void merged(Run first, Run second) {
        while (true) {
            int ones = 0;
            int others = 0;
            do {
                if (order(next(second), next(first)) < 0 == up) {
                    if (take(second, 1)) {
                        return;
                    }
                    others++;
                    ones = 0;
                }
                else {
                    if (take(first, 1)) {
                        return;
                    }
                    ones++;
                    others = 0;
                }
            }
            while (ones < enough && others < enough);
            do {
                ones = ahead(next(second), first, true);
                if (take(first, ones) || take(second, 1)) {
                    return;
                }
                others = ahead(next(first), second, false);
                if (take(second, others) || take(first, 1)) {
                    return;
                }
                enough--;
            }
            while (ones > 6 || others > 6);
            enough = Math.max(enough, 0) + 2;
        }
    }

    private Object next(Run run) {
        return run.held[up ? run.lo : run.hi - 1];
    }

    // how many elements of run go before key
    private int ahead(Object key, Run run, boolean first) {
        int at = place(key, run.held, run.lo, run.hi, first, up ? 1 : -1);
        return up ? at - run.lo : run.hi - at;
    }

    // Puts the next n elements of a run where they go; whether the merge ends.
    private boolean take(Run run, int n) {
        int to = up ? in.lo - out.size() : in.hi + out.size() - n;
        if (!up) {
            run.hi -= n;
        }
        System.arraycopy(run.held, up ? run.lo : run.hi, a, to, n);
        if (up) {
            run.lo += n;
        }
        return in.size() == 0 || out.size() < 2;
    }
}
