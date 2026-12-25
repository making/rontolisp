import java.util.*;
import java.util.function.*;

// Assignments whose value moves what the place reads: static and instance fields, arrays of every kind, loops.
public class Order2 {
    static int top = 0;
    static int[] stack = new int[8];
    static Object[] objs = {"a", "b", "c"};
    static long[] longs = {1, 2, 3};
    static String[] names = {"x", "y", "z"};
    int at = 0;
    int[] mine = {1, 2, 3};
    List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
    static int bump() { top++; return 40 + top; }
    static int swap() { stack = new int[] {7, 7, 7}; return 5; }
    static String next() { top++; return "n" + top; }
    int move() { at++; return 10 * at; }
    int renew() { mine = new int[] {9, 9, 9}; return 3; }
    static <T> void put(T[] a, int i, T v) { a[i] = v; }
    static int[] tri(int n) { return n == 0 ? new int[] {1} : new int[] {n, n}; }
    public static void main(String[] args) {
        stack[top] = bump(); System.out.println(Arrays.toString(stack) + top);
        stack[top++] = bump(); System.out.println(Arrays.toString(stack) + top);
        stack[top] = top = 0; System.out.println(Arrays.toString(stack) + top);
        int[] old = stack; stack[1] = swap(); System.out.println(Arrays.toString(stack) + Arrays.toString(old));
        top = 0; objs[top] = next(); System.out.println(Arrays.toString(objs) + top); names[top] = next(); System.out.println(Arrays.toString(names) + top);
        top = 0; longs[top] = bump(); System.out.println(Arrays.toString(longs)); longs[top] += bump(); System.out.println(Arrays.toString(longs) + top);
        Order2 o = new Order2(); o.mine[o.at] = o.move(); System.out.println(Arrays.toString(o.mine) + o.at); int[] m = o.mine; o.mine[o.at] = o.renew(); System.out.println(Arrays.toString(o.mine) + Arrays.toString(m));
        o.list.set(o.at, o.move()); System.out.println(o.list + "" + o.at);
        int[] box = {0}; Supplier<Integer> s = () -> ++box[0]; int[] z = new int[4]; z[box[0]] = s.get(); System.out.println(Arrays.toString(z)); z[box[0]] = z[box[0]] = s.get(); System.out.println(Arrays.toString(z));
        String[] g = new String[2]; put(g, 0, "p"); int i = 0; g[i] = g[i++] + i; System.out.println(Arrays.toString(g)); i = 0; g[i] = "" + i++ + i; System.out.println(Arrays.toString(g));
        char[] cs = "hello".toCharArray(); int a = 0, b = cs.length - 1; while (a < b) { char t = cs[a]; cs[a++] = cs[b]; cs[b--] = t; } System.out.println(new String(cs));
        int[][] jag = new int[3][]; i = 0; jag[i] = tri(i++); jag[i] = tri(i = 2); System.out.println(Arrays.deepToString(jag)); jag[2] = jag[0]; jag[2][0] = (jag[2] = new int[] {5})[0]; System.out.println(Arrays.deepToString(jag));
        int n = 5; int[] f = new int[n + 1]; f[0] = f[1] = 1; for (int k = 2; k <= n; ) f[k] = f[k - 1] + f[k++ - 2]; System.out.println(Arrays.toString(f));
        int[] w = {3, 1, 2}; int p = 0; w[p] = w[p = 1] + w[p] * (p = 2) + p; System.out.println(Arrays.toString(w) + p); p = 0; w[p++] += w[p++] - p; System.out.println(Arrays.toString(w) + p); p = 0; w[p] = p = w[p] = 1; System.out.println(Arrays.toString(w) + p);
        double[] d = {1, 2, 3}; p = 0; d[p] = d[p = 2] / (p = 1); System.out.println(Arrays.toString(d) + p); boolean[] q = new boolean[3]; p = 0; q[p] = q[p = 1] = p == 1; System.out.println(Arrays.toString(q)); byte[] y = {1, 2, 3}; p = 0; y[p] = y[p = 1] = (byte) (y[p = 2] * 100); System.out.println(Arrays.toString(y) + p);
        Integer[] bx = {1, 2, 3}; p = 0; bx[p] = bx[p = 2] = p + 5; System.out.println(Arrays.toString(bx)); Object[] ob = new Object[2]; p = 0; ob[p] = ob[p = 1] = "q" + p; System.out.println(Arrays.toString(ob)); float[] fl = {1, 2}; p = 0; fl[p] = p = 1; System.out.println(Arrays.toString(fl)); short[] sh = {1, 2}; p = 0; sh[p] = (short) (p = 1); System.out.println(Arrays.toString(sh));
        Runnable r = () -> { int k = 0; int[] v = new int[3]; v[k] = k = 2; System.out.println(Arrays.toString(v) + k); }; r.run(); int[] h = {0, 0}; p = 0; h[p] = Math.max(p = 1, 5); System.out.println(Arrays.toString(h)); p = 0; h[p] = p > 0 ? 1 : (p = 1) + 7; System.out.println(Arrays.toString(h)); p = 0; h[p] = switch (p = 1) { case 1 -> 11; default -> 12; }; System.out.println(Arrays.toString(h));
    }
}
