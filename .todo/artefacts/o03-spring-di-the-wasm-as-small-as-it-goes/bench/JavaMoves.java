import java.util.Arrays;

/** What java.lisp moves and searches: a line each, its hash; the argument picks one, for its time. */
public class JavaMoves {
	static int rotate(int rounds) {
		int h = 7;
		long g = 11;
		for (int r = 0; r < rounds * 20; r++) {
			h = Integer.rotateLeft(h * 31 + r, r) ^ Integer.rotateRight(h, 7);
			g = Long.rotateLeft(g * 31 + h, r) ^ Long.rotateRight(g, 9);
		}
		return h * 31 + (int) (g ^ g >>> 32);
	}

	static int regions(int rounds) {
		int h = 7;
		String s = "the quick brown fox jumps";
		for (int r = 0; r < rounds * 5; r++) {
			h = h * 31 + (s.regionMatches(true, r % 25 - 2, "QUICK", 0, 3) ? 1 : 2);
			h = h * 31 + (s.regionMatches(r % 25, "xquick", 1, 4) ? 1 : 2);
			h = h * 31 + (s.startsWith("brown", r % 20) ? 1 : 2);
			h = h * 31 + (s.startsWith("the") ? 1 : 2) + (s.endsWith("fox") ? 1 : 2);
		}
		h = h * 31 + (s.regionMatches(Integer.MAX_VALUE, "a", Integer.MIN_VALUE, Integer.MIN_VALUE) ? 1 : 2);
		h = h * 31 + (s.startsWith("a", Integer.MAX_VALUE) ? 1 : 2) + (s.startsWith("", s.length()) ? 1 : 2);
		return h;
	}

	static int repeats(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds; r++) {
			h = h * 31 + "ab".repeat(r % 40).hashCode() + "".repeat(r).length();
		}
		return h;
	}

	static int builder(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds; r++) {
			StringBuilder b = new StringBuilder("the quick brown fox");
			b.insert(3, "XYZ").insert(0, 42).insert(b.length(), "end").delete(5, 9).deleteCharAt(2).delete(18, 1000);
			b.replace(1, 3, "longer text").setLength(20);
			b.setLength(24);
			h = h * 31 + b.toString().hashCode();
		}
		return h;
	}

	static int copies(int rounds) {
		int h = 7;
		int[] a = new int[40];
		long[] l = new long[40];
		Object[] o = new Object[40];
		for (int r = 0; r < rounds * 5; r++) {
			a[r % 40] = r;
			System.arraycopy(a, r % 10, a, r % 13, 20);
			l[r % 40] = a[r % 39];
			System.arraycopy(l, 1, l, 2, 30);
			o[r % 40] = a[r % 7];
			System.arraycopy(o, 2, o, 1, 30);
			h = h * 31 + a[(r + 5) % 40] + (int) l[(r + 3) % 40] + (o[r % 40] == null ? 1 : 2);
		}
		return h;
	}

	static int sorts(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds / 4; r++) {
			int[] a = new int[30];
			long[] l = new long[30];
			double[] d = new double[30];
			for (int i = 0; i < 30; i++) {
				h = h * 1103515245 + 12345;
				a[i] = h;
				l[i] = (long) h * h;
				d[i] = h / 3.0;
			}
			Arrays.sort(a);
			Arrays.sort(l, 3, 20);
			Arrays.sort(d);
			h = h * 31 + Arrays.hashCode(a) + Arrays.hashCode(l) + Arrays.hashCode(d);
		}
		return h;
	}

	static int chars(int rounds) {
		int h = 7;
		String s = "the quick brown fox jumps over";
		for (int r = 0; r < rounds * 5; r++) {
			h = h * 31 + s.indexOf('o', r % 30 - 3) + s.lastIndexOf('o', r % 34 - 2) + s.indexOf('q') + s.lastIndexOf('e');
			h = h * 31 + Character.digit('\u0661', 10) + Character.digit(0x1d7d9, 10) + Character.digit('f', 16);
		}
		h = h * 31 + s.indexOf(-1, 0) + s.lastIndexOf(Integer.MAX_VALUE, Integer.MAX_VALUE) + s.indexOf('t', Integer.MIN_VALUE);
		h = h * 31 + Character.digit(Integer.MIN_VALUE, 10) + Character.digit(Integer.MAX_VALUE, 10) + Character.digit(0x10ffff, 10);
		return h;
	}

	static int doubles(int rounds) {
		int h = 7;
		double d = 1.5;
		for (int r = 0; r < rounds * 5; r++) {
			d = d * 1.0000001 + r;
			h = h * 31 + Double.hashCode(d) + Double.compare(d, r) + Double.valueOf(d).hashCode();
		}
		return h;
	}

	static int radix(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds * 2; r++) {
			h = h * 1103515245 + 12345;
			h = h * 31 + Integer.toString(h, 7).hashCode() + Long.toString((long) h * h, 36).hashCode();
		}
		return h;
	}

	static int replaces(int rounds) {
		int h = 7;
		for (int r = 0; r < rounds; r++) {
			h = h * 31 + "a-b-c-d-e-f-g".replace("-", "+=").hashCode() + "abc".replace("", "-").hashCode();
		}
		return h;
	}

	public static void main(String[] args) {
		int rounds = Integer.parseInt(args[0]);
		String which = args[1];
		if (which.equals("rotate") || which.equals("all")) {
			System.out.println("rotate " + rotate(rounds));
		}
		if (which.equals("regions") || which.equals("all")) {
			System.out.println("regions " + regions(rounds));
		}
		if (which.equals("repeats") || which.equals("all")) {
			System.out.println("repeats " + repeats(rounds));
		}
		if (which.equals("builder") || which.equals("all")) {
			System.out.println("builder " + builder(rounds));
		}
		if (which.equals("copies") || which.equals("all")) {
			System.out.println("copies " + copies(rounds));
		}
		if (which.equals("sorts") || which.equals("all")) {
			System.out.println("sorts " + sorts(rounds));
		}
		if (which.equals("chars") || which.equals("all")) {
			System.out.println("chars " + chars(rounds));
		}
		if (which.equals("doubles") || which.equals("all")) {
			System.out.println("doubles " + doubles(rounds));
		}
		if (which.equals("radix") || which.equals("all")) {
			System.out.println("radix " + radix(rounds));
		}
		if (which.equals("replaces") || which.equals("all")) {
			System.out.println("replaces " + replaces(rounds));
		}
	}
}
