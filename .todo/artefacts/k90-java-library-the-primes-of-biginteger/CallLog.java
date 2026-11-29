import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

// Which public methods of a Random each member calls, in order (the calls the Random
// makes of itself inside one are not counted); a run of one call is written once with
// its count.
public class CallLog {
    static List<String> calls = new ArrayList<>();
    static int depth;
    static class Logged extends Random {
        Logged(long seed) { super(seed); }
        void enter(String what) { if (depth++ == 0) calls.add(what); }
        @Override public void nextBytes(byte[] b) { enter("nextBytes[" + b.length + "]"); try { super.nextBytes(b); } finally { depth--; } }
        @Override public int nextInt() { enter("nextInt()"); try { return super.nextInt(); } finally { depth--; } }
        @Override public int nextInt(int n) { enter("nextInt(" + n + ")"); try { return super.nextInt(n); } finally { depth--; } }
        @Override public long nextLong() { enter("nextLong()"); try { return super.nextLong(); } finally { depth--; } }
        @Override public double nextDouble() { enter("nextDouble()"); try { return super.nextDouble(); } finally { depth--; } }
        @Override public boolean nextBoolean() { enter("nextBoolean()"); try { return super.nextBoolean(); } finally { depth--; } }
        @Override protected int next(int bits) { enter("next(" + bits + ")"); try { return super.next(bits); } finally { depth--; } }
    }
    static void show(String what) {
        StringBuilder runs = new StringBuilder();
        for (int i = 0; i < calls.size(); ) {
            int j = i;
            while (j < calls.size() && calls.get(j).equals(calls.get(i))) j++;
            runs.append(' ').append(calls.get(i)).append(j - i > 1 ? " x" + (j - i) : "");
            i = j;
        }
        System.out.println(what + ":" + runs);
        calls.clear();
    }
    public static void main(String[] a) {
        for (int bits : new int[] {0, 1, 5, 8, 9, 16, 31, 32, 33, 64, 65, 100}) {
            BigInteger v = new BigInteger(bits, new Logged(42));
            show("new BigInteger(" + bits + ", rnd) = " + v);
        }
        for (int bits : new int[] {2, 3, 5, 8, 16, 31, 64, 100}) {
            BigInteger v = BigInteger.probablePrime(bits, new Logged(42));
            show("probablePrime(" + bits + ", rnd) = " + v);
        }
        for (int bits : new int[] {2, 8, 64}) {
            for (int c : new int[] {0, 1, 50}) {
                BigInteger v = new BigInteger(bits, c, new Logged(42));
                show("new BigInteger(" + bits + ", " + c + ", rnd) = " + v);
            }
        }
    }
}
