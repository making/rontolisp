package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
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
 * Protocol forms of the Clojure lowering: protocols, records, reify and extension.
 *
 * <p>
 * One slice of {@link ClojureLowering}: every method takes the hub as its first argument
 * and re-enters it for subforms.
 */
final class ClojureProtocolLowering {

	private ClojureProtocolLowering() {
	}

	/**
	 * The tag heading a record value: a record is
	 * {@code (LIST :C%RECORD (:C%KEYWORD "Name") (fields...) table "ns.Name")}, beside
	 * the {@code (:C%SET table)} and {@code (:C%KEYWORD spelling)} wrappers; the trailing
	 * class name is what the printer spells ({@code #ns.Name{...}}). The table is an
	 * {@code equal} table like every map, so every backend prints, hashes and compares it
	 * through the runtime they already share; no backend learns a new value shape.
	 */
	static final LispSymbol RECORD_TAG = new LispSymbol(":C%RECORD");

	/**
	 * The tag heading a deftype value: the same shape as a record, class name included,
	 * but opaque to the map verbs (reads miss, writers signal, {@code =} is identity),
	 * like the oracle.
	 */
	static final LispSymbol TYPE_TAG = new LispSymbol(":C%TYPE");

	/**
	 * The tag heading a reify value: {@code (LIST :C%REIFY tag methods)}, the tag its
	 * site's ({@link #reifyForm}), the methods the evaluation's own. Opaque like a
	 * deftype.
	 */
	static final LispSymbol REIFY_TAG = new LispSymbol(":C%REIFY");

	/**
	 * The runtime reader of a value's protocol-dispatch tag, as spelled in programs.
	 */
	static final String PROTOCOL_TAG = "C%PROTOCOL-TAG";

	/**
	 * Whether the form holds a record: a cons headed by the tag with a field list and a
	 * table behind it. The full shape check keeps user data from misfiring the test, like
	 * {@link #isSetForm}.
	 */
	static LispVal isRecordForm(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("and"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"), form),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), form), RECORD_TAG),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cddr"), form)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("hash-table-p"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cadddr"), form)));
	}

	/** Whether the form holds a deftype value: the same shape check over its tag. */
	static LispVal isDeftypeForm(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("and"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"), form),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), form), TYPE_TAG),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cddr"), form)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("hash-table-p"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cadddr"), form)));
	}

	/** Whether the form holds a reify value: a cons headed by its tag. */
	static LispVal isReifyForm(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("and"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"), form),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), form), REIFY_TAG));
	}

	/** Whether the form holds any typed value: a record, a deftype or a reify. */
	static LispVal isTypedForm(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("or"), isRecordForm(form), isDeftypeForm(form),
				isReifyForm(form));
	}

	/** The dispatch tag inside a record or deftype value: {@code (CADR form)}. */
	static LispVal typedTagOf(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), form);
	}

	/** The entry table inside a record or deftype value: {@code (CADDDR form)}. */
	static LispVal typedTableOf(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("cadddr"), form);
	}

	/**
	 * The declared field keywords inside a record or deftype value: {@code (CADDR form)}.
	 */
	static LispVal typedFieldsOf(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"), form);
	}

	/**
	 * The host class name inside a record or deftype value: {@code (NTH 4 form)}, the
	 * string a record's literal spells and an instance-call refusal names.
	 */
	static LispVal typedClassOf(LispVal form) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("nth"), new LispInteger(4), form);
	}

	/** A record's construction: {@code (LIST :C%RECORD tag fields table className)}. */
	static LispVal wrapRecord(LispVal tag, LispVal fields, LispVal table, LispVal className) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), RECORD_TAG, tag, fields, table, className);
	}

	/**
	 * A rebuilt entry table back in the record it came from: the same tag, fields and
	 * class name.
	 */
	static LispVal rewrapRecord(LispVal record, LispVal table) {
		return wrapRecord(typedTagOf(record), typedFieldsOf(record), table, typedClassOf(record));
	}

	/**
	 * A deftype's construction: {@code (LIST :C%TYPE tag fields table className slots?)}.
	 * The table holds the immutable fields ({@code .-field} reads it); a type with
	 * mutable fields appends their slot vector ({@link #DEFTYPE_SLOTS}), which only its
	 * inline methods read and write.
	 */
	static LispVal wrapDeftype(LispVal tag, LispVal fields, LispVal table, LispVal className, @Nullable LispVal slots) {
		if (slots == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), TYPE_TAG, tag, fields, table, className);
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), TYPE_TAG, tag, fields, table, className, slots);
	}

	/** The index of a deftype's mutable-field slot vector, behind its class name. */
	static final int DEFTYPE_SLOTS = 5;

	/**
	 * A type's dispatch tag as data: its class value -- {@link #typeClassForm} where the
	 * target has the host, else the {@code (:C%CLASS name)} designator, which every
	 * backend reads alike and a target without the host keeps its bytes on. The tag is
	 * what {@code class} and {@code type} answer for its values, what its name evaluates
	 * to, and what prints as the oracle's class ({@code user.R}). Every row the type has
	 * (protocol, multimethod, hierarchy, {@code print-method}, interface) is keyed by it,
	 * so a computed class value reaches them as the name does.
	 * @param ctx the hub
	 * @param type the type
	 * @return the tag form
	 */
	static LispVal typeTagForm(ClojureLowering ctx, ClojureLowering.TypeDef type) {
		return ctx.hostTarget ? typeClassForm(type.className(), RECORD_OR_TYPE_FLAGS, type.interfaces())
				: ClojureCoreLowering.classDesignator(type.className());
	}

	/**
	 * A record's, deftype's or reify site's class flags ({@code ACC_PUBLIC | ACC_FINAL}).
	 */
	static final int RECORD_OR_TYPE_FLAGS = 17;

	/**
	 * A {@code definterface}'s flags ({@code ACC_PUBLIC | ACC_ABSTRACT | ACC_INTERFACE}).
	 */
	static final int INTERFACE_FLAGS = 1537;

	/** The type class value ({@code clojure.lisp}). */
	static final String TYPE_CLASS = "RONTOLISP::%CLOJURE-TYPE-CLASS";

	/**
	 * A class value of a type this program defines: a {@code %clojure-type-class} call
	 * over the name, the flags and the interfaces, which answers the host's stub class
	 * over {@code Object} and those interfaces where the host makes class values, else
	 * the {@code (:C%CLASS name)} designator. One object per name (the stub's definition
	 * answers the first), so every row keyed by the tag reads the same key, and Java sees
	 * a {@code Class} where the oracle's is one.
	 * @param name the binary name
	 * @param flags the access flags
	 * @param interfaces the direct interfaces' binary names, in declaration order
	 * @return the form
	 */
	static LispVal typeClassForm(String name, int flags, List<String> interfaces) {
		List<LispVal> names = new ArrayList<>();
		for (String each : interfaces) {
			names.add(LispString.literal(each));
		}
		return ClojureLowerUtil.list(new LispSymbol(TYPE_CLASS), LispString.literal(name), new LispInteger(flags),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureLowerUtil.list(names)));
	}

	/**
	 * A record or deftype name in value position: its class value ({@link #typeTagForm}),
	 * equal to what {@code class} and {@code type} answer for its values and what a
	 * run-time {@code extend} reads the type back through ({@link #EXTENDS_CALL},
	 * {@code %clojure-extends-key}); null for any other name. A local or a var of the
	 * name is resolved before this.
	 * @param ctx the hub
	 * @param name the name's spelling
	 * @return the tag form, or null
	 */
	static @Nullable LispVal typeTagValue(ClojureLowering ctx, String name) {
		ClojureLowering.TypeDef type = ctx.typeDefOf(name);
		return type == null ? null : typeTagForm(ctx, type);
	}

	/**
	 * The construction of a protocol interface's class value ({@code clojure.lisp}):
	 * {@code (%clojure-protocol-interface-class name pkey table)} answers the
	 * {@code (:C%CLASS name)} designator and registers the name with the protocol's var
	 * key and body table, which {@code instance?} of the value, {@code isa?}, a
	 * multimethod's dispatch and a {@code print-method} stored under it read
	 * ({@link ClojureArms.Family#PROTOCOL_INTERFACE}).
	 */
	static final String INTERFACE_CLASS = "RONTOLISP::%CLOJURE-PROTOCOL-INTERFACE-CLASS";

	/**
	 * A protocol's interface spelled as a class in value position
	 * ({@code schema.core.Schema}, an import of it): its class value, the designator of
	 * the interface's name, registered with the protocol it stands for
	 * ({@link #INTERFACE_CLASS}); null for any other name. A local, a var, a record or
	 * deftype of the name and a loadable host class are resolved before this.
	 * @param ctx the hub
	 * @param name the name's spelling
	 * @return the construction, or null
	 */
	static @Nullable LispVal interfaceValue(ClojureLowering ctx, String name) {
		if (name.indexOf('/') >= 0 || name.startsWith(":") || !ClojureNamespaceLowering.isClasslike(ctx, name)) {
			return null;
		}
		String cls = ClojureNamespaceLowering.resolveClass(ctx, name);
		Map.Entry<String, ClojureLowering.ProtocolDef> protocol = protocolOfInterface(ctx, cls);
		if (protocol == null) {
			return null;
		}
		ctx.usedProtocols = true;
		return ClojureLowerUtil.list(new LispSymbol(INTERFACE_CLASS), LispString.literal(cls),
				LispString.literal(protocol.getKey()), protocol.getValue().inlineTable());
	}

	/**
	 * The protocol runtime, spliced once per program behind the false binding: the tag
	 * reader every dispatcher and {@code satisfies?} shares. A record, deftype or reify
	 * answers its own tag; anything else answers its {@code class} kind keyword, so
	 * extending to a host kind ({@code String}, {@code Number}, ...) dispatches on the
	 * same spelling {@code class} answers. What no branch names (a host object from
	 * interop on the backends that have one) answers a fresh one-list no row can hold, so
	 * the {@code Object} default still catches it instead of signalling. With
	 * {@code walk}, the walk past an exact miss follows ({@link #walkRuntime}).
	 */
	static List<LispVal> protocolRuntime(ClojureLowering ctx, boolean walk) {
		LispSymbol one = new LispSymbol("x");
		List<LispVal> branches = new ArrayList<>();
		branches.add(ClojureLowerUtil.list(isRecordForm(one), typedTagOf(one)));
		branches.add(ClojureLowerUtil.list(isDeftypeForm(one), typedTagOf(one)));
		branches.add(ClojureLowerUtil.list(isReifyForm(one), typedTagOf(one)));
		// an instant or a UUID dispatches on its class's keyword, like class (arms a
		// program making neither sheds)
		branches.addAll(ClojureDispatchLowering.timeValueClassBranches(one));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), one),
				ClojureCollectionLowering.keywordForm("nil")));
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
				ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.NUMBER_CLASS), one)));
		branches.add(ClojureLowerUtil.list(ClojureCollectionLowering.isSetForm(one),
				ClojureCollectionLowering.keywordForm("set")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("hash-table-p"), one),
				ClojureCollectionLowering.keywordForm("map")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("vectorp"), one),
				ClojureCollectionLowering.keywordForm("vector")));
		// a sorted map or set dispatches as a map or set (its wrapper is a cons): an arm
		// a program building no sorted collection sheds
		branches.add(ClojureLowerUtil.list(ClojureSortedLowering.sortedMapTest(one),
				ClojureCollectionLowering.keywordForm("map")));
		branches.add(ClojureLowerUtil.list(ClojureSortedLowering.sortedSetTest(one),
				ClojureCollectionLowering.keywordForm("set")));
		// a clojure.java.io value (its wrapper is a cons) dispatches as its class: an arm
		// a program making none sheds
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureIoLowering.IO_P), one),
				ClojureLowerUtil.list(new LispSymbol(ClojureIoLowering.CLASS_KEY), one)));
		// a byte array (its wrapper is a cons) is no list: no row holds its class, so the
		// Object default takes it, an arm a program making none sheds
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(new LispSymbol(ClojureBytesLowering.BYTES_P), one),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)));
		// a decimal (its wrapper is a cons) dispatches as its class, like class: an arm a
		// program making none sheds
		branches
			.add(ClojureLowerUtil.list(ClojureDecimalLowering.classTest(one), ClojureDecimalLowering.classKey(one)));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("consp"), one),
				ClojureCollectionLowering.keywordForm("list")));
		branches.add(ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("functionp"), one),
				ClojureCollectionLowering.keywordForm("function")));
		branches.add(ClojureLowerUtil.list(ClojureStateLowering.isAtomForm(one),
				ClojureCollectionLowering.keywordForm("atom")));
		// a host java.io.File, URL or URI (interpreter, JVM) dispatches as one
		// clojure.java.io makes: host arms a program naming no java: operator sheds
		branches.addAll(ClojureIoLowering.hostTagArms(one));
		branches.add(ClojureLowerUtil.list(ClojureLowering.TRUE_CONST,
				ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)));
		List<LispVal> forms = new ArrayList<>();
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"), new LispSymbol(PROTOCOL_TAG),
				ClojureLowerUtil.list(List.of(one)), ClojureLowerUtil.cons(ClojureLowerUtil.sym("cond"), branches)));
		if (walk) {
			forms.addAll(walkRuntime(ctx));
		}
		return forms;
	}

	/**
	 * The protocol runtime of a lowering: with the walk where a dispatcher walks (a
	 * protocol extended to a walked class, or a session), or a protocol value arm may
	 * consult it.
	 */
	static List<LispVal> protocolRuntime(ClojureLowering ctx) {
		return protocolRuntime(ctx,
				ctx.open || !ctx.walkingProtocols.isEmpty() || ctx.usedProtocolValues || guardsReachable(ctx));
	}

	/**
	 * Whether a dispatcher's guarded walk ({@link #interfaceGuard}) can stay: one of its
	 * tests is of a family a body of the program stores a row of, or the record test,
	 * which only a program defining a record asks ({@link #noteRecordGuards}). Otherwise
	 * every guard folds away and the runtime needs no walk.
	 */
	private static boolean guardsReachable(ClojureLowering ctx) {
		for (Set<String> tests : ctx.interfaceGuards.values()) {
			if (tests.contains(RECORD_P)) {
				return true;
			}
			for (String test : tests) {
				for (ClojureArms.Family family : ctx.implementedFamilies) {
					if (family.tests.contains(test)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/**
	 * The pre-scan half of {@code defprotocol}: registers the protocol (parsed pure, so
	 * parsing twice is harmless) plus the protocol name and every method name, so a
	 * dispatch call may stand above the definition, like {@code defn}.
	 */
	static ClojureLowering.ProtocolDef declareProtocol(ClojureLowering ctx, List<LispVal> items) {
		String name = ClojureLowerUtil.plainName(items.get(1), "defprotocol");
		String key = ctx.intern(name, ClojureLowerUtil.nameIsPrivate(items.get(1)));
		ClojureLowering.ProtocolDef def = parseProtocol(ctx, key, name, items);
		ctx.protocols.put(key, def);
		ctx.globals.put(key, ClojureLowering.Kind.VARIABLE);
		ctx.macros.remove(key); // a definition wins over the macro it shadows
		for (String method : def.methods()) {
			String methodKey = ctx.intern(method, false);
			// a redefinable method (its var altered, with-redefs) keeps its dispatcher
			// in the value cell, which every call reads, like a redefinable defn
			boolean redef = ctx.redefinable(methodKey, ClojureLowering.NIL_CONST);
			ctx.globals.put(methodKey, redef ? ClojureLowering.Kind.VARIABLE : ClojureLowering.Kind.FUNCTION);
			if (redef) {
				ctx.globalDirectFuns.remove(methodKey);
			}
			else {
				ctx.settableFunctions.add(methodKey);
			}
			ctx.macros.remove(methodKey); // a definition wins over the macro it shadows
		}
		return def;
	}

	/**
	 * The pre-scan half of {@code definterface}: registers the interface (parsed pure, so
	 * parsing twice is harmless) plus its name, so a use may stand above the definition,
	 * like {@code defn}. The interface has no host class here; its binary name is only
	 * the key a {@code deftype} or {@code reify} body stores its methods under.
	 */
	static ClojureLowering.DefinedInterface declareInterface(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 2, "definterface takes a name and methods");
		String name = ClojureLowerUtil.plainName(items.get(1), "definterface");
		String key = ctx.intern(name, ClojureLowerUtil.nameIsPrivate(items.get(1)));
		ClojureLowering.DefinedInterface def = parseInterface(ctx, name, items);
		ctx.definedInterfaces.put(key, def);
		ctx.globals.put(key, ClojureLowering.Kind.VARIABLE);
		ctx.macros.remove(key); // a definition wins over the macro it shadows
		return def;
	}

	/**
	 * The interface a name resolves to: the current namespace's own, a referred one, one
	 * reached through an alias or its namespace's full name, or the class name the
	 * oracle's lookup answers -- the binary name {@code my.p.I} a {@code definterface}
	 * binds, or an imported short name of one; null when it names none.
	 */
	static ClojureLowering.@Nullable DefinedInterface definedInterfaceOf(ClojureLowering ctx, String name) {
		if (ctx.isLocal(name)) {
			return null;
		}
		String key = ctx.resolveVar(name);
		if (key != null) {
			ClojureLowering.DefinedInterface own = ctx.definedInterfaces.get(key);
			if (own != null) {
				return own;
			}
		}
		// a class name resolves wherever its short name does: the binary name as
		// written, or the fully qualified name an import gives the short spelling
		String binary = ClojureNamespaceLowering.resolveClass(ctx, name);
		for (ClojureLowering.DefinedInterface declared : ctx.definedInterfaces.values()) {
			if (declared.binaryName().equals(name) || declared.binaryName().equals(binary)) {
				return declared;
			}
		}
		return null;
	}

	/**
	 * Parses a {@code definterface} datum without emitting: the binary name and every
	 * method with its parameter counts, the target included. A signature is the method
	 * name over one parameter vector, {@code (m [x y])}, each parameter a plain symbol (a
	 * type hint rides along, read only for the duplicate method's signature); a signature
	 * without one, {@code (m)}, is a zero-argument method, like the oracle's. A repeated
	 * signature is the oracle's {@code ClassFormatError}, naming the duplicate with its
	 * signature.
	 */
	static ClojureLowering.DefinedInterface parseInterface(ClojureLowering ctx, String name, List<LispVal> items) {
		String binary = ctx.currentNs.replace('-', '_') + "." + name;
		Map<String, Set<Integer>> methods = new LinkedHashMap<>();
		Set<String> signatures = new HashSet<>();
		for (int i = 2; i < items.size(); i++) {
			List<LispVal> parts = ClojureLowerUtil.items(ClojureLowerUtil.stripMeta(items.get(i)));
			if (parts == null || parts.isEmpty() || !(ClojureLowerUtil.stripMeta(parts.get(0)) instanceof LispSymbol)) {
				throw new LispReadException("definterface takes method signatures, not " + items.get(i).print());
			}
			String method = ((LispSymbol) ClojureLowerUtil.stripMeta(parts.get(0))).name();
			List<LispVal> params;
			if (parts.size() == 1) {
				params = List.of();
			}
			else if (parts.size() == 2
					&& ClojureBindingLowering.isVectorDatum(ClojureLowerUtil.stripMeta(parts.get(1)))) {
				params = ClojureLowerUtil.bindingItems(ClojureLowerUtil.stripMeta(parts.get(1)),
						"the method " + method + " of");
			}
			else {
				throw new LispReadException("definterface takes method signatures, not " + items.get(i).print());
			}
			LispVal given = parts.get(0);
			List<String> tags = new ArrayList<>();
			for (LispVal param : params) {
				if (!(ClojureLowerUtil.stripMeta(param) instanceof LispSymbol)) {
					throw new LispReadException(
							"definterface method " + method + " takes parameter names, not " + param.print());
				}
				tags.add(hintOf(param));
			}
			String signature = "(" + String.join("", tags.stream().map(tag -> descriptorOf(ctx, tag)).toList()) + ")"
					+ descriptorOf(ctx, hintOf(given));
			ClojureLowerUtil.isTrue(signatures.add(method + signature), "Duplicate method name \"" + method
					+ "\" with signature \"" + signature + "\" in class file " + binary);
			methods.computeIfAbsent(method, ignored -> new LinkedHashSet<>()).add(params.size() + 1);
		}
		Map<String, Set<Integer>> frozen = new LinkedHashMap<>();
		methods.forEach((method, counts) -> frozen.put(method, Set.copyOf(counts)));
		// Declaration order, not Map.copyOf's: its iteration order is unspecified and
		// differs between a JVM and a native image, which the binary's dump would
		// show as a reordered defined-interface row (.kb/clojure-frontend.md,
		// "Host classes").
		return new ClojureLowering.DefinedInterface(binary, Collections.unmodifiableMap(frozen));
	}

	/**
	 * The {@code ^...} type hint of a method or parameter datum: the bare symbol, or a
	 * {@code {:tag ...}} map's tag; null when it carries none. Hints never affect
	 * dispatch here; only the duplicate method's signature reads them.
	 */
	private static @Nullable String hintOf(LispVal datum) {
		List<LispVal> parts = ClojureLowerUtil.items(datum);
		while (parts != null && parts.size() == 3
				&& ClojureLowerUtil.isSymbolNamed(parts.get(0), ClojureLowerUtil.READER_META)) {
			LispVal meta = parts.get(2);
			if (meta instanceof LispSymbol tag && !tag.name().startsWith(":")) {
				return tag.name();
			}
			List<LispVal> entries = ClojureLowerUtil.items(meta);
			if (entries != null && !entries.isEmpty() && ClojureLowerUtil.isSymbolNamed(entries.get(0), "%hash-map")) {
				for (int i = 1; i + 1 < entries.size(); i += 2) {
					if (entries.get(i) instanceof LispSymbol key && key.name().equals(":tag")
							&& entries.get(i + 1) instanceof LispSymbol tag) {
						return tag.name();
					}
				}
			}
			datum = parts.get(1);
			parts = ClojureLowerUtil.items(datum);
		}
		return null;
	}

	/**
	 * A hint's JVM descriptor, the oracle's {@code gen-interface} spelling: primitives
	 * and the array words by letter, a class by its binary name, anything unhinted or
	 * unresolvable {@code Object}.
	 */
	private static String descriptorOf(ClojureLowering ctx, @Nullable String tag) {
		if (tag == null) {
			return "Ljava.lang.Object;";
		}
		String descriptor = switch (tag) {
			case "boolean" -> "Z";
			case "byte" -> "B";
			case "char" -> "C";
			case "short" -> "S";
			case "int" -> "I";
			case "long" -> "J";
			case "float" -> "F";
			case "double" -> "D";
			case "void" -> "V";
			case "booleans" -> "[Z";
			case "bytes" -> "[B";
			case "chars" -> "[C";
			case "shorts" -> "[S";
			case "ints" -> "[I";
			case "longs" -> "[J";
			case "floats" -> "[F";
			case "doubles" -> "[D";
			case "objects" -> "[Ljava.lang.Object;";
			default -> null;
		};
		if (descriptor != null) {
			return descriptor;
		}
		String binary;
		try {
			binary = ClojureNamespaceLowering.resolveClass(ctx, tag);
		}
		catch (LispReadException ex) {
			binary = tag;
		}
		return "L" + binary + ";";
	}

	/**
	 * {@code (definterface name sig...)}: registers the interface and binds its name to
	 * its class value ({@link #typeClassForm}: the host's interface stub where the host
	 * makes one, else the binary name), the value the form answers, like the oracle's
	 * class object is a value. The name is an ordinary var, so {@code resolve},
	 * redefinition and a later session buffer see it; {@code instance?} and the
	 * {@code deftype}/{@code reify} bodies read the interface itself, not the var.
	 */
	static LispVal definterfaceForms(ClojureLowering ctx, LispVal form, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 2, "definterface takes a name and methods");
		ClojureLowering.DefinedInterface def = declareInterface(ctx, items);
		LispVal value = ctx.hostTarget
				? ClojureLowerUtil.list(ClojureRunTime.EMBEDDED,
						typeClassForm(def.binaryName(), INTERFACE_FLAGS, List.of()))
				: LispString.literal(def.binaryName());
		return ClojureBindingLowering.def(ctx, form, List.of(ClojureLowerUtil.sym("def"), items.get(1), value));
	}

	/**
	 * The protocol a name resolves to: the current namespace's own, a referred one, or
	 * one reached through an alias or its namespace's full name; null when it names none.
	 */
	static ClojureLowering.@Nullable ProtocolDef protocolOf(ClojureLowering ctx, String name) {
		String key = ctx.isLocal(name) ? null : ctx.resolveVar(name);
		return key == null ? null : ctx.protocols.get(key);
	}

	/**
	 * The protocols a {@code defrecord}/{@code deftype} body names (var keys) and the
	 * protocol methods it implements, as {@link ClojureLowering#inlineMethodKey}s: read
	 * leniently, since the pre-scan meets the datum before its checks run (the definition
	 * refuses what is malformed), and a group naming no known protocol contributes
	 * nothing. A method belongs to its group's protocol when that one declares it, else
	 * to the first protocol of the body that does, since a method stands under any group
	 * ({@link #typeBody}); one no protocol declares is an interface's or
	 * {@code Object}'s.
	 */
	private record BodyProtocols(Set<String> protocols, Set<String> methods) {

		static BodyProtocols of(ClojureLowering ctx, List<LispVal> items) {
			List<LispVal> body = items.subList(3, items.size());
			Set<String> protocols = new LinkedHashSet<>();
			for (LispVal datum : body) {
				String key = protocolKeyOf(ctx, datum);
				if (key != null) {
					protocols.add(key);
				}
			}
			Set<String> inline = new HashSet<>();
			String protocolKey = null;
			for (LispVal datum : body) {
				if (datum instanceof LispSymbol s && !s.name().startsWith(":")) {
					protocolKey = protocolKeyOf(ctx, datum);
				}
				else if (ClojureLowerUtil.items(datum) instanceof List<LispVal> impl && !impl.isEmpty()
						&& ClojureLowerUtil.stripMeta(impl.get(0)) instanceof LispSymbol method) {
					String owner = declaresMethod(ctx, protocolKey, methodName(method.name())) ? protocolKey : null;
					for (String key : protocols) {
						if (owner == null && declaresMethod(ctx, key, methodName(method.name()))) {
							owner = key;
						}
					}
					if (owner != null) {
						inline.add(ClojureLowering.inlineMethodKey(owner, method.name()));
					}
				}
			}
			return new BodyProtocols(protocols, inline);
		}

		/** Whether the protocol of the var key declares the method. */
		private static boolean declaresMethod(ClojureLowering ctx, @Nullable String protocolKey, String method) {
			ClojureLowering.ProtocolDef def = protocolKey == null ? null : ctx.protocols.get(protocolKey);
			return def != null && def.methods().contains(method);
		}

		/** The var key of the protocol a group symbol names, or null. */
		private static @Nullable String protocolKeyOf(ClojureLowering ctx, LispVal datum) {
			if (!(datum instanceof LispSymbol s) || s.name().startsWith(":")) {
				return null;
			}
			String key = ctx.isLocal(s.name()) ? null : ctx.lookupVar(s.name());
			return key != null && ctx.protocols.containsKey(key) ? key : null;
		}

	}

	/**
	 * The interface a protocol defines, as the oracle names it: its namespace and name
	 * munged ({@code my-app.core/my-p?} is {@code my_app.core.my_p_QMARK_}).
	 */
	static String interfaceName(String protocolKey) {
		int slash = protocolKey.indexOf('/');
		return ClojureLowerUtil.munge(protocolKey.substring(0, slash)) + "."
				+ ClojureLowerUtil.munge(protocolKey.substring(slash + 1));
	}

	/**
	 * The protocol whose interface is the class name, with its var key, or null.
	 */
	static Map.@Nullable Entry<String, ClojureLowering.ProtocolDef> protocolOfInterface(ClojureLowering ctx,
			String className) {
		for (Map.Entry<String, ClojureLowering.ProtocolDef> protocol : ctx.protocols.entrySet()) {
			if (interfaceName(protocol.getKey()).equals(className)) {
				return protocol;
			}
		}
		return null;
	}

	/**
	 * {@code instance?} of a protocol's interface: a record or deftype whose body names
	 * the protocol (read off the tag registry when the test runs, so a type defined after
	 * the site answers too), or a reify holding a row under its site's tag in the
	 * protocol's body table (every protocol its body names has one, and no extension
	 * reaches the tag). An extension row is no interface, like the oracle.
	 */
	static LispVal implementsForm(ClojureLowering ctx, Map.Entry<String, ClojureLowering.ProtocolDef> protocol,
			LispVal value) {
		ctx.usedProtocols = true;
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-IMPLEMENTS-P"), value,
				protocol.getValue().inlineTable(), LispString.literal(protocol.getKey()));
	}

	/**
	 * The pre-scan half of {@code defrecord}/{@code deftype}: registers the type plus its
	 * constructors in the current namespace, so a constructor call may stand above the
	 * definition, like {@code defn}. The type name itself is no value (the oracle answers
	 * a host class, which no wasm backend has).
	 */
	static ClojureLowering.TypeDef declareRecordType(ClojureLowering ctx, List<LispVal> items) {
		boolean record = ClojureLowerUtil.isSymbolNamed(items.get(0), "defrecord");
		String name = ClojureLowerUtil.plainName(items.get(1), record ? "defrecord" : "deftype");
		List<String> fields = recordFields(ctx, items);
		List<String> mutable = mutableFields(ctx, items);
		ClojureLowerUtil.isTrue(!record || mutable.isEmpty(),
				":volatile-mutable or :unsynchronized-mutable not supported for record fields");
		BodyProtocols body = BodyProtocols.of(ctx, items);
		List<String> interfaces = interfaceNames(ctx, items.subList(3, items.size()), record ? "defrecord" : "deftype",
				record);
		ClojureLowering.TypeDef def = new ClojureLowering.TypeDef(record, fields, name,
				ctx.currentNs.replace('-', '_') + "." + name, mutable, body.methods(), body.protocols(), interfaces,
				-1);
		ctx.declareType(name, def);
		ctx.globals.put(ctx.intern("->" + name, false), ClojureLowering.Kind.FUNCTION);
		if (record) {
			ctx.globals.put(ctx.intern("map->" + name, false), ClojureLowering.Kind.FUNCTION);
		}
		return def;
	}

	/**
	 * Parses a {@code defprotocol} datum without emitting: the name's method names in
	 * definition order, with the table and default globals. Docstrings and attr maps are
	 * skipped, like {@code defn} and {@code defmulti}; a signature is the method name
	 * over one parameter vector per arity, {@code (m [x] [x y] "doc")}, each taking the
	 * target first, like the oracle's.
	 */
	static ClojureLowering.ProtocolDef parseProtocol(ClojureLowering ctx, String key, String name,
			List<LispVal> items) {
		int at = 2;
		if (at < items.size() && items.get(at) instanceof LispString) {
			at++; // the docstring
		}
		if (at < items.size() && ClojureBindingLowering.isAttrMap(items.get(at))) {
			at++; // the attr map
		}
		boolean viaMetadata = false;
		for (; at + 1 < items.size() && items.get(at) instanceof LispSymbol opt
				&& opt.name().startsWith(":"); at += 2) {
			if (opt.name().equals(":extend-via-metadata")) {
				LispVal flag = items.get(at + 1);
				ClojureLowerUtil.isTrue(
						flag instanceof LispSymbol f
								&& (f.name().equals("true") || f.name().equals("false") || f.name().equals("nil")),
						"extend-via-metadata takes true or false, not "
								+ (flag instanceof LispSymbol named ? named.name() : flag.print()));
				viaMetadata = ((LispSymbol) flag).name().equals("true");
			}
			else {
				throw new LispReadException("defprotocol option " + opt.name() + " is not supported yet");
			}
		}
		Set<String> methods = new LinkedHashSet<>();
		Map<String, Set<Integer>> arities = new HashMap<>();
		Map<String, List<LispVal>> arglists = new LinkedHashMap<>();
		for (; at < items.size(); at++) {
			List<LispVal> sig = ClojureLowerUtil.items(items.get(at));
			if (sig == null || sig.isEmpty() || !(ClojureLowerUtil.stripMeta(sig.get(0)) instanceof LispSymbol)) {
				throw new LispReadException("defprotocol takes method signatures, not " + items.get(at).print());
			}
			String method = ((LispSymbol) ClojureLowerUtil.stripMeta(sig.get(0))).name();
			ClojureLowerUtil.isTrue(!method.startsWith(":"),
					"defprotocol takes method signatures, not " + items.get(at).print());
			ClojureLowerUtil.isTrue(methods.add(method), "Function " + method + " in protocol " + name
					+ " was redefined. Specify all arities in single definition.");
			int marg = 1;
			if (marg < sig.size() && sig.get(marg) instanceof LispString) {
				marg++; // a docstring ahead of the parameter vectors
			}
			Set<Integer> counts = new LinkedHashSet<>();
			List<LispVal> vectors = new ArrayList<>();
			for (; marg < sig.size()
					&& ClojureBindingLowering.isVectorDatum(ClojureLowerUtil.stripMeta(sig.get(marg))); marg++) {
				List<LispVal> params = ClojureLowerUtil.bindingItems(ClojureLowerUtil.stripMeta(sig.get(marg)),
						"the method " + method + " of");
				ClojureLowerUtil.isTrue(!params.isEmpty(),
						"Definition of function " + method + " in protocol " + name + " must take at least one arg.");
				ClojureLowerUtil.isTrue(counts.add(params.size()),
						"defprotocol " + name + " declares " + method + " twice with " + params.size() + " parameters");
				vectors.add(ClojureLowerUtil.stripMeta(sig.get(marg)));
			}
			ClojureLowerUtil.isTrue(!counts.isEmpty(),
					"a defprotocol method signature is its name over one parameter vector per arity, not "
							+ items.get(at).print());
			arities.put(method, Set.copyOf(counts));
			// the parameter vectors the oracle's :sigs carries, in declaration order
			arglists.put(method, List.copyOf(vectors));
		}
		String var = ClojureLowering.varSym(key).name();
		return new ClojureLowering.ProtocolDef(key, methods, arities, arglists, new LispSymbol(var + "%methods"),
				new LispSymbol(var + "%default"), viaMetadata ? new LispSymbol(var + "%inline") : null,
				REDUCER_ROWS.get(key));
	}

	/**
	 * The library functions storing a record's, deftype's or reify's row of the two
	 * reducing protocols of {@code clojure.core.protocols}, by the protocol's var key:
	 * {@code reduce} and the verbs built on it hand such a value to its
	 * {@code CollReduce} row, {@code reduce-kv} to its {@code IKVReduce} row
	 * ({@code clojure.lisp}, "CollReduce and IKVReduce"). The store is what makes a value
	 * of the reducible family ({@link ClojureArms.Family#REDUCIBLE}): a program storing
	 * none has the arms of those verbs folded.
	 */
	private static final Map<String, String> REDUCER_ROWS = Map.of("clojure.core.protocols/CollReduce",
			"RONTOLISP::%CLOJURE-COLL-REDUCER-ROW", "clojure.core.protocols/IKVReduce",
			"RONTOLISP::%CLOJURE-KV-REDUCER-ROW");

	/**
	 * {@code (defprotocol name doc? (method [target & args] doc?)...)}: a method-table
	 * global plus an {@code Object}-default global per protocol, one dispatcher
	 * {@code defun} per method, and the protocol name bound to its table. A call
	 * dispatches on the target's tag (exact match, then the {@code Object} row); a miss
	 * with no {@code Object} row signals, like the oracle.
	 */
	static List<LispVal> defprotocolForms(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 2, "defprotocol takes a name and methods");
		String name = ClojureLowerUtil.plainName(items.get(1), "defprotocol");
		String key = ClojureLowering.varKey(ctx.currentNs, name);
		ClojureLowering.ProtocolDef def = declareProtocol(ctx, items);
		boolean redefines = ctx.loweredProtocols.containsKey(def.key());
		boolean previousInline = redefines && Boolean.TRUE.equals(ctx.loweredProtocols.get(def.key()));
		ctx.loweredProtocols.put(def.key(), def.inlineVar() != null);
		List<LispVal> forms = new ArrayList<>();
		if (!redefines) {
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.methodsVar(),
					ClojureCollectionLowering.makeTable()));
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.defaultVar(), ClojureLowering.NIL_CONST));
		}
		else {
			// a re-executed definition keeps the method table, its extension rows and
			// the Object row, dropping the body implementations: a record's or
			// deftype's (their type tags forget the protocol, and their rows go) and a
			// reify's row; a definition with an inline table always starts a fresh one
			boolean dropRows = def.inlineVar() == null || !previousInline;
			for (ClojureLowering.TypeDef type : ctx.types.values()) {
				type.protocols().remove(def.key());
			}
			List<LispVal> tags = dropRows ? ctx.reifyTags.getOrDefault(def.key(), List.of()) : List.of();
			LispVal tagList = tags.isEmpty() ? ClojureLowering.NIL_CONST
					: ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), tags);
			LispVal cleanup = ClojureLowerUtil.list(new LispSymbol(FORGET_PROTOCOL_BODIES), def.methodsVar(),
					LispString.literal(def.key()), dropRows ? ClojureLowering.TRUE_CONST : ClojureLowering.NIL_CONST,
					tagList);
			forms.add(
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.methodsVar(),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("boundp"),
											ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), def.methodsVar())),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), def.methodsVar(),
											ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), cleanup,
													def.methodsVar()),
											ClojureCollectionLowering.makeTable()),
									ClojureCollectionLowering.makeTable())));
			// the Object row stays where the earlier definition installed one; an
			// unexecuted earlier form leaves the global unbound
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("boundp"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), def.defaultVar())),
					ClojureLowering.NIL_CONST,
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.defaultVar(), ClojureLowering.NIL_CONST)));
		}
		if (def.inlineVar() != null) {
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.inlineVar(),
					ClojureCollectionLowering.makeTable()));
		}
		for (String method : def.methods()) {
			forms.addAll(dispatcherForms(ctx, method, def, walks(ctx, def)));
			String methodKey = ClojureLowering.varKey(ctx.currentNs, method);
			if (ctx.globals.get(methodKey) == ClojureLowering.Kind.VARIABLE) {
				// the value cell every call reads, validating and notifying like the
				// oracle's bindRoot, so alter-var-root and with-redefs reach the calls
				LispSymbol cell = ClojureLowering.varSym(methodKey);
				forms.add(ClojureStateLowering.varStore(ctx, cell,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), cell), methodKey));
			}
		}
		// the protocol's value is the oracle's map (its interface under :on and
		// :on-interface, its methods' signatures under :sigs, the method map), the
		// extensions beside it under :impls; a value arm resolves it through the
		// registry the register call populates, and the definition answers it
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"),
				ClojureLowering.varSym(ClojureLowering.varKey(ctx.currentNs, name)), registerProtocol(ctx, def, key)));
		ctx.usedProtocols = true;
		// the value arms resolve the protocol's tables through the registry: the
		// record holds getters over the globals (a re-executed defprotocol rebinds
		// them, and the getters read the new ones like the calls do), an ensurer
		// and a clearer over the default, the walk flag and the guard the final
		// pass settled, the method names an extend entry must keyword-name, the
		// reducing method's keyword a typed row filters on, and the var key and
		// interface name a body-implementation refusal reports, so a captured old
		// table reads what it reads like the calls do; the store answers the value
		// map, so the definition answers it
		return forms;
	}

	/**
	 * The registry store of a {@code defprotocol}: the record beside the protocol's
	 * methods table, answering the protocol's value map. The record carries the reducing
	 * method's keyword (g43: the keyword a typed row filters on, never the row writer
	 * itself, so loading a reducing protocol names no arm producer), the protocol's var
	 * key and interface name (what the run-time {@code extend}'s body-implementation
	 * refusal reports), and a setter over the default (what a run-time extend writes).
	 * The value map is the oracle's shape: its interface under {@code :on} and
	 * {@code :on-interface}, its methods under {@code :sigs} (each a keyword to its name,
	 * parameter vectors and doc), the method map, and the extensions beside them under
	 * {@code :impls}. A value arm resolves the map through this registry, and the
	 * run-time {@code extend} reads the record's tables.
	 * @param ctx the hub
	 * @param def the protocol
	 * @param key the protocol's var key
	 * @return the register call
	 */
	static LispVal registerProtocol(ClojureLowering ctx, ClojureLowering.ProtocolDef def, String key) {
		List<LispVal> names = new ArrayList<>();
		// sorted: the emitted program is the same on every lowering
		for (String name : new TreeSet<>(def.methods())) {
			names.add(LispString.literal(name));
		}
		LispVal guard = guardClosure(ctx, def);
		return ClojureLowerUtil.list(new LispSymbol(REGISTER_PROTOCOL), def.methodsVar(), getter(def.methodsVar()),
				def.inlineVar() == null ? ClojureLowering.NIL_CONST : getter(def.inlineVar()), getter(def.defaultVar()),
				ensurer(def.defaultVar()), walks(ctx, def) ? ClojureLowering.TRUE_CONST : ClojureLowering.NIL_CONST,
				guard == null ? ClojureLowering.NIL_CONST : guard, ctx.quote(ClojureLowerUtil.list(names)),
				reducerKeyword(def), LispString.literal(key), LispString.literal(interfaceName(key)),
				clearer(def.defaultVar()), valueDatum(ctx, def, key));
	}

	/**
	 * The datum the register call builds the protocol's value from
	 * ({@link #registerProtocol}): a quoted map of the oracle's shape, less {@code :var}
	 * and {@code :method-builders}, which no verb here reads.
	 * @param ctx the hub
	 * @param def the protocol
	 * @param key the protocol's var key
	 * @return the quoted map
	 */
	private static LispVal valueDatum(ClojureLowering ctx, ClojureLowering.ProtocolDef def, String key) {
		List<LispVal> map = new ArrayList<>();
		map.add(new LispSymbol("%hash-map"));
		// :on is the oracle's symbol of the interface (what deftype and defrecord read a
		// protocol group's interface off); :on-interface its class, a keyword here
		map.add(new LispSymbol(":on"));
		map.add(new LispSymbol(interfaceName(key)));
		map.add(new LispSymbol(":on-interface"));
		map.add(new LispSymbol(":" + interfaceName(key)));
		map.add(new LispSymbol(":sigs"));
		List<LispVal> sigs = new ArrayList<>();
		sigs.add(new LispSymbol("%hash-map"));
		List<LispVal> methodMap = new ArrayList<>();
		methodMap.add(new LispSymbol("%hash-map"));
		for (String method : def.methods()) {
			sigs.add(new LispSymbol(":" + method));
			List<LispVal> sig = new ArrayList<>();
			sig.add(new LispSymbol("%hash-map"));
			sig.add(new LispSymbol(":tag"));
			sig.add(ClojureLowering.NIL_CONST);
			sig.add(new LispSymbol(":name"));
			sig.add(new LispSymbol(method));
			sig.add(new LispSymbol(":arglists"));
			sig.add(ClojureLowerUtil.list(Objects.requireNonNull(def.arglists().get(method))));
			sig.add(new LispSymbol(":doc"));
			sig.add(ClojureLowering.NIL_CONST);
			sigs.add(ClojureLowerUtil.list(sig));
			methodMap.add(new LispSymbol(":" + method));
			methodMap.add(new LispSymbol(":" + method));
		}
		map.add(ClojureLowerUtil.list(sigs));
		map.add(new LispSymbol(":method-map"));
		map.add(ClojureLowerUtil.list(methodMap));
		return ctx.quote(ClojureLowerUtil.list(map));
	}

	/**
	 * The reducing method's keyword a typed {@code extend} row filters on (g43): the
	 * keyword of {@code clojure.core.protocols}' {@code CollReduce} or {@code IKVReduce},
	 * nil for any other protocol. The registry carries the keyword rather than the row
	 * writer ({@link ClojureLowering.ProtocolDef#reducerRow}), so registering such a
	 * protocol -- loading {@code clojure.core.protocols} -- names no
	 * {@link ClojureArms.Family#REDUCIBLE} producer and a program extending one to no
	 * typed row keeps every arm folded.
	 */
	private static LispVal reducerKeyword(ClojureLowering.ProtocolDef def) {
		if (def.reducerRow() == null) {
			return ClojureLowering.NIL_CONST;
		}
		if (def.reducerRow().equals("RONTOLISP::%CLOJURE-KV-REDUCER-ROW")) {
			return ClojureCollectionLowering.keywordForm("kv-reduce");
		}
		return ClojureCollectionLowering.keywordForm("coll-reduce");
	}

	/**
	 * A getter over a protocol global: the zero-argument closure the registry record
	 * reads the current table through.
	 * @param global the methods, inline or default global
	 * @return the getter
	 */
	private static LispVal getter(LispSymbol global) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(), global);
	}

	/**
	 * An ensurer over a protocol's default global: the zero-argument closure the registry
	 * record makes the {@code Object} table through on the first {@code extend} to
	 * {@code Object}, answering it (what the head call's store reads).
	 * @param global the default global
	 * @return the ensurer
	 */
	private static LispVal ensurer(LispSymbol global) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(), ClojureLowerUtil.list(
				ClojureLowerUtil.sym("or"), global,
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"), global, ClojureCollectionLowering.makeTable())));
	}

	/**
	 * A setter over a protocol's default global: the rest-args closure the registry
	 * record sets the {@code Object} row through -- nil (dropped on a nil method map) or
	 * the fresh table or raw map a run-time {@code extend} replaces it with (g43).
	 * @param global the default global
	 * @return the setter
	 */
	private static LispVal clearer(LispSymbol global) {
		LispSymbol fresh = new LispSymbol("fresh");
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(List.of(ClojureLowering.AMPERSAND_REST, fresh)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), global,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), fresh)));
	}

	/**
	 * The guard closure the registry record carries: the interfaces' own tests over the
	 * value, like the head call's guard ({@link #interfaceGuard}) but as a function of
	 * the run-time value; null where the head asks none (or the protocol walks, which
	 * answers without one).
	 * @param ctx the hub
	 * @param def the protocol
	 * @return the closure, or null
	 */
	private static @Nullable LispVal guardClosure(ClojureLowering ctx, ClojureLowering.ProtocolDef def) {
		if (walks(ctx, def)) {
			return null;
		}
		Set<String> tests = ctx.interfaceGuards.get(def.methodsVar().name());
		if (tests == null || tests.isEmpty()) {
			return null;
		}
		LispSymbol value = ctx.freshTemp();
		List<LispVal> disjuncts = new ArrayList<>();
		for (String test : new TreeSet<>(tests)) {
			disjuncts.add(ClojureLowerUtil.list(new LispSymbol(test), value));
		}
		// an if around the disjunction, like the head call's guard: the arm
		// strip folds a test away, and a guard of nothing folded answers nil
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(List.of(value)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("or"), disjuncts), ClojureLowering.TRUE_CONST,
						ClojureLowering.NIL_CONST));
	}

	/**
	 * The function cell of a protocol method's dispatcher, which a call of the method off
	 * its value -- {@code (.m x)} -- names: the var's own, or one of its own where a
	 * store of the var's root re-points that, as no store reaches the oracle's interface
	 * method.
	 * @param ctx the hub
	 * @param methodKey the method's var key
	 * @return the cell
	 */
	static LispSymbol dispatcherCell(ClojureLowering ctx, String methodKey) {
		LispSymbol cell = ClojureLowering.varSym(methodKey);
		return ctx.repointsRoots() ? new LispSymbol(cell.name() + "%dispatch") : cell;
	}

	/** The definition of a protocol method's var: {@link #dispatcherDefun} its root. */
	private static List<LispVal> dispatcherForms(ClojureLowering ctx, String method, ClojureLowering.ProtocolDef def,
			boolean walking) {
		List<LispVal> forms = new ArrayList<>(List.of(dispatcherDefun(ctx, method, def, walking)));
		if (ctx.repointsRoots()) {
			String key = ClojureLowering.varKey(def.key().substring(0, def.key().indexOf('/')), method);
			forms.addAll(ctx.repointed(key,
					ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), dispatcherCell(ctx, key))));
		}
		return forms;
	}

	/**
	 * One protocol-method dispatcher: the {@code &rest} shape {@code defmulti} takes, so
	 * arities (fixed or variadic) fall out of the stored lambda. No arguments signals the
	 * wrong-count error instead of dispatching on nil, like the oracle's arity error. A
	 * protocol declared {@code :extend-via-metadata true} looks in three places, in the
	 * oracle's order: the inline table (a body implementation), the target's metadata
	 * under the protocol-qualified method symbol (invoked like any {@code IFn}), then the
	 * extension rows and the {@code Object} default. {@code walking} asks the protocol
	 * runtime's walk ahead of the {@code Object} row ({@link #walks}); without it, the
	 * interface guard the pass before learned guards the walk ({@link #interfaceGuard}).
	 */
	static LispVal dispatcherDefun(ClojureLowering ctx, String method, ClojureLowering.ProtocolDef def,
			boolean walking) {
		String ns = def.key().substring(0, def.key().indexOf('/'));
		String protocol = def.key().substring(def.key().indexOf('/') + 1);
		LispSymbol args = ctx.freshTemp();
		LispSymbol tag = ctx.freshTemp();
		LispSymbol miss = ctx.freshTemp();
		LispSymbol inner = ctx.freshTemp();
		LispSymbol found = ctx.freshTemp();
		LispSymbol chosen = ctx.freshTemp();
		// the tag's row, else the Object row of this method, else the miss; nil
		// never consults the Object row (g43: the oracle guards its default
		// behind the value's class), and a non-table default -- a non-map method
		// map an extend stored as-is, like the oracle's assoc-in -- holds no
		// method either
		LispVal target = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args);
		LispVal defaultRow = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("hash-table-p"), def.defaultVar()),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), ClojureCollectionLowering.keywordForm(method),
						def.defaultVar(), miss),
				miss);
		LispVal objectRow = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), target), miss, defaultRow);
		if (walking) {
			// a walked class's row ahead of the Object row, like the oracle's
			// superclass chain and interfaces
			LispSymbol up = ctx.freshTemp();
			objectRow = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
					ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(up,
							ClojureLowerUtil.list(new LispSymbol(PROTOCOL_SUPER),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args), def.methodsVar(),
									ClojureCollectionLowering.keywordForm(method), miss)))),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), up, miss), objectRow, up));
		}
		else {
			LispVal guard = interfaceGuard(ctx, def, ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args));
			if (guard != null) {
				// a typed value or a record implementing an interface extended under a
				// core kind takes the interface's row, behind the interfaces' own tests:
				// arms a program storing no row of their families sheds, leaving the
				// plain lookup (a fixed name, so no temporary shifts)
				LispSymbol up = new LispSymbol(WALKED_ROW);
				LispVal walked = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
						ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(up,
								ClojureLowerUtil.list(new LispSymbol(PROTOCOL_SUPER),
										ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args), def.methodsVar(),
										ClojureCollectionLowering.keywordForm(method), miss)))),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), up, miss), objectRow, up));
				objectRow = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), guard, walked, objectRow);
			}
		}
		LispVal extended = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(
						ClojureLowerUtil.list(inner,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), tag, def.methodsVar(), miss)),
						ClojureLowerUtil.list(found, rowMethod(inner, miss, method)),
						ClojureLowerUtil.list(chosen, ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), found, miss), objectRow, found)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), chosen, miss),
						ClojureRefusals.refusal(ClojureRefusals.ILLEGAL_ARGUMENT,
								LispString.literal("No implementation of method :" + method + " of protocol :"
										+ protocol + " found")),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), chosen, args)));
		if (def.inlineVar() != null) {
			LispSymbol direct = ctx.freshTemp();
			LispSymbol viaMeta = ctx.freshTemp();
			LispVal metaKey = ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"),
					ClojureLowerUtil.idSym(ClojureLowering.varKey(ns, method)));
			LispVal metaOrExtended = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
					ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(viaMeta,
							ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-META-METHOD"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args), metaKey)))),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), viaMeta, ctx.callableApply(viaMeta, args),
							extended));
			extended = ClojureLowerUtil
				.list(ClojureLowerUtil.sym("let*"),
						ClojureLowerUtil
							.list(List.of(
									ClojureLowerUtil.list(inner,
											ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), tag, def.inlineVar(),
													miss)),
									ClojureLowerUtil.list(direct, rowMethod(inner, miss, method)))),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), direct, miss), metaOrExtended,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), direct, args)));
		}
		LispVal lookup = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(
						ClojureLowerUtil.list(tag,
								ClojureLowerUtil.list(new LispSymbol(PROTOCOL_TAG),
										ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args))),
						ClojureLowerUtil.list(miss,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)))),
				extended);
		LispVal body = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), args),
				ClojureRefusals.refusal(ClojureRefusals.ARITY,
						LispString.literal("wrong number of arguments passed to: " + method)),
				lookup);
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"),
				dispatcherCell(ctx, ClojureLowering.varKey(ns, method)),
				ClojureLowerUtil.list(List.of(ClojureLowering.AMPERSAND_REST, args)), body);
	}

	/**
	 * The method lambda a tag's row holds, or {@code miss}: {@code row} is the tag's
	 * inner table (or {@code miss} when the tag has none). A non-table row -- a non-map
	 * method map an {@code extend} stored as-is, like the oracle's {@code assoc-in} --
	 * holds no method, like the oracle (g43).
	 */
	private static LispVal rowMethod(LispSymbol row, LispSymbol miss, String method) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("hash-table-p"), row), ClojureLowerUtil
					.list(ClojureLowerUtil.sym("gethash"), ClojureCollectionLowering.keywordForm(method), row, miss),
				miss);
	}

	/**
	 * Stores one method row in a protocol's table: the tag's inner table (made on first
	 * use) mapping the method keyword to the lambda. Later rows win, like the oracle.
	 */
	static LispVal methodStoreForm(ClojureLowering ctx, LispSymbol methodsVar, LispVal key, String method,
			LispVal lambda) {
		return methodStoreForm(ctx, methodsVar, key, ClojureCollectionLowering.keywordForm(method), lambda);
	}

	/**
	 * {@link #methodStoreForm(ClojureLowering, LispSymbol, LispVal, String, LispVal)}
	 * under the method keyword a form answers.
	 */
	private static LispVal methodStoreForm(ClojureLowering ctx, LispSymbol methodsVar, LispVal key, LispVal methodKey,
			LispVal lambda) {
		LispSymbol inner = ctx.freshTemp();
		LispSymbol miss = ctx.freshTemp();
		LispVal ensure = ClojureLowerUtil
			.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), inner, miss),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, methodsVar), ClojureLowerUtil
								.list(ClojureLowerUtil.sym("setf"), inner, ClojureCollectionLowering.makeTable())),
					inner);
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(
						ClojureLowerUtil.list(miss,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)),
						ClojureLowerUtil.list(inner,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, methodsVar, miss)))),
				ensure, ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), methodKey, inner), lambda));
	}

	/**
	 * The row a body naming a protocol with no method stores: the tag's inner table, made
	 * when absent, so the type satisfies and extends the protocol and a reify is an
	 * instance of its interface, like the oracle's class implementing it.
	 */
	static LispVal emptyRowForm(LispSymbol table, LispVal key) {
		// a row is a table, never nil, so a miss reads as nil
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("or"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, table),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, table),
						ClojureCollectionLowering.makeTable()));
	}

	/**
	 * The declared fields of a {@code defrecord}/{@code deftype} datum: plain names (type
	 * hints strip, like everywhere else), each once.
	 */
	static List<String> recordFields(ClojureLowering ctx, List<LispVal> items) {
		boolean record = ClojureLowerUtil.isSymbolNamed(items.get(0), "defrecord");
		String what = record ? "defrecord" : "deftype";
		ClojureLowerUtil.isTrue(items.size() >= 3, what + " takes a name and fields");
		List<LispVal> names = ClojureLowerUtil.bindingItems(ClojureLowerUtil.stripMeta(items.get(2)), what);
		List<String> fields = new ArrayList<>();
		for (LispVal datum : names) {
			String field = ClojureLowerUtil.plainName(ClojureLowerUtil.stripMeta(datum), what);
			ClojureLowerUtil.isTrue(!fields.contains(field),
					"duplicate field in " + what + " " + items.get(1).print() + ": " + field);
			fields.add(field);
		}
		return fields;
	}

	/**
	 * The declared fields marked {@code ^:unsynchronized-mutable} or
	 * {@code ^:volatile-mutable}, in declaration order. ClojureScript's {@code ^:mutable}
	 * is no marker in a Clojure file -- the oracle keeps such a field immutable -- but is
	 * one in a ClojureScript port ({@link ClojureScriptPort#isMutable}).
	 */
	static List<String> mutableFields(ClojureLowering ctx, List<LispVal> items) {
		List<String> mutable = new ArrayList<>();
		for (LispVal datum : ClojureLowerUtil.bindingItems(ClojureLowerUtil.stripMeta(items.get(2)), "deftype")) {
			if (ClojureLowerUtil.nameHasFlag(datum, ":unsynchronized-mutable")
					|| ClojureLowerUtil.nameHasFlag(datum, ":volatile-mutable")
					|| ClojureScriptPort.isMutable(ctx, datum)) {
				mutable.add(((LispSymbol) ClojureLowerUtil.stripMeta(datum)).name());
			}
		}
		return mutable;
	}

	/**
	 * {@code (set! target value)}: the assignable targets are a deftype's mutable field
	 * inside the type's own inline method (not inside a closure created there, which
	 * holds a copy) and a {@code ^:dynamic} var inside an enclosing {@code binding} (the
	 * binding-depth counter beside the var says whether it is thread-bound); the write
	 * answers the value, like the oracle. Every other target is the oracle's error: a
	 * local or an immutable field ({@code Cannot assign to non-mutable}), a non-dynamic
	 * global or an unbound dynamic one (the run-time
	 * {@code Can't change/establish root binding}, after the value evaluates). A
	 * {@code clojure.core} special ({@link ClojureCoreSpecials}) assigns like a dynamic
	 * var, a flag {@code clojure.main} binds at the top level too. A {@code clojure.lang}
	 * static field the run-time library holds ({@link ClojureLangClasses#runtimeStatic})
	 * stores a boolean, refusing anything else as the oracle's cast to {@code Boolean}
	 * does, and answers the value. A field form {@code (.f x)} is decided when it runs
	 * ({@link #hostFieldSetOf}); a host class's static field {@code Class/f} is written
	 * where the host is ({@link #staticFieldSet}).
	 */
	static LispVal setBangOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "Malformed assignment, expecting (set! target val)");
		LispVal target = ClojureLowerUtil.stripMeta(items.get(1));
		String global = ClojureLangClasses.runtimeStaticTarget(ctx, target);
		if (global != null) {
			LispSymbol value = ctx.freshTemp();
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
					ClojureLowerUtil.list(ClojureLowerUtil.list(value, ctx.lower(items.get(2)))),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), new LispSymbol(global),
							ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-BOOLEAN-FIELD-VALUE"), value)),
					value);
		}
		LispVal fieldSet = hostFieldSetOf(ctx, target, items.get(2));
		if (fieldSet != null) {
			return fieldSet;
		}
		ClojureInteropLowering.QualifiedMember member = target instanceof LispSymbol qualified
				? ClojureInteropLowering.qualifiedMember(ctx, qualified.name()) : null;
		if (member != null && member.typeKey() == null && !member.member().startsWith(".")
				&& !member.member().equals("new")) {
			// Class/f: a static field
			return staticFieldSet(ctx, member.cls(), member.member(), items.get(2));
		}
		if (!(target instanceof LispSymbol s) || s.name().startsWith(":") || s.name().equals("nil")
				|| s.name().equals("true") || s.name().equals("false")) {
			throw new LispReadException("Invalid assignment target");
		}
		String name = s.name();
		ClojureLowering.Kind kind = ctx.localKind(name);
		if (kind == ClojureLowering.Kind.MUTABLE_FIELD) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"), ctx.mutableFieldPlace(name),
					ctx.lower(items.get(2)));
		}
		if (kind != null) {
			throw new LispReadException("Cannot assign to non-mutable: " + name);
		}
		String key = name.startsWith(ClojureCoreNames.PREFIX) ? null : ctx.resolveVar(name);
		String special = key == null ? ClojureCoreSpecials.targetName(name) : null;
		if (special != null) {
			return setSpecial(ctx, special, ctx.lower(items.get(2)));
		}
		if (key != null && !ctx.dynamicVars.contains(key)) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), ctx.lower(items.get(2)),
					ClojureRefusals.refusal(ClojureRefusals.ILLEGAL_STATE,
							LispString.literal("Can't change/establish root binding of: " + name + " with set")));
		}
		if (key != null) {
			// a dynamic var: set the thread-local value inside a binding, else
			// the oracle's root-binding error. The value binds once, so it
			// evaluates exactly once, before the test, like the error above.
			LispVal value = ctx.lower(items.get(2));
			LispSymbol depth = ClojureLowering.boundDepthSym(key);
			LispSymbol temp = ctx.freshTemp();
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), ClojureLowerUtil.list(List
				.of(ClojureLowerUtil.list(temp, value))), ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym(">"), depth, new LispInteger(0)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), ClojureLowering.varSym(key), temp),
						ClojureRefusals.refusal(ClojureRefusals.ILLEGAL_STATE,
								LispString.literal("Can't change/establish root binding of: " + name + " with set"))));
		}
		throw new LispReadException("set! of a var is not supported yet: " + name
				+ " (only a deftype's mutable field or a thread-bound dynamic var is assignable)");
	}

	/** The field every fn of the oracle's has: its protocol method cache. */
	static final String METHOD_IMPL_CACHE = "__methodImplCache";

	private static final String HOST_FIELD_WRITE = "set! of a host field is not supported where no host is";

	/**
	 * {@code (set! (.f x) v)}, {@code (set! (.-f x) v)} or {@code (set! (. x f) v)}: a
	 * field write decided when it runs, like the oracle's reflective
	 * {@code InstanceFieldExpr}, after the target and then the value evaluate. A fn's
	 * {@link #METHOD_IMPL_CACHE} takes the value and answers it: protocol dispatch here
	 * keeps no per-fn cache, so the write stores nothing (schema's {@code s/defprotocol}
	 * synchronizes the field between a method and its wrapper). Any other Clojure value
	 * has no such public field: the oracle's {@code No matching field found} (nil its
	 * {@code NullPointerException}). Where the host is, a host object's field is written
	 * by {@code java:field} with the value, which converts as the oracle's reflector
	 * boxes it, and the {@code set!} answers the value; a static field
	 * {@code (. Class f)} likewise ({@link #staticFieldSet}). Null when the target is no
	 * field form.
	 */
	private static @Nullable LispVal hostFieldSetOf(ClojureLowering ctx, LispVal target, LispVal valueDatum) {
		List<LispVal> parts = ClojureLowerUtil.items(target);
		if (parts == null || parts.isEmpty() || !(parts.get(0) instanceof LispSymbol head)) {
			return null;
		}
		String name = head.name();
		LispVal object;
		String field;
		if (name.equals(".") && parts.size() == 3 && parts.get(2) instanceof LispSymbol member) {
			field = member.name().startsWith("-") ? member.name().substring(1) : member.name();
			if (parts.get(1) instanceof LispSymbol cls && ClojureNamespaceLowering.isClasslike(ctx, cls.name())) {
				return staticFieldSet(ctx, ClojureNamespaceLowering.resolveClass(ctx, cls.name()), field, valueDatum);
			}
			object = parts.get(1);
		}
		else if (name.startsWith(".") && name.length() > 1 && !name.equals("..") && parts.size() == 2) {
			field = name.startsWith(".-") ? name.substring(2) : name.substring(1);
			object = parts.get(1);
		}
		else {
			return null;
		}
		ClojureLowerUtil.isTrue(!field.isEmpty(), "set! of a field needs a field name: " + target.print());
		LispSymbol obj = ctx.freshTemp();
		LispSymbol value = ctx.freshTemp();
		LispVal refusal = ClojureValueMethodLowering.refusal(obj, field, true, List.of());
		boolean cache = field.equals(METHOD_IMPL_CACHE);
		if (ctx.hostTarget && !cache) {
			// a fn's cache needs no host: no host object here is a Clojure fn
			refusal = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-LISP-VALUE-P"), obj), refusal,
					hostFieldWrite(ctx, obj, field, value));
		}
		LispVal bindings = ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(obj, ctx.lower(object)),
				ClojureLowerUtil.list(value, ctx.lower(valueDatum))));
		if (cache) {
			refusal = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("functionp"), obj), value, refusal);
		}
		else if (!ctx.hostTarget) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), bindings, ClojureLowerUtil
				.list(ClojureLowerUtil.sym("declare"), ClojureLowerUtil.list(ClojureLowerUtil.sym("ignore"), value)),
					refusal);
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), bindings, refusal);
	}

	/**
	 * {@code (set! (. Class f) v)} or {@code (set! Class/f v)}: the value evaluates, then
	 * where the host is the static field is written ({@link #hostFieldWrite}) and the
	 * {@code set!} answers the value; where it is not, the
	 * {@code UnsupportedOperationException} {@link #HOST_FIELD_WRITE}.
	 * @param ctx the hub
	 * @param cls the class's binary name
	 * @param field the field name
	 * @param valueDatum the value's datum
	 * @return the write
	 */
	static LispVal staticFieldSet(ClojureLowering ctx, String cls, String field, LispVal valueDatum) {
		if (!ctx.hostTarget) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), ctx.lower(valueDatum), ClojureRefusals
				.refusal(ClojureRefusals.UNSUPPORTED_OPERATION, LispString.literal(HOST_FIELD_WRITE)));
		}
		LispSymbol value = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(value, ctx.lower(valueDatum)))),
				hostFieldWrite(ctx, LispString.literal(cls), field, value));
	}

	/**
	 * The write of a host field: {@code java:field} over the object (or the class name),
	 * the field and the value as a host call hands it over
	 * ({@link ClojureInteropLowering#hostCall}), then the value itself -- what the
	 * oracle's {@code set!} answers.
	 */
	private static LispVal hostFieldWrite(ClojureLowering ctx, LispVal objectOrClass, String field, LispSymbol value) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), ClojureInteropLowering.hostCall(ctx,
				ClojureInteropLowering.JAVA_FIELD, List.of(objectOrClass, LispString.literal(field), value), 2), value);
	}

	/**
	 * What a top-level {@code set!} sets {@code *assert*} to, when its value is a
	 * literal: false for {@code false} and {@code nil}, true for any other literal; null
	 * when it sets something else (a var of the program's own named so included) or a
	 * computed value, which a lowering cannot know.
	 * @param ctx the hub
	 * @param items the {@code set!} form, head included
	 * @return the literal's truth, or null
	 */
	static @Nullable Boolean assertSetTo(ClojureLowering ctx, List<LispVal> items) {
		if (items.size() != 3 || !(ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol target)) {
			return null;
		}
		String name = target.name();
		boolean programVar = !name.startsWith(ClojureCoreNames.PREFIX) && ctx.resolveVar(name) != null;
		if (ctx.localKind(name) != null || programVar || !"*assert*".equals(ClojureCoreSpecials.targetName(name))) {
			return null;
		}
		return literalFlag(items.get(2));
	}

	/**
	 * The truth a {@code set!} of a lower-time flag assigns: false for {@code false} or
	 * {@code nil}, true for any other literal, null for a computed value (a symbol naming
	 * something, a call).
	 * @param value the assigned datum
	 * @return the truth, or null when only the run knows it
	 */
	static @Nullable Boolean literalFlag(LispVal value) {
		if (value instanceof LispSymbol symbol) {
			return switch (symbol.name()) {
				case "false", "nil" -> false;
				case "true" -> true;
				default -> symbol.name().startsWith(":") ? Boolean.TRUE : null;
			};
		}
		return value instanceof LispCons ? null : Boolean.TRUE;
	}

	/**
	 * {@code set!} of a {@code clojure.core} special: a flag {@code clojure.main} binds
	 * is always thread-bound, so it assigns; any other assigns inside a {@code binding}
	 * of it (its counter past zero), else the oracle's root-binding error. The value
	 * evaluates once, before the test.
	 */
	private static LispVal setSpecial(ClojureLowering ctx, String name, LispVal value) {
		ClojureCoreSpecials.Special special = ClojureCoreSpecials.required(name);
		LispVal target = ctx.specialValue(special);
		LispSymbol counter = special.counter();
		if (counter == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), target, value);
		}
		ctx.usedSpecials.add(name);
		LispSymbol temp = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(temp, value))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym(">"), counter, new LispInteger(0)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), target, temp),
						ClojureRefusals.refusal(ClojureRefusals.ILLEGAL_STATE,
								LispString.literal("Can't change/establish root binding of: " + name + " with set"))));
	}

	/**
	 * The refusal of an extension to a name that is no protocol: a program-defined
	 * interface is not one, like the oracle's, anything else is unknown.
	 */
	private static LispReadException noSuchProtocol(ClojureLowering ctx, String protocol) {
		ClojureLowering.DefinedInterface declared = definedInterfaceOf(ctx, protocol);
		if (declared != null) {
			return new LispReadException("interface " + declared.binaryName() + " is not a protocol");
		}
		return new LispReadException("No such protocol: " + protocol);
	}

	/**
	 * Whether a protocol operand no literal protocol name answers is a value read at run
	 * time: a local, or a var holding a value. A {@code definterface}'s name stays a
	 * lowering refusal ({@link #noSuchProtocol}), like an undefined name.
	 * @param ctx the hub
	 * @param name the operand's spelling
	 * @return whether the operand is computed
	 */
	static boolean computedProtocolOperand(ClojureLowering ctx, String name) {
		if (ctx.isLocal(name)) {
			return true;
		}
		return protocolOf(ctx, name) == null && definedInterfaceOf(ctx, name) == null && ctx.resolveVar(name) != null;
	}

	/**
	 * An inline method's name as the oracle matches it: a syntax-quoted body qualifies
	 * every method name with the defining namespace (core.cache's {@code defcache} spells
	 * {@code clojure.core.cache/valAt}), which the oracle strips to the name.
	 */
	private static String methodName(String name) {
		int slash = name.lastIndexOf('/');
		return slash < 0 ? name : name.substring(slash + 1);
	}

	/**
	 * The implementation groups behind {@code extend-type} (each headed by a known
	 * protocol name): every method must belong to its protocol, like the oracle's "Can't
	 * define method not in interfaces". An extension spells several arities as {@code fn}
	 * clauses and a repeated method replaces the earlier one ({@link #extensionMethod}).
	 * An inline body ({@code defrecord}, {@code deftype}, {@code reify}) is
	 * {@link #typeBody}'s.
	 */
	static List<ClojureLowering.ImplGroup> implGroups(ClojureLowering ctx, List<LispVal> rest, String what) {
		List<ClojureLowering.ImplGroup> groups = new ArrayList<>();
		String protocol = null;
		ClojureLowering.ProtocolDef def = null;
		List<ClojureLowering.TypeMethod> methods = null;
		for (LispVal datum : rest) {
			if (datum instanceof LispSymbol s && !s.name().startsWith(":")) {
				if (methods != null) {
					if (protocol == null) {
						throw new LispReadException(what + " takes method implementations");
					}
					groups.add(new ClojureLowering.ImplGroup(protocol, methods));
				}
				protocol = s.name();
				def = protocolOf(ctx, protocol);
				if (def == null) {
					throw noSuchProtocol(ctx, protocol);
				}
				methods = new ArrayList<>();
				continue;
			}
			if (def == null || methods == null) {
				throw new LispReadException(what + " methods group under a protocol name, not " + datum.print());
			}
			List<LispVal> impl = ClojureLowerUtil.items(datum);
			if (impl == null || impl.size() < 2 || !(ClojureLowerUtil.stripMeta(impl.get(0)) instanceof LispSymbol)) {
				throw new LispReadException(
						"a method implementation takes a name, parameters and a body, not " + datum.print());
			}
			String method = methodName(((LispSymbol) ClojureLowerUtil.stripMeta(impl.get(0))).name());
			ClojureLowerUtil.isTrue(def.methods().contains(method), "Can't define method not in interfaces: " + method);
			methods.add(extensionMethod(method, impl));
		}
		if (methods != null) {
			if (protocol == null) {
				throw new LispReadException(what + " takes method implementations");
			}
			groups.add(new ClojureLowering.ImplGroup(protocol, methods));
		}
		return groups;
	}

	/**
	 * A {@code reify}, {@code deftype} or {@code defrecord} body: its protocol groups, in
	 * the order each protocol is first named (a protocol named twice is one group), its
	 * implementation of the host interfaces it names ({@link ClojureInterfaces}), and the
	 * binary names of the interfaces it names, protocols' and hosts' in the order first
	 * named (the interfaces its class implements directly), and of those the program
	 * defines (a protocol's, a {@code definterface}'s), which extend none.
	 */
	record TypeBody(List<ClojureLowering.ImplGroup> groups, ClojureInterfaces.InterfaceBody interfaces,
			List<String> named, List<String> defined) {
	}

	/**
	 * Parses a {@code reify}, {@code deftype} or {@code defrecord} body. A group symbol
	 * names a protocol or an interface ({@link ClojureInterfaces#resolve}); a method is
	 * matched by name and parameter count, like the oracle's class, against its group's
	 * protocol first, then the body's interfaces and {@code Object}'s overridable
	 * methods, then the body's other protocols, so a {@code toString} may stand under a
	 * protocol group; one none of them declares is the oracle's "Can't define method not
	 * in interfaces". An interface method takes fixed parameters and each count once; one
	 * an interface the form's class implements itself declares is refused
	 * ({@link ClojureInterfaces#checkMethod}).
	 * @param ctx the hub
	 * @param rest the body: group symbols and method implementations
	 * @param what the defining form
	 * @return the groups and the interface implementation
	 */
	static TypeBody typeBody(ClojureLowering ctx, List<LispVal> body, String what) {
		// a ClojureScript port's cljs.core protocols are the interfaces standing for them
		List<LispVal> rest = ClojureScriptPort.typeBody(ctx, body, what);
		Map<String, ClojureLowering.ProtocolDef> protocols = new LinkedHashMap<>();
		List<ClojureInterfaces.HostInterface> named = new ArrayList<>();
		Map<String, List<ClojureLowering.TypeMethod>> byProtocol = new LinkedHashMap<>();
		Set<String> direct = new LinkedHashSet<>();
		Set<String> own = new LinkedHashSet<>();
		for (LispVal datum : rest) {
			if (datum instanceof LispSymbol s && !s.name().startsWith(":")) {
				ClojureLowering.ProtocolDef def = protocolOf(ctx, s.name());
				if (def != null) {
					protocols.putIfAbsent(s.name(), def);
					byProtocol.computeIfAbsent(s.name(), ignored -> new ArrayList<>());
					direct.add(interfaceName(def.key()));
					own.add(interfaceName(def.key()));
					continue;
				}
				ClojureInterfaces.HostInterface defined = ClojureInterfaces.defined(ctx, s.name());
				if (defined != null) {
					if (!named.contains(defined)) {
						named.add(defined);
					}
					direct.add(defined.name());
					own.add(defined.name());
					continue;
				}
				ClojureInterfaces.HostInterface one = ClojureInterfaces.resolve(ctx, s.name(), what);
				ClojureInterfaces.checkNamed(what, one);
				if (one != ClojureInterfaces.OBJECT_METHODS && !named.contains(one)) {
					named.add(one);
				}
				if (one != ClojureInterfaces.OBJECT_METHODS) {
					direct.add(one.name());
				}
			}
		}
		List<ClojureInterfaces.HostInterface> closure = ClojureInterfaces.closure(named);
		for (ClojureInterfaces.HostInterface one : closure) {
			ctx.implementedFamilies.add(one.family());
		}
		Map<String, List<ClojureLowering.MethodArity>> interfaceMethods = new LinkedHashMap<>();
		String protocol = null;
		boolean grouped = false;
		for (LispVal datum : rest) {
			if (datum instanceof LispSymbol s && !s.name().startsWith(":")) {
				grouped = true;
				protocol = protocols.containsKey(s.name()) ? s.name() : null;
				continue;
			}
			if (!grouped) {
				throw new LispReadException(
						what + " methods group under a protocol or interface name, not " + datum.print());
			}
			List<LispVal> impl = ClojureLowerUtil.items(datum);
			if (impl == null || impl.size() < 2 || !(ClojureLowerUtil.stripMeta(impl.get(0)) instanceof LispSymbol)) {
				throw new LispReadException(
						"a method implementation takes a name, parameters and a body, not " + datum.print());
			}
			String method = methodName(((LispSymbol) ClojureLowerUtil.stripMeta(impl.get(0))).name());
			ClojureLowerUtil.isTrue(ClojureBindingLowering.isVectorDatum(ClojureLowerUtil.stripMeta(impl.get(1))),
					"an inline method takes one parameter vector, naming the method again for another arity: "
							+ method);
			int count = ClojureLowerUtil
				.bindingItems(ClojureLowerUtil.stripMeta(impl.get(1)), "the method " + method + " of")
				.size();
			ClojureLowering.ProtocolDef current = protocol == null ? null : protocols.get(protocol);
			if (protocol != null && current != null && declares(current, method, count)) {
				addInlineArity(current, byProtocol.computeIfAbsent(protocol, ignored -> new ArrayList<>()), method,
						impl);
				continue;
			}
			ClojureInterfaces.HostInterface owner = ClojureInterfaces.declaring(closure, method, count);
			if (owner != null) {
				ClojureInterfaces.checkMethod(what, owner, method, count);
				addInterfaceArity(interfaceMethods, method, impl);
				continue;
			}
			Map.Entry<String, ClojureLowering.ProtocolDef> other = null;
			for (Map.Entry<String, ClojureLowering.ProtocolDef> candidate : protocols.entrySet()) {
				if (other == null && declares(candidate.getValue(), method, count)) {
					other = candidate;
				}
			}
			if (other == null) {
				throw ClojureInterfaces.unmatched(what, method, count);
			}
			addInlineArity(other.getValue(), byProtocol.computeIfAbsent(other.getKey(), ignored -> new ArrayList<>()),
					method, impl);
		}
		List<ClojureLowering.ImplGroup> groups = new ArrayList<>();
		byProtocol.forEach((name, methods) -> groups.add(new ClojureLowering.ImplGroup(name, methods)));
		ClojureInterfaces.InterfaceBody interfaces = closure.isEmpty() && interfaceMethods.isEmpty()
				? ClojureInterfaces.InterfaceBody.EMPTY
				: new ClojureInterfaces.InterfaceBody(closure, interfaceMethods);
		return new TypeBody(groups, interfaces, List.copyOf(direct), List.copyOf(own));
	}

	/**
	 * The binary names of the interfaces a {@code reify}, {@code deftype} or
	 * {@code defrecord} body names directly, in the order first named: the protocols'
	 * interfaces and the program's own, which its class declares. The pre-scan half of
	 * {@link #typeBody}'s interface resolution, so the class value a use above the
	 * definition reads ({@link #typeTagForm}) already carries them.
	 * @param ctx the hub
	 * @param body the body: group symbols and method implementations
	 * @param what the defining form
	 * @return the interface names
	 */
	static List<String> interfaceNames(ClojureLowering ctx, List<LispVal> body, String what, boolean record) {
		Set<String> direct = new LinkedHashSet<>();
		List<LispVal> parsed;
		try {
			parsed = ClojureScriptPort.typeBody(ctx, body, what);
		}
		catch (LispReadException ex) {
			// a port's group the port's namespace would claim, which the pre-scan meets
			// before the namespace's own requires ran: the body reads as it stands, and
			// the groups it cannot name are skipped below (the definition itself parses
			// it again with the namespace loaded)
			parsed = body;
		}
		for (LispVal datum : parsed) {
			if (datum instanceof LispSymbol s && !s.name().startsWith(":")) {
				ClojureLowering.ProtocolDef def = protocolOf(ctx, s.name());
				if (def != null) {
					direct.add(interfaceName(def.key()));
					continue;
				}
				ClojureInterfaces.HostInterface defined = ClojureInterfaces.defined(ctx, s.name());
				if (defined != null) {
					direct.add(defined.name());
					continue;
				}
				ClojureInterfaces.HostInterface one;
				try {
					one = ClojureInterfaces.resolve(ctx, s.name(), what);
					ClojureInterfaces.checkNamed(what, one);
				}
				catch (LispReadException ex) {
					// an option's value (true, a name ...) the definition itself refuses
					// before it parses the body, so the pre-scan keeps lenient
					continue;
				}
				if (one != ClojureInterfaces.OBJECT_METHODS) {
					direct.add(one.name());
				}
			}
		}
		// what the oracle's class implements beside the body's interfaces: a record's
		// record interfaces, a deftype's IType ("Class values")
		direct.addAll(record ? RECORD_INTERFACES : List.of("clojure.lang.IType"));
		return List.copyOf(direct);
	}

	/** Whether the protocol declares the method at the parameter count. */
	private static boolean declares(ClojureLowering.ProtocolDef def, String method, int count) {
		Set<Integer> counts = def.arities().get(method);
		return counts != null && counts.contains(count);
	}

	/**
	 * One arity of an interface or {@code Object} method added to the body's: fixed
	 * parameters (a {@code &} would be a parameter named so in the oracle's class, which
	 * no method here spells), each count once.
	 */
	private static void addInterfaceArity(Map<String, List<ClojureLowering.MethodArity>> methods, String method,
			List<LispVal> impl) {
		ClojureLowering.ParamShape shape = ClojureBindingLowering.paramShape(impl.get(1));
		ClojureLowerUtil.isTrue(!shape.variadic(), "an interface method takes fixed parameters: " + method);
		List<ClojureLowering.MethodArity> arities = methods.computeIfAbsent(method, ignored -> new ArrayList<>());
		for (ClojureLowering.MethodArity other : arities) {
			ClojureLowerUtil.isTrue(ClojureBindingLowering.paramShape(other.params()).fixed() != shape.fixed(),
					"duplicate method implementation: " + method);
		}
		arities.add(new ClojureLowering.MethodArity(impl.get(1), impl.subList(2, impl.size())));
	}

	/**
	 * One inline arity {@code (method [params] body...)} added to the group's methods: a
	 * new method, or another arity of one named before. Its parameter count, the target
	 * included, must be one the protocol declares for the method, and each once, like the
	 * oracle's class implementing the interface.
	 */
	private static void addInlineArity(ClojureLowering.ProtocolDef def, List<ClojureLowering.TypeMethod> methods,
			String method, List<LispVal> impl) {
		ClojureLowerUtil.isTrue(ClojureBindingLowering.isVectorDatum(ClojureLowerUtil.stripMeta(impl.get(1))),
				"an inline method takes one parameter vector, naming the method again for another arity: " + method);
		List<LispVal> params = ClojureLowerUtil.bindingItems(ClojureLowerUtil.stripMeta(impl.get(1)),
				"the method " + method + " of");
		ClojureLowerUtil.isTrue(!params.isEmpty(), "a protocol method takes a target and arguments: " + method);
		Set<Integer> declared = def.arities().get(method);
		ClojureLowerUtil.isTrue(declared != null && declared.contains(params.size()),
				"Can't define method not in interfaces: " + method);
		ClojureLowering.MethodArity arity = new ClojureLowering.MethodArity(impl.get(1), impl.subList(2, impl.size()));
		for (int i = 0; i < methods.size(); i++) {
			ClojureLowering.TypeMethod prior = methods.get(i);
			if (!prior.method().equals(method)) {
				continue;
			}
			for (ClojureLowering.MethodArity other : prior.arities()) {
				ClojureLowerUtil.isTrue(ClojureLowerUtil
					.bindingItems(ClojureLowerUtil.stripMeta(other.params()), "the method " + method + " of")
					.size() != params.size(), "duplicate method implementation: " + method);
			}
			List<ClojureLowering.MethodArity> arities = new ArrayList<>(prior.arities());
			arities.add(arity);
			methods.set(i, new ClojureLowering.TypeMethod(method, List.copyOf(arities)));
			return;
		}
		methods.add(new ClojureLowering.TypeMethod(method, List.of(arity)));
	}

	/**
	 * One extension method, {@code (method [params] body...)} or {@code (method ([params]
	 * body...)+)}: the arities of a {@code fn}, each fixed count once and at most one
	 * variadic, like the oracle's {@code fn} the extension stores.
	 */
	static ClojureLowering.TypeMethod extensionMethod(String method, List<LispVal> impl) {
		if (ClojureBindingLowering.isVectorDatum(ClojureLowerUtil.stripMeta(impl.get(1)))) {
			List<LispVal> params = ClojureLowerUtil.bindingItems(ClojureLowerUtil.stripMeta(impl.get(1)),
					"the method " + method + " of");
			ClojureLowerUtil.isTrue(!params.isEmpty(), "a protocol method takes a target and arguments: " + method);
			return new ClojureLowering.TypeMethod(method, impl.get(1), impl.subList(2, impl.size()));
		}
		List<ClojureLowering.MethodArity> arities = new ArrayList<>();
		Set<Integer> fixed = new HashSet<>();
		boolean variadic = false;
		for (LispVal clause : impl.subList(1, impl.size())) {
			List<LispVal> parts = ClojureLowerUtil.items(clause);
			if (parts == null || parts.isEmpty()
					|| !ClojureBindingLowering.isVectorDatum(ClojureLowerUtil.stripMeta(parts.get(0)))) {
				throw new LispReadException("a method implementation takes a parameter vector and a body, or arity"
						+ " clauses ([params] body...), not " + clause.print());
			}
			ClojureLowering.ParamShape shape = ClojureBindingLowering.paramShape(parts.get(0));
			ClojureLowerUtil.isTrue(shape.fixed() != 0, "a protocol method takes a target and arguments: " + method);
			if (shape.variadic()) {
				ClojureLowerUtil.isTrue(!variadic, "Can't have more than 1 variadic overload");
				variadic = true;
			}
			else {
				ClojureLowerUtil.isTrue(fixed.add(shape.fixed()), "Can't have 2 overloads with same arity");
			}
			arities.add(new ClojureLowering.MethodArity(parts.get(0), parts.subList(1, parts.size())));
		}
		return new ClojureLowering.TypeMethod(method, List.copyOf(arities));
	}

	/**
	 * The lambda an extension's method stores: its one arity's, or one dispatching each
	 * call by its count to the lambda of the matching arity ({@link #arityDispatch}). An
	 * extension body is a {@code fn}, whose {@code recur} passes the target too; an
	 * inline body's is {@link #inlineMethodLambda}.
	 */
	static LispVal extensionLambda(ClojureLowering ctx, ClojureLowering.TypeMethod impl) {
		if (impl.arities().size() == 1) {
			ClojureLowering.MethodArity only = impl.arities().get(0);
			return ClojureDispatchLowering.methodLambda(ctx, only.params(), only.body());
		}
		List<LispVal> lambdas = new ArrayList<>();
		for (ClojureLowering.MethodArity arity : impl.arities()) {
			lambdas.add(ClojureDispatchLowering.methodLambda(ctx, arity.params(), arity.body()));
		}
		return arityDispatch(ctx, impl, lambdas);
	}

	/**
	 * A method of several arities: each arity's lambda bound once, behind one lambda
	 * applying the one whose parameter count matches the call's (a fixed count exactly, a
	 * variadic arity from its fixed part on, tried last); any other count is the oracle's
	 * arity error.
	 */
	private static LispVal arityDispatch(ClojureLowering ctx, ClojureLowering.TypeMethod impl, List<LispVal> lambdas) {
		return arityDispatch(ctx, impl, lambdas, ClojureRefusals.refusal(ClojureRefusals.ARITY,
				LispString.literal("wrong number of arguments passed to: " + impl.method())));
	}

	/**
	 * {@link #arityDispatch(ClojureLowering, ClojureLowering.TypeMethod, List)} answering
	 * {@code fallback} for a count no arity takes: an interface method's
	 * {@code AbstractMethodError} ({@link ClojureInterfaces}).
	 */
	private static LispVal arityDispatch(ClojureLowering ctx, ClojureLowering.TypeMethod impl, List<LispVal> lambdas,
			LispVal fallback) {
		List<LispVal> cells = new ArrayList<>();
		List<LispVal> fixedArms = new ArrayList<>();
		List<LispVal> variadicArms = new ArrayList<>();
		LispSymbol args = ctx.freshTemp();
		LispSymbol count = ctx.freshTemp();
		for (int i = 0; i < lambdas.size(); i++) {
			LispSymbol cell = ctx.freshTemp();
			cells.add(ClojureLowerUtil.list(cell, lambdas.get(i)));
			ClojureLowering.ParamShape shape = ClojureBindingLowering.paramShape(impl.arities().get(i).params());
			LispVal call = ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), cell, args);
			if (shape.variadic()) {
				variadicArms.add(ClojureLowerUtil.list(
						ClojureLowerUtil.list(ClojureLowerUtil.sym(">="), count, new LispInteger(shape.fixed())),
						call));
			}
			else {
				fixedArms.add(ClojureLowerUtil.list(
						ClojureLowerUtil.list(ClojureLowerUtil.sym("="), count, new LispInteger(shape.fixed())), call));
			}
		}
		List<LispVal> arms = new ArrayList<>(fixedArms);
		arms.addAll(variadicArms);
		arms.add(ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, fallback));
		LispVal dispatch = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(List.of(ClojureLowering.AMPERSAND_REST, args)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
						ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(count,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args)))),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("cond"), arms)));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let"), ClojureLowerUtil.list(cells), dispatch);
	}

	/**
	 * The store of a method row: through the protocol's
	 * {@link ClojureLowering.ProtocolDef#reducerRow} when it is one of the reducing
	 * protocols and the key is a record's, deftype's or reify's tag ({@code typed}) --
	 * what {@code reduce} and {@code reduce-kv} reach -- else {@link #methodStoreForm}.
	 */
	static LispVal rowStoreForm(ClojureLowering ctx, ClojureLowering.ProtocolDef def, LispSymbol table, LispVal key,
			String method, LispVal lambda, boolean typed) {
		if (typed && def.reducerRow() != null) {
			return ClojureLowerUtil.list(new LispSymbol(def.reducerRow()), table, key, lambda);
		}
		return methodStoreForm(ctx, table, key, method, lambda);
	}

	/**
	 * One method-implementation row: the lambda (with the usual destructuring prologue)
	 * stored in the protocol's table under the target's tag. Inline
	 * {@code defrecord}/{@code deftype} bodies see the fields as locals bound from the
	 * instance table -- an outer scope, so an explicit parameter shadows its field, like
	 * the oracle. A mutable field reads and writes the instance's slot vector instead: a
	 * {@code symbol-macrolet} turns every free reference into {@code (aref slots i)}, so
	 * a read after another method's {@code set!} sees the new value, like the oracle's
	 * field access.
	 */
	static LispVal methodRow(ClojureLowering ctx, String protocol, LispVal key, ClojureLowering.TypeMethod impl,
			@Nullable List<String> fields, List<String> mutable) {
		ClojureLowering.ProtocolDef def = protocolOf(ctx, protocol);
		if (def == null) {
			throw new LispReadException("No such protocol: " + protocol);
		}
		LispVal lambda;
		if (fields == null) {
			lambda = inlineMethodLambda(ctx, impl, List.of(), null, Map.of());
		}
		else {
			lambda = inFieldScope(ctx, fields, mutable,
					(slots, places) -> inlineMethodLambda(ctx, impl, fields, slots, places));
		}
		return rowStoreForm(ctx, def, def.inlineTable(), key, impl.method(), lambda, true);
	}

	/**
	 * What a builder makes with a record's or deftype's fields in scope, like an inline
	 * method's: the immutable ones as locals the builder binds from the instance table,
	 * the mutable ones (in the places it is handed) through the slot vector.
	 */
	private static LispVal inFieldScope(ClojureLowering ctx, List<String> fields, List<String> mutable,
			BiFunction<LispSymbol, Map<String, LispVal>, LispVal> build) {
		Map<String, ClojureLowering.Kind> scope = new HashMap<>();
		LispSymbol slots = ctx.freshTemp();
		Map<String, LispVal> places = new LinkedHashMap<>();
		for (String field : fields) {
			if (mutable.contains(field)) {
				scope.put(field, ClojureLowering.Kind.MUTABLE_FIELD);
				places.put(field, ClojureLowerUtil.list(ClojureLowerUtil.sym("aref"), slots,
						new LispInteger(mutable.indexOf(field))));
			}
			else {
				scope.put(field, ClojureLowering.Kind.VARIABLE);
			}
		}
		Map<String, LispVal> outerPlaces = new LinkedHashMap<>(ctx.mutableFieldPlaces);
		ctx.mutableFieldPlaces.putAll(places);
		try {
			return ctx.inScope(scope, () -> build.apply(slots, places));
		}
		finally {
			ctx.mutableFieldPlaces.clear();
			ctx.mutableFieldPlaces.putAll(outerPlaces);
		}
	}

	/**
	 * The interface rows of a body under the tag ({@link ClojureInterfaces#rowForms}),
	 * each defined method's lambda built like an inline protocol method's -- with a
	 * record's or deftype's fields in scope when {@code fields} is not null -- and
	 * dispatching on the call's count when the interfaces declare several.
	 */
	static List<LispVal> interfaceRows(ClojureLowering ctx, String what, ClojureInterfaces.InterfaceBody body,
			LispVal tag, @Nullable String reifyClass, @Nullable List<String> fields, List<String> mutable) {
		if (body.isEmpty()) {
			return List.of();
		}
		return ClojureInterfaces.rowForms(ctx, what, body, tag, reifyClass, (impl, dispatch, fallback) -> {
			if (fields == null) {
				return interfaceLambda(ctx, impl, dispatch, fallback,
						arity -> inlineArityLambda(ctx, arity, List.of(), null, Map.of()));
			}
			return inFieldScope(ctx, fields, mutable, (slots, places) -> interfaceLambda(ctx, impl, dispatch, fallback,
					arity -> inlineArityLambda(ctx, arity, fields, slots, places)));
		});
	}

	/**
	 * An interface method's lambda: its one arity's, or the dispatch over each arity's
	 * answering the fallback for any other count.
	 */
	private static LispVal interfaceLambda(ClojureLowering ctx, ClojureLowering.TypeMethod impl, boolean dispatch,
			LispVal fallback, Function<ClojureLowering.MethodArity, LispVal> arityLambda) {
		if (!dispatch) {
			return arityLambda.apply(impl.arities().get(0));
		}
		List<LispVal> lambdas = new ArrayList<>();
		for (ClojureLowering.MethodArity arity : impl.arities()) {
			lambdas.add(arityLambda.apply(arity));
		}
		return arityDispatch(ctx, impl, lambdas, fallback);
	}

	/**
	 * One inline method's lambda, the fields in scope ({@link #inlineArityLambda}): its
	 * one arity's, or the dispatch over each arity's ({@link #arityDispatch}), every
	 * arity binding the fields from its own target.
	 */
	static LispVal inlineMethodLambda(ClojureLowering ctx, ClojureLowering.TypeMethod impl, List<String> fields,
			@Nullable LispSymbol slots, Map<String, LispVal> places) {
		if (impl.arities().size() == 1) {
			return inlineArityLambda(ctx, impl.arities().get(0), fields, slots, places);
		}
		List<LispVal> lambdas = new ArrayList<>();
		for (ClojureLowering.MethodArity arity : impl.arities()) {
			lambdas.add(inlineArityLambda(ctx, arity, fields, slots, places));
		}
		return arityDispatch(ctx, impl, lambdas);
	}

	/**
	 * One inline arity's lambda, a record's or deftype's fields in scope (none for a
	 * {@code reify}): the immutable ones bound from the instance table, the mutable ones
	 * (in {@code places}) through the slot vector. A {@code recur} passes every parameter
	 * but the target, like the oracle ({@link ClojureBindingLowering#inlineRecurBody}).
	 */
	private static LispVal inlineArityLambda(ClojureLowering ctx, ClojureLowering.MethodArity impl, List<String> fields,
			@Nullable LispSymbol slots, Map<String, LispVal> places) {
		String fresh = ctx.freshRecurName();
		ClojureLowering.RecurTarget target = ClojureLowering.RecurTarget.inlineMethod(fresh,
				ClojureBindingLowering.paramShape(impl.params()).fixed() >= 1 ? 1 : 0);
		// a method body, no fn: a map heading it is a statement, never a condition map
		ClojureLowering.Clause clause = ClojureBindingLowering.clause(ctx, impl.params(), impl.body(), target, false);
		LispVal body = ClojureBindingLowering.inlineRecurBody(fresh, clause, target);
		if (fields.isEmpty()) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(clause.params()), body);
		}
		LispVal self = clause.params().isEmpty() ? ClojureLowering.NIL_CONST : clause.params().get(0);
		// a field a parameter names stays the parameter: the lambda list binds it
		// outside the field bindings, so binding the field would shadow it back
		Set<String> paramNames = new HashSet<>();
		for (LispVal param : clause.params()) {
			paramNames.add(((LispSymbol) param).name());
		}
		List<LispVal> binds = new ArrayList<>();
		for (String field : fields) {
			if (paramNames.contains(ctx.localSym(field).name())) {
				continue;
			}
			if (!places.containsKey(field)) {
				binds.add(ClojureLowerUtil.list(ctx.localSym(field),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"),
								ClojureCollectionLowering.keywordForm(field), typedTableOf(self),
								ClojureLowering.NIL_CONST)));
			}
		}
		if (!places.isEmpty()) {
			binds.add(ClojureLowerUtil.list(Objects.requireNonNull(slots),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("nth"), new LispInteger(DEFTYPE_SLOTS), self)));
			List<LispVal> macros = new ArrayList<>();
			for (Map.Entry<String, LispVal> place : places.entrySet()) {
				if (paramNames.contains(ctx.localSym(place.getKey()).name())) {
					continue;
				}
				macros.add(ClojureLowerUtil.list(ctx.localSym(place.getKey()), place.getValue()));
			}
			body = ClojureLowerUtil.list(ClojureLowerUtil.sym("symbol-macrolet"), ClojureLowerUtil.list(macros), body);
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(clause.params()),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), ClojureLowerUtil.list(binds), body));
	}

	/**
	 * {@code (defrecord Name [fields] Protocol (method [target & args] body...)...
	 * opts?)}: the positional and map constructors plus one table row per inline method.
	 * A trailing keyword names an unsupported option, like {@code defprotocol}'s.
	 */
	static List<LispVal> recordTypeForms(ClojureLowering ctx, List<LispVal> items) {
		boolean record = ClojureLowerUtil.isSymbolNamed(items.get(0), "defrecord");
		String what = record ? "defrecord" : "deftype";
		ClojureLowerUtil.isTrue(items.size() >= 3, what + " takes a name and fields");
		String name = ClojureLowerUtil.plainName(items.get(1), what);
		ClojureLowering.TypeDef def = declareRecordType(ctx, items);
		List<LispVal> rest = new ArrayList<>(items.subList(3, items.size()));
		for (LispVal datum : rest) {
			ClojureLowerUtil.isTrue(!(datum instanceof LispSymbol s && s.name().startsWith(":")),
					what + " option " + datum.print() + " is not supported yet");
		}
		TypeBody body = typeBody(ctx, rest, what);
		List<LispVal> forms = new ArrayList<>();
		forms.add(positionalCtor(ctx, name, def));
		if (record) {
			forms.add(mapCtor(ctx, name, def));
		}
		forms.addAll(bodyForms(ctx, def, body, what));
		return forms;
	}

	/**
	 * The pre-scan half of {@code deftype*} ({@link ClojureTypeSpecials}): registers the
	 * type in the current namespace -- no {@code ->Name}, which the special form never
	 * defines -- over its every field, the body read off the datum a {@code deftype} of
	 * the same groups and methods would be.
	 * @param ctx the hub
	 * @param equivalent the {@code (deftype Name [fields] group... method...)} datum
	 * @param className the class the form names
	 * @param drops the trailing record fields the shorter constructors fill
	 * @return the type
	 */
	static ClojureLowering.TypeDef declareStarType(ClojureLowering ctx, List<LispVal> equivalent, String className,
			int drops) {
		String name = ClojureLowerUtil.plainName(equivalent.get(1), "deftype*");
		BodyProtocols body = BodyProtocols.of(ctx, equivalent);
		ClojureLowering.TypeDef def = new ClojureLowering.TypeDef(false, recordFields(ctx, equivalent), name, className,
				mutableFields(ctx, equivalent), body.methods(), body.protocols(),
				interfaceNames(ctx, equivalent.subList(3, equivalent.size()), "deftype*", false), drops);
		ctx.declareType(name, def);
		return def;
	}

	/**
	 * The definitions of a type's body: one table row per inline protocol method, the
	 * interface rows ({@link #interfaceRows}), the face Java sees and, last, the tag's
	 * registration, which answers the class.
	 * @param ctx the hub
	 * @param def the type
	 * @param body the parsed body ({@link #typeBody})
	 * @param what the defining form
	 * @return the forms
	 */
	static List<LispVal> bodyForms(ClojureLowering ctx, ClojureLowering.TypeDef def, TypeBody body, String what) {
		List<LispVal> forms = new ArrayList<>();
		for (ClojureLowering.ImplGroup group : body.groups()) {
			ClojureLowering.ProtocolDef protocol = protocolOf(ctx, group.protocol());
			if (protocol != null && group.methods().isEmpty()) {
				forms.add(emptyRowForm(protocol.inlineTable(), typeTagForm(ctx, def)));
			}
			for (ClojureLowering.TypeMethod impl : group.methods()) {
				forms.add(methodRow(ctx, group.protocol(), typeTagForm(ctx, def), impl, def.fields(),
						def.mutableFields()));
			}
		}
		List<LispVal> rows = interfaceRows(ctx, what, body.interfaces(), typeTagForm(ctx, def), null, def.fields(),
				def.mutableFields());
		// what Java sees of a deftype: an implementation of its Java interfaces
		ClojureJavaFaces.give(ctx, what, body.interfaces(), def.className(), rows);
		forms.addAll(rows);
		// the value arms read a run-time type back as a typed key through the tag
		// registry: the tag beside the host class name and the var keys of the
		// protocols the body names, so a run-time extend to a type whose body already
		// implements the protocol refuses like the head call does (g43). Last, since
		// the store answers the tag: the definition's value is the class, like the
		// oracle's
		List<LispVal> bodyProtocols = new ArrayList<>();
		for (String protocolKey : new TreeSet<>(def.protocols())) {
			bodyProtocols.add(LispString.literal(protocolKey));
		}
		forms.add(typeBasesNote(ctx, def, body));
		forms.add(ClojureLowerUtil.list(new LispSymbol(REGISTER_TAG), typeTagForm(ctx, def),
				LispString.literal(def.className()), ctx.quote(ClojureLowerUtil.list(bodyProtocols))));
		ctx.usedProtocols = true;
		return forms;
	}

	/**
	 * The positional constructor: a mangled {@code defun} over the fields, so a wrong
	 * count signals like any other call. The field keywords travel twice (the declared
	 * list for {@code dissoc}'s keep-type rule, the table for the map verbs).
	 */
	static LispVal positionalCtor(ClojureLowering ctx, String name, ClojureLowering.TypeDef def) {
		return positionalCtor(ctx, def, ClojureLowering.varSym(ClojureLowering.varKey(ctx.currentNs, "->" + name)));
	}

	/**
	 * The positional constructor under the defun name {@code fn}: a {@code deftype*}
	 * type's own ({@link ClojureTypeSpecials}), which no var names.
	 */
	static LispVal positionalCtor(ClojureLowering ctx, ClojureLowering.TypeDef def, LispSymbol fn) {
		List<LispVal> params = new ArrayList<>();
		List<LispVal> pairs = new ArrayList<>();
		List<LispVal> keys = new ArrayList<>();
		List<LispVal> slots = new ArrayList<>();
		for (String field : def.fields()) {
			params.add(ctx.localSym(field));
			if (def.mutableFields().contains(field)) {
				slots.add(ctx.localSym(field));
				continue;
			}
			LispVal key = ClojureCollectionLowering.keywordForm(field);
			keys.add(key);
			pairs.add(key);
			pairs.add(ctx.localSym(field));
		}
		LispVal table = ClojureCollectionLowering
			.tableFromPlist(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), pairs));
		LispVal value = def.record()
				? wrapRecord(typeTagForm(ctx, def), ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), keys), table,
						LispString.literal(def.className()))
				: wrapDeftype(typeTagForm(ctx, def), ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), keys), table,
						LispString.literal(def.className()),
						slots.isEmpty() ? null : ClojureLowerUtil.cons(ClojureLowerUtil.sym("vector"), slots));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"), fn, ClojureLowerUtil.list(params), value);
	}

	/**
	 * The map constructor (records only -- the oracle defines none for deftypes): the
	 * entries copied out of the argument (nil builds empty, a record contributes its
	 * entries), missing fields defaulting to nil, extra entries kept, like the oracle.
	 */
	static LispVal mapCtor(ClojureLowering ctx, String name, ClojureLowering.TypeDef def) {
		LispSymbol src = ctx.freshTemp();
		LispSymbol table = ctx.freshTemp();
		LispSymbol pairs = ctx.freshTemp();
		LispSymbol miss = ctx.freshTemp();
		List<LispVal> keys = new ArrayList<>();
		for (String field : def.fields()) {
			keys.add(ClojureCollectionLowering.keywordForm(field));
		}
		List<LispVal> fill = new ArrayList<>();
		for (LispVal key : keys) {
			fill.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, table, miss), miss),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, table),
							ClojureLowering.NIL_CONST),
					ClojureLowering.NIL_CONST));
		}
		fill.add(wrapRecord(typeTagForm(ctx, def), ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), keys), table,
				LispString.literal(def.className())));
		LispVal whole = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(src, src),
						ClojureLowerUtil.list(pairs, ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), src,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), isRecordForm(src),
										ClojureCollectionLowering.tablePlist(typedTableOf(src)),
										ClojureCollectionLowering.entriesPlist(src, src)),
								ClojureLowering.NIL_CONST)),
						ClojureLowerUtil.list(miss,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
						ClojureLowerUtil.list(
								List.of(ClojureLowerUtil.list(table, ClojureCollectionLowering.tableFromPlist(pairs)))),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), fill)));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"),
				ClojureLowering.varSym(ClojureLowering.varKey(ctx.currentNs, "map->" + name)),
				ClojureLowerUtil.list(List.of(src)), whole);
	}

	/**
	 * One record literal {@code (%record ns.Name body)}: the map constructor over the
	 * quoted map body, or the positional constructor over the quoted vector body -- the
	 * body is data, never evaluated, like the oracle. The class name must be a record the
	 * program defines, spelled as it prints ({@code my_app.core.Name}).
	 */
	static LispVal recordLiteral(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3 && items.get(1) instanceof LispSymbol,
				"a record literal takes a class name and a body");
		String className = ((LispSymbol) items.get(1)).name();
		ClojureLowering.TypeDef def = null;
		for (ClojureLowering.TypeDef known : ctx.types.values()) {
			if (known.className().equals(className)) {
				def = known;
			}
		}
		if (def == null) {
			throw new LispReadException("a record literal needs a defined record class, not " + className);
		}
		if (!def.record()) {
			throw new LispReadException("a deftype literal is not supported yet: " + className);
		}
		// entry spelling -> value datum: the declared fields first (nil until the
		// body names them), then the extension keys in body order
		Map<String, LispVal> entries = new LinkedHashMap<>();
		for (String field : def.fields()) {
			entries.put(field, new LispSymbol("nil"));
		}
		List<LispVal> body = ClojureLowerUtil.items(items.get(2), List.of());
		if (!body.isEmpty() && ClojureLowerUtil.isSymbolNamed(body.get(0), "%hash-map")) {
			for (int i = 1; i + 1 < body.size(); i += 2) {
				ClojureLowerUtil.isTrue(body.get(i) instanceof LispSymbol k && k.name().startsWith(":"),
						"a record literal takes keyword keys, not " + body.get(i).print());
				String spelling = ClojureCollectionLowering.resolveKeywordSpelling(ctx,
						((LispSymbol) body.get(i)).name());
				entries.put(spelling, body.get(i + 1));
			}
		}
		else {
			ClojureLowerUtil.isTrue(!body.isEmpty() && body.get(0) == ClojureReader.VECTOR,
					"a record literal takes a map or a vector");
			int n = body.size() - 1;
			ClojureLowerUtil.isTrue(n == def.fields().size(),
					"Unexpected number of constructor arguments to class " + className + ": got " + n);
			for (int i = 0; i < n; i++) {
				entries.put(def.fields().get(i), body.get(i + 1));
			}
		}
		// built in place over the quoted values, so a record literal needs no
		// constructor in scope (a macro answer travels as one, too)
		List<LispVal> keys = new ArrayList<>();
		for (String field : def.fields()) {
			keys.add(ClojureCollectionLowering.keywordForm(field));
		}
		List<LispVal> pairs = new ArrayList<>();
		for (Map.Entry<String, LispVal> entry : entries.entrySet()) {
			pairs.add(ClojureCollectionLowering.keywordForm(entry.getKey()));
			pairs.add(ctx.quote(entry.getValue()));
		}
		return wrapRecord(typeTagForm(ctx, def), ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), keys),
				ClojureCollectionLowering.tableFromPlist(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), pairs)),
				LispString.literal(className));
	}

	/**
	 * Maps an {@code extend} target name to its dispatch-key form, or null for
	 * {@code Object} (the default row). Record and deftype names answer their tags; host
	 * kinds answer the {@code class} keyword spelling (a {@code java.lang.}/
	 * {@code clojure.lang.} qualified or imported spelling too, like a {@code defmethod}
	 * dispatch value), so dispatch agrees with {@code class}, and so do the classes of
	 * the instants and the UUID ({@link ClojureClassBases#TIME_VALUE_DISPATCH}) and of
	 * the {@code clojure.java.io} values ({@link ClojureIoLowering#EXTENDABLE}). Any
	 * other class a value may be an instance of -- a throwable, an interface such as
	 * {@code clojure.lang.IRef}, a host class, an interface spelled like a core kind that
	 * other kinds' values implement too ({@link #reachesOtherKinds}) -- is a walked class
	 * ({@link #walkTargetOf}), keyed by its binary name; a name no class has is the
	 * oracle's unresolved symbol, like {@code instance?}'s.
	 */
	static @Nullable LispVal extendKeyForm(ClojureLowering ctx, String typeName, String what) {
		if (ClojureDispatchLowering.isObjectClassName(ctx, typeName)) {
			return null;
		}
		if (typeName.equals("nil")) {
			return ClojureCollectionLowering.keywordForm("nil");
		}
		ClojureLowering.TypeDef type = ctx.typeDefOf(typeName);
		if (type != null) {
			return typeTagForm(ctx, type);
		}
		// a package-qualified or imported spelling resolves like a defmethod dispatch
		// value
		String fqn = ClojureNamespaceLowering.resolveClass(ctx, typeName);
		if (ClojureIoLowering.EXTENDABLE.contains(fqn)) {
			// a clojure.java.io value dispatches as its class's keyword
			return ClojureCollectionLowering.keywordForm(fqn);
		}
		String number = walkedName(ctx, typeName);
		if (ClojureClassBases.NUMBER_SUPERS.containsKey(number)) {
			// a number dispatches on its class's keyword, like class
			return ClojureCollectionLowering.keywordForm(number);
		}
		String kind = ClojureDispatchLowering.DISPATCH_CLASS_KEYWORDS.get(fqn.substring(fqn.lastIndexOf('.') + 1));
		if (kind == null) {
			kind = ClojureClassBases.TIME_VALUE_DISPATCH.get(fqn);
		}
		if (kind != null && reachesOtherKinds(ctx, typeName)) {
			return ClojureCollectionLowering.keywordForm(walkedName(ctx, typeName));
		}
		if (kind != null) {
			return ClojureCollectionLowering.keywordForm(kind);
		}
		if (typeName.startsWith(":") || !ClojureNamespaceLowering.isClasslike(ctx, typeName)) {
			throw new LispReadException(what + " takes a type name, not " + typeName);
		}
		// the test refuses a name no class has
		ClojureDispatchLowering.instanceTest(ctx, typeName, WALK_VALUE);
		return ClojureCollectionLowering.keywordForm(walkedName(ctx, typeName));
	}

	/**
	 * The variable a walked class's {@code instance?} test reads: the parameter of the
	 * protocol runtime's walk ({@link #walkRuntime}).
	 */
	static final LispSymbol WALK_VALUE = new LispSymbol("x");

	/** The protocol runtime's walk past an exact miss ({@link #walkRuntime}). */
	static final String PROTOCOL_SUPER = "C%PROTOCOL-SUPER";

	/** The protocol runtime's read of one row of a protocol's table. */
	static final String PROTOCOL_ROW = "C%PROTOCOL-ROW";

	/**
	 * The run-time registry a {@code defprotocol} registers its tables beside its methods
	 * table in ({@code clojure.lisp}): an {@code eq} table from the table to its record.
	 * The three value arms resolve the table they are handed through it, running what the
	 * calls run (g42).
	 */
	static final String PROTOCOL_REGISTRY = "RONTOLISP::%CLOJURE-PROTOCOLS";

	/** The registry store ({@code clojure.lisp}), answering the methods table. */
	static final String REGISTER_PROTOCOL = "RONTOLISP::%CLOJURE-REGISTER-PROTOCOL";

	/**
	 * The re-executed {@code defprotocol}'s cleanup ({@code clojure.lisp}): forgets the
	 * protocol in the type tags of the body implementations it drops, and, where the
	 * bodies live in the method table, removes their rows and the reify tags given.
	 */
	static final String FORGET_PROTOCOL_BODIES = "RONTOLISP::%CLOJURE-FORGET-PROTOCOL-BODIES";

	/**
	 * The run-time set of record and deftype dispatch tags ({@code clojure.lisp}): an
	 * {@code equal} table from the tag keyword to {@code T}. A run-time type value reads
	 * back as a typed key through it.
	 */
	static final String TYPE_TAGS = "RONTOLISP::%CLOJURE-PROTOCOL-TYPE-TAGS";

	/** The tag store ({@code clojure.lisp}), answering the tag. */
	static final String REGISTER_TAG = "RONTOLISP::%CLOJURE-REGISTER-TYPE-TAG";

	/**
	 * The statement noting a type's bases ({@code clojure.lisp}), a statement of
	 * {@link ClojureArms.Family#TYPE_BASES}.
	 */
	static final String NOTE_TYPE_BASES = "RONTOLISP::%CLOJURE-NOTE-TYPE-BASES";

	/** What a record's class implements beside the interfaces its body names. */
	private static final List<String> RECORD_INTERFACES = List.of("clojure.lang.IRecord", "clojure.lang.IHashEq",
			"clojure.lang.IObj", "clojure.lang.ILookup", "clojure.lang.IKeywordLookup", "clojure.lang.IPersistentMap",
			"java.util.Map", "java.io.Serializable");

	/**
	 * The statement noting the bases of a record's or deftype's class, the oracle's
	 * {@code bases} of it (clj 1.12.6, 2026-11-26): {@code Object}, the interfaces its
	 * body names, then {@link #RECORD_INTERFACES} for a record, {@code IType} for a
	 * deftype. The oracle orders the body's interfaces by a hash set, so their order
	 * here, the body's, is one it may answer. The interfaces the program defines follow,
	 * whose bases are none.
	 */
	static List<String> typeBases(ClojureLowering.TypeDef def) {
		Set<String> bases = new LinkedHashSet<>();
		bases.add("java.lang.Object");
		bases.addAll(def.interfaces());
		bases.addAll(def.record() ? RECORD_INTERFACES : List.of("clojure.lang.IType"));
		return List.copyOf(bases);
	}

	private static LispVal typeBasesNote(ClojureLowering ctx, ClojureLowering.TypeDef def, TypeBody body) {
		List<String> bases = typeBases(def);
		List<LispVal> names = new ArrayList<>();
		for (String base : bases) {
			names.add(LispString.literal(base));
		}
		List<LispVal> defined = new ArrayList<>();
		for (String name : body.defined()) {
			defined.add(LispString.literal(name));
		}
		return ClojureLowerUtil.list(new LispSymbol(NOTE_TYPE_BASES), typeTagForm(ctx, def),
				ctx.quote(ClojureLowerUtil.list(names)), ctx.quote(ClojureLowerUtil.list(defined)));
	}

	/** {@code satisfies?} of a protocol value ({@code clojure.lisp}). */
	static final String SATISFIES_CALL = "RONTOLISP::%CLOJURE-SATISFIES";

	/** {@code extends?} of a protocol value and a type value ({@code clojure.lisp}). */
	static final String EXTENDS_CALL = "RONTOLISP::%CLOJURE-EXTENDS-P";

	/** {@code extend} of a type value and its pairs ({@code clojure.lisp}). */
	static final String EXTEND_CALL = "RONTOLISP::%CLOJURE-EXTEND";

	/**
	 * The variable a dispatcher guarding its walk ({@link #interfaceGuard}) binds the
	 * walked row to: a fixed name no Clojure identifier spells (they mangle behind
	 * {@code c%}).
	 */
	static final String WALKED_ROW = "C%WALKED-ROW";

	/**
	 * The variable a {@code satisfies?} of a protocol guarding its walk binds the value
	 * to, the same way ({@link #WALKED_ROW}).
	 */
	static final String GUARDED_VALUE = "C%GUARDED-VALUE";

	/**
	 * The binary name of a class spelling as {@code instance?} resolves it: an import, a
	 * {@code java.lang} default, else a bare {@code clojure.lang} simple name.
	 */
	static String walkedName(ClojureLowering ctx, String typeName) {
		String resolved = ClojureNamespaceLowering.resolveClass(ctx, typeName);
		String lang = resolved.indexOf('.') < 0 ? ClojureValueClasses.clojureLang(resolved) : null;
		return lang != null ? lang : resolved;
	}

	/**
	 * The class an {@code extend} target names when a value reaches its row only by
	 * walking its classes past its own -- the oracle's superclass chain, then its
	 * interfaces: a throwable (a condition's tag names no class), an interface or
	 * abstract class over core kinds ({@code clojure.lang.IRef}, {@code IDeref}), a host
	 * class, {@code java.util.Date}, which a {@code java.sql.Timestamp} extends, and an
	 * interface spelled like a core kind that other kinds' values implement too
	 * ({@code clojure.lang.Sequential}, {@link #reachesOtherKinds}): the walk then picks
	 * the most specific of the protocol's interfaces for such a value, as the oracle's
	 * lookup does, where an exact key would answer ahead of a more specific one
	 * ({@code ISeq} for a list). Null for a target whose row its values' tag names
	 * exactly ({@link #extendKeyForm}), a {@code java.io.File}, URL or URI among them.
	 * @param ctx the lowering
	 * @param typeName the target's spelling
	 * @return the walked class's binary name, or null
	 */
	static @Nullable String walkTargetOf(ClojureLowering ctx, String typeName) {
		if (ClojureDispatchLowering.isObjectClassName(ctx, typeName) || typeName.equals("nil")
				|| ctx.typeDefOf(typeName) != null) {
			return null;
		}
		String fqn = ClojureNamespaceLowering.resolveClass(ctx, typeName);
		if (ClojureDispatchLowering.DISPATCH_CLASS_KEYWORDS.containsKey(fqn.substring(fqn.lastIndexOf('.') + 1))) {
			return reachesOtherKinds(ctx, typeName) ? walkedName(ctx, typeName) : null;
		}
		if (ClojureIoLowering.EXTENDABLE.contains(fqn)
				|| ClojureClassBases.NUMBER_SUPERS.containsKey(walkedName(ctx, typeName))) {
			return null;
		}
		if (ClojureClassBases.TIME_VALUE_DISPATCH.containsKey(fqn)) {
			return ClojureClassBases.timeValueSubclassesOf(fqn).isEmpty() ? null : fqn;
		}
		return walkedName(ctx, typeName);
	}

	/**
	 * Records an extension of the protocol to a walked class: the class's test joins the
	 * protocol runtime's walk, and a protocol whose dispatchers lowered without the walk
	 * is a miss the lowering starts over for ({@link ClojureLowering#walkMisses}). A
	 * class no value here can be an instance of needs no walk.
	 */
	static void noteWalk(ClojureLowering ctx, ClojureLowering.ProtocolDef def, String typeName) {
		String walked = walkTargetOf(ctx, typeName);
		if (walked == null) {
			return;
		}
		LispVal test = ClojureDispatchLowering.instanceTest(ctx, typeName, WALK_VALUE);
		if (test instanceof LispNil) {
			return;
		}
		putWalkTest(ctx, walked, test);
		if (!walks(ctx, def)) {
			ctx.walkMisses.add(def.methodsVar().name());
			walkAtMacroTime(ctx, def);
		}
	}

	/**
	 * Hands the macro-time evaluator the protocol's dispatchers walking, once this pass
	 * learned (a walk or guard miss) that the ones it handed over cannot reach the class
	 * just extended to. The pass starts over for the program's forms, but a macro body it
	 * expands before then -- core.match's {@code syntax-tag} of a pattern list, its
	 * {@code ISeq} row -- dispatches as the program will: the walk answers what the
	 * guarded or plain dispatcher of the next pass does. Once per protocol and pass.
	 */
	private static void walkAtMacroTime(ClojureLowering ctx, ClojureLowering.ProtocolDef def) {
		if (ctx.macroEvaluator == null || !ctx.walkingAtMacroTime.add(def.methodsVar().name())) {
			return;
		}
		for (String method : def.methods()) {
			dispatcherForms(ctx, method, def, true).forEach(ctx.macroEvaluator::define);
		}
	}

	/**
	 * Adds a walked class's test to the protocol runtime's walk. The macro-time
	 * evaluator's walk was built over no class
	 * ({@link ClojureLowering#macroTimeRuntimeForms}), so each new class hands it the
	 * walk again, over every class so far: a macro body dispatching on one (hiccup's
	 * {@code render-html} of a seq while {@code html} expands) takes the class's row as
	 * the program does.
	 */
	private static void putWalkTest(ClojureLowering ctx, String walked, LispVal test) {
		if (ctx.walkTests.putIfAbsent(walked, test) == null && ctx.macroEvaluator != null) {
			for (LispVal form : walkRuntime(ctx)) {
				ctx.macroEvaluator.define(form);
			}
		}
	}

	/** Whether the protocol's dispatchers walk the classes of their target. */
	static boolean walks(ClojureLowering ctx, ClojureLowering.ProtocolDef def) {
		return ctx.open || ctx.walkingProtocols.contains(def.methodsVar().name());
	}

	/**
	 * The second key an extension row is stored under when {@link #extendKeyForm} keys
	 * its target by the one core kind whose values are instances of it but values of no
	 * such kind may be too: an interface a record's, deftype's or reify's body may
	 * implement ({@link ClojureInterfaces}), or one every record implements
	 * ({@code clojure.lang.IPersistentMap} and {@code java.util.Map}, keyed by
	 * {@code :map}). It is the target's binary name, which the protocol walk reaches
	 * through the target's {@code instance?} test, so such a value takes the row the core
	 * kind does, like the oracle. Null for any other target, whose single key already
	 * serves every instance (a walked class's test covers typed values too).
	 * @param ctx the lowering
	 * @param typeName the target's spelling
	 * @return the walked key, or null
	 */
	static @Nullable LispVal interfaceWalkKey(ClojureLowering ctx, String typeName) {
		if (ClojureDispatchLowering.isObjectClassName(ctx, typeName) || typeName.equals("nil")
				|| ctx.typeDefOf(typeName) != null || walkTargetOf(ctx, typeName) != null) {
			return null;
		}
		String name = walkedName(ctx, typeName);
		if (ClojureInterfaces.named(name) == null && !reachesRecords(name)) {
			return null;
		}
		return ClojureCollectionLowering.keywordForm(name);
	}

	/** Whether every record is an instance of the class (its map interfaces). */
	private static boolean reachesRecords(String name) {
		return ClojureValueClasses.kindsOf(name).contains(ClojureValueClasses.Kind.RECORD);
	}

	/**
	 * Whether a target spelled like a core kind ({@code DISPATCH_CLASS_KEYWORDS}) is an
	 * interface values of another kind implement too: a vector is a
	 * {@code clojure.lang.Sequential} and a {@code java.util.List} ({@code :list}), a
	 * keyword a {@code clojure.lang.IFn} ({@code :function}), a map a
	 * {@code clojure.lang.IPersistentCollection} ({@code :list}).
	 */
	private static boolean reachesOtherKinds(ClojureLowering ctx, String typeName) {
		String fqn = ClojureNamespaceLowering.resolveClass(ctx, typeName);
		String kind = ClojureDispatchLowering.DISPATCH_CLASS_KEYWORDS.get(fqn.substring(fqn.lastIndexOf('.') + 1));
		if (kind == null) {
			return false;
		}
		for (ClojureValueClasses.Kind one : ClojureValueClasses.kindsOf(walkedName(ctx, typeName))) {
			boolean typed = one == ClojureValueClasses.Kind.RECORD || one == ClojureValueClasses.Kind.DEFTYPE
					|| one == ClojureValueClasses.Kind.REIFY;
			if (!typed && !kind.equals(ClojureValueClasses.dispatchKeyword(one))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The guard test every record answers ({@link #noteInterfaceWalk}).
	 */
	static final String RECORD_P = "RONTOLISP::%CLOJURE-RECORD-P";

	/**
	 * Records an extension to a target with a second, walked key
	 * ({@link #interfaceWalkKey}): the target's {@code instance?} test joins the protocol
	 * runtime's walk under its binary name and guards the protocol's walk
	 * ({@link ClojureLowering#interfaceGuards}) with the test of its family, and with
	 * {@link #RECORD_P} when every record is an instance of it and the program defines
	 * one ({@link #noteRecordGuards}). A protocol whose dispatchers lowered without that
	 * guard is a miss the lowering starts over for.
	 */
	static void noteInterfaceWalk(ClojureLowering ctx, ClojureLowering.ProtocolDef def, String typeName) {
		String name = walkedName(ctx, typeName);
		putWalkTest(ctx, name, ClojureDispatchLowering.instanceTest(ctx, typeName, WALK_VALUE));
		String protocol = def.methodsVar().name();
		if (walks(ctx, def)) {
			return;
		}
		ClojureInterfaces.HostInterface implemented = ClojureInterfaces.named(name);
		boolean missed = implemented != null && guard(ctx, protocol, implemented.test());
		if (reachesRecords(name)) {
			ctx.recordGuards.add(protocol);
			if (definesRecord(ctx)) {
				missed |= guard(ctx, protocol, RECORD_P);
			}
		}
		if (missed) {
			walkAtMacroTime(ctx, def);
		}
	}

	/**
	 * A guard test the protocol's dispatchers must ask, a miss unless they do.
	 * @return whether it is a miss
	 */
	private static boolean guard(ClojureLowering ctx, String protocol, String test) {
		if (ctx.interfaceGuards.getOrDefault(protocol, Set.of()).contains(test)) {
			return false;
		}
		ctx.guardMisses.computeIfAbsent(protocol, ignored -> new LinkedHashSet<>()).add(test);
		return true;
	}

	private static boolean definesRecord(ClojureLowering ctx) {
		return ctx.types.values().stream().anyMatch(ClojureLowering.TypeDef::record);
	}

	/**
	 * The record guards a program's last file settles: a protocol extended to an
	 * interface every record implements ({@link #noteInterfaceWalk}) before a later file
	 * defined the first record guards its walk with {@link #RECORD_P} too.
	 * @param ctx the lowering, every file lowered
	 */
	static void noteRecordGuards(ClojureLowering ctx) {
		if (definesRecord(ctx)) {
			for (String protocol : ctx.recordGuards) {
				if (!ctx.open && !ctx.walkingProtocols.contains(protocol)) {
					guard(ctx, protocol, RECORD_P);
				}
			}
		}
	}

	/**
	 * The guard of a protocol whose dispatchers do not walk but which the program extends
	 * to interfaces keyed by a core kind ({@link #noteInterfaceWalk}): the disjunction of
	 * those interfaces' tests over the target, each an arm of its family, and the record
	 * test ({@link #RECORD_P}) where a record implements one; null when there is none.
	 */
	static @Nullable LispVal interfaceGuard(ClojureLowering ctx, ClojureLowering.ProtocolDef def, LispVal target) {
		Set<String> tests = ctx.interfaceGuards.get(def.methodsVar().name());
		if (tests == null || tests.isEmpty() || walks(ctx, def)) {
			return null;
		}
		List<LispVal> disjuncts = new ArrayList<>();
		for (String test : tests) {
			disjuncts.add(ClojureLowerUtil.list(new LispSymbol(test), target));
		}
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym("or"), disjuncts);
	}

	/**
	 * The protocol runtime's walk: {@code (C%PROTOCOL-SUPER x table method miss)} answers
	 * the row of the protocol table {@code table} under the first walked class {@code x}
	 * is an instance of that has one -- its {@code method}'s lambda, or the row itself
	 * for a nil {@code method} ({@code satisfies?}) -- else {@code miss}. The classes go
	 * in the order of the oracle's protocol lookup past the value's own class
	 * ({@link #walkOrder}).
	 */
	static List<LispVal> walkRuntime(ClojureLowering ctx) {
		LispSymbol table = new LispSymbol("table");
		LispSymbol method = new LispSymbol("method");
		LispSymbol miss = new LispSymbol("miss");
		LispSymbol key = new LispSymbol("key");
		LispSymbol inner = new LispSymbol("inner");
		LispSymbol found = new LispSymbol("found");
		LispVal rowBody = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(inner,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, table, miss)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), inner, miss), miss,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), method,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), method, inner, miss), inner)));
		LispVal row = ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"), new LispSymbol(PROTOCOL_ROW),
				ClojureLowerUtil.list(List.of(table, key, method, miss)), rowBody);
		List<LispVal> body = new ArrayList<>();
		boolean first = true;
		for (String walked : walkOrder(ctx.walkTests.keySet())) {
			LispVal store = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ctx.walkTests.getOrDefault(walked, ClojureLowering.NIL_CONST),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), found,
							ClojureLowerUtil.list(new LispSymbol(PROTOCOL_ROW), table,
									ClojureCollectionLowering.keywordForm(walked), method, miss)));
			body.add(first ? store : ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), found, miss), store));
			first = false;
		}
		body.add(found);
		LispVal walk = ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"), new LispSymbol(PROTOCOL_SUPER),
				ClojureLowerUtil.list(List.of(WALK_VALUE, table, method, miss)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
						ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(found, miss))),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), body)));
		return List.of(row, walk);
	}

	/**
	 * The walked classes in the order the oracle's protocol lookup tries a value's
	 * supertypes past its own class: the superclasses first, then the interfaces, each
	 * ahead of its own supertypes ({@link ClojureValueClasses#isSubtype}); unrelated ones
	 * in the order spelled.
	 */
	static List<String> walkOrder(Collection<String> classes) {
		List<String> ordered = new ArrayList<>();
		for (boolean interfaces : new boolean[] { false, true }) {
			List<String> rank = new ArrayList<>();
			for (String each : classes) {
				if (ClojureValueClasses.isInterface(each) == interfaces) {
					rank.add(each);
				}
			}
			while (!rank.isEmpty()) {
				String next = rank.get(0);
				for (String candidate : rank) {
					if (rank.stream().noneMatch(other -> ClojureValueClasses.isSubtype(other, candidate))) {
						next = candidate;
						break;
					}
				}
				ordered.add(next);
				rank.remove(next);
			}
		}
		return ordered;
	}

	/**
	 * Whether an {@code extend} target names a record or deftype the program defines, so
	 * its key is that type's tag ({@link #extendKeyForm}).
	 */
	static boolean isTypedTarget(ClojureLowering ctx, String typeName) {
		return !ClojureDispatchLowering.isObjectClassName(ctx, typeName) && !typeName.equals("nil")
				&& ctx.typeDefOf(typeName) != null;
	}

	/**
	 * Stores one extension row: under the target's tag, or (for {@code Object}) the
	 * protocol's default global consulted on a miss. The method must belong to the
	 * protocol, like the inline implementations; {@code typed} says the key is a record's
	 * or deftype's tag ({@link #rowStoreForm}).
	 */
	static LispVal extendRow(ClojureLowering ctx, String protocol, @Nullable LispVal key,
			ClojureLowering.TypeMethod impl, boolean typed) {
		return extendRow(ctx, protocol, key, null, impl, typed);
	}

	/**
	 * {@link #extendRow(ClojureLowering, String, LispVal, ClojureLowering.TypeMethod, boolean)}
	 * also storing the lambda under {@code walkKey} when it is not null
	 * ({@link #interfaceWalkKey}): one lambda under both keys.
	 */
	static LispVal extendRow(ClojureLowering ctx, String protocol, @Nullable LispVal key, @Nullable LispVal walkKey,
			ClojureLowering.TypeMethod impl, boolean typed) {
		ClojureLowering.ProtocolDef def = protocolOf(ctx, protocol);
		if (def == null) {
			throw new LispReadException("No such protocol: " + protocol);
		}
		ClojureLowerUtil.isTrue(def.methods().contains(impl.method()),
				"Can't define method not in interfaces: " + impl.method());
		LispVal lambda = extensionLambda(ctx, impl);
		if (key == null) {
			return objectStoreForm(def, impl.method(), lambda);
		}
		if (walkKey == null) {
			return rowStoreForm(ctx, def, def.methodsVar(), key, impl.method(), lambda, typed);
		}
		return storedTwice(ctx, def, key, walkKey, impl.method(), lambda);
	}

	/**
	 * One method lambda stored under the core kind's key and the interface's walked key
	 * ({@link #interfaceWalkKey}).
	 */
	private static LispVal storedTwice(ClojureLowering ctx, ClojureLowering.ProtocolDef def, LispVal key,
			LispVal walkKey, String method, LispVal lambda) {
		LispSymbol shared = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(shared, lambda))),
				rowStoreForm(ctx, def, def.methodsVar(), key, method, shared, false),
				rowStoreForm(ctx, def, def.methodsVar(), walkKey, method, shared, false));
	}

	/**
	 * Stores one {@code Object} row: the method keyword mapped to the lambda in the
	 * protocol's default table, made on first use (nil until then, so a protocol with no
	 * {@code Object} extension satisfies nothing it was not extended to).
	 */
	static LispVal objectStoreForm(ClojureLowering.ProtocolDef def, String method, LispVal lambda) {
		return objectStoreForm(def, ClojureCollectionLowering.keywordForm(method), lambda);
	}

	/**
	 * {@link #objectStoreForm(ClojureLowering.ProtocolDef, String, LispVal)} under the
	 * method keyword a form answers.
	 */
	private static LispVal objectStoreForm(ClojureLowering.ProtocolDef def, LispVal methodKey, LispVal lambda) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), def.defaultVar()),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.defaultVar(),
								ClojureCollectionLowering.makeTable())),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), methodKey, def.defaultVar()), lambda));
	}

	/**
	 * The fresh row an {@code extend} replaces the target's with before storing its
	 * entries: like the oracle's {@code assoc-in} of the method map, a later extend
	 * replaces the type's whole map instead of merging into it (g43). A nil target is
	 * {@code extendKeyForm}'s nil keyword, {@code Object} the default table, made fresh;
	 * the walked second key too, where one applies.
	 */
	static LispVal clearRowForm(ClojureLowering ctx, ClojureLowering.ProtocolDef def, @Nullable LispVal key,
			@Nullable LispVal walkKey) {
		if (key == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.defaultVar(),
					ClojureCollectionLowering.makeTable());
		}
		if (walkKey == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, def.methodsVar()),
					ClojureCollectionLowering.makeTable());
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, def.methodsVar()),
						ClojureCollectionLowering.makeTable()),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), walkKey, def.methodsVar()),
						ClojureCollectionLowering.makeTable()));
	}

	/**
	 * Drops the target's whole row, like the oracle's {@code extend} of a nil method map
	 * (g43): the tag's entry (and the walked second key's), or the {@code Object}
	 * default, so the type satisfies nothing again.
	 */
	static LispVal removeRowForm(ClojureLowering.ProtocolDef def, @Nullable LispVal key, @Nullable LispVal walkKey) {
		if (key == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.defaultVar(), ClojureLowering.NIL_CONST);
		}
		if (walkKey == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("remhash"), key, def.methodsVar());
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("remhash"), key, def.methodsVar()),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("remhash"), walkKey, def.methodsVar()));
	}

	/**
	 * Stores the computed method map as-is under the target's tag, replacing the whole
	 * row like the oracle's {@code assoc-in} does (g43): a non-map method map satisfies
	 * and extends (its row is present) but dispatches nothing, and a nil one drops the
	 * row instead ({@link #removeRowForm}).
	 */
	static LispVal rawStoreForm(ClojureLowering.ProtocolDef def, @Nullable LispVal key, @Nullable LispVal walkKey,
			LispVal mmap) {
		if (key == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), def.defaultVar(), mmap);
		}
		if (walkKey == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, def.methodsVar()), mmap);
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), key, def.methodsVar()), mmap),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), walkKey, def.methodsVar()), mmap));
	}

	/**
	 * The var key of the protocol a name resolves to, or null when it names none.
	 */
	static @Nullable String protocolKeyOf(ClojureLowering ctx, String protocol) {
		return ctx.isLocal(protocol) ? null : ctx.resolveVar(protocol);
	}

	/**
	 * Refuses an {@code extend} of a record or deftype to a protocol its own body already
	 * implements, like the oracle's {@code class X already directly
	 * implements interface I for protocol:#'ns/P} (g43). Only a body implementation
	 * counts: a type with no body for the protocol extends and re-extends freely.
	 */
	static void refuseBodyImpl(ClojureLowering ctx, String protocol, String target) {
		ClojureLowering.TypeDef type = ctx.typeDefOf(target);
		if (type == null) {
			return;
		}
		String key = protocolKeyOf(ctx, protocol);
		if (key != null && type.protocols().contains(key)) {
			throw new LispReadException("class " + type.className() + " already directly implements interface "
					+ interfaceName(key) + " for protocol:#'" + key);
		}
	}

	/**
	 * The statement noting a class a protocol is extended to ({@code clojure.lisp}), a
	 * statement of {@link ClojureArms.Family#EXTENDER}: {@code extenders} reads it, since
	 * a row's key is a tag, which several classes may share.
	 */
	static final String NOTE_EXTENDER = "RONTOLISP::%CLOJURE-NOTE-EXTENDER";

	/**
	 * The {@link #NOTE_EXTENDER} of an extension target: nil for {@code nil}, a record's
	 * or deftype's tag, which is its class value, else the class's name.
	 */
	private static LispVal extenderNote(ClojureLowering ctx, ClojureLowering.ProtocolDef def, String target) {
		ClojureLowering.TypeDef type = ctx.typeDefOf(target);
		LispVal cls = target.equals("nil") ? ClojureLowering.NIL_CONST
				: type != null ? typeTagForm(ctx, type) : LispString.literal(walkedName(ctx, target));
		return ClojureLowerUtil.list(new LispSymbol(NOTE_EXTENDER), def.methodsVar(), cls);
	}

	/**
	 * The rows of an {@code extend-protocol}, {@code extend-type} or {@code extend},
	 * answering nil like the oracle rather than the last row's stored lambda.
	 */
	private static LispVal extensionRows(List<LispVal> rows) {
		if (rows.isEmpty()) {
			return ClojureLowering.NIL_CONST;
		}
		List<LispVal> body = new ArrayList<>(rows);
		body.add(ClojureLowering.NIL_CONST);
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), body);
	}

	/**
	 * Whether a type operand is resolved while lowering: a symbol no local holds. Any
	 * other operand -- a local, or a form such as {@code (class 1)} -- is a type value
	 * the program computes, which the run-time {@code extend} reads
	 * ({@link #computedExtend}).
	 * @param ctx the hub
	 * @param operand the type operand
	 * @return whether it is a literal name
	 */
	private static boolean staticTypeOperand(ClojureLowering ctx, LispVal operand) {
		return operand instanceof LispSymbol s && !ctx.isLocal(s.name()) && ctx.resolveVar(s.name()) == null;
	}

	/**
	 * Whether a protocol operand is resolved while lowering: a symbol no local holds that
	 * names a protocol. A local, or any other form, is a protocol value computed at run
	 * time.
	 * @param ctx the hub
	 * @param operand the protocol operand
	 * @return whether it is a literal protocol name
	 */
	private static boolean staticProtocolOperand(ClojureLowering ctx, LispVal operand) {
		return operand instanceof LispSymbol s && !ctx.isLocal(s.name()) && protocolOf(ctx, s.name()) != null;
	}

	/**
	 * The run-time {@code extend} a computed type or protocol lowers to: each operand
	 * evaluated in the oracle's order (the type first, then each protocol and method
	 * map), through {@link #EXTEND_CALL}, which reads the protocol through the registry
	 * and the type as a class value. A literal protocol whose methods are known validates
	 * a literal map's entries, like the head call; a computed protocol leaves that to the
	 * run time, which skips entries naming no method like the oracle.
	 * @param ctx the hub
	 * @param items the whole form
	 * @return the call
	 */
	private static LispVal computedExtend(ClojureLowering ctx, List<LispVal> items) {
		ctx.usedProtocols = true;
		ctx.usedProtocolValues = true;
		List<LispVal> args = new ArrayList<>();
		args.add(ctx.lower(items.get(1)));
		for (int p = 2; p + 1 < items.size(); p += 2) {
			args.add(ctx.lower(items.get(p)));
			args.add(ctx.lower(items.get(p + 1)));
		}
		return ClojureLowerUtil.list(new LispSymbol(EXTEND_CALL),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
	}

	/**
	 * One {@code extend} call of a computed {@code extend-protocol} or
	 * {@code extend-type}: the type and protocol forms, then each method's keyword to its
	 * lambda ({@link #extensionLambda}), built by
	 * {@link ClojureCollectionLowering#mapBuild}.
	 * @param ctx the hub
	 * @param type the type form
	 * @param protocol the protocol form
	 * @param methods the method implementations
	 * @return the extend call
	 */
	private static LispVal computedTypeExtend(ClojureLowering ctx, LispVal type, LispVal protocol,
			List<ClojureLowering.TypeMethod> methods) {
		ctx.usedProtocols = true;
		ctx.usedProtocolValues = true;
		List<LispVal> pairs = new ArrayList<>();
		for (ClojureLowering.TypeMethod method : methods) {
			pairs.add(ClojureCollectionLowering.keywordForm(method.method()));
			pairs.add(extensionLambda(ctx, method));
		}
		List<LispVal> args = new ArrayList<>();
		args.add(type);
		args.add(protocol);
		args.add(ClojureCollectionLowering.mapBuild(pairs));
		return ClojureLowerUtil.list(new LispSymbol(EXTEND_CALL),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
	}

	/**
	 * The method implementations a computed {@code extend-protocol} type spells: each a
	 * list whose head is the method name. A non-list datum ends the type's methods.
	 * @param items the whole form
	 * @param at the index past the type
	 * @param def the protocol when its name is literal, else null
	 * @return the methods
	 */
	private static List<ClojureLowering.TypeMethod> protocolTypeMethods(ClojureLowering ctx, List<LispVal> items,
			int at, ClojureLowering.@Nullable ProtocolDef def) {
		List<ClojureLowering.TypeMethod> methods = new ArrayList<>();
		while (at < items.size() && !(items.get(at) instanceof LispSymbol)) {
			List<LispVal> impl = ClojureLowerUtil.items(items.get(at));
			if (impl == null || impl.size() < 2 || !(ClojureLowerUtil.stripMeta(impl.get(0)) instanceof LispSymbol)) {
				throw new LispReadException(
						"a method implementation takes a name, parameters and a body, not " + items.get(at).print());
			}
			String method = methodName(((LispSymbol) ClojureLowerUtil.stripMeta(impl.get(0))).name());
			if (def != null) {
				ClojureLowerUtil.isTrue(def.methods().contains(method),
						"Can't define method not in interfaces: " + method);
			}
			methods.add(extensionMethod(method, impl));
			at++;
		}
		return methods;
	}

	/**
	 * Whether an {@code extend-protocol} form names a type the program computes: a type
	 * operand that is no local symbol, at each position the form's shape expects one.
	 * @param ctx the hub
	 * @param items the whole form
	 * @return whether any type operand is computed
	 */
	private static boolean computedTypeOperand(ClojureLowering ctx, List<LispVal> items) {
		int at = 2;
		while (at < items.size()) {
			if (!staticTypeOperand(ctx, items.get(at))) {
				return true;
			}
			at++;
			while (at < items.size() && !(items.get(at) instanceof LispSymbol)) {
				at++;
			}
		}
		return false;
	}

	/**
	 * {@code extend-protocol} whose protocol or a type is computed at run time: one
	 * run-time {@code extend} per type (the oracle's expansion), the protocol form
	 * evaluated in each, the methods a map of keyword to lambda
	 * ({@link #computedTypeExtend}).
	 * @param ctx the hub
	 * @param items the whole form
	 * @param def the protocol when its name is literal, else null
	 * @return the forms
	 */
	private static LispVal computedExtendProtocol(ClojureLowering ctx, List<LispVal> items,
			ClojureLowering.@Nullable ProtocolDef def) {
		ctx.usedProtocols = true;
		ctx.usedProtocolValues = true;
		LispVal protocol = ctx.lower(items.get(1));
		List<LispVal> rows = new ArrayList<>();
		int at = 2;
		while (at < items.size()) {
			LispVal type = ctx.lower(items.get(at));
			at++;
			List<ClojureLowering.TypeMethod> methods = protocolTypeMethods(ctx, items, at, def);
			at += methods.size();
			rows.add(computedTypeExtend(ctx, type, protocol, methods));
		}
		return extensionRows(rows);
	}

	/**
	 * {@code (extend-protocol P Type (method [target & args] body...)+ ...)}: one row per
	 * method per type, like {@code defmethod} rows. The type may repeat (later rows win,
	 * like the oracle); a method of several arities spells them as {@code fn} clauses
	 * ({@link #extensionMethod}). A type the program computes, or a protocol a local
	 * holds, lowers to run-time extends ({@link #computedExtendProtocol}).
	 */
	static LispVal extendProtocolForm(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 3, "extend-protocol takes a protocol, a type and methods");
		ClojureLowering.ProtocolDef def = null;
		if (items.get(1) instanceof LispSymbol protocol && !ctx.isLocal(protocol.name())) {
			def = protocolOf(ctx, protocol.name());
			if (def == null && !computedProtocolOperand(ctx, protocol.name())) {
				throw noSuchProtocol(ctx, protocol.name());
			}
		}
		if (def == null || computedTypeOperand(ctx, items)) {
			return computedExtendProtocol(ctx, items, def);
		}
		String protocol = ((LispSymbol) items.get(1)).name();
		List<LispVal> rows = new ArrayList<>();
		int at = 2;
		while (at < items.size()) {
			ClojureLowerUtil.isTrue(items.get(at) instanceof LispSymbol, "extend-protocol takes a type name");
			String target = ((LispSymbol) items.get(at)).name();
			refuseBodyImpl(ctx, protocol, target);
			LispVal key = extendKeyForm(ctx, target, "extend-protocol");
			LispVal walkKey = interfaceWalkKey(ctx, target);
			boolean typed = isTypedTarget(ctx, target);
			at++;
			if (at < items.size() && !(items.get(at) instanceof LispSymbol)) {
				noteWalk(ctx, def, target);
				if (walkKey != null) {
					noteInterfaceWalk(ctx, def, target);
				}
			}
			// a later extend replaces the type's whole row, like the oracle (g43):
			// the clear answers the group's rows, even a bare type's
			rows.add(extenderNote(ctx, def, target));
			rows.add(clearRowForm(ctx, def, key, walkKey));
			while (at < items.size() && !(items.get(at) instanceof LispSymbol)) {
				List<LispVal> impl = ClojureLowerUtil.items(items.get(at));
				if (impl == null || impl.size() < 2
						|| !(ClojureLowerUtil.stripMeta(impl.get(0)) instanceof LispSymbol)) {
					throw new LispReadException("a method implementation takes a name, parameters and a body, not "
							+ items.get(at).print());
				}
				String method = methodName(((LispSymbol) ClojureLowerUtil.stripMeta(impl.get(0))).name());
				rows.add(extendRow(ctx, protocol, key, walkKey, extensionMethod(method, impl), typed));
				at++;
			}
		}
		ctx.usedProtocols = true;
		return extensionRows(rows);
	}

	/**
	 * Whether an {@code extend-type} group head is a symbol a local holds, so the
	 * protocol is a value computed at run time.
	 * @param ctx the hub
	 * @param items the whole form
	 * @return whether any group head names a local
	 */
	private static boolean localProtocolGroup(ClojureLowering ctx, List<LispVal> items) {
		for (int at = 2; at < items.size(); at++) {
			if (items.get(at) instanceof LispSymbol protocol && !protocol.name().startsWith(":")) {
				if (ctx.isLocal(protocol.name())) {
					return true;
				}
				if (computedProtocolOperand(ctx, protocol.name())) {
					// a var holding a protocol value, read when the extend runs
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * {@code extend-type} whose type the program computes: one run-time {@code extend}
	 * naming each protocol group (a protocol a local holds evaluated as a value, a
	 * literal one validated like the head call).
	 * @param ctx the hub
	 * @param items the whole form
	 * @return the call
	 */
	private static LispVal computedExtendType(ClojureLowering ctx, List<LispVal> items) {
		ctx.usedProtocols = true;
		ctx.usedProtocolValues = true;
		List<LispVal> args = new ArrayList<>();
		args.add(ctx.lower(items.get(1)));
		int at = 2;
		while (at < items.size()) {
			LispVal head = items.get(at);
			if (!(head instanceof LispSymbol protocol) || protocol.name().startsWith(":")) {
				throw new LispReadException("extend-type methods group under a protocol name, not " + head.print());
			}
			ClojureLowering.ProtocolDef def = null;
			if (!ctx.isLocal(protocol.name())) {
				def = protocolOf(ctx, protocol.name());
				if (def == null && !computedProtocolOperand(ctx, protocol.name())) {
					throw noSuchProtocol(ctx, protocol.name());
				}
			}
			args.add(ctx.lower(head));
			at++;
			List<ClojureLowering.TypeMethod> methods = protocolTypeMethods(ctx, items, at, def);
			at += methods.size();
			List<LispVal> pairs = new ArrayList<>();
			for (ClojureLowering.TypeMethod method : methods) {
				pairs.add(ClojureCollectionLowering.keywordForm(method.method()));
				pairs.add(extensionLambda(ctx, method));
			}
			args.add(ClojureCollectionLowering.mapBuild(pairs));
		}
		return ClojureLowerUtil.list(new LispSymbol(EXTEND_CALL),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
	}

	/**
	 * {@code (extend-type T Protocol (method [target & args] body...)+ ...)}: the same
	 * rows, grouped under protocol names. A bare method group (no protocol) is refused:
	 * there is no interface to check it against. A type the program computes, or a
	 * protocol a local holds, lowers to a run-time extend ({@link #computedExtendType}).
	 */
	static LispVal extendTypeForm(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 3, "extend-type takes a type, a protocol and methods");
		if (!staticTypeOperand(ctx, items.get(1)) || localProtocolGroup(ctx, items)) {
			return computedExtendType(ctx, items);
		}
		String target = ((LispSymbol) items.get(1)).name();
		LispVal key = extendKeyForm(ctx, target, "extend-type");
		LispVal walkKey = interfaceWalkKey(ctx, target);
		boolean typed = isTypedTarget(ctx, target);
		List<ClojureLowering.ImplGroup> groups = implGroups(ctx, items.subList(2, items.size()), "extend-type");
		List<LispVal> rows = new ArrayList<>();
		for (ClojureLowering.ImplGroup group : groups) {
			refuseBodyImpl(ctx, group.protocol(), target);
			ClojureLowering.ProtocolDef groupDef = protocolOf(ctx, group.protocol());
			if (groupDef != null) {
				rows.add(extenderNote(ctx, groupDef, target));
				rows.add(clearRowForm(ctx, groupDef, key, walkKey));
			}
			for (ClojureLowering.TypeMethod impl : group.methods()) {
				rows.add(extendRow(ctx, group.protocol(), key, walkKey, impl, typed));
			}
			ClojureLowering.ProtocolDef def = protocolOf(ctx, group.protocol());
			if (def != null && !group.methods().isEmpty()) {
				noteWalk(ctx, def, target);
				if (walkKey != null) {
					noteInterfaceWalk(ctx, def, target);
				}
			}
		}
		ctx.usedProtocols = true;
		return extensionRows(rows);
	}

	/**
	 * {@code (extend T Protocol {method fn ...} ...)}: the same rows from each protocol's
	 * map of method functions -- a map literal's entries lowered in place, a map the
	 * program computes ({@code clojure.java.io/default-streams-impl} with a row replaced)
	 * stored entry by entry when it runs ({@link #computedRows}). A type or protocol the
	 * program computes (a local, a form) lowers to the run-time extend
	 * ({@link #computedExtend}).
	 */
	static LispVal extendForm(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 4 && items.size() % 2 == 0,
				"extend takes a type, then a protocol and a map of methods, any number of times");
		List<ClojureLowering.ProtocolDef> defs = new ArrayList<>();
		boolean staticOperands = staticTypeOperand(ctx, items.get(1));
		for (int p = 2; p < items.size(); p += 2) {
			if (!(items.get(p) instanceof LispSymbol protocol)) {
				staticOperands = false;
				defs.add(null);
				continue;
			}
			if (ctx.isLocal(protocol.name())) {
				staticOperands = false;
				defs.add(null);
				continue;
			}
			ClojureLowering.ProtocolDef def = protocolOf(ctx, protocol.name());
			if (def == null) {
				if (computedProtocolOperand(ctx, protocol.name())) {
					// a var holding a protocol value: the run-time extend reads it
					staticOperands = false;
					defs.add(null);
					continue;
				}
				throw noSuchProtocol(ctx, protocol.name());
			}
			defs.add(def);
		}
		if (!staticOperands) {
			return computedExtend(ctx, items);
		}
		String target = ((LispSymbol) items.get(1)).name();
		LispVal key = extendKeyForm(ctx, target, "extend");
		LispVal walkKey = interfaceWalkKey(ctx, target);
		boolean typed = isTypedTarget(ctx, target);
		List<LispVal> rows = new ArrayList<>();
		for (int p = 2; p < items.size(); p += 2) {
			ClojureLowering.ProtocolDef def = defs.get(p / 2 - 1);
			String protocol = ((LispSymbol) items.get(p)).name();
			refuseBodyImpl(ctx, protocol, target);
			rows.add(extenderNote(ctx, def, target));
			List<LispVal> entries = ClojureLowerUtil.items(items.get(p + 1));
			if (entries == null || entries.isEmpty() || !ClojureLowerUtil.isSymbolNamed(entries.get(0), "%hash-map")) {
				noteWalk(ctx, def, target);
				if (walkKey != null) {
					noteInterfaceWalk(ctx, def, target);
				}
				rows.add(computedRows(ctx, def, key, walkKey, typed, ctx.lower(items.get(p + 1))));
				continue;
			}
			if (entries.size() > 1) {
				noteWalk(ctx, def, target);
				if (walkKey != null) {
					noteInterfaceWalk(ctx, def, target);
				}
			}
			// a later extend replaces the type's whole row, like the oracle (g43)
			rows.add(clearRowForm(ctx, def, key, walkKey));
			for (int i = 1; i < entries.size(); i += 2) {
				ClojureLowerUtil.isTrue(entries.get(i) instanceof LispSymbol k && k.name().startsWith(":"),
						"extend takes keyword method names, not " + entries.get(i).print());
				String method = ((LispSymbol) entries.get(i)).name().substring(1);
				ClojureLowerUtil.isTrue(def.methods().contains(method),
						"Can't define method not in interfaces: " + method);
				LispVal fun = ClojureBindingLowering.fnValue(ctx, entries.get(i + 1));
				LispVal row;
				if (key == null) {
					row = objectStoreForm(def, method, fun);
				}
				else if (walkKey == null) {
					row = rowStoreForm(ctx, def, def.methodsVar(), key, method, fun, typed);
				}
				else {
					row = storedTwice(ctx, def, key, walkKey, method, fun);
				}
				rows.add(row);
			}
		}
		ctx.usedProtocols = true;
		return extensionRows(rows);
	}

	/** The run-time store of a computed map's rows ({@link #computedRows}). */
	static final String EXTEND_ROWS = "RONTOLISP::%CLOJURE-EXTEND-ROWS";

	/**
	 * The rows of a map of method functions the program computes, stored when it runs:
	 * {@code (%clojure-extend-rows entry raw remove fresh map methods)} replaces the
	 * target's whole row like the oracle's {@code assoc-in} does (g43): nil removes it
	 * ({@code remove}), a map (or record, or sorted) replaces it with a fresh row holding
	 * {@code entry} of each entry naming one of the protocol's methods (any other entry
	 * is never looked up, as in the oracle, so none is stored), and anything else
	 * replaces it as-is ({@code raw}) -- satisfying and extending, but dispatching
	 * nothing, like the oracle.
	 */
	private static LispVal computedRows(ClojureLowering ctx, ClojureLowering.ProtocolDef def, @Nullable LispVal key,
			@Nullable LispVal walkKey, boolean typed, LispVal map) {
		LispSymbol method = ctx.freshTemp();
		LispSymbol fun = ctx.freshTemp();
		LispVal entry;
		if (key == null) {
			entry = objectStoreForm(def, method, fun);
		}
		else if (typed && def.reducerRow() != null) {
			entry = ClojureLowerUtil.list(new LispSymbol(def.reducerRow()), def.methodsVar(), key, fun);
		}
		else if (walkKey == null) {
			entry = methodStoreForm(ctx, def.methodsVar(), key, method, fun);
		}
		else {
			entry = ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
					methodStoreForm(ctx, def.methodsVar(), key, method, fun),
					methodStoreForm(ctx, def.methodsVar(), walkKey, method, fun));
		}
		LispSymbol mmap = ctx.freshTemp();
		List<LispVal> names = new ArrayList<>();
		// sorted: the emitted program is the same on every lowering
		for (String name : new TreeSet<>(def.methods())) {
			names.add(LispString.literal(name));
		}
		return ClojureLowerUtil.list(new LispSymbol(EXTEND_ROWS),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(List.of(method, fun)),
						entry),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(List.of(mmap)),
						rawStoreForm(def, key, walkKey, mmap)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(List.of()),
						removeRowForm(def, key, walkKey)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(List.of()),
						clearRowForm(ctx, def, key, walkKey)),
				map, ctx.quote(ClojureLowerUtil.list(names)));
	}

	/**
	 * {@code satisfies?} as a value: over the run-time protocol value (its methods table)
	 * and a value, like the call -- the tag's row, the inline table's first where the
	 * protocol is extend-via-metadata, the walk behind the registry's flag or guard, else
	 * the {@code Object} default. A value the registry holds no protocol for is the
	 * oracle's {@code NullPointerException}, like the call of a non-protocol. The count
	 * is checked first, in the oracle's words.
	 * @param ctx the hub
	 * @return the value form
	 */
	static LispVal satisfiesValue(ClojureLowering ctx) {
		ctx.usedProtocols = true;
		ctx.usedProtocolValues = true;
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("satisfies-args"));
		LispVal count = ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args);
		LispSymbol protocol = new LispSymbol(ClojureLowering.mangle("satisfies-protocol"));
		LispSymbol value = new LispSymbol(ClojureLowering.mangle("satisfies-value"));
		return ClojureLowerUtil
			.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("="), count, new LispInteger(
									2)),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
									ClojureLowerUtil.list(List.of(
											ClojureLowerUtil.list(protocol,
													ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args)),
											ClojureLowerUtil.list(value,
													ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), args)))),
									ClojureLowerUtil.list(new LispSymbol(SATISFIES_CALL), protocol, value)),
							ClojureLowerUtil.list(new LispSymbol(ClojureBindingLowering.FN_ARITY_ERROR), count,
									LispString.literal("clojure.core/satisfies?"))));
	}

	/**
	 * {@code extend} as a value: over the run-time type and its protocol and method-map
	 * pairs, like the call -- each pair in order, a trailing odd entry dropped, answering
	 * nil. A pair whose protocol the registry holds none of is the oracle's
	 * {@code IllegalArgumentException}, a method map that is no map ignored, and an entry
	 * naming no method of the protocol never stored; a type or method map that is no
	 * class or no map is the oracle's cast failure or ignored, like the call. Only the
	 * missing type checks the count, in the oracle's words -- any other count runs, like
	 * the oracle.
	 * @param ctx the hub
	 * @return the value form
	 */
	static LispVal extendValue(ClojureLowering ctx) {
		ctx.usedProtocols = true;
		ctx.usedProtocolValues = true;
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("extend-args"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
				ClojureLowerUtil.list(new LispSymbol(EXTEND_CALL), args));
	}

	/**
	 * {@code (satisfies? Protocol x)}: table membership -- the tag's row, or the
	 * {@code Object} row an extension installed, like the oracle. The protocol is a
	 * literal name, like {@code defmethod}'s multimethod.
	 */
	static LispVal satisfiesOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "satisfies? takes a protocol and a value");
		if (!(items.get(1) instanceof LispSymbol protocolOperand) || ctx.isLocal(protocolOperand.name())) {
			// a protocol the program computes: the run-time registry read, like the value
			ctx.usedProtocols = true;
			ctx.usedProtocolValues = true;
			return ClojureLowerUtil.list(new LispSymbol(SATISFIES_CALL), ctx.lower(items.get(1)),
					ctx.lower(items.get(2)));
		}
		String protocol = protocolOperand.name();
		ClojureLowering.ProtocolDef def = protocolOf(ctx, protocol);
		if (def == null) {
			if (computedProtocolOperand(ctx, protocol)) {
				// a var holding a protocol value: the run-time registry answers
				ctx.usedProtocols = true;
				ctx.usedProtocolValues = true;
				return ClojureLowerUtil.list(new LispSymbol(SATISFIES_CALL), ctx.lower(items.get(1)),
						ctx.lower(items.get(2)));
			}
			throw new LispReadException("No such protocol: " + protocol);
		}
		LispSymbol tag = ctx.freshTemp();
		LispSymbol miss = ctx.freshTemp();
		LispSymbol inner = ctx.freshTemp();
		LispSymbol value = ctx.freshTemp();
		LispVal lowered = ctx.lower(items.get(2));
		LispVal hit = ClojureLowerUtil.list(ClojureLowerUtil.sym("not"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), inner, miss));
		// nil never consults the Object row (g43: the oracle guards its default
		// behind the value's class); an explicit nil row still satisfies, like
		// the oracle (the answer reads the bound target of each path below)
		ctx.usedProtocols = true;
		LispVal row = ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), tag, def.methodsVar(), miss);
		if (def.inlineVar() != null) {
			// a body implementation lives in the inline table; metadata never
			// satisfies, like the oracle
			LispSymbol direct = ctx.freshTemp();
			row = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
					ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(direct,
							ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), tag, def.inlineVar(), miss)))),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), direct, miss), row, direct));
		}
		LispSymbol guarded = new LispSymbol(GUARDED_VALUE);
		LispVal guard = interfaceGuard(ctx, def, guarded);
		if (!walks(ctx, def) && guard == null) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
					ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(value, lowered),
							ClojureLowerUtil.list(tag, ClojureLowerUtil.list(new LispSymbol(PROTOCOL_TAG), value)),
							ClojureLowerUtil.list(miss,
									ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)),
							ClojureLowerUtil.list(inner, row))),
					satisfiesAnswer(ctx, hit, value, def.defaultVar()));
		}
		if (guard != null) {
			// a typed value implementing an interface extended under a core kind
			// satisfies it through the walk behind the interfaces' own tests (arms a
			// program storing no row of their families sheds)
			LispSymbol exact = ctx.freshTemp();
			LispVal walked = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
					ClojureLowerUtil.list(List.of(
							ClojureLowerUtil.list(exact, row))),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), exact, miss),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), guard,
									ClojureLowerUtil.list(new LispSymbol(PROTOCOL_SUPER), guarded, def.methodsVar(),
											ClojureLowering.NIL_CONST, miss),
									miss),
							exact));
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
					ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(guarded, lowered),
							ClojureLowerUtil.list(tag, ClojureLowerUtil.list(new LispSymbol(PROTOCOL_TAG), guarded)),
							ClojureLowerUtil.list(miss,
									ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)),
							ClojureLowerUtil.list(inner, walked))),
					satisfiesAnswer(ctx, hit, guarded, def.defaultVar()));
		}
		// a walked class's row satisfies too, like the oracle's
		LispSymbol exact = ctx.freshTemp();
		LispVal walked = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(exact, row))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"), exact, miss),
						ClojureLowerUtil.list(new LispSymbol(PROTOCOL_SUPER), value, def.methodsVar(),
								ClojureLowering.NIL_CONST, miss),
						exact));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(value, lowered),
						ClojureLowerUtil.list(tag, ClojureLowerUtil.list(new LispSymbol(PROTOCOL_TAG), value)),
						ClojureLowerUtil.list(miss,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), ClojureLowering.NIL_CONST)),
						ClojureLowerUtil.list(inner, walked))),
				satisfiesAnswer(ctx, hit, value, def.defaultVar()));
	}

	/**
	 * A {@code satisfies?} answer over the tag-row hit: true on a row, else the
	 * {@code Object} default where the target is not nil and the protocol has one (g43:
	 * nil never consults the default, like the oracle).
	 */
	private static LispVal satisfiesAnswer(ClojureLowering ctx, LispVal hit, LispVal target, LispSymbol defaultVar) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), hit, ClojureLowering.TRUE_CONST,
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("or"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), target),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), defaultVar)),
						ctx.falseVariable, ClojureLowering.TRUE_CONST));
	}

	/**
	 * {@code (reify Protocol (method [target & args] body...)+ ...)}: the opaque value
	 * {@code (:C%REIFY tag methods)} -- a single-shot map plus methods (never
	 * {@code proxy}, which stays the {@code java:} surface). A method named again over
	 * another parameter vector is another arity of it.
	 *
	 * <p>
	 * The rows belong to the SITE, like the oracle's one class per {@code reify} form:
	 * its tag is a constant no other site or type spells, and its protocol and interface
	 * rows are stored once, ahead of the top-level datum
	 * ({@link ClojureLowering#hoisted}), each holding a trampoline into the evaluation's
	 * own {@code methods} vector, the method lambdas closing over its locals. No
	 * evaluation writes a process-wide table, so a Ring handler's threads -- one per
	 * request on the interpreter and the JVM -- only read them, and the tables stop
	 * growing a row per evaluation.
	 */
	static LispVal reifyForm(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 1, "reify takes a protocol and methods");
		TypeBody parsed = typeBody(ctx, items.subList(1, items.size()), "reify");
		int site = ctx.counter++;
		List<String> reifyInterfaces = new ArrayList<>(parsed.named());
		reifyInterfaces.add("clojure.lang.IObj");
		// the site's class value: a name no symbol spells, and no other site's, over the
		// interfaces the oracle's class implements; a target without the host keeps the
		// keyword site tag its bytes carry
		LispVal tag = ctx.hostTarget ? typeClassForm(ctx.currentNs.replace('-', '_') + "$reify" + site,
				RECORD_OR_TYPE_FLAGS, reifyInterfaces) : ClojureCollectionLowering.keywordForm("reify " + site);
		List<LispVal> methods = new ArrayList<>();
		List<LispVal> rows = new ArrayList<>();
		for (ClojureLowering.ImplGroup group : parsed.groups()) {
			ClojureLowering.ProtocolDef def = protocolOf(ctx, group.protocol());
			if (def == null) {
				throw new LispReadException("No such protocol: " + group.protocol());
			}
			ctx.reifyTags.computeIfAbsent(def.key(), ignored -> new ArrayList<>()).add(tag);
			if (group.methods().isEmpty()) {
				rows.add(emptyRowForm(def.inlineTable(), tag));
			}
			for (ClojureLowering.TypeMethod impl : group.methods()) {
				LispVal lambda = inlineMethodLambda(ctx, impl, List.of(), null, Map.of());
				rows.add(rowStoreForm(ctx, def, def.inlineTable(), tag, impl.method(),
						reifyTrampoline(ctx, methods, lambda), true));
			}
		}
		// a reify prints as the oracle's class of the namespace it is lowered in
		String reifyClass = ctx.currentNs.replace('-', '_') + "$reify";
		List<LispVal> interfaceRows = parsed.interfaces().isEmpty() ? List.of()
				: ClojureInterfaces.rowForms(ctx, "reify", parsed.interfaces(), tag, reifyClass,
						(impl, dispatch, fallback) -> reifyTrampoline(ctx, methods, interfaceLambda(ctx, impl, dispatch,
								fallback, arity -> inlineArityLambda(ctx, arity, List.of(), null, Map.of()))));
		// what Java sees of it: an implementation of its Java interfaces
		ClojureJavaFaces.give(ctx, "reify", parsed.interfaces(), reifyClass, interfaceRows);
		rows.addAll(interfaceRows);
		ctx.hoisted.addAll(rows);
		ClojureMacroEvaluator macroTime = ctx.macroEvaluator;
		if (macroTime != null) {
			// an expansion may build one too
			for (LispVal row : rows) {
				macroTime.define(row);
			}
		}
		ctx.usedProtocols = true;
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), REIFY_TAG, tag,
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("vector"), methods));
	}

	/**
	 * A reify method's row entry: the lambda goes to the evaluation's {@code methods}
	 * vector, the row holds a trampoline calling the one of the instance it is handed
	 * first, which every caller of a row hands. A lambda over plain parameters keeps its
	 * count, so a call conses no argument list; any other is applied.
	 */
	private static LispVal reifyTrampoline(ClojureLowering ctx, List<LispVal> methods, LispVal lambda) {
		LispInteger index = new LispInteger(methods.size());
		methods.add(lambda);
		List<LispVal> plain = plainParams(lambda);
		if (plain != null && !plain.isEmpty()) {
			List<LispVal> params = new ArrayList<>();
			for (int i = 0; i < plain.size(); i++) {
				params.add(ctx.freshTemp());
			}
			LispVal target = ClojureLowerUtil.list(ClojureLowerUtil.sym("aref"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"), params.get(0)), index);
			List<LispVal> call = new ArrayList<>();
			call.add(ClojureLowerUtil.sym("funcall"));
			call.add(target);
			call.addAll(params);
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(params),
					ClojureLowerUtil.list(call));
		}
		LispSymbol args = ctx.freshTemp();
		return ClojureLowerUtil
			.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
					ClojureLowerUtil
						.list(ClojureLowerUtil.sym("apply"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("aref"),
										ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"),
												ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args)),
										index),
								args));
	}

	/**
	 * The parameters of a {@code (lambda (p...) ...)} form when each is a plain symbol
	 * (no lambda-list keyword), else null.
	 */
	private static @Nullable List<LispVal> plainParams(LispVal lambda) {
		List<LispVal> parts = ClojureLowerUtil.items(lambda);
		if (parts == null || parts.size() < 2 || !ClojureLowerUtil.isSymbolNamed(parts.get(0), "LAMBDA")) {
			return null;
		}
		List<LispVal> params = ClojureLowerUtil.items(parts.get(1));
		if (params == null) {
			return null;
		}
		for (LispVal param : params) {
			if (!(param instanceof LispSymbol symbol) || symbol.name().startsWith("&")) {
				return null;
			}
		}
		return params;
	}

	// macros: defmacro, lower-time expansion, syntax-quote, macroexpand, gensym

}
