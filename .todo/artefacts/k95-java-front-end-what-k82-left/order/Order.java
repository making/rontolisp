import java.util.*;

public class Order {
    static int f(int a, int b, int c) { return a * 100 + b * 10 + c; }
    int fld = 1;
    static int st = 1;
    public static void main(String[] args) {
        int[] z = {0, 1, 2}; int q = 0;
        z[q] = q = 2; System.out.println(Arrays.toString(z) + q);
        long[] zl = {0, 1, 2}; q = 0; zl[q] = q = 2; System.out.println(Arrays.toString(zl) + q);
        Object[] zo = {0, 1, 2}; q = 0; zo[q] = q = 2; System.out.println(Arrays.toString(zo) + q);
        String[] zs = {"0", "1", "2"}; q = 0; zs[q] = "" + (q = 2); System.out.println(Arrays.toString(zs) + q);
        boolean[] zb = new boolean[3]; q = 0; zb[q] = (q = 2) > 1; System.out.println(Arrays.toString(zb) + q);
        q = 0; z = new int[] {0, 1, 2}; z[q] = q++; System.out.println(Arrays.toString(z) + q);
        q = 0; z = new int[] {0, 1, 2}; z[q] = ++q * 5; System.out.println(Arrays.toString(z) + q);
        q = 0; z = new int[] {5, 6, 7}; z[q] += q = 2; System.out.println(Arrays.toString(z) + q);
        q = 0; z = new int[] {5, 6, 7}; z[q] = z[q = 1] + z[q]; System.out.println(Arrays.toString(z) + q);
        int[] y = z; z[0] = (z = new int[] {9, 9, 9}).length; System.out.println(Arrays.toString(z) + Arrays.toString(y));
        y = z; z[1] = (z = new int[] {8, 8, 8})[0]; System.out.println(Arrays.toString(z) + Arrays.toString(y));
        q = 1; System.out.println(f(q, q = 2, q)); q = 1; System.out.println(q + (q = 5) * q);
        q = 1; System.out.println(q++ + q++ * q); q = 3; System.out.println((q = 4) + q); q = 3; System.out.println(q - (q = 1));
        q = 2; System.out.println(z[q] + (q = 0) + z[q]);
        Order o = new Order(); o.fld = o.fld++ + o.fld; System.out.println(o.fld); o.fld += o.fld = 7; System.out.println(o.fld);
        Order p = o; o.fld = (o = new Order()).fld + 40; System.out.println(o.fld + " " + p.fld);
        st = st++ + st; System.out.println(st); st += st = 9; System.out.println(st);
        int[][] g = {{1, 2}, {3, 4}}; q = 0; g[q][q] = q = 1; System.out.println(Arrays.deepToString(g) + q); q = 0; g[q][q = 1] = q + 40; System.out.println(Arrays.deepToString(g) + q);
        q = 0; g[q++][q] = q + 50; System.out.println(Arrays.deepToString(g) + q); int[][] h = g; q = 0; g[q] = new int[] {q = 1}; System.out.println(Arrays.deepToString(h) + q);
        String s = "a"; s += s = "b"; System.out.println(s); s = "x"; System.out.println(s + (s = "y") + s); StringBuilder b = new StringBuilder("k"); StringBuilder c = b; b.append((b = new StringBuilder("m")).append("n")); System.out.println(b + " " + c);
        q = 5; boolean lt = q < (q = 9); System.out.println(lt + " " + (q > (q = 1)) + " " + (q == (q = 1)) + (q != (q = 2)));
        double d = 1.5; System.out.println(d + (d = 2) * d); long l = 3; System.out.println(l * (l = 4) - l); q = 7; System.out.println(q / (q = 2) + " " + q % (q = 3) + " " + (q << (q = 1)) + " " + (q | (q = 6)) + " " + (q & (q = 3)));
        List<Integer> li = new ArrayList<>(List.of(1, 2, 3)); List<Integer> lj = li; li.add((li = new ArrayList<>()).size()); System.out.println(li + "" + lj); q = 0; li = lj; li.set(q, q = 2); System.out.println(li + "" + q); q = 1; System.out.println(li.get(q) + li.get(q = 0) + li.get(q));
        q = 0; char[] cs = {'a', 'b', 'c'}; cs[q] = (char) ('x' + (q = 1)); System.out.println(new String(cs) + q); byte[] bs = {1, 2, 3}; q = 0; bs[q] = (byte) (q = 2); System.out.println(Arrays.toString(bs)); double[] ds = {1, 2, 3}; q = 0; ds[q] = q = 2; System.out.println(Arrays.toString(ds));
        q = 0; z = new int[] {0, 1, 2}; int w = z[q] = q = 2; System.out.println(w + Arrays.toString(z)); q = 0; z = new int[4]; z[q++] = z[q++] = q++; System.out.println(Arrays.toString(z) + q); q = 0; z[q] = z[q = 3] = q; System.out.println(Arrays.toString(z) + q);
    }
}
