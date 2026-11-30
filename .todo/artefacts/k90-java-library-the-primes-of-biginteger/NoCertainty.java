import java.math.BigInteger;
import java.util.Random;

// new BigInteger(bitLength, certainty, rnd) at a certainty of zero or below: how many of
// the numbers seeded Randoms give are composite (by isProbablePrime(100)), and each
// number's bit length.
public class NoCertainty {
    public static void main(String[] a) {
        for (int c : new int[] {-5, 0, 1}) {
            for (int bits : new int[] {16, 64, 100}) {
                int composite = 0, wrongLength = 0;
                for (long seed = 0; seed < 1000; seed++) {
                    BigInteger v = new BigInteger(bits, c, new Random(seed));
                    if (!v.isProbablePrime(100)) composite++;
                    if (v.bitLength() != bits) wrongLength++;
                }
                System.out.println("certainty " + c + " bits " + bits + ": composite " + composite + "/1000, bit length other than " + bits + ": " + wrongLength);
            }
        }
        System.out.println(new BigInteger("14918240719661153099").isProbablePrime(100));
    }
}
