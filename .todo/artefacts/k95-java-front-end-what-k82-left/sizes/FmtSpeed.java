public class FmtSpeed {
	public static void main(String[] args) {
		long t0 = System.nanoTime();
		int total = 0;
		for (int i = 0; i < 20000; i++) {
			total += String.format("%-8s|%05d|%x and %,d", "item", i, i, i * 1000).length();
		}
		long t1 = System.nanoTime();
		for (int i = 0; i < 20000; i++) {
			total += String.format("%.2f %10.3e", i * 0.25, i * 1.5).length();
		}
		long t2 = System.nanoTime();
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 100000; i++) {
			sb.setLength(0);
			sb.append(i * 0.125);
			total += sb.length();
		}
		long t3 = System.nanoTime();
		System.out.println(total);
		System.err.println("ints ms " + (t1 - t0) / 1000000 + ", doubles ms " + (t2 - t1) / 1000000 + ", double text ms " + (t3 - t2) / 1000000);
	}
}
