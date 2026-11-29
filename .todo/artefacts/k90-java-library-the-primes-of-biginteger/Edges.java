import java.math.BigInteger;
import java.util.function.Supplier;

// isProbablePrime and nextProbablePrime at the edges: signs, 0, 1, 2, the certainty.
public class Edges {
    static String tried(Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }
    public static void main(String[] a) {
        long[] values = {-13, -9, -7, -4, -3, -2, -1, 0, 1, 2, 3, 4, 9, 13, 25, 561};
        int[] certainties = {Integer.MIN_VALUE, -1, 0, 1, 2, 100, Integer.MAX_VALUE};
        for (long v : values) {
            StringBuilder line = new StringBuilder(v + ":");
            for (int c : certainties) {
                line.append(' ').append(BigInteger.valueOf(v).isProbablePrime(c));
            }
            line.append(" next ").append(tried(() -> BigInteger.valueOf(v).nextProbablePrime()));
            System.out.println(line);
        }
        BigInteger big = BigInteger.TWO.pow(127).subtract(BigInteger.ONE);
        System.out.println(big.isProbablePrime(1) + " " + big.negate().isProbablePrime(50) + " " + big.negate().isProbablePrime(0) + " " + tried(() -> big.negate().nextProbablePrime()));
        System.out.println(tried(() -> BigInteger.TWO.pow(127).nextProbablePrime()));
        System.out.println(tried(() -> BigInteger.TWO.pow(521).nextProbablePrime()));
    }
}
