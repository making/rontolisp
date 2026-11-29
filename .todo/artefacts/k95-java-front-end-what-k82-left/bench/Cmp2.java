public class Cmp2 {
	public static void main(String[] args) {
		int n = 1 << 16;
		int rounds = 300;
		Integer[] boxed = new Integer[n];
		long seed = 42;
		for (int i = 0; i < n; i++) {
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			boxed[i] = (int) (seed >>> 40);
		}
		long calls = (long) rounds * (n - 1);
		long t0 = System.nanoTime();
		long a = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 1; i < n; i++) {
				a += boxed[i] == null ? 0 : 1;
			}
		}
		long t1 = System.nanoTime();
		long b = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 1; i < n; i++) {
				int x = boxed[i - 1];
				int y = boxed[i];
				b += Integer.compare(x, y);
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
		System.out.println(a + " " + b + " " + c);
		System.err.println("aref ns " + (t1 - t0) * 10 / calls / 10.0);
		System.err.println("unboxed compare ns " + (t2 - t1) * 10 / calls / 10.0);
		System.err.println("compareTo ns " + (t3 - t2) * 10 / calls / 10.0);
	}
}
