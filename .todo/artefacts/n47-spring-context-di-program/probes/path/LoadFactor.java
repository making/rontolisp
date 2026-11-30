import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.function.Supplier;

// The refusals of a hash collection made with a capacity and a load factor.
public class LoadFactor {

	static String tried(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.getClass().getName() + ": " + e.getMessage();
		}
	}

	public static void main(String[] args) {
		float[] factors = { 0.75f, 0f, -1f, Float.NaN, 0.1f, Float.POSITIVE_INFINITY, Float.MIN_VALUE };
		int[] capacities = { 16, -1, 0 };
		for (int capacity : capacities) {
			for (float factor : factors) {
				System.out.println(capacity + " " + factor + ": " + tried(() -> new HashSet<String>(capacity, factor))
						+ " | " + tried(() -> new HashMap<String, String>(capacity, factor)) + " | "
						+ tried(() -> new LinkedHashSet<String>(capacity, factor)) + " | "
						+ tried(() -> new LinkedHashMap<String, String>(capacity, factor)));
			}
		}
	}

}
