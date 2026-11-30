import java.math.BigInteger;
import java.util.Random;
import java.util.function.Supplier;

// probablePrime and new BigInteger(bitLength, certainty, rnd): the refusals -- a bit
// length below 2 or too large, a null Random -- and the order of the checks.
public class PrimeEdges {
    static String tried(Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (Throwable e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }
    public static void main(String[] a) {
        for (int bits : new int[] {Integer.MIN_VALUE, -1, 0, 1}) {
            System.out.println("probablePrime(" + bits + ", rnd) " + tried(() -> BigInteger.probablePrime(bits, new Random(1))));
            System.out.println("probablePrime(" + bits + ", null) " + tried(() -> BigInteger.probablePrime(bits, null)));
            for (int c : new int[] {-1, 0, 1, 100}) {
                System.out.println("new BigInteger(" + bits + ", " + c + ", rnd) " + tried(() -> new BigInteger(bits, c, new Random(1))));
                System.out.println("new BigInteger(" + bits + ", " + c + ", null) " + tried(() -> new BigInteger(bits, c, null)));
            }
        }
        for (int bits : new int[] {2, 3, 8, 64, 95, 96, 100, 1000}) {
            System.out.println("probablePrime(" + bits + ", null) " + tried(() -> BigInteger.probablePrime(bits, null)));
            for (int c : new int[] {-1, 0, 1, 100}) {
                System.out.println("new BigInteger(" + bits + ", " + c + ", null) " + tried(() -> new BigInteger(bits, c, null)));
            }
        }
        for (int bits : new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE - 1, 1 << 30, (1 << 30) + 1}) {
            System.out.println("probablePrime(" + bits + ", rnd) " + tried(() -> BigInteger.probablePrime(bits, new Random(1))));
            System.out.println("probablePrime(" + bits + ", null) " + tried(() -> BigInteger.probablePrime(bits, null)));
            System.out.println("new BigInteger(" + bits + ", 1, rnd) " + tried(() -> new BigInteger(bits, 1, new Random(1))));
            System.out.println("new BigInteger(" + bits + ", 0, null) " + tried(() -> new BigInteger(bits, 0, null)));
        }
    }
}
