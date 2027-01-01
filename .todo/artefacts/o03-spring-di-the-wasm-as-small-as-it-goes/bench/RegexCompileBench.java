import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegexCompileBench {
	public static void main(String[] args) {
		String[] patterns = { "[a-z0-9]+@[a-z0-9]+\\.com", "\\b(\\w+)-(\\d+)\\b", "(?i)the\\s+QUICK", "^brown.*$", "(\\d+)(?=\\s\\[)", "(?<=tag-)\\d+", "(a|b|c|fo?x)+?;", "(?:[^,]*,){2}", "\\d{2,3}", "((\\w)\\w*)@", "[\\x41-\\x5a&&[^EIOU]]+", "(\\w+) (\\w+)$" };
		int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 1;
		int sum = 0;
		for (int r = 0; r < rounds; r++) {
			for (String p : patterns) {
				Matcher m = Pattern.compile(p, Pattern.MULTILINE).matcher("user12@example4.com, [tag-3] the quick\nbrown fox; BCD");
				sum = sum * 31 + (m.find() ? m.end() : -1);
			}
		}
		System.out.println(sum);
	}
}
