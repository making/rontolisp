import java.math.BigInteger;

public class Digits {
	enum Color {
		RED, GREEN
	}

	static class Plain {
		@Override
		public int hashCode() {
			return 0xCAFE;
		}
	}

	static class Broken extends RuntimeException {
		Broken(String m) {
			super(m);
		}

		@Override
		public String toString() {
			return "Broken<" + getMessage() + ">";
		}
	}

	static void attempt(String name, Runnable r) {
		try {
			r.run();
			System.out.println(name + ": fine");
		}
		catch (RuntimeException e) {
			System.out.println(name + ": " + e + " | " + e.getMessage());
		}
	}

	public static void main(String[] args) {
		int[] ints = { 0, 1, -1, 255, 65535, Integer.MIN_VALUE, Integer.MAX_VALUE };
		for (int i : ints) {
			System.out.println(Integer.toHexString(i) + " " + Integer.toOctalString(i) + " " + Integer.toBinaryString(i)
					+ " " + Integer.toString(i, 36) + " " + Integer.toString(i, 2) + " " + Integer.toUnsignedString(i, 16));
		}
		long[] longs = { 0, 1, -1, 1L << 40, Long.MIN_VALUE, Long.MAX_VALUE };
		for (long l : longs) {
			System.out.println(Long.toHexString(l) + " " + Long.toOctalString(l) + " " + Long.toString(l, 36) + " "
					+ Long.toString(l, 7) + " " + Long.toUnsignedString(l));
		}
		System.out.println(new Plain() instanceof Object ? new Plain().toString() : "");
		System.out.println(String.format("%x|%X|%08x|%#x|%o|%h|%,d|%d|%05d", 255, 255, 48879, 255, 8, "hi", 1234567, -5, 42));
		System.out.println(String.format("%x %d", new BigInteger("123456789012345678901234567890"),
				new BigInteger("-123456789012345678901234567890")));
		System.out.println(new BigInteger("123456789012345678901234567890").toString(16) + " "
				+ new BigInteger("-ff", 16).toString(2) + " " + new BigInteger("zz", 36));
		System.out.println(Double.toHexString(1.5) + " " + Double.toHexString(-0.1) + " " + Float.toHexString(3.25f));
		System.out.println(Integer.toHexString("hello".hashCode()));
		attempt("code point", () -> System.out.println(Character.toString(0x110000)));
		attempt("negative code point", () -> System.out.println(Character.toChars(-1).length));
		attempt("parse", () -> Integer.parseInt("xyz"));
		attempt("radix parse", () -> Integer.parseInt("99", 8));
		attempt("own", () -> {
			throw new Broken("text");
		});
		System.out.println(Color.RED + " " + Color.valueOf("GREEN").ordinal());
		attempt("valueOf", () -> Color.valueOf("BLUE"));
		StringBuilder sb = new StringBuilder();
		sb.append(1).append('x').append(2.5).append(3.5f).append(4L).append(true).append((Object) null).append(new char[] { 'a', 'b' });
		System.out.println(sb);
		System.out.println("" + 1 + 2L + 'c' + 1.0 + 2.0f + null + true);
		System.out.println(java.util.List.of(1, 2, 3) + " " + java.util.Map.of("k", 1) + " " + java.util.Arrays.toString(new int[] { 1, 2 }));
	}
}
