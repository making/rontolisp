import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Random patterns over random inputs, every answer printed: the same program on a JDK and here. */
public class RegexFuzz {

	static long seed;

	static int next(int bound) {
		seed = (seed * 25214903917L + 11) & 281474976710655L;
		return (int) ((seed >>> 17) % bound);
	}

	static final String[] TEXT = { "a", "b", "c", "A", "B", "0", "1", " ", "_", "-", "\n", "\r", "\u00e9", "\u0301",
			"\u6f22", "\u3042", "\u0131", "K", "\u212a", "\u2028", "\u0085" };

	static final String[] ATOM = { "a", "b", "c", "A", "0", "1", " ", "_", "-", "\\n", "\\r", "\u00e9", "\u6f22",
			"\u3042", ".", "\\d", "\\D", "\\w", "\\W", "\\s", "\\S", "[ab]", "[^ab]", "[a-c0]", "[^\\d\\s]",
			"[a-c&&[^b]]", "[\\w&&[^a]]", "\\b", "\\B", "^", "$", "\\A", "\\z", "\\Z", "\\G", "\\R", "\\X", "\\h", "\\v",
			"\\p{L}", "\\p{Lu}", "\\P{L}", "\\p{IsAlphabetic}", "\\p{Punct}", "\\x61", "\\u0062", "\\Qa.b\\E", "\\07",
			"[\\p{L}&&[^a-c]]", "k", "\\p{IsHan}", "\\b{g}" };

	static final String[] QUANTIFIER = { "*", "+", "?", "*?", "+?", "??", "*+", "++", "?+", "{2}", "{1,2}", "{0,2}?",
			"{2,}", "{1,}?", "{1,3}+", "{0}", "{0,0}", "{3}?" };

	static final String[] PLAIN = { "a", "b", ".", "[ab]", "\\w", "[^a]", "a", "b", "^", "$", "\\b", "[a-c]", "ab", "ba" };

	static final String[] NOISE = { "(", ")", "[", "]", "{", "}", "*", "+", "?", "\\", "|", "^", "&&", "(?", "(?<", "{2",
			"\\p", "\\x", "\\k<n1>", "-", "(?<n1>", "\\E", "\\Q", "(?i)", "(?-i)", "(?s)" };

	static String atom() {
		return next(3) > 0 ? PLAIN[next(PLAIN.length)] : ATOM[next(ATOM.length)];
	}

	static int groups;

	static String pattern(int depth) {
		StringBuilder b = new StringBuilder();
		int parts = 1 + next(3);
		for (int i = 0; i < parts; i++) {
			String atom;
			int kind = depth <= 0 ? 0 : next(10);
			if (kind < 5) {
				atom = atom();
			}
			else if (kind == 5) {
				groups++;
				atom = "(" + pattern(depth - 1) + ")";
			}
			else if (kind == 6) {
				atom = "(?:" + pattern(depth - 1) + "|" + pattern(depth - 1) + ")";
			}
			else if (kind == 7) {
				String[] heads = { "(?=", "(?!", "(?<=", "(?<!", "(?>", "(?i:", "(?m:", "(?s:", "(?iu:", "(?x: ", "(?d:" };
				String head = heads[next(heads.length)];
				atom = head + (head.startsWith("(?<") ? ATOM[next(20)] + (next(2) == 0 ? "{1,2}" : "") : pattern(depth - 1))
						+ ")";
			}
			else if (kind == 8) {
				groups++;
				atom = "(?<n" + groups + ">" + pattern(depth - 1) + ")";
			}
			else {
				atom = groups > 0 ? "\\" + (1 + next(groups)) : ATOM[next(20)];
			}
			b.append(atom);
			if (next(3) == 0) {
				b.append(QUANTIFIER[next(QUANTIFIER.length)]);
			}
		}
		if (depth > 0 && next(5) == 0) {
			b.append('|').append(atom());
		}
		return b.toString();
	}

	static String text() {
		StringBuilder b = new StringBuilder();
		int n = next(11);
		for (int i = 0; i < n; i++) {
			b.append(TEXT[next(next(4) == 0 ? TEXT.length : 2)]);
		}
		return b.toString();
	}

	static String shown(String s) {
		if (s == null) {
			return "null";
		}
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c >= ' ' && c < 127) {
				b.append(c);
			}
			else {
				b.append("\\u").append(Integer.toHexString(c));
			}
		}
		return b.toString();
	}

	static void groups(StringBuilder b, Matcher m) {
		for (int g = 0; g <= m.groupCount(); g++) {
			b.append(' ').append(m.start(g)).append(',').append(m.end(g));
			b.append('=').append(shown(m.group(g)));
		}
	}

	static String run(String pattern, int flags, String text, int limit) {
		StringBuilder b = new StringBuilder();
		Pattern p;
		try {
			p = Pattern.compile(pattern, flags);
		}
		catch (PatternSyntaxException e) {
			return "refused " + e.getIndex() + " " + shown(e.getDescription());
		}
		catch (RuntimeException e) {
			return "refused " + e.getClass().getName();
		}
		try {
			answers(b, p, flags, text, limit);
		}
		catch (RuntimeException e) {
			b.append(" threw ").append(e.getClass().getName());
		}
		return b.toString();
	}

	static void answers(StringBuilder b, Pattern p, int flags, String text, int limit) {
		Matcher m = p.matcher(text);
		int found = 0;
		while (found < 6 && m.find()) {
			groups(b, m);
			b.append(m.hitEnd() ? " h" : " -").append(m.requireEnd() ? "r;" : "-;");
			found++;
		}
		b.append(" | ").append(m.hitEnd()).append(m.requireEnd());
		m.reset();
		b.append(" | ").append(m.matches());
		b.append(m.hitEnd() ? "h" : "-").append(m.requireEnd() ? "r" : "-");
		m.reset();
		b.append(" | ").append(m.lookingAt());
		if (text.length() > 2) {
			m.reset();
			m.region(1, text.length() - 1);
			m.useAnchoringBounds((flags & 1) == 0);
			m.useTransparentBounds((flags & 2) == 0);
			if (m.find()) {
				b.append(" | region");
				groups(b, m);
			}
		}
		b.append(" | ").append(shown(p.matcher(text).replaceAll("<$0>")));
		b.append(" | ").append(shown(p.matcher(text).replaceFirst("x")));
		String[] pieces = p.split(text, limit);
		b.append(" |");
		for (String piece : pieces) {
			b.append(" [").append(shown(piece)).append(']');
		}
	}

	public static void main(String[] args) {
		seed = Long.parseLong(args[0]);
		int count = Integer.parseInt(args[1]);
		List<String> lines = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			groups = 0;
			String pattern = pattern(1 + next(3));
			if (next(10) == 0) {
				int at = next(pattern.length() + 1);
				int cut = next(3) == 0 && at < pattern.length() ? 1 : 0;
				pattern = pattern.substring(0, at) + NOISE[next(NOISE.length)] + pattern.substring(at + cut);
			}
			int flags = next(4) == 0 ? next(16) * 2 : 0;
			flags = flags & ~4;
			String text = text();
			lines.add(i + " /" + shown(pattern) + "/ " + flags + " \"" + shown(text) + "\" -> " + run(pattern, flags, text, next(5) - 1));
		}
		for (String line : lines) {
			System.out.println(line);
		}
	}

}
