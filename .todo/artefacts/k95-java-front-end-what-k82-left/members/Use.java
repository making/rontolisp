import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Matcher.usePattern and the named groups of a pattern, a matcher and a match result:
// what is kept and what is lost when a matcher changes its pattern, and what kind of map
// namedGroups() answers.
public class Use {
	static String attempt(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	static String state(Matcher m) {
		return attempt(m::hasMatch) + " " + attempt(m::start) + " " + attempt(m::end) + " " + attempt(m::group) + " g"
				+ m.groupCount() + " region " + m.regionStart() + "," + m.regionEnd() + " " + m.hasAnchoringBounds()
				+ m.hasTransparentBounds() + " " + m.pattern() + " | " + m;
	}

	static String finds(Matcher m) {
		List<String> found = new ArrayList<>();
		while (m.find()) {
			found.add(m.start() + "-" + m.end() + (m.groupCount() > 0 ? ":" + m.group(1) : ""));
		}
		return found.toString();
	}

	public static void main(String[] args) {
		Pattern letters = Pattern.compile("([a-z])([a-z])");
		Pattern digits = Pattern.compile("[0-9]+");
		Pattern empty = Pattern.compile("x*");
		// the position is kept, the groups are lost
		Matcher m = letters.matcher("ab12cd345ef");
		System.out.println(m.find() + " " + state(m));
		System.out.println((m.usePattern(digits) == m) + " " + state(m));
		System.out.println(attempt(() -> m.group(1)) + " / " + attempt(() -> m.start(1)) + " / "
				+ attempt(() -> m.toMatchResult().hasMatch()) + " / " + attempt(() -> m.toMatchResult().groupCount()));
		System.out.println(m.find() + " " + state(m));
		System.out.println(m.usePattern(letters).find() + " " + state(m) + " " + m.group(2));
		System.out.println(finds(m.usePattern(digits)) + " " + state(m));
		System.out.println(attempt(() -> m.usePattern(null)) + " " + state(m));
		// after an empty match: where the next find starts
		Matcher e = empty.matcher("abxxc");
		System.out.println(e.find() + " " + state(e));
		System.out.println(e.usePattern(empty).find() + " " + state(e));
		System.out.println(e.usePattern(Pattern.compile("")).find() + " " + state(e));
		System.out.println(e.usePattern(Pattern.compile("")).find() + " " + state(e));
		System.out.println(finds(e.usePattern(Pattern.compile("c?"))) + " " + state(e));
		Matcher same = empty.matcher("abxxc");
		System.out.println(same.find() + " " + same.find() + " " + same.start() + " then " + same.usePattern(empty).find() + " "
				+ same.start() + "-" + same.end());
		// before any search, and after a failed one
		Matcher fresh = letters.matcher("12ab");
		System.out.println(state(fresh.usePattern(digits)) + " -> " + fresh.find() + " " + state(fresh));
		Matcher failed = letters.matcher("a1b2");
		System.out.println(failed.find() + " " + failed.usePattern(digits).find() + " " + state(failed));
		Matcher over = digits.matcher("12ab");
		System.out.println(over.find() + " " + over.find() + " " + over.usePattern(letters).find() + " " + state(over));
		// matches and lookingAt after a change, and the region and its bounds
		Matcher r = letters.matcher("ab12cd345ef").region(2, 9).useAnchoringBounds(false).useTransparentBounds(true);
		System.out.println(r.find() + " " + state(r));
		System.out.println(state(r.usePattern(digits)) + " -> " + r.lookingAt() + " " + state(r));
		System.out.println(r.usePattern(Pattern.compile("^[0-9]+")).find() + " " + state(r));
		System.out.println(r.usePattern(Pattern.compile("12cd345")).matches() + " " + state(r));
		System.out.println(r.usePattern(Pattern.compile("(?<=ab)12")).reset().region(2, 9).find() + " " + state(r));
		// hitEnd and requireEnd after a change
		Matcher h = Pattern.compile("345ef$").matcher("ab12cd345ef");
		System.out.println(h.find() + " " + h.hitEnd() + h.requireEnd() + " -> " + attempt(() -> h.usePattern(digits).hitEnd())
				+ " " + attempt(h::requireEnd));
		// the append position is kept
		Matcher a = letters.matcher("ab12cd345ef");
		StringBuilder out = new StringBuilder();
		a.find();
		a.appendReplacement(out, "<$2$1>");
		a.usePattern(digits);
		System.out.println(out + " " + attempt(() -> a.appendReplacement(new StringBuilder(), "x")));
		a.find();
		a.appendReplacement(out, "#");
		a.usePattern(letters);
		a.find();
		a.appendReplacement(out, "<$2$1>");
		System.out.println(a.appendTail(out));
		// results and replaceAll after a change
		Matcher s = letters.matcher("ab12cd345ef");
		s.find();
		System.out.println(s.usePattern(digits).results().map(MatchResult::group).toList() + " "
				+ s.usePattern(letters).replaceAll("-") + " " + s.usePattern(digits).replaceFirst("-"));
		// a match result made before the change keeps its match
		Matcher k = Pattern.compile("(?<first>[a-z])(?<second>[a-z])").matcher("ab12");
		k.find();
		MatchResult kept = k.toMatchResult();
		k.usePattern(digits);
		System.out.println(kept.group("second") + kept.group(1) + " " + kept.namedGroups().size() + " " + attempt(() -> k.group("first"))
				+ " " + attempt(k::namedGroups));
		// the named groups
		Pattern named = Pattern.compile("(?<year>[0-9]{4})-(?<month>[0-9]{2})(-(?<day>[0-9]{2}))?(x)");
		Map<String, Integer> groups = named.namedGroups();
		System.out.println(new TreeMap<>(groups) + " " + groups.size() + " " + groups.get("day") + " " + groups.get("none") + " "
				+ groups.containsKey("year") + " " + attempt(() -> groups.put("z", 1)) + " " + attempt(() -> groups.remove("day"))
				+ " " + attempt(() -> { groups.clear(); return "cleared"; }) + " " + attempt(() -> groups.get(null)) + " " + attempt(() -> groups.containsKey(null))
				+ " " + attempt(() -> groups.containsValue(null)));
		System.out.println((named.namedGroups() == named.namedGroups()) + " " + named.namedGroups().equals(groups) + " "
				+ groups.getClass().getName() + " " + Pattern.compile("a").namedGroups() + " "
				+ Pattern.compile("a").namedGroups().getClass().getName() + " "
				+ (Pattern.compile("a").namedGroups() == Pattern.compile("b").namedGroups()) + " "
				+ ((Object) Pattern.compile("a").namedGroups() == (Object) Map.of()));
		Matcher n = named.matcher("2026-12");
		System.out.println(new TreeMap<>(n.namedGroups()) + " " + (n.namedGroups() == named.namedGroups()) + " " + n.matches() + " "
				+ new TreeMap<>(n.toMatchResult().namedGroups()) + " " + (n.toMatchResult().namedGroups() == groups) + " "
				+ new TreeMap<>(n.usePattern(letters).namedGroups()) + " " + attempt(() -> n.namedGroups().put("a", 1)));
		// a match result of the program's own class has the default's refusal
		MatchResult own = new MatchResult() {
			public int start() { return 0; }
			public int start(int group) { return 0; }
			public int end() { return 0; }
			public int end(int group) { return 0; }
			public String group() { return ""; }
			public String group(int group) { return ""; }
			public int groupCount() { return 0; }
		};
		System.out.println(attempt(own::namedGroups) + " " + attempt(own::hasMatch) + " " + attempt(() -> own.start("a")) + " "
				+ attempt(() -> own.end("a")) + " " + attempt(() -> own.group("a")));
		// one name: the iteration order of two is asked of several pairs
		for (String[] pair : new String[][] { { "a", "b" }, { "b", "a" }, { "year", "month" }, { "x1", "x2" }, { "k", "v" } }) {
			Map<String, Integer> two = Pattern.compile("(?<" + pair[0] + ">.)(?<" + pair[1] + ">.)").namedGroups();
			System.out.print(two + " ");
		}
		System.out.println();
	}
}
