import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Where replaceAll and replaceFirst leave a matcher: what the next find, hasMatch, start
// and the append position say after each, for the text and the function variants.
public class After {
	static String attempt(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	static String state(Matcher m) {
		String now = attempt(m::hasMatch) + " " + attempt(m::start) + "-" + attempt(m::end) + " " + attempt(m::group) + " hit" + m.hitEnd()
				+ " region " + m.regionStart() + "," + m.regionEnd() + " tail[" + m.appendTail(new StringBuilder()) + "]";
		return now + " next " + m.find() + " " + attempt(m::start);
	}

	public static void main(String[] args) {
		String[][] cases = { { "[0-9]+", "ab12cd345ef" }, { "[0-9]+", "abcdef" }, { "x*", "abxxc" }, { "f", "ab12cd345ef" },
				{ "^a", "ab12" } };
		for (String[] each : cases) {
			Pattern p = Pattern.compile(each[0]);
			Matcher all = p.matcher(each[1]);
			System.out.println(each[0] + " over " + each[1] + ": all " + all.replaceAll("-") + " -> " + state(all));
			Matcher first = p.matcher(each[1]);
			System.out.println("  first " + first.replaceFirst("-") + " -> " + state(first));
			Matcher allBy = p.matcher(each[1]);
			System.out.println("  all by " + allBy.replaceAll(r -> "-") + " -> " + state(allBy));
			Matcher firstBy = p.matcher(each[1]);
			System.out.println("  first by " + firstBy.replaceFirst(r -> "-") + " -> " + state(firstBy));
			Matcher region = p.matcher(each[1]).region(1, each[1].length() - 1);
			region.find();
			System.out.println("  in a region " + region.replaceAll("-") + " -> " + state(region));
		}
	}
}
