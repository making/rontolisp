import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// What Use.java left open: the groups of the new pattern after usePattern, where a find
// starts after a failed search and a change, and the defaults of MatchResult over a
// namedGroups() of the program's own.
public class Use2 {
	static String attempt(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	public static void main(String[] args) {
		Pattern letters = Pattern.compile("(?<one>[a-z])(?<two>[a-z])");
		Pattern digits = Pattern.compile("[0-9]+");
		Pattern pairs = Pattern.compile("(?<left>[0-9])(?<right>[0-9])?");
		Matcher m = digits.matcher("ab12cd");
		System.out.println(m.find() + " " + m.start() + "-" + m.end());
		m.usePattern(letters);
		System.out.println(m.hasMatch() + " " + attempt(m::start) + " " + attempt(() -> m.start(0)) + " " + attempt(m::end) + " "
				+ attempt(() -> m.end(0)) + " " + attempt(m::group) + " " + attempt(() -> m.group(0)) + " | "
				+ attempt(() -> m.start(1)) + " " + attempt(() -> m.end(1)) + " " + attempt(() -> m.group(1)) + " "
				+ attempt(() -> m.start(2)) + " " + attempt(() -> m.group(2)) + " " + attempt(() -> m.start(3)) + " | "
				+ attempt(() -> m.start("one")) + " " + attempt(() -> m.end("two")) + " " + attempt(() -> m.group("two")) + " "
				+ attempt(() -> m.group("left")) + " | " + m.groupCount());
		System.out.println(m.find() + " " + m.start() + "-" + m.end() + " " + m.group("two"));
		// after a failed search
		Matcher f = digits.matcher("ab12");
		System.out.println(f.find() + " " + f.find() + " " + attempt(f::start) + " -> " + f.usePattern(letters).hasMatch() + " "
				+ f.find() + " " + attempt(f::start));
		Matcher g = digits.matcher("ab12");
		System.out.println(g.find() + " " + g.find() + " " + g.find() + " -> " + g.usePattern(pairs).find() + " " + attempt(g::start));
		Matcher never = letters.matcher("ab12");
		System.out.println(never.find() + " " + never.find() + " -> " + never.usePattern(digits).find() + " " + attempt(never::start)
				+ " " + never.usePattern(letters).find() + " " + never.find(0) + " " + never.start());
		// find(int) and reset after a change
		Matcher r = digits.matcher("ab12cd34");
		r.find();
		r.usePattern(letters);
		System.out.println(r.find(0) + " " + r.start() + " " + r.group("two") + " " + r.usePattern(digits).reset().find() + " "
				+ r.start() + " " + r.usePattern(pairs).reset("9").matches() + " " + r.group("left") + r.group("right"));
		// lookingAt and matches right after a change take the region, not the position
		Matcher l = letters.matcher("ab12cd34");
		l.find();
		System.out.println(l.usePattern(digits).lookingAt() + " " + l.usePattern(letters).lookingAt() + " " + l.start() + " "
				+ l.usePattern(Pattern.compile(".*")).matches() + " " + l.end());
		// the same pattern again
		Matcher again = letters.matcher("abcd");
		again.find();
		System.out.println(attempt(() -> again.usePattern(letters).group()) + " " + again.hasMatch() + " " + again.find() + " "
				+ again.group());
		// the defaults of MatchResult
		MatchResult own = new MatchResult() {
			public int start() { return 5; }
			public int start(int group) { return 10 + group; }
			public int end() { return 6; }
			public int end(int group) { return 20 + group; }
			public String group() { return "whole"; }
			public String group(int group) { return "g" + group; }
			public int groupCount() { return 2; }
			public Map<String, Integer> namedGroups() { return Map.of("a", 1, "b", 2, "far", 7); }
		};
		System.out.println(attempt(() -> own.start("a")) + " " + attempt(() -> own.end("b")) + " " + attempt(() -> own.group("b")) + " "
				+ attempt(() -> own.start("far")) + " " + attempt(() -> own.group("far")) + " " + attempt(() -> own.start("none")) + " "
				+ attempt(() -> own.end("none")) + " " + attempt(() -> own.group("none")) + " " + attempt(() -> own.start(null)) + " "
				+ attempt(own::hasMatch));
		MatchResult nothing = new MatchResult() {
			public int start() { return 5; }
			public int start(int group) { return 10 + group; }
			public int end() { return 6; }
			public int end(int group) { return 20 + group; }
			public String group() { return "whole"; }
			public String group(int group) { return "g" + group; }
			public int groupCount() { return 2; }
			public boolean hasMatch() { return false; }
			public Map<String, Integer> namedGroups() { return Map.of("a", 1); }
		};
		System.out.println(attempt(() -> nothing.start("a")) + " " + attempt(() -> nothing.group("a")) + " " + attempt(() -> nothing.start("z")));
		// a snapshot's named groups, and the names of a matcher with no match
		Matcher s = letters.matcher("ab");
		MatchResult before = s.toMatchResult();
		System.out.println(before.namedGroups().size() + " " + attempt(() -> before.start("one")) + " " + attempt(() -> before.group("zzz"))
				+ " " + attempt(() -> before.group(null)) + " " + s.namedGroups().get("two") + " " + s.matches() + " "
				+ s.toMatchResult().namedGroups().get("one") + s.toMatchResult().start("two"));
	}
}
