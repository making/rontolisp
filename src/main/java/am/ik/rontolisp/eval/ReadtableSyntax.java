package am.ik.rontolisp.eval;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.ReadSyntax;

/**
 * Reads a readtable VALUE ({@code LispLayout.READTABLE}, built and changed by the
 * prelude's readtable family) and the {@code *read-base*} value into the
 * {@link ReadSyntax} the interpreter's reader reads with ({@code .kb/readtables.md}). An
 * entry is the prelude's list {@code (KIND FN NON-TERMINATING-P SUBS STD)}; only what
 * differs from the standard syntax becomes an entry of the view, so a readtable equal to
 * the standard one -- an empty table, or one named-readtables refilled with the standard
 * functions -- reads in base 10 with no view at all, which is the reader's own fast path.
 */
final class ReadtableSyntax {

	private ReadtableSyntax() {
	}

	/**
	 * The syntax a readtable and a read base read with.
	 * @param readtable the {@code *readtable*} value, or {@code null} when it has none;
	 * anything but a readtable reads as the standard one
	 * @param readBase the {@code *read-base*} value, or {@code null} when it has none;
	 * anything but an integer in 2..36 reads as 10
	 * @param invoker calls a reader macro function
	 * @return the syntax, or {@code null} when the read is the standard one
	 */
	static @Nullable ReadSyntax of(@Nullable LispVal readtable, @Nullable LispVal readBase,
			ReadSyntax.Invoker invoker) {
		int base = readBase instanceof LispInteger integer && integer.value() >= Character.MIN_RADIX
				&& integer.value() <= Character.MAX_RADIX ? (int) integer.value() : 10;
		if (!(readtable instanceof LispInstance rt) || !rt.hasTag(LispLayout.READTABLE_TAG)) {
			return base == 10 ? null : new ReadSyntax(ReadSyntax.Case.UPCASE, Map.of(), invoker, base);
		}
		ReadSyntax.Case caseMode = caseOf(rt.slot(0));
		Map<Integer, ReadSyntax.Entry> entries = new HashMap<>();
		if (rt.slot(1) instanceof LispHashTable chars) {
			for (LispHashTable.Entry entry : chars.entries()) {
				if (entry.key() instanceof LispChar c) {
					ReadSyntax.Entry view = entryOf(c.codePoint(), entry.value());
					if (view != null) {
						entries.put(c.codePoint(), view);
					}
				}
			}
		}
		if (entries.isEmpty() && caseMode == ReadSyntax.Case.UPCASE && base == 10) {
			return null;
		}
		return new ReadSyntax(caseMode, entries, invoker, base);
	}

	/**
	 * Whether a readtable reads as the standard one, as the prelude's {@code %rt-plain-p}
	 * judges it: the {@code :upcase} case, and every entry the standard syntax of its
	 * character. Narrower than {@link #of} answering no view: {@code #} without one of
	 * its sub-characters is no view of the source reader's and still not plain -- the
	 * prelude's readtable reader reads it ({@code .kb/readtables.md}, "The run-time
	 * reader"). A disagreement with the prelude costs nothing but the route: its own test
	 * decides once more.
	 * @param readtable the {@code *readtable*} value, or {@code null} when it has none
	 * @param standardSubs how many sub-characters the standard {@code #} holds, asked
	 * only for a readtable holding an entry for {@code #}
	 * @return whether the readtable is plain
	 */
	static boolean plain(@Nullable LispVal readtable, java.util.function.IntSupplier standardSubs) {
		if (!(readtable instanceof LispInstance rt) || !rt.hasTag(LispLayout.READTABLE_TAG)) {
			return true;
		}
		if (!(rt.slot(0) instanceof LispSymbol mode) || !":UPCASE".equals(mode.name())) {
			return false;
		}
		if (rt.slot(1) instanceof LispHashTable chars) {
			for (LispHashTable.Entry entry : chars.entries()) {
				if (!(entry.key() instanceof LispChar c)
						|| !standardEntry(c.codePoint(), entry.value(), standardSubs)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Whether {@code text} reads under the readtable exactly as it does under the
	 * standard one: the {@code :upcase} case, and none of its characters has an entry
	 * that is not the standard syntax of that character. Such a text is the standard
	 * reader's on every backend -- the prelude's readtable reader hands each of its
	 * tokens to it -- so the interpreter's {@code read-from-string} reads it with its own
	 * reader, at its own speed.
	 * @param readtable the {@code *readtable*} value
	 * @param text the string a read-from-string is about to read
	 * @param standardSubs how many sub-characters the standard {@code #} holds
	 * @return whether the readtable changes nothing of the text
	 */
	static boolean standardText(@Nullable LispVal readtable, String text, java.util.function.IntSupplier standardSubs) {
		if (!(readtable instanceof LispInstance rt) || !rt.hasTag(LispLayout.READTABLE_TAG)) {
			return true;
		}
		if (!(rt.slot(0) instanceof LispSymbol mode) || !":UPCASE".equals(mode.name())) {
			return false;
		}
		if (!(rt.slot(1) instanceof LispHashTable chars)) {
			return true;
		}
		Set<Integer> changed = new HashSet<>();
		for (LispHashTable.Entry entry : chars.entries()) {
			if (!(entry.key() instanceof LispChar c)) {
				return false;
			}
			if (!standardEntry(c.codePoint(), entry.value(), standardSubs)) {
				changed.add(c.codePoint());
			}
		}
		for (int i = 0; i < text.length();) {
			int c = text.codePointAt(i);
			if (changed.contains(c)) {
				return false;
			}
			i += Character.charCount(c);
		}
		return true;
	}

	private static boolean standardEntry(int c, LispVal entry, java.util.function.IntSupplier standardSubs) {
		List<LispVal> parts = entry instanceof LispCons cons && cons.isProperList() ? cons.toList() : List.of();
		if (parts.size() < 5 || !(parts.get(0) instanceof LispSymbol kind)) {
			return false;
		}
		if (!":MACRO".equals(kind.name())) {
			return kind.name().equals(standardKind(c));
		}
		boolean nonTerminating = !(parts.get(2) instanceof LispNil);
		if (parts.get(3) instanceof LispHashTable subs) {
			if (c != '#' || !nonTerminating || subs.count() != standardSubs.getAsInt()) {
				return false;
			}
			for (LispHashTable.Entry sub : subs.entries()) {
				if (!(sub.key() instanceof LispChar subChar) || !(sub.value() instanceof LispCons pair)
						|| !(pair.cdr() instanceof LispChar std) || std.codePoint() != subChar.codePoint()) {
					return false;
				}
			}
			return true;
		}
		return parts.get(4) instanceof LispChar standard && standard.codePoint() == c && !nonTerminating;
	}

	private static String standardKind(int c) {
		if (isStandardWhitespace(c)) {
			return ":WHITESPACE";
		}
		if (isStandardMacro(c)) {
			return ":MACRO";
		}
		return c == '\\' ? ":SINGLE-ESCAPE" : c == '|' ? ":MULTIPLE-ESCAPE" : ":CONSTITUENT";
	}

	private static ReadSyntax.Case caseOf(LispVal mode) {
		String name = mode instanceof LispSymbol sym ? sym.name() : "";
		return switch (name) {
			case ":DOWNCASE" -> ReadSyntax.Case.DOWNCASE;
			case ":PRESERVE" -> ReadSyntax.Case.PRESERVE;
			case ":INVERT" -> ReadSyntax.Case.INVERT;
			default -> ReadSyntax.Case.UPCASE;
		};
	}

	// One entry (KIND FN NON-TERMINATING-P SUBS STD) as the reader sees it, or null when
	// it reads exactly as the standard syntax does.
	private static ReadSyntax.@Nullable Entry entryOf(int c, LispVal entry) {
		List<LispVal> parts = entry instanceof LispCons cons && cons.isProperList() ? cons.toList() : List.of();
		if (parts.size() < 5 || !(parts.get(0) instanceof LispSymbol kind)) {
			return null;
		}
		switch (kind.name()) {
			case ":WHITESPACE":
				return isStandardWhitespace(c) ? null : new ReadSyntax.Whitespace();
			case ":CONSTITUENT":
				return isStandardConstituent(c) ? null : new ReadSyntax.Constituent();
			case ":SINGLE-ESCAPE":
				return c == '\\' ? null : new ReadSyntax.Escape(false);
			case ":MULTIPLE-ESCAPE":
				return c == '|' ? null : new ReadSyntax.Escape(true);
			case ":MACRO":
				return macroEntry(c, parts);
			default:
				return null;
		}
	}

	private static ReadSyntax.@Nullable Entry macroEntry(int c, List<LispVal> parts) {
		LispVal function = parts.get(1);
		boolean nonTerminating = !(parts.get(2) instanceof LispNil);
		if (parts.get(3) instanceof LispHashTable subs) {
			if (c != '#') {
				// Any other dispatch character: its dispatching function reads the
				// sub-character and calls what the table holds, but for #'s own ones.
				Set<Integer> sharpSubs = new HashSet<>();
				for (LispHashTable.Entry sub : subs.entries()) {
					if (sub.key() instanceof LispChar subChar && sub.value() instanceof LispCons pair
							&& pair.cdr() instanceof LispChar std && std.codePoint() == subChar.codePoint()) {
						sharpSubs.add(subChar.codePoint());
					}
				}
				return new ReadSyntax.Call(function, nonTerminating, sharpSubs);
			}
			Map<Integer, ReadSyntax.Sub> view = new HashMap<>();
			boolean allStandard = true;
			for (LispHashTable.Entry sub : subs.entries()) {
				if (!(sub.key() instanceof LispChar subChar) || !(sub.value() instanceof LispCons pair)) {
					continue;
				}
				// #L and #N@ are this reader's own syntax on every backend -- iterate's
				// and ironclad's dispatch functions, for which the compile paths open
				// no read-time image (ReadTimeImage.changesSyntax) -- so the reader
				// keeps reading them natively whatever function the table holds: the
				// interpreter then reads those libraries as the compiled backends do
				// (.kb/readtables.md).
				int standardAs = pair.cdr() instanceof LispChar std ? std.codePoint()
						: isNativeSub(subChar.codePoint()) ? subChar.codePoint() : -1;
				view.put(subChar.codePoint(), new ReadSyntax.Sub(standardAs >= 0 ? null : pair.car(), standardAs));
				allStandard &= standardAs == subChar.codePoint();
			}
			return allStandard ? null : new ReadSyntax.Sharp(view);
		}
		if (parts.get(4) instanceof LispChar standard) {
			// A standard macro function: under its own character it is the standard
			// syntax; under another one that character reads as the standard one does.
			return standard.codePoint() == c && isStandardMacro(c) ? null
					: new ReadSyntax.Standard(standard.codePoint());
		}
		return new ReadSyntax.Call(function, nonTerminating, Set.of());
	}

	private static boolean isNativeSub(int sub) {
		return sub == 'L' || sub == '@';
	}

	private static boolean isStandardWhitespace(int c) {
		return c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\f';
	}

	private static boolean isStandardMacro(int c) {
		return c == '(' || c == ')' || c == '\'' || c == ';' || c == '"' || c == '`' || c == ',' || c == '#';
	}

	private static boolean isStandardConstituent(int c) {
		return !isStandardWhitespace(c) && !isStandardMacro(c) && c != '\\' && c != '|';
	}

}
