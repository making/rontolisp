import java.util.PriorityQueue;

public class Heap {
	public static void main(String[] args) {
		int n = 1_000_000;
		long seed = 42;
		PriorityQueue<Integer> q = new PriorityQueue<>();
		long t0 = System.nanoTime();
		for (int i = 0; i < n; i++) {
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			q.add((int) (seed >>> 40));
		}
		long sum = 0;
		int last = Integer.MIN_VALUE;
		boolean sorted = true;
		while (!q.isEmpty()) {
			int v = q.poll();
			if (v < last) {
				sorted = false;
			}
			last = v;
			sum += v;
		}
		long t1 = System.nanoTime();
		System.out.println(sum + " " + sorted);
		System.err.println("heap ms " + (t1 - t0) / 1_000_000);
	}
}
