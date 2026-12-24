// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.concurrent;

import java.util.Random;

// One generator that every thread is answered, as a JDK answers one object to all of
// them; its draws are Random's, one thread at a time. Its numbers are no seed's, so it has
// the two draws a JDK makes by tables of its own (deviations.md), which a Random refuses.
public final class ThreadLocalRandom extends Random {

    private static ThreadLocalRandom generator;

    private boolean seeded;

    private ThreadLocalRandom() {
        seeded = true;
    }

    public static synchronized ThreadLocalRandom current() {
        if (generator == null) {
            generator = new ThreadLocalRandom();
        }
        return generator;
    }

    public void setSeed(long seed) {
        if (seeded) {
            throw new UnsupportedOperationException();
        }
        super.setSeed(seed);
    }

    protected synchronized int next(int bits) {
        return super.next(bits);
    }

    public double nextGaussian(double mean, double stddev) {
        if (stddev < 0) {
            throw new IllegalArgumentException("standard deviation must be non-negative");
        }
        return mean + stddev * nextGaussian();
    }

    /** The logarithm of a number drawn evenly above 0 and up to 1, its sign turned. */
    public double nextExponential() {
        return 0.0 - Math.log(1.0 - nextDouble());
    }
}
