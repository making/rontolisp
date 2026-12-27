package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;

/**
 * The place operands of {@code check-type}, {@code assert}, {@code ccase} and
 * {@code ctypecase} that say what the {@code store-value} restart of the operator stores.
 *
 * <p>
 * {@code (%place place (lambda (value) store))}: a place of the program's own setf
 * expanders is stored into by a form only the macro expansion of the program can make
 * ({@code eval/UserMacroExpander}), while the operators are expanded behind it, where the
 * class registry their type tests ask is whole. So the walk leaves the form beside the
 * place. The operator reads and reports the place; a pass that knows neither the operand
 * nor the operator meets a call and a function, so it sees what the store names.
 *
 * <p>
 * {@code (%place place)}: a {@code setf} of the place, for what does not know that the
 * program is in restart mode ({@link LispMacroExpander#usesRestartSystem}) and would
 * leave it out ({@code compiler/CorrectablePlaces}). The expansion of a {@code flet} or a
 * {@code labels} leaves the store beside the place of one of its functions, a call that
 * is no place once it is a {@code funcall}.
 *
 * <p>
 * Outside restart mode the operators store nothing, and the program carries neither
 * ({@link #without}).
 */
public final class StoredPlaces {

	private StoredPlaces() {
	}

	/**
	 * The operand of a place whose store is the given form.
	 * @param place the form that reads the place
	 * @param value the variable the store form reads the new value from
	 * @param store the form that stores it
	 * @return the operand
	 */
	public static LispVal carrying(LispVal place, LispSymbol value, LispVal store) {
		return list(new LispSymbol(LispNames.PLACE_INTERNAL), place,
				list(new LispSymbol(LispNames.LAMBDA), list(value), store));
	}

	/**
	 * The operand of a place that a {@code setf} stores into.
	 * @param place the place, or an operand already
	 * @return the operand, the argument itself where a {@code setf} takes no such place
	 */
	public static LispVal stored(LispVal place) {
		return carriesStore(place) || !isSettable(place) ? place
				: list(new LispSymbol(LispNames.PLACE_INTERNAL), place);
	}

	/**
	 * Whether a form can be the place of a correctable operator's store: a symbol other
	 * than a keyword, or a proper call form whose head is not {@code quote},
	 * {@code function} or {@code funcall} (what a call of a local function has become),
	 * so an operand that says what is stored too. The operator keeps the expansion
	 * without a restart over anything else.
	 * @param place the form
	 * @return whether it can
	 */
	static boolean isSettable(LispVal place) {
		if (place instanceof LispSymbol symbol) {
			return !symbol.isKeyword();
		}
		return place instanceof LispCons cons && cons.isProperList() && cons.car() instanceof LispSymbol head
				&& !LispNames.isQuote(head.name()) && !LispNames.FUNCTION.equals(head.name())
				&& !LispNames.FUNCALL.equals(head.name());
	}

	/**
	 * Whether an operand says what is stored.
	 * @param operand the place operand
	 * @return whether it does
	 */
	static boolean carriesStore(LispVal operand) {
		return operand instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.PLACE_INTERNAL.equals(head.name());
	}

	/**
	 * Whether a place operand of the form says what is stored: the form is then one of a
	 * program in restart mode, whatever a pass that reads its expansion knows.
	 * @param form a form of one of the four operators
	 * @return whether one does
	 */
	static boolean anyIn(LispCons form) {
		if (!form.isProperList() || !(form.car() instanceof LispSymbol operator)) {
			return false;
		}
		List<LispVal> parts = form.toList();
		if (!LispNames.ASSERT.equals(operator.name())) {
			return parts.size() > 1 && carriesStore(parts.get(1));
		}
		return parts.size() > 2 && parts.get(2) instanceof LispCons places && places.isProperList()
				&& places.toList().stream().anyMatch(StoredPlaces::carriesStore);
	}

	/**
	 * The place of an operand: the form that reads it.
	 * @param operand the place operand
	 * @return the place
	 */
	static LispVal place(LispVal operand) {
		return carriesStore(operand) ? ((LispCons) operand).toList().get(1) : operand;
	}

	/**
	 * The form that stores what a variable holds into the place of an operand: the store
	 * it carries, or a {@code setf} of the place.
	 * @param operand the place operand
	 * @param value the variable
	 * @return the form
	 */
	static LispVal store(LispVal operand, LispSymbol value) {
		List<LispVal> parts = carriesStore(operand) ? ((LispCons) operand).toList() : List.of();
		if (parts.size() < 3) {
			return list(new LispSymbol(LispNames.SETF), place(operand), value);
		}
		List<LispVal> function = ((LispCons) parts.get(2)).toList();
		LispVal parameter = ((LispCons) function.get(1)).car();
		return list(new LispSymbol(LispNames.LET), list(list(parameter, value)), function.get(2));
	}

	/**
	 * The form with every operand that says what is stored back to its place.
	 * @param form the form
	 * @return the form, itself where it holds no such operand
	 */
	public static LispVal without(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return form;
		}
		if (carriesStore(cons)) {
			return without(place(cons));
		}
		if (cons.car() instanceof LispSymbol head && LispNames.isQuote(head.name())) {
			return form;
		}
		List<LispCons> cells = new ArrayList<>();
		List<LispVal> elements = new ArrayList<>();
		LispVal rest = cons;
		while (rest instanceof LispCons cell) {
			cells.add(cell);
			elements.add(without(cell.car()));
			rest = cell.cdr();
		}
		LispVal result = rest;
		for (int i = cells.size() - 1; i >= 0; i--) {
			result = LispCons.rebuilt(cells.get(i), elements.get(i), result);
		}
		return SourceProvenance.inherit(cons, result);
	}

	private static LispVal list(LispVal... elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			result = new LispCons(elements[i], result);
		}
		return result;
	}

}
