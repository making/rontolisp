package am.ik.rontolisp.macro;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The keywords each keyword-taking built-in accepts, and the one rule that judges a
 * keyword tail against them (CLHS 3.4.1.4, 3.5.1.4-6). Every surface reads the same row:
 * the expansion-time check of a call form ({@code LispMacroExpander}), the interpreter's
 * Java built-ins over argument values, and the first-class wrappers
 * ({@code BuiltinFunctionWrappers}), whose check runs the same rule in Lisp at their
 * entry. A row lists the keywords in the order the report names them.
 */
public final class BuiltinKeywords {

	private static final Map<String, List<String>> ALLOWED = allowed();

	/** The name prefix of a row's checker ({@link #checkerName}). */
	private static final String CHECKER_PREFIX = "%CHECK-KEYWORDS-";

	private static final String CHECK_SOURCE = """
			(setq %check-keyword-pair
			  (lambda (%ckp-tail %ckp-cell %ckp-known %ckp-name %ckp-text)
			    (if (or %ckp-known
			            (eq (car %ckp-cell) :allow-other-keys)
			            (do ((%ckp-c %ckp-tail (cddr %ckp-c)))
			                ((or (atom %ckp-c) (atom (cdr %ckp-c))) nil)
			              (if (eq (car %ckp-c) :allow-other-keys) (return (cadr %ckp-c)))))
			        (if (atom (cdr %ckp-cell))
			            (%program-error
			             (%string-concat (%string-concat %ckp-name " expects a value after ")
			                             (%prin1-piece (car %ckp-cell)))))
			        (%program-error
			         (%string-concat
			          (%string-concat (%string-concat %ckp-name " expects keyword arguments ") %ckp-text)
			          (%string-concat ", got: " (%prin1-piece (car %ckp-cell))))))))
			""";

	private BuiltinKeywords() {
	}

	private static Map<String, List<String>> allowed() {
		List<String> testKey = List.of(LispNames.TEST_KEYWORD, LispNames.TEST_NOT_KEYWORD, LispNames.KEY_KEYWORD);
		List<String> key = List.of(LispNames.KEY_KEYWORD);
		List<String> scan = List.of(LispNames.TEST_KEYWORD, LispNames.TEST_NOT_KEYWORD, LispNames.KEY_KEYWORD,
				LispNames.START_KEYWORD, LispNames.END_KEYWORD, LispNames.FROM_END_KEYWORD);
		List<String> scanIf = List.of(LispNames.KEY_KEYWORD, LispNames.START_KEYWORD, LispNames.END_KEYWORD,
				LispNames.FROM_END_KEYWORD);
		List<String> counted = List.of(LispNames.TEST_KEYWORD, LispNames.TEST_NOT_KEYWORD, LispNames.KEY_KEYWORD,
				LispNames.START_KEYWORD, LispNames.END_KEYWORD, LispNames.COUNT_KEYWORD, LispNames.FROM_END_KEYWORD);
		List<String> countedIf = List.of(LispNames.KEY_KEYWORD, LispNames.START_KEYWORD, LispNames.END_KEYWORD,
				LispNames.COUNT_KEYWORD, LispNames.FROM_END_KEYWORD);
		List<String> bounds = List.of(LispNames.START_KEYWORD, LispNames.END_KEYWORD);
		List<String> twoBounds = List.of(LispNames.START1_KEYWORD, LispNames.END1_KEYWORD, LispNames.START2_KEYWORD,
				LispNames.END2_KEYWORD);
		List<String> initialElement = List.of(LispNames.INITIAL_ELEMENT_KEYWORD);
		Map<String, List<String>> rows = new HashMap<>();
		for (String name : List.of(LispNames.MEMBER, LispNames.ASSOC, LispNames.RASSOC, LispNames.ADJOIN,
				LispNames.PUSHNEW, LispNames.UNION, LispNames.INTERSECTION, LispNames.SET_DIFFERENCE,
				LispNames.SUBSETP)) {
			rows.put(name, testKey);
		}
		for (String name : List.of(LispNames.MEMBER_IF, LispNames.ASSOC_IF, LispNames.RASSOC_IF, LispNames.SORT,
				LispNames.STABLE_SORT)) {
			rows.put(name, key);
		}
		for (String name : List.of(LispNames.FIND, LispNames.POSITION, LispNames.COUNT, LispNames.REMOVE_DUPLICATES,
				LispNames.DELETE_DUPLICATES)) {
			rows.put(name, scan);
		}
		for (String name : List.of(LispNames.FIND_IF, LispNames.FIND_IF_NOT, LispNames.POSITION_IF,
				LispNames.POSITION_IF_NOT, LispNames.COUNT_IF)) {
			rows.put(name, scanIf);
		}
		for (String name : List.of(LispNames.REMOVE, LispNames.DELETE, LispNames.SUBSTITUTE, LispNames.NSUBSTITUTE)) {
			rows.put(name, counted);
		}
		for (String name : List.of(LispNames.REMOVE_IF, LispNames.REMOVE_IF_NOT, LispNames.DELETE_IF,
				LispNames.DELETE_IF_NOT, LispNames.SUBSTITUTE_IF, LispNames.SUBSTITUTE_IF_NOT, LispNames.NSUBSTITUTE_IF,
				LispNames.NSUBSTITUTE_IF_NOT)) {
			rows.put(name, countedIf);
		}
		for (String name : List.of(LispNames.STRING_UPCASE, LispNames.STRING_DOWNCASE, LispNames.STRING_CAPITALIZE,
				LispNames.WRITE_STRING, LispNames.WRITE_LINE, LispNames.READ_SEQUENCE, LispNames.WRITE_SEQUENCE,
				LispNames.FILL)) {
			rows.put(name, bounds);
		}
		for (String name : List.of(LispNames.REPLACE, LispNames.STRING_EQ, LispNames.STRING_EQUAL)) {
			rows.put(name, twoBounds);
		}
		rows.put(LispNames.MAKE_LIST, initialElement);
		rows.put(LispNames.MAKE_SEQUENCE, initialElement);
		rows.put(LispNames.MAKE_STRING, List.of(LispNames.INITIAL_ELEMENT_KEYWORD, LispNames.ELEMENT_TYPE_KEYWORD));
		rows.put(LispNames.MAKE_STRING_OUTPUT_STREAM, List.of(LispNames.ELEMENT_TYPE_KEYWORD));
		rows.put(LispNames.PARSE_INTEGER, List.of(LispNames.START_KEYWORD, LispNames.END_KEYWORD,
				LispNames.RADIX_KEYWORD, LispNames.JUNK_ALLOWED_KEYWORD));
		rows.put(LispNames.REDUCE, List.of(LispNames.KEY_KEYWORD, LispNames.FROM_END_KEYWORD, LispNames.START_KEYWORD,
				LispNames.END_KEYWORD, LispNames.INITIAL_VALUE_KEYWORD));
		// CLHS's lambda lists alone: an implementation's own keyword (SBCL's :weakness,
		// :synchronized) reaches these only behind its feature (.kb/error-handling.md).
		rows.put(LispNames.MAKE_ARRAY, List.of(LispNames.ELEMENT_TYPE_KEYWORD, LispNames.INITIAL_ELEMENT_KEYWORD,
				LispNames.INITIAL_CONTENTS_KEYWORD, LispNames.ADJUSTABLE_KEYWORD, LispNames.FILL_POINTER_KEYWORD,
				LispNames.DISPLACED_TO_KEYWORD, LispNames.DISPLACED_INDEX_OFFSET_KEYWORD));
		rows.put(LispNames.MAKE_HASH_TABLE, List.of(LispNames.TEST_KEYWORD, LispNames.SIZE_KEYWORD,
				LispNames.REHASH_SIZE_KEYWORD, LispNames.REHASH_THRESHOLD_KEYWORD));
		rows.put(LispNames.ADJUST_ARRAY,
				List.of(LispNames.ELEMENT_TYPE_KEYWORD, LispNames.INITIAL_ELEMENT_KEYWORD,
						LispNames.INITIAL_CONTENTS_KEYWORD, LispNames.FILL_POINTER_KEYWORD,
						LispNames.DISPLACED_TO_KEYWORD, LispNames.DISPLACED_INDEX_OFFSET_KEYWORD));
		rows.put(LispNames.LOAD, List.of(":VERBOSE", ":PRINT", ":IF-DOES-NOT-EXIST", ":EXTERNAL-FORMAT"));
		rows.put(LispNames.OPEN, List.of(LispNames.DIRECTION_KEYWORD, LispNames.ELEMENT_TYPE_KEYWORD, ":IF-EXISTS",
				":IF-DOES-NOT-EXIST", ":EXTERNAL-FORMAT"));
		rows.put(LispNames.CLOSE, List.of(LispNames.ABORT_KEYWORD));
		return Map.copyOf(rows);
	}

	/**
	 * The keywords the built-in accepts, or null when it has no row.
	 * @param name the operator
	 * @return its keywords, in report order
	 */
	public static @Nullable List<String> of(String name) {
		return ALLOWED.get(name);
	}

	/**
	 * The complaint against the built-in's keyword tail, or null when it is well-formed
	 * ({@link #problem(String, List, int, List)} over the operator's row).
	 * @param name the operator, which must have a row
	 * @param parts the call's elements (operator first) or its argument values
	 * @param start the index the keyword tail begins at
	 * @return the message, or null
	 */
	public static @Nullable String problem(String name, List<LispVal> parts, int start) {
		List<String> allowed = ALLOWED.get(name);
		if (allowed == null) {
			throw new IllegalArgumentException("No keyword row for " + name);
		}
		return problem(name, parts, start, allowed);
	}

	/**
	 * The complaint against a call's keyword tail, or null when it is well-formed: from
	 * {@code start} the tail must be pairs whose indicator is one of {@code allowed},
	 * with CLHS 3.4.1.4.1.1's suppression -- the LEFTMOST {@code :allow-other-keys} pair
	 * decides, a non-nil value makes every indicator acceptable, and the key itself is
	 * always accepted. A value that is not a literal nil counts as true, so a computed
	 * {@code :allow-other-keys} suppresses statically (the lenient direction). An odd
	 * tail is malformed whatever the suppression says. Shared by the expansion-time check
	 * (over argument FORMS) and the interpreter's first-class validators (over argument
	 * VALUES), so the two cannot disagree on the rule or the text; the wrappers' Lisp
	 * check ({@link #checkerRuntimeWrapper}) spells the same rule and text.
	 * @param name the operator name, for the message
	 * @param parts the call's elements (operator first) or its argument values
	 * @param start the index the keyword tail begins at
	 * @param allowed the keywords the operator accepts
	 * @return the message, or null
	 */
	public static @Nullable String problem(String name, List<LispVal> parts, int start, List<String> allowed) {
		boolean suppressed = false;
		for (int i = start; i + 1 < parts.size(); i += 2) {
			if (parts.get(i) instanceof LispSymbol kw && LispNames.ALLOW_OTHER_KEYS_KEYWORD.equals(kw.name())) {
				suppressed = !isLiteralNil(parts.get(i + 1));
				break;
			}
		}
		for (int i = start; i < parts.size(); i += 2) {
			LispVal indicator = parts.get(i);
			boolean known = indicator instanceof LispSymbol kw
					&& (LispNames.ALLOW_OTHER_KEYS_KEYWORD.equals(kw.name()) || allowed.contains(kw.name()));
			if (!known && !suppressed) {
				return name + " expects keyword arguments " + String.join("/", allowed) + ", got: " + indicator.print();
			}
			if (i + 1 >= parts.size()) {
				return name + " expects a value after " + indicator.print();
			}
		}
		return null;
	}

	/**
	 * The shared {@code (%check-keyword-pair tail cell known name text)} a row's checker
	 * ({@link #checkerRuntimeWrapper}) calls on a pair whose indicator is not the
	 * operator's ({@code known} nil) or has no value, in the
	 * {@code (setq name (lambda ...))} shape a backend injects beside the wrappers: the
	 * rest of {@link #problem(String, List, int, List)} spelled in Lisp, rule and text --
	 * the leftmost complete {@code :allow-other-keys} pair decides, an unknown indicator
	 * is reported before a missing value, an admitted one answers nil. {@code text} is
	 * the operator's keywords joined as the report names them. The interpreter defines
	 * the checkers in Java instead ({@code Environment}).
	 * @return the helper's definition, wrapper-shaped
	 */
	public static LispVal pairRuntimeWrapper() {
		return LispReader.readAllFromString(CHECK_SOURCE, Features.INTERPRETER).get(0);
	}

	/**
	 * Every distinct row, each once: what the interpreter defines a checker for.
	 * @return the rows
	 */
	public static List<List<String>> rows() {
		return ALLOWED.values()
			.stream()
			.distinct()
			.sorted(java.util.Comparator.comparing(BuiltinKeywords::checkerName))
			.toList();
	}

	/**
	 * The name of the function that judges a keyword tail against the row the operator
	 * has -- one per distinct row, {@code %check-keywords-test-test-not-key} for
	 * {@code member}'s: {@code (%check-keywords-... tail "NAME")} answers nil or signals
	 * the {@code program-error} the call form's check reports. The first-class wrappers
	 * call it at their entry ({@code BuiltinFunctionWrappers}).
	 * @param operator an operator with a row
	 * @return the checker's name
	 */
	public static String checkerOf(String operator) {
		List<String> row = ALLOWED.get(operator);
		if (row == null) {
			throw new IllegalArgumentException("No keyword row for " + operator);
		}
		return checkerName(row);
	}

	/**
	 * The row a checker name judges against, or null when the name is no checker's.
	 * @param name a function name
	 * @return the row
	 */
	public static @Nullable List<String> checkerRow(String name) {
		if (!name.startsWith(CHECKER_PREFIX)) {
			return null;
		}
		for (List<String> row : ALLOWED.values()) {
			if (checkerName(row).equals(name)) {
				return row;
			}
		}
		return null;
	}

	/**
	 * The checker's name for a row ({@link #checkerOf}).
	 * @param row the keywords
	 * @return the name
	 */
	public static String checkerName(List<String> row) {
		StringBuilder name = new StringBuilder(CHECKER_PREFIX);
		for (int i = 0; i < row.size(); i++) {
			name.append(i == 0 ? "" : "-").append(row.get(i).substring(1));
		}
		return name.toString();
	}

	/**
	 * A row's checker in the {@code (setq name (lambda ...))} shape a backend injects
	 * beside the wrappers: a walk over the tail comparing each indicator to the row's
	 * keywords in code, handing a pair that is unknown or has no value to
	 * {@link #pairRuntimeWrapper()}:
	 *
	 * <pre>
	 * (lambda (%ckt-tail %ckt-name)
	 *   (do ((%ckt-c %ckt-tail (cddr %ckt-c))) ((atom %ckt-c) nil)
	 *     (let ((%ckt-k (or (eq (car %ckt-c) :test) (eq (car %ckt-c) :test-not) (eq (car %ckt-c) :key))))
	 *       (if (or (not %ckt-k) (atom (cdr %ckt-c)))
	 *           (%check-keyword-pair %ckt-tail %ckt-c %ckt-k %ckt-name ":TEST/:TEST-NOT/:KEY")))))
	 * </pre>
	 *
	 * The keywords are compared in code, not held as a quoted list: a quoted symbol makes
	 * a module carry symbols as data, ~22 KB of wasm-GC runtime in a small program
	 * (measured 2026-12-03). One checker per row rather than the walk in each wrapper: a
	 * program reaching every wrapper (one that calls {@code eval}) carries ~57 of them.
	 * @param checker a {@link #checkerName}
	 * @return the checker's definition, wrapper-shaped
	 */
	public static LispVal checkerRuntimeWrapper(String checker) {
		List<String> row = checkerRow(checker);
		if (row == null) {
			throw new IllegalArgumentException("Not a keyword checker: " + checker);
		}
		StringBuilder tests = new StringBuilder();
		for (String keyword : row) {
			tests.append(" (eq (car %ckt-c) ").append(keyword).append(')');
		}
		String source = """
				(setq @NAME@
				  (lambda (%ckt-tail %ckt-name)
				    (do ((%ckt-c %ckt-tail (cddr %ckt-c))) ((atom %ckt-c) nil)
				      (%check-keyword-pair %ckt-tail %ckt-c (or@TESTS@) %ckt-name "@TEXT@"))))
				""".replace("@NAME@", checker).replace("@TESTS@", tests).replace("@TEXT@", String.join("/", row));
		return LispReader.readAllFromString(source, Features.INTERPRETER).get(0);
	}

	private static boolean isLiteralNil(LispVal expr) {
		return expr instanceof LispNil || (expr instanceof LispSymbol sym && "NIL".equals(sym.name()));
	}

}
