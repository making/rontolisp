import java.util.*;

// Seeded maps and sets driven through every member that asks the comparator: a line a round of
// what was called (its hash and the number of calls), a line an operation in the rounds shown.
public class TreeSeq {

    static long hash;
    static int calls;
    static StringBuilder text;

    static int by(int x, int y) {
        calls++;
        hash = (hash ^ (x * 1000003L + y)) * 1099511628211L;
        if (text != null) {
            text.append(x).append(':').append(y).append(' ');
        }
        return Integer.compare(x, y);
    }

    static int state;

    static int next(int n) {
        state = state * 1103515245 + 12345;
        return (state >>> 8) % n;
    }

    static String op(TreeMap<Integer, Integer> m, int kind, int k) {
        switch (kind) {
            case 0: case 1: case 2: case 3:
                return "put " + k + " " + m.put(k, k);
            case 4: case 5: case 6:
                return "remove " + k + " " + m.remove(k);
            case 7:
                return "get " + k + " " + m.get(k) + m.containsKey(k + 1) + m.getOrDefault(k + 2, -1);
            case 8:
                return "near " + k + " " + m.floorKey(k) + " " + m.lowerKey(k) + " " + m.ceilingKey(k) + " " + m.higherKey(k);
            case 9:
                return "poll " + m.pollFirstEntry() + " " + m.pollLastEntry();
            case 10:
                return "putIfAbsent " + k + " " + m.putIfAbsent(k, k);
            case 11:
                return "computeIfAbsent " + k + " " + m.computeIfAbsent(k, x -> x % 3 == 0 ? null : x);
            case 12:
                return "computeIfPresent " + k + " " + m.computeIfPresent(k, (x, y) -> x % 3 == 0 ? null : x + y);
            case 13:
                return "compute " + k + " " + m.compute(k, (x, y) -> x % 3 == 0 ? null : (y == null ? x : x + y));
            case 14:
                return "merge " + k + " " + m.merge(k, 1, (x, y) -> k % 3 == 0 ? null : x + y);
            case 15:
                return "replace " + k + " " + m.replace(k, 5) + m.replace(k, 5, 6) + m.remove(k, 9);
            case 16: {
                int i = 0;
                for (Iterator<Integer> it = m.keySet().iterator(); it.hasNext(); i++) {
                    it.next();
                    if (i % 5 == 2) {
                        it.remove();
                    }
                }
                return "iterator remove";
            }
            case 17:
                return "keySet " + m.keySet().contains(k) + m.keySet().remove(k) + m.navigableKeySet().floor(k);
            case 18:
                return "entrySet " + m.entrySet().contains(new AbstractMap.SimpleEntry<>(k, k)) + m.entrySet().remove(new AbstractMap.SimpleEntry<>(k, k));
            default:
                return "values " + m.values().contains(k) + m.values().remove(k);
        }
    }

    static String view(TreeMap<Integer, Integer> m, int kind, int k, int l) {
        NavigableMap<Integer, Integer> v;
        switch (kind % 4) {
            case 0: v = m.subMap(Math.min(k, l), true, Math.max(k, l), kind % 3 == 0); break;
            case 1: v = m.headMap(k, kind % 3 == 0); break;
            case 2: v = m.tailMap(k, kind % 3 == 0); break;
            default: v = m.descendingMap(); break;
        }
        if (kind > 11) {
            v = v.descendingMap();
        }
        switch (kind / 4 % 6) {
            case 0: return "v.size " + v.size() + v.isEmpty();
            case 1: return "v.get " + v.get(l) + v.containsKey(k);
            case 2: return "v.near " + v.floorKey(l) + v.lowerKey(l) + v.ceilingKey(l) + v.higherKey(l);
            case 3: return "v.ends " + v.firstEntry() + v.lastEntry();
            case 4: return "v.remove " + v.remove(l);
            default: return "v.keys " + v.keySet() + v.values();
        }
    }

    static void round(int seed, boolean shown) {
        state = seed * 7919 + 17;
        hash = 1469598103934665603L;
        calls = 0;
        text = shown ? new StringBuilder() : null;
        int range = 4 + next(200);
        TreeMap<Integer, Integer> m;
        int from = next(4);
        if (from == 0) {
            // built of sorted entries
            TreeMap<Integer, Integer> other = new TreeMap<>(TreeSeq::by);
            int n = next(70);
            for (int i = 0; i < n; i++) {
                other.put(i * 3, i);
            }
            if (next(2) == 0) {
                m = new TreeMap<>(other);
            }
            else if (next(2) == 0) {
                m = new TreeMap<>(TreeSeq::by);
                m.putAll(other);
            }
            else {
                m = (TreeMap<Integer, Integer>) other.clone();
            }
        }
        else {
            m = new TreeMap<>(TreeSeq::by);
        }
        int ops = 5 + next(120);
        int[] kinds = new int[1 + next(5)];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = next(20);
        }
        for (int i = 0; i < ops; i++) {
            int kind = next(3) == 0 ? kinds[next(kinds.length)] : next(8);
            int before = calls;
            String did = next(12) == 0 ? view(m, next(24), next(range), next(range)) : op(m, kind, next(range));
            hash = hash * 31 + did.hashCode();
            if (shown) {
                System.out.println("  " + did + " | " + text);
                text.setLength(0);
            }
        }
        System.out.println("round " + seed + " size " + m.size() + " calls " + calls + " hash " + hash);
    }

    static void sets(int seed) {
        state = seed * 104729 + 5;
        hash = 1469598103934665603L;
        calls = 0;
        TreeSet<Integer> s = new TreeSet<>(TreeSeq::by);
        TreeSet<Integer> t = new TreeSet<>(TreeSeq::by);
        for (int i = 0; i < 40; i++) {
            s.add(next(60));
            t.add(next(60));
        }
        int a = calls;
        TreeSet<Integer> copy = new TreeSet<>(s);
        copy.addAll(t);
        int b = calls;
        copy.retainAll(t);
        copy.removeAll(s);
        int c = calls;
        s.removeIf(x -> x % 2 == 0);
        TreeSet<Integer> u = new TreeSet<>(TreeSeq::by);
        u.addAll(t);
        u.addAll(new ArrayList<>(s));
        int d = calls;
        String said = s + "" + t + u + copy + s.equals(t) + s.first() + t.last() + t.pollFirst() + t.ceiling(30) + t.headSet(20) + t.descendingSet() + s.containsAll(t);
        System.out.println("set " + seed + " calls " + a + " " + b + " " + c + " " + d + " " + calls + " hash " + (hash * 31 + said.hashCode()));
    }

    public static void main(String[] args) {
        int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 400;
        int shown = args.length > 1 ? Integer.parseInt(args[1]) : -1;
        if (shown >= 0) {
            round(shown, true);
            return;
        }
        for (int i = 0; i < rounds; i++) {
            round(i, false);
        }
        for (int i = 0; i < rounds / 10; i++) {
            sets(i);
        }
    }
}
