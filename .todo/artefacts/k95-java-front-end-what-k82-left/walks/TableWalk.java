import java.util.*;
public class TableWalk {
    // the table's walks while the table changes under them: random changes between two reads
    public static void main(String[] args) {
        for (int seed = 0; seed < 240; seed++) {
            int[] r = {seed * 7919 + 13};
            Hashtable<Integer, String> h = new Hashtable<>();
            int n = seed % 9;
            for (int i = 0; i < n; i++) h.put(next(r, 40), "v" + i);
            StringBuilder out = new StringBuilder("s" + seed + " " + h + ":");
            int kind = seed / 9 % 4;
            Enumeration<?> e = kind == 0 ? h.keys() : kind == 1 ? h.elements() : null;
            Iterator<?> it = kind == 2 ? h.keySet().iterator() : kind == 3 ? h.entrySet().iterator() : null;
            int steps = 0;
            while (steps++ < 40) {
                if (next(r, 3) != 0) out.append(e != null ? e.hasMoreElements() ? "+" : "-" : it.hasNext() ? "+" : "-");
                Object got = null;
                try { got = e != null ? e.nextElement() : it.next(); out.append(got); }
                catch (RuntimeException x) { out.append(x.getClass().getSimpleName()).append(x.getMessage()); break; }
                switch (next(r, kind < 2 ? 7 : 14)) {
                    case 0 -> { if (kind == 0) { h.remove(got); out.append("r"); } }
                    case 1 -> { int k = next(r, 40); h.remove(k); out.append("R" + k); }
                    case 2 -> { int k = next(r, 40); h.put(k, "n" + k); out.append("p" + k); }
                    case 3 -> { if (next(r, 4) == 0) { for (int k = 0; k < 20; k++) h.put(100 + k, "g" + k); out.append("G"); } }
                    case 4 -> { if (next(r, 6) == 0) { h.clear(); out.append("C"); } }
                    case 5, 7, 8 -> { if (it != null) { try { it.remove(); out.append("I"); } catch (RuntimeException x) { out.append("I" + x.getClass().getSimpleName()).append(x.getMessage()); } } }
                    default -> { }
                }
                out.append(' ');
            }
            System.out.println(out + (it == null ? "" : " " + h));
        }
    }
    static int next(int[] r, int bound) { r[0] = r[0] * 1103515245 + 12345; return ((r[0] >>> 16) & 0x7fff) % bound; }
}
