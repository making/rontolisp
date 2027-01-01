import java.util.regex.Pattern;

/** The Unicode tests of a pattern over the code points: a count and a hash a property. */
public class UniProbe {
	public static void main(String[] args) {
		String[] patterns = { "\\p{L}", "\\p{Lu}", "\\p{M}", "\\p{N}", "\\p{P}", "\\p{S}", "\\p{Z}", "\\p{C}", "\\p{Cn}",
				"\\p{IsAlphabetic}", "\\p{IsIdeographic}", "\\p{IsWhite_Space}", "\\p{IsUppercase}", "\\p{IsLowercase}",
				"\\p{IsTitlecase}", "\\p{IsPunctuation}", "\\p{IsControl}", "\\p{IsHex_Digit}", "\\p{IsDigit}",
				"\\p{IsJoin_Control}", "\\p{IsNoncharacter_Code_Point}", "\\p{IsAssigned}", "\\p{IsEmoji}",
				"\\p{IsExtended_Pictographic}", "\\p{javaJavaIdentifierStart}", "\\p{javaJavaIdentifierPart}",
				"\\p{javaMirrored}", "\\p{javaUnicodeIdentifierPart}", "\\p{IsHan}", "\\p{InHiragana}", "(?U)\\w", "(?U)\\d",
				"(?U)\\s", "(?U)\\p{Graph}", "(?U)\\p{Print}", "(?U)\\p{Punct}", "(?U)\\p{Alpha}", "(?iu)\u03c3", "(?U)\\b.\\b", "\\X",
				"\\X\\b{g}" };
		for (String s : patterns) {
			Pattern p;
			try {
				p = Pattern.compile(s);
			}
			catch (RuntimeException e) {
				System.out.println(s + " " + e.getClass().getName());
				continue;
			}
			int count = 0;
			int hash = 7;
			for (int c = 0; c < 1114112; c += c < 0x1000 ? 1 : 37) {
				if (c >= 0xD800 && c < 0xE000) {
					continue;
				}
				if (p.matcher(new String(Character.toChars(c))).matches()) {
					count++;
					hash = hash * 31 + c;
				}
			}
			System.out.println(s.replace("\u03c3", "sigma") + " " + count + " " + hash);
		}
	}
}
