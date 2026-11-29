public class Cmp {
	static int[] values(int n) {
		int[] v = new int[n];
		long seed = 42;
		for (int i = 0; i < n; i++) {
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			v[i] = (int) (seed >>> 40);
		}
		return v;
	}

	public static void main(String[] args) {
		int n = 1 << 16;
		int rounds = 300;
		int[] raw = values(n);
		Integer[] boxed = new Integer[n];
		Object[] objects = new Object[n];
		for (int i = 0; i < n; i++) {
			boxed[i] = raw[i];
			objects[i] = raw[i];
		}
		long t0 = System.nanoTime();
		long a = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 1; i < n; i++) {
				a += raw[i - 1] < raw[i] ? -1 : raw[i - 1] > raw[i] ? 1 : 0;
			}
		}
		long t1 = System.nanoTime();
		long b = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 1; i < n; i++) {
				b += Integer.compare(raw[i - 1], raw[i]);
			}
		}
		long t2 = System.nanoTime();
		long c = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 1; i < n; i++) {
				c += boxed[i - 1].compareTo(boxed[i]);
			}
		}
		long t3 = System.nanoTime();
		long d = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 1; i < n; i++) {
				@SuppressWarnings("unchecked")
				Comparable<Object> x = (Comparable<Object>) objects[i - 1];
				d += x.compareTo(objects[i]);
			}
		}
		long t4 = System.nanoTime();
		System.out.println(a + " " + b + " " + c + " " + d);
		long calls = (long) rounds * (n - 1);
		System.err.println("inline ns " + (t1 - t0) * 10 / calls / 10.0);
		System.err.println("Integer.compare ns " + (t2 - t1) * 10 / calls / 10.0);
		System.err.println("Integer.compareTo ns " + (t3 - t2) * 10 / calls / 10.0);
		System.err.println("Comparable.compareTo ns " + (t4 - t3) * 10 / calls / 10.0);
	}
}
