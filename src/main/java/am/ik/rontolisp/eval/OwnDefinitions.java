package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

import am.ik.rontolisp.ClosRegistry.LambdaListShape;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.EvalReferences;
import am.ik.rontolisp.compiler.RuntimeNameProducers;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The definitions a program makes itself, for {@link LibraryDefunPruner}: which of them a
 * module can be without where no live form names them.
 *
 * <p>
 * Only one that does nothing where it stands can go. The form of a dead definition still
 * runs, and what it says as it does is the program's: a {@code defvar} whose value
 * signals or prints, a method specialized on an {@code (eql FORM)}, a {@code defmethod}
 * or {@code defgeneric} whose lambda list is not congruent with the generic function's,
 * which ends the program there. Those are no candidates, and neither is a definition of
 * the generic function they are about.
 *
 * <p>
 * And none goes where a live form can make a name out of data ({@link #arriveFrom}). A
 * library's definition only such a name reaches is the pruner's documented carve-out; a
 * program calls its own so ({@code (funcall (intern (string-upcase (read-line))))}).
 */
final class OwnDefinitions {

	private final BitSet indexes = new BitSet();

	private boolean arrived;

	private OwnDefinitions() {
	}

	/**
	 * Whether a form is a definition a program can make, whoever makes this one.
	 * @param form a top-level form
	 * @return whether it is one
	 */
	static boolean isDefinition(LispVal form) {
		return defines(form, name -> true);
	}

	/**
	 * The candidates among a program's top-level forms. None where a file of another
	 * language is among its own: its lowering writes names behind this pass.
	 * @param resolved the top-level forms, package-resolved
	 * @param own whether the form at an index is the program's own, not a system's
	 * @param bundled whether rontolisp's own Lisp defines a name
	 * @return the candidates
	 */
	static OwnDefinitions of(List<LispVal> resolved, IntPredicate own, Predicate<String> bundled) {
		OwnDefinitions definitions = new OwnDefinitions();
		if (SymbolCensus.of(resolved).holdsAny(OwnDefinitions::isOfLoweredLanguage)) {
			return definitions;
		}
		Load load = new Load(resolved);
		for (int i = 0; i < resolved.size(); i++) {
			if (load.runsInSilence(resolved.get(i)) && own.test(i)
					&& defines(resolved.get(i), name -> isOwn(name) && !bundled.test(name))) {
				definitions.indexes.set(i);
			}
		}
		for (int i = definitions.indexes.nextSetBit(0); i >= 0; i = definitions.indexes.nextSetBit(i + 1)) {
			if (load.isOfRefusedGeneric(resolved.get(i))) {
				definitions.indexes.clear(i);
			}
		}
		return definitions;
	}

	private static boolean isOfLoweredLanguage(String name) {
		return JavaLibrary.mayDefine(name) || ClojureLibrary.mayDefine(name) || SchemeLibrary.mayDefine(name)
				|| StarlarkLibrary.mayDefine(name);
	}

	/** Whether the form at an index is a candidate. */
	boolean holds(int index) {
		return this.indexes.get(index);
	}

	void forEach(IntConsumer action) {
		this.indexes.stream().forEach(action);
	}

	boolean anyIndex(IntPredicate matches) {
		return this.indexes.stream().anyMatch(matches);
	}

	/**
	 * Whether the forms gone live are the first to let any name arrive: one reads data,
	 * makes a symbol of a string this compile does not see, takes the host's data for a
	 * symbol, or holds a piece of a control string that calls a function by its name.
	 * @param newForms the forms gone live
	 * @param literals receives the names they make of a string they hold, each a
	 * reference to that name alone
	 * @param ahead whether the library definitions they call are still to be spliced
	 * @return whether every candidate stays
	 */
	boolean arriveFrom(List<LispVal> newForms, Set<String> literals, boolean ahead) {
		if (this.arrived || this.indexes.isEmpty()) {
			return false;
		}
		SymbolCensus census = SymbolCensus.apart(newForms);
		this.arrived = RuntimeNameProducers.anyNameResolvable(newForms)
				|| RuntimeNameProducers.anySymbolBuilderOfUnseenName(newForms, literals)
				|| FormatRenderer.mayCallByName(newForms) || census.holds(BoundaryType.S_EXPR.designator())
				|| ahead && (EvalReferences.readsNames(census)
						|| census.holdsMember(LispNames.PACKAGE_SHADOWING_SYMBOLS));
		return this.arrived;
	}

	/**
	 * The {@code :writer}s of a class: a call of one needs the class to compile as a call
	 * of an accessor does ({@link LispMacroExpander#classDefinedNames}).
	 * @param form a class definition
	 * @return their names, those of a {@code (setf NAME)} one the place's
	 */
	static List<String> writerNames(LispVal form) {
		List<String> names = new ArrayList<>();
		forEachSlotOption(form, (key, value) -> {
			if (":WRITER".equals(key)) {
				LispSymbol place = LambdaLists.setfFunctionPlaceName(value);
				if (place != null || value instanceof LispSymbol) {
					names.addAll(PackageRegistry.spellings(place != null ? place.name() : ((LispSymbol) value).name()));
				}
			}
		});
		return names;
	}

	/** Whether a form is a definition of a name of the program's. */
	private static boolean defines(LispVal form, Predicate<String> own) {
		String name = BundledDefinitions.definitionName(form);
		if (name != null) {
			return own.test(name);
		}
		return switch (operator(form)) {
			case LispNames.DEFCLASS, LispNames.DEFINE_CONDITION -> {
				List<String> names = LispMacroExpander.classDefinedNames(form);
				yield names != null && own.test(names.get(0));
			}
			case LispNames.DEFSTRUCT -> {
				LispMacroExpander.StructDefinedNames struct = LispMacroExpander.defstructDefinedNames(form);
				yield struct != null && own.test(struct.structName());
			}
			case LispNames.DEFGENERIC -> {
				String generic = LispMacroExpander.prunableGenericName(form);
				yield generic != null && own.test(generic);
			}
			case LispNames.DEFMETHOD -> {
				String generic = LispMacroExpander.prunableGenericName(form);
				yield generic != null && (own.test(generic)
						|| LispMacroExpander.defmethodSpecializerNames(form).stream().anyMatch(own));
			}
			default -> false;
		};
	}

	/** Whether a name is none of {@code cl}'s, the implementation's or a keyword. */
	private static boolean isOwn(String name) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		return qualified != null ? !PackageRegistry.isBuiltinPackageName(qualified.pkg())
				: !name.startsWith(":") && !PackageRegistry.isClSymbol(name) && !ImplementationNames.contains(name);
	}

	/** The name of the operator of a proper list, without its package; else empty. */
	private static String operator(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol op && cons.isProperList()
				? op.memberName() : "";
	}

	/** What a slot option is told: its key and its value. */
	private interface SlotOption {

		void take(String key, LispVal value);

	}

	private static void forEachSlotOption(LispVal definition, SlotOption each) {
		forEachSlot(definition, slot -> {
			for (int i = 1; i + 1 < slot.size(); i += 2) {
				if (slot.get(i) instanceof LispSymbol key) {
					each.take(key.name(), slot.get(i + 1));
				}
			}
		});
	}

	private static void forEachSlot(LispVal definition, java.util.function.Consumer<List<LispVal>> each) {
		if (definition instanceof LispCons cons && cons.isProperList()) {
			List<LispVal> parts = cons.toList();
			if (parts.size() > 3 && parts.get(3) instanceof LispCons slots && slots.isProperList()) {
				for (LispVal slot : slots.toList()) {
					if (slot instanceof LispCons spec && spec.isProperList()) {
						each.accept(spec.toList());
					}
				}
			}
		}
	}

	/**
	 * The load of the program, a top-level form after another, as far as it says whether
	 * a definition runs in silence: what is bound by then, and the shapes the generic
	 * functions have.
	 */
	private static final class Load {

		private final Set<String> bound = new HashSet<>(PackageRegistry.standardVariableNames());

		/** The functions a {@code defun} of the program defines, wherever it stands. */
		private final Set<String> functions = new HashSet<>();

		private final Map<String, Generic> generics = new HashMap<>();

		/**
		 * The generic functions a definition of which is refused, or hands them to the
		 * metaobject protocol.
		 */
		private final Set<String> refused = new HashSet<>();

		/** A generic function: its shape, and those of its methods. */
		private static final class Generic {

			@Nullable LambdaListShape shape;

			boolean declared;

			final List<LambdaListShape> methods = new ArrayList<>();

		}

		Load(List<LispVal> program) {
			for (LispVal form : program) {
				String name = LispNames.DEFUN.equals(operator(form)) ? BundledDefinitions.definitionName(form) : null;
				if (name != null) {
					this.functions.add(name);
				}
			}
		}

		/**
		 * Runs the next form; answers whether nothing but its definitions is seen of it.
		 */
		boolean runsInSilence(LispVal form) {
			switch (operator(form)) {
				case LispNames.DEFVAR, LispNames.DEFPARAMETER, LispNames.DEFCONSTANT -> {
					List<LispVal> parts = ((LispCons) form).toList();
					if (parts.size() < 3) {
						return true;
					}
					boolean silent = isSilent(parts.get(2));
					if (parts.get(1) instanceof LispSymbol variable) {
						this.bound.add(variable.name());
					}
					return silent;
				}
				case LispNames.DEFCLASS, LispNames.DEFINE_CONDITION -> {
					return definesSlots(form);
				}
				case LispNames.DEFGENERIC -> {
					return declares((LispCons) form);
				}
				case LispNames.DEFMETHOD -> {
					List<LispVal> parts = ((LispCons) form).toList();
					return parts.size() < 3 || defines(genericKey(parts.get(1)), parts.subList(2, parts.size()));
				}
				default -> {
					return true;
				}
			}
		}

		/**
		 * Whether a definition is of a generic function a definition of which is refused.
		 */
		boolean isOfRefusedGeneric(LispVal form) {
			switch (operator(form)) {
				case LispNames.DEFGENERIC, LispNames.DEFMETHOD -> {
					List<LispVal> parts = ((LispCons) form).toList();
					return parts.size() > 1 && this.refused.contains(genericKey(parts.get(1)));
				}
				case LispNames.DEFCLASS, LispNames.DEFINE_CONDITION -> {
					boolean[] of = { false };
					forEachSlotOption(form, (key, value) -> {
						switch (key) {
							case ":READER", ":WRITER" -> of[0] |= this.refused.contains(genericKey(value));
							case ":ACCESSOR" -> of[0] |= this.refused.contains(genericKey(value))
									|| this.refused.contains(setfKey(value));
							default -> {
							}
						}
					});
					return of[0];
				}
				default -> {
					return false;
				}
			}
		}

		/**
		 * A class: its slots' accessors are methods, and the value of a slot its
		 * instances share is computed as it is defined.
		 */
		private boolean definesSlots(LispVal form) {
			boolean[] silent = { true };
			forEachSlot(form, slot -> {
				LispVal initform = LispNil.INSTANCE;
				boolean shared = false;
				for (int i = 1; i + 1 < slot.size(); i += 2) {
					if (!(slot.get(i) instanceof LispSymbol key)) {
						continue;
					}
					LispVal value = slot.get(i + 1);
					switch (key.name()) {
						case ":READER" -> method(genericKey(value), taking(1));
						case ":WRITER" -> method(genericKey(value), taking(2));
						case ":ACCESSOR" -> {
							method(genericKey(value), taking(1));
							method(setfKey(value), taking(2));
						}
						case ":ALLOCATION" -> shared = true;
						case ":INITFORM" -> initform = value;
						default -> {
						}
					}
				}
				silent[0] &= !shared || isSilent(initform);
			});
			return silent[0];
		}

		private boolean declares(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() < 3) {
				return true;
			}
			String name = genericKey(parts.get(1));
			Generic generic = this.generics.computeIfAbsent(name, key -> new Generic());
			LambdaListShape shape = LambdaListShape.of(parts.get(2));
			if (generic.methods.stream().anyMatch(method -> method.incongruenceWith(shape, false) != null)) {
				this.refused.add(name);
			}
			generic.shape = shape;
			generic.declared = true;
			boolean silent = true;
			for (LispVal option : parts.subList(3, parts.size())) {
				if (!(option instanceof LispCons cons) || !(cons.car() instanceof LispSymbol key)) {
					continue;
				}
				switch (key.name()) {
					case ":METHOD" ->
						silent &= !cons.isProperList() || defines(name, cons.toList().subList(1, cons.toList().size()));
					case ":GENERIC-FUNCTION-CLASS", ":METHOD-CLASS" -> this.refused.add(name);
					default -> {
					}
				}
			}
			return silent;
		}

		/**
		 * A method, from its qualifiers on; answers whether its specializers are silent.
		 */
		private boolean defines(String generic, List<LispVal> definition) {
			for (LispVal part : definition) {
				if (part instanceof LispNil || part instanceof LispCons) {
					method(generic, LambdaListShape.of(part));
					return specializesInSilence(part);
				}
			}
			return true;
		}

		private void method(String name, LambdaListShape shape) {
			Generic generic = this.generics.computeIfAbsent(name, key -> new Generic());
			LambdaListShape expected = generic.shape != null ? generic.shape
					: ClosRegistry.standardGenericShape(LispSymbol.memberName(name));
			if (expected != null && shape.incongruenceWith(expected, generic.declared) != null) {
				this.refused.add(name);
			}
			if (generic.shape == null) {
				generic.shape = expected != null ? expected : shape;
			}
			generic.methods.add(shape);
		}

		/** Whether no {@code (eql FORM)} specializer has more than a value to it. */
		private boolean specializesInSilence(LispVal lambdaList) {
			for (LispVal cell = lambdaList; cell instanceof LispCons parameters; cell = parameters.cdr()) {
				if (parameters.car() instanceof LispSymbol name && name.isLambdaListKeyword()) {
					break;
				}
				if (parameters.car() instanceof LispCons parameter && parameter.cdr() instanceof LispCons specializer
						&& specializer.car() instanceof LispCons eql
						&& (!(eql.cdr() instanceof LispCons object) || !isSilent(object.car()))) {
					return false;
				}
			}
			return true;
		}

		private static LambdaListShape taking(int required) {
			return new LambdaListShape(required, 0, false, false, List.of(), false);
		}

		private static String genericKey(LispVal name) {
			LispSymbol place = LambdaLists.setfFunctionPlaceName(name);
			return place != null ? setfKey(place)
					: name instanceof LispSymbol symbol ? ClosRegistry.normalize(symbol.name()) : name.print();
		}

		private static String setfKey(LispVal place) {
			return "SETF "
					+ (place instanceof LispSymbol symbol ? ClosRegistry.normalize(symbol.name()) : place.print());
		}

		/**
		 * Whether a form does nothing but make a value, whatever its variables hold. The
		 * judgement denies by default.
		 */
		private boolean isSilent(LispVal form) {
			if (form instanceof LispSymbol symbol) {
				return symbol.isKeyword() || this.bound.contains(symbol.name());
			}
			if (!(form instanceof LispCons call)) {
				return true;
			}
			if (!(call.car() instanceof LispSymbol op) || !call.isProperList()) {
				return false;
			}
			List<LispVal> arguments = call.toList().subList(1, call.toList().size());
			return switch (op.name()) {
				case LispNames.QUOTE, LispNames.LAMBDA -> true;
				case LispNames.FUNCTION -> arguments.size() == 1 && (LispNames.LAMBDA.equals(operator(arguments.get(0)))
						|| arguments.get(0) instanceof LispSymbol name && this.functions.contains(name.name()));
				case LispNames.LIST, LispNames.VECTOR -> arguments.stream().allMatch(this::isSilent);
				case LispNames.CONS -> arguments.size() == 2 && arguments.stream().allMatch(this::isSilent);
				case LispNames.MAKE_HASH_TABLE -> arguments.isEmpty() || arguments.size() == 2
						&& arguments.get(0) instanceof LispSymbol key && ":TEST".equals(key.name())
						&& arguments.get(1) instanceof LispCons test && test.cdr() instanceof LispCons name
						&& name.car() instanceof LispSymbol predicate && HASH_TESTS.contains(predicate.name());
				default -> isInteger(form);
			};
		}

		private static final Set<String> HASH_TESTS = Set.of(LispNames.EQ_GENERAL, LispNames.EQL, LispNames.EQUAL,
				LispNames.EQUALP);

		private static final Set<String> INTEGER_OPERATORS = Set.of("+", "-", "*", "1+", "1-");

		/** Whether a form is an integer, or a sum or a product of such. */
		private static boolean isInteger(LispVal form) {
			if (!(form instanceof LispCons call)) {
				return form instanceof LispInteger;
			}
			return call.car() instanceof LispSymbol op && INTEGER_OPERATORS.contains(op.name()) && call.isProperList()
					&& call.cdr() instanceof LispCons arguments
					&& (arguments.cdr() instanceof LispNil || op.name().length() == 1)
					&& arguments.toList().stream().allMatch(Load::isInteger);
		}

	}

}
