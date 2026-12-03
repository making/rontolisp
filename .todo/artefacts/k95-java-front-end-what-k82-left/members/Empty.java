import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

// Collections.EMPTY_LIST, EMPTY_SET and EMPTY_MAP: the objects the methods answer, or others.
public class Empty {
	static String attempt(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	public static void main(String[] args) {
		List list = Collections.EMPTY_LIST;
		Set set = Collections.EMPTY_SET;
		Map map = Collections.EMPTY_MAP;
		System.out.println(list + " " + set + " " + map + " " + list.size() + set.size() + map.size());
		System.out.println((list == Collections.emptyList()) + " " + (set == Collections.emptySet()) + " "
				+ (map == Collections.emptyMap()) + " " + (Collections.EMPTY_LIST == Collections.EMPTY_LIST) + " "
				+ (list == (Object) List.of()) + " " + list.equals(List.of()) + set.equals(Set.of()) + map.equals(Map.of()));
		System.out.println(attempt(() -> list.add("a")) + " " + attempt(() -> set.add("a")) + " " + attempt(() -> map.put("a", "b"))
				+ " " + attempt(() -> list.get(0)) + " " + list.contains(null) + set.contains(null) + map.containsKey(null) + " "
				+ list.getClass().getName() + " " + set.getClass().getName() + " " + map.getClass().getName());
		List<String> typed = Collections.EMPTY_LIST;
		System.out.println(typed.isEmpty() + " " + typed.iterator().hasNext() + " " + list.hashCode() + set.hashCode() + map.hashCode());
	}
}
