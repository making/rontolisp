import java.util.*;

// The adaptive merge sort of Tim Peters's listsort.txt, written from that text; what the text
// leaves open is a setting here, and SortSeq.java finds the setting whose calls are a JDK's.
final class Cand {

    static int LEAST = 32;          // below it, one run made by binary insertion
    static int GALLOP = 7;          // MIN_GALLOP
    static boolean FOUR = true;     // the invariant asked of the run below the three too
    static int PENALTY = 2;         // what leaving the galloping mode adds
    static boolean FLOOR_ONE = true;

    static int order(Object x, Object y, Comparator c) {
        return c == null ? ((Comparable) x).compareTo(y) : c.compare(x, y);
    }

    static void sort(Object[] a, int from, int to, Comparator c) {
        int n = to - from;
        if (n < 2) {
            return;
        }
        int least = n;
        int rest = 0;
        while (least >= LEAST) {
            rest |= least & 1;
            least >>= 1;
        }
        least += rest;
        int[] edges = new int[50];
        int runs = 0;
        int at = from;
        int[] gallop = {GALLOP};
        edges[0] = from;
        while (at < to) {
            int end = run(a, at, to, c);
            int wanted = Math.min(at + least, to);
            if (end < wanted) {
                insert(a, at, end, wanted, c);
                end = wanted;
            }
            at = end;
            edges[++runs] = at;
            // the runs are edges[i] .. edges[i + 1]
            while (runs > 1) {
                int i = runs - 2;           // merge run i with run i + 1
                int b = length(edges, i);
                int cc = length(edges, i + 1);
                if (i > 0 && length(edges, i - 1) <= b + cc
                        || FOUR && i > 1 && length(edges, i - 2) <= length(edges, i - 1) + b) {
                    if (length(edges, i - 1) < cc) {
                        i--;
                    }
                }
                else if (b > cc) {
                    break;
                }
                merged(a, edges, i, runs, gallop, c);
                runs--;
            }
        }
        while (runs > 1) {
            int i = runs - 2;
            if (i > 0 && length(edges, i - 1) < length(edges, i + 1)) {
                i--;
            }
            merged(a, edges, i, runs, gallop, c);
            runs--;
        }
    }

    static int length(int[] edges, int i) {
        return edges[i + 1] - edges[i];
    }

    static void merged(Object[] a, int[] edges, int i, int runs, int[] gallop, Comparator c) {
        merge(a, edges[i], edges[i + 1], edges[i + 2], gallop, c);
        for (int j = i + 1; j < runs; j++) {
            edges[j] = edges[j + 1];
        }
    }

    // the end of the run starting at lo, which is turned round where it descends
    static int run(Object[] a, int lo, int hi, Comparator c) {
        int end = lo + 1;
        if (end == hi) {
            return end;
        }
        boolean down = order(a[end], a[lo], c) < 0;
        end++;
        while (end < hi && order(a[end], a[end - 1], c) < 0 == down) {
            end++;
        }
        if (down) {
            for (int i = lo, j = end - 1; i < j; i++, j--) {
                Object held = a[i];
                a[i] = a[j];
                a[j] = held;
            }
        }
        return end;
    }

    static void insert(Object[] a, int lo, int start, int hi, Comparator c) {
        for (int i = start; i < hi; i++) {
            Object moved = a[i];
            int left = lo;
            int right = i;
            while (left < right) {
                int middle = (left + right) >>> 1;
                if (order(moved, a[middle], c) < 0) {
                    right = middle;
                }
                else {
                    left = middle + 1;
                }
            }
            System.arraycopy(a, left, a, left + 1, i - left);
            a[left] = moved;
        }
    }

    // How many of the n elements from at on, going by step, the merge takes ahead of key.
    // ties: an element equal to the key is one of the run before the key's.
    static int gallop(Object key, Object[] a, int at, int step, int n, boolean first, Comparator c) {
        int known = -1;
        int next = 0;
        while (next < n && ahead(key, a[at + step * next], step, first, c)) {
            known = next;
            next = next * 2 + 1;
        }
        if (next > n) {
            next = n;
        }
        while (known + 1 < next) {
            int middle = step > 0 ? (known + 1 + next) >>> 1 : (known + next) >>> 1;
            if (ahead(key, a[at + step * middle], step, first, c)) {
                known = middle;
            }
            else {
                next = middle;
            }
        }
        return next;
    }

    static boolean ahead(Object key, Object other, int step, boolean first, Comparator c) {
        int order = order(key, other, c);
        return (first ? order >= 0 : order > 0) == step > 0;
    }

    // Merges a[lo .. mid) and a[mid .. hi).
    static void merge(Object[] a, int lo, int mid, int hi, int[] gallop, Comparator c) {
        lo += gallop(a[mid], a, lo, 1, mid - lo, true, c);
        if (lo == mid) {
            return;
        }
        hi -= gallop(a[mid - 1], a, hi - 1, -1, hi - mid, false, c);
        if (hi == mid) {
            return;
        }
        // the shorter run is taken out: the first, merged from the left, or the second, from
        // the right
        boolean up = mid - lo <= hi - mid;
        int step = up ? 1 : -1;
        Object[] spare = up ? Arrays.copyOfRange(a, lo, mid) : Arrays.copyOfRange(a, mid, hi);
        int s = up ? 0 : spare.length - 1;
        int shorter = spare.length;
        int l = up ? mid : mid - 1;
        int longer = up ? hi - mid : mid - lo;
        int out = up ? lo : hi - 1;
        // the first element of the second run is the least, the last of the first the greatest
        a[out] = a[l];
        out += step;
        l += step;
        longer--;
        int enough = gallop[0];
        merging:
        while (longer > 0 && shorter > 1) {
            int fromShort = 0;
            int fromLong = 0;
            do {
                boolean before = up ? order(a[l], spare[s], c) < 0 : order(spare[s], a[l], c) < 0;
                if (before) {
                    a[out] = a[l];
                    out += step;
                    l += step;
                    fromLong++;
                    fromShort = 0;
                    if (--longer == 0) {
                        break merging;
                    }
                }
                else {
                    a[out] = spare[s];
                    out += step;
                    s += step;
                    fromShort++;
                    fromLong = 0;
                    if (--shorter == 1) {
                        break merging;
                    }
                }
            }
            while (fromShort < enough && fromLong < enough);
            do {
                // the first run's elements ahead of the second's next, then the other way round
                int taken;
                if (up) {
                    fromShort = gallop(a[l], spare, s, step, shorter, true, c);
                    for (int i = 0; i < fromShort; i++) { a[out] = spare[s]; out += step; s += step; }
                    shorter -= fromShort;
                    if (shorter <= 1) {
                        break merging;
                    }
                    a[out] = a[l]; out += step; l += step;
                    if (--longer == 0) {
                        break merging;
                    }
                    fromLong = gallop(spare[s], a, l, step, longer, false, c);
                    for (int i = 0; i < fromLong; i++) { a[out] = a[l]; out += step; l += step; }
                    longer -= fromLong;
                    if (longer == 0) {
                        break merging;
                    }
                    a[out] = spare[s]; out += step; s += step;
                    if (--shorter == 1) {
                        break merging;
                    }
                }
                else {
                    fromLong = gallop(spare[s], a, l, step, longer, true, c);
                    for (int i = 0; i < fromLong; i++) { a[out] = a[l]; out += step; l += step; }
                    longer -= fromLong;
                    if (longer == 0) {
                        break merging;
                    }
                    a[out] = spare[s]; out += step; s += step;
                    if (--shorter == 1) {
                        break merging;
                    }
                    fromShort = gallop(a[l], spare, s, step, shorter, false, c);
                    for (int i = 0; i < fromShort; i++) { a[out] = spare[s]; out += step; s += step; }
                    shorter -= fromShort;
                    if (shorter <= 1) {
                        break merging;
                    }
                    a[out] = a[l]; out += step; l += step;
                    if (--longer == 0) {
                        break merging;
                    }
                }
                enough--;
            }
            while (fromShort >= GALLOP || fromLong >= GALLOP);
            if (enough < 0) {
                enough = 0;
            }
            enough += PENALTY;
        }
        gallop[0] = FLOOR_ONE && enough < 1 ? 1 : enough;
        if (shorter == 0) {
            throw new IllegalArgumentException("Comparison method violates its general contract!");
        }
        // what is left of the longer run is where it goes by itself, then the shorter's
        while (longer > 0) {
            a[out] = a[l];
            out += step;
            l += step;
            longer--;
        }
        while (shorter > 0) {
            a[out] = spare[s];
            out += step;
            s += step;
            shorter--;
        }
    }
}
