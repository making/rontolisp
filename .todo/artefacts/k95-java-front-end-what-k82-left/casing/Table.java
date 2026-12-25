import java.util.Locale;

// The characters a JDK's String.toUpperCase writes as several, each after Character's own
// upper case: what is left to say once a text is in Character's upper case. Checks that
// every code point's upper case is that of its Character's upper case.
public class Table {
	public static void main(String[] args) {
		StringBuilder table = new StringBuilder();
		int entries = 0;
		int bytes = 0;
		int wrong = 0;
		int widest = 0;
		for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
			if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) {
				continue;
			}
			String text = new String(Character.toChars(cp));
			String up = text.toUpperCase(Locale.ROOT);
			int simple = Character.toUpperCase(cp);
			String ofSimple = new String(Character.toChars(simple)).toUpperCase(Locale.ROOT);
			if (!up.equals(ofSimple)) {
				wrong++;
				System.out.println("not by its upper case: " + Integer.toHexString(cp));
			}
			if (simple == cp && up.codePointCount(0, up.length()) != 1) {
				entries++;
				widest = Math.max(widest, up.codePointCount(0, up.length()));
				table.append(text).append(up);
				for (int i = up.codePointCount(0, up.length()); i < 3; i++) {
					table.append(' ');
				}
			}
			else if (simple == cp && !up.equals(text)) {
				System.out.println("one to another one: " + Integer.toHexString(cp));
			}
		}
		System.out.println(entries + " entries, widest " + widest + ", " + wrong + " not by their upper case, "
				+ table.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length + " bytes of UTF-8, "
				+ table.codePointCount(0, table.length()) + " characters");
		System.out.println(table);
		StringBuilder codes = new StringBuilder();
		table.codePoints().forEach(c -> codes.append(c == ' ' ? "_" : String.format("%04X", c)).append(' '));
		System.out.println(codes);
		// lower case: the one code point a JDK writes as two, and that Character's lower case of a text
		// without it is the text's
		int lowerWrong = 0;
		for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
			if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE || cp == 0x130 || cp == 0x3A3) {
				continue;
			}
			String text = new String(Character.toChars(cp));
			if (!text.toLowerCase(Locale.ROOT).equals(new String(Character.toChars(Character.toLowerCase(cp))))) {
				lowerWrong++;
			}
		}
		System.out.println("lower case not Character's: " + lowerWrong + "; of 0130: "
				+ "\u0130".toLowerCase(Locale.ROOT).codePoints().mapToObj(Integer::toHexString).toList() + "; of 03A3 alone: "
				+ "\u03A3".toLowerCase(Locale.ROOT).codePoints().mapToObj(Integer::toHexString).toList());
	}
}
