package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * Dispatch forms of the Clojure lowering: multimethods, hierarchies, protocols and
 * records.
 *
 * <p>
 * One slice of {@link ClojureLowering}: every method takes the hub as its first argument
 * and re-enters it for subforms.
 */
final class ClojureDispatchLowering {

	private ClojureDispatchLowering() {
	}

	/**
	 * {@code instance?}: whether the value is an instance of the named class, the
	 * oracle's {@code isInstance}. A record or deftype name tests the dispatch tag,
	 * {@code Object} every value but nil, a throwable class the class chain; any other
	 * class tests each kind of value whose oracle class is or implements it
	 * ({@link ClojureValueClasses}), a stream by its class, a condition by the throwable
	 * classes implementing it, and a host object by its host class
	 * ({@code %clojure-host-object-p}, an arm a program naming no {@code java:} operator
	 * sheds, {@link ClojureArms.Family#HOST}). A protocol's interface tests the records,
	 * deftypes and reifies whose body names the protocol. A class no value here has
	 * answers false; a name no class has is the oracle's unresolved symbol. Any other
	 * class argument -- a local, a var, a call -- is a class value, tested at run time
	 * ({@link #classValueInstance}).
	 */
	static LispVal instanceOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "instance? takes a class and a value");
		LispVal cls = items.get(1);
		if (cls instanceof LispSymbol name && namesClass(ctx, name.name())) {
			return instanceAnswer(ctx, name.name(), ctx.lower(items.get(2)), false);
		}
		return classValueInstance(ctx, ctx.lower(cls), ctx.lower(items.get(2)));
	}

	/**
	 * {@code instance?} of a class datum over an already-bound value, as a
	 * {@code T}-or-false answer: what {@code condp} with an {@code instance?} predicate
	 * asks per clause. A class spelling tests like one written in place (a bare class
	 * name stays a spelling: lowering it first would make it a host class object);
	 * anything else (a local, a computed value) is lowered and tests what {@code class}
	 * answers, like the oracle's evaluated class.
	 * @param ctx the lowering
	 * @param classDatum the class datum
	 * @param value the bound value
	 * @return the answer
	 */
	static LispVal instanceApplied(ClojureLowering ctx, LispVal classDatum, LispSymbol value) {
		if (classDatum instanceof LispSymbol name && namesClass(ctx, name.name())) {
			return instanceAnswer(ctx, name.name(), value, false);
		}
		return classValueInstance(ctx, ctx.lower(classDatum), value);
	}

	/**
	 * Whether {@code instance?}'s class argument spells a class (or a keyword, which
	 * {@link #instanceAnswer} refuses) rather than a value: no local or var holds it, and
	 * it is a type's name or reads like a class.
	 */
	private static boolean namesClass(ClojureLowering ctx, String name) {
		if (name.startsWith(":")) {
			return true;
		}
		if (ctx.isLocal(name)) {
			return false;
		}
		if (ClojureProtocolLowering.definedInterfaceOf(ctx, name) != null) {
			// a program-defined interface reads its row, not the var holding its name
			return true;
		}
		if (ctx.lookupVar(name) != null) {
			return false;
		}
		return ctx.typeDefOf(name) != null || ClojureNamespaceLowering.isClasslike(ctx, name);
	}

	/**
	 * {@code instance?} of a class value: the value tested against what {@code class}
	 * answers ({@code %clojure-class-instance-p}, {@code clojure.lisp}): a class keyword
	 * takes the values {@code class} answers it for and the conditions of a subclass, a
	 * host class object asks the host. Both arguments are evaluated once, in order.
	 */
	static LispVal classValueInstance(ClojureLowering ctx, LispVal cls, LispVal lowered) {
		LispSymbol c = ctx.freshTemp();
		LispSymbol x = ctx.freshTemp();
		LispVal test = ClojureLowerUtil.list(new LispSymbol(CLASS_INSTANCE_P), c, x, classTagForm(ctx, x, false));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(c, cls), ClojureLowerUtil.list(x, lowered)),
				ctx.booleanAnswer(test));
	}

	/** {@code instance?} of a class value ({@code clojure.lisp}). */
	static final String CLASS_INSTANCE_P = "RONTOLISP::%CLOJURE-CLASS-INSTANCE-P";

	/**
	 * The run-time registry a {@code defmulti} registers its tables beside its dispatch
	 * function in ({@code clojure.lisp}): an {@code eq} table from the function to its
	 * {@code (methods-getter prefers-getter clearer)} record. The six multimethod value
	 * arms resolve the function they are handed through it, running what the call runs
	 * (g40).
	 */
	static final String MULTI_REGISTRY = "RONTOLISP::%CLOJURE-MULTIMETHODS";

	/** The registry store ({@code clojure.lisp}), answering the registered name. */
	static final String REGISTER_MULTI = "RONTOLISP::%CLOJURE-REGISTER-MULTIMETHOD";

	/** The run-time dispatch-value canon ({@code clojure.lisp}). */
	static final String DISPATCH_VALUE = "RONTOLISP::%CLOJURE-DISPATCH-VALUE";

	/** The canon through the structural-key runtime ({@code clojure.lisp}). */
	static final String DISPATCH_KEY = "RONTOLISP::%CLOJURE-DISPATCH-KEY";

	/** The host class name a dispatch value names, or nil ({@code clojure.lisp}). */
	static final String DISPATCH_NAME = "RONTOLISP::%CLOJURE-DISPATCH-NAME";

	/**
	 * {@code MultiFn.getMethod} of a registered dispatch function and a run-time dispatch
	 * value ({@code clojure.lisp}): the exact row, the dispatcher's search past a miss,
	 * else nil -- what {@code get-method} and {@code .getMethod} answer.
	 */
	static final String MULTI_GET_METHOD = "RONTOLISP::%CLOJURE-MULTIFN-GET-METHOD";

	/**
	 * {@code MultiFn.dispatchFn} of a registered dispatch function
	 * ({@code clojure.lisp}).
	 */
	static final String MULTI_DISPATCH_FN = "RONTOLISP::%CLOJURE-MULTIFN-DISPATCH-FN";

	/** The map a {@code methods} call or value answers ({@code clojure.lisp}). */
	static final String MULTI_METHODS = "RONTOLISP::%CLOJURE-METHODS";

	/**
	 * One of the registry record's getters called: the record holds closures over the
	 * globals (never the tables), so the arm reads what the calls read.
	 * @param record the record variable
	 * @param accessor {@code car} (methods), {@code cadr} (prefers) or {@code caddr}
	 * (clearer)
	 * @return the getter call
	 */
	static LispVal recordGetter(LispVal record, String accessor) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("funcall"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym(accessor), record));
	}

	/**
	 * {@code instance?} as a value: over a class and a value, like the call -- the class
	 * always read at run time, like the call's computed-class shape. A class no value
	 * here has answers false, like the call.
	 * @param ctx the hub
	 * @return the value form
	 */
	static LispVal instanceValue(ClojureLowering ctx) {
		LispSymbol cls = new LispSymbol(ClojureLowering.mangle("instance-class"));
		LispSymbol value = new LispSymbol(ClojureLowering.mangle("instance-value"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(List.of(cls, value)),
				classValueInstance(ctx, cls, value));
	}

	/**
	 * {@code get-method} as a value: over a multimethod and a dispatch value, like the
	 * call -- {@code MultiFn.getMethod} through the registry's finder for the dispatch
	 * function, the value under the same key the call's shape reads (nil to the marker, a
	 * class object or designator to the keyword a class spelling stores). A function the
	 * registry holds no tables for -- anything but a defined multimethod's dispatch
	 * function -- refuses at run time, like before. The count is checked first, in the
	 * call's words.
	 * @param ctx the hub
	 * @return the value form
	 */
	static LispVal getMethodValue(ClojureLowering ctx) {
		ctx.anyClassValueVector = true;
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("get-method-args"));
		LispVal count = ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args);
		LispSymbol multi = new LispSymbol(ClojureLowering.mangle("get-method-multi"));
		LispSymbol record = new LispSymbol(ClojureLowering.mangle("get-method-record"));
		LispVal found = ClojureLowerUtil.list(new LispSymbol(MULTI_GET_METHOD), multi,
				ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), args));
		LispVal read = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(record,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), multi, new LispSymbol(MULTI_REGISTRY)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil
					.sym("null"), record), ClojureRefusals.refusal(
							ClojureRefusals.UNSUPPORTED_OPERATION,
							LispString.literal("get-method of a computed multimethod is not supported"
									+ " at run time: only a literal multimethod name reads, where the call stands")),
						found));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("="), count, new LispInteger(2)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
								ClojureLowerUtil.list(ClojureLowerUtil.list(multi,
										ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args))),
								read),
						ClojureRefusals.refusal(ClojureRefusals.ARITY,
								LispString.literal("get-method takes a multimethod and a dispatch value"))));
	}

	/**
	 * {@code remove-method} as a value: over a multimethod and a dispatch value, like the
	 * call -- the row gone (and the {@code Object} slot cleared for the {@code Object}
	 * class, like the call of the {@code Object} name), answering the multimethod. A
	 * function the registry holds no tables for refuses at run time, like before. The
	 * count is checked first, in the call's words.
	 * @return the value form
	 */
	static LispVal removeMethodValue() {
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("remove-method-args"));
		LispVal count = ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args);
		LispSymbol multi = new LispSymbol(ClojureLowering.mangle("remove-method-multi"));
		LispSymbol record = new LispSymbol(ClojureLowering.mangle("remove-method-record"));
		LispSymbol value = new LispSymbol(ClojureLowering.mangle("remove-method-value"));
		LispSymbol methods = new LispSymbol(ClojureLowering.mangle("remove-method-methods"));
		LispVal key = ClojureLowerUtil.list(new LispSymbol(DISPATCH_KEY), value, methods);
		LispVal objectName = ClojureLowerUtil.list(new LispSymbol(DISPATCH_NAME), value);
		LispVal removed = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(methods, recordGetter(record, "car")),
						ClojureLowerUtil.list(value, ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), args)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("remhash"), key, methods),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("equal"), objectName,
										LispString.literal("java.lang.Object")),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("funcall"),
										ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"), record))),
						multi));
		LispVal read = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(record,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), multi, new LispSymbol(MULTI_REGISTRY)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil
					.sym("null"), record), ClojureRefusals.refusal(
							ClojureRefusals.UNSUPPORTED_OPERATION,
							LispString.literal("remove-method of a computed multimethod is not supported"
									+ " at run time: only a literal multimethod name removes, where the call stands")),
						removed));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("="), count, new LispInteger(2)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
								ClojureLowerUtil.list(ClojureLowerUtil.list(multi,
										ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args))),
								read),
						ClojureRefusals.refusal(ClojureRefusals.ARITY,
								LispString.literal("remove-method takes a multimethod and a dispatch value"))));
	}

	/**
	 * {@code methods} as a value: the multimethod's table as a map, like the call -- a
	 * copy through {@code rontolisp::%clojure-methods} over the registry's table. A
	 * function the registry holds no tables for refuses at run time, like before. The
	 * count is checked first, in the call's words.
	 * @return the value form
	 */
	static LispVal methodsValue() {
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("methods-args"));
		LispVal count = ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args);
		LispSymbol multi = new LispSymbol(ClojureLowering.mangle("methods-multi"));
		LispSymbol record = new LispSymbol(ClojureLowering.mangle("methods-record"));
		LispVal read = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(record,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), multi, new LispSymbol(MULTI_REGISTRY)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil
					.sym("null"), record), ClojureRefusals.refusal(
							ClojureRefusals.UNSUPPORTED_OPERATION,
							LispString.literal("methods of a computed multimethod is not supported"
									+ " at run time: only a literal multimethod name reads, where the call stands")),
						ClojureLowerUtil.list(new LispSymbol(MULTI_METHODS), recordGetter(record, "car"))));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("="), count, new LispInteger(1)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
								ClojureLowerUtil.list(ClojureLowerUtil.list(multi,
										ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args))),
								read),
						ClojureRefusals.refusal(ClojureRefusals.ARITY,
								LispString.literal("methods takes a multimethod"))));
	}

	/**
	 * The test of {@code instance?} of the named class over a variable, as a generalized
	 * boolean (no {@code T}-or-false answer): what a protocol dispatcher walking the
	 * classes of its target asks ({@link ClojureProtocolLowering#walkTargetOf}). A class
	 * no value here has is {@code NIL}; a name no class has is the oracle's unresolved
	 * symbol, like {@code instance?}'s.
	 * @param ctx the lowering
	 * @param name the class's spelling
	 * @param value the variable holding the value
	 * @return the test
	 */
	static LispVal instanceTest(ClojureLowering ctx, String name, LispSymbol value) {
		return instanceAnswer(ctx, name, value, true);
	}

	/**
	 * {@code instance?} of the named class over the lowered value: the {@code T}-or-false
	 * answer, or ({@code raw}) the test itself.
	 */
	private static LispVal instanceAnswer(ClojureLowering ctx, String name, LispVal lowered, boolean raw) {
		Function<LispVal, LispVal> answer = raw ? test -> test : ctx::booleanAnswer;
		ClojureLowering.TypeDef known = ctx.typeDefOf(name);
		if (known != null) {
			// a record or deftype name tests the dispatch tag, like a class
			ctx.usedProtocols = true;
			return answer.apply(ClojureLowerUtil.list(ClojureLowerUtil.sym("equal"),
					ClojureLowerUtil.list(new LispSymbol(ClojureProtocolLowering.PROTOCOL_TAG), lowered),
					ClojureProtocolLowering.typeTagForm(ctx, known)));
		}
		ClojureLowering.DefinedInterface defined = ClojureProtocolLowering.definedInterfaceOf(ctx, name);
		if (defined != null) {
			// a program-defined interface tests the type's row for its binary name
			return answer.apply(ClojureLowerUtil.list(new LispSymbol(ClojureInterfaces.ENTRY), lowered,
					LispString.literal(defined.binaryName())));
		}
		if (name.startsWith(":") || !ClojureNamespaceLowering.isClasslike(ctx, name)) {
			throw new LispReadException("instance? takes a class name, not " + name);
		}
		String resolved = ClojureNamespaceLowering.resolveClass(ctx, name);
		Map.Entry<String, ClojureLowering.ProtocolDef> protocol = ClojureProtocolLowering.protocolOfInterface(ctx,
				resolved);
		if (protocol != null) {
			return answer.apply(ClojureProtocolLowering.implementsForm(ctx, protocol, lowered));
		}
		String lang = resolved.indexOf('.') < 0 ? ClojureValueClasses.clojureLang(resolved) : null;
		String fqn = lang != null ? lang : resolved;
		if (fqn.equals(ClojureClassBases.OBJECT)) {
			return answer.apply(ClojureLowerUtil.list(ClojureLowerUtil.sym("not"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), lowered)));
		}
		List<String> chain = ClojureThrowables.chainOf(fqn);
		if (chain != null) {
			return answer.apply(throwableInstance(ctx, chain, lowered));
		}
		String alias = HOST_ALIASES.get(fqn);
		if (alias != null) {
			// a core kind's test a program naming no java: operator calls plain
			// (ClojureArms.Family.HOST), so it lowers as before host objects counted
			return answer.apply(ClojureLowerUtil.list(new LispSymbol(alias), lowered));
		}
		List<ClojureValueClasses.Kind> kinds = ClojureValueClasses.kindsOf(fqn);
		if (kinds.equals(List.of(ClojureValueClasses.Kind.SYMBOL))) {
			return answer.apply(ClojureFnLowering.symbolRaw(ctx, lowered));
		}
		// every number kind is one numberp
		boolean numbers = kinds.containsAll(ClojureValueClasses.NUMBER_KINDS);
		List<Arm> arms = new ArrayList<>();
		for (ClojureValueClasses.Kind kind : kinds) {
			if (numbers && kind == ClojureValueClasses.Kind.LONG) {
				arms.add(cl(Use.ONCE, "numberp"));
			}
			else if (!numbers || !ClojureValueClasses.NUMBER_KINDS.contains(kind)) {
				arms.add(kindArm(ctx, kind));
			}
		}
		if (ClojureIoLowering.mayBeInstance(fqn)) {
			// a clojure.java.io value of the class or a subclass: an arm a program making
			// none sheds (ClojureArms.Family.IO)
			arms.add(new Arm(Use.VARIABLE, v -> ClojureLowerUtil.list(new LispSymbol(ClojureIoLowering.IO_INSTANCE_P),
					v, LispString.literal(fqn))));
		}
		List<String> streams = ClojureValueClasses.streamClassesOf(fqn);
		if (!streams.isEmpty()) {
			arms.add(streamArm(streams));
		}
		if (streams.contains(ClojureInteropLowering.LINE_NUMBERING_READER)) {
			// a line-numbering reader, a Gray stream: an arm a program building none
			// sheds (ClojureArms.Family.LINE_READER)
			arms.add(runtime(Use.VARIABLE, ClojureIoLowering.LINE_READER_P));
		}
		for (String throwable : ClojureValueClasses.throwablesImplementing(fqn)) {
			List<String> throwableChain = ClojureThrowables.chainOf(throwable);
			if (throwableChain != null) {
				arms.add(new Arm(Use.ONCE, v -> throwableInstance(ctx, throwableChain, v)));
			}
		}
		ClojureInterfaces.HostInterface implemented = ClojureInterfaces.named(fqn);
		if (implemented != null && (lowered instanceof LispSymbol || !isConstant(lowered))) {
			// a record, deftype or reify whose body implements the interface (an arm a
			// program storing no row of its family sheds, ClojureArms); a literal or
			// quoted value is never one
			arms.add(new Arm(Use.VARIABLE, v -> ClojureLowerUtil.list(new LispSymbol(implemented.test()), v)));
		}
		else if (implemented == null
				&& (!fqn.startsWith("clojure.lang.") && isHostInterface(fqn)
						|| ClojureInterfaces.primitiveFn(fqn) != null)
				&& (lowered instanceof LispSymbol || !isConstant(lowered))) {
			// one whose body implements a host interface no core verb reads, its row
			// holding the binary name (an arm a program storing no such row sheds)
			arms.add(new Arm(Use.VARIABLE, v -> ClojureLowerUtil.list(new LispSymbol(ClojureInterfaces.HOST_ROW_P), v,
					LispString.literal(fqn))));
		}
		if (fqn.equals(JAVA_LANG_CLASS)) {
			// a class designator (a record's or deftype's class, what type answers, a
			// class literal where no host is): an arm a program making none sheds
			// (ClojureArms.Family.CLASS_DESIGNATOR)
			arms.add(new Arm(Use.VARIABLE,
					v -> ClojureLowerUtil.list(new LispSymbol(ClojurePredicateLowering.CLASS_DESIGNATOR_P), v)));
		}
		boolean loads = ClojureValueClasses.loads(fqn);
		if (ClojureValueClasses.hostMayHold(fqn, loads)) {
			arms.add(new Arm(Use.VARIABLE,
					v -> ClojureLowerUtil.list(new LispSymbol(HOST_OBJECT_P), v, LispString.literal(fqn))));
		}
		if (arms.isEmpty()) {
			if (!loads && !ClojureLangJar.holds(fqn)) {
				throw new LispReadException("unknown name: " + name);
			}
			// a class no value here has (Integer: an int is a Long; a clojure.lang
			// class of the oracle's jar no kind here is, Cons or ChunkedCons)
			return raw ? ClojureLowering.NIL_CONST
					: ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), lowered, ctx.falseVariable);
		}
		return armsAnswer(ctx, arms, lowered, answer);
	}

	/** The class every class value is an instance of. */
	private static final String JAVA_LANG_CLASS = "java.lang.Class";

	/** Whether the host's classes hold the name as an interface. */
	private static boolean isHostInterface(String fqn) {
		ClojureJavaClasses.JavaClass host = ClojureHostClasses.find(fqn);
		return host != null && host.isInterface();
	}

	/**
	 * The classes a core kind's value is or implements that a host object may be too, to
	 * the test answering both, which a program naming no {@code java:} operator calls as
	 * the kind's own test ({@link ClojureArms.Family#HOST}'s aliases). A
	 * {@code CharSequence}'s answers a type implementing it too, which a program storing
	 * no such row calls as the host test ({@link ClojureArms.Family#CHAR_SEQUENCE}'s
	 * alias, ahead of the host family's), and a {@code Number}'s a decimal too, which a
	 * program making none calls as the host test ({@link ClojureArms.Family#DECIMAL}'s
	 * alias, ahead of the host family's).
	 */
	private static final Map<String, String> HOST_ALIASES = Map.of("java.lang.Number",
			ClojureDecimalLowering.NUMBER_INSTANCE_P, "java.lang.CharSequence",
			ClojureInterfaces.CHAR_SEQUENCE_INSTANCE_P);

	/** {@code instance?}'s host arm ({@code clojure.lisp}). */
	static final String HOST_OBJECT_P = "RONTOLISP::%CLOJURE-HOST-OBJECT-P";

	/**
	 * How an arm reads the value: once, several times (a variable or a constant then), or
	 * as a family arm test, whose argument the strip requires to be a variable or a
	 * literal.
	 */
	private enum Use {

		ONCE, MANY, VARIABLE

	}

	/** One test of {@code instance?} over the value. */
	private record Arm(Use use, Function<LispVal, LispVal> test) {

	}

	/**
	 * The arms' disjunction as the {@code T}-or-false answer, the value bound to a
	 * variable unless every arm may read it as it is: a variable always, a constant where
	 * no family arm reads it, any form where one arm reads it once.
	 */
	private static LispVal armsAnswer(ClojureLowering ctx, List<Arm> arms, LispVal lowered,
			Function<LispVal, LispVal> answerOf) {
		boolean constant = isConstant(lowered);
		boolean variableArm = arms.stream().anyMatch(arm -> arm.use() == Use.VARIABLE);
		boolean once = arms.size() == 1 && arms.get(0).use() == Use.ONCE;
		boolean bind = !(lowered instanceof LispSymbol) && (variableArm || !(once || constant));
		LispVal value = bind ? ctx.freshTemp() : lowered;
		List<LispVal> tests = new ArrayList<>();
		for (Arm arm : arms) {
			tests.add(arm.test().apply(value));
		}
		LispVal answer = answerOf
			.apply(tests.size() == 1 ? tests.get(0) : ClojureLowerUtil.cons(ClojureLowerUtil.sym("or"), tests));
		if (!bind) {
			return answer;
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(value, lowered))), answer);
	}

	/**
	 * Whether a lowered value is a constant: an atom (a variable too) or a quoted datum.
	 */
	private static boolean isConstant(LispVal lowered) {
		return !(lowered instanceof LispCons) || lowered instanceof LispCons quote
				&& quote.car() instanceof LispSymbol head && head.name().equals("QUOTE");
	}

	/** The test of one kind of value over the value. */
	private static Arm kindArm(ClojureLowering ctx, ClojureValueClasses.Kind kind) {
		return switch (kind) {
			case STRING -> cl(Use.ONCE, "stringp");
			case CHAR -> cl(Use.ONCE, "characterp");
			case BOOLEAN -> new Arm(Use.MANY,
					v -> ClojureLowerUtil.list(ClojureLowerUtil.sym("or"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), v, ClojureLowering.TRUE_CONST),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), v, ctx.falseVariable)));
			case LONG -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-IS-INT");
			case BIGINT -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-IS-BIGINT");
			case DOUBLE -> cl(Use.ONCE, "floatp");
			case RATIO -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-IS-RATIO");
			case DECIMAL -> runtime(Use.VARIABLE, ClojureDecimalLowering.DECIMAL_P);
			case KEYWORD -> new Arm(Use.MANY, ClojureFilterLowering::keywordTest);
			case SYMBOL -> new Arm(Use.VARIABLE, v -> ClojureFnLowering.symbolTest(ctx, v));
			case VECTOR -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-IS-VECTOR");
			case MAP_ENTRY -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-ENTRY-P");
			case LIST -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-IS-LIST");
			case LAZY_SEQ -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-LAZY-P");
			case MAP -> cl(Use.ONCE, "hash-table-p");
			case SORTED_MAP -> new Arm(Use.VARIABLE, ClojureSortedLowering::sortedMapTest);
			case SET -> new Arm(Use.MANY, ClojureCollectionLowering::isSetForm);
			case SORTED_SET -> new Arm(Use.VARIABLE, ClojureSortedLowering::sortedSetTest);
			case FUNCTION -> cl(Use.ONCE, "functionp");
			case ATOM -> new Arm(Use.MANY,
					v -> ClojureLowerUtil.list(ClojureLowerUtil.sym("and"), ClojureStateLowering.isAtomForm(v),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("not"),
									ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-IS-VOLATILE"), v))));
			case VOLATILE -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-IS-VOLATILE");
			case VAR -> runtime(Use.ONCE, "RONTOLISP::%CLOJURE-VAR-P");
			case PATTERN -> new Arm(Use.ONCE, ClojureStringLowering::isPatternForm);
			case MATCHER -> new Arm(Use.ONCE, ClojureStringLowering::isMatcherForm);
			case NAMESPACE -> runtime(Use.VARIABLE, "RONTOLISP::%CLOJURE-NS-OBJECT-P");
			case READER_CONDITIONAL -> runtime(Use.VARIABLE, ClojurePredicateLowering.READER_COND_P);
			case TAGGED_LITERAL -> runtime(Use.VARIABLE, ClojurePredicateLowering.TAGGED_LITERAL_P);
			case DATE -> runtime(Use.VARIABLE, ClojurePredicateLowering.DATE_P);
			case TIMESTAMP -> runtime(Use.VARIABLE, ClojurePredicateLowering.TIMESTAMP_P);
			case CALENDAR -> runtime(Use.VARIABLE, ClojurePredicateLowering.CALENDAR_P);
			case UUID -> runtime(Use.VARIABLE, ClojurePredicateLowering.UUID_P);
			case RECORD -> new Arm(Use.MANY, ClojureProtocolLowering::isRecordForm);
			case DEFTYPE -> new Arm(Use.MANY, ClojureProtocolLowering::isDeftypeForm);
			case REIFY -> new Arm(Use.MANY, ClojureProtocolLowering::isReifyForm);
			case TRANSIENT_VECTOR -> runtime(Use.VARIABLE, ClojureTransientLowering.VECTOR_P);
			case TRANSIENT_MAP -> runtime(Use.VARIABLE, ClojureTransientLowering.MAP_P);
			case TRANSIENT_SET -> runtime(Use.VARIABLE, ClojureTransientLowering.SET_P);
			case DELAY -> runtime(Use.VARIABLE, ClojureLazyLowering.DELAY_P);
		};
	}

	private static Arm cl(Use use, String predicate) {
		return new Arm(use, v -> ClojureLowerUtil.list(ClojureLowerUtil.sym(predicate), v));
	}

	private static Arm runtime(Use use, String function) {
		return new Arm(use, v -> ClojureLowerUtil.list(new LispSymbol(function), v));
	}

	/**
	 * A stream whose class is one of the classes: any stream when they are every class
	 * {@code %clojure-stream-class} answers, else the stream's class among them. A family
	 * arm a program making no stream sheds ({@link ClojureArms.Family#STREAM}).
	 */
	private static Arm streamArm(List<String> classes) {
		if (classes.size() == ClojureValueClasses.STREAM_CLASSES.size()) {
			return runtime(Use.VARIABLE, ClojureInteropLowering.STREAM_P);
		}
		return new Arm(Use.VARIABLE,
				v -> ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(new LispSymbol(ClojureInteropLowering.STREAM_P), v),
						ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-CHAIN-HAS"),
								ClojureThrowables.quoted(classes),
								ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-STREAM-CLASS"), v))));
	}

	/**
	 * {@code instance?} of a throwable class: whether the value is an exception or a
	 * runtime error whose class is the class or a subclass of it (the class {@code class}
	 * answers), or a host {@code Throwable} of it.
	 */
	private static LispVal throwableInstance(ClojureLowering ctx, List<String> chain, LispVal lowered) {
		ctx.readsExceptionParts = true;
		ctx.recordChain(chain);
		return ClojureLowerUtil.list(new LispSymbol(INSTANCE_OF), lowered, ClojureThrowables.quoted(chain));
	}

	/** The arm test of an exception or a runtime error ({@code clojure.lisp}). */
	static final String EXCEPTION_P = "RONTOLISP::%CLOJURE-EXCEPTION-P";

	/**
	 * The var family's test of a var ({@code clojure.lisp}): what {@code class} answers
	 * {@code clojure.lang.Var} for, where a var's wrapper would read as a list.
	 */
	static final String VAR_VALUE_P = "RONTOLISP::%CLOJURE-VAR-VALUE-P";

	/** The class of an exception or a runtime error, as a keyword. */
	static final String EXCEPTION_CLASS = "RONTOLISP::%CLOJURE-EXCEPTION-CLASS";

	/** {@code instance?} of a throwable class: the value and the class's chain. */
	static final String INSTANCE_OF = "RONTOLISP::%CLOJURE-INSTANCE-OF";

	/**
	 * The {@code cond} branches answering the class keyword of an instant or a UUID, the
	 * oracle's class's name ({@code :java.util.Date}): arms a program making neither
	 * sheds ({@link ClojureArms.Family#INSTANT}, {@link ClojureArms.Family#UUID}). Ahead
	 * of the list's branch, which a tagged wrapper's cons would otherwise take.
	 * @param one the variable holding the value
	 * @return the branches
	 */
	static List<LispVal> timeValueClassBranches(LispSymbol one) {
		return List.of(
				ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojurePredicateLowering.INSTANT_P), one),
						ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-INSTANT-CLASS"), one)),
				ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojurePredicateLowering.UUID_P), one),
						ClojureCollectionLowering.keywordForm("java.util.UUID")));
	}

	/**
	 * What a form in a {@code defmulti}'s dispatch function hands the dispatch value,
	 * which decides what a {@code class} call answers there ({@link #classForm}).
	 */
	enum Role {

		/** Nothing the dispatcher reads: an argument, an init, a test. */
		NONE,
		/** The dispatch value, or an element of a vector or a sequence that is. */
		ANSWER,
		/** A function whose answer is one of those. */
		FUNCTION

	}

	/**
	 * The arguments a call hands a role, which are no part of it otherwise: each by
	 * identity, since two data may spell the same.
	 *
	 * @param role their role
	 * @param data the arguments
	 */
	record Handed(Role role, List<LispVal> data) {

		static Handed function(LispVal datum) {
			return new Handed(Role.FUNCTION, List.of(datum));
		}

		Role roleOf(LispVal form) {
			return this.data.stream().anyMatch(datum -> datum == form) ? this.role : Role.NONE;
		}

	}

	/**
	 * What a core call standing in a role hands its arguments, or null: the calls a
	 * dispatch function builds its value with -- a vector or a sequence of its arguments
	 * or of a function's answers, a function made of others. An argument of any other
	 * call, and a {@code class} called anywhere else, holds a class value, which the
	 * dispatcher reads as its tag.
	 * @param role the call's role
	 * @param name the core name
	 * @param items the call
	 * @return the handed arguments, or null
	 */
	static @Nullable Handed handedBy(Role role, String name, List<LispVal> items) {
		if (role == Role.NONE || items.size() < 2) {
			return null;
		}
		List<LispVal> all = items.subList(1, items.size());
		List<LispVal> first = items.subList(1, 2);
		if (role == Role.ANSWER) {
			return switch (name) {
				case "vector", "list" -> new Handed(Role.ANSWER, all);
				case "vec", "seq", "doall" -> new Handed(Role.ANSWER, first);
				case "map", "mapv" -> new Handed(Role.FUNCTION, first);
				default -> null;
			};
		}
		return switch (name) {
			case "juxt", "some-fn" -> new Handed(Role.FUNCTION, all);
			case "comp", "partial", "memoize", "fnil" -> new Handed(Role.FUNCTION, first);
			default -> null;
		};
	}

	/**
	 * {@code class}: the value's class value ({@link #CLASS_OF} over its dispatch tag,
	 * {@link #classTagForm}): the host's {@code java.lang.Class} where the program
	 * reaches the host, its {@code (:C%CLASS name)} designator elsewhere, the oracle's
	 * class's name either way; nil for nil. Where the answer is the dispatch value of a
	 * {@code defmulti} or an element of it ({@link Role#ANSWER}) it is the tag itself,
	 * which the method table is keyed by, so a multimethod on {@code class} makes no
	 * class value; the program sees it there only through the methods it selects.
	 */
	static LispVal classForm(ClojureLowering ctx, LispVal lowered) {
		return classForm(ctx, lowered, ctx.dispatchRole == Role.ANSWER);
	}

	private static LispVal classForm(ClojureLowering ctx, LispVal lowered, boolean tag) {
		if (tag) {
			return classTagForm(ctx, lowered, true);
		}
		// a class value: the hierarchy readers answer class values too
		ctx.classObjects = true;
		LispSymbol one = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(one, lowered))),
				ClojureLowerUtil.list(new LispSymbol(CLASS_OF), classTagForm(ctx, one, false), one));
	}

	/**
	 * {@code class}'s answer as a tag: the kind keyword the method tables are keyed by (a
	 * kind the oracle gives several classes one keyword), a class keyword for a class of
	 * no kind, a record's or deftype's designator, a host object's class. A value of no
	 * Clojure kind answers its host class when it is a host object (interpreter and JVM),
	 * else the refusal.
	 * @param ctx the hub
	 * @param lowered the lowered value
	 * @param dispatched whether the dispatcher reads the answer: nil answers nil itself
	 * there, which its null test maps onto the nil method's marker while a {@code :nil}
	 * keyword keeps its row, like the oracle
	 */
	private static LispVal classTagForm(ClojureLowering ctx, LispVal lowered, boolean dispatched) {
		LispSymbol one = ctx.freshTemp();
		List<LispVal> branches = new ArrayList<>();
		// a record, deftype or reify answers its tag: its class value, which prints as
		// the oracle's class and is one object per name
		branches.add(ClojureLowerUtil.list(ClojureProtocolLowering.isRecordForm(one),
				ClojureProtocolLowering.typedTagOf(one)));
		branches.add(ClojureLowerUtil.list(ClojureProtocolLowering.isDeftypeForm(one),
				ClojureProtocolLowering.typedTagOf(one)));
		branches.add(ClojureLowerUtil.list(ClojureProtocolLowering.isReifyForm(one),
				ClojureProtocolLowering.typedTagOf(one)));
		// a clojure.java.io value -- a File, a URL, a byte stream, a stream the
		// namespace made over one -- answers its class's keyword: an arm a program making
		// none sheds (ClojureArms.Family.IO)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureIoLowering.IO_P), one),
				ClojureLowerUtil.list(new LispSymbol(ClojureIoLowering.CLASS_KEY), one)));
		// a byte array answers its class's keyword, :[B (its wrapper is a cons): an arm a
		// program making none sheds (ClojureArms.Family.BYTES)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureBytesLowering.BYTES_P), one),
				ClojureCollectionLowering.keywordForm(ClojureBytesLowering.CLASS_NAME)));
		// a transient answers its class's keyword (its wrapper is a cons): an arm a
		// program making none sheds (ClojureArms.Family.TRANSIENT)
		branches
			.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureTransientLowering.TRANSIENT_P), one),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureCollectionLowering.KEYWORD_TAG,
							ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-TRANSIENT-CLASS-NAME"), one))));
		// a delay answers its class's keyword (its wrapper is a cons): an arm a program
		// making none sheds (ClojureArms.Family.DELAY)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureLazyLowering.DELAY_P), one),
				ClojureCollectionLowering.keywordForm("clojure.lang.Delay")));
		// an unbound var's root answers its class's keyword (its marker is a cons): an
		// arm a program making none sheds (ClojureArms.Family.UNBOUND)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-UNBOUND-P"), one),
				ClojureCollectionLowering.keywordForm("clojure.lang.Var$Unbound")));
		// a var answers its class value (its wrapper is a cons), which a method row of
		// clojure.lang.Var is stored under: an arm a program making none sheds
		// (ClojureArms.Family.VAR)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(VAR_VALUE_P), one),
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-VAR-CLASS"))));
		// a decimal or a math context answers its class's keyword (its wrapper is a
		// cons): an arm a program making neither sheds (ClojureArms.Family.DECIMAL)
		branches
			.add(ClojureLowerUtil.list(ClojureDecimalLowering.classTest(one), ClojureDecimalLowering.classKey(one)));
		// a stream answers the host class its printer names, as a keyword like every
		// kind: an arm a program making no stream sheds (ClojureArms.Family.STREAM)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureInteropLowering.STREAM_P), one),
				streamClassKeyword(one)));
		// a line-numbering reader, a Gray stream, answers its class's keyword: an arm a
		// program building none sheds (ClojureArms.Family.LINE_READER)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureIoLowering.LINE_READER_P), one),
				streamClassKeyword(one)));
		// a namespace answers its class's keyword: an arm a program making no namespace
		// sheds (ClojureArms.Family.NAMESPACE)
		branches
			.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-NS-OBJECT-P"), one),
					ClojureCollectionLowering.keywordForm("clojure.lang.Namespace")));
		// a reader conditional or tagged literal answers its class's keyword: an arm a
		// program making neither sheds (ClojureArms.Family.READER_VALUE)
		branches.add(ClojureLowerUtil.list(
				ClojureLowerUtil.list(new LispSymbol(ClojurePredicateLowering.READER_VALUE_P), one),
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-READER-VALUE-CLASS"), one)));
		branches.addAll(timeValueClassBranches(one));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), one),
				dispatched ? ClojureLowering.NIL_CONST : ClojureCollectionLowering.keywordForm("nil")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), one, ctx.falseVariable),
				ClojureCollectionLowering.keywordForm("boolean")));
		branches.add(ClojureLowerUtil.list(
				ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), one, ClojureLowering.TRUE_CONST),
				ClojureCollectionLowering.keywordForm("boolean")));
		branches.add(ClojureLowerUtil.list(ClojureFilterLowering.keywordTest(one),
				ClojureCollectionLowering.keywordForm("keyword")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("symbolp"), one),
				ClojureCollectionLowering.keywordForm("symbol")));
		// a symbol carrying metadata (its wrapper is a cons): an arm a program making
		// none sheds (ClojureArms.Family.SYMBOL_META)
		branches
			.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureCoreLowering.META_SYMBOL_P), one),
					ClojureCollectionLowering.keywordForm("symbol")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("characterp"), one),
				ClojureCollectionLowering.keywordForm("char")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("stringp"), one),
				ClojureCollectionLowering.keywordForm("string")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("numberp"), one),
				ClojureLowerUtil.list(new LispSymbol(NUMBER_CLASS), one)));
		branches.add(ClojureLowerUtil.list(ClojureCollectionLowering.isSetForm(one),
				ClojureCollectionLowering.keywordForm("set")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("hash-table-p"), one),
				ClojureCollectionLowering.keywordForm("map")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("vectorp"), one),
				ClojureCollectionLowering.keywordForm("vector")));
		branches.add(ClojureLowerUtil.list(ClojureStringLowering.isPatternForm(one),
				ClojureCollectionLowering.keywordForm("pattern")));
		branches.add(ClojureLowerUtil.list(ClojureStringLowering.isMatcherForm(one),
				ClojureCollectionLowering.keywordForm("matcher")));
		// a sorted map or set is a map or set to class (its wrapper is a cons): an arm a
		// program building no sorted collection sheds
		branches.add(ClojureLowerUtil.list(ClojureSortedLowering.sortedMapTest(one),
				ClojureCollectionLowering.keywordForm("map")));
		branches.add(ClojureLowerUtil.list(ClojureSortedLowering.sortedSetTest(one),
				ClojureCollectionLowering.keywordForm("set")));
		// a class designator is a java.lang.Class, whose designator the library makes
		// (its wrapper is a cons; spelled here, the designator would make the family a
		// program calling class builds): an arm a program making none sheds
		// (ClojureArms.Family.CLASS_DESIGNATOR)
		branches.add(ClojureLowerUtil.list(
				ClojureLowerUtil.list(new LispSymbol(ClojurePredicateLowering.CLASS_DESIGNATOR_P), one),
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-DESIGNATOR-CLASS"))));
		// a volatile is an atom's cell with a second slot, and answers its class's
		// keyword: an arm a program making none sheds (ClojureArms.Family.VOLATILE)
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureStateLowering.VOLATILE_P), one),
				ClojureCollectionLowering.keywordForm("clojure.lang.Volatile")));
		// an atom is a cons: ahead of the list's branch
		branches.add(ClojureLowerUtil.list(ClojureStateLowering.isAtomForm(one),
				ClojureCollectionLowering.keywordForm("atom")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"), one),
				ClojureCollectionLowering.keywordForm("list")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("functionp"), one),
				ClojureCollectionLowering.keywordForm("function")));
		// an exception or a runtime error answers its class: an arm a program that can
		// hold none sheds (ClojureArms.Family.EXCEPTION)
		ctx.readsConditionClass = true;
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(EXCEPTION_P), one),
				ClojureLowerUtil.list(new LispSymbol(EXCEPTION_CLASS), one)));
		// anything else: a host object's class on the interpreter and the JVM, else the
		// refusal (clojure.lisp; a program without java: gets the refusal alone)
		branches.add(ClojureLowerUtil.list(ClojureLowering.TRUE_CONST,
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-HOST-CLASS"), one)));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(one, lowered))),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("cond"), branches));
	}

	/**
	 * The keyword of a number's class ({@code clojure.lisp}): {@code :java.lang.Long},
	 * {@code :clojure.lang.BigInt} past a long, {@code :java.lang.Double} or
	 * {@code :clojure.lang.Ratio}, so a {@code Long} method and a {@code Double} one are
	 * two rows, like the oracle's two classes.
	 */
	static final String NUMBER_CLASS = "RONTOLISP::%CLOJURE-NUMBER-CLASS";

	/** The keyword of the host class a stream's printer names ({@code clojure.lisp}). */
	static LispVal streamClassKeyword(LispVal stream) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureCollectionLowering.KEYWORD_TAG,
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-STREAM-CLASS"), stream));
	}

	/**
	 * {@code .getClass} over the call any other receiver takes: an exception or a runtime
	 * error, and a stream, answer the keyword {@code class} answers -- arms a program
	 * that can hold none of the kind sheds ({@link ClojureArms.Family#EXCEPTION},
	 * {@link ClojureArms.Family#STREAM}), so the exception reader travels only where a
	 * condition can reach the call. A receiver of a known class takes only its own kind's
	 * arm.
	 * @param ctx the hub
	 * @param recv the bound receiver
	 * @param knownClass the receiver's known host class, or null
	 * @param call the call for any other receiver
	 * @return the form
	 */
	static LispVal getClassForm(ClojureLowering ctx, LispSymbol recv, @Nullable String knownClass, LispVal call) {
		LispVal out = call;
		if (!ctx.hostTarget && knownClass == null) {
			// where no host is, a number's or a character's class is the one class
			// answers (datascript's (.isArray (.getClass x)) over every value), never
			// the host call
			out = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("or"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("numberp"), recv),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("characterp"), recv)),
					classForm(ctx, recv), out);
		}
		if (knownClass == null || ClojureClassBases.isStreamClass(knownClass)) {
			out = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(new LispSymbol(ClojureInteropLowering.STREAM_P), recv),
					ClojureLowerUtil.list(new LispSymbol(CLASS_OF), streamClassKeyword(recv), recv), out);
		}
		if (knownClass == null || ClojureThrowables.chainOf(knownClass) != null) {
			ctx.readsConditionClass = true;
			out = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(new LispSymbol(EXCEPTION_P), recv),
					ClojureLowerUtil.list(new LispSymbol(CLASS_OF),
							ClojureLowerUtil.list(new LispSymbol(EXCEPTION_CLASS), recv), recv),
					out);
		}
		return out;
	}

	/** {@code class} as a value: a one-argument lambda over the same read. */
	static LispVal classValue(ClojureLowering ctx) {
		LispSymbol one = new LispSymbol(ClojureLowering.mangle("class-one"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(one),
				classForm(ctx, one, ctx.dispatchRole == Role.FUNCTION));
	}

	/**
	 * {@code type}: the logically true {@code :type} entry of the value's metadata
	 * ({@code rontolisp::%clojure-type-tag}), else what {@code class} answers, like the
	 * oracle's {@code (or (get (meta x) :type) (class x))}. A schema registry's lookup
	 * falls through to {@code (type x)} on a miss, which a class value misses like the
	 * oracle's (malli's {@code class-schemas} keys {@code Pattern}'s), so an unregistered
	 * value refuses with {@code :malli.core/invalid-schema}. The class is a tag where
	 * {@code class}'s answer is one.
	 */
	static LispVal typeForm(ClojureLowering ctx, LispVal lowered) {
		return typeForm(ctx, lowered, ctx.dispatchRole == Role.ANSWER);
	}

	private static LispVal typeForm(ClojureLowering ctx, LispVal lowered, boolean classTag) {
		LispSymbol one = ctx.freshTemp();
		LispSymbol tag = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(one, lowered),
						ClojureLowerUtil.list(tag, ClojureLowerUtil.list(new LispSymbol(TYPE_TAG), one))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), tag, tag, classForm(ctx, one, classTag)));
	}

	/** {@code type} as a value: a one-argument lambda over the same read. */
	static LispVal typeValue(ClojureLowering ctx) {
		LispSymbol one = new LispSymbol(ClojureLowering.mangle("type-one"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(one),
				typeForm(ctx, one, ctx.dispatchRole == Role.FUNCTION));
	}

	/** The logically true {@code :type} entry of a value's metadata, else nil. */
	static final String TYPE_TAG = "RONTOLISP::%CLOJURE-TYPE-TAG";

	/**
	 * {@code class}'s answer from a value's dispatch tag ({@code clojure.lisp}): the
	 * class value of the class the tag's values have.
	 */
	static final String CLASS_OF = "RONTOLISP::%CLOJURE-CLASS-OF";

	/**
	 * A run-time dispatch value as the method tables key it ({@code clojure.lisp}): a
	 * class value of a kind's class (a host class or a designator) its kind keyword, any
	 * other value itself. A view of {@link ClojureArms.Family#CLASS_DESIGNATOR}: a
	 * program making no class value folds it to the value.
	 */
	static final String DISPATCH_KIND = "RONTOLISP::%CLOJURE-DISPATCH-KIND";

	/**
	 * A class value as the tag {@code class} answers in a dispatch function, a kind's or
	 * its name's keyword, anything else itself ({@code clojure.lisp}).
	 */
	static final String CLASS_TAG = "RONTOLISP::%CLOJURE-CLASS-TAG";

	/**
	 * {@link #CLASS_TAG} of a dispatch value and of each element of the vector or the
	 * sequence it is ({@code clojure.lisp}): what a row's class spellings are stored as.
	 * A view of {@link ClojureArms.Family#CLASS_KEY}, like {@link #ROW_KEY} and
	 * {@link #SPELLED_CLASS}.
	 */
	static final String CLASS_TAGS = "RONTOLISP::%CLOJURE-CLASS-TAGS";

	/**
	 * The key a method table stores a computed dispatch value's row under
	 * ({@code clojure.lisp}): {@link #CLASS_TAGS}, noting the value for {@code methods}.
	 */
	static final String ROW_KEY = "RONTOLISP::%CLOJURE-ROW-KEY";

	/**
	 * A run-time dispatch value as a method-table key ({@code clojure.lisp}): nil onto
	 * the {@code (:C%NIL)} marker the dispatcher maps a true nil to, else
	 * {@link #CLASS_TAGS}.
	 */
	static final String VALUE_KEY = "RONTOLISP::%CLOJURE-METHOD-KEY";

	/**
	 * A class spelled beside a computed element of a dispatch vector
	 * ({@code clojure.lisp}): its class value, which {@link #ROW_KEY} reads back as the
	 * tag and {@code methods} answers.
	 */
	static final String SPELLED_CLASS = "RONTOLISP::%CLOJURE-SPELLED-CLASS";

	// IO entry points: spit/slurp/line-seq over the eval IO layer (plus the
	// clojure.java.io/reader constructor and the line-seq reader arity)

	/**
	 * The host spellings a {@code defmethod} dispatch value may name, to the
	 * {@code class}-keyword the dispatcher actually produces for them. The table mirrors
	 * {@code class} (and {@code extend-protocol} targets): every collection spelling
	 * merges into its kind, the classes {@code class} answers for a kind's values
	 * ({@code PersistentVector}, {@code PersistentArrayMap} ...) too. A number's class is
	 * no kind: {@code class} answers its own name's keyword, a chained class
	 * ({@link ClojureClassBases#NUMBER_SUPERS}).
	 */
	static final Map<String, String> DISPATCH_CLASS_KEYWORDS = Map.ofEntries(Map.entry("String", "string"),
			Map.entry("CharSequence", "string"), Map.entry("Boolean", "boolean"), Map.entry("Keyword", "keyword"),
			Map.entry("Symbol", "symbol"), Map.entry("Character", "char"), Map.entry("Char", "char"),
			Map.entry("Map", "map"), Map.entry("IPersistentMap", "map"), Map.entry("Vector", "vector"),
			Map.entry("IPersistentVector", "vector"), Map.entry("Set", "set"), Map.entry("IPersistentSet", "set"),
			Map.entry("List", "list"), Map.entry("Seq", "list"), Map.entry("Sequential", "list"),
			Map.entry("Collection", "list"), Map.entry("IPersistentList", "list"),
			Map.entry("IPersistentCollection", "list"), Map.entry("Fn", "function"), Map.entry("IFn", "function"),
			Map.entry("Function", "function"), Map.entry("Atom", "atom"), Map.entry("PersistentVector", "vector"),
			Map.entry("PersistentArrayMap", "map"), Map.entry("PersistentHashMap", "map"),
			Map.entry("PersistentTreeMap", "map"), Map.entry("PersistentHashSet", "set"),
			Map.entry("PersistentTreeSet", "set"), Map.entry("PersistentList", "list"), Map.entry("LazySeq", "list"),
			Map.entry("AFunction", "function"));

	/**
	 * Whether the dispatch datum is the nil spelling: the symbol the reader answers for
	 * {@code nil}, or the empty list (which is nil too). A nil method stores under the
	 * {@code (:C%NIL)} marker (see {@link #nilMarkerForm}), so the corpus's both shapes
	 * ({@code my-print} over {@code class}, {@code my-class} over {@code identity}) share
	 * the one definition while a literal {@code :nil} keyword keeps its own row.
	 */
	static boolean isNilDatum(LispVal datum) {
		return datum instanceof LispNil || (datum instanceof LispSymbol s && s.name().equals("nil"));
	}

	/**
	 * Whether the name spells {@code Object}: dotted, imported, or {@code java.lang}, a
	 * record or deftype of that name aside (which keeps its tag). An {@code Object}
	 * method matches every dispatch value, like the oracle's, so it lives in the
	 * multimethod's {@code %object} global beside its table row: the dispatcher tries it
	 * past the hierarchy search but ahead of the default, which it always beats.
	 */
	static boolean isObjectClassName(ClojureLowering ctx, String name) {
		return ctx.typeKeyOf(name) == null
				&& ClojureNamespaceLowering.resolveClass(ctx, name).equals("java.lang.Object");
	}

	/**
	 * A class spelling to the keyword the {@code class} dispatcher produces for it, or
	 * null when the name is no class spelling at all (so the caller lowers it as usual --
	 * a var holding the dispatch value, like the oracle's evaluated position). Record and
	 * deftype names answer their tags; dotted, imported and {@code java.lang} spellings
	 * resolve through {@link #resolveClass} first, so {@code java.util.Map} and
	 * {@code clojure.lang.IPersistentVector} map like their simple names, and a throwable
	 * or stream class answers its own name ({@link #classKey}). Any other class is null
	 * too: it lowers to its class object, which {@code class} answers for a host object
	 * of it and the hierarchy walks through Java inheritance, like {@link #hierarchyArg}.
	 */
	static @Nullable LispVal dispatchClassKey(ClojureLowering ctx, String name) {
		if (ctx.typeDefOf(name) == null && isObjectClassName(ctx, name)) {
			return ClojureCollectionLowering.keywordForm("object");
		}
		if (!ClojureNamespaceLowering.isClasslike(ctx, name) && ctx.typeDefOf(name) == null) {
			return null;
		}
		return classKey(ctx, name);
	}

	/**
	 * A class spelling to the keyword {@code class} answers for its values, or null when
	 * the spelling maps to none: a record or deftype name its tag, a core class its kind,
	 * a throwable or stream class its own name -- the keyword {@code class} answers for
	 * an exception or a stream -- with its chain recorded ({@link #chainedClassKey}).
	 */
	static @Nullable LispVal classKey(ClojureLowering ctx, String name) {
		ClojureLowering.TypeDef type = ctx.typeDefOf(name);
		if (type != null) {
			return ClojureProtocolLowering.typeTagForm(ctx, type);
		}
		String fqn = ClojureProtocolLowering.walkedName(ctx, name);
		String kind = ClojureValueClasses.kindOfClass(fqn);
		if (kind != null) {
			ctx.noteSpelledKind(kind);
			return ClojureCollectionLowering.keywordForm(kind);
		}
		return chainedClassKey(ctx, fqn);
	}

	/**
	 * A class name to its keyword when a value's class keyword may walk to it -- a
	 * throwable, a stream class, an interface among their supers, {@code Object}
	 * ({@link ClojureClassBases#isChained}) -- recording its row and those of the classes
	 * a value may have without the program naming them
	 * ({@link ClojureLowering#recordSpelledClass}); null for any other class.
	 */
	static @Nullable LispVal chainedClassKey(ClojureLowering ctx, String fqn) {
		if (!ClojureClassBases.isTabled(fqn)) {
			return null;
		}
		ctx.recordSpelledClass(fqn);
		return ClojureCollectionLowering.keywordForm(fqn);
	}

	/**
	 * An argument of {@code isa?}, {@code derive}, {@code underive}, {@code parents},
	 * {@code ancestors} or {@code descendants}: a class spelling (no local or var of that
	 * name) is the keyword {@code class} answers for its values ({@link #classKey}), like
	 * a dispatch value, and {@code Object} the keyword every class keyword walks to; the
	 * hierarchy then reads the class rows. Anything else lowers as usual, a class that
	 * maps to no keyword included.
	 */
	static LispVal hierarchyArg(ClojureLowering ctx, LispVal datum) {
		return hierarchyArg(ctx, datum, (key, name) -> key);
	}

	/**
	 * {@link #hierarchyArg(ClojureLowering, LispVal)}, with the key of a class that is no
	 * program type's read by {@code spelled} beside the class's name.
	 */
	static LispVal hierarchyArg(ClojureLowering ctx, LispVal datum, BiFunction<LispVal, String, LispVal> spelled) {
		if (datum instanceof LispSymbol s && !s.name().startsWith(":") && !ctx.isLocal(s.name())
				&& ctx.lookupVar(s.name()) == null
				&& (ClojureNamespaceLowering.isClasslike(ctx, s.name()) || ctx.typeDefOf(s.name()) != null)) {
			LispVal key = isObjectClassName(ctx, s.name()) ? chainedClassKey(ctx, ClojureClassBases.OBJECT)
					: classKey(ctx, s.name());
			if (key != null) {
				ctx.usedClassChains = true;
				return ctx.typeDefOf(s.name()) != null ? key
						: spelled.apply(key, ClojureNamespaceLowering.resolveClass(ctx, s.name()));
			}
		}
		return ctx.lower(datum);
	}

	/**
	 * A {@code defmethod} (or {@code remove-method}, {@code get-method},
	 * {@code prefer-method}) dispatch value lowered to its table key: {@code nil} onto
	 * the {@code (:C%NIL)} marker (the dispatcher maps a true nil onto it, so no table
	 * ever keys on nil, and a literal {@code :nil} keyword keeps its keyword row), class
	 * spellings onto the keyword the {@code class} dispatcher produces,
	 * {@code ::}-keywords resolved like anywhere else, and literal vectors element by
	 * element (the corpus's {@code [Number]} and {@code [Map Number]} pairs, whose
	 * element-wise derivation the hierarchy search already runs). Anything else lowers as
	 * usual, so plain keywords and values keep their exact shapes.
	 */
	static LispVal dispatchKeyForm(ClojureLowering ctx, LispVal datum) {
		if (isNilDatum(datum)) {
			return ClojureCollectionLowering.nilMarkerForm();
		}
		return dispatchElementForm(ctx, datum);
	}

	/**
	 * The key the row of a {@code remove-method} or {@code prefer-method} dispatch value
	 * is stored under: {@link #dispatchKeyForm}, a class value a computed one holds as
	 * its tag ({@link #CLASS_TAGS}).
	 */
	static LispVal storedKeyForm(ClojureLowering ctx, LispVal datum) {
		LispVal key = dispatchKeyForm(ctx, datum);
		return mayHoldClassValue(ctx, datum, key) ? ClojureLowerUtil.list(new LispSymbol(VALUE_KEY), key) : key;
	}

	private static boolean mayHoldClassValue(ClojureLowering ctx, LispVal datum, LispVal lowered) {
		return isComputedKey(ctx, datum)
				&& ClojureCollectionLowering.KeyKind.of(lowered) == ClojureCollectionLowering.KeyKind.COMPUTED;
	}

	/**
	 * A literal vector's element lowered: the table-key shape, except that a nil element
	 * is nil itself, what a run-time vector holds -- the marker stands for a whole
	 * dispatch value only. Nested vectors recurse here.
	 */
	private static LispVal dispatchElementForm(ClojureLowering ctx, LispVal datum) {
		return dispatchElementForm(ctx, datum, false);
	}

	/**
	 * {@link #dispatchElementForm(ClojureLowering, LispVal)}, with {@code noted} for the
	 * key of a row {@link #ROW_KEY} notes: a class spelled there is its class value
	 * ({@link #SPELLED_CLASS}).
	 */
	private static LispVal dispatchElementForm(ClojureLowering ctx, LispVal datum, boolean noted) {
		if (isNilDatum(datum)) {
			return ClojureLowering.NIL_CONST;
		}
		if (datum instanceof LispSymbol s) {
			String name = s.name();
			if (name.startsWith(":")) {
				return ClojureCollectionLowering
					.keywordForm(ClojureCollectionLowering.resolveKeywordSpelling(ctx, name));
			}
			if (ctx.typeDefOf(name) == null && isObjectClassName(ctx, name)) {
				// in a dispatch vector Object is the class every class value isa,
				// which the whole-value dispatch value leaves to the object fallback
				ctx.recordSpelledClass(ClojureClassBases.OBJECT);
				return spelledClass(ClojureCollectionLowering.keywordForm(ClojureClassBases.OBJECT),
						ClojureClassBases.OBJECT, noted);
			}
			LispVal cls = dispatchClassKey(ctx, name);
			if (cls != null) {
				return spelledClass(cls, ClojureNamespaceLowering.resolveClass(ctx, name),
						noted && ctx.typeDefOf(name) == null);
			}
			if (!ctx.isLocal(name) && ctx.lookupVar(name) == null && ClojureNamespaceLowering.isClasslike(ctx, name)) {
				// a class no keyword stands for keys its row by its class value
				// (clojure.lang.ISeq): the keyword class answers for a value reaches
				// the row through the class rows, like isa? of it
				ctx.usedClassChains = true;
				ctx.allClassRows = true;
			}
			return ctx.lower(datum);
		}
		List<LispVal> parts = ClojureLowerUtil.items(datum);
		if (parts != null && !parts.isEmpty() && parts.get(0) == ClojureReader.VECTOR) {
			List<LispVal> out = new ArrayList<>();
			out.add(ClojureLowerUtil.sym("vector"));
			for (int i = 1; i < parts.size(); i++) {
				out.add(dispatchElementForm(ctx, parts.get(i), noted));
			}
			return ClojureLowerUtil.list(out);
		}
		return ctx.lower(datum);
	}

	private static LispVal spelledClass(LispVal tag, String name, boolean noted) {
		return noted ? ClojureLowerUtil.list(new LispSymbol(SPELLED_CLASS), tag, LispString.literal(name)) : tag;
	}

	/**
	 * Notes what the row of a {@code defmethod} may hold that a dispatch value spells
	 * otherwise ({@link ClojureLowering#meetsClassValues}): a kind's class in a vector,
	 * as its tag, or what a computed dispatch value answers.
	 * @param ctx the hub
	 * @param key the multimethod's var key
	 * @param datum the dispatch value
	 */
	private static void noteRow(ClojureLowering ctx, String key, LispVal datum) {
		if (isComputedKey(ctx, datum)) {
			ctx.computedRows = true;
		}
		if (isVector(datum) && holdsClassSpelling(ctx, datum)) {
			ctx.kindElementRows.add(key);
		}
	}

	private static boolean holdsClassSpelling(ClojureLowering ctx, LispVal datum) {
		if (isVector(datum)) {
			return ClojureLowerUtil.items(datum, List.of())
				.stream()
				.skip(1)
				.anyMatch(element -> holdsClassSpelling(ctx, element));
		}
		return datum instanceof LispSymbol s && ctx.typeDefOf(s.name()) == null && !isVariable(ctx, s.name())
				&& ClojureNamespaceLowering.isClasslike(ctx, s.name());
	}

	private static boolean isVariable(ClojureLowering ctx, String name) {
		return ctx.isLocal(name) || ctx.varNamed(name) != null;
	}

	/**
	 * Whether a dispatch value, or an element of its literal vector, is read when the
	 * program runs: a local, a var, a call.
	 */
	static boolean isComputedKey(ClojureLowering ctx, LispVal datum) {
		LispVal bare = ClojureLowerUtil.stripMeta(datum);
		if (bare instanceof LispSymbol s) {
			return !isConstant(s) && ctx.typeDefOf(s.name()) == null
					&& (isVariable(ctx, s.name()) || !ClojureNamespaceLowering.isClasslike(ctx, s.name()));
		}
		List<LispVal> parts = ClojureLowerUtil.items(bare, List.of());
		if (isVector(bare)) {
			return parts.stream().skip(1).anyMatch(element -> isComputedKey(ctx, element));
		}
		return !parts.isEmpty() && !(parts.get(0) instanceof LispSymbol head
				&& (LITERAL_HEADS.contains(head.name()) || head.name().equals("quote")));
	}

	/** Whether a symbol spells a literal: a keyword, {@code nil} or a boolean. */
	private static boolean isConstant(LispSymbol symbol) {
		return symbol.name().startsWith(":") || isNilDatum(symbol) || symbol.name().equals("true")
				|| symbol.name().equals("false");
	}

	private static boolean isVector(LispVal datum) {
		List<LispVal> parts = ClojureLowerUtil.items(datum);
		return parts != null && !parts.isEmpty() && parts.get(0) == ClojureReader.VECTOR;
	}

	/**
	 * Whether every class in a dispatch function's answer is a tag, as the dispatch
	 * lowering makes a {@code class} call's: each body of the {@code fn} ends in a
	 * literal, a {@code class} or {@code type} call, or a vector of those.
	 */
	private static boolean handsTags(ClojureLowering ctx, LispVal datum) {
		List<LispVal> parts = ClojureLowerUtil.items(datum, List.of());
		if (parts.isEmpty() || !isFnHead(ctx, parts.get(0))) {
			return false;
		}
		int at = parts.size() > 1 && parts.get(1) instanceof LispSymbol ? 2 : 1;
		if (at < parts.size() && isVector(parts.get(at))) {
			return isTags(ctx, parts.get(parts.size() - 1));
		}
		return parts.stream().skip(at).allMatch(clause -> {
			List<LispVal> body = ClojureLowerUtil.items(clause, List.of());
			return !body.isEmpty() && isTags(ctx, body.get(body.size() - 1));
		});
	}

	private static boolean isTags(ClojureLowering ctx, LispVal answer) {
		if (answer instanceof LispSymbol s) {
			return isConstant(s);
		}
		List<LispVal> parts = ClojureLowerUtil.items(answer, List.of());
		if (parts.isEmpty()) {
			return true;
		}
		if (isVector(answer)) {
			return parts.stream().skip(1).allMatch(element -> isTags(ctx, element));
		}
		return parts.get(0) instanceof LispSymbol head && switch (head.name()) {
			case "quote" -> true;
			case "class", "type" -> !isVariable(ctx, head.name());
			default -> false;
		};
	}

	/**
	 * Whether the datum holds a {@code class} call: any list headed by the symbol
	 * {@code class}. Quoted data is skipped (a call there never evaluates); anything else
	 * over-approximates, which is harmless -- a definition whose only {@code class}
	 * spellings never evaluate re-lowers identically, so recording it changes nothing.
	 */
	static boolean containsClassCall(LispVal datum) {
		List<LispVal> parts = ClojureLowerUtil.items(datum);
		if (parts == null) {
			return false;
		}
		if (!parts.isEmpty() && ClojureLowerUtil.isSymbolNamed(parts.get(0), "quote")) {
			return false;
		}
		for (LispVal part : parts) {
			if (part instanceof LispSymbol s && s.name().equals("class")) {
				return true;
			}
			if (part instanceof LispCons && containsClassCall(part)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Records a definition's dispatch-function datum for a later {@code defmulti} over
	 * its name: a {@code defn}'s rebuilt {@code (fn* ...)} datum, or a {@code def}'s
	 * {@code (fn ...)} value datum (a name aliasing an already-recorded one shares its
	 * datum). Only a class-calling definition is kept -- anything else (including a
	 * value-less {@code def} and a {@code ^:dynamic} name, whose calls route through the
	 * value cell) drops the name, so a redefinition without one unregisters it. An open
	 * lowering keeps none: what joins the program later may redefine the name under the
	 * dispatch function, which calls it through its var there.
	 * @param name the defined var's key
	 * @param dynamic whether the name is {@code ^:dynamic}
	 * @param valueDatum the {@code fn} datum, or null when there is none
	 */
	static void recordClassDispatchFn(ClojureLowering ctx, String name, boolean dynamic, @Nullable LispVal valueDatum) {
		if (dynamic || valueDatum == null || ctx.open) {
			ctx.classDispatchFns.remove(name);
			return;
		}
		if (valueDatum instanceof LispSymbol s && !s.name().startsWith(":")) {
			LispVal target = recordedDispatchFn(ctx, s.name());
			if (target != null) {
				ctx.classDispatchFns.put(name, target);
			}
			else {
				ctx.classDispatchFns.remove(name);
			}
			return;
		}
		List<LispVal> parts = ClojureLowerUtil.items(valueDatum);
		if (parts != null && !parts.isEmpty() && isFnHead(ctx, parts.get(0)) && containsClassCall(valueDatum)) {
			ctx.classDispatchFns.put(name, valueDatum);
		}
		else {
			ctx.classDispatchFns.remove(name);
		}
	}

	/**
	 * Whether a head spells a function form: {@code fn*}, or {@code fn} unless a program
	 * macro of that name owns it (the call then expands to whatever the macro answers).
	 */
	private static boolean isFnHead(ClojureLowering ctx, LispVal head) {
		return ClojureLowerUtil.isSymbolNamed(head, "fn*")
				|| ClojureLowerUtil.isSymbolNamed(head, "fn") && ClojureMacroLowering.macroKey(ctx, "fn") == null;
	}

	/**
	 * The dispatch datum a {@code defmulti} lowers: the recorded definition when the
	 * datum names a class-calling {@code defn} or {@code def}'d function, so its
	 * {@code class} calls answer tags like the inline datum's. A name a local shadows
	 * keeps its reference (the local is the dispatch function, not the definition).
	 */
	static LispVal dispatchDatumFor(ClojureLowering ctx, LispVal dispatchDatum) {
		if (dispatchDatum instanceof LispSymbol s) {
			LispVal recorded = recordedDispatchFn(ctx, s.name());
			if (recorded != null) {
				for (Map<String, ClojureLowering.Kind> scope : ctx.scopes) {
					if (scope.containsKey(s.name())) {
						return dispatchDatum;
					}
				}
				return recorded;
			}
		}
		return dispatchDatum;
	}

	/**
	 * The recorded dispatch datum of the definition a name resolves to -- only one of the
	 * current namespace, since the datum re-lowers here and its names resolve here -- or
	 * null.
	 */
	static @Nullable LispVal recordedDispatchFn(ClojureLowering ctx, String name) {
		String key = ctx.lookupVar(name);
		if (key == null || !key.startsWith(ctx.currentNs + "/")) {
			return null;
		}
		return ctx.classDispatchFns.get(key);
	}

	/**
	 * A call of a recorded class-calling definition that answers a {@code defmulti}'s
	 * dispatch value, inlined from its recorded {@code (fn ...)} datum: its {@code class}
	 * calls answer tags there, so the program makes no class value for the dispatch. A
	 * name a local shadows keeps its call (the local is the function, not the
	 * definition), and a name already being inlined keeps its direct call, so a
	 * (mutually) recursive definition still terminates the lowering.
	 * @param name the called name
	 * @param items the call datum, head included
	 * @return the inlined form, or null when the name is no unshadowed recorded
	 * definition
	 */
	static @Nullable LispVal inlineDispatchCall(ClojureLowering ctx, String name, List<LispVal> items) {
		LispVal recorded = recordedDispatchFn(ctx, name);
		String key = ctx.lookupVar(name);
		if (recorded == null || key == null || !ctx.inliningDispatch.add(key)) {
			return null;
		}
		try {
			for (Map<String, ClojureLowering.Kind> scope : ctx.scopes) {
				if (scope.containsKey(name)) {
					return null;
				}
			}
			List<LispVal> synthetic = new ArrayList<>();
			synthetic.add(recorded);
			synthetic.addAll(items.subList(1, items.size()));
			return ctx.lowerInner(ClojureLowerUtil.list(synthetic));
		}
		finally {
			ctx.inliningDispatch.remove(key);
		}
	}

	/**
	 * {@code (defmulti name doc? dispatch-fn & opts)}: a method table, a default dispatch
	 * value and an {@code Object}-method slot in four globals no identifier can spell
	 * (the suffix follows the mangled name, like the multi-arity helpers) -- and what the
	 * dispatch datum answers in a fifth, unless the datum answers it again at every call
	 * ({@link #evaluatesInPlace}) -- plus a dispatcher {@code defun} applying each call's
	 * dispatch value to the table. The dispatcher maps a true nil onto the
	 * {@code (:C%NIL)} marker first (no table ever keys on nil, on any backend), so a
	 * {@code nil} method answers both the {@code class} nil and the {@code identity} nil
	 * while a dispatch value that literally is the {@code :nil} keyword keeps its keyword
	 * row, like the oracle. A {@code class} call that answers the dispatch value, or an
	 * element of it, answers the tag a method's class spelling is stored under
	 * ({@link Role}), nil for nil; any other is a class value, which the dispatcher reads
	 * as its tag ({@link #DISPATCH_KIND}, {@link ClojureHierarchyLowering#findDefun}).
	 * The default dispatch value is {@code :default} without a {@code :default} option
	 * (the option's value keyed like a method's with one, {@link #storedKeyForm}); a miss
	 * with no method for the default signals, like the oracle. With a {@code :hierarchy}
	 * option the dispatcher consults that hierarchy value on a miss (the global one
	 * without the option): every method whose key the dispatch value descends from
	 * ({@code isa?}) is a candidate, the strictly most specific wins,
	 * {@code prefer-method} breaks the remaining ties, and an unbroken tie signals --
	 * like the oracle. Past the search but ahead of the default, a defined {@code Object}
	 * method catches the rest, like the oracle's (which it always beats); without one the
	 * slot is nil and the search decides alone.
	 */
	static List<LispVal> defmultiForms(ClojureLowering ctx, @Nullable LispVal form, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 3, "defmulti takes a name, a dispatch function and options");
		String name = ClojureLowerUtil.plainName(items.get(1), "defmulti");
		int at = 2;
		LispString doc = null;
		if (items.get(at) instanceof LispString text) {
			doc = text;
			at++;
		}
		LispVal attrMap = null;
		List<LispVal> attr = ClojureLowerUtil.items(items.get(at));
		if (attr != null && !attr.isEmpty() && ClojureLowerUtil.isSymbolNamed(attr.get(0), "%hash-map")) {
			attrMap = items.get(at);
			at++;
		}
		ClojureLowerUtil.isTrue(at < items.size(), "defmulti takes a name, a dispatch function and options");
		LispVal dispatchDatum = items.get(at++);
		LispVal defaultDatum = null;
		LispVal hierarchyDatum = null;
		for (; at < items.size(); at += 2) {
			if (at + 1 >= items.size() || !(items.get(at) instanceof LispSymbol opt)) {
				throw new LispReadException("defmulti takes option/value pairs");
			}
			switch (opt.name()) {
				case ":default" -> defaultDatum = items.get(at + 1);
				case ":hierarchy" -> hierarchyDatum = items.get(at + 1);
				default -> throw new LispReadException("defmulti option " + opt.name() + " is not supported yet");
			}
		}
		if (ctx.multimethods.contains(ClojureLowering.varKey(ctx.currentNs, name))) {
			// the var already holds a multimethod: the oracle keeps it, methods,
			// dispatch function and default alike
			return List.of(ClojureLowering.NIL_CONST);
		}
		String key = ctx.intern(name, ClojureLowerUtil.nameIsPrivate(items.get(1)));
		// the var's metadata: the name's, the docstring and the attr map, like the
		// oracle's (tools.analyzer.jvm reads its passes' :pass-info off it)
		List<LispVal> metaStore = ClojureVarLowering.record(ctx, key, form, items.get(1), null, doc, attrMap, false,
				false);
		ctx.multimethods.add(key);
		ctx.globals.put(key, ClojureLowering.Kind.FUNCTION);
		ctx.macros.remove(key); // a definition wins over the macro it shadows
		LispSymbol fn = ClojureLowering.varSym(key);
		LispSymbol methods = tableGlobal(key, "%methods");
		LispSymbol fallback = tableGlobal(key, "%default");
		LispSymbol prefers = tableGlobal(key, "%prefers");
		LispSymbol object = tableGlobal(key, "%object");
		LispVal dispatched = dispatchFnValue(ctx, dispatchDatum);
		if (!handsTags(ctx, dispatchDatumFor(ctx, dispatchDatum))) {
			ctx.classValueVectors.add(key);
		}
		LispVal dispatchFn = ClojureLowering.realFun(dispatched);
		List<LispVal> forms = new ArrayList<>(metaStore);
		LispSymbol held = evaluatesInPlace(ctx, dispatchDatum, dispatched) ? null : tableGlobal(key, "%dispatchfn");
		if (held != null) {
			// what the expression answers here, as the oracle's multimethod holds it
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), held, dispatched));
			dispatchFn = ClojureLowerUtil.yieldsFun(dispatched) ? held : ClojureLowering.realFun(held);
		}
		LispVal defaultForm = defaultDatum == null ? ClojureCollectionLowering.keywordForm("default")
				: defaultDatum instanceof LispSymbol s && isObjectClassName(ctx, s.name())
						? ClojureCollectionLowering.keywordForm("object") : storedKeyForm(ctx, defaultDatum);
		ctx.structuralDefaults |= ClojureCollectionLowering.KeyKind
			.of(defaultForm) == ClojureCollectionLowering.KeyKind.COMPUTED;
		LispVal hierarchyForm = hierarchyDatum == null ? ClojureHierarchyLowering.hierarchyGlobal()
				: ctx.lower(hierarchyDatum);
		LispSymbol args = ctx.freshTemp();
		LispSymbol disp = ctx.freshTemp();
		LispSymbol raw = ctx.freshTemp();
		LispSymbol found = ctx.freshTemp();
		LispSymbol miss = ctx.freshTemp();
		LispVal missForm = ClojureLowerUtil.list(new LispSymbol(ClojureHierarchyLowering.HIERARCHY_DISPATCH),
				LispString.literal(name), methods, prefers, hierarchyForm, fallback, object, disp, args);
		// class answers nil for nil, as a tag and as a class value, so the one null
		// test maps it onto the marker while an explicit `:nil` keyword keeps its
		// keyword row, like the oracle; a class value of a kind's class reads as the
		// kind's keyword, the row a defmethod of the class stores
		LispVal nilTest = ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), raw);
		LispVal dispatch = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), ClojureLowerUtil.list(List.of(
				ClojureLowerUtil.list(raw, ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), dispatchFn, args)),
				ClojureLowerUtil.list(disp,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), nilTest,
								ClojureCollectionLowering.nilMarkerForm(),
								ClojureLowerUtil.list(new LispSymbol(DISPATCH_KIND), raw))),
				ClojureLowerUtil.list(miss,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)),
				ClojureLowerUtil.list(found,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"),
								ClojureCollectionLowering.lookupKey(disp, methods), methods, miss)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), found, miss), missForm,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), found, args)));
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), methods, ClojureCollectionLowering.makeTable()));
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), fallback, defaultForm));
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), prefers, ClojureCollectionLowering.makeTable()));
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), object, ClojureLowering.NIL_CONST));
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"), fn,
				ClojureLowerUtil.list(List.of(ClojureLowering.AMPERSAND_REST, args)), dispatch));
		// the value arms resolve the dispatch function through the registry: the
		// record holds getters over the globals (a re-executed defmulti rebinds
		// them, and the getters read the new ones like the calls do), and the
		// store answers the name (what defun answers), so the definition answers
		// what it answered before the registry existed
		LispVal clearer = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), object, ClojureLowering.NIL_CONST));
		// .dispatchFn reads the dispatch function as written (a keyword stays one, like
		// the oracle's) through a getter: what the multimethod holds, else the datum
		// evaluated again as the dispatcher evaluates it, lowered again so no lambda node
		// sits in two forms; .getMethod and get-method read the finder: a run-time
		// dispatch value's row, else the dispatcher's own search past a miss
		LispVal dispatchValue = dispatchDatum instanceof LispSymbol s && s.name().startsWith(":")
				? ClojureCollectionLowering.keywordForm(ClojureCollectionLowering.resolveKeywordSpelling(ctx, s.name()))
				: held != null ? held : dispatchFnValue(ctx, dispatchDatum);
		LispSymbol wanted = ctx.freshTemp();
		LispVal finder = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(wanted),
				ClojureLowerUtil.list(new LispSymbol(ClojureHierarchyLowering.HIERARCHY_GET_METHOD),
						LispString.literal(name), methods, prefers, hierarchyForm, fallback, object, wanted));
		forms.add(ClojureLowerUtil.list(new LispSymbol(REGISTER_MULTI),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), fn),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), fn),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(), methods),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(), prefers), clearer,
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(), dispatchValue), finder));
		ctx.usedHierarchy = true;
		return forms;
	}

	/**
	 * Whether the dispatcher evaluates a dispatch datum in its place, at every call: a
	 * form that does nothing and answers the same function each time -- the lambda of a
	 * keyword, an {@code fn} or a library name, the shared value of a core name, a quoted
	 * symbol, a function called by name, a local. Any other is evaluated where the
	 * {@code defmulti} stands and its answer held, as the oracle's multimethod holds it:
	 * a call may do something or answer another function each time, and a store may
	 * replace the root a {@code def}'s name reads, a dynamic or redefinable function's
	 * or, in an open program, any function's it defines.
	 * @param ctx the hub
	 * @param datum the dispatch datum
	 * @param lowered its {@link #dispatchFnValue}
	 * @return whether nothing is held
	 */
	private static boolean evaluatesInPlace(ClojureLowering ctx, LispVal datum, LispVal lowered) {
		if (lowered instanceof LispSymbol) {
			return datum instanceof LispSymbol name && ctx.isLocal(name.name());
		}
		List<LispVal> parts = ClojureLowerUtil.items(lowered, List.of());
		return !parts.isEmpty() && parts.get(0) instanceof LispSymbol head && switch (head.name()) {
			case "LAMBDA", "QUOTE", ClojureLowering.SHARED_VALUE -> true;
			case "FUNCTION" -> !ctx.open || datum instanceof LispSymbol name && ctx.lookupVar(name.name()) == null;
			case "LABELS" -> parts.size() == 3 && ClojureLowerUtil.isDirectFun(parts.get(2));
			default -> false;
		};
	}

	/**
	 * Whether a local of a dispatch function reaches nothing but the dispatch value, so
	 * its init may answer as the value would: each form of its scope that mentions it is
	 * the last, and mentions it only as its answer or an element of a vector that is. A
	 * form this does not read as such holds it otherwise.
	 * @param ctx the hub
	 * @param name the local
	 * @param scope the inits after it, then the body
	 */
	static boolean onlyAnswers(ClojureLowering ctx, String name, List<LispVal> scope) {
		int last = scope.size() - 1;
		return scope.subList(0, last).stream().noneMatch(form -> ClojureLowering.spells(form, name))
				&& onlyAnswers(ctx, name, scope.get(last));
	}

	private static boolean onlyAnswers(ClojureLowering ctx, String name, LispVal form) {
		if (form instanceof LispSymbol || !ClojureLowering.spells(form, name)) {
			return true;
		}
		List<LispVal> parts = ClojureLowerUtil.items(form, List.of());
		if (parts.size() < 2 || !(parts.get(0) instanceof LispSymbol head)) {
			return false;
		}
		List<LispVal> rest = parts.subList(1, parts.size());
		if (head == ClojureReader.VECTOR) {
			return rest.stream().allMatch(element -> onlyAnswers(ctx, name, element));
		}
		if (isVariable(ctx, head.name()) || ctx.isMacro(head.name())) {
			return false;
		}
		return switch (head.name()) {
			case "or" -> rest.stream().allMatch(argument -> onlyAnswers(ctx, name, argument));
			case "do", "when" -> onlyAnswers(ctx, name, rest);
			case "if" -> !ClojureLowering.spells(rest.get(0), name)
					&& rest.stream().skip(1).allMatch(branch -> onlyAnswers(ctx, name, branch));
			default -> false;
		};
	}

	/** A {@code defmulti}'s dispatch function as a value, whose answers are tags. */
	private static LispVal dispatchFnValue(ClojureLowering ctx, LispVal dispatchDatum) {
		LispVal datum = dispatchDatumFor(ctx, dispatchDatum);
		return ctx.handing(Handed.function(datum), () -> ClojureBindingLowering.fnValue(ctx, datum));
	}

	/**
	 * A {@code defmethod}'s method lambda from the form's tail, which is {@code fn}'s
	 * tail in the oracle ({@code (defmethod name dv & fn-tail)} expands to
	 * {@code (. name addMethod dv (fn fn-tail))}): several arities, a name before them
	 * (visible in the body for recursion) and a rest arity all lower through
	 * {@link ClojureBindingLowering#fn}, not a second parser (core.match's
	 * {@code (defmethod subvec-inline ::vector ([_ ocr start] ...) ([_ ocr start end]
	 * ...))}, match.clj:208).
	 */
	static LispVal methodFn(ClojureLowering ctx, List<LispVal> tail) {
		List<LispVal> items = new ArrayList<>();
		items.add(ClojureLowerUtil.sym("fn"));
		items.addAll(tail);
		return ClojureBindingLowering.fn(ctx, items, null);
	}

	/**
	 * One single-arity method lambda for a protocol extension's already-parsed arity,
	 * {@code labels}-wrapped under a fresh name when a {@code recur} reaches its body
	 * (like an anonymous {@code fn}): a stored method has no callable name of its own, so
	 * without a {@code recur} it stays a bare lambda, exactly as before. A used variadic
	 * target splits into a worker plus its {@code &rest} head, like every other
	 * {@code fn} shape (decided 2026-10-01).
	 */
	static LispVal methodLambda(ClojureLowering ctx, LispVal params, List<LispVal> bodyForms) {
		String fresh = ctx.freshRecurName();
		String worker = ClojureBindingLowering.workerName(fresh);
		ClojureLowering.RecurTarget target = new ClojureLowering.RecurTarget(
				ClojureBindingLowering.isVariadicParams(params) ? worker : fresh, true);
		ClojureLowering.Clause clause = ClojureBindingLowering.clause(ctx, params, bodyForms, target);
		if (target.used() && clause.variadic()) {
			return ClojureBindingLowering.splitMethodLambda(ctx, fresh, worker, clause, clause.wrapped());
		}
		LispVal lambda = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(clause.params()),
				clause.wrapped());
		if (!target.used()) {
			return lambda;
		}
		return ClojureLowering.labelsSelfCall(fresh, lambda);
	}

	/**
	 * The var key of the multimethod a {@code defmethod} (or {@code remove-method},
	 * {@code get-method}, {@code prefer-method}) names: the current namespace's own, a
	 * referred one, or one reached through an alias or its namespace's full name.
	 */
	static String multimethodKey(ClojureLowering ctx, String name) {
		String key = ctx.isLocal(name) ? null : ctx.resolveVar(name);
		if (key == null) {
			// a known library's multimethod through an alias, its full name or a
			// refer (test.check's (defmethod t/assert-expr ...) and (defmethod
			// ct/report ...)): resolveVar never sees a known namespace's vars,
			// so only a var the lowering itself multimethods (the test
			// runtime's report and assert-expr) or a recorded defmulti counts
			ClojureLowering.VarRef ref = ClojureNamespaceLowering.resolveQualified(ctx, name);
			if (ref == null) {
				ref = ClojureNamespaceLowering.libraryRefer(ctx, name);
			}
			if (ref != null) {
				String candidate = ClojureLowering.varKey(ref.ns(), ref.var());
				if (ctx.multimethods.contains(candidate) || ClojureTestLowering.isReportMultimethod(candidate)) {
					return candidate;
				}
			}
			throw new LispReadException("No such multimethod: " + name);
		}
		return key;
	}

	/**
	 * One of a multimethod's globals: its var's symbol plus a suffix no identifier can
	 * spell ({@code %methods}, {@code %default}, {@code %prefers}, {@code %object}).
	 */
	static LispSymbol tableGlobal(String key, String suffix) {
		return new LispSymbol(ClojureLowering.varSym(key).name() + suffix);
	}

	/**
	 * The store of a {@code print-method} a program defines for a record, deftype or
	 * {@code :type} keyword ({@code clojure.lisp}): the print-method family's producer
	 * ({@link ClojureArms.Family#PRINT_METHOD}).
	 */
	static final String PRINT_METHOD_ROW = "RONTOLISP::%CLOJURE-PRINT-METHOD-ROW";

	/**
	 * The printer's arm writing a value through its type's {@code print-method}: the test
	 * of the print-method family.
	 */
	static final String PRINT_METHOD_P = "RONTOLISP::%CLOJURE-PRINT-METHOD-P";

	/**
	 * The store of a {@code print-method} whose dispatch value is read when the
	 * {@code defmethod} runs ({@code clojure.lisp}): a value computed at run time, or a
	 * protocol interface's class value ({@link #isRunTimePrintMethodValue}), stored under
	 * the row it names then ({@link #PRINT_METHOD_KEY}). A producer of the print-method
	 * family like the row store, and of the print flags for the same reason.
	 */
	static final String PRINT_METHOD_STORE = "RONTOLISP::%CLOJURE-PRINT-METHOD-STORE";

	/**
	 * The row a {@code print-method} dispatch value read at run time names
	 * ({@code clojure.lisp}): a record's or deftype's class, a protocol interface's class
	 * value or a {@code :type} keyword, anything else refused as the lowering refuses a
	 * literal one.
	 */
	static final String PRINT_METHOD_KEY = "RONTOLISP::%CLOJURE-PRINT-METHOD-KEY";

	/**
	 * {@code prefer-method} of {@code print-method} ({@code clojure.lisp}): the
	 * preference the printer's walk over protocol interfaces reads, by class name.
	 */
	static final String PRINT_METHOD_PREFER = "RONTOLISP::%CLOJURE-PRINT-METHOD-PREFER";

	/**
	 * Whether a function value is {@code print-method}'s ({@code clojure.lisp}): what a
	 * multimethod verb's value arm asks ahead of the registry, which holds no tables for
	 * the printer ({@link ClojureArms.Family#PRINT_METHOD_VALUE}).
	 */
	static final String PRINT_METHOD_MULTI_P = "RONTOLISP::%CLOJURE-PRINT-METHOD-MULTI-P";

	/**
	 * Whether a {@code print-method} dispatch value is read when the {@code defmethod}
	 * (or {@code remove-method}, {@code get-method}) runs: a local, a var, a call -- a
	 * class value only the run time knows (rewrite-clj's {@code make-printable!} over a
	 * fn parameter) -- or a protocol interface's name (schema's {@code Schema}), whose
	 * row the printer reaches through the types implementing it. A record or deftype
	 * name, a keyword, a host class and any other literal resolve while the program
	 * lowers ({@link #printMethodTag}).
	 */
	static boolean isRunTimePrintMethodValue(ClojureLowering ctx, LispVal datum) {
		LispVal bare = ClojureLowerUtil.stripMeta(datum);
		if (bare instanceof LispSymbol s) {
			String name = s.name();
			if (name.startsWith(":") || name.equals("nil")) {
				return false;
			}
			if (ctx.isLocal(name)) {
				return true;
			}
			if (ctx.typeDefOf(name) != null) {
				return false;
			}
			return ctx.lookupVar(name) != null || ClojureProtocolLowering.interfaceValue(ctx, name) != null;
		}
		List<LispVal> parts = ClojureLowerUtil.items(bare);
		return parts != null && !parts.isEmpty()
				&& !(parts.get(0) instanceof LispSymbol head && LITERAL_HEADS.contains(head.name()));
	}

	/** The heads the reader spells a literal's data with: never a computed value. */
	private static final Set<String> LITERAL_HEADS = Set.of("%vector", "%hash-map", "%hash-set", "%regex", "%record");

	/**
	 * The row a {@code print-method} dispatch value names for {@code remove-method} and
	 * {@code get-method}: read at run time ({@link #PRINT_METHOD_KEY}) where
	 * {@link #isRunTimePrintMethodValue}, else the lowering's own
	 * ({@link #printMethodTag}).
	 */
	private static LispVal printMethodKeyForm(ClojureLowering ctx, LispVal datum) {
		if (isRunTimePrintMethodValue(ctx, datum)) {
			return ClojureLowerUtil.list(new LispSymbol(PRINT_METHOD_KEY), ctx.lower(datum));
		}
		return printMethodTag(ctx, datum);
	}

	/**
	 * Whether a multimethod name is {@code clojure.core/print-method}: spelled so, or
	 * bare where no local or program var claims the name.
	 */
	static boolean isPrintMethod(ClojureLowering ctx, String name) {
		return name.equals("clojure.core/print-method")
				|| name.equals("print-method") && !ctx.isLocal(name) && ctx.resolveVar(name) == null;
	}

	/**
	 * The type tag a {@code print-method} dispatch value names: a record or deftype the
	 * program defines, or a {@code :type} keyword -- the oracle's dispatch reads
	 * {@code (:type (meta x))} first, so a method for one prints every value carrying it
	 * (malli's schemas). A host class the host loads whose instances include no value
	 * made here but an instant or a UUID is its binary name: the printer consults it for
	 * a host object of the class or a subclass (tools.reader's {@code java.util.Date},
	 * whose {@code #inst} reader answers a host Date), while a value made here keeps its
	 * own printing -- the oracle's {@code #inst}/{@code #uuid}, what every such library
	 * method writes too. Any other dispatch value -- {@code Object}, a class a core value
	 * is an instance of, a {@code clojure.lang} class, nil -- is refused by name.
	 */
	private static LispVal printMethodTag(ClojureLowering ctx, LispVal keyDatum) {
		return printMethodTag(ctx, keyDatum, "print-method");
	}

	/** {@link #printMethodTag(ClojureLowering, LispVal)} refusing in the verb's name. */
	private static LispVal printMethodTag(ClojureLowering ctx, LispVal keyDatum, String verb) {
		ClojureLowering.TypeDef type = keyDatum instanceof LispSymbol s ? ctx.typeDefOf(s.name()) : null;
		if (type != null) {
			return ClojureProtocolLowering.typeTagForm(ctx, type);
		}
		if (keyDatum instanceof LispSymbol s && s.name().startsWith(":")) {
			return ClojureCollectionLowering
				.keywordForm(ClojureCollectionLowering.resolveKeywordSpelling(ctx, s.name()));
		}
		if (keyDatum instanceof LispSymbol s && ClojureNamespaceLowering.isClasslike(ctx, s.name())
				&& !ctx.isLocal(s.name()) && ctx.lookupVar(s.name()) == null) {
			String fqn = ClojureNamespaceLowering.resolveClass(ctx, s.name());
			if (!fqn.equals(ClojureClassBases.OBJECT) && ClojureHostClasses.exists(fqn)
					&& ClojureValueClasses.kindsOf(fqn).stream().allMatch(ClojureDispatchLowering::printsNatively)) {
				return LispString.literal(fqn);
			}
		}
		throw new LispReadException(verb + " of " + keyDatum.print()
				+ " is not supported yet: the printer consults a print-method of a record, deftype, protocol"
				+ " interface, :type keyword or host class no core value belongs to only");
	}

	/**
	 * Whether a host class's print-method may stand over values of the kind made here:
	 * they print natively, as the oracle's own methods print them
	 * ({@link #printMethodTag}).
	 */
	private static boolean printsNatively(ClojureValueClasses.Kind kind) {
		return switch (kind) {
			case DATE, TIMESTAMP, CALENDAR, UUID -> true;
			default -> false;
		};
	}

	/**
	 * {@code (defmethod print-method R [x writer] body...)} of a record or deftype
	 * {@code R}, or of a {@code :type} keyword: the method stored under the type's tag
	 * (the keyword itself for one), where the printer writes every value of the type
	 * through it -- {@code pr}, {@code prn}, {@code print}, {@code println} and their
	 * string forms, at any depth ({@code clojure.lisp} "print-method").
	 */
	private static LispVal printMethodForm(ClojureLowering ctx, List<LispVal> items) {
		if (isRunTimePrintMethodValue(ctx, items.get(2))) {
			// the row the value names when the defmethod runs: its own evaluation
			// first, then the method's, like the oracle's addMethod
			LispVal value = ctx.lower(items.get(2));
			LispVal lambda = methodFn(ctx, items.subList(3, items.size()));
			return ClojureLowerUtil.list(new LispSymbol(PRINT_METHOD_STORE), value, lambda);
		}
		LispVal tag = printMethodTag(ctx, items.get(2));
		LispVal lambda = methodFn(ctx, items.subList(3, items.size()));
		return ClojureLowerUtil.list(new LispSymbol(PRINT_METHOD_ROW), tag, lambda);
	}

	/**
	 * Whether a multimethod name is {@code clojure.core/print-dup}, like
	 * {@link #isPrintMethod}.
	 */
	static boolean isPrintDup(ClojureLowering ctx, String name) {
		return name.equals("clojure.core/print-dup")
				|| name.equals("print-dup") && !ctx.isLocal(name) && ctx.resolveVar(name) == null;
	}

	/**
	 * {@code (defmethod print-dup C [x writer] body...)}: the method stored under the
	 * dispatch value {@code print-method} would store it under ({@link #printMethodTag}),
	 * where {@code print-dup} writes a value of the type through it -- the oracle's
	 * {@code print-dup} dispatches on the class alone, so a {@code :type} keyword's
	 * method is stored and never consulted ({@code clojure.lisp} "print-method").
	 */
	private static LispVal printDupForm(ClojureLowering ctx, List<LispVal> items) {
		LispVal tag = printMethodTag(ctx, items.get(2), "print-dup");
		LispVal lambda = methodFn(ctx, items.subList(3, items.size()));
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-PRINT-DUP-ROW"), tag, lambda);
	}

	/**
	 * {@code (defmethod name dispatch-value & fn-tail)}: the method lambda the tail
	 * lowers to ({@link #methodFn}), stored in the method table under the dispatch value.
	 * The multimethod must be defined -- forward order aside, the pre-scan declares every
	 * {@code defmulti} first.
	 */
	static LispVal defmethodForm(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 4, "defmethod takes a name, a dispatch value and a function tail");
		String name = ClojureLowerUtil.plainName(items.get(1), "defmethod");
		if (isPrintMethod(ctx, name)) {
			return printMethodForm(ctx, items);
		}
		if (isPrintDup(ctx, name)) {
			return printDupForm(ctx, items);
		}
		String key = multimethodKey(ctx, name);
		if (ctx.late != null) {
			ctx.late.extending(key);
		}
		if (ClojureTestLowering.isReportMultimethod(key)) {
			// a defmethod on the test runtime's multimethod uses it: the runtime
			// (with the method tables) travels with the program
			ClojureTestLowering.use(ctx);
		}
		LispSymbol methods = tableGlobal(key, "%methods");
		LispVal lambda = methodFn(ctx, items.subList(3, items.size()));
		if (key.equals(ClojureTestLowering.varKeyOf("assert-expr"))) {
			// an assert-expr method is also consulted at lower time: an is over
			// its head spelling expands through it (see
			// ClojureLowering.assertExprMethods), like the oracle's macro
			// consulting the multimethod while compiling. Stored over the
			// argument list, the shape a macro expander takes, so the is call
			// site applies it through the same invocation.
			String spelling = ClojureNamespaceLowering.literalSymbol(items.get(2));
			if (spelling != null) {
				LispSymbol args = ctx.freshTemp();
				ctx.assertExprMethods.put(spelling,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(args),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), lambda, args)));
			}
		}
		LispVal keyDatum = items.get(2);
		if (keyDatum instanceof LispSymbol s && isObjectClassName(ctx, s.name())) {
			// the table row (for get-method) and the catch-all slot the dispatcher
			// tries past the hierarchy search but ahead of the default -- one closure
			// in both, so get-method answers the same method either way
			LispSymbol object = tableGlobal(key, "%object");
			return classRow(methods, ClojureCollectionLowering.keywordForm("object"), "java.lang.Object",
					ClojureLowerUtil
						.list(ClojureLowerUtil.sym("setq"), object,
								ClojureLowerUtil
									.list(ClojureLowerUtil.sym("setf"),
											ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"),
													ClojureCollectionLowering.keywordForm("object"), methods),
											lambda)));
		}
		noteRow(ctx, key, keyDatum);
		LispVal keyForm = isComputedKey(ctx, keyDatum) ? dispatchElementForm(ctx, keyDatum, true)
				: dispatchKeyForm(ctx, keyDatum);
		if (mayHoldClassValue(ctx, keyDatum, keyForm)) {
			keyForm = ClojureLowerUtil.list(new LispSymbol(ROW_KEY), keyForm, methods);
		}
		LispVal put = ClojureCollectionLowering.tablePut(methods, keyForm, lambda);
		if (keyDatum instanceof LispSymbol s && !s.name().startsWith(":") && ctx.typeDefOf(s.name()) == null
				&& dispatchClassKey(ctx, s.name()) != null) {
			// a class spelling's row is under the tag class answers inside a dispatch
			// function; methods keys it by the class value, like the oracle's
			return classRow(methods, keyForm, ClojureNamespaceLowering.resolveClass(ctx, s.name()), put);
		}
		if (isVector(keyDatum) && holdsClassSpelling(ctx, keyDatum) && !isComputedKey(ctx, keyDatum)
				&& isSpelled(keyDatum)) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
					ClojureLowerUtil.list(new LispSymbol(NOTE_VECTOR_ROW), methods, dispatchKeyForm(ctx, keyDatum),
							spelledClasses(ctx, keyDatum)),
					put);
		}
		return put;
	}

	/**
	 * Whether a dispatch value calls nothing, so the note of its row may spell it too.
	 */
	private static boolean isSpelled(LispVal datum) {
		List<LispVal> parts = ClojureLowerUtil.items(datum, List.of());
		if (parts.isEmpty() || ClojureLowerUtil.isSymbolNamed(parts.get(0), "quote")) {
			return true;
		}
		return parts.get(0) instanceof LispSymbol head && (isVector(datum) || LITERAL_HEADS.contains(head.name()))
				&& parts.stream().skip(1).allMatch(ClojureDispatchLowering::isSpelled);
	}

	/**
	 * The classes a dispatch vector spells: a vector of its shape, the name of each where
	 * it stands and nil elsewhere; nil for an element that spells none.
	 */
	private static LispVal spelledClasses(ClojureLowering ctx, LispVal datum) {
		if (!holdsClassSpelling(ctx, datum)) {
			return ClojureLowering.NIL_CONST;
		}
		if (datum instanceof LispSymbol s) {
			return LispString.literal(ClojureNamespaceLowering.resolveClass(ctx, s.name()));
		}
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym("vector"),
				ClojureLowerUtil.items(datum, List.of())
					.stream()
					.skip(1)
					.map(element -> spelledClasses(ctx, element))
					.toList());
	}

	/**
	 * {@code (progn (note methods key name) store)}: the store of a class-spelled
	 * method's row, after the note that its key stands for the class {@code name}
	 * ({@link #NOTE_CLASS_ROW}), which {@code methods} reads. A program calling no
	 * {@code methods} sheds the note ({@link ClojureArms.Family#METHOD_CLASS_ROW}).
	 */
	private static LispVal classRow(LispSymbol methods, LispVal key, String name, LispVal store) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(new LispSymbol(NOTE_CLASS_ROW), methods, key, LispString.literal(name)), store);
	}

	/**
	 * The note that a method table's key stands for a class ({@code clojure.lisp}): what
	 * {@code methods} keys that row by.
	 */
	static final String NOTE_CLASS_ROW = "RONTOLISP::%CLOJURE-NOTE-CLASS-ROW";

	/** The same note of a dispatch vector that spells classes. */
	static final String NOTE_VECTOR_ROW = "RONTOLISP::%CLOJURE-NOTE-VECTOR-ROW";

	/** The same note of a computed dispatch value, which {@link #ROW_KEY} makes. */
	static final String NOTE_VALUE_ROW = "RONTOLISP::%CLOJURE-NOTE-VALUE-ROW";

	/**
	 * Whether the multimethod argument of one of the six introspection verbs
	 * ({@code methods}, {@code get-method}, {@code remove-method}, {@code prefer-method},
	 * {@code prefers}, {@code remove-all-methods}) is computed: any form but a name, or
	 * the name of a local. A call over one reads the run-time registry the verb's value
	 * reads ({@link #computedCall}), since only a spelled name reaches the tables by the
	 * var key while the program lowers (spec.alpha's {@code (methods @mmvar)}).
	 * @param ctx the hub
	 * @param arg the multimethod argument as written
	 * @return whether the call reads the registry
	 */
	static boolean isComputedMultimethod(ClojureLowering ctx, LispVal arg) {
		return !(ClojureLowerUtil.stripMeta(arg) instanceof LispSymbol s) || ctx.isLocal(s.name());
	}

	/**
	 * A call of one of the six introspection verbs over a computed multimethod: the
	 * verb's value (the core spelling, so no program definition of the name intervenes)
	 * called with the arguments in order, so it runs what the value runs -- the
	 * registry's tables of the dispatch function, a function the registry holds none for
	 * refused at run time in the verb's words.
	 * @param ctx the hub
	 * @param verb the verb's name
	 * @param items the call's items
	 * @return the lowered call
	 */
	static LispVal computedCall(ClojureLowering ctx, String verb, List<LispVal> items) {
		List<LispVal> call = new ArrayList<>();
		call.add(ClojureLowerUtil.sym("funcall"));
		call.add(ctx.lower(new LispSymbol(ClojureCoreNames.NAMESPACE + "/" + verb)));
		for (LispVal arg : items.subList(1, items.size())) {
			call.add(ctx.lower(arg));
		}
		return ClojureLowerUtil.list(call);
	}

	static LispVal removeMethodOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "remove-method takes a multimethod and a dispatch value");
		if (isComputedMultimethod(ctx, items.get(1))) {
			return computedCall(ctx, "remove-method", items);
		}
		String name = ClojureLowerUtil.plainName(items.get(1), "remove-method");
		if (isPrintMethod(ctx, name)) {
			// the type's method gone, the printer's default back
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-PRINT-METHOD-REMOVE"),
					printMethodKeyForm(ctx, items.get(2)));
		}
		String key = multimethodKey(ctx, name);
		LispSymbol methods = tableGlobal(key, "%methods");
		LispVal keyDatum = items.get(2);
		if (keyDatum instanceof LispSymbol s && isObjectClassName(ctx, s.name())) {
			LispSymbol object = tableGlobal(key, "%object");
			return ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"),
					List.of(ClojureLowerUtil.list(ClojureLowerUtil.sym("remhash"),
							ClojureCollectionLowering.keywordForm("object"), methods),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), object, ClojureLowering.NIL_CONST),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowering.varSym(key))));
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("remhash"),
						ClojureCollectionLowering.lookupKey(storedKeyForm(ctx, keyDatum), methods), methods),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowering.varSym(key)));
	}

	/**
	 * {@code (get-method name dispatch-value)}: {@code MultiFn.getMethod} through the
	 * registry's finder -- the exact row, else the dispatcher's search past a miss (the
	 * hierarchy, the {@code Object} slot, the default), else nil. A computed multimethod
	 * calls the value ({@link #computedCall}).
	 */
	static LispVal getMethodOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "get-method takes a multimethod and a dispatch value");
		if (isComputedMultimethod(ctx, items.get(1))) {
			return computedCall(ctx, "get-method", items);
		}
		String name = ClojureLowerUtil.plainName(items.get(1), "get-method");
		if (isPrintMethod(ctx, name)) {
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-PRINT-METHOD-GET"),
					printMethodKeyForm(ctx, items.get(2)));
		}
		String key = multimethodKey(ctx, name);
		if (isComputedKey(ctx, items.get(2))) {
			ctx.classValueVectors.add(key);
		}
		return ClojureLowerUtil.list(new LispSymbol(MULTI_GET_METHOD),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowering.varSym(key)),
				dispatchKeyForm(ctx, items.get(2)));
	}

	/**
	 * {@code (methods name)}: the multimethod's table as a map, a copy the later
	 * {@code defmethod} and {@code remove-method} do not reach, with the nil marker row
	 * keyed by nil ({@code rontolisp::%clojure-methods}). The {@code Object} and the
	 * default rows are in it like the oracle's, and a host class's row is under the
	 * keyword {@code class} answers for it. A computed multimethod reads the run-time
	 * registry ({@link #computedCall}).
	 */
	static LispVal methodsOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 2, "methods takes a multimethod");
		if (isComputedMultimethod(ctx, items.get(1))) {
			return computedCall(ctx, "methods", items);
		}
		String name = ClojureLowerUtil.plainName(items.get(1), "methods");
		String key = multimethodKey(ctx, name);
		if (!ctx.multimethods.contains(key)) {
			throw new LispReadException("No such multimethod: " + name);
		}
		return ClojureLowerUtil.list(new LispSymbol(MULTI_METHODS), tableGlobal(key, "%methods"));
	}

	// protocols/records: defprotocol/defrecord/deftype/reify/extend/satisfies? over the
	// table runtime

}
