package am.ik.rontolisp.starlark;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.StarlarkLibrary;
import am.ik.rontolisp.reader.LispReadException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The lowering table of {@code .kb/starlark-frontend.md}, row by row, as the Common Lisp
 * the front end emits. What the emitted forms DO on each backend is
 * {@code StarlarkSpecE2eTest}'s business.
 */
class StarlarkLoweringTest {

	private static final String RT = "RONTOLISP::%STARLARK-";

	/** The files a {@code load} statement of {@code t.star} finds. */
	private static final Map<String, String> FILES = Map.of("m.star", """
			x = 1
			_y = 2
			def f(a, b):
			    return a + b
			if x:
			    late = 2
			""", "cycle.star", "load(\"t.star\", \"x\")\n", "reexport.star", "load(\"m.star\", \"x\")\n");

	// t.star itself is there too: cycle.star loads it back.
	private static final StarlarkFiles BESIDE = (from, path) -> FILES.containsKey(path) || path.equals("t.star")
			? new StarlarkFiles.Source(path, FILES.getOrDefault(path, "")) : null;

	// A source whose first line is "# spec" is read against --starlark-standard spec.
	private static StarlarkStandard standard(String source) {
		return source.startsWith("# spec\n") ? StarlarkStandard.SPEC : StarlarkStandard.RONTOLISP;
	}

	// The two forms bracketing the file's run are in every program: one row shows them.
	private static String lowered(String source) {
		List<String> forms = Starlark.read(source, "t.star", standard(source), BESIDE)
			.stream()
			.map(LispVal::print)
			.toList();
		String begin = "(SETQ # (" + RT + "FILE-BEGIN))";
		String end = "(" + RT + "FILE-END #)";
		assertThat(forms).contains(begin.replace("#", FILE)).last().isEqualTo(end.replace("#", FILE));
		boolean bracketed = source.startsWith("load(");
		return forms.stream()
			.filter(form -> bracketed || !form.equals(begin.replace("#", FILE)) && !form.equals(end.replace("#", FILE)))
			.collect(Collectors.joining("\n"));
	}

	/** The variable holding the state of {@code t.star}'s run. */
	private static final String FILE = "|sl%(t.star)%SL-FILE|";

	// $ stands for the run-time helpers' prefix, @ for the prefix of m.star's globals.
	static List<Arguments> rows() {
		return List.of(
				// values, and an identifier with no lowercase letter; a list, tuple or
				// dict of constants is quoted data, behind marks where one holds another
				arguments(
						"T = [None, True, False, 1, -2.5, \"s\", (1,), {\"k\": 1}]\nt = T\nu = [(1, 2), {\"k\": t}, []]\n",
						"""
								(SETQ |s%T| ($LITERAL '(:%LIST :NONE T NIL 1 -2.5 "s" (:%TUPLE 1) (:%DICT "k" 1))))
								(SETQ |t| |s%T|)
								(SETQ |u| ($MAKE-LIST ($TUPLE-OF '(1 2)) ($MAKE-DICT "k" |t|) ($MAKE-LIST)))"""),
				// a top-level def bound once: a defun ahead of every statement, entered
				// directly by a call whose arguments fit, bound to the parameters here
				// and still evaluated as written -- a default the constant it is, or
				// the global the def statement leaves its value in; above the def, the
				// call checks the global the def assigns; a call that does not fit is
				// the binder's
				arguments("""
						f(1, 2)
						def f(a, b = 2, *c, d = [], **e):
						    return a
						f(1)
						f(1, 2, 3, x = 4, d = 5)
						f(b = g, a = g())
						f()
						g = f
						""", """
						(DEFUN |f| (|a| |b| |d| |c| |e|) |a|)
						(SETQ |f| :%UNBOUND)
						(SETQ |g| :%UNBOUND)
						(PROGN ($GLOBAL |f| "f") (|f| 1 2 |sl%(t.star)%SL-DEFAULT1| ($MAKE-TUPLE) ($MAKE-DICT)))
						(SETQ |f| ($MAKE-FUNCTION "f" '("a" "b" "d") \
						(LIST :%REQUIRED 2 (SETQ |sl%(t.star)%SL-DEFAULT1| ($MAKE-LIST))) 2 T T #'|f|))
						(|f| 1 2 |sl%(t.star)%SL-DEFAULT1| ($MAKE-TUPLE) ($MAKE-DICT))
						(|f| 1 2 5 ($MAKE-TUPLE 3) ($MAKE-DICT "x" 4))
						(LET* ((%SL-ARG2 ($GLOBAL |g| "g")) (%SL-ARG3 ($CALL ($GLOBAL |g| "g") NIL NIL))) \
						(|f| %SL-ARG3 %SL-ARG2 |sl%(t.star)%SL-DEFAULT1| ($MAKE-TUPLE) ($MAKE-DICT)))
						($CALL |f| NIL NIL)
						(SETQ |g| |f|)"""),
				// any other function is a value over a lambda taking the parameters, then
				// the surplus positional arguments, then the surplus named ones
				arguments("if True:\n    def f(a, *args, c = 1, **kw):\n        pass\n",
						"""
								(IF T (SETQ |f| ($MAKE-FUNCTION "f" '("a" "c") (LIST :%REQUIRED 1) 1 T T (LAMBDA (|a| |c| |args| |kw|) :NONE))))"""),
				// a body: a block around a let of every assigned name, unassigned until
				// assigned and read through a check where a path may not assign it; a
				// loop: a tagbody over the iterable's vector, given back before a return
				// leaves it
				arguments("""
						def f(xs):
						    for i, x in xs:
						        if x:
						            return i
						        elif i:
						            continue
						        break
						    n = x
						""",
						"""
								(DEFUN |f| (|xs|) (BLOCK %SL-FN (LET ((|i| :%UNBOUND) (|x| :%UNBOUND) (|n| :%UNBOUND)) \
								(LET* ((%SL-SEQ1 |xs|) (%SL-ITEMS2 ($ITERATE %SL-SEQ1)) (%SL-COUNT3 (LENGTH %SL-ITEMS2)) (%SL-INDEX4 0)) \
								(BLOCK %SL-BREAK (WHILE (< %SL-INDEX4 %SL-COUNT3) \
								(LET ((%SL-UNPACKED5 ($UNPACK (AREF %SL-ITEMS2 %SL-INDEX4) 2))) \
								(SETQ |i| (AREF %SL-UNPACKED5 0)) (SETQ |x| (AREF %SL-UNPACKED5 1))) \
								(SETQ %SL-INDEX4 (+ %SL-INDEX4 1)) \
								(BLOCK %SL-CONTINUE (IF ($TRUTH |x|) (PROGN ($ITERATED %SL-SEQ1) (RETURN-FROM %SL-FN |i|)) \
								(IF ($TRUTH |i|) (RETURN-FROM %SL-CONTINUE NIL))) (RETURN-FROM %SL-BREAK NIL)))) \
								($ITERATED %SL-SEQ1)) (SETQ |n| ($LOCAL |x| "x")) :NONE)))
								(SETQ |f| ($MAKE-FUNCTION "f" '("xs") NIL 1 NIL NIL #'|f|))"""),
				// truth is fused into a test; `and` / `or` as values keep the operand;
				// a comparison of operands that may be ints tests them first
				arguments(
						"def f(a, b, c):\n    if a == b and not c or b:\n        return a or b\n    return a == 1 and b\n",
						"""
								(DEFUN |f| (|a| |b| |c|) (BLOCK %SL-FN \
								(IF (OR (AND (IF (AND (INTEGERP |a|) (INTEGERP |b|)) (= |a| |b|) ($EQUAL |a| |b|)) \
								(NOT ($TRUTH |c|))) ($TRUTH |b|)) \
								(RETURN-FROM %SL-FN (LET ((%SL-VALUE1 |a|)) (IF ($TRUTH %SL-VALUE1) %SL-VALUE1 |b|)))) \
								(IF (IF (INTEGERP |a|) (= |a| 1) ($EQUAL |a| 1)) |b| NIL)))
								(SETQ |f| ($MAKE-FUNCTION "f" '("a" "b" "c") NIL 3 NIL NIL #'|f|))"""),
				// a comprehension: the same loops pushing onto a vector, its variables
				// its own, the first iterable evaluated outside them; any and all of one
				// the same loops noting each element's truth, with no list; a literal
				// [] or {} default of get and setdefault the marker of the default the
				// helper makes when it is used
				arguments("""
						y = [1]
						x = [v * w for v in range(3) if v for w in y]
						z = any([w for w in y]), all([w > 1 for w in y if w])
						d = y.get(1, []), y.setdefault(2, {}), y.get(3, [0])
						""", """
						(SETQ |y| ($LIST-OF '(1)))
						(SETQ |x| (LET* ((%SL-NEXT2 0)) (LET ((%SL-ACC1 ($VECTOR)) (|v| :%UNBOUND) (|w| :%UNBOUND)) \
						(WHILE (< %SL-NEXT2 3) (SETQ |v| %SL-NEXT2) (SETQ %SL-NEXT2 (+ %SL-NEXT2 1)) \
						(IF (NOT (= |v| 0)) (LET* ((%SL-SEQ3 |y|) (%SL-ITEMS4 ($ITERATE %SL-SEQ3)) \
						(%SL-COUNT5 (LENGTH %SL-ITEMS4)) (%SL-INDEX6 0)) \
						(WHILE (< %SL-INDEX6 %SL-COUNT5) (SETQ |w| (AREF %SL-ITEMS4 %SL-INDEX6)) \
						(SETQ %SL-INDEX6 (+ %SL-INDEX6 1)) \
						(VECTOR-PUSH-EXTEND (IF (INTEGERP |w|) (* |v| |w|) ($MUL |v| |w|)) %SL-ACC1)) \
						($ITERATED %SL-SEQ3)))) ($LIST-FROM %SL-ACC1))))
						(SETQ |z| ($MAKE-TUPLE (LET* ((%SL-SEQ8 |y|) (%SL-ITEMS9 ($ITERATE %SL-SEQ8)) \
						(%SL-COUNT10 (LENGTH %SL-ITEMS9)) (%SL-INDEX11 0)) (LET ((%SL-ACC7 NIL) (|w| :%UNBOUND)) \
						(WHILE (< %SL-INDEX11 %SL-COUNT10) (SETQ |w| (AREF %SL-ITEMS9 %SL-INDEX11)) \
						(SETQ %SL-INDEX11 (+ %SL-INDEX11 1)) (IF ($TRUTH |w|) (SETQ %SL-ACC7 T))) \
						($ITERATED %SL-SEQ8) %SL-ACC7)) (LET* ((%SL-SEQ13 |y|) (%SL-ITEMS14 ($ITERATE %SL-SEQ13)) \
						(%SL-COUNT15 (LENGTH %SL-ITEMS14)) (%SL-INDEX16 0)) (LET ((%SL-ACC12 T) (|w| :%UNBOUND)) \
						(WHILE (< %SL-INDEX16 %SL-COUNT15) (SETQ |w| (AREF %SL-ITEMS14 %SL-INDEX16)) \
						(SETQ %SL-INDEX16 (+ %SL-INDEX16 1)) (IF ($TRUTH |w|) \
						(IF (IF (INTEGERP |w|) (> |w| 1) ($GREATER |w| 1)) NIL (SETQ %SL-ACC12 NIL)))) \
						($ITERATED %SL-SEQ13) %SL-ACC12))))
						(SETQ |d| ($MAKE-TUPLE ($M-GET |y| 1 :%NEW-LIST) ($M-SETDEFAULT |y| 2 :%NEW-DICT) \
						($M-GET |y| 3 ($LIST-OF '(0)))))"""),
				// a template written as a literal over the arguments the expression
				// spells is read here: the arguments first, in order, then the pieces
				// joined, a known int as its decimal text under %d and %s; one whose
				// reading ends in an error or needs a name, and any
				// other template, is the run time's; a right operand that is no tuple
				// expression is the one argument unless its value is a tuple, which a
				// known int cannot be; up to eight pieces are a chain; a dict
				// comprehension stores into the dict it made, a list comprehension of
				// one loop and no condition pushes into a vector of the loop's count
				arguments(
						"""
								def f(a, t):
								    return ["{1}{0!r}".format(a, f(a, t)), "%d: %s%%" % (a, "s"), "%d-%s%r" % (len(t), 7, 8), "{}-{0}".format(a), \
								"%s" % a, t.format(a), "{k}".format(k = a), "%s %s" % (a,), {k: a for k in t}, "%d!" % len(t), "<%r>" % f(a, t), \
								[k for k in t], "%s%s%s%s%s" % (a, a, a, a, a)]
								""",
						"""
								(DEFUN |f| (|a| |t|) ($MAKE-LIST \
								(LET* ((%SL-ARG1 (|f| |a| |t|))) (%STRING-CONCAT ($B-STR %SL-ARG1) ($B-REPR |a|))) \
								(%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT ($CONVERSION |a| #\\d) ": ") "s") "%") \
								(LET* ((%SL-ARG2 ($B-LEN |t|))) (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT \
								(%DECIMAL-PIECE %SL-ARG2) "-") (%DECIMAL-PIECE 7)) ($B-REPR 8))) \
								($M-FORMAT "{}-{0}" ($MAKE-TUPLE |a|) ($MAKE-DICT)) \
								(IF ($ONE-ARGUMENT-P |a|) ($B-STR |a|) ($MOD "%s" |a|)) \
								($M-FORMAT |t| ($MAKE-TUPLE |a|) ($MAKE-DICT)) ($M-FORMAT "{k}" ($MAKE-TUPLE) ($MAKE-DICT "k" |a|)) \
								($MOD "%s %s" ($MAKE-TUPLE |a|)) \
								(LET* ((%SL-SEQ4 |t|) (%SL-ITEMS5 ($ITERATE %SL-SEQ4)) (%SL-COUNT6 (LENGTH %SL-ITEMS5)) (%SL-INDEX7 0)) \
								(LET ((%SL-ACC3 ($EMPTY-DICT)) (|k| :%UNBOUND)) (WHILE (< %SL-INDEX7 %SL-COUNT6) \
								(SETQ |k| (AREF %SL-ITEMS5 %SL-INDEX7)) (SETQ %SL-INDEX7 (+ %SL-INDEX7 1)) \
								($DICT-PUT %SL-ACC3 |k| |a|)) ($ITERATED %SL-SEQ4) %SL-ACC3)) \
								(LET* ((%SL-ARG8 ($B-LEN |t|))) (%STRING-CONCAT (%DECIMAL-PIECE %SL-ARG8) "!")) \
								(LET ((%SL-ARG9 (|f| |a| |t|))) (IF ($ONE-ARGUMENT-P %SL-ARG9) \
								(%STRING-CONCAT (%STRING-CONCAT "<" ($B-REPR %SL-ARG9)) ">") ($MOD "<%r>" %SL-ARG9))) \
								(LET* ((%SL-SEQ11 |t|) (%SL-ITEMS12 ($ITERATE %SL-SEQ11)) (%SL-COUNT13 (LENGTH %SL-ITEMS12)) \
								(%SL-INDEX14 0)) (LET ((%SL-ACC10 ($VECTOR-OF %SL-COUNT13)) (|k| :%UNBOUND)) \
								(WHILE (< %SL-INDEX14 %SL-COUNT13) (SETQ |k| (AREF %SL-ITEMS12 %SL-INDEX14)) \
								(SETQ %SL-INDEX14 (+ %SL-INDEX14 1)) (VECTOR-PUSH-EXTEND |k| %SL-ACC10)) \
								($ITERATED %SL-SEQ11) ($LIST-FROM %SL-ACC10))) \
								(%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT ($B-STR |a|) ($B-STR |a|)) \
								($B-STR |a|)) ($B-STR |a|)) ($B-STR |a|))))
								(SETQ |f| ($MAKE-FUNCTION "f" '("a" "t") NIL 2 NIL NIL #'|f|))"""),
				// what the lowering knows of a string: two are joined as they stand, one
				// and an operand that may be one behind a test, str of a known int is
				// its decimal text; a division by a divisor
				// that is no constant tests it against zero, over known ints too, and
				// its quotient is never floor's: what is left of the dividend once the
				// remainder is taken off, divided exactly
				arguments("""
						def g(a, b, s):
						    t = "x" + str(a)
						    return [t + "y", t + s, str(len(s)) + t, a % b, len(s) // len(t)]
						""",
						"""
								(DEFUN |g| (|a| |b| |s|) (LET ((|t| :%UNBOUND)) (SETQ |t| (%STRING-CONCAT "x" ($B-STR |a|))) \
								($MAKE-LIST (%STRING-CONCAT |t| "y") (IF (STRINGP |s|) (%STRING-CONCAT |t| |s|) ($ADD |t| |s|)) \
								(%STRING-CONCAT (%DECIMAL-PIECE ($B-LEN |s|)) |t|) \
								(IF (AND (INTEGERP |a|) (INTEGERP |b|) (NOT (= |b| 0))) (MOD |a| |b|) ($MOD |a| |b|)) \
								(LET* ((%SL-LEFT1 ($B-LEN |s|)) (%SL-RIGHT2 ($B-LEN |t|))) (IF (NOT (= %SL-RIGHT2 0)) \
								(/ (- %SL-LEFT1 (MOD %SL-LEFT1 %SL-RIGHT2)) %SL-RIGHT2) ($FLOORDIV %SL-LEFT1 %SL-RIGHT2))))))
								(SETQ |g| ($MAKE-FUNCTION "g" '("a" "b" "s") NIL 3 NIL NIL #'|g|))"""),
				// a local a loop only appends to collects its pieces while the loop runs
				// and is joined after it: from the start when it is known to be a
				// string, else when it holds one as the loop starts; a piece that is no
				// string is the helper's, over the string so far
				arguments("""
						def j(xs, s):
						    t = ""
						    for x in xs:
						        t += str(x)
						        s = s + x
						    return t + s
						""",
						"""
								(DEFUN |j| (|xs| |s|) (LET ((|t| :%UNBOUND) (|x| :%UNBOUND)) (SETQ |t| "") \
								(LET ((%SL-PIECES5 (LIST |t|)) (%SL-PIECES6 (IF (STRINGP |s|) (LIST |s|)))) \
								(LET* ((%SL-SEQ1 |xs|) (%SL-ITEMS2 ($ITERATE %SL-SEQ1)) (%SL-COUNT3 (LENGTH %SL-ITEMS2)) (%SL-INDEX4 0)) \
								(WHILE (< %SL-INDEX4 %SL-COUNT3) (SETQ |x| (AREF %SL-ITEMS2 %SL-INDEX4)) \
								(SETQ %SL-INDEX4 (+ %SL-INDEX4 1)) (SETQ %SL-PIECES5 (CONS ($B-STR |x|) %SL-PIECES5)) \
								(IF %SL-PIECES6 (IF (STRINGP |x|) (SETQ %SL-PIECES6 (CONS |x| %SL-PIECES6)) \
								($ADD ($CONCAT-REVERSED %SL-PIECES6) |x|)) \
								(SETQ |s| (IF (AND (INTEGERP |s|) (INTEGERP |x|)) (+ |s| |x|) ($ADD |s| |x|))))) \
								($ITERATED %SL-SEQ1)) (SETQ |t| ($CONCAT-REVERSED %SL-PIECES5)) \
								(IF %SL-PIECES6 (SETQ |s| ($CONCAT-REVERSED %SL-PIECES6)))) \
								(IF (STRINGP |s|) (%STRING-CONCAT |t| |s|) ($ADD |t| |s|))))
								(SETQ |j| ($MAKE-FUNCTION "j" '("xs" "s") NIL 2 NIL NIL #'|j|))"""),
				// what the lowering knows: a loop over range counts, its bounds checked
				// as range checks them unless they are known ints, a step that is no
				// constant with them; an operator over known ints, the truth of an int
				// or a Boolean and a comparison with None are Common Lisp's; a tuple of
				// targets takes a tuple of values with none made
				arguments("""
						def f(n, xs, s):
						    t = 0
						    done = False
						    for i in range(n):
						        t += i % 7
						    for i in range(len(xs), 0, -1):
						        done = done or t > i
						    for i in range(n, 9, t):
						        if t and done and s != None:
						            t, s = t // 2 << 1, s * 2.5 + t
						    return -t
						""", """
						(DEFUN |f| (|n| |xs| |s|) (LET ((|t| :%UNBOUND) (|done| :%UNBOUND) (|i| :%UNBOUND)) \
						(SETQ |t| 0) (SETQ |done| NIL) \
						(LET* ((%SL-NEXT1 0) (%SL-STOP2 ($LOOP-STOP %SL-NEXT1 |n|))) \
						(WHILE (< %SL-NEXT1 %SL-STOP2) (SETQ |i| %SL-NEXT1) \
						(SETQ %SL-NEXT1 (+ %SL-NEXT1 1)) (SETQ |t| (+ |t| (MOD |i| 7))))) \
						(LET* ((%SL-NEXT3 ($B-LEN |xs|))) \
						(WHILE (> %SL-NEXT3 0) (SETQ |i| %SL-NEXT3) \
						(SETQ %SL-NEXT3 (+ %SL-NEXT3 -1)) (SETQ |done| (IF |done| T (> |t| |i|))))) \
						(LET* ((%SL-NEXT4 |n|) (%SL-STOP5 9) (%SL-STEP6 ($LOOP-STEP %SL-NEXT4 %SL-STOP5 |t|))) \
						(WHILE (IF (< 0 %SL-STEP6) (< %SL-NEXT4 %SL-STOP5) (> %SL-NEXT4 %SL-STOP5)) \
						(SETQ |i| %SL-NEXT4) (SETQ %SL-NEXT4 (+ %SL-NEXT4 %SL-STEP6)) \
						(IF (AND (AND (NOT (= |t| 0)) |done|) (NOT (EQ |s| :NONE))) \
						(LET ((%SL-ELEMENT7 (ASH (ASH |t| -1) 1)) (%SL-ELEMENT8 ($ADD ($MUL |s| 2.5) |t|))) \
						(SETQ |t| %SL-ELEMENT7) (SETQ |s| %SL-ELEMENT8))))) (- |t|)))
						(SETQ |f| ($MAKE-FUNCTION "f" '("n" "xs" "s") NIL 3 NIL NIL #'|f|))"""),
				// a built-in: bound while lowering, defaults filled, the arguments still
				// evaluated as written; one that does not fit goes to the run-time
				// binder,
				// as a value
				arguments("def f(xs, k, r):\n    return sorted(xs, reverse = r(), key = k()), len(*xs)\n",
						"""
								(DEFUN |f| (|xs| |k| |r|) ($MAKE-TUPLE \
								(LET* ((%SL-ARG1 ($CALL |r| NIL NIL)) (%SL-ARG2 ($CALL |k| NIL NIL))) ($B-SORTED |xs| %SL-ARG2 %SL-ARG1)) \
								($CALL ($BUILTIN "len" '("x") NIL 1 1 NIL NIL #'$B-LEN) ($STAR-ELEMENTS |xs|) NIL)))
								(SETQ |f| ($MAKE-FUNCTION "f" '("xs" "k" "r") NIL 3 NIL NIL #'|f|))"""),
				// a method: its helper, the receiver first; a name no type has is refused
				// before its arguments are evaluated; uncalled, it is bound to its
				// receiver
				arguments("def f(x, g):\n    x.update(g(), a = 1)\n    x.nope(g())\n    return x.append\n",
						"""
								(DEFUN |f| (|x| |g|) ($M-UPDATE |x| ($MAKE-TUPLE ($CALL |g| NIL NIL)) ($MAKE-DICT "a" 1)) ($NO-ATTRIBUTE |x| "nope") \
								($METHOD |x| '("list") "append" '("x") NIL 1 1 NIL NIL #'$M-APPEND))
								(SETQ |f| ($MAKE-FUNCTION "f" '("x" "g") NIL 2 NIL NIL #'|f|))"""),
				// assignment: the value before the target's operands; an augmented one
				// evaluates the target's operands once, and what it reads, and updates
				// a list, a set or a dict in place -- a dict's item through its own
				// cell when the value runs nothing; a bytes literal is its octets
				arguments(
						"def f(a, g, i):\n    a[g()] = g()\n    a[i], i = i, a\n    a[g()] -= 1\n    i += [1]\n    i |= b\"\\xffa\"\n",
						"""
								(DEFUN |f| (|a| |g| |i|) \
								(LET* ((%SL-ARG1 ($CALL |g| NIL NIL)) (%SL-ARG2 ($CALL |g| NIL NIL))) ($SET-INDEX |a| %SL-ARG2 %SL-ARG1)) \
								(LET ((%SL-ELEMENT3 |i|) (%SL-ELEMENT4 |a|)) \
								($SET-INDEX |a| |i| %SL-ELEMENT3) (SETQ |i| %SL-ELEMENT4)) \
								(LET* ((%SL-KEY5 ($CALL |g| NIL NIL))) (LET ((%SL-CELL7 ($ITEM-CELL |a| %SL-KEY5))) \
								(IF %SL-CELL7 (RPLACD %SL-CELL7 (LET* ((%SL-LEFT8 (CDR %SL-CELL7))) \
								(IF (INTEGERP %SL-LEFT8) (- %SL-LEFT8 1) ($SUB-IN-PLACE %SL-LEFT8 1)))) ($SET-INDEX |a| %SL-KEY5 \
								(LET* ((%SL-LEFT6 ($INDEX |a| %SL-KEY5))) (IF (INTEGERP %SL-LEFT6) (- %SL-LEFT6 1) ($SUB-IN-PLACE %SL-LEFT6 1))))))) \
								(SETQ |i| ($ADD-IN-PLACE |i| ($LIST-OF '(1)))) (SETQ |i| ($BIT-OR-IN-PLACE |i| ($BYTES-LITERAL #(255 97)))) :NONE)
								(SETQ |f| ($MAKE-FUNCTION "f" '("a" "g" "i") NIL 3 NIL NIL #'|f|))"""),
				// --starlark-standard spec: a call while a call of the same declaration
				// runs is refused, by a flag of the declaration's own, spelled behind
				// the file's prefix
				arguments("# spec\ndef f(n):\n    return f(n - 1)\n", """
						(DEFUN |f| (|n|) ($ENTER |sl%(t.star)%SL-ACTIVE1| "f") \
						(LET ((%SL-RESULT2 (|f| (IF (INTEGERP |n|) (- |n| 1) ($SUB |n| 1))))) \
						($LEAVE |sl%(t.star)%SL-ACTIVE1|) %SL-RESULT2))
						(SETQ |sl%(t.star)%SL-ACTIVE1| (LIST NIL))
						(SETQ |f| ($MAKE-FUNCTION "f" '("n") NIL 1 NIL NIL #'|f|))"""),
				// load: the module's definitions with the program's, its globals behind
				// its path; its statements where the first load of it stands, behind a
				// state that runs them once and between the two forms that bracket a
				// file's run; what the statement binds is a global of the loading file,
				// read through a check where a path of the module may not assign it. A
				// name bound by the load alone is entered directly. @package is a Common
				// Lisp package: the symbol's function, called as it stands. A global is
				// known as a local is: the module's x is an int.
				arguments("""
						load("m.star", "f", y = "x", "late")
						load("@cl", "gcd", up = "string-upcase")
						def g(n):
						    return f(n, y), gcd(n, 4), late
						""", """
						(DEFUN |@f| (|a| |b|) (IF (AND (INTEGERP |a|) (INTEGERP |b|)) (+ |a| |b|) ($ADD |a| |b|)))
						(DEFVAR |@%SL-FILE| NIL)
						(DEFUN |g| (|n|) ($MAKE-TUPLE (|@f| |n| |y|) (CL::GCD |n| 4) |late|))
						(SETQ |sl%(t.star)%SL-FILE| ($FILE-BEGIN))
						(SETQ |@%SL-FILE| (IF |@%SL-FILE| T ($FILE-BEGIN)))
						(IF (CONSP |@%SL-FILE|) (SETQ |@late| :%UNBOUND))
						(IF (CONSP |@%SL-FILE|) (SETQ |@x| 1))
						(IF (CONSP |@%SL-FILE|) (SETQ |@_y| 2))
						(IF (CONSP |@%SL-FILE|) (SETQ |@f| ($MAKE-FUNCTION "f" '("a" "b") NIL 2 NIL NIL #'|@f|)))
						(IF (CONSP |@%SL-FILE|) (IF (NOT (= |@x| 0)) (SETQ |@late| 2)))
						(IF (CONSP |@%SL-FILE|) (SETQ |@%SL-FILE| ($FILE-END |@%SL-FILE|)))
						(SETQ |f| |@f|)
						(SETQ |y| |@x|)
						(SETQ |late| ($LOADED |@late| "late" "m.star"))
						(SETQ |gcd| ($FOREIGN "cl:gcd" #'CL::GCD))
						(SETQ |up| ($FOREIGN "cl:string-upcase" #'CL::STRING-UPCASE))
						(SETQ |g| ($MAKE-FUNCTION "g" '("n") NIL 1 NIL NIL #'|g|))
						($FILE-END |sl%(t.star)%SL-FILE|)"""));
	}

	@ParameterizedTest
	@MethodSource("rows")
	void aConstructLowersToItsRowOfTheTable(String source, String forms) {
		assertThat(lowered(source)).isEqualTo(forms.replace("$", RT).replace("@", "sl%(m.star)"));
	}

	static List<Arguments> refusals() {
		return List.of(arguments("x = 1\nprint(nope)\n", "t.star:2:7: undefined: nope"),
				arguments("def f():\n    return g()\n", "t.star:2:12: undefined: g"),
				// load: a file that is not there, a name the module keeps or does not
				// define -- what it loaded itself is not its own -- a file loading the
				// one that loads it, a name no identifier can bind, a load that is not a
				// top-level statement
				arguments("load(\"nope.star\", \"x\")\n", "t.star:1:1: cannot load nope.star: file not found"),
				arguments("load(\"m.star\", \"_y\")\n",
						"t.star:1:16: load: names with leading underscores are not exported: _y"),
				arguments("load(\"m.star\", \"z\")\n", "t.star:1:16: load: name z not found in module m.star"),
				arguments("load(\"reexport.star\", \"x\")\n",
						"t.star:1:23: load: name x not found in module reexport.star"),
				arguments("load(\"cycle.star\", \"x\")\n", "cycle.star:1:1: cannot load t.star: cycle in load graph"),
				arguments("load(\"@cl\", \"string-upcase\")\n",
						"t.star:1:13: load: \"string-upcase\" is no identifier: write NAME = \"string-upcase\""),
				arguments("if True:\n    load(\"m.star\", \"x\")\n", "t.star:2:5: load statement within a conditional"),
				// --starlark-standard spec
				arguments("# spec\nx = 1\nif x:\n    pass\n", "t.star:3:1: if statement not within a function"),
				arguments("# spec\nfor x in []:\n    pass\n", "t.star:2:1: for loop not within a function"),
				arguments("# spec\nx, y = 1, 2\ndef y():\n    pass\n",
						"t.star:3:1: cannot reassign global y declared at t.star:2:4"),
				arguments("# spec\nload(\"m.star\", \"x\")\nx = 2\n",
						"t.star:3:1: cannot reassign local x declared at t.star:2:16"),
				arguments("# spec\nx = 2\nload(\"m.star\", \"x\")\n", "t.star:3:16: cannot reassign top-level x"));
	}

	@ParameterizedTest
	@MethodSource("refusals")
	void aNameNothingBindsAndWhatTheSpecRefusesAreRefusedAtTheirPosition(String source, String message) {
		assertThatThrownBy(() -> Starlark.read(source, "t.star", standard(source), BESIDE))
			.isInstanceOf(LispReadException.class)
			.hasMessage(message);
	}

	/**
	 * The direct tier calls a helper with the parameters its signature declares, in that
	 * order: the helper {@code starlark.lisp} defines must take exactly those.
	 */
	@Test
	void everyBuiltinsHelperTakesTheParametersItsSignatureDeclares() {
		Map<String, Integer> arities = new HashMap<>();
		for (LispVal form : StarlarkLibrary.forms()) {
			if (form instanceof LispCons definition && definition.car() instanceof LispSymbol head
					&& head.name().equals("DEFUN")) {
				List<LispVal> parts = definition.toList();
				List<LispVal> parameters = parts.get(2) instanceof LispCons list ? list.toList() : List.of();
				boolean plain = parameters.stream()
					.allMatch(parameter -> parameter instanceof LispSymbol symbol && !symbol.name().startsWith("&"));
				arities.put(((LispSymbol) parts.get(1)).name(), plain ? parameters.size() : -1);
			}
		}
		assertThat(StarlarkBuiltins.signatures()).hasSizeGreaterThan(50).allSatisfy(signature -> {
			int expected = signature.params().size() + (signature.varargs() ? 1 : 0) + (signature.kwargs() ? 1 : 0)
					+ (signature.isMethod() ? 1 : 0);
			assertThat(arities).as("the helper of %s", signature.name()).containsEntry(signature.helper(), expected);
		});
	}

}
