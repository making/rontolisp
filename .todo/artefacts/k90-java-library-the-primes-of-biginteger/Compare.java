import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

// A Baillie-PSW test written here from the literature (a strong probable-prime test to
// base 2, then a strong Lucas test with Selfridge's parameters: Baillie and Wagstaff,
// Math. Comp. 35 (1980); Crandall and Pomerance, Prime Numbers, 3.6), compared with what
// the JDK running it answers for isProbablePrime and nextProbablePrime. Only the JDK's
// arithmetic (multiply, mod, ...) is used by the test itself.
public class Compare {
    static final BigInteger TWO = BigInteger.TWO;

    static boolean prime(BigInteger n) {
        n = n.abs();
        if (n.compareTo(TWO) < 0) return false;
        int[] small = {2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47};
        for (int p : small) {
            BigInteger bp = BigInteger.valueOf(p);
            if (n.equals(bp)) return true;
            if (n.mod(bp).signum() == 0) return false;
        }
        return strongBase2(n) && strongLucas(n);
    }

    static boolean strongBase2(BigInteger n) {
        BigInteger m = n.subtract(BigInteger.ONE);
        int s = m.getLowestSetBit();
        BigInteger d = m.shiftRight(s);
        BigInteger x = TWO.modPow(d, n);
        if (x.equals(BigInteger.ONE) || x.equals(m)) return true;
        for (int r = 1; r < s; r++) {
            x = x.multiply(x).mod(n);
            if (x.equals(m)) return true;
            if (x.equals(BigInteger.ONE)) return false;
        }
        return false;
    }

    // The Jacobi symbol (a/n), n odd and positive.
    static int jacobi(BigInteger a, BigInteger n) {
        a = a.mod(n);
        int t = 1;
        while (a.signum() != 0) {
            while (!a.testBit(0)) {
                a = a.shiftRight(1);
                int r = n.and(BigInteger.valueOf(7)).intValue();
                if (r == 3 || r == 5) t = -t;
            }
            BigInteger tmp = a; a = n; n = tmp;
            if (a.and(BigInteger.valueOf(3)).intValue() == 3 && n.and(BigInteger.valueOf(3)).intValue() == 3) t = -t;
            a = a.mod(n);
        }
        return n.equals(BigInteger.ONE) ? t : 0;
    }

    static BigInteger half(BigInteger x, BigInteger n) {
        return (x.testBit(0) ? x.add(n) : x).shiftRight(1).mod(n);
    }

    static boolean strongLucas(BigInteger n) {
        BigInteger root = n.sqrt();
        if (root.multiply(root).equals(n)) return false;
        long d = 5;
        while (true) {
            int j = jacobi(BigInteger.valueOf(d), n);
            if (j == -1) break;
            if (j == 0 && n.compareTo(BigInteger.valueOf(Math.abs(d))) > 0) return false;
            d = d > 0 ? -(d + 2) : -d + 2;
        }
        BigInteger D = BigInteger.valueOf(d);
        BigInteger P = BigInteger.ONE;
        BigInteger Q = BigInteger.valueOf((1 - d) / 4);
        BigInteger m = n.add(BigInteger.ONE);
        int s = m.getLowestSetBit();
        BigInteger k = m.shiftRight(s);
        // U_1 = 1, V_1 = P, Q^1, walking the bits of k below its highest
        BigInteger u = BigInteger.ONE, v = P.mod(n), qk = Q.mod(n);
        for (int i = k.bitLength() - 2; i >= 0; i--) {
            u = u.multiply(v).mod(n);
            v = v.multiply(v).subtract(qk.shiftLeft(1)).mod(n);
            qk = qk.multiply(qk).mod(n);
            if (k.testBit(i)) {
                BigInteger nu = half(P.multiply(u).add(v), n);
                BigInteger nv = half(D.multiply(u).add(P.multiply(v)), n);
                u = nu; v = nv;
                qk = qk.multiply(Q).mod(n);
            }
        }
        if (u.signum() == 0 || v.signum() == 0) return true;
        for (int r = 1; r < s; r++) {
            v = v.multiply(v).subtract(qk.shiftLeft(1)).mod(n);
            if (v.signum() == 0) return true;
            qk = qk.multiply(qk).mod(n);
        }
        return false;
    }

    static BigInteger next(BigInteger n) {
        BigInteger c = n.add(BigInteger.ONE);
        while (!prime(c)) c = c.add(BigInteger.ONE);
        return c;
    }

    static long checked, differ;
    static int[] certainties = {1, 2, 5, 100};

    static void check(BigInteger n, String kind) {
        boolean mine = prime(n);
        for (int c : certainties) {
            checked++;
            if (n.isProbablePrime(c) != mine) {
                differ++;
                System.out.println("DIFFER " + kind + " " + n + " certainty " + c + " mine " + mine);
            }
        }
    }

    static void checkNext(BigInteger n, String kind) {
        if (n.signum() < 0) return;
        checked++;
        BigInteger jdk = n.nextProbablePrime(), mine = next(n);
        if (!jdk.equals(mine)) {
            differ++;
            System.out.println("DIFFER next " + kind + " " + n + " jdk " + jdk + " mine " + mine);
        }
    }

    public static void main(String[] a) {
        long t0 = System.nanoTime();
        int composites2 = 0, lucasOnly = 0;
        for (long i = -1000; i <= 300000; i++) {
            BigInteger n = BigInteger.valueOf(i);
            check(n, "range");
            if (i >= 0 && i < 20000) checkNext(n, "range");
            if (i > 2 && (i & 1) == 1 && strongBase2(n) && !prime(n)) composites2++;
        }
        System.out.println("range done; strong pseudoprimes to base 2 found " + composites2);
        // Carmichael numbers of Chernick's form (6k+1)(12k+1)(18k+1), each factor prime
        int carmichael = 0;
        for (long k = 1; carmichael < 300; k++) {
            BigInteger f1 = BigInteger.valueOf(6 * k + 1), f2 = BigInteger.valueOf(12 * k + 1), f3 = BigInteger.valueOf(18 * k + 1);
            if (prime(f1) && prime(f2) && prime(f3)) {
                carmichael++;
                check(f1.multiply(f2).multiply(f3), "carmichael");
            }
        }
        // strong pseudoprimes to base 2 of the form (n+1)(2n+1) with both prime, n+1 = 3 mod 4: search
        int spsp = 0;
        for (long i = 300001; spsp < 2000 && i < 50_000_000L; i += 2) {
            BigInteger n = BigInteger.valueOf(i);
            if (strongBase2(n) && !prime(n)) { spsp++; check(n, "spsp2"); }
        }
        System.out.println("spsp2 beyond the range " + spsp);
        Random r = new Random(20261129L);
        for (int bits : new int[] {31, 32, 33, 63, 64, 65, 95, 96, 127, 128, 129, 200, 256, 384, 512, 768, 1024, 2048}) {
            int count = bits > 1000 ? 20 : bits > 300 ? 100 : 1000;
            for (int i = 0; i < count; i++) {
                BigInteger n = new BigInteger(bits, r).setBit(bits - 1);
                check(n, "random" + bits);
                check(n.negate(), "random" + bits);
                if (i < count / 10) checkNext(n, "random" + bits);
                BigInteger p = next(n);
                check(p, "prime" + bits);
                if (bits <= 512 && i < count / 4) {
                    BigInteger q = next(new BigInteger(bits, r).setBit(bits - 1));
                    check(p.multiply(q), "semiprime" + bits);
                    check(p.multiply(p), "square" + bits);
                }
            }
            System.out.println("bits " + bits + " done");
        }
        System.out.println("checked " + checked + " differ " + differ + " in " + (System.nanoTime() - t0) / 1_000_000_000 + " s");
    }
}
