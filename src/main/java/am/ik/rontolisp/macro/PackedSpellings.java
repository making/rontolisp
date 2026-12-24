package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispSymbol;

/**
 * A sorted list of symbol spellings as one front-coded string, the form the baked package
 * table carries a symbol universe in ({@link LispMacroExpander#injectBakedPackageTable})
 * and the lookups' rows their entries ({@link LispMacroExpander#injectBakedAccess}): per
 * spelling a character for the number of leading characters it shares with the one before
 * it, a character for the length of the rest, each {@code (code-char (+ 48 n))}, then the
 * rest. The lengths count characters (code points), as {@code %split-packed}, the decoder
 * of the compiled programs, does. Any character may be in a spelling.
 */
public final class PackedSpellings {

	/**
	 * The mark of 0. Past {@code #}, so no mark before a name makes a {@code #C}, which a
	 * program that reads at run time takes for a complex literal
	 * ({@code compiler/ComplexCapability}).
	 */
	private static final int MARK = '0';

	/**
	 * The longest shared run a mark spells within ASCII, which keeps the string's
	 * characters one byte each.
	 */
	private static final int MAX_SHARED = '}' - MARK;

	private PackedSpellings() {
	}

	/**
	 * Packs the spellings of canonically spelled symbols.
	 * @param symbols the symbols; sorted ones share the most
	 * @return the packed string, empty when there is nothing to pack
	 */
	public static String pack(List<LispSymbol> symbols) {
		return packStrings(symbols.stream().map(LispSymbol::name).toList());
	}

	/**
	 * Packs strings as {@link #pack} packs the spellings of symbols.
	 * @param strings the strings; sorted ones share the most
	 * @return the packed string, empty when there is nothing to pack
	 */
	static String packStrings(List<String> strings) {
		StringBuilder packed = new StringBuilder();
		int[] previous = {};
		for (String string : strings) {
			int[] spelling = string.codePoints().toArray();
			int limit = Math.min(MAX_SHARED, Math.min(previous.length, spelling.length));
			int shared = 0;
			while (shared < limit && previous[shared] == spelling[shared]) {
				shared++;
			}
			int rest = spelling.length - shared;
			packed.appendCodePoint(MARK + shared).appendCodePoint(MARK + rest);
			packed.append(new String(spelling, shared, rest));
			previous = spelling;
		}
		return packed.toString();
	}

	/**
	 * The spellings a packed string holds.
	 * @param packed the string
	 * @return the spellings, or null for a string {@link #pack} does not answer
	 */
	public static @Nullable List<String> unpack(String packed) {
		int[] characters = packed.codePoints().toArray();
		List<String> spellings = new ArrayList<>();
		String previous = "";
		int i = 0;
		while (i < characters.length) {
			int shared = characters[i] - MARK;
			int rest = i + 1 < characters.length ? characters[i + 1] - MARK : -1;
			if (shared < 0 || shared > previous.codePointCount(0, previous.length()) || rest < 0
					|| rest > characters.length - i - 2) {
				return null;
			}
			previous = previous.substring(0, previous.offsetByCodePoints(0, shared))
					+ new String(characters, i + 2, rest);
			spellings.add(previous);
			i += 2 + rest;
		}
		return spellings.isEmpty() ? null : spellings;
	}

}
