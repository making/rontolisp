package am.ik.rontolisp.compiler;

import java.util.List;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispFloatArray;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;

/**
 * The one home of the {@code concatenate} contract: the result-type designator normalizer
 * both the interpreter and the compilers resolve through ({@link #resultFamily}), and the
 * compile-path lowering of {@code (concatenate 'type
 * args...)} into existing primitives ({@link #expand}).
 *
 * <p>
 * Three result families are supported -- {@code list}, {@code vector} and {@code string},
 * each with its "simple" / compound spellings. Every family accepts any sequence
 * arguments, mixed freely: the list and vector families walk elements, and the string
 * family sends each argument that is not a literal string through {@code %seq-string}
 * (one call, never an inlined loop) before the binary {@code %string-concat} fold.
 *
 * <p>
 * The vector family carries its ELEMENT TYPE as well, as one of the closed
 * {@link ArrayElementTypes} codes, and one lowering per PACKED FAMILY builds the
 * representation that code names: an {@code (unsigned-byte 8|16|32)} element type
 * ({@code '(vector (unsigned-byte 8))}, {@code '(simple-array (unsigned-byte 8) (*))})
 * selects the packed integer-vector representation
 * ({@code .kb/packed-integer-vectors.md}) through {@code %seq-int-vector}, and a
 * {@code single-float} / {@code double-float} / {@code bfloat16} one the packed float
 * array ({@code .kb/vec.md}) through {@code %seq-float-vector}; every other element type
 * is the general vector. ANSI requires the result to be of the requested type, and real
 * code checks: {@code md5:md5sum-sequence}'s {@code etypecase} has a
 * {@code (simple-array (unsigned-byte 8) (*))} arm and no general-vector one, so
 * cl-postgres' md5 authentication depends on it.
 *
 * <p>
 * A result type not written as a literal quoted designator is resolved when the call
 * runs: the compilers call the {@code #'concatenate} wrapper, which dispatches over the
 * value, and the interpreter's builtin reads it as it reads any.
 *
 * <p>
 * <b>{@code coerce} shares the packed arms.</b> A result-type designator means the same
 * thing whichever operator reads it, so {@link #resolvedCoerce} lowers
 * {@code (coerce seq '(vector (unsigned-byte 8)))} and
 * {@code (coerce seq '(vector single-float))} through the very same helpers and the very
 * same gates ({@link #needsSeqIntVector} / {@link #needsSeqFloatVector}). That retires
 * the divergence this file used to record as a re-evaluation trigger ("coerce still DROPS
 * the element type"): {@code expandCoerce} collapses a compound spec to its head, so the
 * packed spelling built a GENERAL vector -- which is how every literal lookup table a
 * library spells as {@code (coerce '(...) '(vector (unsigned-byte 32)))} lost its element
 * type.
 *
 * <p>
 * It retired it for the integer widths ONLY until 2026-09-06: the float widths were never
 * added, so {@code (coerce '(1.0) '(vector single-float))} answered a general vector and
 * {@code (coerce #f(1.0) '(array bfloat16))} answered its ARGUMENT -- a silent wrong
 * answer in both directions, at every float width, through both operators. That is why
 * the element type travels as a CODE from the closed space rather than as a second width
 * field beside the integer one: a hand-rolled list of the packed families is exactly what
 * went one family short.
 *
 * <p>
 * The CHARACTER code joined the packed arms the same day, through {@link #needsSeqString}
 * and the {@code %seq-string} helper the string family already builds elements into: a
 * {@code (vector character)} result answers a mutable {@code LispString} -- the same
 * value {@code make-array}'s {@code :element-type 'character} builds -- rather than a
 * general vector that merely holds characters, so {@code array-element-type},
 * {@code stringp} and the printer agree with every other door onto the same
 * representation.
 */
public final class ConcatenateForms {

	/**
	 * The sequence result-type families {@code concatenate} can build. Every supported
	 * result-type designator normalizes to one of these.
	 */
	public enum ResultFamily {

		/** A character string -- the {@code string} family. */
		STRING,

		/** A cons list -- the {@code list} / {@code cons} family. */
		LIST,

		/**
		 * A general (element-type-free) vector -- the {@code vector} / {@code array}
		 * family.
		 */
		VECTOR

	}

	/**
	 * A normalized result-type designator: its {@link ResultFamily} plus, for the vector
	 * family, the UPGRADED element type the designator asks for, as one of the
	 * {@link ArrayElementTypes} codes.
	 *
	 * <p>
	 * The code and not a width: the packed representations are a closed code space
	 * already ({@code make-array} picks one from exactly it), and a second field shaped
	 * like the integer widths would be the next transcription of that space -- the defect
	 * removed from four other sites on 2026-09-05 ({@code .kb/bfloat16.md}). Which
	 * representation a code names is asked of the representations themselves
	 * ({@link #packedIntWidth(int)}, {@link #isPackedFloat(int)}), never of a list here.
	 *
	 * @param family the sequence family the result belongs to
	 * @param elementType the {@link ArrayElementTypes} code the designator's element type
	 * upgrades to, {@link ArrayElementTypes#T} for a general (element-type-free) result
	 * @param length the length the designator spells, or -1
	 */
	public record ResultSpec(ResultFamily family, int elementType, int length) {

		/**
		 * The packed unsigned-integer element width this result asks for, or 0.
		 * @return 8, 16, 32, or 0
		 */
		public int intWidth() {
			return packedIntWidth(this.elementType);
		}

		/**
		 * Whether this result asks for a packed FLOAT array.
		 * @return true when the element type names one of the packed float widths
		 */
		public boolean packedFloat() {
			return isPackedFloat(this.elementType);
		}

	}

	/**
	 * The packed unsigned-integer element width an {@link ArrayElementTypes} code names,
	 * or 0 when the code names no packed integer vector. ASKED of the representation --
	 * {@code LispNames.unsignedByteWidth} over the specifier the code answers -- so the
	 * code space and the widths cannot drift apart.
	 * @param elementTypeCode one of the {@link ArrayElementTypes} codes
	 * @return 8, 16, 32, or 0
	 */
	public static int packedIntWidth(int elementTypeCode) {
		return LispNames.unsignedByteWidth(ArrayElementTypes.valueOf(elementTypeCode));
	}

	/**
	 * Whether an {@link ArrayElementTypes} code names a packed FLOAT width. ASKED of the
	 * representation -- {@link LispFloatArray#prototypeFor} over the specifier the code
	 * answers, i.e. of the sealed umbrella's own permits -- so a fourth width is
	 * reachable here the moment it is reachable from {@code make-array}, with nothing to
	 * add.
	 * @param elementTypeCode one of the {@link ArrayElementTypes} codes
	 * @return true when the code names one of the packed float widths
	 */
	public static boolean isPackedFloat(int elementTypeCode) {
		return LispFloatArray.prototypeFor(ArrayElementTypes.valueOf(elementTypeCode)) != null;
	}

	private ConcatenateForms() {
	}

	/**
	 * Normalizes a result-type designator -- the evaluated designator, i.e. with any
	 * {@code quote} already stripped -- to its sequence family: a symbol ({@code string},
	 * {@code simple-string}, {@code base-string}, {@code simple-base-string},
	 * {@code list}, {@code cons}, {@code vector}, {@code simple-vector}, {@code array},
	 * {@code simple-array}) or a compound spec whose head is one of them
	 * ({@code (vector (unsigned-byte 8))}, {@code (simple-array character (*))},
	 * {@code (string 5)}, ...). A package-qualified spelling normalizes through its
	 * member name.
	 * @param designator the result-type designator
	 * @return the family, or {@code null} when the designator names none of them
	 */
	public static @Nullable ResultFamily resultFamily(LispVal designator) {
		return resultFamily(designator, null);
	}

	/**
	 * {@link #resultFamily(LispVal)} with a class registry to resolve user
	 * {@code deftype} aliases through: a designator (or compound-spec head) that names
	 * none of the built-in family members but is a registered {@code deftype} resolves
	 * through its expansion, transitively -- fast-http's multipart parser concatenates
	 * into {@code 'simple-byte-vector}, its own alias of
	 * {@code (simple-array (unsigned-byte 8) (*))}.
	 * @param designator the result-type designator
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the family, or {@code null} when the designator names none of them
	 */
	public static @Nullable ResultFamily resultFamily(LispVal designator, @Nullable ClosRegistry closRegistry) {
		ResultSpec spec = resultSpec(designator, closRegistry);
		return (spec == null) ? null : spec.family();
	}

	/**
	 * {@link #resultFamily(LispVal, ClosRegistry)} keeping the vector family's packed
	 * element width and the length: the full normalization of an EVALUATED result-type
	 * designator, a {@code deftype} read through to what it names, the element type's
	 * too.
	 * @param designator the result-type designator
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the spec, or {@code null} when the designator names no supported family
	 */
	public static @Nullable ResultSpec resultSpec(LispVal designator, @Nullable ClosRegistry closRegistry) {
		LispVal type = LispMacroExpander.sequenceTypeNamed(designator, closRegistry);
		if (!((type instanceof LispCons spec ? spec.car() : type) instanceof LispSymbol head)) {
			return null;
		}
		return switch (head.standardTypeName()) {
			case "STRING", "SIMPLE-STRING", "BASE-STRING", "SIMPLE-BASE-STRING" ->
				new ResultSpec(ResultFamily.STRING, ArrayElementTypes.T, LispNames.sequenceTypeLength(type));
			case "LIST", "CONS" -> new ResultSpec(ResultFamily.LIST, ArrayElementTypes.T, -1);
			case "VECTOR", "SIMPLE-VECTOR", "ARRAY", "SIMPLE-ARRAY" ->
				new ResultSpec(ResultFamily.VECTOR, ArrayElementTypes.codeOf(LispNames.packedVectorElementType(type)),
						LispNames.sequenceTypeLength(type));
			case "BIT-VECTOR", "SIMPLE-BIT-VECTOR" ->
				new ResultSpec(ResultFamily.VECTOR, ArrayElementTypes.BIT, LispNames.sequenceTypeLength(type));
			default -> null;
		};
	}

	/**
	 * The width of an {@code (unsigned-byte 8|16|32)} element-type specifier -- the three
	 * widths the packed representation supports -- or 0 for anything else (including
	 * {@code *}, {@code t}, {@code character} and the unsupported widths, which all mean
	 * a general vector here). The spelling itself lives in {@link LispNames}, below both
	 * this package and {@code macro}, so the fold can ask the same question.
	 * @param elementType the element-type specifier
	 * @return 8, 16, 32, or 0
	 */
	public static int unsignedByteWidth(LispVal elementType) {
		return LispNames.unsignedByteWidth(elementType);
	}

	/**
	 * Normalizes a result-type designator as WRITTEN in a call -- a literal
	 * {@code (quote designator)} form -- to its family. A computed (non-quoted) type form
	 * yields {@code null}: only the interpreter can resolve one, at runtime.
	 * @param typeForm the result-type argument as written
	 * @return the family, or {@code null} when the form is not a literal designator of a
	 * supported family
	 */
	public static @Nullable ResultFamily literalResultFamily(LispVal typeForm) {
		return literalResultFamily(typeForm, null);
	}

	/**
	 * {@link #literalResultFamily(LispVal)} with a class registry to resolve user
	 * {@code deftype} aliases through (see {@link #resultFamily(LispVal, ClosRegistry)}).
	 * @param typeForm the result-type argument as written
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the family, or {@code null} when the form is not a literal designator of a
	 * supported family
	 */
	public static @Nullable ResultFamily literalResultFamily(LispVal typeForm, @Nullable ClosRegistry closRegistry) {
		ResultSpec spec = literalResultSpec(typeForm, closRegistry);
		return (spec == null) ? null : spec.family();
	}

	/**
	 * {@link #literalResultFamily(LispVal, ClosRegistry)} keeping the vector family's
	 * packed element width.
	 * @param typeForm the result-type argument as written
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the spec, or {@code null} when the form is not a literal designator of a
	 * supported family
	 */
	public static @Nullable ResultSpec literalResultSpec(LispVal typeForm, @Nullable ClosRegistry closRegistry) {
		LispVal designator = unquoted(typeForm);
		return (designator == null) ? null : resultSpec(designator, closRegistry);
	}

	/**
	 * Expands {@code (concatenate 'type args...)} into existing primitives:
	 *
	 * <pre>
	 * (concatenate 'string)         -> ""
	 * (concatenate 'string a)       -> (%string-concat a "")
	 * (concatenate 'string a b c)   -> (%string-concat (%string-concat a b) c)
	 * (concatenate 'list)           -> nil
	 * (concatenate 'list a b)       -> (append (coerce a 'list) (coerce b 'list) nil)
	 * (concatenate 'vector a b)     -> (coerce (append (coerce a 'list) (coerce b 'list) nil) 'vector)
	 * </pre>
	 *
	 * The trailing {@code nil} is what makes the list family copy its LAST argument too
	 * ({@code append} shares it otherwise), so the result is always a fresh sequence.
	 * @param cons the concatenate expression
	 * @return the expanded expression
	 */
	public static LispVal expand(LispCons cons) {
		return expand(cons, false);
	}

	/**
	 * {@link #expand(LispCons)} with control over the string family's argument
	 * normalization.
	 * @param cons the concatenate expression
	 * @param normalizeArguments whether each string-family argument goes through
	 * {@code %seq-string} first. True for the concatenate calls the PROGRAM wrote (the
	 * ones {@link #needsSeqString} saw, so the helper is injected); false for the ones
	 * this compiler's own macro expansions produce during codegen -- {@code format},
	 * {@code with-output-to-string} and the string-stream builders all concatenate
	 * strings they just built, so wrapping them would cost a call per site and pull the
	 * helper into every program.
	 * @return the expanded expression
	 */
	public static LispVal expand(LispCons cons, boolean normalizeArguments) {
		return expand(cons, normalizeArguments, null);
	}

	/**
	 * {@link #expand(LispCons, boolean)} with a class registry to resolve user
	 * {@code deftype} alias designators through (see
	 * {@link #resultFamily(LispVal, ClosRegistry)}).
	 * @param cons the concatenate expression
	 * @param normalizeArguments whether each string-family argument goes through
	 * {@code %seq-string} first
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the expanded expression
	 */
	public static LispVal expand(LispCons cons, boolean normalizeArguments, @Nullable ClosRegistry closRegistry) {
		List<LispVal> parts = cons.toList();
		ResultSpec spec = (parts.size() >= 2) ? literalResultSpec(parts.get(1), closRegistry) : null;
		if (spec == null) {
			if (parts.size() >= 2 && unquoted(parts.get(1)) instanceof LispVal designator
					&& isNullResultType(designator, closRegistry)) {
				// The list family, whose result must be empty.
				LispCons listCall = new LispCons(cons.car(),
						new LispCons(
								new LispCons(ReaderSymbols.QUOTE,
										new LispCons(new LispSymbol(LispNames.LIST), LispNil.INSTANCE)),
								((LispCons) cons.cdr()).cdr()));
				return LispMacroExpander.checkedListResult(expand(listCall, normalizeArguments, closRegistry), "NULL");
			}
			if (parts.size() >= 2 && isComputed(parts.get(1))) {
				return new LispCons(new LispSymbol(LispNames.FUNCALL),
						new LispCons(
								new LispCons(new LispSymbol(LispNames.FUNCTION),
										new LispCons(new LispSymbol(LispNames.CONCATENATE), LispNil.INSTANCE)),
								cons.cdr()));
			}
			throw new UnsupportedOperationException(
					"Cannot compile concatenate: the result type must be a list, vector or string designator");
		}
		List<LispVal> args = parts.subList(2, parts.size());
		return LispMacroExpander.sizedSequence(switch (spec.family()) {
			case STRING -> stringChain(args, normalizeArguments);
			case LIST -> appendedElements(args);
			case VECTOR -> spec.intWidth() != 0 ? packedIntVectorConcat(args, spec.intWidth())
					: packedVectorCall(appendedElements(args), spec.elementType());
		}, spec.length());
	}

	/**
	 * Whether a form holds a {@code concatenate} call whose result type is not written as
	 * a quoted literal, the case {@link #expand} hands to the {@code #'concatenate}
	 * wrapper. Reads every cons reachable through car and cdr, so quoted data and a
	 * binding of that name count: the answer gates a wrapper in, and the shakers remove
	 * one nothing calls.
	 * @param form the form to scan
	 * @return {@code true} when such a call occurs
	 */
	static boolean callsWithComputedResultType(LispVal form) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol op && LispNames.CONCATENATE.equals(op.name())
					&& cons.cdr() instanceof LispCons args && isComputed(args.car())) {
				return true;
			}
			if (callsWithComputedResultType(cons.car())) {
				return true;
			}
			node = cons.cdr();
		}
		return false;
	}

	private static boolean isComputed(LispVal typeForm) {
		return unquoted(typeForm) == null;
	}

	/**
	 * A {@code coerce} call to a literal type as what the type asks for, or {@code null}
	 * where {@code LispMacroExpander.expandCoerce} reads the type as it is written:
	 * {@code (coerce seq '(vector (unsigned-byte 8)))} is
	 * {@code (%seq-int-vector seq 8)}, {@code (coerce seq '(vector single-float))} is
	 * {@code (%seq-float-vector seq 5)}, and {@code (coerce seq '(vector character))} is
	 * {@code (%seq-string seq)} -- the same helpers and the same values
	 * {@code (concatenate '(vector (unsigned-byte 8)) seq)},
	 * {@code (concatenate '(vector single-float) seq)} and
	 * {@code (concatenate '(vector character) seq)} produce.
	 *
	 * <p>
	 * A {@code deftype} becomes the {@code coerce} to the type it names, whatever that
	 * is, a length the type spells the check of the result's, and a literal array of the
	 * type itself. The interpreter and both compilers consult this before their own
	 * coerce expansion, which is what keeps one answer on four backends.
	 * @param cons the coerce expression
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the form to lower instead, or null when there is none
	 */
	public static @Nullable LispVal resolvedCoerce(LispCons cons, @Nullable ClosRegistry closRegistry) {
		if (!cons.isProperList()) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		LispVal designator = (parts.size() == 3) ? unquoted(parts.get(2)) : null;
		if (designator == null) {
			return null;
		}
		LispVal value = parts.get(1);
		if (LispMacroExpander.isLiteralOfArrayType(value, designator, closRegistry)) {
			return value;
		}
		ResultSpec spec = resultSpec(designator, closRegistry);
		LispVal named = LispMacroExpander.sequenceTypeNamed(designator, closRegistry);
		if (spec == null || !packs(spec) && spec.length() < 0) {
			return named == designator ? null : coerceCall(value, named);
		}
		boolean string = spec.elementType() == ArrayElementTypes.CHARACTER;
		LispSymbol head = (LispSymbol) ((LispCons) named).car();
		LispSymbol simpleHead = simpleHead(head);
		boolean simple = simpleHead.equals(head);
		if (string && !simple && spec.length() < 0) {
			// A string is what %seq-string answers as it is.
			return packedVectorCall(LispMacroExpander.checkedSequenceOf(value, LispNames.COERCE), spec.elementType());
		}
		LispSymbol x = new LispSymbol("__coerce_x");
		if (packs(spec) && !string) {
			// The packed builders convert whatever they are handed; a value that is no
			// sequence is COERCE's type-error, checked here where the operator is known.
			return LispMacroExpander.itselfOr(x, value, quoted(named), LispMacroExpander.sizedSequence(
					packedVectorCall(LispMacroExpander.checkedSequenceOf(x, LispNames.COERCE), spec.elementType()),
					spec.length()));
		}
		// The coerce to the simple type answers an object of it, whose length is its
		// dimension. A vector of another type has the length of its fill pointer, so the
		// type is asked first and what is not of it rebuilt.
		LispVal elementType = LispNames.packedVectorElementType(named);
		LispVal built = string ? new LispSymbol("SIMPLE-STRING")
				: elementType == null ? simpleHead : listToCons(List.of(simpleHead, elementType));
		return simple ? LispMacroExpander.sizedSequence(coerceCall(value, built), spec.length()) : LispMacroExpander
			.itselfOr(x, value, quoted(named), LispMacroExpander.sizedSequence(coerceCall(x, built), spec.length()));
	}

	private static LispVal quoted(LispVal datum) {
		return listToCons(List.of(ReaderSymbols.QUOTE, datum));
	}

	private static LispSymbol simpleHead(LispSymbol head) {
		return switch (head.standardTypeName()) {
			case "VECTOR", "ARRAY" -> new LispSymbol("SIMPLE-ARRAY");
			case "BIT-VECTOR" -> new LispSymbol("SIMPLE-BIT-VECTOR");
			case "STRING" -> new LispSymbol("SIMPLE-STRING");
			case "BASE-STRING" -> new LispSymbol("SIMPLE-BASE-STRING");
			default -> head;
		};
	}

	private static boolean packs(ResultSpec spec) {
		return spec.family() == ResultFamily.VECTOR
				&& (spec.intWidth() != 0 || spec.packedFloat() || spec.elementType() == ArrayElementTypes.CHARACTER);
	}

	/**
	 * {@code (map 'TYPE f seq...)} as what the designator asks for, the same reading
	 * {@link #resolvedCoerce} gives {@code coerce}: a packed element type collects a list
	 * and builds through the packed helper, a {@code deftype} alias becomes its family's
	 * own spelling, and a length the check of the result's. Every other form -- a family
	 * spelled literally, a computed or nil type -- answers {@code cons} itself, which
	 * {@code expandMap} lowers.
	 * @param cons the map expression
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return the form to lower instead, or {@code cons} when there is none
	 */
	public static LispVal resolvedMap(LispCons cons, @Nullable ClosRegistry closRegistry) {
		if (!cons.isProperList()) {
			return cons;
		}
		List<LispVal> parts = cons.toList();
		ResultSpec spec = (parts.size() >= 4) ? literalResultSpec(parts.get(1), closRegistry) : null;
		if (spec == null) {
			LispVal type = (parts.size() >= 4) ? unquoted(parts.get(1)) : null;
			return type != null && !isNullResultType(type) && isNullResultType(type, closRegistry)
					? mapTo(parts, "NULL") : cons;
		}
		if (packs(spec)) {
			return LispMacroExpander.sizedSequence(packedVectorCall(mapTo(parts, "LIST"), spec.elementType()),
					spec.length());
		}
		if (spec.length() < 0 && spec.equals(literalResultSpec(parts.get(1), null))) {
			return cons;
		}
		return LispMacroExpander.sizedSequence(mapTo(parts, switch (spec.family()) {
			case STRING -> "STRING";
			case LIST -> "LIST";
			case VECTOR -> (spec.elementType() == ArrayElementTypes.BIT) ? "BIT-VECTOR" : "VECTOR";
		}), spec.length());
	}

	private static LispVal mapTo(List<LispVal> parts, String type) {
		List<LispVal> call = new java.util.ArrayList<>(parts);
		call.set(1, listToCons(List.of(ReaderSymbols.QUOTE, new LispSymbol(type))));
		return listToCons(call);
	}

	// (quote X) -> X; anything else is not a literal designator.
	/**
	 * Whether a result-type designator is {@code null}: the list family whose result must
	 * be empty, which no {@link ResultSpec} names.
	 * @param designator the designator's value
	 * @return true for {@code null}
	 */
	public static boolean isNullResultType(LispVal designator) {
		if (!(designator instanceof LispSymbol sym)) {
			return false;
		}
		PackageRegistry.QualifiedName qn = sym.qualifiedName();
		return "NULL".equals(qn == null ? sym.name() : qn.member());
	}

	/**
	 * {@link #isNullResultType(LispVal)} of the type a designator finally names, read as
	 * {@link #resultSpec} reads one: by its head, through {@code deftype} aliases.
	 * @param designator the designator's value
	 * @param closRegistry the registry holding the aliases, or null for none
	 * @return true for {@code null}
	 */
	public static boolean isNullResultType(LispVal designator, @Nullable ClosRegistry closRegistry) {
		LispVal type = LispMacroExpander.sequenceTypeNamed(designator, closRegistry);
		return isNullResultType(type instanceof LispCons spec ? spec.car() : type);
	}

	private static @Nullable LispVal unquoted(LispVal form) {
		if (!(form instanceof LispCons quoted)) {
			return null;
		}
		List<LispVal> parts = quoted.toList();
		return (parts.size() == 2 && parts.get(0) instanceof LispSymbol q && LispNames.QUOTE.equals(q.name()))
				? parts.get(1) : null;
	}

	/**
	 * Whether the program contains a {@code (concatenate 'string ...)} whose lowering
	 * needs the {@code %seq-string} helper -- i.e. one with an argument that is not
	 * already a string literal -- OR a {@code concatenate} / {@code coerce} whose result
	 * type asks for a {@code (vector character)}, which always lowers through a call to
	 * it ({@link #packedVectorCall}). The backends gate the helper's injection on this,
	 * so a program that only concatenates literals into a string (and never asks for a
	 * character vector) stays byte-identical.
	 * @param program the top-level forms
	 * @return {@code true} when at least one call needs the helper at run time
	 */
	public static boolean needsSeqString(List<LispVal> program) {
		return needsSeqString(program, null);
	}

	/**
	 * {@link #needsSeqString(List)} with a class registry, so a
	 * {@code (concatenate 'alias ...)} whose alias is a user {@code deftype} of the
	 * string family, or of a {@code (vector character)} shape, gates the helper in too
	 * (see {@link #resultFamily(LispVal, ClosRegistry)}).
	 * @param program the top-level forms
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return {@code true} when at least one call needs the helper at run time
	 */
	public static boolean needsSeqString(List<LispVal> program, @Nullable ClosRegistry closRegistry) {
		for (LispVal form : program) {
			if (needsSeqString(form, closRegistry)) {
				return true;
			}
		}
		return needsPackedVector(program, closRegistry, spec -> spec.elementType() == ArrayElementTypes.CHARACTER);
	}

	private static boolean needsSeqString(LispVal form, @Nullable ClosRegistry closRegistry) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol op && LispNames.CONCATENATE.equals(op.name())) {
				List<LispVal> parts = cons.toList();
				if (parts.size() >= 3 && literalResultFamily(parts.get(1), closRegistry) == ResultFamily.STRING) {
					for (LispVal arg : parts.subList(2, parts.size())) {
						if (!isKnownString(arg)) {
							return true;
						}
					}
				}
			}
			if (needsSeqString(cons.car(), closRegistry)) {
				return true;
			}
			node = cons.cdr();
		}
		return false;
	}

	/**
	 * Whether the program writes a {@code concatenate} or a {@code coerce} whose result
	 * type asks for a PACKED unsigned-integer vector, i.e. whose lowering will call
	 * {@code %seq-int-vector}. The backends gate the helper's injection on this (plus a
	 * {@code #'concatenate} reference, whose wrapper spells the same dispatch at run
	 * time), so a program that never asks for one stays byte-identical.
	 *
	 * <p>
	 * Unlike {@link #needsSeqString} this gate cannot be outrun by a codegen-time
	 * expansion: nothing this compiler generates builds a packed element type --
	 * {@code format}, {@code with-output-to-string} and the string-stream builders all
	 * emit the {@code 'string} family, and every {@code coerce} an expansion synthesizes
	 * asks for {@code 'list} / {@code 'string} / {@code 'vector}.
	 * @param program the top-level forms
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return {@code true} when at least one call builds a packed vector
	 */
	public static boolean needsSeqIntVector(List<LispVal> program, @Nullable ClosRegistry closRegistry) {
		return needsPackedVector(program, closRegistry, spec -> spec.intWidth() != 0);
	}

	/**
	 * Whether the program writes a {@code (concatenate 'TYPE ...)} whose result type is a
	 * literal packed unsigned-integer vector, i.e. whose lowering calls
	 * {@code %seq-int-vector-concat}. A subset of {@link #needsSeqIntVector} (which still
	 * gates the {@code %seq-int-vector} fallback and the {@code coerce} / {@code map}
	 * sites), gated apart so a program that concatenates to a packed vector carries the
	 * direct-copy helper and one that only coerces or maps to one does not.
	 * @param program the top-level forms
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return {@code true} when at least one literal concatenate builds a packed integer
	 * vector
	 */
	public static boolean needsSeqIntVectorConcat(List<LispVal> program, @Nullable ClosRegistry closRegistry) {
		for (LispVal form : program) {
			if (needsSeqIntVectorConcat(form, closRegistry)) {
				return true;
			}
		}
		return false;
	}

	private static boolean needsSeqIntVectorConcat(LispVal form, @Nullable ClosRegistry closRegistry) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol op && LispNames.CONCATENATE.equals(op.name())) {
				List<LispVal> parts = cons.toList();
				if (parts.size() >= 2) {
					ResultSpec spec = literalResultSpec(parts.get(1), closRegistry);
					if (spec != null && spec.intWidth() != 0) {
						return true;
					}
				}
			}
			if (needsSeqIntVectorConcat(cons.car(), closRegistry)) {
				return true;
			}
			node = cons.cdr();
		}
		return false;
	}

	/**
	 * {@link #needsSeqIntVector}'s float twin: whether the program writes a
	 * {@code concatenate} or a {@code coerce} whose result type asks for a PACKED FLOAT
	 * array, i.e. whose lowering will call {@code %seq-float-vector}. Gated separately
	 * from the integer helper so a program that asks for one family never carries the
	 * other family's allocations, and one that asks for neither stays byte-identical.
	 * @param program the top-level forms
	 * @param closRegistry the registry whose {@code deftype} expansions resolve alias
	 * designators, or null for the built-in members only
	 * @return {@code true} when at least one call builds a packed float array
	 */
	public static boolean needsSeqFloatVector(List<LispVal> program, @Nullable ClosRegistry closRegistry) {
		return needsPackedVector(program, closRegistry, ResultSpec::packedFloat);
	}

	private static boolean needsPackedVector(List<LispVal> program, @Nullable ClosRegistry closRegistry,
			java.util.function.Predicate<ResultSpec> wanted) {
		for (LispVal form : program) {
			if (needsPackedVector(form, closRegistry, wanted)) {
				return true;
			}
		}
		return false;
	}

	private static boolean needsPackedVector(LispVal form, @Nullable ClosRegistry closRegistry,
			java.util.function.Predicate<ResultSpec> wanted) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			// (concatenate 'TYPE ...) and (map 'TYPE ...) read their designator at index
			// 1, (coerce value 'TYPE) at index 2; each lowers through a packed builder
			// when it spells a packed element type.
			if (cons.car() instanceof LispSymbol op && (LispNames.CONCATENATE.equals(op.name())
					|| LispNames.MAP.equals(op.name()) || LispNames.COERCE.equals(op.name()))) {
				List<LispVal> parts = cons.toList();
				int designator = !LispNames.COERCE.equals(op.name()) ? 1 : parts.size() == 3 ? 2 : -1;
				if (parts.size() >= 2 && designator > 0) {
					ResultSpec spec = literalResultSpec(parts.get(designator), closRegistry);
					if (spec != null && wanted.test(spec)) {
						return true;
					}
				}
			}
			if (needsPackedVector(cons.car(), closRegistry, wanted)) {
				return true;
			}
			node = cons.cdr();
		}
		return false;
	}

	// Nested binary %string-concat calls; a lone argument is concatenated with "" so the
	// result is always a fresh string. Every argument that is not already a string
	// literal goes through %seq-string first: Common Lisp's string family takes any
	// character SEQUENCE, and nil -- the empty list -- is the one that shows up in real
	// code (s-sql builds "CREATE TABLE x" as (concatenate 'string (unless tableset
	// "TABLE ") name)). One call per argument, never an inlined coerce loop: see the
	// "Why the string family takes string arguments" re-evaluation trigger in
	// .kb/concatenate-result-families.md.
	private static LispVal stringChain(List<LispVal> args, boolean normalize) {
		if (args.isEmpty()) {
			return new LispString("");
		}
		LispVal acc = (args.size() == 1) ? concatCall(normalized(args.get(0), normalize), new LispString(""))
				: normalized(args.get(0), normalize);
		for (int i = 1; i < args.size(); i++) {
			acc = concatCall(acc, normalized(args.get(i), normalize));
		}
		return acc;
	}

	// (%seq-string arg), unless the argument is already a literal string.
	private static LispVal normalized(LispVal arg, boolean normalize) {
		return (!normalize || isKnownString(arg)) ? arg
				: listToCons(List.of(new LispSymbol(LispNames.SEQ_STRING), arg));
	}

	private static boolean isKnownString(LispVal arg) {
		return arg instanceof LispString;
	}

	// (append (coerce a 'list) (coerce b 'list) ... nil) -- every argument's elements in
	// order, in a fresh list.
	private static LispVal appendedElements(List<LispVal> args) {
		if (args.isEmpty()) {
			return LispNil.INSTANCE;
		}
		List<LispVal> call = new java.util.ArrayList<>();
		call.add(new LispSymbol(LispNames.APPEND));
		for (LispVal arg : args) {
			// Each argument's elements as a list, or CONCATENATE's own SEQUENCE
			// type-error for an argument that is no sequence.
			call.add(LispMacroExpander.seqAsListForm(arg, LispNames.CONCATENATE));
		}
		call.add(LispNil.INSTANCE);
		return listToCons(call);
	}

	// The vector family's element sequence as the representation its element type asks
	// for: one lowering per PACKED FAMILY -- (%seq-int-vector elements width) for the
	// packed unsigned-integer widths, (%seq-float-vector elements code) for the packed
	// float ones, (%seq-string elements) for CHARACTER -- and the general
	// (coerce elements 'vector) for every other code.
	//
	// The character arm answers exactly what make-array builds for the same element
	// type: a mutable LispString, not a general vector that merely holds characters. A
	// (vector character) result IS a string in CL (SBCL answers CHARACTER from
	// array-element-type and "ab" from the printer), and %seq-string is already the
	// STRING family's own element-to-string builder, so the two designators converge on
	// one call rather than diverging on what a result-type designator means.
	//
	// A CALL either way, never an inlined allocate-and-fill loop, for the reason the
	// string family calls %seq-string: one emitted body must not grow with the number of
	// concatenate sites (.kb/wasm-function-body-size.md). The helpers also walk the
	// element list linearly, which an inlined (make-array n :initial-contents list) would
	// not (that fill indexes with elt). Each packed family rides its own injection gate
	// (needsSeqIntVector / needsSeqFloatVector / needsSeqString) so a program that asks
	// for only one of the families carries only that family's allocations, and one that
	// asks for none is byte-identical.
	private static LispVal packedVectorCall(LispVal elements, int elementTypeCode) {
		int width = packedIntWidth(elementTypeCode);
		if (width != 0) {
			return listToCons(List.of(new LispSymbol(LispNames.SEQ_INT_VECTOR), elements, new LispInteger(width)));
		}
		if (isPackedFloat(elementTypeCode)) {
			return listToCons(
					List.of(new LispSymbol(LispNames.SEQ_FLOAT_VECTOR), elements, new LispInteger(elementTypeCode)));
		}
		if (elementTypeCode == ArrayElementTypes.CHARACTER) {
			return listToCons(List.of(new LispSymbol(LispNames.SEQ_STRING), elements));
		}
		if (elementTypeCode == ArrayElementTypes.BIT) {
			// A bit-vector result builds the stamped general array through coerce's
			// bit arm, not the T vector the fallthrough below answers.
			return coerceCall(elements, "BIT-VECTOR");
		}
		return coerceCall(elements, "VECTOR");
	}

	// The literal packed-integer concatenate: (seq-int-vector-concat width (list
	// args...)). The helper copies arguments that are already packed vectors of that
	// width straight into one allocation and falls back to the list route (with its
	// type errors) for everything else -- see its wrapper in BuiltinFunctionWrappers.
	private static LispVal packedIntVectorConcat(List<LispVal> args, int width) {
		List<LispVal> listCall = new java.util.ArrayList<>(args.size() + 1);
		listCall.add(new LispSymbol(LispNames.LIST));
		listCall.addAll(args);
		return listToCons(
				List.of(new LispSymbol(LispNames.SEQ_INT_VECTOR_CONCAT), new LispInteger(width), listToCons(listCall)));
	}

	private static LispVal coerceCall(LispVal value, String type) {
		return coerceCall(value, new LispSymbol(type));
	}

	private static LispVal coerceCall(LispVal value, LispVal type) {
		return listToCons(
				List.of(new LispSymbol(LispNames.COERCE), value, listToCons(List.of(ReaderSymbols.QUOTE, type))));
	}

	private static LispVal concatCall(LispVal a, LispVal b) {
		return listToCons(List.of(new LispSymbol(LispNames.STRING_CONCAT), a, b));
	}

	private static LispVal listToCons(List<LispVal> items) {
		LispVal result = LispNil.INSTANCE;
		for (int i = items.size() - 1; i >= 0; i--) {
			result = new LispCons(items.get(i), result);
		}
		return result;
	}

}
