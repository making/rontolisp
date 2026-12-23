package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispStructLiteral;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;

/**
 * The symbol names of a program and the forms each stands in, from one walk through car
 * and cdr. A compile asks some hundred times whether the program names an operator, and a
 * pass over one operator's forms has nothing to do where no symbol spells it and only
 * those forms to read where one does; each would walk the whole program.
 *
 * <p>
 * The census of the last program asked about on a thread is kept ({@link #of}). It
 * answers for every list that holds the very same forms, and the census of the program a
 * pass makes of that one reads only the forms the pass made: no pass changes a form in
 * place. Code of the program's own that a compile runs may, and {@link #forget} follows
 * it; it also ends a compile, or the census would keep its program alive.
 */
public final class SymbolCensus {

	private static final ThreadLocal<@Nullable SymbolCensus> LAST = new ThreadLocal<>();

	/** How many forms a census remembers for each it still has, before one reads all. */
	private static final int REMEMBERED = 3;

	private static final int GONE = -1;

	private final List<LispVal> forms = new ArrayList<>();

	/** The number each form was read under, by its place among {@link #forms}. */
	private final Ints numbers = new Ints();

	/** The place of the form read under a number, {@link #GONE} where it has none. */
	private final Ints places = new Ints();

	/** What was read, each the work of one census and shared with the ones after it. */
	private final List<Reading> readings = new ArrayList<>();

	/** The forms read before this census; dropped once it is complete. */
	private @Nullable Known known;

	/** What this census reads itself. */
	private @Nullable Reading own;

	/**
	 * A census of its own, which {@link #of} never answers, of the forms added to it.
	 */
	public SymbolCensus() {
	}

	/**
	 * A census of its own, as {@link #SymbolCensus()}, that does not read again the forms
	 * another one has.
	 * @param before the other census, complete
	 */
	public SymbolCensus(SymbolCensus before) {
		this.readings.addAll(before.readings);
		this.places.fill(GONE, before.places.size);
		this.known = new Known(before);
	}

	/**
	 * The census of a program, the last one taken on this thread where it still tells.
	 * @param program the top-level forms
	 * @return its census
	 */
	public static SymbolCensus of(List<LispVal> program) {
		SymbolCensus last = LAST.get();
		if (last != null && last.describes(program)) {
			return last;
		}
		SymbolCensus census = last == null || last.places.size > REMEMBERED * last.forms.size() ? new SymbolCensus()
				: new SymbolCensus(last);
		census.add(program);
		census.known = null;
		LAST.set(census);
		return census;
	}

	/**
	 * The census of forms beside a program's, which leaves the program's the last one.
	 * @param forms the forms
	 * @return their census
	 */
	public static SymbolCensus apart(List<LispVal> forms) {
		SymbolCensus census = new SymbolCensus();
		census.add(forms);
		return census;
	}

	/** Lets the last census of this thread go, and the program with it. */
	public static void forget() {
		LAST.remove();
	}

	/**
	 * Takes more forms, behind the ones taken before: into a census of its own only, and
	 * before another one starts from it.
	 * @param more the forms
	 */
	public void add(List<LispVal> more) {
		for (LispVal form : more) {
			int number = this.known == null ? GONE : this.known.numberOf(form);
			if (number == GONE || this.places.at(number) != GONE) {
				number = this.places.size;
				this.places.add(GONE);
				read(form, number);
			}
			this.places.set(number, this.forms.size());
			this.numbers.add(number);
			this.forms.add(form);
		}
	}

	private void read(LispVal form, int number) {
		Reading reading = this.own;
		if (reading == null) {
			reading = new Reading();
			this.own = reading;
			this.readings.add(reading);
		}
		reading.collect(form, number);
	}

	/**
	 * The forms taken.
	 * @return them, in order
	 */
	public List<LispVal> forms() {
		return Collections.unmodifiableList(this.forms);
	}

	/**
	 * Whether some cons has a symbol of the name as its car: an element of a list, an
	 * operator among them, quoted data included.
	 * @param name the symbol's name
	 * @return whether one does
	 */
	public boolean lists(String name) {
		for (Reading reading : this.readings) {
			if (stands(reading.listed.byName.get(name))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether some cons has as its car a symbol with one of the unqualified names, in
	 * whatever package.
	 * @param names the names, as {@link LispSymbol#unqualifiedName()} gives them
	 * @return whether one does
	 */
	public boolean listsMember(String... names) {
		for (Reading reading : this.readings) {
			if (standsMember(reading.listed, names)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a symbol of the name stands anywhere: where {@link #lists} finds it, at the
	 * end of a dotted list, or as a form of its own.
	 * @param name the symbol's name
	 * @return whether one does
	 */
	public boolean holds(String name) {
		if (lists(name)) {
			return true;
		}
		for (Reading reading : this.readings) {
			if (stands(reading.ends.byName.get(name))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a symbol with one of the unqualified names stands anywhere, in whatever
	 * package.
	 * @param names the names, as {@link LispSymbol#unqualifiedName()} gives them
	 * @return whether one does
	 */
	public boolean holdsMember(String... names) {
		if (listsMember(names)) {
			return true;
		}
		for (Reading reading : this.readings) {
			if (standsMember(reading.ends, names)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a symbol qualified by the package stands anywhere.
	 * @param pkg the package's name, as {@link LispSymbol#qualifiedName()} gives it
	 * @return whether one does
	 */
	public boolean holdsPackage(String pkg) {
		for (Reading reading : this.readings) {
			for (Names some : reading.names()) {
				if (some.byPackage.getOrDefault(pkg, List.of()).stream().anyMatch(this::stands)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Whether a name {@link #holds} answers yes for is one of some names.
	 * @param some tells the names
	 * @return whether one is
	 */
	public boolean holdsAny(Predicate<String> some) {
		for (Reading reading : this.readings) {
			for (Names names : reading.names()) {
				for (Map.Entry<String, Ints> name : names.byName.entrySet()) {
					if (some.test(name.getKey()) && stands(name.getValue())) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/**
	 * The forms {@link #holdsMember} answers yes for.
	 * @param from the first form asked about, by its place among {@link #forms}
	 * @param names the names, as {@link LispSymbol#unqualifiedName()} gives them
	 * @return the forms from that one on in which a symbol has one of the names, in order
	 */
	public List<LispVal> formsHolding(int from, String... names) {
		BitSet holding = placesHolding(names);
		List<LispVal> found = new ArrayList<>();
		for (int i = holding.nextSetBit(from); i >= 0; i = holding.nextSetBit(i + 1)) {
			found.add(this.forms.get(i));
		}
		return found;
	}

	/**
	 * The places of the forms {@link #holdsMember} answers yes for.
	 * @param names the names, as {@link LispSymbol#unqualifiedName()} gives them
	 * @return the places among {@link #forms}
	 */
	public BitSet placesHolding(String... names) {
		BitSet holding = new BitSet();
		for (Reading reading : this.readings) {
			for (Names some : reading.names()) {
				for (String name : names) {
					for (Ints numbers : some.named(name)) {
						mark(holding, numbers);
					}
				}
			}
		}
		return holding;
	}

	/**
	 * A program after a pass that changes only forms holding one of some names: the pass
	 * is made of those alone.
	 * @param program the program this is the census of
	 * @param pass the pass, of one form
	 * @param names the names, as {@link LispSymbol#unqualifiedName()} gives them
	 * @return the forms as the pass left them, the program itself where it changed none
	 */
	public List<LispVal> rewrite(List<LispVal> program, UnaryOperator<LispVal> pass, String... names) {
		List<LispVal> rewritten = null;
		BitSet holding = placesHolding(names);
		for (int i = holding.nextSetBit(0); i >= 0; i = holding.nextSetBit(i + 1)) {
			LispVal form = this.forms.get(i);
			LispVal passed = pass.apply(form);
			if (passed != form) {
				if (rewritten == null) {
					rewritten = new ArrayList<>(program);
				}
				rewritten.set(i, passed);
			}
		}
		return rewritten == null ? program : rewritten;
	}

	/**
	 * Every name {@link #holds} answers yes for.
	 * @return the names, the caller's to add to
	 */
	public Set<String> names() {
		Set<String> names = new HashSet<>();
		for (Reading reading : this.readings) {
			for (Names some : reading.names()) {
				some.byName.forEach((name, numbers) -> {
					if (stands(numbers)) {
						names.add(name);
					}
				});
			}
		}
		return names;
	}

	/**
	 * The arrays and structure literals the walk met and did not enter.
	 * @return them
	 */
	public List<LispVal> literals() {
		List<LispVal> literals = new ArrayList<>();
		for (Reading reading : this.readings) {
			for (int i = 0; i < reading.literals.size(); i++) {
				if (this.places.at(reading.literalsIn.at(i)) != GONE) {
					literals.add(reading.literals.get(i));
				}
			}
		}
		return literals;
	}

	// By the forms themselves: a pass that changes nothing often still builds its list.
	private boolean describes(List<LispVal> program) {
		if (program.size() != this.forms.size()) {
			return false;
		}
		int i = 0;
		for (LispVal form : program) {
			if (form != this.forms.get(i++)) {
				return false;
			}
		}
		return true;
	}

	// Whether one of the forms read under the numbers is still a form of the program.
	private boolean stands(@Nullable Ints numbers) {
		if (numbers != null) {
			for (int i = 0; i < numbers.size; i++) {
				if (this.places.at(numbers.at(i)) != GONE) {
					return true;
				}
			}
		}
		return false;
	}

	private boolean standsMember(Names some, String... names) {
		for (String name : names) {
			for (Ints numbers : some.named(name)) {
				if (stands(numbers)) {
					return true;
				}
			}
		}
		return false;
	}

	private void mark(BitSet holding, Ints numbers) {
		for (int i = 0; i < numbers.size; i++) {
			int place = this.places.at(numbers.at(i));
			if (place != GONE) {
				holding.set(place);
			}
		}
	}

	/** The forms of a census a later one starts from. */
	private static final class Known {

		private final SymbolCensus census;

		/** Where the next form stands if the later program goes on as this one does. */
		private int next;

		private @Nullable Map<LispVal, Integer> placeOf;

		Known(SymbolCensus census) {
			this.census = census;
		}

		int numberOf(LispVal form) {
			List<LispVal> forms = this.census.forms;
			int place = this.next;
			if (place >= forms.size() || forms.get(place) != form) {
				Map<LispVal, Integer> places = this.placeOf;
				if (places == null) {
					places = new IdentityHashMap<>(forms.size());
					for (int i = 0; i < forms.size(); i++) {
						places.put(forms.get(i), i);
					}
					this.placeOf = places;
				}
				place = places.getOrDefault(form, GONE);
				if (place == GONE) {
					return GONE;
				}
			}
			this.next = place + 1;
			return this.census.numbers.at(place);
		}

	}

	/** The names of the forms one census read, by the numbers it gave them. */
	private static final class Reading {

		/** The names of the symbols that are some cons's car. */
		final Names listed = new Names();

		/** The names of the symbols that are not: a dotted list's end, a form. */
		final Names ends = new Names();

		final List<LispVal> literals = new ArrayList<>();

		final Ints literalsIn = new Ints();

		List<Names> names() {
			return List.of(this.listed, this.ends);
		}

		void collect(LispVal val, int number) {
			LispVal cur = val;
			while (cur instanceof LispCons cons) {
				if (cons.car() instanceof LispSymbol sym) {
					this.listed.add(sym, number);
				}
				else {
					collect(cons.car(), number);
				}
				cur = cons.cdr();
			}
			if (cur instanceof LispSymbol sym) {
				this.ends.add(sym, number);
			}
			else if (cur instanceof LispArray || cur instanceof LispStructLiteral) {
				this.literals.add(cur);
				this.literalsIn.add(number);
			}
		}

	}

	/** Names, and the numbers of the forms each stands in, ascending. */
	private static final class Names {

		final Map<String, Ints> byName = new HashMap<>();

		/** The numbers of the package-qualified names, by the unqualified ones. */
		private final Map<String, List<Ints>> qualified = new HashMap<>();

		/** The numbers of the package-qualified names, by the package. */
		final Map<String, List<Ints>> byPackage = new HashMap<>();

		void add(LispSymbol symbol, int number) {
			Ints numbers = this.byName.get(symbol.name());
			if (numbers == null) {
				numbers = new Ints();
				this.byName.put(symbol.name(), numbers);
				PackageRegistry.QualifiedName parts = symbol.qualifiedName();
				if (parts != null) {
					this.qualified.computeIfAbsent(parts.member(), key -> new ArrayList<>(1)).add(numbers);
					this.byPackage.computeIfAbsent(parts.pkg(), key -> new ArrayList<>()).add(numbers);
				}
			}
			if (numbers.size == 0 || numbers.at(numbers.size - 1) != number) {
				numbers.add(number);
			}
		}

		// Of the symbols of an unqualified name, one list for each spelling.
		List<Ints> named(String name) {
			List<Ints> spellings = this.qualified.getOrDefault(name, List.of());
			Ints bare = this.byName.get(name);
			if (bare == null) {
				return spellings;
			}
			if (spellings.isEmpty()) {
				return List.of(bare);
			}
			List<Ints> all = new ArrayList<>(spellings);
			all.add(bare);
			return all;
		}

	}

	/** A growing array of ints. */
	private static final class Ints {

		private int[] values = new int[2];

		private int size;

		int at(int index) {
			return this.values[index];
		}

		void set(int index, int value) {
			this.values[index] = value;
		}

		void add(int value) {
			if (this.size == this.values.length) {
				this.values = Arrays.copyOf(this.values, this.size * 2);
			}
			this.values[this.size++] = value;
		}

		void fill(int value, int count) {
			this.values = new int[count + 2];
			Arrays.fill(this.values, value);
			this.size = count;
		}

	}

}
