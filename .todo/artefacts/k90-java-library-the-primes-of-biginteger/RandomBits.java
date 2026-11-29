import java.math.BigInteger;
import java.util.Arrays;
import java.util.Random;

// new BigInteger(numBits, Random): what it makes of the bytes the Random gives.
public class RandomBits {
    // Fills every array it is asked to with 0x81, 0x82, 0x83, ... and says so.
    static class Fixed extends Random {
        @Override public void nextBytes(byte[] b) {
            for (int i = 0; i < b.length; i++) b[i] = (byte) (0x81 + i);
            System.out.print(" asked " + b.length + " gave " + Arrays.toString(b));
        }
    }
    static String tried(java.util.function.Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }
    public static void main(String[] a) {
        for (int bits : new int[] {0, 1, 2, 7, 8, 9, 12, 15, 16, 17, 24, 25, 32, 40}) {
            System.out.print("bits " + bits + ":");
            BigInteger v = new BigInteger(bits, new Fixed());
            System.out.println(" -> " + v + " = 0x" + v.toString(16));
        }
        System.out.println(tried(() -> new BigInteger(-1, new Random(1))));
        System.out.println(tried(() -> new BigInteger(Integer.MIN_VALUE, new Random(1))));
        System.out.println(tried(() -> new BigInteger(8, (Random) null)));
        System.out.println(tried(() -> new BigInteger(0, (Random) null)));
        // a value of seeded Randoms, and its bytes taken by the hypothesis
        for (long seed = 0; seed < 3; seed++) {
            for (int bits : new int[] {1, 7, 8, 13, 64, 100}) {
                System.out.println("seed " + seed + " bits " + bits + " " + new BigInteger(bits, new Random(seed)));
            }
        }
    }
}
