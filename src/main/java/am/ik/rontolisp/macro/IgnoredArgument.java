package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispRatio;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import org.jspecify.annotations.Nullable;

/**
 * The arguments a standard lambda list takes that rontolisp accepts and ignores. The form
 * of one is evaluated in its place like any other argument's (CLHS 3.1.2.1.2.3), and the
 * call is compiled without it.
 *
 * <p>
 * <b>By position</b>, the last argument: the {@code recursive-p} of {@code read-char},
 * {@code read-char-no-hang}, {@code read-line} and {@code peek-char} (only a reader
 * macro's recursive read consults it), and the {@code environment} of {@code subtypep}
 * (there is one global environment). The call shape ({@code compiler/BuiltinCallArity})
 * admits the argument, so every compile-path consumer that judges one of these calls by
 * its argument count -- the lowerings, the call-site rewrites in front of them, the scans
 * that decide what a program carries -- reads the call through this class and is never
 * narrower than the shape. The interpreter's bodies take the argument and ignore it.
 *
 * <p>
 * <b>By keyword</b>: what the operator has no use for ({@link #UNREAD_KEYWORDS}) and, in
 * any keyword tail, {@code :allow-other-keys} and the keywords it admits. The operators'
 * lowerings skip the pairs they do not read, so a call whose ignored values are constants
 * is left as it is written -- but for {@code open} and {@code close}, whose lowerings
 * take no such pair ({@link #TAKES_READ_PAIRS_ONLY}).
 */
public final class IgnoredArgument {

	/** The argument's position in the call form, operator at 0. */
	private static final Map<String, Integer> POSITIONS = Map.of(LispNames.READ_CHAR, 4, LispNames.READ_CHAR_NO_HANG, 4,
			LispNames.READ_LINE, 4, LispNames.PEEK_CHAR, 5, LispNames.SUBTYPEP, 3);

	/**
	 * The keywords of its own an operator does not read: a hash table grows by itself, a
	 * string has one representation, an adjustment keeps the array's element type, and a
	 * file keeps what was written to it however the stream is closed.
	 */
	private static final Map<String, Set<String>> UNREAD_KEYWORDS = Map.of(LispNames.MAKE_HASH_TABLE,
			Set.of(LispNames.SIZE_KEYWORD, LispNames.REHASH_SIZE_KEYWORD, LispNames.REHASH_THRESHOLD_KEYWORD),
			LispNames.MAKE_STRING, Set.of(LispNames.ELEMENT_TYPE_KEYWORD), LispNames.MAKE_STRING_OUTPUT_STREAM,
			Set.of(LispNames.ELEMENT_TYPE_KEYWORD), LispNames.ADJUST_ARRAY, Set.of(LispNames.ELEMENT_TYPE_KEYWORD),
			LispNames.CLOSE, Set.of(LispNames.ABORT_KEYWORD));

	/**
	 * Where the keyword tail begins, operator at 0, in the calls a backend reads through
	 * {@link #drop(LispCons, Predicate)}: those above, and {@code make-array} and
	 * {@code open}, which it takes apart itself. Any other tail is read by an expansion,
	 * which asks {@link #dropKeywords(LispCons, String, int)}.
	 */
	private static final Map<String, Integer> TAIL_STARTS = Map.of(LispNames.MAKE_HASH_TABLE, 1, LispNames.MAKE_STRING,
			2, LispNames.MAKE_STRING_OUTPUT_STREAM, 1, LispNames.ADJUST_ARRAY, 3, LispNames.MAKE_ARRAY, 2,
			LispNames.OPEN, 2, LispNames.CLOSE, 2);

	/**
	 * The operators whose lowerings take no pair they do not read, so that one holding a
	 * constant leaves the call as well.
	 */
	private static final Set<String> TAKES_READ_PAIRS_ONLY = Set.of(LispNames.OPEN, LispNames.CLOSE);

	private static final Predicate<String> NO_VARIABLE = name -> false;

	/** {@link #readBy} of an operator that reads no keyword. */
	private static final Predicate<String> READS_NONE = keyword -> false;

	private IgnoredArgument() {
	}

	/**
	 * What a backend compiles a call in place of: the call without the arguments it
	 * ignores, by position or by keyword. A variable whose read can neither fail nor
	 * change anything is left out as a constant is, so {@code (make-string n
	 * :element-type type)} compiles to what {@code (make-string n)} does.
	 * @param call the call
	 * @param quietVariable whether a read of the variable has no effect where the call is
	 * compiled
	 * @return the replacement form, or {@code call} itself
	 */
	public static LispVal drop(LispCons call, Predicate<String> quietVariable) {
		if (!(call.car() instanceof LispSymbol head)) {
			return call;
		}
		String operator = head.name();
		return TAIL_STARTS.containsKey(operator) ? dropPairs(call, operator, quietVariable)
				: drop(call, operator, quietVariable);
	}

	/**
	 * The {@code (close stream)} a {@code close} with keywords evaluates instead, for a
	 * pass that rewrites close calls ahead of the backends' dispatch.
	 * @param call the call of {@code close}, by whatever name its head spells
	 * @return the replacement form, or {@code call} itself when it passes no keyword or a
	 * malformed tail, which the dispatch refuses
	 */
	public static LispVal dropCloseKeywords(LispCons call) {
		return dropPairs(call, LispNames.CLOSE, NO_VARIABLE);
	}

	private static LispVal dropPairs(LispCons call, String operator, Predicate<String> quietVariable) {
		int start = Objects.requireNonNull(TAIL_STARTS.get(operator), operator);
		// A malformed tail is the lowering's to refuse, as it is written.
		if (!call.isProperList() || BuiltinKeywords.problem(operator, call.toList(), start) != null) {
			return call;
		}
		LispVal dropped = dropKeywords(call, start, readBy(operator), quietVariable,
				TAKES_READ_PAIRS_ONLY.contains(operator));
		return dropped == null ? call : dropped;
	}

	/**
	 * {@link #drop(LispCons, String)} under the call's own operator name.
	 * @param call the call
	 * @return the replacement form, or {@code call} itself
	 */
	public static LispVal drop(LispCons call) {
		return call.car() instanceof LispSymbol head ? drop(call, head.name()) : call;
	}

	/**
	 * The form a call passing the argument ignored by position evaluates instead: the
	 * call without it, the argument still evaluated after every argument before it and
	 * before the operator runs, as CL evaluates it. An argument with no effect is dropped
	 * outright; otherwise it rides in front of the call when every other argument is a
	 * constant, and in a {@code prog1} behind the argument before it when one is not, so
	 * neither order nor any literal a lowering folds changes for the common spelling.
	 *
	 * <pre>
	 * (read-char s nil :eof nil)    -&gt; (read-char s nil :eof)
	 * (read-char nil nil :eof (f))  -&gt; (progn (f) (read-char nil nil :eof))
	 * (read-char s nil :eof (f))    -&gt; (read-char s nil (prog1 :eof (f)))
	 * </pre>
	 * @param call the call
	 * @param operator the operator's canonical name (a pass that matches the member name
	 * of a qualified head passes that member)
	 * @return the replacement form, or {@code call} itself when it is not such a call or
	 * does not pass the argument
	 */
	public static LispVal drop(LispCons call, String operator) {
		return drop(call, operator, NO_VARIABLE);
	}

	private static LispVal drop(LispCons call, String operator, Predicate<String> quietVariable) {
		List<LispVal> parts = passing(call, operator);
		if (parts == null) {
			return call;
		}
		int position = parts.size() - 1;
		LispVal ignored = parts.get(position);
		List<LispVal> kept = new ArrayList<>(parts.subList(0, position));
		if (hasNoEffect(ignored, quietVariable)) {
			return LispCons.rebuiltList(call, kept);
		}
		if (kept.subList(1, kept.size()).stream().allMatch(IgnoredArgument::isInert)) {
			return SourceProvenance.inherit(call,
					list(List.of(new LispSymbol(LispNames.PROGN), ignored, LispCons.rebuiltList(call, kept))));
		}
		kept.set(position - 1, list(List.of(new LispSymbol(LispNames.PROG1), kept.get(position - 1), ignored)));
		return LispCons.rebuiltList(call, kept);
	}

	/**
	 * The form a call whose keyword tail passes a value the operator does not read
	 * evaluates instead: the call without those pairs, each form still evaluated in its
	 * place -- behind the nearest argument before it whose own evaluation counts, or in
	 * front of the call when there is none, so a literal a lowering folds stays visible.
	 *
	 * <pre>
	 * (make-hash-table :test 'equal :size (f))     -&gt; (progn (f) (make-hash-table :test 'equal))
	 * (make-string (g) :element-type (f))          -&gt; (make-string (prog1 (g) (f)))
	 * (sort (g) #'&lt; :junk (f) :allow-other-keys t) -&gt; (sort (prog1 (g) (f)) #'&lt;)
	 * </pre>
	 * @param call the call, whose tail {@link BuiltinKeywords#problem} has judged
	 * well-formed
	 * @param operator the operator, which has a {@link BuiltinKeywords} row
	 * @param start the index the keyword tail begins at, operator at 0
	 * @return the replacement form, or null when each value the operator does not read is
	 * a constant (or an indicator is computed, for the operator to refuse)
	 */
	static @Nullable LispVal dropKeywords(LispCons call, String operator, int start) {
		return dropKeywords(call, start, readBy(operator), NO_VARIABLE, false);
	}

	/**
	 * {@link #dropKeywords(LispCons, String, int)} for an operator without a row, and for
	 * a reader of the tail that takes the operator's own keywords and nothing else.
	 * @param call the call
	 * @param start the index the keyword tail begins at
	 * @param read whether the operator reads the keyword
	 * @param constants whether a pair holding a constant is left out as well
	 * @return the replacement form, or null when nothing is left out
	 */
	static @Nullable LispVal dropKeywords(LispCons call, int start, Predicate<String> read, boolean constants) {
		return dropKeywords(call, start, read, NO_VARIABLE, constants);
	}

	private static @Nullable LispVal dropKeywords(LispCons call, int start, Predicate<String> read,
			Predicate<String> quietVariable, boolean constants) {
		List<LispVal> parts = call.toList();
		boolean dropped = false;
		for (int i = start; i + 1 < parts.size(); i += 2) {
			LispVal indicator = parts.get(i);
			if (!isKeyword(indicator) && read != READS_NONE) {
				// A computed indicator may name a keyword the operator reads.
				return null;
			}
			dropped |= !reads(indicator, read) && (constants || !isInert(indicator) || !isInert(parts.get(i + 1)));
		}
		if (!dropped) {
			return null;
		}
		List<LispVal> kept = new ArrayList<>();
		// The forms left out that are evaluated right behind each element kept; behind
		// the operator is in front of the call.
		List<List<LispVal>> behind = new ArrayList<>();
		int anchor = 0;
		for (int i = 0; i < parts.size(); i++) {
			LispVal part = parts.get(i);
			if (i >= start && !reads(parts.get(i - (i - start) % 2), read)) {
				if (!hasNoEffect(part, quietVariable)) {
					behind.get(anchor).add(part);
				}
				continue;
			}
			if (i > 0 && !isInert(part) && !isFunctionForm(part)) {
				anchor = kept.size();
			}
			kept.add(part);
			behind.add(new ArrayList<>());
		}
		for (int i = 1; i < kept.size(); i++) {
			if (!behind.get(i).isEmpty()) {
				behind.get(i).addAll(0, List.of(new LispSymbol(LispNames.PROG1), kept.get(i)));
				kept.set(i, list(behind.get(i)));
			}
		}
		LispVal reduced = LispCons.rebuiltList(call, kept);
		List<LispVal> front = behind.get(0);
		if (front.isEmpty()) {
			return reduced;
		}
		front.addFirst(new LispSymbol(LispNames.PROGN));
		front.add(reduced);
		return SourceProvenance.inherit(call, list(front));
	}

	// The keywords the operator reads: its row's, less those it has no use for.
	private static Predicate<String> readBy(String operator) {
		List<String> row = Objects.requireNonNull(BuiltinKeywords.of(operator), operator);
		Set<String> unread = UNREAD_KEYWORDS.getOrDefault(operator, Set.of());
		return unread.containsAll(row) ? READS_NONE : keyword -> row.contains(keyword) && !unread.contains(keyword);
	}

	private static boolean reads(LispVal indicator, Predicate<String> read) {
		return isKeyword(indicator) && read.test(((LispSymbol) indicator).name());
	}

	private static boolean isKeyword(LispVal form) {
		return form instanceof LispSymbol symbol && symbol.isKeyword();
	}

	/**
	 * The call without the argument ignored by position, for a judgment of its shape that
	 * evaluates nothing (a scan deciding what the program carries): the argument is gone,
	 * not moved.
	 * @param call the call
	 * @param operator the operator's canonical name
	 * @return the call without the argument, or {@code call} itself
	 */
	public static LispCons withoutArgument(LispCons call, String operator) {
		List<LispVal> parts = passing(call, operator);
		return parts == null ? call : (LispCons) LispCons.rebuiltList(call, parts.subList(0, parts.size() - 1));
	}

	// The call's elements when it is one of the operators passing the argument, else
	// null.
	private static @Nullable List<LispVal> passing(LispCons call, String operator) {
		Integer position = POSITIONS.get(operator);
		if (position == null || !call.isProperList()) {
			return null;
		}
		List<LispVal> parts = call.toList();
		return parts.size() == position + 1 ? parts : null;
	}

	private static boolean hasNoEffect(LispVal form, Predicate<String> quietVariable) {
		return isInert(form) || form instanceof LispSymbol variable && quietVariable.test(variable.name());
	}

	/**
	 * Whether a form's evaluation has no effect and cannot fail: a self-evaluating
	 * literal or a quoted datum. A variable is not one -- its read can fail, and it may
	 * be what an argument after it changes.
	 * @param form the form
	 * @return whether evaluating it can be skipped or moved
	 */
	static boolean isInert(LispVal form) {
		return switch (form) {
			case LispNil ignored -> true;
			case LispTrue ignored -> true;
			case LispString ignored -> true;
			case LispInteger ignored -> true;
			case LispBigInteger ignored -> true;
			case LispDouble ignored -> true;
			case LispRatio ignored -> true;
			case LispChar ignored -> true;
			case LispSymbol sym -> sym.isKeyword() || "NIL".equals(sym.name()) || "T".equals(sym.name());
			case LispCons cons -> cons.car() instanceof LispSymbol head && LispNames.isQuote(head.name());
			default -> false;
		};
	}

	// A function designator written out, which a lowering reads where it stands.
	private static boolean isFunctionForm(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& (LispNames.FUNCTION.equals(head.name()) || LispNames.LAMBDA.equals(head.name()));
	}

	private static LispVal list(List<LispVal> elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return result;
	}

}
