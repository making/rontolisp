package am.ik.rontolisp.eval;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.StoredPlaces;
import org.jspecify.annotations.Nullable;

/**
 * The places a {@code defsetf} or a {@code define-setf-expander} of the program stores
 * into: a call of its accessor, and the {@code getf}, {@code ldb}, {@code mask-field},
 * {@code the} and {@code values} places whose store goes back through one. The built-in
 * expansions of the operators that write a place know the built-in places only, so a form
 * writing one of these is expanded here, from the setf expansions of its places (CLHS
 * 5.1.1.2): for the interpreter as it runs the form, and for the compile paths in the
 * walk of {@link UserMacroExpander}.
 */
final class UserPlaces {

	/** What the names in a place mean where it stands. */
	interface Scope {

		/** Whether the name is a local function's. */
		boolean isLocalFunction(String name);

		/** Whether the name is a local macro's, which comes before a setf expander. */
		boolean isLocalMacro(String name);

		/** Whether a call of the name is a macro call. */
		boolean isMacro(String name);

		/** The expansion of a macro call by one step. */
		LispVal expandMacro(LispCons call);

		/** The expansion of a symbol macro, or null where the name is a variable. */
		@Nullable LispVal symbolMacro(String name);

		/** What an expander's {@code &environment} parameter is bound to. */
		LispVal environment();

	}

	/**
	 * A place's setf expansion.
	 *
	 * @param temps the temporaries the subforms are bound to, in order
	 * @param values the subforms
	 * @param stores the store variables, at least one
	 * @param store the form that stores what they hold
	 * @param access the form that reads the place
	 */
	record SetfExpansion(List<LispVal> temps, List<LispVal> values, List<LispVal> stores, LispVal store,
			LispVal access) {
	}

	private final LispEvaluator evaluator;

	private final Scope scope;

	/** The symbol macros whose expansion is being read: one is no place of its own. */
	private final Set<String> expandingSymbols = new HashSet<>();

	/**
	 * @param evaluator the evaluator holding the setf expanders
	 * @param scope what the names in the places mean
	 */
	UserPlaces(LispEvaluator evaluator, Scope scope) {
		this.evaluator = evaluator;
		this.scope = scope;
	}

	/**
	 * Whether a store into the place goes through a setf expander of the program.
	 * @param place the place
	 * @return whether it does
	 */
	boolean isUserPlace(LispVal place) {
		if (place instanceof LispSymbol variable) {
			LispVal expansion = symbolMacro(variable);
			return expansion != null && expanding(variable, () -> isUserPlace(expansion));
		}
		if (!(place instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			return false;
		}
		if (isExpanderPlace(head)) {
			return true;
		}
		if (this.scope.isMacro(head.name())) {
			return isUserPlace(this.scope.expandMacro(cons));
		}
		return LispMacroExpander.subplaces(cons).stream().anyMatch(this::isUserPlace);
	}

	/**
	 * Whether a place has the setf expansion of a call: temporaries for the arguments and
	 * a {@code setf} of the call over them ({@code LispPreludeLibrary}'s
	 * {@code get-setf-expansion}). A user place has its expander's, one that stores into
	 * a place inside it has that place's, and a character of a string has
	 * {@link #ofBuiltinPlace}'s: a literal is changed in a copy, which has to reach the
	 * variable. A symbol macro has the one of the place it stands for.
	 * @param place the place
	 * @return whether it has
	 */
	boolean expandsAsCall(LispVal place) {
		if (place instanceof LispSymbol variable) {
			return symbolMacro(variable) == null;
		}
		return !isUserPlace(place) && !(place instanceof LispCons cons && (!LispMacroExpander.subplaces(cons).isEmpty()
				|| cons.car() instanceof LispSymbol head && LispMacroExpander.isCharacterPlace(head.name())));
	}

	/**
	 * The expansion of a form that writes places when one of them is a user place: a
	 * {@code setf} of one pair, {@code psetf}, {@code rotatef}, {@code shiftf},
	 * {@code incf}, {@code decf}, {@code push}, {@code pushnew}, {@code pop},
	 * {@code remf} or the {@code %modify} of a {@code define-modify-macro} macro, one of
	 * {@code uiop}'s included; and of a {@code ccase} or {@code ctypecase} over one that
	 * no call of its accessor reads.
	 * @param form the form
	 * @return the expansion, or null for any other form and for one of other places
	 */
	@Nullable LispVal expansion(LispCons form) {
		if (!this.evaluator.definesSetfExpander() || !form.isProperList() || !(form.car() instanceof LispSymbol head)) {
			return null;
		}
		if (LispMacroExpander.uiopModification(form) instanceof LispCons modification) {
			return expansion(modification);
		}
		String operator = head.unqualifiedName();
		List<LispVal> parts = form.toList();
		if (LispNames.CCASE.equals(operator) || LispNames.CTYPECASE.equals(operator)) {
			return parts.size() > 1 && isReadByExpansion(parts.get(1)) ? dispatchOn(of(parts.get(1)), parts) : null;
		}
		List<LispVal> written = writtenPlaces(operator, parts);
		if (written.stream().noneMatch(this::isUserPlace)) {
			return null;
		}
		List<SetfExpansion> places = written.stream().map(this::of).toList();
		return switch (operator) {
			case LispNames.SETF -> setf(places.get(0), parts.get(2));
			case LispNames.PSETF -> psetf(places, parts);
			case LispNames.ROTATEF -> rotatef(places);
			case LispNames.SHIFTF -> shiftf(places, parts.get(parts.size() - 1));
			case LispNames.REMF -> remf(places.get(0), parts.get(2));
			default -> modify(operator, places.get(0), parts);
		};
	}

	/**
	 * Whether the setf expansion of a place reads it by something other than a call of
	 * its accessor, which may be no function at all.
	 */
	private boolean isReadByExpansion(LispVal place) {
		if (place instanceof LispSymbol variable) {
			LispVal expansion = symbolMacro(variable);
			return expansion != null && expanding(variable, () -> isReadByExpansion(expansion));
		}
		if (!(place instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			return false;
		}
		if (isExpanderPlace(head)) {
			return this.evaluator.hasSetfExpanderForm(head.name())
					&& !(of(cons).access() instanceof LispCons access && head.equals(access.car()));
		}
		if (this.scope.isMacro(head.name())) {
			return isReadByExpansion(this.scope.expandMacro(cons));
		}
		return LispMacroExpander.subplaces(cons).stream().anyMatch(this::isReadByExpansion);
	}

	/**
	 * A {@code ccase} or {@code ctypecase} whose key is the access form of a place: the
	 * subforms once around it, the store its restart makes beside the key
	 * ({@link StoredPlaces}).
	 */
	private LispVal dispatchOn(SetfExpansion place, List<LispVal> parts) {
		Bindings subforms = new Bindings();
		subforms.bindSubforms(place);
		LispSymbol value = this.evaluator.freshSetfTemp("value");
		Bindings stores = new Bindings();
		stores.bindStores(place, value);
		List<LispVal> dispatch = new ArrayList<>(parts);
		dispatch.set(1, StoredPlaces.carrying(place.access(), value, stores.around(List.of(place.store()))));
		return subforms.around(List.of(list(dispatch)));
	}

	/**
	 * The places a form writes as the operators that take a variable and those that take
	 * a place do, every pair of a {@code setf} included.
	 * @param form the form
	 * @return the places, none for a form of another operator or shape
	 */
	static List<LispVal> writtenPlaces(LispCons form) {
		if (!form.isProperList() || !(form.car() instanceof LispSymbol head)) {
			return List.of();
		}
		if (LispMacroExpander.uiopModification(form) instanceof LispCons modification) {
			return writtenPlaces(modification);
		}
		String operator = head.unqualifiedName();
		List<LispVal> parts = form.toList();
		return switch (operator) {
			case LispNames.SETF, LispNames.PSETQ -> writtenPlaces(LispNames.PSETF, parts);
			case LispNames.MULTIPLE_VALUE_SETQ ->
				parts.size() == 3 && parts.get(1) instanceof LispCons variables && variables.isProperList()
						? variables.toList() : List.of();
			default -> writtenPlaces(operator, parts);
		};
	}

	/**
	 * The places the expansion of a form is made of, none for a form of another operator
	 * or shape.
	 */
	private static List<LispVal> writtenPlaces(String operator, List<LispVal> parts) {
		int size = parts.size();
		return switch (operator) {
			case LispNames.SETF -> size == 3 ? List.of(parts.get(1)) : List.of();
			case LispNames.PSETF -> {
				List<LispVal> places = new ArrayList<>();
				for (int i = 1; size % 2 == 1 && i < size; i += 2) {
					places.add(parts.get(i));
				}
				yield places;
			}
			case LispNames.ROTATEF -> parts.subList(1, size);
			case LispNames.SHIFTF -> size < 3 ? List.of() : parts.subList(1, size - 1);
			case LispNames.PUSH, LispNames.PUSHNEW -> size < 3 ? List.of() : List.of(parts.get(2));
			case LispNames.REMF -> size == 3 ? List.of(parts.get(1)) : List.of();
			case LispNames.INCF, LispNames.DECF, LispNames.POP, LispNames.MODIFY_INTERNAL ->
				size < 2 ? List.of() : List.of(parts.get(1));
			default -> List.of();
		};
	}

	private static LispVal setf(SetfExpansion place, LispVal value) {
		Bindings bindings = new Bindings();
		bindings.bindSubforms(place);
		bindings.bindStores(place, value);
		return bindings.around(List.of(place.store()));
	}

	// Each place's subforms and value in turn, then the stores.
	private static LispVal psetf(List<SetfExpansion> places, List<LispVal> parts) {
		Bindings bindings = new Bindings();
		for (int i = 0; i < places.size(); i++) {
			bindings.bindSubforms(places.get(i));
			bindings.bindStores(places.get(i), parts.get(2 * i + 2));
		}
		return bindings.around(storesThenNil(places));
	}

	// The subforms of every place, the read of the place after each into its store
	// variables, then the stores.
	private static LispVal rotatef(List<SetfExpansion> places) {
		Bindings bindings = new Bindings();
		places.forEach(bindings::bindSubforms);
		for (int i = 0; i < places.size(); i++) {
			bindings.bindStores(places.get(i), places.get((i + 1) % places.size()).access());
		}
		return bindings.around(storesThenNil(places));
	}

	// As rotatef, but the first read is the answer, all the values of a place of several.
	private static LispVal shiftf(List<SetfExpansion> places, LispVal newValue) {
		Bindings subforms = new Bindings();
		places.forEach(subforms::bindSubforms);
		Bindings read = new Bindings();
		for (int i = 0; i < places.size(); i++) {
			read.bindStores(places.get(i), i + 1 < places.size() ? places.get(i + 1).access() : newValue);
		}
		SetfExpansion first = places.get(0);
		return subforms
			.around(List.of(call(first.stores().size() == 1 ? LispNames.PROG1 : LispNames.MULTIPLE_VALUE_PROG1,
					first.access(), read.around(places.stream().map(SetfExpansion::store).toList()))));
	}

	private static List<LispVal> storesThenNil(List<SetfExpansion> places) {
		List<LispVal> forms = new ArrayList<>(places.stream().map(SetfExpansion::store).toList());
		forms.add(LispNil.INSTANCE);
		return forms;
	}

	private LispVal remf(SetfExpansion place, LispVal indicator) {
		Bindings bindings = new Bindings();
		bindings.bindSubforms(place);
		LispVal key = indicator;
		if (!isConstant(indicator)) {
			key = this.evaluator.freshSetfTemp("indicator");
			bindings.bind(key, indicator);
		}
		bindings.bindNewValue(place, place.access());
		return bindings
			.around(List.of(call(LispNames.PROG1, call(LispNames.REMF, place.stores().get(0), key), place.store())));
	}

	/**
	 * A read-modify-write (CLHS 5.1.3): the pushed item first, the temporaries bound to
	 * the place's subforms in order, the store variable to the new value made from the
	 * access form, then the store form.
	 */
	private LispVal modify(String operator, SetfExpansion place, List<LispVal> parts) {
		Bindings bindings = new Bindings();
		LispVal item = null;
		if (LispNames.PUSH.equals(operator) || LispNames.PUSHNEW.equals(operator)) {
			item = this.evaluator.freshSetfTemp("item");
			bindings.bind(item, parts.get(1));
		}
		bindings.bindSubforms(place);
		LispVal answer = place.store();
		LispVal newValue = switch (operator) {
			case LispNames.INCF, LispNames.DECF ->
				LispMacroExpander.steppedValue(LispNames.INCF.equals(operator) ? LispNames.ADD : LispNames.SUB,
						place.access(), parts.size() > 2 ? parts.get(2) : new LispInteger(1));
			case LispNames.PUSH -> call(LispNames.CONS, java.util.Objects.requireNonNull(item), place.access());
			case LispNames.PUSHNEW -> {
				List<LispVal> adjoin = new ArrayList<>(List.of(new LispSymbol(LispNames.ADJOIN),
						java.util.Objects.requireNonNull(item), place.access()));
				adjoin.addAll(parts.subList(3, parts.size()));
				yield list(adjoin);
			}
			case LispNames.POP -> {
				LispSymbol old = this.evaluator.freshSetfTemp("old");
				bindings.bind(old, place.access());
				answer = call(LispNames.PROG1, call(LispNames.CAR, old), place.store());
				yield call(LispNames.CDR, old);
			}
			default -> {
				List<LispVal> arguments = new ArrayList<>();
				for (LispVal argument : parts.subList(3, parts.size())) {
					LispSymbol temp = this.evaluator.freshSetfTemp("argument");
					bindings.bind(temp, argument);
					arguments.add(temp);
				}
				yield LispMacroExpander.modifiedValue(parts, place.access(), arguments);
			}
		};
		bindings.bindNewValue(place, newValue);
		return bindings.around(List.of(answer));
	}

	/**
	 * The setf expansion of a place.
	 * @param place the place
	 * @return the expansion
	 */
	SetfExpansion of(LispVal place) {
		if (place instanceof LispSymbol variable && symbolMacro(variable) instanceof LispVal expansion) {
			return expanding(variable, () -> of(expansion));
		}
		if (!(place instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			LispSymbol store = this.evaluator.freshSetfTemp("new");
			return new SetfExpansion(List.of(), List.of(), List.of(store), call(LispNames.SETQ, place, store), place);
		}
		if (isExpanderPlace(head)) {
			return this.scope.isLocalFunction(head.name()) ? ofFunctionCall(head, cons.toList())
					: this.evaluator.expanderExpansion(cons, this.scope.environment());
		}
		if (this.scope.isMacro(head.name())) {
			return of(this.scope.expandMacro(cons));
		}
		List<LispVal> parts = cons.toList();
		int size = parts.size();
		switch (head.name()) {
			case LispNames.VALUES:
				return ofValues(parts.stream().skip(1).map(this::of).toList());
			case LispNames.THE:
				if (size == 3) {
					SetfExpansion inner = of(parts.get(2));
					return new SetfExpansion(inner.temps(), inner.values(), inner.stores(), inner.store(),
							call(LispNames.THE, parts.get(1), inner.access()));
				}
				break;
			case LispNames.GETF:
				if (size == 3 || size == 4) {
					return ofGetf(parts);
				}
				break;
			case LispNames.LDB, LispNames.MASK_FIELD:
				if (size == 3) {
					return ofByteField(head, parts);
				}
				break;
			default:
				break;
		}
		return ofBuiltinPlace(head, parts);
	}

	// Each place takes the first store variable of its own, and answers one value.
	private SetfExpansion ofValues(List<SetfExpansion> places) {
		List<LispVal> temps = new ArrayList<>();
		List<LispVal> values = new ArrayList<>();
		List<LispVal> stores = new ArrayList<>();
		Bindings unused = new Bindings();
		for (SetfExpansion place : places) {
			temps.addAll(place.temps());
			values.addAll(place.values());
			stores.add(place.stores().get(0));
			place.stores().stream().skip(1).forEach(store -> unused.bind(store, LispNil.INSTANCE));
		}
		if (stores.isEmpty()) {
			stores.add(this.evaluator.freshSetfTemp("new"));
		}
		return new SetfExpansion(temps, values, stores,
				unused.around(List
					.of(call(LispNames.VALUES, places.stream().map(SetfExpansion::store).toArray(LispVal[]::new)))),
				call(LispNames.VALUES, places.stream().map(SetfExpansion::access).toArray(LispVal[]::new)));
	}

	// The list is read into its place's own store variable, changed there and stored.
	private SetfExpansion ofGetf(List<LispVal> parts) {
		SetfExpansion plist = of(parts.get(1));
		Subforms subforms = new Subforms(plist);
		List<LispVal> keys = parts.subList(2, parts.size()).stream().map(subforms::read).toList();
		LispSymbol store = this.evaluator.freshSetfTemp("new");
		Bindings bindings = new Bindings();
		bindings.bindNewValue(plist, plist.access());
		LispVal changed = call(LispNames.SETF, call(LispNames.GETF, plist.stores().get(0), keys.get(0)), store);
		List<LispVal> access = new ArrayList<>(List.of(parts.get(0), plist.access()));
		access.addAll(keys);
		return subforms.expansion(store, bindings.around(List.of(changed, plist.store(), store)), list(access));
	}

	private SetfExpansion ofByteField(LispSymbol operator, List<LispVal> parts) {
		Subforms subforms = new Subforms(null);
		LispVal specifier = parts.get(1);
		// A byte specifier stays written out: the backends compile a literal one.
		if (specifier instanceof LispCons spec && spec.car() instanceof LispSymbol head
				&& LispNames.BYTE.equals(head.name()) && spec.properLength() == 3) {
			List<LispVal> byteParts = spec.toList();
			specifier = call(LispNames.BYTE, subforms.read(byteParts.get(1)), subforms.read(byteParts.get(2)));
		}
		else {
			specifier = subforms.read(specifier);
		}
		SetfExpansion integer = of(parts.get(2));
		subforms.addAll(integer);
		LispSymbol store = this.evaluator.freshSetfTemp("new");
		Bindings bindings = new Bindings();
		bindings.bindNewValue(integer,
				call(LispNames.LDB.equals(operator.name()) ? LispNames.DPB : LispNames.DEPOSIT_FIELD, store, specifier,
						integer.access()));
		return subforms.expansion(store, bindings.around(List.of(integer.store(), store)),
				call(operator.name(), specifier, integer.access()));
	}

	/**
	 * A place of a built-in accessor, a slot's or a function's: the store is a
	 * {@code setf} of its call over the temporaries, which the ordinary expansion takes.
	 */
	private SetfExpansion ofBuiltinPlace(LispSymbol head, List<LispVal> parts) {
		Subforms subforms = new Subforms(null);
		List<LispVal> read = new ArrayList<>(List.of(head));
		List<LispVal> written = new ArrayList<>(List.of(head));
		for (int i = 1; i < parts.size(); i++) {
			LispVal argument = parts.get(i);
			LispSymbol variable = i == 1 && LispMacroExpander.isStringPlace(head.name()) ? variable(argument) : null;
			// A store into a string literal goes to a copy the variable is given: the
			// temporary holds that one, whatever the variable is assigned behind it.
			LispVal subform = variable != null ? subforms.bound(LispMacroExpander.ownString(variable))
					: subforms.read(argument);
			read.add(subform);
			// A temporary is no variable to give it to: the store signals.
			written.add(i == 1 && variable == null && LispMacroExpander.isCharacterPlace(head.name())
					? call(LispNames.PROGN, subform) : subform);
		}
		LispSymbol store = this.evaluator.freshSetfTemp("new");
		return subforms.expansion(store, call(LispNames.SETF, list(written), store), list(read));
	}

	/** The variable a form names, by a symbol macro too, or null for any other form. */
	private @Nullable LispSymbol variable(LispVal form) {
		if (!(form instanceof LispSymbol symbol) || isConstant(symbol)) {
			return null;
		}
		LispVal expansion = symbolMacro(symbol);
		return expansion == null ? symbol : expanding(symbol, () -> variable(expansion));
	}

	/**
	 * The place a local function hides an expander of: a function call place, stored by
	 * {@code #'(setf name)} (CLHS 5.1.2.9, {@code flet}).
	 */
	private SetfExpansion ofFunctionCall(LispSymbol head, List<LispVal> parts) {
		Subforms subforms = new Subforms(null);
		List<LispVal> access = new ArrayList<>(List.of(head));
		LispSymbol store = this.evaluator.freshSetfTemp("new");
		List<LispVal> writer = new ArrayList<>(List.of(new LispSymbol(LispNames.FUNCALL),
				call(LispNames.FUNCTION, call(LispNames.SETF, head)), store));
		for (LispVal argument : parts.subList(1, parts.size())) {
			LispVal read = subforms.read(argument);
			access.add(read);
			writer.add(read);
		}
		return subforms.expansion(store, list(writer), list(access));
	}

	private boolean isExpanderPlace(LispSymbol head) {
		return this.evaluator.hasSetfExpander(head.name()) && !this.scope.isLocalMacro(head.name());
	}

	private @Nullable LispVal symbolMacro(LispSymbol variable) {
		return this.expandingSymbols.contains(variable.name()) ? null : this.scope.symbolMacro(variable.name());
	}

	private <T extends @Nullable Object> T expanding(LispSymbol symbolMacro, java.util.function.Supplier<T> read) {
		this.expandingSymbols.add(symbolMacro.name());
		try {
			return read.get();
		}
		finally {
			this.expandingSymbols.remove(symbolMacro.name());
		}
	}

	private static boolean isConstant(LispVal form) {
		return LispMacroExpander.isOrderFreeConstant(form) || form instanceof LispCons cons
				&& cons.car() instanceof LispSymbol head && LispNames.FUNCTION.equals(head.name());
	}

	private static LispVal call(String operator, LispVal... arguments) {
		List<LispVal> elements = new ArrayList<>();
		elements.add(new LispSymbol(operator));
		elements.addAll(List.of(arguments));
		return list(elements);
	}

	private static LispVal list(List<LispVal> elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return result;
	}

	/** The subforms of a place under construction. */
	private final class Subforms {

		private final List<LispVal> temps = new ArrayList<>();

		private final List<LispVal> values = new ArrayList<>();

		Subforms(@Nullable SetfExpansion first) {
			if (first != null) {
				addAll(first);
			}
		}

		void addAll(SetfExpansion place) {
			this.temps.addAll(place.temps());
			this.values.addAll(place.values());
		}

		/** What reads a subform: itself when it is a constant, else a temporary. */
		LispVal read(LispVal subform) {
			return isConstant(subform) ? subform : bound(subform);
		}

		LispSymbol bound(LispVal subform) {
			LispSymbol temp = UserPlaces.this.evaluator.freshSetfTemp("arg");
			this.temps.add(temp);
			this.values.add(subform);
			return temp;
		}

		SetfExpansion expansion(LispSymbol storeVariable, LispVal store, LispVal access) {
			return new SetfExpansion(this.temps, this.values, List.of(storeVariable), store, access);
		}

	}

	/**
	 * Variables bound one after another around a body: a {@code let*}, inside the
	 * {@code multiple-value-bind} of each place that takes several values.
	 */
	private static final class Bindings {

		private final Deque<UnaryOperator<LispVal>> outer = new ArrayDeque<>();

		private List<LispVal> bindings = new ArrayList<>();

		void bind(LispVal variable, LispVal value) {
			this.bindings.add(list(List.of(variable, value)));
		}

		void bindSubforms(SetfExpansion place) {
			for (int i = 0; i < place.temps().size(); i++) {
				bind(place.temps().get(i), i < place.values().size() ? place.values().get(i) : LispNil.INSTANCE);
			}
		}

		/** Binds the store variables of a place to the values of a form. */
		void bindStores(SetfExpansion place, LispVal values) {
			if (place.stores().size() == 1) {
				bind(place.stores().get(0), values);
				return;
			}
			List<LispVal> before = this.bindings;
			this.bindings = new ArrayList<>();
			this.outer.push(body -> letStar(before,
					List.of(call(LispNames.MULTIPLE_VALUE_BIND, list(place.stores()), values, body))));
		}

		/**
		 * Binds the first store variable of a place to a new value and any other to nil,
		 * as SBCL's {@code incf} does.
		 */
		void bindNewValue(SetfExpansion place, LispVal value) {
			for (int i = 0; i < place.stores().size(); i++) {
				bind(place.stores().get(i), i == 0 ? value : LispNil.INSTANCE);
			}
		}

		LispVal around(List<LispVal> body) {
			LispVal form = letStar(this.bindings, body);
			for (UnaryOperator<LispVal> binder : this.outer) {
				form = binder.apply(form);
			}
			return form;
		}

		private static LispVal letStar(List<LispVal> bindings, List<LispVal> body) {
			if (bindings.isEmpty()) {
				return body.size() == 1 ? body.get(0) : call(LispNames.PROGN, body.toArray(LispVal[]::new));
			}
			List<LispVal> form = new ArrayList<>(List.of(new LispSymbol(LispNames.LET_STAR), list(bindings)));
			form.addAll(body);
			return list(form);
		}

	}

}
