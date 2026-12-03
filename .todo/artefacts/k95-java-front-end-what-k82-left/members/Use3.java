import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// A name asked of a matcher and of its snapshot with no match: which refusal comes first.
public class Use3 {
	static String attempt(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	public static void main(String[] args) {
		Matcher m = Pattern.compile("(?<one>[a-z])").matcher("1a");
		MatchResult snapshot = m.toMatchResult();
		System.out.println(attempt(() -> m.group("zzz")) + " | " + attempt(() -> m.start("zzz")) + " | " + attempt(() -> m.end("zzz")) + " | "
				+ attempt(() -> m.group("one")) + " | " + attempt(() -> m.group(null)) + " | " + attempt(() -> m.start(null)));
		System.out.println(attempt(() -> snapshot.group("zzz")) + " | " + attempt(() -> snapshot.start("zzz")) + " | "
				+ attempt(() -> snapshot.end("zzz")) + " | " + attempt(() -> snapshot.group("one")) + " | "
				+ attempt(() -> snapshot.group(null)) + " | " + attempt(() -> snapshot.start(null)) + " | "
				+ attempt(() -> snapshot.group(5)) + " | " + attempt(() -> snapshot.start(5)) + " | " + attempt(snapshot::group));
		// a null name asked of a result whose names are refused: which refusal comes first
		MatchResult bare = new MatchResult() {
			public int start() { return 0; }
			public int start(int group) { return 0; }
			public int end() { return 0; }
			public int end(int group) { return 0; }
			public String group() { return ""; }
			public String group(int group) { return ""; }
			public int groupCount() { return 0; }
		};
		System.out.println(attempt(() -> bare.start(null)) + " | " + attempt(() -> bare.group(null)) + " | " + attempt(() -> bare.end("a")));
		m.find();
		MatchResult found = m.toMatchResult();
		System.out.println(attempt(() -> m.group("zzz")) + " | " + attempt(() -> found.group("zzz")) + " | " + found.group("one")
				+ found.start("one") + found.end("one") + " | " + attempt(() -> found.group(5)));
	}
}
