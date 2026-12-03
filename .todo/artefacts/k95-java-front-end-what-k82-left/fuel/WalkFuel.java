import java.util.ArrayList;
import java.util.List;

public class WalkFuel {
	public static void main(String[] args) {
		List<Integer> list = new ArrayList<>();
		for (int i = 0; i < 20000; i++) {
			list.add(i & 1023);
		}
		long sum = 0;
		for (int r = 0; r < 20; r++) {
			for (Integer v : list) {
				sum += v;
			}
		}
		System.out.println(sum);
	}
}
