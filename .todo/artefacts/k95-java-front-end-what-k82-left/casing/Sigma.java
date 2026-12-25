import java.util.Locale;

// What a JDK takes a code point to be beside a capital sigma that toLowerCase reads:
// P1 a letter before makes the sigma final, P2 a letter before is seen through it,
// Q1 it stands after and keeps the sigma medial, Q2 a letter after is seen through it.
public class Sigma {
	static boolean fin(String text, int at) {
		String low = text.toLowerCase(Locale.ROOT);
		// the sigma's own index among code points
		int[] cps = low.codePoints().toArray();
		int[] src = text.codePoints().toArray();
		// find index 'at' in terms of source code points; lower may expand (0130): compute offset
		int shift = 0;
		for (int i = 0; i < at; i++) {
			shift += new String(Character.toChars(src[i])).toLowerCase(Locale.ROOT).codePointCount(0,
					new String(Character.toChars(src[i])).toLowerCase(Locale.ROOT).length()) - 1;
		}
		int c = cps[at + shift];
		if (c != 0x3C2 && c != 0x3C3) {
			throw new IllegalStateException(text + " " + Integer.toHexString(c));
		}
		return c == 0x3C2;
	}

	static void ranges(String name, boolean[] set) {
		int count = 0;
		int members = 0;
		StringBuilder text = new StringBuilder();
		for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
			if (!set[cp]) {
				continue;
			}
			int end = cp;
			while (end + 1 <= Character.MAX_CODE_POINT && set[end + 1]) {
				end++;
			}
			count++;
			members += end - cp + 1;
			text.append(String.format("%04X", cp));
			if (end > cp) {
				text.append('-').append(String.format("%04X", end));
			}
			text.append(' ');
			cp = end;
		}
		System.out.println(name + ": " + count + " ranges, " + members + " code points");
		System.out.println(text);
	}

	public static void main(String[] args) {
		int n = Character.MAX_CODE_POINT + 1;
		boolean[] p1 = new boolean[n];
		boolean[] p2 = new boolean[n];
		boolean[] q1 = new boolean[n];
		boolean[] q2 = new boolean[n];
		boolean[] cased = new boolean[n];
		boolean[] mapped = new boolean[n];
		for (int cp = 0; cp < n; cp++) {
			if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) {
				continue;
			}
			String c = new String(Character.toChars(cp));
			p1[cp] = fin(c + "\u03A3", 1);
			p2[cp] = fin("A" + c + "\u03A3", 2);
			q1[cp] = !fin("A\u03A3" + c, 1);
			q2[cp] = !fin("A\u03A3" + c + "A", 1);
			cased[cp] = Character.isLowerCase(cp) || Character.isUpperCase(cp) || Character.isTitleCase(cp);
			mapped[cp] = Character.toUpperCase(cp) != cp || Character.toLowerCase(cp) != cp;
		}
		boolean[] seenBefore = new boolean[n];
		boolean[] seenAfter = new boolean[n];
		boolean[] diffP1Q1 = new boolean[n];
		boolean[] diffP2Q2 = new boolean[n];
		boolean[] p1NotCased = new boolean[n];
		boolean[] casedNotP1 = new boolean[n];
		boolean[] p1NotMapped = new boolean[n];
		boolean[] mappedNotP1 = new boolean[n];
		for (int cp = 0; cp < n; cp++) {
			seenBefore[cp] = p2[cp] && !p1[cp];
			seenAfter[cp] = q2[cp] && !q1[cp];
			diffP1Q1[cp] = p1[cp] != q1[cp];
			diffP2Q2[cp] = p2[cp] != q2[cp];
			p1NotCased[cp] = p1[cp] && !cased[cp];
			casedNotP1[cp] = cased[cp] && !p1[cp];
			p1NotMapped[cp] = p1[cp] && !mapped[cp];
			mappedNotP1[cp] = mapped[cp] && !p1[cp];
		}
		ranges("P1 (a letter before)", p1);
		ranges("P2 and not P1 (seen through before)", seenBefore);
		ranges("Q2 and not Q1 (seen through after)", seenAfter);
		ranges("P1 != Q1", diffP1Q1);
		ranges("P2 != Q2", diffP2Q2);
		ranges("P1 and not Character's three cases", p1NotCased);
		ranges("Character's three cases and not P1", casedNotP1);
		ranges("P1 and no case mapping", p1NotMapped);
		ranges("a case mapping and not P1", mappedNotP1);
	}
}
