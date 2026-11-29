import java.util.ArrayList;
import java.util.List;

public class Walk {
	public static void main(String[] args) {
		int n = 1_000_000;
		long t0 = System.nanoTime();
		List<Integer> list = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			list.add(i & 1023);
		}
		long t1 = System.nanoTime();
		long sum = 0;
		for (int r = 0; r < 10; r++) {
			for (Integer v : list) {
				sum += v;
			}
		}
		long t2 = System.nanoTime();
		long sum2 = 0;
		for (int r = 0; r < 10; r++) {
			for (int i = 0; i < n; i++) {
				sum2 += list.get(i);
			}
		}
		long t3 = System.nanoTime();
		Integer[] array = list.toArray(new Integer[0]);
		long sum3 = 0;
		for (int r = 0; r < 10; r++) {
			for (Integer v : array) {
				sum3 += v;
			}
		}
		long t4 = System.nanoTime();
		System.out.println(sum + " " + sum2 + " " + sum3);
		System.err.println("add ns " + (t1 - t0) / n);
		System.err.println("iterator ns " + (t2 - t1) / (10L * n));
		System.err.println("get ns " + (t3 - t2) / (10L * n));
		System.err.println("array for ns " + (t4 - t3) / (10L * n));
	}
}
