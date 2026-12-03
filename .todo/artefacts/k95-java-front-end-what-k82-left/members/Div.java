import java.math.BigInteger;
import java.time.Duration;
import java.util.function.Supplier;

// Duration.dividedBy(long) and dividedBy(Duration): the grid, then seeded draws compared
// with a candidate rule (the nanoseconds as one integer, divided toward zero).
public class Div {
	static final BigInteger SECOND = BigInteger.valueOf(1_000_000_000L);

	static String attempt(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	static BigInteger nanos(Duration d) {
		return BigInteger.valueOf(d.getSeconds()).multiply(SECOND).add(BigInteger.valueOf(d.getNano()));
	}

	// the candidate: the whole nanoseconds toward zero, refused outside a Duration
	static String candidate(Duration d, long divisor) {
		if (divisor == 0) {
			return "java.lang.ArithmeticException: Cannot divide by zero";
		}
		if (divisor == 1) {
			return d.toString();
		}
		BigInteger q = nanos(d).divide(BigInteger.valueOf(divisor));
		BigInteger[] parts = q.divideAndRemainder(SECOND);
		BigInteger seconds = parts[0];
		BigInteger rest = parts[1];
		if (rest.signum() < 0) {
			seconds = seconds.subtract(BigInteger.ONE);
			rest = rest.add(SECOND);
		}
		if (seconds.bitLength() > 63) {
			return "java.lang.ArithmeticException: Exceeds capacity of Duration: " + q;
		}
		return Duration.ofSeconds(seconds.longValueExact(), rest.longValueExact()).toString();
	}

	static String candidate(Duration d, Duration divisor) {
		if (divisor.isZero()) {
			return "java.lang.ArithmeticException: " + (d.isZero() ? "Division undefined" : "Division by zero");
		}
		BigInteger q = nanos(d).divide(nanos(divisor));
		if (q.bitLength() > 63) {
			return "java.lang.ArithmeticException: Overflow";
		}
		return q.toString();
	}

	public static void main(String[] args) {
		Duration[] durations = { Duration.ZERO, Duration.ofNanos(1), Duration.ofNanos(-1), Duration.ofSeconds(1),
				Duration.ofSeconds(-1), Duration.ofSeconds(10), Duration.ofMillis(3500), Duration.ofMillis(-3500),
				Duration.ofSeconds(7, 999_999_999), Duration.ofSeconds(-7, 1), Duration.ofDays(365),
				Duration.ofSeconds(Long.MAX_VALUE, 999_999_999), Duration.ofSeconds(Long.MIN_VALUE),
				Duration.ofSeconds(Long.MAX_VALUE / 2, 500_000_000), Duration.ofSeconds(Long.MIN_VALUE / 2, 1) };
		long[] divisors = { 1, -1, 2, -2, 3, -3, 7, 1000, 1_000_000_000L, 1_000_000_001L, -999_999_999L,
				Long.MAX_VALUE, Long.MIN_VALUE, 0 };
		int differing = 0;
		for (Duration d : durations) {
			for (long by : divisors) {
				String jdk = attempt(() -> d.dividedBy(by));
				String ours = candidate(d, by);
				if (!jdk.equals(ours)) {
					differing++;
				}
				System.out.println(d + " / " + by + " = " + jdk + (jdk.equals(ours) ? "" : " NOT " + ours));
			}
		}
		for (Duration d : durations) {
			for (Duration by : durations) {
				String jdk = attempt(() -> d.dividedBy(by));
				String ours = candidate(d, by);
				if (!jdk.equals(ours)) {
					differing++;
				}
				System.out.println(d + " / " + by + " = " + jdk + (jdk.equals(ours) ? "" : " NOT " + ours));
			}
		}
		System.out.println(attempt(() -> Duration.ofSeconds(1).dividedBy((Duration) null)));
		System.out.println(attempt(() -> Duration.ZERO.dividedBy((Duration) null)));
		// what a division by one answers: the object or another
		Duration held = Duration.ofSeconds(5);
		System.out.println((held.dividedBy(1) == held) + " " + (Duration.ZERO.dividedBy(5) == Duration.ZERO) + " "
				+ (Duration.ofNanos(3).dividedBy(5) == Duration.ZERO));
		long seed = 20261203L;
		int draws = 200_000;
		int seeded = 0;
		for (int i = 0; i < draws; i++) {
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			long seconds = seed >> (int) ((seed >>> 58) & 63);
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			long nanoseconds = Math.floorMod(seed >>> 20, 1_000_000_000L);
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			long by = seed >> (int) ((seed >>> 58) & 63);
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			long other = seed >> (int) ((seed >>> 58) & 63);
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			long otherNanos = Math.floorMod(seed >>> 20, 1_000_000_000L);
			Duration d = Duration.ofSeconds(seconds, nanoseconds);
			Duration e = Duration.ofSeconds(other, otherNanos);
			String a = attempt(() -> d.dividedBy(by));
			String b = attempt(() -> d.dividedBy(e));
			if (!a.equals(candidate(d, by))) {
				seeded++;
				if (seeded < 20) {
					System.out.println("DIFFERS " + d + " / " + by + " = " + a + " NOT " + candidate(d, by));
				}
			}
			if (!b.equals(candidate(d, e))) {
				seeded++;
				if (seeded < 20) {
					System.out.println("DIFFERS " + d + " / " + e + " = " + b + " NOT " + candidate(d, e));
				}
			}
		}
		System.out.println("grid lines differing from the candidate: " + differing + "; seeded draws differing: " + seeded
				+ " of " + 2 * draws);
	}
}
