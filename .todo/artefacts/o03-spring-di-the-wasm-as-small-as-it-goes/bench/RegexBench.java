import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegexBench {
	static int count(Pattern p, String s) {
		Matcher m = p.matcher(s);
		int n = 0;
		while (m.find()) {
			n += m.end() - m.start();
			for (int g = 1; g <= m.groupCount(); g++) {
				if (m.group(g) != null) {
					n += m.group(g).length();
				}
			}
		}
		return n;
	}

	public static void main(String[] args) {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < 60; i++) {
			b.append("user").append(i).append("@example").append(i % 7).append(".com, ").append(i * 37).append(" [tag-").append(i).append("] The quick\nbrown fox; ");
		}
		String text = b.toString();
		String[] patterns = { "[a-z0-9]+@[a-z0-9]+\\.com", "\\b(\\w+)-(\\d+)\\b", "(?i)the\\s+QUICK", "^brown.*$", "(\\d+)(?=\\s\\[)", "(?<=tag-)\\d+", "(a|b|c|fo?x)+?;", "(?:[^,]*,){2}", "\\d{2,3}", "((\\w)\\w*)@", "\\p{L}++", "(\\w+) (\\w+)$" };
		int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 1;
		long sum = 0;
		for (int r = 0; r < rounds; r++) {
			for (String p : patterns) {
				int n = count(Pattern.compile(p, Pattern.MULTILINE), text);
				sum = sum * 31 + n;
				if (r == 0) {
					System.out.println(p + " " + n);
				}
			}
			sum = sum * 31 + text.replaceAll("(\\w+)@(\\w+)", "$2 at $1").length() + text.split("[,;]\\s*").length;
		}
		System.out.println(sum);
		try {
			Pattern.compile("(a");
		}
		catch (RuntimeException ex) {
			System.out.println(ex.getMessage());
		}
	}
}
