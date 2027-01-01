import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

// A lambda of another number of parameters called through an unchecked conversion, caught
// by nobody: what the JDK prints, in which order, and what it exits with.
public class CountUncaught {

	static int argument(int n) {
		System.out.println("argument " + n + " evaluated");
		return n;
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	public static void main(String[] args) {
		Supplier<String> none = () -> "none";
		List<Function<Integer, String>> made = new ArrayList<>();
		made.add(n -> "one " + n);
		((List) made).add(none);
		try {
			for (int i = 0; i < 2; i++) {
				System.out.println(made.get(i).apply(argument(i)));
			}
			System.out.println("not reached");
		}
		finally {
			System.out.println("finally");
		}
	}

}
