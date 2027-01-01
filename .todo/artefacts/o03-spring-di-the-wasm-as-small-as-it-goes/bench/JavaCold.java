/** What java.lisp converts and scans: a line each, its hash; the argument picks one, for its time. */
public class JavaCold {
	static int next(int seed) {
		return seed * 1103515245 + 12345;
	}

	static int parse(int rounds) {
		String[] s = { "3.14159", "1e10", "-0.001", "123456789.123456789", "1.7976931348623157E308", "4.9E-324", "0x1.8p3",
				"  42.5f ", "NaN", "-Infinity", "9007199254740993", "0.1" };
		long h = 7;
		for (int r = 0; r < rounds; r++) {
			for (String t : s) {
				h = h * 31 + Double.doubleToLongBits(Double.parseDouble(t));
				h = h * 31 + Float.floatToIntBits(Float.parseFloat(t));
			}
		}
		return (int) (h ^ h >>> 32);
	}

	static int bits(int rounds) {
		long h = 7;
		int seed = 1;
		for (int r = 0; r < rounds * 12; r++) {
			seed = next(seed);
			long b = (long) seed << 32 | next(seed) & 0xffffffffL;
			double d = Double.longBitsToDouble(b);
			float f = Float.intBitsToFloat(seed);
			h = h * 31 + (d > 1 ? 1 : 2) + (f > 1 ? 1 : 2);
		}
		return (int) (h ^ h >>> 32);
	}

	static int radix(int rounds) {
		int h = 7;
		int seed = 1;
		for (int r = 0; r < rounds * 4; r++) {
			seed = next(seed);
			h = h * 31 + Integer.toString(seed, 2 + (seed >>> 8) % 35).hashCode();
			h = h * 31 + Long.toString((long) seed * seed, 36).hashCode();
		}
		return h;
	}

	static int format(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds; r++) {
			h = h * 31 + String.format("%.3f|%e|%10.2f|%x|%o|%08d|%,d", r * 1.37, r * 1e-5, -r * 7.25, r, r, r, r * 1000).hashCode();
		}
		return h;
	}

	static int builder(int rounds) {
		int h = 7;
		StringBuilder b = new StringBuilder("the quick brown fox");
		for (int r = 0; r < rounds * 4; r++) {
			for (int i = 0; i < b.length(); i++) {
				h = h * 31 + b.charAt(i);
			}
			b.setCharAt(r % 19, (char) ('a' + r % 26));
			b.append("xyz");
			b.setLength(19);
		}
		return h;
	}

	static int text(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds; r++) {
			h = h * 31 + "  trim me \t".trim().hashCode();
			h = h * 31 + "\u2003 strip me \n".strip().hashCode();
			h = h * 31 + ("   ".isBlank() ? 1 : 2);
			h = h * 31 + "a-b-c-d".replace("-", "+=").hashCode();
			h = h * 31 + "apple".compareTo("apply") + "\u3042x".compareTo("\u3042");
			h = h * 31 + new String("caf\u00e9 \u3042\ud83d\ude00".getBytes(java.nio.charset.StandardCharsets.UTF_8),
					java.nio.charset.StandardCharsets.UTF_8).hashCode();
			h = h * 31 + new String("chars\u3042".toCharArray(), 1, 4).hashCode();
			h = h * 31 + "a,b,,c,".split(",").length;
			h = h * 31 + "ab".repeat(5).hashCode();
		}
		return h;
	}

	public static void main(String[] args) {
		int rounds = Integer.parseInt(args[0]);
		String which = args[1];
		if (which.equals("parse") || which.equals("all")) {
			System.out.println("parse " + parse(rounds));
		}
		if (which.equals("bits") || which.equals("all")) {
			System.out.println("bits " + bits(rounds));
		}
		if (which.equals("radix") || which.equals("all")) {
			System.out.println("radix " + radix(rounds));
		}
		if (which.equals("format") || which.equals("all")) {
			System.out.println("format " + format(rounds));
		}
		if (which.equals("builder") || which.equals("all")) {
			System.out.println("builder " + builder(rounds));
		}
		if (which.equals("text") || which.equals("all")) {
			System.out.println("text " + text(rounds));
		}
	}
}
