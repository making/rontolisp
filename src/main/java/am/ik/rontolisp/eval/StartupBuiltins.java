package am.ik.rontolisp.eval;

import java.util.Set;

import am.ik.rontolisp.ClConstants;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * What a start-up run where its program is compiled may use of the interpreter's own
 * ({@link StartupImage}, {@code .kb/startup-image.md}, "The run"): the built-in functions
 * it may call, the global variables it may name. A built-in is here when it reads its
 * arguments and the heap and nothing of its host -- no clock, entropy, file, socket,
 * environment or thread --, answers on the interpreter what a {@code --no-wasi} module
 * answers, and leaves behind only heap or what it wrote on a standard stream. Any other
 * ends the run where it is called, before it does anything: a built-in added to the
 * interpreter is not here until someone finds it to be so.
 */
final class StartupBuiltins {

	/** The built-in functions a start-up may call. */
	private static final Set<String> SAME = Set.of(
			// numbers (.kb/transcendentals.md): exact, or one algorithm on every backend
			"*", "+", "-", "/", "1+", "1-", "<", "<=", "=", ">", ">=", "ABS", "ACOS", "ACOSH", "ASH", "ASIN", "ASINH",
			"ATAN", "ATANH", "BYTE", "BYTE-POSITION", "BYTE-SIZE", "CEILING", "COS", "COSH", "DENOMINATOR",
			"DEPOSIT-FIELD", "DPB", "EVENP", "EXP", "EXPT", "FCEILING", "FFLOOR", "FLOAT", "FLOAT-RADIX", "FLOATP",
			"FLOOR", "FROUND", "FTRUNCATE", "GCD", "INTEGER-LENGTH", "INTEGERP", "ISQRT", "LCM", "LDB", "LOG", "LOGAND",
			"LOGANDC1", "LOGANDC2", "LOGBITP", "LOGEQV", "LOGIOR", "LOGNAND", "LOGNOR", "LOGNOT", "LOGORC1", "LOGORC2",
			"LOGTEST", "LOGXOR", "MASK-FIELD", "MAX", "MIN", "MINUSP", "MOD", "NUMBERP", "NUMERATOR", "ODDP",
			"PARSE-INTEGER", "PLUSP", "RATIONAL", "RATIONALP", "REALP", "REM", "ROUND", "SCALE-FLOAT", "SIGNUM", "SIN",
			"SINH", "SQRT", "TAN", "TANH", "TRUNCATE", "ZEROP", "%IEEE754-DOUBLE-BITS", "%IEEE754-DOUBLE-FROM-BITS",
			"%IEEE754-SINGLE-BITS", "%IEEE754-SINGLE-FROM-BITS", "%MASK-SIGNED-FIELD", "%SINGLE-FLOAT",
			"%SINGLE-FLOAT-P", "%STRICT-MATH",
			// what a value is
			"ARRAYP", "ATOM", "CHARACTERP", "CONSP", "EQ", "EQL", "EQUAL", "EQUALP", "FUNCTIONP", "HASH-TABLE-P",
			"IDENTITY", "KEYWORDP", "LISTP", "NOT", "NULL", "SIMPLE-STRING-P", "STREAMP", "STRINGP", "SYMBOLP",
			"VECTORP", "%ARRAYP", "%ARRAY-TYPE-P", "%SIMPLE-ARRAY-P", "RONTOLISP:FUTUREP",
			"RONTOLISP:QUANTIZED-MATRIX-P",
			// lists
			"ACONS", "APPEND", "ASSOC", "ASSOC-IF", "BUTLAST", "CAR", "CDR", "CONS", "COPY-ALIST", "COPY-LIST",
			"EIGHTH", "ENDP", "FIFTH", "FIRST", "FOURTH", "GETF", "LAST", "LIST", "MAKE-LIST", "MAPC", "MAPCAN",
			"MAPCAR", "MAPCON", "MAPL", "MAPLIST", "MEMBER", "MEMBER-IF", "NCONC", "NINTH", "NREVERSE", "NTH", "NTHCDR",
			"RASSOC", "RASSOC-IF", "REST", "REVERSE", "RPLACA", "RPLACD", "SECOND", "SEVENTH", "SIXTH", "TENTH",
			"THIRD", "%CHECK-COUNT", "%CHECK-LIST", "%REMF-TAIL", "RONTOLISP::%CONS-CAS-CAR",
			"RONTOLISP::%CONS-CAS-CDR",
			// sequences, where the standard says which element and in what order
			"CONCATENATE", "COPY-SEQ", "COUNT", "COUNT-IF", "ELT", "EVERY", "FILL", "FIND", "FIND-IF", "FIND-IF-NOT",
			"LENGTH", "POSITION", "POSITION-IF", "POSITION-IF-NOT", "REDUCE", "REMOVE", "REMOVE-DUPLICATES",
			"REMOVE-IF", "REMOVE-IF-NOT", "REPLACE", "SOME", "STABLE-SORT", "SUBSEQ", "SUBSTITUTE", "SUBSTITUTE-IF",
			"SUBSTITUTE-IF-NOT", "%CHECK-BOUNDS", "%CHECK-SEQUENCE", "%ELT-CELL", "%ELT-INDEX", "%LIST-AS-SEQUENCE",
			// characters and strings
			"ALPHA-CHAR-P", "CHAR", "CHAR-CODE", "CHAR-DOWNCASE", "CHAR-EQUAL", "CHAR-INT", "CHAR-NAME", "CHAR-UPCASE",
			"CHAR/=", "CHAR<", "CHAR<=", "CHAR=", "CHAR>", "CHAR>=", "CODE-CHAR", "DIGIT-CHAR-P", "LOWER-CASE-P",
			"MAKE-STRING", "SCHAR", "STRING", "STRING-CAPITALIZE", "STRING-DOWNCASE", "STRING-EQUAL",
			"STRING-LEFT-TRIM", "STRING-RIGHT-TRIM", "STRING-TRIM", "STRING-UPCASE", "STRING=", "SYMBOL-NAME",
			"UPPER-CASE-P", "%CHECK-CHARACTER", "%CHECK-STRING", "%CHECK-SYMBOL", "%NORMALIZE-STRING",
			"%REVERSED-CHARS-TO-STRING", "%SCHAR-SET", "%STR-FRESH", "%STRING", "%STRING-CODE", "%STRING-CONCAT",
			"%STRING-COUNT", "%STRING-DOWNCASE-PIECE", "%STRING-HASH", "%STRING-JOIN", "%STRING-ORDER",
			"%STRING-SEARCH", "%STRING-SPLIT", "%STRING-UPCASE-PIECE", "%SUBSTRING", "%SYMBOL-NAME",
			"RONTOLISP::%OCTETS-TO-STRING", "RONTOLISP::%OCTETS-TO-STRING-PACKED",
			"RONTOLISP::%OCTETS-TO-STRING-REPLACING",
			// a value's text
			"PRIN1-TO-STRING", "PRINC-TO-STRING", "WRITE-TO-STRING", "%PC-CLOSE", "%PC-OPEN", "%PC-RADIXED",
			"%DOUBLE-TEXT", "%PRIN1-PIECE", "%PRIN1-TO-STRING", "%PRINC-PIECE", "%PRINC-TO-STRING", "%SHORTEST-DECIMAL",
			"%SHORTEST-GENERAL", "%SHORTEST-SCIENTIFIC", "%SINGLE-TEXT",
			// the printer's fast path: the package a symbol is read under, the heap's as
			// the module's form reads it (LispMacroExpander.expandPrintPackageRawP), and
			// the raw text, the readable half's defun here and the module's where the
			// program can print readably, prin1's conversion where it cannot
			// (expandPrintReadableLeaf), which is that defun's with *print-readably* nil
			"%PRINT-PACKAGE-RAW-P", "%PC-RAW",
			// arrays
			"ADJUST-ARRAY", "ADJUSTABLE-ARRAY-P", "AREF", "ARRAY-DIMENSIONS", "ARRAY-ELEMENT-TYPE",
			"ARRAY-HAS-FILL-POINTER-P", "FILL-POINTER", "MAKE-ARRAY", "ROW-MAJOR-AREF", "VECTOR-POP", "VECTOR-PUSH",
			"VECTOR-PUSH-EXTEND", "%ARRAY-ALIKE", "%ARRAY-BECOME", "%ASET", "%ROW-MAJOR-ASET", "%SET-FILL-POINTER",
			// hash tables: maphash walks the order of insertion on every backend
			"CLRHASH", "GETHASH", "HASH-TABLE-COUNT", "HASH-TABLE-TEST", "MAKE-HASH-TABLE", "MAPHASH", "REMHASH",
			"%PUTHASH", "RONTOLISP::%COPY-EQUAL-TABLE",
			// instances of structures
			"COPY-STRUCTURE", "%OBJ-BARE-NAME", "%OBJ-IS", "%OBJ-NEW", "%OBJ-P", "%OBJ-REF", "%OBJ-SET",
			"%OBJ-SLOT-INDEX", "%OBJ-TAG", "%OBJ-TYPE", "%OBJ-WHICH",
			// calls, values, conditions
			"APPLY", "ERROR", "FUNCALL", "SIGNAL", "SIMPLE-CONDITION-FORMAT-ARGUMENTS",
			"SIMPLE-CONDITION-FORMAT-CONTROL", "VALUES", "VALUES-LIST", "WARN", "%ERROR", "%MAKE-CONDITION-RUNTIME",
			"%OPERAND-TYPE-ERROR", "%WARN",
			// text or octets written on a standard stream, which the run records (no
			// other
			// stream of octets is a start-up's: opening one ends the run), or text into a
			// string
			"FINISH-OUTPUT", "FORCE-OUTPUT", "FORMAT", "FRESH-LINE", "GET-OUTPUT-STREAM-STRING", "INPUT-STREAM-P",
			"MAKE-STRING-OUTPUT-STREAM", "OPEN-STREAM-P", "OUTPUT-STREAM-P", "PRIN1", "PRINC", "PRINT", "TERPRI",
			"WRITE-BYTE", "WRITE-LINE", "WRITE-STRING", "%WRITE-SEQUENCE-PACKED", "%CHECK-STREAM",
			"%MAKE-STRING-OUTPUT-STREAM", "%OPEN-STREAM-P-RAW", "%STRING-STREAM-CONTENTS", "%STRING-STREAM-PIECE",
			// the directives of a module's surface: they run nothing, and a function one
			// imports is the host's (StartupImage.Run.hosted)
			"RONTOLISP:JVM-EXPORT", "RONTOLISP:WASM-EXPORT", "RONTOLISP:WASM-IMPORT",
			// one thread: a lock is an object nothing waits for
			"RONTOLISP:MAKE-MUTEX",
			// the documentation table the expansions call: reads/writes the heap
			"%DOCUMENTATION-LOOKUP", "%DOCUMENTATION-STORE", "%DOCUMENTATION-INIT");

	/**
	 * The integer operations a value made of a reading of the clock stays one through
	 * ({@link ClockDerivation}): each a function of its operands alone, the same on every
	 * backend, which the module of the start-up computes again from its own reading. A
	 * division, a shift and a field are such only by a constant divisor, count and width.
	 */
	private static final Set<String> DERIVING = Set.of("+", "-", "*", "1+", "1-", "ABS", "ASH", "FLOOR", "LOGAND",
			"LOGIOR", "LOGNOT", "LOGXOR", "MAX", "MIN", "MOD", "REM", "TRUNCATE", "%MASK-SIGNED-FIELD");

	/**
	 * The built-ins that read the number of an integer given them and are none of
	 * {@link #DERIVING}: the comparisons, and every other built-in of numbers but the
	 * tests of a value's type. An integer made of a reading that one of them is given is
	 * one the start-up compared, and what it answers is none made of a reading
	 * ({@link ClockDerivation}).
	 */
	private static final Set<String> COMPARING = Set.of("/", "<", "<=", "=", ">", ">=", "ACOS", "ACOSH", "ASIN",
			"ASINH", "ATAN", "ATANH", "BYTE", "BYTE-POSITION", "BYTE-SIZE", "CEILING", "COS", "COSH", "DENOMINATOR",
			"DEPOSIT-FIELD", "DPB", "EQ", "EQL", "EQUAL", "EQUALP", "EVENP", "EXP", "EXPT", "FCEILING", "FFLOOR",
			"FLOAT", "FROUND", "FTRUNCATE", "GCD", "INTEGER-LENGTH", "ISQRT", "LCM", "LDB", "LOG", "LOGANDC1",
			"LOGANDC2", "LOGBITP", "LOGEQV", "LOGNAND", "LOGNOR", "LOGORC1", "LOGORC2", "LOGTEST", "MASK-FIELD",
			"MINUSP", "NUMERATOR", "ODDP", "PLUSP", "RATIONAL", "ROUND", "SCALE-FLOAT", "SIGNUM", "SIN", "SINH", "SQRT",
			"TAN", "TANH", "ZEROP", "%IEEE754-DOUBLE-BITS", "%IEEE754-DOUBLE-FROM-BITS", "%IEEE754-SINGLE-BITS",
			"%IEEE754-SINGLE-FROM-BITS", "%SINGLE-FLOAT", "%STRICT-MATH");

	/**
	 * The library's calendar of the Julian and Gregorian days, by its instances' tag: an
	 * instance whose instant is a reading of the clock holds the fields of that instant,
	 * which {@link #CALENDAR_INSTANT} computes of the instant it is given.
	 */
	static final String CALENDAR = "%struct-java.util.GregorianCalendar";

	/** The slot of a calendar's instant, epoch milliseconds. */
	static final String CALENDAR_TIME = "time";

	/**
	 * The library's {@code Calendar.setTimeInMillis(long)}, as its lowering names it: the
	 * instant set and its fields computed at once (the library's
	 * {@code java/util/Calendar.java}).
	 */
	static final String CALENDAR_INSTANT = "java.util.Calendar.setTimeInMillis(long)";

	/**
	 * The interpreter's global variables a program may name: the standard streams, the
	 * printer's controls, the features (the run sets the module's) -- and {@code *},
	 * {@code +} and {@code /}, named as functions. Another is the host's or the
	 * interpreter's own: the working directory, the random state, a limit.
	 */
	private static final Set<String> VARIABLES = Set.of("*STANDARD-OUTPUT*", "*ERROR-OUTPUT*", "*STANDARD-INPUT*",
			"*TRACE-OUTPUT*", "*FEATURES*", "*PRINT-ARRAY*", "*PRINT-BASE*", "*PRINT-CASE*", "*PRINT-CIRCLE*",
			"*PRINT-ESCAPE*", "*PRINT-GENSYM*", "*PRINT-LENGTH*", "*PRINT-LEVEL*", "*PRINT-LINES*",
			"*PRINT-MISER-WIDTH*", "*PRINT-PPRINT-DISPATCH*", "*PRINT-PRETTY*", "*PRINT-RADIX*", "*PRINT-READABLY*",
			"*PRINT-RIGHT-MARGIN*", "%PP-PRETTY", "%PP-STREAMS", "*", "+", "/");

	/**
	 * The operators the interpreter evaluates itself, calling no built-in function, and
	 * against its own host: the JVM's classes, memory outside the heap. ({@code time} and
	 * {@code print-unreadable-object} are such too, and no lowered Java program holds
	 * them; they are no names to look for, a parameter may be called so.)
	 */
	private static final Set<String> NATIVE = Set.of(LispNames.JAVA_NEW_QUALIFIED, LispNames.JAVA_CALL_QUALIFIED,
			LispNames.JAVA_STATIC_QUALIFIED, LispNames.JAVA_FIELD_QUALIFIED, LispNames.WITH_ARENA_QUALIFIED,
			LispNames.OBJC_WITH_AUTORELEASE_POOL_QUALIFIED, LispNames.TORCH_NO_GRAD_QUALIFIED);

	/**
	 * The Java library's {@code Random()}, as its lowering names it. It reads nothing but
	 * the clock, and its seed is still no start-up's to take there: the specification
	 * makes it distinct at each construction, and every instance of the module would draw
	 * one sequence from it.
	 */
	static final String UNSEEDED = "java.util.Random.<init>()";

	/**
	 * The classes made through {@link #UNSEEDED} that keep nothing of its seed, by their
	 * instances' tags: the library's {@code SecureRandom}, whose {@code setSeed(long)} is
	 * nothing and whose every draw is the host's.
	 */
	private static final Set<String> SEEDLESS = Set.of("%struct-java.security.SecureRandom",
			"%struct-java.security.SecureRandom.Drbg");

	private StartupBuiltins() {
	}

	/**
	 * Whether a start-up may call a built-in function: one of the list, or a check of a
	 * call's keywords.
	 * @param name the function's name
	 * @return whether it answers where the program is compiled as where the module runs
	 */
	static boolean same(String name) {
		return SAME.contains(name) || name.startsWith("%CHECK-KEYWORDS-");
	}

	/**
	 * The built-ins of {@link #SAME}, the names {@link #same} answers apart from the
	 * {@code %CHECK-KEYWORDS-} checks.
	 * @return the names
	 */
	static Set<String> sameNames() {
		return SAME;
	}

	/**
	 * Whether a built-in is an integer operation a value made of a reading of the clock
	 * stays one through.
	 * @param name the function's name
	 * @return whether what it answers of such a value is such a value
	 */
	static boolean deriving(String name) {
		return DERIVING.contains(name);
	}

	/**
	 * Whether a built-in reads the number of an integer given it without being an
	 * operation of {@link #deriving}.
	 * @param name the function's name
	 * @return whether an integer made of a reading it is given is compared
	 */
	static boolean comparing(String name) {
		return COMPARING.contains(name);
	}

	/**
	 * Whether an instance made through {@link #UNSEEDED} keeps nothing of the seed.
	 * @param tag the instance's tag
	 * @return whether a start-up may make it
	 */
	static boolean seedless(String tag) {
		return SEEDLESS.contains(tag);
	}

	/**
	 * Whether a program may name a global variable of the interpreter's own.
	 * @param name the variable's name
	 * @return whether it holds where the program is compiled what the module's holds
	 */
	static boolean named(String name) {
		return VARIABLES.contains(name) || constant(name) != null;
	}

	/**
	 * The number a constant variable of Common Lisp is in the module: some are the
	 * backend's ({@code most-positive-fixnum}), so the run is given the module's.
	 * @param name the variable's name
	 * @return the number, or {@code null} where the name is no constant of a number
	 */
	static @Nullable LispVal constant(String name) {
		LispVal value = ClConstants.value(name, true);
		return value instanceof LispInteger || value instanceof LispDouble ? value : null;
	}

	/**
	 * Whether an operator is one the interpreter runs against its own host.
	 * @param name the operator's name
	 * @return whether a program naming it is left to start where its module does
	 */
	static boolean ofTheInterpreter(String name) {
		return NATIVE.contains(name);
	}

}
