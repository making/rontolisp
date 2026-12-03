import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class GetFuel {
	public static void main(String[] args) {
		List<Integer> list = new ArrayList<>();
		Map<Integer, Integer> map = new HashMap<>();
		for (int i = 0; i < 20000; i++) {
			list.add(i & 1023);
			map.put(i, i);
		}
		long sum = 0;
		for (int r = 0; r < 20; r++) {
			for (int i = 0; i < 20000; i++) {
				sum += list.get(i) + map.get(i);
			}
		}
		String[] words = new String[1000];
		for (int i = 0; i < words.length; i++) {
			words[i] = "w" + (i % 37);
		}
		int same = 0;
		for (int r = 0; r < 50; r++) {
			for (int i = 1; i < words.length; i++) {
				if (words[i].equals(words[i - 1])) {
					same++;
				}
			}
		}
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 2000; i++) {
			sb.append(words[i % words.length].charAt(0));
		}
		System.out.println(sum + " " + same + " " + sb.length());
	}
}
