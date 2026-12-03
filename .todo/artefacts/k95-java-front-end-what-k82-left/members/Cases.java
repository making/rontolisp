import java.util.Locale;

// String.toUpperCase and toLowerCase against Character's: every code point whose text
// maps to more than one character, or to another character than Character's mapping.
public class Cases {
	public static void main(String[] args) {
		int upperMany = 0;
		int upperOther = 0;
		int lowerMany = 0;
		int lowerOther = 0;
		StringBuilder upper = new StringBuilder();
		StringBuilder lower = new StringBuilder();
		for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
			if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) {
				continue;
			}
			String text = new String(Character.toChars(cp));
			String up = text.toUpperCase(Locale.ROOT);
			String low = text.toLowerCase(Locale.ROOT);
			if (up.codePointCount(0, up.length()) != 1) {
				upperMany++;
				upper.append(String.format("%04X", cp)).append('>');
				up.codePoints().forEach(c -> upper.append(String.format("%04X", c)).append('.'));
				upper.append(' ');
			}
			else if (up.codePointAt(0) != Character.toUpperCase(cp)) {
				upperOther++;
				upper.append(String.format("!%04X>%04X/%04X ", cp, up.codePointAt(0), Character.toUpperCase(cp)));
			}
			if (low.codePointCount(0, low.length()) != 1) {
				lowerMany++;
				lower.append(String.format("%04X", cp)).append('>');
				low.codePoints().forEach(c -> lower.append(String.format("%04X", c)).append('.'));
				lower.append(' ');
			}
			else if (low.codePointAt(0) != Character.toLowerCase(cp)) {
				lowerOther++;
				lower.append(String.format("!%04X>%04X/%04X ", cp, low.codePointAt(0), Character.toLowerCase(cp)));
			}
		}
		System.out.println("upper: " + upperMany + " to several, " + upperOther + " to another");
		System.out.println(upper);
		System.out.println("lower: " + lowerMany + " to several, " + lowerOther + " to another");
		System.out.println(lower);
		// a sigma at the end of a word, and what stands around it
		for (String word : new String[] { "ΟΔΟΣ", "ΟΔΟΣ ΟΔΟΣ", "Σ", "ΑΣ", "ΣΑ", "ΑΣ.", "ΑΣ'Α", "Α.Σ", "ΑΣΣ", "aΣ", "1Σ", "Α Σ", "ΑΣ́", "ΆΣ" }) {
			System.out.print(word.toLowerCase(Locale.ROOT) + "|");
		}
		System.out.println();
		System.out.println("ß".toUpperCase() + " " + "straße".toUpperCase() + " " + "ﬁn".toUpperCase() + " " + "İ".toLowerCase(Locale.ROOT).length() + " "
				+ "ǰ".toUpperCase().length() + " " + "ŉ".toUpperCase());
	}
}
