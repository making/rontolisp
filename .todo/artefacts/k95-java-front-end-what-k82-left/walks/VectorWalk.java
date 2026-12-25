import java.util.*;
public class VectorWalk {
    // a vector's enumeration while the vector changes under it
    public static void main(String[] args) {
        for (int seed = 0; seed < 120; seed++) {
            int[] r = {seed * 7919 + 13};
            Vector<Integer> h = seed % 2 == 0 ? new Vector<>() : new Stack<>();
            int n = seed % 7;
            for (int i = 0; i < n; i++) h.add(next(r, 40));
            StringBuilder out = new StringBuilder("s" + seed + " " + h + ":");
            Enumeration<Integer> e = h.elements();
            int steps = 0;
            while (steps++ < 40) {
                if (next(r, 3) != 0) out.append(e.hasMoreElements() ? "+" : "-");
                Object got = null;
                try { got = e.nextElement(); out.append(got); }
                catch (RuntimeException x) { out.append(x.getClass().getSimpleName()).append(x.getMessage()); if (next(r, 2) == 0) break; h.add(77); }
                switch (next(r, 9)) {
                    case 0 -> { h.remove(got); out.append("r"); }
                    case 1 -> { int k = next(r, 40); if (h.size() > 0) h.remove(k % h.size()); out.append("R" + k); }
                    case 2 -> { int k = next(r, 40); h.add(k); out.append("a" + k); }
                    case 3 -> { int k = next(r, 40); h.add(0, k); out.append("A" + k); }
                    case 4 -> { if (next(r, 6) == 0) { h.clear(); out.append("C"); } }
                    case 5 -> { if (next(r, 3) == 0) { h.setSize(next(r, 8)); out.append("S"); } }
                    default -> { }
                }
                out.append(' ');
            }
            System.out.println(out + " " + h);
        }
    }
    static int next(int[] r, int bound) { r[0] = r[0] * 1103515245 + 12345; return ((r[0] >>> 16) & 0x7fff) % bound; }
}
