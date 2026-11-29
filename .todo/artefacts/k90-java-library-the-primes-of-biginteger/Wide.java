import java.math.BigInteger;
import java.util.Random;

// isProbablePrime(100) and nextProbablePrime over a range, seeded numbers of many sizes,
// their negations, primes and products of two; one hash of the answers per group.
public class Wide {
    public static void main(String[] args) {
        long h = 0;
        int primes = 0;
        for (long i = -1000; i <= 300000; i++) {
            boolean p = BigInteger.valueOf(i).isProbablePrime(100);
            h = h * 31 + (p ? i : 0);
            if (p) primes++;
        }
        System.out.println("range " + primes + " " + h);
        BigInteger n = BigInteger.ZERO;
        h = 0;
        for (int i = 0; i < 5000; i++) {
            n = n.nextProbablePrime();
            h = h * 31 + n.longValue();
        }
        System.out.println("walk " + n + " " + h);
        Random r = new Random(20261129L);
        for (int bits : new int[] {31, 32, 33, 63, 64, 65, 127, 128, 129, 256, 512, 1024}) {
            int count = bits > 300 ? 20 : 200;
            StringBuilder s = new StringBuilder();
            h = 0;
            for (int i = 0; i < count; i++) {
                BigInteger x = new BigInteger(bits, r).setBit(bits - 1);
                BigInteger p = x.nextProbablePrime();
                BigInteger q = new BigInteger(bits, r).setBit(bits - 1).nextProbablePrime();
                h = h * 31 + (x.isProbablePrime(100) ? 1 : 0) + (x.negate().isProbablePrime(100) ? 2 : 0) + (p.isProbablePrime(100) ? 4 : 0) + (p.multiply(q).isProbablePrime(100) ? 8 : 0) + p.subtract(x).intValue() * 16L;
            }
            System.out.println("bits " + bits + " " + h);
        }
    }
}
