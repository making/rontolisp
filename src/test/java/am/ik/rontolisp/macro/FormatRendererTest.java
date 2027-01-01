package am.ik.rontolisp.macro;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The anti-drift pin between the TWO renderings of a format control string: the static
 * expansion of a literal control ({@code LispMacroExpander.expandFormat}, which lowers to
 * string pieces) and the runtime renderer ({@code format-render.lisp}, which interprets
 * the control at run time).
 *
 * <p>
 * They are separate implementations on purpose -- the literal path compiles to
 * concatenation with no interpreter in the output, which is why every {@code format} in a
 * compiled program stays cheap -- so the only thing keeping them honest is a table
 * exercised through BOTH. Each case here is rendered twice from the same source text:
 * once with the control inline (static) and once through a variable (runtime). A
 * directive whose two implementations disagree fails here rather than in whichever
 * program happens to compute its control string.
 */
class FormatRendererTest {

	/**
	 * Each case is "control|arguments"; both are spliced into the two format calls
	 * verbatim, so a case reads exactly like the call a program would write.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "~a ~s ~d|1 \"s\" 42", "~5,'0d|7", "~10a|~5,'0d||\"foo\" 42", "~:d and ~@d|1000000 42",
			"~,2f and ~$|3.14159 3.14159", "~e and ~,4e|1234.5 3.14159265", "~x ~o ~b ~8r|255 64 5 4096",
			"~r ~:r ~@r ~:@r|12 12 14 14", "~r|1.5", "~,10:r ~v@r|101 nil 9", "~c ~@c ~:c|#\\a #\\b #\\Newline",
			"~(~a~) ~:(~a~) ~@(~a~)|\"FOO BAR\" \"foo bar\" \"foo bar\"",
			"~[zero~;one~:;many~] ~:[no~;yes~] ~@[x=~a~]|1 t 42", "~{<~a>~} ~:{(~a,~a)~}|'(1 2) '((x 1) (y 2))",
			"~{~a~^, ~}|'(1 2 3)", "~a ~:* ~a|1", "~?|\"[~a-~a]\" '(1 2)", "~g ~g|1234.5 1.0e20",
			"~e ~,,2e ~@e ~,,,0e|pi pi 42.0 1.23e-4", "~g ~@g ~g ~g|0.5 0.5 0.00012345 0.0",
			"PostgreSQL warning: ~A~@[~%~A~]|\"relation exists\" nil", "~v,'*d|8 42", "~#[none~;one~:;many~]|'a 'b",
			"~a~a~0@*~a|1 2", "~[x~a~;y~a~] ~a|5 1 2", "~a~*~a|1 2 3", "a~2%b|", "~3~|", "abc~&def~&~&ghi|",
			"~[a~;~[x~;y~]~]|1 1", "[~v{ ~}]|2 0", "[~v{ ~}]|2 nil", "[~v{~^x~}]|3 \"ab\"", "[~v{x~:}]|2 0",
			"~{~v{-~}~^+~:*~}|'(3 4 0)", "~:@{[~a ~a]~}|'(1 2) '(3 4)", "~2{~a,~}|'(1 2 3 4)",
			"~d ~:d ~@d|-5 -1234567 -7", "~,3f ~,2f|-3.14159 -0.005", "~e ~,3e|0.0 0.0", "~,3,2e|1234.5",
			// Padding parameters: a run-time one may be nil, which is one not given.
			"[~va][~v@s][~v,vd][~vx][~8,vr][~v,2f][~v,2e][~,,v$][~va]|nil 1 nil 2 nil nil 3 nil 4 nil 5 nil 1.5 nil 1.5 nil 1.5 4 6",
			"[~v,vd][~5,,,va][~v,vx]|6 (car '(nil)) 42 (car '(nil)) :x 6 (car '(#\\*)) 42",
			// The static expansion DECLINES these: a column increment, a comma character
			// or interval read at run time, a parameter past 64 bits, an empty ~{ body.
			"[~4,3a][~,,2a][~+6d]|nil 1 2", "~,,v:d ~,,',,v:d ~,,v,v:x|#\\. 1234567 2 1234567 #\\_ 4 65536",
			"~-99999999999999999999a|1", "~{~}~:{~}~@{~}|\"~a,\" '(1 2) \"~a;\" '((1 2) (3)) \"~a.\" 4 5",
			"~{~a~1,1^~a~}~a~0^~a|'(1 2) 3 4", "~:{~a~:^,~}|'((1) (2) (3))",
			"~,,,0e ~,3,,-1e ~,3,,2e ~,3,,4e ~,0e|2.5 123.456 123.456 2.5 2.0", "~,3,,0e ~,,,3e|0.0 0.0",
			"~$ ~,3$ ~2,4$|3.5 3.5 3.5", "~w ~:w ~@w|\"s\" '(1 2) 3",
			"Expect ~W to be ~:[true~;false~].|'(= (add 1 2) 3) nil", "~:a ~:s|nil nil", "[~10@a]|\"hi\"",
			"~,,,4:b|255", "~a~^~a|1", "~{~a~^-~}|'(1 2 3)", "~:{~a~^/~a~}|'((1 2) (3) (4 5))", "&#x~x;|233",
			// ~f / ~$ past the point where the scaled magnitude is no longer exact to the
			// unit: the shortest digits padded with zeros. Both paths call the ONE
			// %fixed-decimal primitive, so both answer the same digits; before it they
			// scaled by different powers of ten and answered different ones.
			"~,25F ~,30F|3.14159 1.5", "~,2F ~,0F|1e30 -1e30", "~,2F|-0.0", "~,3$|-0.5",
			// ~F without d: the shortest digits fitted to w, and the padding of a
			// non-real or non-integer argument (format-float.lisp on both paths).
			"[~5f][~7f][~3f][~1f][~3@f][~2f][~4,,,'*f]|123.456 6.67e-4 0.125 1/3 -0.0 0.95 123.456",
			"[~f][~f][~,,-2f][~5,,,'*,'-f][~10f][~e][~g][~5d][~5,'*x]|4 1e22 1.5e-7 :x #c(1 2) \"ab\" :x 1.5 :x",
			// ~E without d fitted to w, a rounding that carries, and ~G's parameters.
			"[~8e][~5e][~3e][~8,,,-1e][~9,,1,,'*e][~6e][~5e][~@e]|1/3 9.99 0.3333333333333333 0.9996 1d10 -0.0 :x -0.0",
			"[~8g][~8,2g][~12,3,2g][~5,,,,'*g][~1,,,,'*g][~,0g][~12,,,0g][~v,vg][~5,,,,'*,'-g]|1.5 123.456 1234567.0 0.0 1.5 2.5 1.2345e-4 8 2 9.999 :x",
			// The logical block / justification family. The static expansion DECLINES
			// every one of these, so both columns are the runtime renderer -- the rows
			// are here so a future static implementation has to match it.
			"~@<a~:@_b~:>|", "~@<a~_b~:>|", "~@<~a and ~a~:>|1 2", "~<~@;~a~:>|'(\"x\")",
			"~<~@;~a-~a~:>|'(\"a\" \"b\")", "~<~a~;~a~>|1 2", "~@<x~;y~;z~:>|", "~@<~{~a~^, ~}~:>|'(1 2 3)",
			"before ~@<in~:> after|", "~@<x ~2@T~<~s~:>~:>|'(\"hi\")",
			// Ratios in a radix directive; the zero before a ~w,dF point; ~,dE past
			// the 17 significant digits of a double.
			"~b ~o ~x ~10r|3/5 -3/5 255/16 3/5", "~5@b ~:b ~10@r|3/5 255/16 3/5",
			"~3,2F ~4,2@F ~2,2F ~3,2,,'*F ~2,2,,'*F|1/2 1/2 1/2 1/2 1/2",
			"~,15e ~,16e ~,18e ~,19e ~,18,,3e ~,18,,0e ~,2,,17e ~,16,,17e ~9,18e|pi pi 1.5d0 1.5d0 1.5d0 123.456d0 pi pi 0.0",
			"~,2e ~20,2e ~5,2,,0,'*@e|(* 1d200 1d200) (* -1d200 1d200) (* 1d200 1d200)" })
	void staticAndRuntimeRenderingAgree(String testCase) {
		int split = testCase.lastIndexOf('|');
		String control = testCase.substring(0, split);
		String args = testCase.substring(split + 1);
		LispVal viaLiteral = eval("(format nil \"" + control + "\" " + args + ")");
		LispVal viaRuntime = eval("(let ((c \"" + control + "\")) (format nil c " + args + "))");
		assertThat(viaRuntime).as("runtime control \"%s\"", control).isEqualTo(viaLiteral);
	}

	/**
	 * What SBCL 2.2.9 answers, through BOTH paths: a ratio in a radix directive
	 * (numerator and denominator in the radix, no padding, grouping or plus sign), the
	 * zero before the point of a {@code ~w,dF} only where the width holds it (sign, zero,
	 * point and {@code d} digits) and of a {@code ~$} only where its digit count asks for
	 * it, {@code ~,dE} past the 17 significant digits of a double (the shortest digits
	 * padded with zeros), and a {@code ~&} in or behind a composite, which asks for the
	 * line the text before it is on.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "~b|3/5|11/101", "~o|-3/5|-3/5", "~x|255/16|FF/10", "~10r|3/5|3/5", "~5@b|3/5|11/101",
			"~:b|255/16|11111111/10000", "~3,2F|1/2|.50", "~4,2F|1/2|0.50", "~4,2@F|1/2|+.50", "~2,2F|1/2|.50",
			"~3,2,,'*F|1/2|.50", "~2,2,,'*F|1/2|**", "~5,2F|-1/2|-0.50", "~4,2F|-1/2|-.50", "~3,2F|-1/2|-.50",
			"~5,2F|1/2| 0.50", "~5,2@F|1/2|+0.50", "~v,2F|3 1/2|.50", "~v,2F|nil 1/2|0.50", "~v,vF|4 2 -1/2|-.50",
			"~3,2,-1F|5|.50", "~1,0F|99.99d0|100.", "~3,1F|99.99d0|100.0", "~2,1F|10.5d0|10.5", "~1,0F|0.004d0|.",
			"~3,1F|-0.001d0|-.0", "~2,0F|0.25d0|0.", "~2,0$|1/2|.50", "~0,0$|0|.", "~2,0,6$|-1/2|  -.50",
			"~2,3$|1/2|000.50", "~,18e|1.5d0|1.500000000000000000e+0", "~,19e|1.5d0|1.5000000000000000000e+0",
			"~,18,,3e|1.5d0|150.0000000000000000e-2", "~,18,,0e|123.456d0|0.123456000000000000e+3",
			"~,18,,-2e|123.456d0|0.001234560000000000e+5", "~12,18e|0.0d0|.000000000000000000e+0",
			"~,16e|pi|3.1415926535897930e+0", "~26,18,,,'*e|1.5d0|   1.500000000000000000e+0",
			"~20,18,,,'*e|1.5d0|********************", "~{~&~a~}|'(1 2)|1\n2", "x~{~&~a~}|'(1 2)|x\n1\n2",
			"~{~a~^~&~}|'(1 2 3)|1\n2\n3", "~@{~&~a~}|1 2|1\n2", "~:{~&~a=~a~}|'((1 2) (3 4))|1=2\n3=4",
			"~:@{~&~a~}|'(1) '(2)|1\n2", "~{~{~&~a~}~}|'((1 2) (3))|1\n2\n3",
			"a~{~:{~&~a~}~a~}|'(((1) (2)) 3)|a\n1\n23", "~{~a~%~}~&x|'(1 2)|1\n2\nx", "a~2%~{~&~a~}|'(1)|a\n\n1",
			"a~%~{~2&~a~}|'(1 2)|a\n\n1\n\n2", "~{~a~}~&~a|nil 1|1", "~2{~a~}~0{~a~}|'(x y . z) 'a|XY",
			"abc~@[~&~a~]x|1|abc\n1x", "abc~@[~&~a~]~&x|nil|abc\nx", "a~[~&b~;c~]~&d|0|a\nb\nd", "a~:[~;~&~]~&b|t|a\nb",
			"abc~(~&D~)x||abc\ndx" })
	void directiveAnswersMatchTheSbclProbes(String testCase) {
		int second = testCase.lastIndexOf('|');
		int first = testCase.lastIndexOf('|', second - 1);
		String control = testCase.substring(0, first);
		String args = testCase.substring(first + 1, second);
		String expected = testCase.substring(second + 1);
		assertThat(eval("(format nil \"" + control + "\" " + args + ")")).as("literal \"%s\"", control)
			.isEqualTo(new LispString(expected));
		assertThat(eval("(let ((c \"" + control + "\")) (format nil c " + args + "))"))
			.as("runtime control \"%s\"", control)
			.isEqualTo(new LispString(expected));
	}

	/**
	 * The gates that give a compiled program definitions by the directives its string
	 * literals spell: {@code format-float.lisp} for a {@code ~G}, or an {@code ~E} or
	 * {@code ~F} without a digit count, the pretty printer for {@code ~_}, {@code ~I},
	 * {@code ~:T} and {@code ~:>}, the justification arm for a {@code ~>} without colon,
	 * the printer variables for {@code ~W}. A miss compiles the literal site to a call of
	 * an undefined function, or to the stub's text.
	 */
	@Test
	void theDefinitionGatesSeeEveryDirectiveThatCallsThem() {
		for (String control : List.of("~g", "x ~@G y", "~e", "~@E", "~,,2e", "~,,,0e", "~,,,,,,'dE", "~10e", "~v,,,'eE",
				"~,16e", "~,18,,-1e", "~,2,,17e", "~,,,vE", "~f", "~10F", "~v,,2@f")) {
			assertThat(FormatRenderer.spellsFloatDirective(control)).as(control).isTrue();
		}
		for (String control : List.of("~,4e", "~,15e", "~,17,,-1e", "~10,3,2,0e", "~,2,,3e", "~~e", "~'eA",
				"~a ~d ~,2f", "~8,vF", "~,ve", "~,2,,vE", "")) {
			assertThat(FormatRenderer.spellsFloatDirective(control)).as(control).isFalse();
		}
		for (String control : List.of("~_", "a~:@_b", "~2I", "~:i", "~3,2:T", "~:@t", "~<a~:>", "~:<x~:@>")) {
			assertThat(FormatRenderer.spellsPrettyDirective(List.of(new LispString(control)))).as(control).isTrue();
		}
		for (String control : List.of("~T", "~10,2@T", "~<a~>", "~~_", "~'_A", "~a ~d")) {
			assertThat(FormatRenderer.spellsPrettyDirective(List.of(new LispString(control)))).as(control).isFalse();
		}
		for (String control : List.of("~<a~>", "~10,2<a~;b~>", "~:@<x~>")) {
			assertThat(FormatRenderer.spellsJustification(List.of(new LispString(control)))).as(control).isTrue();
		}
		for (String control : List.of("~<a~:>", "~<a~:@>", "~~>", "~'>A")) {
			assertThat(FormatRenderer.spellsJustification(List.of(new LispString(control)))).as(control).isFalse();
		}
		for (String control : List.of("~W", "~:@w", "x~@Wy")) {
			assertThat(FormatRenderer.spellsWriteDirective(List.of(new LispString(control)))).as(control).isTrue();
		}
		for (String control : List.of("~~W", "~'wA", "~A")) {
			assertThat(FormatRenderer.spellsWriteDirective(List.of(new LispString(control)))).as(control).isFalse();
		}
		for (String control : List.of("~x", "a~ob", "~8r", "~5,'0d ~B", "~:r")) {
			assertThat(FormatRenderer.spellsRadixDirective(List.of(new LispString(control)))).as(control).isTrue();
		}
		for (String control : List.of("~~x", "~'xA", "~a ~d", "")) {
			assertThat(FormatRenderer.spellsRadixDirective(List.of(new LispString(control)))).as(control).isFalse();
		}
	}

	/**
	 * The shape from the report that motivated the shared renderer: a mixed control
	 * string whose padded and conditional directives the cut-down fallback left LITERAL
	 * while still consuming their arguments, so everything after them came out shifted.
	 */
	@Test
	void aMixedControlStringNeitherLosesNorShiftsArguments() {
		String control = "A=~A S=~S D=~D ~5,'0D% ~{~A~^,~} ~@[cond=~A~] ~~ end";
		String args = "1 \"s\" 42 7 (list 1 2) \"c\"";
		assertThat(eval("(let ((c \"" + control + "\")) (format nil c " + args + "))"))
			.isEqualTo(new LispString("A=1 S=\"s\" D=42 00007% 1,2 cond=c ~ end"));
	}

	/**
	 * A malformed runtime control renders as text; a directive reading past the arguments
	 * signals, with the literal path's text (ci-spec
	 * {@code format-runtime-control-signals-a-missing-argument} covers every backend).
	 */
	@Test
	void aMalformedRuntimeControlRendersButAMissingArgumentSignals() {
		assertThat(eval("(let ((c \"abc~\")) (format nil c))")).isEqualTo(new LispString("abc~"));
		assertThat(eval("(let ((c \"a~Qb\")) (format nil c 1))")).isEqualTo(new LispString("a~Qb"));
		assertThat(eval("(let ((c \"~{~a\")) (format nil c '(1 2)))")).isEqualTo(new LispString("12"));
		assertThat(eval("(let ((c \"~a ~a\")) (handler-case (format nil c 1) (error (e) (princ-to-string e))))"))
			.isEqualTo(new LispString("format: not enough arguments for directive ~a"));
		assertThat(eval("(let ((c \"~d\")) (format nil c \"xyz\"))")).isEqualTo(new LispString("xyz"));
	}

	/**
	 * {@code ~/name/} calls a user function as {@code (name stream object colon-p at-p)}.
	 * The name resolves as if by {@code find-symbol}, where a single and a double colon
	 * are equivalent -- so a package-qualified spelling reaches an INTERNAL symbol too,
	 * which is what esrap's {@code ~/esrap:print-terminal/} needs.
	 */
	@Test
	void userFunctionDirectiveCallsTheNamedFunction() {
		String define = "(defun fmt-brackets (s x &optional c a) (princ (if c \"[\" \"<\") s) (princ x s)"
				+ " (princ (if a \"]\" \">\") s))";
		assertThat(evalAll(define + " (let ((c \"~/fmt-brackets/\")) (format nil c 42))"))
			.isEqualTo(new LispString("<42>"));
		assertThat(evalAll(define + " (let ((c \"~:@/fmt-brackets/\")) (format nil c 42))"))
			.isEqualTo(new LispString("[42]"));
		assertThat(evalAll(define + " (let ((c \"a ~/cl-user::fmt-brackets/ b\")) (format nil c 1))"))
			.isEqualTo(new LispString("a <1> b"));
		assertThat(evalAll(define + " (let ((c \"~{~/fmt-brackets/~}\")) (format nil c '(1 2)))"))
			.isEqualTo(new LispString("<1><2>"));
		// The directive's prefix parameters follow colon-p and at-p as extra
		// arguments, omitted slots as nil (SBCL 2.2.9).
		String record = "(defun fmt-params (s x c a &rest ps) (format s \"~s\" (list x c a ps)))";
		assertThat(evalAll(record + " (let ((c \"~3@/fmt-params/\")) (format nil c 42))"))
			.isEqualTo(new LispString("(42 NIL T (3))"));
		assertThat(evalAll(record + " (format nil \"~1,2:@/fmt-params/\" 42)"))
			.isEqualTo(new LispString("(42 T T (1 2))"));
		assertThat(evalAll(record + " (format nil \"~,,3/fmt-params/\" 42)"))
			.isEqualTo(new LispString("(42 NIL NIL (NIL NIL 3))"));
		assertThat(evalAll(record + " (format nil \"~v/fmt-params/\" 7 42)"))
			.isEqualTo(new LispString("(42 NIL NIL (7))"));
		assertThat(evalAll(record + " (format nil \"~'x/fmt-params/\" 42)"))
			.isEqualTo(new LispString("(42 NIL NIL (#\\x))"));
	}

	/** The renderer is injected once per program, and only when it can be reached. */
	@Test
	void theRendererIsInjectedOnlyForAProgramThatReachesIt() {
		assertThat(rendererDefunCount("(format t \"~a~%\" 1)")).isZero();
		assertThat(rendererDefunCount("(let ((c \"~a\")) (format nil c 1))")).isOne();
		assertThat(rendererDefunCount("(princ (funcall #'format nil \"~a\" 1))")).isOne();
		assertThat(rendererDefunCount("(format nil \"~?\" \"~a\" '(1))")).isOne();
		// A digit count only the argument's value shows asks for the shortest digits,
		// which
		// the float gate cannot see.
		assertThat(rendererDefunCount("(format nil \"~,vf\" nil 1.5)")).isOne();
		assertThat(rendererDefunCount("(format nil \"~,ve\" 16 1.5)")).isOne();
		assertThat(rendererDefunCount("(format nil \"~,2,,ve\" 17 1.5)")).isOne();
		assertThat(rendererDefunCount("(format nil \"~,ve ~,,,ve ~,vf\" 15 1.5 17 1.5 2 1.5)")).isZero();
		// Twice reachable, still one copy.
		assertThat(rendererDefunCount("(let ((c \"~a\")) (format nil c 1) (format nil c 2))")).isOne();
	}

	/**
	 * The {@code ~/name/} arm rides along only when some control string the compile can
	 * SEE spells the directive. It is the one part of the renderer that resolves a
	 * function out of runtime data, and carrying it costs every program that formats a
	 * computed control the {@code --optimize} funcall-dispatch gate
	 * ({@code .kb/optimize-dead-code-elimination.md}). A program that spells none gets
	 * the stub, which signals if a control assembled at run time ever renders one.
	 */
	@Test
	void theFunctionDesignatorArmIsInjectedOnlyForAProgramThatSpellsTheDirective() {
		// Reaches the renderer, spells no ~/name/ anywhere: the stub.
		assertThat(definesFunctionDesignator("(let ((c \"~a\")) (format nil c 1))")).isFalse();
		assertThat(definesFunctionDesignator("(princ (funcall #'format nil \"~a\" 1))")).isFalse();
		// The directive in the control at the call site.
		assertThat(definesFunctionDesignator("(format nil \"~/f/\" 1)")).isTrue();
		// ...and in ANY string literal, wherever it sits: the control is runtime data, so
		// the literal is the only thing the compile can go on.
		assertThat(definesFunctionDesignator("(let ((c \"~/f/\")) (format nil c 1))")).isTrue();
		assertThat(definesFunctionDesignator("(defvar *c* \"x ~:@/pkg::f/ y\") (let ((c \"~a\")) (format nil c 1))"))
			.isTrue();
		// A lone tilde-slash spells no directive; a slash without a tilde is text.
		assertThat(definesFunctionDesignator("(defvar *p* \"a/b/c\") (let ((c \"~a\")) (format nil c 1))")).isFalse();
	}

	/** Under {@code --dynamic} any name resolves at run time, so the arm always rides. */
	@Test
	void theFunctionDesignatorArmAlwaysRidesUnderDynamic() {
		assertThat(definesFunctionDesignator("(let ((c \"~a\")) (format nil c 1))", true)).isTrue();
	}

	/** Whether the expanded program carries the REAL arm rather than its stub. */
	private boolean definesFunctionDesignator(String source) {
		return definesFunctionDesignator(source, false);
	}

	private boolean definesFunctionDesignator(String source, boolean dynamic) {
		return expand(source, dynamic).stream().anyMatch(form -> "%FMT-FUNCTION-DESIGNATOR".equals(definedName(form)));
	}

	/** How many times the renderer's entry point is DEFINED in the expanded program. */
	private long rendererDefunCount(String source) {
		return expand(source, false).stream().filter(form -> FormatRenderer.RENDER.equals(definedName(form))).count();
	}

	private List<LispVal> expand(String source, boolean dynamic) {
		return LispMacroExpander.expandTopLevelDefinitions(LispReader.readAllFromString(source),
				new java.util.HashMap<>(), new am.ik.rontolisp.ClosRegistry(), null, dynamic);
	}

	@org.jspecify.annotations.Nullable
	private static String definedName(LispVal form) {
		return form instanceof am.ik.rontolisp.LispCons defun && defun.cdr() instanceof am.ik.rontolisp.LispCons rest
				&& rest.car() instanceof am.ik.rontolisp.LispSymbol name ? name.name() : null;
	}

	private LispVal eval(String input) {
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
		return evaluator.eval(LispReader.readFromString(input));
	}

	/** Evaluates several top-level forms in ONE evaluator and answers the last value. */
	private LispVal evalAll(String input) {
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
		LispVal result = am.ik.rontolisp.LispNil.INSTANCE;
		for (LispVal form : LispReader.readAllFromString(input)) {
			result = evaluator.eval(form);
		}
		return result;
	}

}
