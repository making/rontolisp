package am.ik.rontolisp.compiler;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispNames;
import org.jspecify.annotations.Nullable;

/**
 * The text and the expected type of a wrong-type argument reaching a built-in:
 * {@code >: The value NIL is not of type REAL}, the shape of a CL {@code type-error}
 * report. Every backend detects the failure at a FUNNEL that knows only what it was
 * checking for ({@link Kind}); the OPERATOR is attached one level up -- the interpreter's
 * built-in seam, the JVM's per-operator helper wrappers, the wasm runtime's operator
 * register -- and names the type that operator requires ({@link #expectedType}). One
 * table, so the four backends cannot disagree on a name or a type
 * ({@code .kb/error-handling.md}, "A non-number reaching arithmetic" and "A wrong-type
 * argument names its operator").
 *
 * <p>
 * A numeric operator has ONE type: its funnels coerce to an integer or a double whatever
 * the operator accepts, so the operator's type replaces the funnel's. Every other named
 * operator is FUNNEL-TYPED: each of its funnels checks exactly one argument's type
 * ({@code aref}'s index is an {@code INTEGER}), so the funnel's kind is the type --
 * except that a to-double funnel ({@link Kind#NUMBER}) there is a packed float array's
 * store, which takes any real.
 */
public final class OperandTypes {

	/** What a coercion funnel was converting to when the operand did not fit. */
	public enum Kind {

		/**
		 * An exact-integer coercion (the interpreter's {@code asLong}, JVM {@code _big},
		 * wasm {@code _int_val}).
		 */
		INTEGER,

		/**
		 * A to-double coercion (the interpreter's {@code asDouble}, JVM {@code _dbl},
		 * wasm {@code _as_f64}).
		 */
		NUMBER,

		/** A complex reaching an ordering or real-only operation. */
		REAL,

		/** A non-rational reaching {@code numerator}/{@code denominator}. */
		RATIONAL,

		/** A non-list reaching {@code car}/{@code cdr}. */
		LIST,

		/**
		 * A non-sequence reaching a sequence operator: the row type of {@code length},
		 * {@code reverse} and {@code nreverse}, and the kind a funnel-typed sequence
		 * operator's check lands with ({@link #sequenceOperators}).
		 */
		SEQUENCE,

		/**
		 * The type of an operator that takes a cons, never nil ({@code rplaca},
		 * {@code rplacd}): a funnel checking for it reports it unnamed, the operator's
		 * row names it.
		 */
		CONS,

		/**
		 * A non-string reaching {@code char}/{@code schar} or their {@code setf}, or an
		 * operator that takes a string ({@code write-string}, {@code intern} and their
		 * kin; {@code compiler.OperandArgumentChecks}).
		 */
		STRING,

		/**
		 * A non-character stored into a string ({@code (setf char)} and its kin) or
		 * reaching a character built-in ({@link OperandTypes#characterOperators}).
		 */
		CHARACTER,

		/**
		 * A non-array reaching an array accessor ({@code aref}, {@code (setf aref)},
		 * {@code row-major-aref}, {@code array-dimensions} and its kin).
		 */
		ARRAY,

		/**
		 * A non-hash-table reaching a hash-table accessor ({@code gethash},
		 * {@code (setf gethash)}, {@code remhash}, {@code maphash},
		 * {@code hash-table-count}, {@code clrhash}).
		 */
		HASH_TABLE,

		/**
		 * A non-float reaching {@code scale-float}'s float argument (a complex, an
		 * integer or a ratio is none): the type its lowering and the interpreter's
		 * built-in signal, the argument refused before the exponent
		 * ({@link OperandTypes#floatOperators}).
		 */
		FLOAT,

		/**
		 * A non-stream reaching a stream operator that takes no designator
		 * ({@code close}, {@code get-output-stream-string};
		 * {@link OperandTypes#streamOperators}).
		 */
		STREAM,

		/**
		 * A non-symbol reaching an operator that takes a symbol ({@code symbol-name},
		 * {@code symbol-value}, {@code set}, {@code boundp} and their kin;
		 * {@code compiler.OperandArgumentChecks}). Last, so every other kind keeps the
		 * type code a compiled backend numbers it by.
		 */
		SYMBOL;

		/**
		 * The type's symbol name, as a report and an {@code expected-type} spell it:
		 * {@code HASH-TABLE} for {@link #HASH_TABLE}, the constant's own name for the
		 * rest.
		 * @return the type name
		 */
		public String typeName() {
			return name().replace('_', '-');
		}

		/**
		 * The kind a type name designates, as a {@code %operand-type-error} form spells
		 * it.
		 * @param typeName the type's symbol name
		 * @return the kind
		 * @throws IllegalArgumentException when no kind has that name
		 */
		public static Kind named(String typeName) {
			return valueOf(typeName.replace('-', '_'));
		}

		/**
		 * {@link #named(String)}, answering null for a name no kind has.
		 * @param typeName the type's symbol name
		 * @return the kind, or null
		 */
		public static @Nullable Kind find(String typeName) {
			for (Kind kind : values()) {
				if (kind.typeName().equals(typeName)) {
					return kind;
				}
			}
			return null;
		}

	}

	/**
	 * The kind a {@code %operand-type-error} form's type name lands with, or null when
	 * the report spells the name itself: a name no kind has, and for {@code coerce},
	 * which names any type, every kind but the two its own checks land with -- a wasm
	 * module holds a kind's text for the operators whose rows land with it only, and a
	 * funnel-typed operator reports {@link Kind#NUMBER} as {@code REAL}.
	 * @param operator the operator the form names, or null for none
	 * @param typeName the type's symbol name
	 * @return the kind, or null
	 */
	public static @Nullable Kind landingKind(@Nullable String operator, String typeName) {
		Kind kind = Kind.find(typeName);
		boolean spelled = LispNames.COERCE.equals(operator) && kind != Kind.SEQUENCE && kind != Kind.CHARACTER;
		return spelled ? null : kind;
	}

	/** The report's text before the printed operand. */
	public static final String VALUE_PREFIX = "The value ";

	/** The report's text between the printed operand and the type name. */
	public static final String TYPE_INFIX = " is not of type ";

	/** What follows the operator name in a named report. */
	public static final String OPERATOR_SEPARATOR = ": ";

	/** The reported name of a store through an {@code aref} place. */
	public static final String SETF_AREF = "(SETF AREF)";

	/** The reported name of a store through a {@code char} place. */
	public static final String SETF_CHAR = "(SETF CHAR)";

	/** The reported name of a store through a {@code schar} place. */
	public static final String SETF_SCHAR = "(SETF SCHAR)";

	/** The reported name of a store through a {@code gethash} place. */
	public static final String SETF_GETHASH = "(SETF GETHASH)";

	/** The reported name of a store through a {@code fill-pointer} place. */
	public static final String SETF_FILL_POINTER = "(SETF FILL-POINTER)";

	/** The reported name of a store through a {@code row-major-aref} place. */
	public static final String SETF_ROW_MAJOR_AREF = "(SETF ROW-MAJOR-AREF)";

	/**
	 * The text of an out-of-range subscript's expected type before the dimension:
	 * {@code (INTEGER 0 (3))}, CL's {@code type-error} for an array index
	 * ({@link #indexType}).
	 */
	public static final String INDEX_TYPE_PREFIX = "(INTEGER 0 (";

	/** The text of an out-of-range subscript's expected type after the dimension. */
	public static final String INDEX_TYPE_SUFFIX = "))";

	/**
	 * The type the fill-pointer surface ({@code fill-pointer} and its {@code setf},
	 * {@code vector-push}, {@code vector-push-extend}, {@code vector-pop}) requires of an
	 * ARRAY it reads, as nested lists of symbol names: {@code (AND VECTOR (SATISFIES
	 * ARRAY-HAS-FILL-POINTER-P))}, the expected type SBCL's run-time check carries. A
	 * value that is no array at all reports {@code ARRAY} first, as every array accessor
	 * does ({@link #typeText} spells it).
	 */
	public static final List<Object> FILL_POINTER_VECTOR_TYPE = List.of("AND", "VECTOR",
			List.of("SATISFIES", "ARRAY-HAS-FILL-POINTER-P"));

	/**
	 * What {@code vector-pop} of a vector whose fill pointer is 0 signals: a
	 * {@code simple-error} (CLHS: "an error of type error"), not a {@code type-error} --
	 * the vector is of the type the operator requires. One text for every backend.
	 */
	public static final String VECTOR_POP_EMPTY = "VECTOR-POP: there is nothing left to pop";

	/**
	 * The symbol name of the type an access spelling one subscript requires of its array,
	 * {@link #rankType}.
	 */
	public static final String VECTOR_TYPE = "VECTOR";

	/** The symbol name that opens {@link #rankType}'s list form. */
	public static final String ARRAY_TYPE = "ARRAY";

	/** The wildcard of {@link #rankType}'s element type and each of its dimensions. */
	public static final String WILDCARD = "*";

	/**
	 * The type an array is not of when an {@code aref}, {@code (setf aref)},
	 * {@code #'aref} or {@code array-row-major-index} spells {@code subscripts}
	 * subscripts and its rank is another: the array of that rank -- {@code VECTOR} for
	 * one subscript, {@code (ARRAY * NIL)} for none, {@code (ARRAY * (* *))} for two --
	 * the expected type SBCL's check carries and spells. Nested lists like
	 * {@link #FILL_POINTER_VECTOR_TYPE}.
	 * @param subscripts the subscript count the access spells
	 * @return the type: a symbol name or a list
	 */
	public static Object rankType(int subscripts) {
		if (subscripts == 1) {
			return VECTOR_TYPE;
		}
		return List.of(ARRAY_TYPE, WILDCARD, java.util.Collections.nCopies(subscripts, WILDCARD));
	}

	/**
	 * The symbol name that opens a fill pointer's range type, {@link #fillPointerType}.
	 */
	public static final String INTEGER_TYPE = "INTEGER";

	/** An operator table entry naming a funnel-typed operator ({@link #operatorType}). */
	public static final String FUNNEL_TYPE = "";

	private static final Map<String, String> OPERATOR_TYPES = new HashMap<>();

	/** The operators, in a fixed order: a compiled backend numbers them by position. */
	private static final List<String> OPERATORS;

	/**
	 * Operators the shared expander rewrites in call position ({@code (1+ x)} is
	 * {@code (+ x 1)}, {@code (zerop x)} is {@code (= x 0)}, {@code (evenp x)} and
	 * {@code logtest} go through {@code logand}), reported under the operator they
	 * become, so a function value ({@code (mapcar #'1+ ...)}) reports what a call does --
	 * the compiled backends' function value IS that rewrite
	 * ({@code BuiltinFunctionWrappers}). {@code notany}/{@code notevery} are
	 * {@code (not (some ...))}/{@code (not (every ...))}, {@code copy-seq} is
	 * {@code (subseq x 0)}. {@code %set-fill-pointer} is a {@code fill-pointer} place's
	 * store, {@code %array-disp-target} {@code array-displacement}'s primary value,
	 * {@code %elt-cell} {@code elt}'s list arm and {@code %elt-index} the index of its
	 * other arms. {@code mask-field} and {@code deposit-field} of a literal byte
	 * specifier are a {@code logand}.
	 */
	private static final Map<String, String> REWRITTEN = Map.ofEntries(Map.entry("1+", "+"), Map.entry("1-", "-"),
			Map.entry("/=", "="), Map.entry("ZEROP", "="), Map.entry("PLUSP", ">"), Map.entry("MINUSP", "<"),
			Map.entry("EVENP", "LOGAND"), Map.entry("ODDP", "LOGAND"), Map.entry("LOGTEST", "LOGAND"),
			Map.entry("LOGEQV", "LOGXOR"), Map.entry("FIRST", "CAR"), Map.entry("REST", "CDR"),
			Map.entry("NTH", "NTHCDR"), Map.entry("SVREF", "AREF"), Map.entry("%ASET", SETF_AREF),
			Map.entry("%ROW-MAJOR-ASET", SETF_ROW_MAJOR_AREF), Map.entry("NOTANY", "SOME"),
			Map.entry("NOTEVERY", "EVERY"), Map.entry("COPY-SEQ", "SUBSEQ"), Map.entry("%PUTHASH", SETF_GETHASH),
			Map.entry("%SET-FILL-POINTER", SETF_FILL_POINTER), Map.entry("%ARRAY-DISP-TARGET", "ARRAY-DISPLACEMENT"),
			Map.entry("%ELT-CELL", "ELT"), Map.entry("%ELT-INDEX", "ELT"), Map.entry("%SYMBOL-NAME", "SYMBOL-NAME"),
			Map.entry("MASK-FIELD", "LOGAND"), Map.entry("DEPOSIT-FIELD", "LOGAND"));

	/**
	 * The funnel-typed operators ({@link #expectedType}): {@code (setf aref)} is the
	 * reported name of {@code %aset}, the operator a {@code setf} of an {@code aref} or
	 * {@code svref} place lowers to. {@code endp} is also {@code dolist}'s and
	 * {@code loop}'s {@code for-in}: the expansions check the list's end as it does.
	 * {@code last}, the {@code map*} family, {@code append}, {@code list-length}, the
	 * {@code member}/{@code assoc}/{@code rassoc} scans and {@code copy-list} check their
	 * list arguments. A string access checks its string ({@code STRING}) and its
	 * subscript ({@code INTEGER}), a string store its value ({@code CHARACTER});
	 * {@code (setf row-major-aref)} is {@code %row-major-aset}'s reported name.
	 */
	private static final List<String> FUNNEL_TYPED = List.of("CAR", "CDR", "NTHCDR", "ENDP", "AREF", SETF_AREF, "CHAR",
			"SCHAR", "LAST", "MAPCAR", "MAPC", "MAPCAN", "MAPLIST", "MAPL", "MAPCON", SETF_CHAR, SETF_SCHAR, "APPEND",
			"LIST-LENGTH", "MEMBER", "MEMBER-IF", "ASSOC", "ASSOC-IF", "RASSOC", "RASSOC-IF", "ROW-MAJOR-AREF",
			SETF_ROW_MAJOR_AREF, "COPY-LIST");

	/**
	 * The sequence operators, funnel-typed too: a lowering whose own type dispatch runs
	 * out of arms signals {@code SEQUENCE} under the operator it expands
	 * ({@code %operand-type-error}), the interpreter's shared conversion
	 * ({@code Environment.seqAsList}) the same kind for the seam to name, and a subscript
	 * or bound they check stays an {@code INTEGER}. Last in the table, so a module that
	 * spells none of them numbers every other operator as before.
	 */
	private static final List<String> SEQUENCE_OPERATORS = List.of("EVERY", "SOME", "SORT", "STABLE-SORT", "FIND",
			"FIND-IF", "FIND-IF-NOT", "POSITION", "POSITION-IF", "POSITION-IF-NOT", "COUNT", "COUNT-IF", "COUNT-IF-NOT",
			"REMOVE", "REMOVE-IF", "REMOVE-IF-NOT", "DELETE", "DELETE-IF", "DELETE-IF-NOT", "SUBSTITUTE",
			"SUBSTITUTE-IF", "SUBSTITUTE-IF-NOT", "NSUBSTITUTE", "NSUBSTITUTE-IF", "NSUBSTITUTE-IF-NOT",
			"REMOVE-DUPLICATES", "DELETE-DUPLICATES", "REDUCE", "SUBSEQ", "FILL", "REPLACE", "CONCATENATE", "COERCE",
			"MAP", "MAP-INTO", "MISMATCH", "SEARCH", LispNames.WRITE_SEQUENCE);

	/**
	 * The accessors of an array's shape and of a hash table, funnel-typed like
	 * {@code aref}: an operand that is no array lands {@code ARRAY}, one that is no hash
	 * table {@code HASH-TABLE}. {@code (setf gethash)} is {@code %puthash}'s reported
	 * name. Last in the table, after the sequence operators.
	 */
	private static final List<String> HASH_TABLE_OPERATORS = List.of("GETHASH", SETF_GETHASH, "REMHASH", "CLRHASH",
			"MAPHASH", "HASH-TABLE-COUNT", "HASH-TABLE-SIZE", "HASH-TABLE-TEST", "HASH-TABLE-REHASH-SIZE",
			"HASH-TABLE-REHASH-THRESHOLD");

	/**
	 * {@code scale-float}, funnel-typed: its float argument lands {@code FLOAT}, its
	 * exponent {@code INTEGER}. After {@link #ELT}.
	 */
	private static final List<String> FLOAT_OPERATORS = List.of("SCALE-FLOAT");

	/**
	 * The stream operators that take a stream rather than a designator, funnel-typed:
	 * {@code close} and {@code get-output-stream-string} land {@code STREAM}. After
	 * {@link #FLOAT_OPERATORS}.
	 */
	private static final List<String> STREAM_OPERATORS = List.of("CLOSE", "GET-OUTPUT-STREAM-STRING");

	/**
	 * {@code make-string-input-stream}, funnel-typed: its string lands {@code STRING};
	 * its bounds are {@code subseq}'s. After {@link #STREAM_OPERATORS}.
	 */
	public static final String MAKE_STRING_INPUT_STREAM = "MAKE-STRING-INPUT-STREAM";

	/**
	 * {@code make-array}, funnel-typed: a dimension outside
	 * {@code (INTEGER 0 (array-dimension-limit))}, or a product of dimensions past
	 * {@code array-total-size-limit}, lands as an out-of-range subscript does
	 * ({@link #indexType} of the limit), a dotted dimension list's tail {@code LIST}.
	 * After {@link #MAKE_STRING_INPUT_STREAM}.
	 */
	public static final String MAKE_ARRAY = "MAKE-ARRAY";

	/**
	 * {@code make-list}, funnel-typed: a length outside
	 * {@code (INTEGER 0 (array-dimension-limit))} lands as a {@link #MAKE_ARRAY}
	 * dimension does. After {@link #MAKE_ARRAY}.
	 */
	public static final String MAKE_LIST = "MAKE-LIST";

	/**
	 * The verbs of rontolisp's asynchronous stream, funnel-typed:
	 * {@code rontolisp:stream-read}, {@code stream-write} and {@code stream-close} of a
	 * value that is no such stream land {@link #ASYNC_STREAM_TYPE}. A program spells them
	 * package-qualified ({@link #spelling}). After {@link #MAKE_LIST}.
	 */
	private static final List<String> ASYNC_STREAM_OPERATORS = List.of(LispNames.STREAM_READ, LispNames.STREAM_WRITE,
			LispNames.STREAM_CLOSE);

	/**
	 * The type an asynchronous stream verb requires of its stream, as nested lists of
	 * symbol names like {@link #FILL_POINTER_VECTOR_TYPE}:
	 * {@code (SATISFIES RONTOLISP:STREAMP)}. No type name designates rontolisp's stream
	 * -- {@code type-of} answers {@code T} and it is no CL {@code stream} -- so the type
	 * is its predicate's.
	 */
	public static final List<Object> ASYNC_STREAM_TYPE = List.of("SATISFIES",
			LispNames.RONTOLISP_PKG + ":" + LispNames.ASYNC_STREAMP);

	/**
	 * The future combinators, funnel-typed: {@code rontolisp:then}, {@code then*},
	 * {@code catch} and {@code finally} of a first argument that is no future land
	 * {@link #ASYNC_FUTURE_TYPE}. A program spells them package-qualified
	 * ({@link #spelling}), so a bare {@code catch} -- CL's special form -- never names
	 * the row. Last in the table, after {@link #ASYNC_STREAM_OPERATORS}.
	 */
	private static final List<String> ASYNC_FUTURE_OPERATORS = List.of(LispNames.THEN, LispNames.THEN_STAR,
			LispNames.CATCH, LispNames.FINALLY);

	/**
	 * The type a future combinator requires of its first argument, spelled like
	 * {@link #ASYNC_STREAM_TYPE}: {@code (SATISFIES RONTOLISP:FUTUREP)}. No type name
	 * designates a future.
	 */
	public static final List<Object> ASYNC_FUTURE_TYPE = List.of("SATISFIES",
			LispNames.RONTOLISP_PKG + ":" + LispNames.FUTUREP);

	/**
	 * The type {@code rontolisp:join-thread}, {@code thread-alive-p} and
	 * {@code destroy-thread} require of their handle, spelled like
	 * {@link #ASYNC_STREAM_TYPE}: {@code (SATISFIES RONTOLISP:THREADP)}. These operators
	 * are no table rows: no wasm backend can hold a thread, so only the interpreter and
	 * the JVM report under them, naming the operator directly.
	 */
	public static final List<Object> THREAD_TYPE = List.of("SATISFIES",
			LispNames.RONTOLISP_PKG + ":" + LispNames.THREADP);

	/**
	 * The type the {@code rontolisp:} socket constructors require of a port,
	 * {@code (INTEGER 0 65535)}: an integer outside it is as wrong as a string. Reported,
	 * like {@link #THREAD_TYPE}, under an operator that is no table row.
	 */
	public static final List<Object> PORT_TYPE = List.of(Kind.INTEGER.name(), 0L, 65535L);

	/**
	 * The type {@code rontolisp:tcp-set-timeout} requires of its milliseconds,
	 * {@code (OR NULL (INTEGER 0))}: nil clears the deadline.
	 */
	public static final List<Object> TIMEOUT_TYPE = List.of("OR", "NULL", List.of(Kind.INTEGER.name(), 0L));

	/**
	 * The type {@code vector-push-extend}'s extension is not of when it is neither nil
	 * (none given, as when omitted) nor a positive integer: {@code (OR NULL (INTEGER
	 * 1))}, the portable part of SBCL 2.2.9's check (whose upper bound is its
	 * array-dimension-limit less one). Checked with room or full, after the vector and
	 * before the element.
	 */
	public static final List<Object> EXTENSION_TYPE = List.of("OR", "NULL", List.of(INTEGER_TYPE, 1L));

	/**
	 * {@code char-code-limit}: one past the greatest code point, the bound
	 * {@link #CODE_POINT_TYPE} names.
	 */
	public static final long CHAR_CODE_LIMIT = 0x110000;

	/**
	 * The type {@code code-char} requires of its code, {@code (MOD 1114112)}: a
	 * non-integer is as wrong as an integer outside {@code [0, char-code-limit)} (SBCL's
	 * expected type).
	 */
	public static final List<Object> CODE_POINT_TYPE = List.of("MOD", CHAR_CODE_LIMIT);

	/**
	 * The type a function name is of, {@code (OR SYMBOL (CONS (EQL SETF) (CONS SYMBOL
	 * NULL)))}: a symbol or a {@code (setf symbol)} list (CLHS glossary, "function
	 * name"). What {@code fboundp}, {@code fmakunbound} and {@code fdefinition} require
	 * of their argument.
	 */
	public static final List<Object> FUNCTION_NAME_TYPE = List.of("OR", Kind.SYMBOL.name(),
			List.of("CONS", List.of("EQL", LispNames.SETF), List.of("CONS", Kind.SYMBOL.name(), "NULL")));

	/**
	 * The operators whose argument is checked against a compound type
	 * ({@code compiler.OperandArgumentChecks}): {@code code-char}'s
	 * {@link #CODE_POINT_TYPE} and the function-name operators'
	 * {@link #FUNCTION_NAME_TYPE}, funnel-typed. Last in the table.
	 */
	private static final List<String> COMPOUND_CHECKED_OPERATORS = List.of(LispNames.CODE_CHAR, LispNames.FBOUNDP,
			LispNames.FMAKUNBOUND, LispNames.FDEFINITION);

	/**
	 * The set operations, funnel-typed: a list argument that is no list lands
	 * {@code LIST} under the operator, a dotted tail the outer walk meets too (the inner
	 * membership scan's is {@code member}'s). Last in the table, after
	 * {@link #COMPOUND_CHECKED_OPERATORS}.
	 */
	private static final List<String> SET_OPERATORS = List.of("UNION", "INTERSECTION", "SET-DIFFERENCE", "SUBSETP",
			"ADJOIN", "PUSHNEW", "SET-EXCLUSIVE-OR", "NUNION", "NINTERSECTION", "NSET-DIFFERENCE", "NSET-EXCLUSIVE-OR");

	/**
	 * What a string designator position requires: {@code (OR STRING SYMBOL CHARACTER)},
	 * SBCL's expected type.
	 */
	public static final List<Object> STRING_DESIGNATOR_TYPE = List.of("OR", Kind.STRING.name(), Kind.SYMBOL.name(),
			Kind.CHARACTER.name());

	/**
	 * The operators a check SITE reports by name, never a funnel inside their forms: they
	 * are no named operators ({@link #reportedOperator} answers null), so no helper call
	 * their compiled forms make is attributed to them. {@code progv}'s list checks,
	 * {@code file-length}'s stream check, {@code make-synonym-stream}'s symbol check and
	 * the operators taking a string designator, whose coercion names them
	 * ({@link #STRING_DESIGNATOR_TYPE}).
	 */
	private static final List<String> SITE_OPERATORS = List.of(LispNames.PROGV, LispNames.FILE_LENGTH, LispNames.STRING,
			LispNames.STRING_UPCASE, LispNames.STRING_DOWNCASE, LispNames.STRING_CAPITALIZE, LispNames.STRING_EQ,
			LispNames.STRING_NE, LispNames.STRING_LT, LispNames.STRING_GT, LispNames.STRING_LE, LispNames.STRING_GE,
			LispNames.STRING_EQUAL, LispNames.STRING_NOT_EQUAL, LispNames.STRING_LESSP, LispNames.STRING_GREATERP,
			LispNames.STRING_NOT_GREATERP, LispNames.STRING_NOT_LESSP, LispNames.STRING_TRIM,
			LispNames.STRING_LEFT_TRIM, LispNames.STRING_RIGHT_TRIM, LispNames.MAKE_SYNONYM_STREAM);

	/**
	 * The character comparisons, fixed-typed {@code CHARACTER}: every argument is
	 * checked, the single one of a one-argument call included. Last in the table, after
	 * the hash-table accessors.
	 */
	private static final List<String> CHARACTER_OPERATORS = List.of("CHAR=", "CHAR/=", "CHAR<", "CHAR>", "CHAR<=",
			"CHAR>=", "CHAR-EQUAL", "CHAR-NOT-EQUAL", "CHAR-LESSP", "CHAR-GREATERP", "CHAR-NOT-GREATERP",
			"CHAR-NOT-LESSP");

	/**
	 * The accessors of a vector's fill pointer, adjustability, displacement and element
	 * type, funnel-typed like {@code aref}: an operand that is no array lands
	 * {@code ARRAY}. {@code (setf fill-pointer)} is {@code %set-fill-pointer}'s reported
	 * name, {@code array-displacement} {@code %array-disp-target}'s. After the character
	 * comparisons.
	 */
	private static final List<String> ARRAY_SHAPE_OPERATORS = List.of("FILL-POINTER", SETF_FILL_POINTER, "VECTOR-PUSH",
			"VECTOR-PUSH-EXTEND", "VECTOR-POP", "ARRAY-ELEMENT-TYPE", "ADJUSTABLE-ARRAY-P", "ARRAY-HAS-FILL-POINTER-P",
			"ARRAY-DISPLACEMENT", "ADJUST-ARRAY");

	/**
	 * The other character built-ins, fixed-typed {@code CHARACTER} like the comparisons:
	 * {@code char-code}, {@code char-int}, the case folds and the character predicates.
	 * Last in the table, after the array-shape accessors.
	 */
	private static final List<String> CHARACTER_BUILTINS = List.of("CHAR-CODE", "CHAR-INT", "CHAR-UPCASE",
			"CHAR-DOWNCASE", "ALPHA-CHAR-P", "UPPER-CASE-P", "LOWER-CASE-P", "BOTH-CASE-P", "ALPHANUMERICP",
			"CHAR-NAME", "GRAPHIC-CHAR-P", "STANDARD-CHAR-P");

	/**
	 * {@code digit-char-p}, funnel-typed: its character lands {@code CHARACTER}, its
	 * radix {@code INTEGER}. After {@link #CHARACTER_BUILTINS}.
	 */
	private static final String DIGIT_CHAR_P = "DIGIT-CHAR-P";

	/**
	 * {@code elt} ({@code %elt-cell} and {@code %elt-index}, reported as {@code ELT}),
	 * funnel-typed: its index lands {@code INTEGER} -- {@code (INTEGER 0 (length))} when
	 * it is outside the sequence -- and a non-list met on a list's walk {@code LIST}.
	 * Last in the table.
	 */
	private static final String ELT = "ELT";

	/** The operators whose sites can land {@code CHARACTER}. */
	private static final List<String> CHARACTER_OPERATORS_ALL = java.util.stream.Stream
		.of(CHARACTER_OPERATORS.stream(), CHARACTER_BUILTINS.stream(), java.util.stream.Stream.of(DIGIT_CHAR_P))
		.flatMap(s -> s)
		.toList();

	/** The operators whose sites can land {@code ARRAY}. */
	private static final List<String> ARRAY_OPERATORS = java.util.stream.Stream
		.concat(java.util.stream.Stream.of("AREF", SETF_AREF, "ROW-MAJOR-AREF", SETF_ROW_MAJOR_AREF,
				"ARRAY-DIMENSIONS"), ARRAY_SHAPE_OPERATORS.stream())
		.toList();

	static {
		String[] numberOps = { "+", "-", "*", "/", "=", "ABS", "SIGNUM", "SQRT", "EXP", "LOG", "EXPT", "SIN", "COS",
				"TAN", "ASIN", "ACOS", "ATAN", "SINH", "COSH", "TANH", "ASINH", "ACOSH", "ATANH", "CONJUGATE", "PHASE",
				"REALPART", "IMAGPART" };
		String[] realOps = { "<", ">", "<=", ">=", "MIN", "MAX", "FLOOR", "CEILING", "TRUNCATE", "ROUND", "FFLOOR",
				"FCEILING", "FTRUNCATE", "FROUND", "MOD", "REM", "FLOAT", "RATIONAL", "RATIONALIZE", "CIS", "RANDOM",
				"COMPLEX" };
		String[] rationalOps = { "NUMERATOR", "DENOMINATOR" };
		// A list consumer whose one check is its own type: length and the reversals take
		// any sequence, rplaca/rplacd a cons (nil is no cons).
		String[][] fixedOps = { { "LENGTH", Kind.SEQUENCE.name() }, { "RPLACA", Kind.CONS.name() },
				{ "RPLACD", Kind.CONS.name() }, { "REVERSE", Kind.SEQUENCE.name() },
				{ "NREVERSE", Kind.SEQUENCE.name() } };
		String[] integerOps = { "LOGAND", "LOGIOR", "LOGXOR", "LOGEQV", "LOGNAND", "LOGNOR", "LOGANDC1", "LOGANDC2",
				"LOGORC1", "LOGORC2", "LOGNOT", "LOGCOUNT", "LOGBITP", "LOGTEST", "ASH", "INTEGER-LENGTH", "GCD", "LCM",
				"ISQRT" };
		List<String> order = new java.util.ArrayList<>();
		for (String op : numberOps) {
			OPERATOR_TYPES.put(op, Kind.NUMBER.name());
			order.add(op);
		}
		for (String op : realOps) {
			OPERATOR_TYPES.put(op, Kind.REAL.name());
			order.add(op);
		}
		for (String op : integerOps) {
			// logbitp's negative index is an UNSIGNED-BYTE report, so its type is the
			// funnel's.
			OPERATOR_TYPES.put(op, "LOGBITP".equals(op) ? FUNNEL_TYPE : Kind.INTEGER.name());
			order.add(op);
		}
		for (String op : rationalOps) {
			OPERATOR_TYPES.put(op, Kind.RATIONAL.name());
			order.add(op);
		}
		for (String op : FUNNEL_TYPED) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String[] op : fixedOps) {
			OPERATOR_TYPES.put(op[0], op[1]);
			order.add(op[0]);
		}
		for (String op : SEQUENCE_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : java.util.stream.Stream
			.concat(java.util.stream.Stream.of("ARRAY-DIMENSIONS"), HASH_TABLE_OPERATORS.stream())
			.toList()) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : CHARACTER_OPERATORS) {
			OPERATOR_TYPES.put(op, Kind.CHARACTER.name());
			order.add(op);
		}
		for (String op : ARRAY_SHAPE_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : CHARACTER_BUILTINS) {
			OPERATOR_TYPES.put(op, Kind.CHARACTER.name());
			order.add(op);
		}
		OPERATOR_TYPES.put(DIGIT_CHAR_P, FUNNEL_TYPE);
		order.add(DIGIT_CHAR_P);
		OPERATOR_TYPES.put(ELT, FUNNEL_TYPE);
		order.add(ELT);
		for (String op : FLOAT_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : STREAM_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		OPERATOR_TYPES.put(MAKE_STRING_INPUT_STREAM, FUNNEL_TYPE);
		order.add(MAKE_STRING_INPUT_STREAM);
		OPERATOR_TYPES.put(MAKE_ARRAY, FUNNEL_TYPE);
		order.add(MAKE_ARRAY);
		OPERATOR_TYPES.put(MAKE_LIST, FUNNEL_TYPE);
		order.add(MAKE_LIST);
		for (String op : ASYNC_STREAM_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : ASYNC_FUTURE_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : COMPOUND_CHECKED_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		for (String op : SET_OPERATORS) {
			OPERATOR_TYPES.put(op, FUNNEL_TYPE);
			order.add(op);
		}
		OPERATORS = List.copyOf(order);
	}

	private OperandTypes() {
	}

	/**
	 * A compound type as the Lisp value it spells: a name a symbol, a number an integer,
	 * a list a list.
	 * @param type the type, as {@link #STRING_DESIGNATOR_TYPE} spells one
	 * @return the value
	 */
	public static am.ik.rontolisp.LispVal typeForm(Object type) {
		if (type instanceof List<?> elements) {
			am.ik.rontolisp.LispVal tail = am.ik.rontolisp.LispNil.INSTANCE;
			for (int i = elements.size() - 1; i >= 0; i--) {
				tail = new am.ik.rontolisp.LispCons(typeForm(java.util.Objects.requireNonNull(elements.get(i))), tail);
			}
			return tail;
		}
		return type instanceof Long n ? new am.ik.rontolisp.LispInteger(n)
				: new am.ik.rontolisp.LispSymbol((String) type);
	}

	/**
	 * The operators a check site reports by name without being named operators
	 * ({@link #SITE_OPERATORS}).
	 * @return the operators' symbol names
	 */
	public static List<String> siteOperators() {
		return SITE_OPERATORS;
	}

	/**
	 * The kind a site operator's check lands besides its compound types, for a backend
	 * that selects a landing's text by the kinds its rows can name: {@code progv}'s and
	 * {@code make-synonym-stream}'s {@code SYMBOL}, a trim's bag {@code SEQUENCE}, null
	 * for none.
	 * @param operator one of {@link #siteOperators}
	 * @return the kind, or null
	 */
	public static @Nullable Kind siteKind(String operator) {
		return switch (operator) {
			case LispNames.PROGV, LispNames.MAKE_SYNONYM_STREAM -> Kind.SYMBOL;
			case LispNames.STRING_TRIM, LispNames.STRING_LEFT_TRIM, LispNames.STRING_RIGHT_TRIM -> Kind.SEQUENCE;
			default -> null;
		};
	}

	/**
	 * The name a check site's report gives the operator it names: its
	 * {@link #reportedOperator}, else the operator itself when it is one of
	 * {@link #siteOperators}, else null (an unnamed report).
	 * @param operator the operator's symbol name, or null
	 * @return the reported name, or null
	 */
	public static @Nullable String siteReportedOperator(@Nullable String operator) {
		if (operator == null) {
			return null;
		}
		String reported = reportedOperator(operator);
		return reported != null || !SITE_OPERATORS.contains(operator) ? reported : operator;
	}

	/**
	 * The name a wrong-type operand's report gives this operator: itself, the operator a
	 * call-position rewrite turns it into, or null when it is not a named operator.
	 * @param operator the operator's symbol name, or null
	 * @return the reported name, or null
	 */
	public static @Nullable String reportedOperator(@Nullable String operator) {
		if (operator == null) {
			return null;
		}
		String rewritten = REWRITTEN.get(operator);
		if (rewritten != null) {
			return rewritten;
		}
		return OPERATOR_TYPES.containsKey(operator) ? operator : null;
	}

	/**
	 * The call-position rewrites {@link #reportedOperator} reports under the operator
	 * they become, from rewritten name to reported name.
	 * @return the rewrites
	 */
	public static Map<String, String> rewritten() {
		return REWRITTEN;
	}

	/**
	 * The type a named operator accepts.
	 * @param operator the operator's symbol name
	 * @return {@code NUMBER}, {@code REAL}, {@code INTEGER}, {@code RATIONAL},
	 * {@code SEQUENCE}, {@code CONS} or {@code CHARACTER}, {@link #FUNNEL_TYPE} for a
	 * funnel-typed operator, or null for an operator that is not named
	 */
	public static @Nullable String operatorType(String operator) {
		return OPERATOR_TYPES.get(operator);
	}

	/**
	 * The named operators in their fixed order: position {@code i} is operator id
	 * {@code i + 1} on a backend that numbers them (id 0 meaning "no operator").
	 * @return the operator names
	 */
	public static List<String> operators() {
		return OPERATORS;
	}

	/**
	 * The funnel-typed sequence operators, whose checks land {@link Kind#SEQUENCE}: a
	 * backend that selects a report's type among the kinds its module can reach adds it
	 * when one of these is named.
	 * @return the operator names
	 */
	public static List<String> sequenceOperators() {
		return SEQUENCE_OPERATORS;
	}

	/**
	 * The operators whose checks land {@link Kind#ARRAY}, as {@link #sequenceOperators()}
	 * is for {@code SEQUENCE}.
	 * @return the operator names
	 */
	public static List<String> arrayOperators() {
		return ARRAY_OPERATORS;
	}

	/**
	 * The operators whose checks land {@link Kind#HASH_TABLE}, as
	 * {@link #sequenceOperators()} is for {@code SEQUENCE}.
	 * @return the operator names
	 */
	public static List<String> hashTableOperators() {
		return HASH_TABLE_OPERATORS;
	}

	/**
	 * The operators whose checks land {@link Kind#CHARACTER}: the comparisons, the other
	 * character built-ins and {@code digit-char-p}, as {@link #sequenceOperators()} is
	 * for {@code SEQUENCE}.
	 * @return the operator names
	 */
	public static List<String> characterOperators() {
		return CHARACTER_OPERATORS_ALL;
	}

	/**
	 * The operators whose checks land {@link Kind#FLOAT}, as {@link #sequenceOperators()}
	 * is for {@code SEQUENCE}.
	 * @return the operator names
	 */
	public static List<String> floatOperators() {
		return FLOAT_OPERATORS;
	}

	/**
	 * The operators whose checks land {@link Kind#STREAM}, as
	 * {@link #sequenceOperators()} is for {@code SEQUENCE}.
	 * @return the operator names
	 */
	public static List<String> streamOperators() {
		return STREAM_OPERATORS;
	}

	/**
	 * The name a program spells a named operator by: a CL operator's own, the
	 * package-qualified one for a verb of rontolisp's asynchronous stream
	 * ({@code RONTOLISP:STREAM-READ} for {@code STREAM-READ}) or a future combinator
	 * ({@code RONTOLISP:CATCH} for {@code CATCH}), which report under their bare names.
	 * @param operator the operator's reported name
	 * @return the symbol name a program spells it by
	 */
	public static String spelling(String operator) {
		return ASYNC_STREAM_OPERATORS.contains(operator) || ASYNC_FUTURE_OPERATORS.contains(operator)
				? LispNames.RONTOLISP_PKG + ":" + operator : operator;
	}

	/**
	 * The type a report names: the one the operator accepts, narrowed to {@code REAL}
	 * when a {@code NUMBER} operator met a complex where only a real will do (the
	 * two-argument {@code atan}); for a funnel-typed operator the funnel's kind, a
	 * to-double funnel's read as {@code REAL}; the funnel's own kind when no operator is
	 * known.
	 * @param operator the operator, or null
	 * @param kind what the funnel was checking for
	 * @return the type name
	 */
	public static String expectedType(@Nullable String operator, Kind kind) {
		String type = operator == null ? null : OPERATOR_TYPES.get(operator);
		if (type == null) {
			return kind.typeName();
		}
		if (FUNNEL_TYPE.equals(type)) {
			return (kind == Kind.NUMBER ? Kind.REAL : kind).typeName();
		}
		if (kind == Kind.REAL && Kind.NUMBER.name().equals(type)) {
			return Kind.REAL.name();
		}
		return type;
	}

	/**
	 * The type an array subscript outside its dimension is not of: {@code (INTEGER 0
	 * (dim))}, every integer in {@code [0, dim)} -- the expected type SBCL's
	 * {@code invalid-array-index-error} carries. The report names the operator's own type
	 * for no other failure: an out-of-range subscript is funnel-typed like a non-integer
	 * one, and its datum is the subscript.
	 * @param dimension the dimension the subscript indexes (the total size for a
	 * row-major access)
	 * @return the type's printed text
	 */
	public static String indexType(long dimension) {
		return INDEX_TYPE_PREFIX + dimension + INDEX_TYPE_SUFFIX;
	}

	/**
	 * The type a fill pointer stored into a vector of {@code dimension} elements is not
	 * of when it falls outside the vector: {@code (INTEGER 0 dimension)} -- the range is
	 * inclusive, a fill pointer may equal the dimension. Nested lists like
	 * {@link #FILL_POINTER_VECTOR_TYPE}, the bounds as {@code Long}s.
	 * @param dimension the vector's dimension
	 * @return the type
	 */
	public static List<Object> fillPointerType(long dimension) {
		return integerRange(0, dimension);
	}

	/** The least radix {@code digit-char-p} and {@code parse-integer} take. */
	public static final int RADIX_MIN = 2;

	/** The greatest radix {@code digit-char-p} and {@code parse-integer} take. */
	public static final int RADIX_MAX = 36;

	/**
	 * The type a radix is not of when it is no integer in {@code [2, 36]}:
	 * {@code (INTEGER 2 36)}, the expected type SBCL's check carries -- a non-integer
	 * radix included.
	 */
	public static final List<Object> RADIX_TYPE = integerRange(RADIX_MIN, RADIX_MAX);

	/**
	 * The inclusive integer range {@code (INTEGER low high)}, nested lists like
	 * {@link #FILL_POINTER_VECTOR_TYPE}.
	 * @param low the least member
	 * @param high the greatest member
	 * @return the type
	 */
	public static List<Object> integerRange(long low, long high) {
		return List.of(INTEGER_TYPE, low, high);
	}

	/**
	 * Whether {@code subseq}'s refused bound is its START: a type error names the first
	 * bounding index outside its range (CLHS 17.1.1) -- {@code start} outside
	 * {@code [0, length]}, else {@code end} outside {@code [start, length]} -- so the
	 * datum is that bound and the expected type {@code (INTEGER low length)}, {@code low}
	 * being 0 for the start and the start for the end. Every backend decides it this way.
	 * @param start the start
	 * @param length the sequence's length
	 * @return whether the start is the refused bound
	 */
	public static boolean subseqStartRefused(long start, long length) {
		return start < 0 || start > length;
	}

	/**
	 * A compound type's printed text: a string is a symbol's name, a number itself, a
	 * list its elements in parentheses -- {@code (INTEGER 0 3)}.
	 * @param type a type as {@link #FILL_POINTER_VECTOR_TYPE} spells one
	 * @return the text
	 */
	public static String typeText(Object type) {
		if (type instanceof List<?> list) {
			StringBuilder text = new StringBuilder("(");
			for (int i = 0; i < list.size(); i++) {
				text.append(i == 0 ? "" : " ").append(typeText(list.get(i)));
			}
			return text.append(')').toString();
		}
		return String.valueOf(type);
	}

	/**
	 * The report text.
	 * @param operator the operator, or null for an unnamed report
	 * @param printedDatum the operand as {@code prin1} prints it
	 * @param expectedType the type name
	 * @return {@code OP: The value X is not of type T}, or without the {@code OP: }
	 */
	public static String message(@Nullable String operator, String printedDatum, String expectedType) {
		String body = VALUE_PREFIX + printedDatum + TYPE_INFIX + expectedType;
		return operator == null ? body : operator + OPERATOR_SEPARATOR + body;
	}

}
