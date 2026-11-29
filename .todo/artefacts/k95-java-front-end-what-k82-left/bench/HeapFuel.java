import java.util.PriorityQueue;

public class HeapFuel {
	public static void main(String[] args) {
		long seed = 42;
		PriorityQueue<Integer> q = new PriorityQueue<>();
		for (int i = 0; i < 20_000; i++) {
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			q.add((int) (seed >>> 40));
		}
		long sum = 0;
		while (!q.isEmpty()) {
			sum += q.poll();
		}
		System.out.println(sum);
	}
}
