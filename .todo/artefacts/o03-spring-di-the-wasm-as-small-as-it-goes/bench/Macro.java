import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// The library's collections and strings: maps, lists, a sort, a builder.
public class Macro {

	record Entry(String name, int weight) {
	}

	public static void main(String[] args) {
		List<String> words = new ArrayList<>();
		for (int i = 0; i < 2000; i++) {
			words.add("w" + (i * 7919 % 257));
		}
		long total = 0;
		for (int round = 0; round < 1200; round++) {
			Map<String, Integer> counts = new HashMap<>();
			for (String w : words) {
				counts.merge(w, 1, Integer::sum);
			}
			List<Entry> entries = new ArrayList<>();
			for (Map.Entry<String, Integer> e : counts.entrySet()) {
				entries.add(new Entry(e.getKey(), e.getValue() * 31 + round));
			}
			Collections.sort(entries, (a, b) -> a.weight() != b.weight() ? Integer.compare(a.weight(), b.weight())
					: a.name().compareTo(b.name()));
			TreeMap<Integer, String> byWeight = new TreeMap<>();
			for (Entry e : entries) {
				byWeight.put(e.weight(), e.name());
			}
			StringBuilder sb = new StringBuilder();
			for (Map.Entry<Integer, String> e : byWeight.entrySet()) {
				sb.append(e.getValue()).append('=').append(e.getKey()).append(';');
			}
			total += sb.length() + sb.toString().hashCode() % 1000;
		}
		System.out.println(total);
	}

}
