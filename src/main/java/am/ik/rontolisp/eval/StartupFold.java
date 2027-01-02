package am.ik.rontolisp.eval;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import org.jspecify.annotations.Nullable;

/**
 * What the code a closed module runs after its start-up can reach, given the heap the
 * start-up left ({@link StartupImage}, {@code .kb/startup-image.md}, "The fold"): from
 * the module's exports, every function a call, a funcall or an escape reaches, over
 * values that are the heap's own objects, the instances and containers made after the
 * start-up by where they are made and by what made them, the functions and closures by
 * their code, immediates, and the literal strings by their characters, as no code writes
 * one -- a field, an element, a global holding what the start-up left there joined with
 * what reached code writes. An {@code if} whose test so decides has an arm no run takes.
 *
 * <p>
 * A function is walked once for each value its first argument may be -- a method for each
 * receiver, an instance of its class and never nil, as a call of a Java method on null
 * throws before it, so a field read is that object's and a dispatch one class's --, for
 * each literal string too where it compares a parameter with one, and a constructor once
 * for each place that calls it; an instance made after the start-up is named by the place
 * that makes it and the receivers behind it, to a bounded depth -- but an object a run
 * makes where it first asks for one, made for the walk before a run does
 * ({@link #filledAsAsked}), is the heap's own. A variable is every value assigned to it
 * before the walk reads it, a loop walked until nothing it assigns changes -- but what
 * the forms of a body after an assignment of a local no closure shares read is what was
 * assigned, after a {@code handler-case} assigning it too where no clause runs. A test of
 * a variable gives each arm what passes it or what does not; anything, where a test or a
 * method's receiver says its class, is the instances of the classes the heap holds or
 * reached code makes. A Java exception is a value of the walk that throws it, of every
 * walk that calls that one, until a {@code handler-case} clause its class passes takes
 * it. A value of more objects than it keeps is widened to the one standing for each
 * object holding a function of a place that made several of them, then to the group of
 * the heap's objects of one structure a vector of the heap holds, with those their slots
 * of it hold, then to their classes, then handed out. A structure's constructor the run
 * time writes out as a function makes its instance where it is called. The identity
 * number of an object the start-up numbered, the length of a vector of the heap and the
 * remainder of known integers are known. What the walk does not model -- a built-in it
 * does not know -- is handed its arguments: a function among them is walked as called
 * with what was handed out, a container holds it, and its answer is that too, data of any
 * kind or something handed out before. Anything, apart from it, is what no rule of the
 * walk says: a function called on it is every function. It runs on a resolved copy of the
 * program, each {@code if} found again in the program by the copy's shape.
 *
 * <p>
 * It is run twice where the first does not end in a small part of the budget: that one
 * keeps more apart ({@link #finely}) -- the class objects of the heap, the classes of
 * exception a walk ends with, what reflection answers of a known class --, which closes
 * the reach of a program all of whose lookups are so told and costs any other several
 * times its joins.
 *
 * <p>
 * Its mistakes cannot change an answer: an arm it finds no run takes becomes a trap
 * ({@code %startup-unreached}), and so does the body of a function it finds no run calls;
 * a call it finds no run makes, an argument never returning or a method's receiver no
 * instance of its class, is the arguments a run may evaluate and then the trap, and an
 * {@code if} whose test never returns its test and then the trap.
 */
final class StartupFold {

	private static final String STRUCT_PREFIX = "%struct-";

	/** The instances a value keeps before those of one class are widened to it. */
	private static final int OBJECTS = 24;

	/** The elements a value keeps at all, its integers and functions aside. */
	private static final int ELEMENTS = 128;

	/** The integers a value keeps before it is a number. */
	private static final int INTEGERS = 1024;

	/** The functions a value keeps before it is anything. */
	private static final int FUNCTIONS = 1024;

	/** The closures of one form, or the containers of one place, a value keeps apart. */
	private static final int PER_SITE = 8;

	/** How many texts a value keeps apart before they are any string. */
	private static final int TEXTS = 8;

	/**
	 * How many of the receivers behind the place that makes an instance name the
	 * instance.
	 */
	private static final int DEPTH = 2;

	/** The walks of one function kept apart, by what its first argument is. */
	private static final int CONTEXTS = 64;

	/** The walks kept apart in all. */
	private static final int ALL_CONTEXTS = 600_000;

	/** Prints what the analysis found hard, on standard error. */
	private static final boolean STATS = Boolean.getBoolean("rontolisp.startup-image.fold.stats");

	/**
	 * The functions held unreached by hand, a name a line of the file
	 * {@code -Drontolisp.startup-image.fold.held} names: a measurement of what the others
	 * reach, never a build -- a run that enters one traps.
	 */
	private static final Set<String> HELD = held();

	private static final boolean HELD_ANY = !HELD.isEmpty();

	private static Set<String> held() {
		String file = System.getProperty("rontolisp.startup-image.fold.held");
		if (file == null) {
			return Set.of();
		}
		try {
			return new HashSet<>(java.nio.file.Files.readAllLines(java.nio.file.Path.of(file)));
		}
		catch (java.io.IOException ex) {
			throw new java.io.UncheckedIOException(ex);
		}
	}

	/**
	 * Whether a call of a function held unreached ({@link #HELD}) is one no run makes
	 * ({@code -Drontolisp.startup-image.fold.held.dead=true}): its arguments, then the
	 * trap, so that the function and what only it names are dropped and the module is the
	 * bound's. Without it a held function stays named by its callers, and a function kept
	 * code names is kept whole with what it names, whether reached or not.
	 */
	private static final boolean HELD_DEAD = Boolean.getBoolean("rontolisp.startup-image.fold.held.dead");

	/** The file the calls the walk found are written to, a caller and a callee a line. */
	private static final @Nullable String EDGES = System.getProperty("rontolisp.startup-image.fold.edges");

	/**
	 * The structures whose handing out is printed on standard error
	 * ({@code -Drontolisp.startup-image.fold.why-handed=NAME;NAME}, {@code *} for each):
	 * where one is handed out whole, and its first three instances handed out.
	 */
	private static final @Nullable Set<String> WHY_HANDED = whyHanded();

	private static @Nullable Set<String> whyHanded() {
		String names = System.getProperty("rontolisp.startup-image.fold.why-handed");
		return names == null ? null : Set.of(names.split(";"));
	}

	// --- values
	// ----------------------------------------------------------------------------

	/** An element of an abstract value, one object for each: compared by identity. */
	private abstract static class El {

		static final int K_REF_INSTANCE = 1;

		static final int K_REF_FUNCTION = 2;

		static final int K_REF_REST = 3;

		static final int K_NEW = 4;

		static final int K_GROUP = 5;

		static final int K_ANY_CLASS = 6;

		static final int K_ANY_HANDED = 7;

		static final int K_INTEGER = 8;

		static final int K_DATA = 9;

		static final int K_TEXT = 10;

		static final int K_IMM_REST = 11;

		static final int K_LAM = 12;

		static final int K_FN = 13;

		static final int K_MADE = 14;

		static final int K_OTHER = 15;

		static final int K_REST = 16;

		/** Its place in the order they were made in, which a value keeps its own in. */
		final int id;

		/** Which kind of element it is, for the counts {@link #widened} takes. */
		final int kind;

		/** Its hash: its id spread. */
		final int hash;

		@Nullable Value single;

		/** The structure of an instance, an instance made or a group, else null. */
		@Nullable Struct elStruct;

		El(int id, int kind) {
			this.id = id;
			this.kind = kind;
			this.hash = id * 0x9E3779B9;
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

	}

	/**
	 * An immediate: nil, t, an integer, a character, a symbol -- by {@code eql} -- or a
	 * text: a string no code writes, a literal of the program or a symbol's name, known
	 * by its characters and not by which object it is.
	 */
	private static final class Imm extends El {

		final String key;

		final LispVal value;

		Imm(int id, String key, LispVal value) {
			super(id, value instanceof LispInteger ? K_INTEGER
					: value instanceof LispString ? K_TEXT : value instanceof LispChar ? K_DATA : K_IMM_REST);
			this.key = key;
			this.value = value;
		}

		boolean isInteger() {
			return this.value instanceof LispInteger;
		}

		boolean isData() {
			return this.value instanceof LispInteger || this.value instanceof LispChar
					|| this.value instanceof LispString;
		}

		boolean isText() {
			return this.value instanceof LispString;
		}

	}

	/**
	 * An object the start-up left: one of the heap, by identity -- an instance of a
	 * structure, a function, or a container the walk follows.
	 */
	private static final class Ref extends El {

		final LispVal object;

		/** The structure it is an instance of. */
		final @Nullable Struct struct;

		/** Its slots, as read or written after the start-up. */
		Cell @Nullable [] cells;

		/** What reached code puts in it, a container, wherever. */
		@Nullable Cell written;

		/** Whether it was handed to code the walk does not see. */
		boolean escaped;

		/** Whether it, an instance, was handed out: a value handed out may be it. */
		boolean handed;

		/** What reached code puts in it at an index nothing says. */
		@Nullable Cell writtenAnywhere;

		/** What reached code puts at each index it names. */
		@Nullable HashMap<Long, Cell> writtenAt;

		/** The keys reached code puts in it, a table, once a walk reads them. */
		@Nullable Cell keys;

		/**
		 * The keys reached code puts in it, a table, while no walk reads them nor was it
		 * handed out: kept apart ({@link StartupFold#putKey}).
		 */
		@Nullable LinkedHashSet<El> keysApart;

		/** With them: 1 where a key put was what was handed out, 2 anything. */
		int keysApartTop;

		/** Whether a walk read its keys, or it was handed out: they are {@link #keys}. */
		boolean keysRead;

		/** Everything the start-up left in it, a container. */
		@Nullable Value frozen;

		/** The group of the heap's instances it is one of, if any. */
		@Nullable Group group;

		/**
		 * Whether it is none of the heap: what an evaluated question made
		 * ({@link StartupFold#anew}), standing for the one a run makes each time it asks.
		 */
		boolean anew;

		@Nullable HashMap<String, LispVal> entries;

		Ref(int id, LispVal object, @Nullable Struct struct) {
			super(id, struct != null ? K_REF_INSTANCE
					: object instanceof LispLambda || object instanceof LispFunction ? K_REF_FUNCTION : K_REF_REST);
			this.object = object;
			this.struct = struct;
			this.elStruct = struct;
		}

		boolean isFunction() {
			return this.object instanceof LispLambda || this.object instanceof LispFunction;
		}

	}

	/**
	 * An instance of a structure made after the start-up: by the place that makes it, the
	 * receivers behind that place and, in the fine walk, the instance it is of.
	 */
	private static final class New extends El {

		final Struct struct;

		final LispCons site;

		final Ctx ctx;

		/** The instance it is of ({@link StartupFold#ofWhat}), or null. */
		final @Nullable El of;

		final Cell[] cells;

		/** Whether it was handed out: a value handed out may be it. */
		boolean handed;

		/** The instances of its structure its place makes, which it is one of. */
		@Nullable Place place;

		New(int id, Struct struct, LispCons site, Ctx ctx, @Nullable El of) {
			super(id, K_NEW);
			this.struct = struct;
			this.elStruct = struct;
			this.site = site;
			this.ctx = ctx;
			this.of = of;
			this.cells = new Cell[struct.slots.length];
		}

	}

	/**
	 * The instances of one structure a place makes after the start-up, and the one that
	 * stands for every one of them ({@link Ctx#PLACE}): a value of more instances than it
	 * keeps holds that one in place of those of a place holding a function it holds
	 * several of, before it is widened to their classes ({@code .kb/startup-image.md},
	 * "The fold": the instances of one place as one). A read through it is what any of
	 * them holds, a write through it is a write to each, made yet or not, and handed out
	 * each is.
	 */
	private static final class Place {

		/** Each made there, the one standing for them aside. */
		final List<New> each = new ArrayList<>();

		@Nullable New standing;

		/**
		 * What was written through the one standing for each, by slot: each made later
		 * holds it.
		 */
		Value @Nullable [] through;

		/** Whether the one standing for each was handed out: so is each made later. */
		boolean handed;

		/**
		 * By slot, what any of them holds, once a walk reads it through the one standing
		 * for each: each one's writes are its too from then on ({@link PlaceCell}).
		 */
		Cell @Nullable [] all;

	}

	/**
	 * A slot of an instance a place makes: what is written to it is written to what any
	 * of them holds, once a walk reads that.
	 */
	private static final class PlaceCell extends Cell {

		final Place place;

		final int index;

		PlaceCell(Place place, int index) {
			this.place = place;
			this.index = index;
		}

	}

	/**
	 * An instance of exactly one structure, made by the start-up or after it: any of
	 * them, or any of those handed out.
	 */
	private static final class AnyOf extends El {

		final Struct struct;

		/** Whether it stands for the instances handed out alone. */
		final boolean handed;

		AnyOf(int id, Struct struct, boolean handed) {
			super(id, handed ? K_ANY_HANDED : K_ANY_CLASS);
			this.struct = struct;
			this.elStruct = struct;
			this.handed = handed;
		}

	}

	/**
	 * Instances of one structure the start-up left together -- the elements of a vector
	 * of the heap of that structure, and those their slots of it hold, to the end -- as
	 * one: where a value keeps more instances than it can, those of one group stand as it
	 * before their class. A read through it is what any of them holds; a write through it
	 * is what each may hold from then on, which each one's own read reads -- not every
	 * instance of the class.
	 */
	private static final class Group extends El {

		final Struct struct;

		/** The heap's instances it stands for. */
		final List<LispVal> members;

		/** By slot: what was written through it, which each of them may hold. */
		Cell @Nullable [] through;

		/** By slot: what any of them holds, once a walk reads it through the group. */
		Cell @Nullable [] all;

		/** Whether one of them was handed out. */
		boolean handed;

		/** Whether {@link #handOut} has handed out every member of the group. */
		boolean handedOut;

		Group(int id, Struct struct, List<LispVal> members) {
			super(id, K_GROUP);
			this.struct = struct;
			this.elStruct = struct;
			this.members = members;
		}

	}

	/**
	 * A slot of an instance of a group: what is written to it is written to what any of
	 * them holds, once a walk reads that.
	 */
	private static final class GroupCell extends Cell {

		final Group group;

		final int index;

		GroupCell(Group group, int index) {
			this.group = group;
			this.index = index;
		}

	}

	/** A function named by a {@code defun}. */
	private static final class Fn extends El {

		final Defun defun;

		Fn(int id, Defun defun) {
			super(id, K_FN);
			this.defun = defun;
		}

	}

	/** A closure a {@code lambda} form or a local function made after the start-up. */
	private static final class Lam extends El {

		final Item closure;

		Lam(int id, Item closure) {
			super(id, K_LAM);
			this.closure = closure;
		}

	}

	/**
	 * A list, a vector or a table made after the start-up: by the place that makes it and
	 * the receivers behind that place. What it holds is what was put in one made there.
	 */
	private static final class Made extends El {

		final LispCons site;

		final Ctx ctx;

		/** The kind of container the place makes: {@code CONS}, {@code VECTOR} ... */
		final int kind;

		/** What it holds: a list's items, a vector's elements, a table's values. */
		/** Whether it was handed to code the walk does not see. */
		boolean escaped;

		final Cell held = new Cell();

		/** A table's keys. */
		final Cell keys = new Cell();

		/** What follows a cons made here: another, the end of the list. */
		final Cell tails = new Cell();

		/**
		 * Of the one standing for every container of its place, what was written through
		 * it -- held, keys, tails --, which each of them may then hold; null until
		 * something is.
		 */
		Value @Nullable [] through;

		/**
		 * Of the one standing for every container of its place, by part: 2 where anything
		 * was put in it, 1 what was handed out, while no walk has read the part
		 * ({@link StartupFold#toPlace}).
		 */
		final int[] unread = new int[3];

		/**
		 * Of the one standing for every container of its place: the parts a walk read.
		 */
		final boolean[] read = new boolean[3];

		Made(int id, LispCons site, Ctx ctx, int kind) {
			super(id, K_MADE);
			this.site = site;
			this.ctx = ctx;
			this.kind = kind;
		}

	}

	/** The condition a {@code handler-case} clause took. */
	private static final class Caught extends El {

		/** The Java exceptions it may hold, or anything for any thrown anywhere. */
		final Cell thrown = new Cell();

		/** Whether it may be a condition that is no Java exception. */
		boolean lisp;

		Caught(int id) {
			super(id, K_REST);
		}

	}

	/** One of the two elements that stand for many things. */
	private static final class Sort extends El {

		final String name;

		Sort(int id, String name) {
			super(id, "other".equals(name) ? K_OTHER : K_REST);
			this.name = name;
		}

	}

	private static final int KIND_CONS = 0;

	private static final int KIND_VECTOR = 1;

	private static final int KIND_TABLE = 2;

	private static final int KIND_SEQUENCE = 3;

	/**
	 * An abstract value: nothing, a set of elements in the order of their ids, anything,
	 * or what was handed out -- alone, or with classes kept apart beside it.
	 */
	static final class Value {

		private static final El[] NONE = new El[0];

		static final Value BOTTOM = new Value(NONE, false, false);

		static final Value TOP = new Value(NONE, true, false);

		/**
		 * Anything but what the walk keeps to itself: data of any kind, or what was
		 * handed to code the walk does not see -- a function it then walks as called with
		 * anything, a container whose elements are handed out with it, an instance marked
		 * as handed out. What else a value joined with it holds is handed out, but any
		 * instance of a class none of whose instances was: that stays apart beside it
		 * ({@link #handedOr}).
		 */
		static final Value ESCAPED = new Value(NONE, true, true);

		/**
		 * Of a value that is top: the elements it holds besides, each any instance of a
		 * class none of whose instances was handed out -- what a read of it may be as
		 * well.
		 */
		final El[] els;

		final boolean top;

		/**
		 * Whether it is what was handed out ({@link #ESCAPED}), alone or with the classes
		 * of {@link #els}, and not anything.
		 */
		final boolean handed;

		private Value(El[] els, boolean top) {
			this(els, top, false);
		}

		private Value(El[] els, boolean top, boolean handed) {
			this.els = els;
			this.top = top;
			this.handed = handed;
		}

		static Value of(El element) {
			Value single = element.single;
			if (single == null) {
				single = new Value(new El[] { element }, false);
				element.single = single;
			}
			return single;
		}

		/**
		 * What was handed out, or an instance of one of these classes, none of whose
		 * instances was: a read of it may be any of them, so none needs handing out to be
		 * found by who reads it.
		 */
		static Value handedOr(El[] classes) {
			return classes.length == 0 ? ESCAPED : new Value(classes, true, true);
		}

		boolean isBottom() {
			return !this.top && this.els.length == 0;
		}

		boolean has(El element) {
			if (this.top) {
				return true;
			}
			El[] own = this.els;
			int low = 0;
			int high = own.length - 1;
			while (low <= high) {
				int middle = (low + high) >>> 1;
				int id = own[middle].id;
				if (id == element.id) {
					return true;
				}
				if (id < element.id) {
					low = middle + 1;
				}
				else {
					high = middle - 1;
				}
			}
			return false;
		}

		boolean same(Value other) {
			return this == other
					|| this.top == other.top && this.handed == other.handed && Arrays.equals(this.els, other.els);
		}

		@Nullable El only() {
			return !this.top && this.els.length == 1 ? this.els[0] : null;
		}

	}

	// --- the work
	// -------------------------------------------------------------------------

	/**
	 * The walks that read something, walked again when it changes: in the order they
	 * came.
	 */
	private static final class Readers {

		Item[] items = new Item[2];

		int size;

		@Nullable ItemSet seen;

		/** The items added last, which no set has to be asked of again. */
		@Nullable Item last;

		@Nullable Item r1;

		@Nullable Item r2;

		@Nullable Item r3;

		void add(Item item) {
			if (this.last == item || this.r1 == item || this.r2 == item || this.r3 == item) {
				return;
			}
			this.r3 = this.r2;
			this.r2 = this.r1;
			this.r1 = this.last;
			this.last = item;
			if (this.seen != null) {
				if (!this.seen.add(item)) {
					return;
				}
			}
			else {
				for (int i = 0; i < this.size; i++) {
					if (this.items[i] == item) {
						return;
					}
				}
				if (this.size == 16) {
					ItemSet set = new ItemSet();
					for (int i = 0; i < this.size; i++) {
						set.add(this.items[i]);
					}
					set.add(item);
					this.seen = set;
				}
			}
			if (this.size == this.items.length) {
				this.items = Arrays.copyOf(this.items, this.size * 2);
			}
			this.items[this.size++] = item;
		}

	}

	/** Items by identity: an open-addressed table, the identity hash the probe. */
	private static final class ItemSet {

		private Item[] table = new Item[32];

		private int size;

		boolean add(Item item) {
			if (this.size * 2 >= this.table.length) {
				grow();
			}
			int mask = this.table.length - 1;
			int h = item.hash;
			int slot = (h ^ (h >>> 16)) & mask;
			while (true) {
				Item at = this.table[slot];
				if (at == item) {
					return false;
				}
				if (at == null) {
					this.table[slot] = item;
					this.size++;
					return true;
				}
				slot = (slot + 1) & mask;
			}
		}

		private void grow() {
			Item[] old = this.table;
			this.table = new Item[old.length * 2];
			int mask = this.table.length - 1;
			for (Item item : old) {
				if (item == null) {
					continue;
				}
				int h = item.hash;
				int slot = (h ^ (h >>> 16)) & mask;
				while (this.table[slot] != null) {
					slot = (slot + 1) & mask;
				}
				this.table[slot] = item;
			}
		}

	}

	/**
	 * The walks of one code, by what each is of (an element, or the item a closure is
	 * of): an open-addressed map whose keys are compared by identity.
	 */
	private static final class ItemMap {

		private Object @Nullable [] keys;

		private Item @Nullable [] values;

		private int size;

		@Nullable Item get(Object key) {
			Object[] ks = this.keys;
			if (ks == null) {
				return null;
			}
			int mask = ks.length - 1;
			int h = key instanceof El el ? el.hash : key.hashCode();
			int slot = (h ^ (h >>> 16)) & mask;
			while (true) {
				Object at = ks[slot];
				if (at == key) {
					return Objects.requireNonNull(this.values)[slot];
				}
				if (at == null) {
					return null;
				}
				slot = (slot + 1) & mask;
			}
		}

		void put(Object key, Item value) {
			Object[] ks = this.keys;
			if (ks == null) {
				ks = new Object[4];
				this.keys = ks;
				this.values = new Item[4];
			}
			if (this.size * 2 >= ks.length) {
				grow();
				ks = Objects.requireNonNull(this.keys);
			}
			Item[] vs = Objects.requireNonNull(this.values);
			int mask = ks.length - 1;
			int h = key instanceof El el ? el.hash : key.hashCode();
			int slot = (h ^ (h >>> 16)) & mask;
			while (true) {
				Object at = ks[slot];
				if (at == key) {
					vs[slot] = value;
					return;
				}
				if (at == null) {
					ks[slot] = key;
					vs[slot] = value;
					this.size++;
					return;
				}
				slot = (slot + 1) & mask;
			}
		}

		int size() {
			return this.size;
		}

		/** The items in no particular order. */
		List<Item> values() {
			List<Item> out = new ArrayList<>(this.size);
			Object[] ks = this.keys;
			if (ks == null) {
				return out;
			}
			Item[] vs = Objects.requireNonNull(this.values);
			for (int i = 0; i < ks.length; i++) {
				if (ks[i] != null) {
					out.add(vs[i]);
				}
			}
			return out;
		}

		private void grow() {
			Object[] oldKeys = Objects.requireNonNull(this.keys);
			Item[] oldValues = Objects.requireNonNull(this.values);
			Object[] newKeys = new Object[oldKeys.length * 2];
			Item[] newValues = new Item[newKeys.length];
			this.keys = newKeys;
			this.values = newValues;
			int mask = newKeys.length - 1;
			for (int i = 0; i < oldKeys.length; i++) {
				Object key = oldKeys[i];
				if (key == null) {
					continue;
				}
				int h = key instanceof El el ? el.hash : key.hashCode();
				int slot = (h ^ (h >>> 16)) & mask;
				while (newKeys[slot] != null) {
					slot = (slot + 1) & mask;
				}
				newKeys[slot] = key;
				newValues[slot] = oldValues[i];
			}
		}

	}

	/** Something reached code reads and writes: every value written to it. */
	private static class Cell {

		Value value = Value.BOTTOM;

		@Nullable Readers readers;

	}

	/**
	 * The receivers behind a place: the places that made them, innermost first, down to
	 * an object of the heap or a class -- each compared by identity.
	 */
	private static final class Ctx {

		static final Ctx EMPTY = new Ctx(new Object[0]);

		/**
		 * Behind what a walk for no receiver in particular makes: one more container of
		 * its place, never the one standing for every container of it ({@link #EMPTY}).
		 */
		static final Ctx WILD = new Ctx(new Object[] { new Object() });

		/**
		 * Of the instance standing for every instance of a structure its place makes
		 * ({@link Place}): never one a walk makes.
		 */
		static final Ctx PLACE = new Ctx(new Object[] { new Object() });

		final Object[] atoms;

		private final int hash;

		Ctx(Object[] atoms) {
			this.atoms = atoms;
			int h = atoms.length;
			for (Object atom : atoms) {
				h = h * 31 + System.identityHashCode(atom);
			}
			this.hash = h;
		}

		@Override
		public boolean equals(@Nullable Object other) {
			if (!(other instanceof Ctx ctx) || ctx.atoms.length != this.atoms.length) {
				return false;
			}
			for (int i = 0; i < this.atoms.length; i++) {
				if (ctx.atoms[i] != this.atoms[i]) {
					return false;
				}
			}
			return true;
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

	}

	private record NewKey(Ctx ctx, Struct struct, @Nullable El of) {
	}

	/** A structure the program defines, or one only the heap has an instance of. */
	private static final class Struct {

		final String name;

		@Nullable Struct parent;

		/** Itself and every structure that includes it. */
		final List<Struct> family = new ArrayList<>();

		/** The slots it declares itself, each with its default's form, in order. */
		final LinkedHashMap<String, LispVal> ownSlots = new LinkedHashMap<>();

		/** Every slot, its includes' first. */
		String[] slots = new String[0];

		final HashMap<String, Integer> slotIndex = new HashMap<>();

		Value[] defaults = new Value[0];

		/** The heap's instances of exactly it. */
		final List<LispInstance> instances = new ArrayList<>();

		/** Whether an instance of exactly it is made after the start-up. */
		boolean fresh;

		/**
		 * What is written to a slot of an instance of it the walk knows only the class
		 * of.
		 */
		Cell @Nullable [] byClass;

		/** Everything a slot of any instance of exactly it may hold. */
		Cell @Nullable [] all;

		boolean @Nullable [] allLoaded;

		/** What is written to a slot of anything through one of its accessors. */
		@Nullable HashMap<String, Value> unknownWrites;

		/** The instances of it and of what includes it that exist, by class. */
		final Cell existing = new Cell();

		/** Those of them handed out, by class: what a value handed out may be. */
		final Cell handing = new Cell();

		/** The instances of exactly it handed out, each known apart. */
		final List<El> handedList = new ArrayList<>();

		/**
		 * Whether every instance of exactly it was handed out: one known by its class
		 * was.
		 */
		boolean allHanded;

		/** Read by who read a slot of those handed out, written when all of them are. */
		final Cell wholeHanded = new Cell();

		/**
		 * What is written to a slot through a value handed out, for those handed out
		 * later.
		 */
		Cell @Nullable [] handedWrites;

		/** Everything a slot of an instance handed out holds for itself. */
		Cell @Nullable [] handedAll;

		/** What is written through a value handed out to a slot it declares, by name. */
		@Nullable HashMap<String, Value> unknownHandedWrites;

		/** The element for any instance of exactly it that was handed out. */
		@Nullable AnyOf anyHanded;

		boolean anyHandedOut() {
			return this.allHanded || !this.handedList.isEmpty();
		}

		/** The tag lists that name it. */
		@Nullable List<Which> whiches;

		/**
		 * Whether an instance made after the start-up is known by its class alone: a Java
		 * exception.
		 */
		boolean classed;

		/** How many instances made after the start-up are kept apart. */
		int made;

		@Nullable AnyOf any;

		/**
		 * The call of {@link StartupFold#widened} in which it stands for its instances
		 * that are any.
		 */
		int wholeIn;

		Struct(String name) {
			this.name = name;
		}

		boolean exists() {
			return this.fresh || !this.instances.isEmpty();
		}

		boolean isA(Struct other) {
			for (Struct at = this; at != null; at = at.parent) {
				if (at == other) {
					return true;
				}
			}
			return false;
		}

	}

	/** A slot's accessor: the slot it reads and the structure that declares it. */
	private record Accessor(String slot, Struct struct) {
	}

	/** A lambda list: the required names, then what may follow them. */
	private static final class Params {

		final List<String> required = new ArrayList<>();

		/** Each optional and keyword parameter, in order: its name and its default. */
		final List<String> optional = new ArrayList<>();

		final List<LispVal> optionalDefaults = new ArrayList<>();

		final List<String> keys = new ArrayList<>();

		final List<String> keywords = new ArrayList<>();

		final List<LispVal> keyDefaults = new ArrayList<>();

		@Nullable String rest;

		/** The names bound to anything: {@code &aux}, supplied-p flags. */
		final List<String> others = new ArrayList<>();

		/** The parameters declared a number or a character, by name. */
		final Set<String> data = new HashSet<>();

		int count() {
			return this.required.size() + this.optional.size() + this.keys.size();
		}

	}

	/**
	 * Code the walk enters: a function's, a closure's, a form's run whatever the heap
	 * holds.
	 */
	private abstract static class Code {

		final LispVal body;

		final Params params;

		@Nullable String blockName;

		/** The walks of it, by what each is of. */
		final ItemMap items = new ItemMap();

		/** The walk of it for what no other is of. */
		@Nullable Item wild;

		/** The walk of it for the known things past those its walks keep apart. */
		@Nullable Item overflow;

		/**
		 * The names the closures made in its body may read or write, or null for none.
		 */
		@Nullable Set<String> shared;

		boolean sharedKnown;

		/** Of those names, the ones a closure may assign. */
		@Nullable Set<String> assigned;

		/** How many walks of it are kept apart; 0 before it is asked. */
		int cap;

		/** Whether a walk of it decides nothing: every arm is taken. */
		boolean opaque;

		/**
		 * The call of {@link StartupFold#widened} that last counted its closures in a
		 * value, and how many it counted.
		 */
		int countedIn;

		int closures;

		/** The call of {@link StartupFold#widened} in which its closures stand as one. */
		int oneIn;

		/** Whether its body has a handler-case: 0 before it is asked, 1 yes, 2 no. */
		int catches;

		/** For the statistics: the joins its walks made, those they started aside. */
		long joins;

		Code(Params params, LispVal body) {
			this.params = params;
			this.body = body;
		}

	}

	/** A {@code defun}. */
	private static final class Defun extends Code {

		final String name;

		final LispCons form;

		/** Whether its body tests its one parameter's type and nothing else. */
		boolean typeTest;

		/** The tags of the instances that pass it, where its body is one test of them. */
		@Nullable Set<String> passing;

		final HashMap<Struct, Object> passes = new HashMap<>();

		/** The instances that exist and pass it, by class. */
		@Nullable Cell existing;

		/** Of them, the classes with an instance handed out, where it is a type test. */
		@Nullable Cell handing;

		/** The structure its first parameter, {@code this}, is an instance of. */
		@Nullable Struct owner;

		/** The structure it makes one instance of and answers: a constructor's. */
		@Nullable Struct allocates;

		/**
		 * What each required parameter is declared, as the name of a Java method spells
		 * it ({@link StartupFold#declare}): {@link StartupFold#A_STRING}, a class's
		 * {@link Struct}, an interface's type test, or null where nothing is told.
		 */
		@Nullable Object @Nullable [] declared;

		/**
		 * The required parameters whose text tells its walks apart: one its body compares
		 * with a literal string, or hands as it is to such a parameter of another.
		 */
		boolean @Nullable [] texts;

		/** The walks of it for the texts it is called with. */
		@Nullable HashMap<TextKey, Item> textItems;

		@Nullable LispCons allocation;

		boolean async;

		/** Whether its name spells a signature: a method or a constructor of Java. */
		boolean method;

		boolean reached;

		/** Whether its body is walked as called with anything, for what it calls. */
		boolean touched;

		/**
		 * What passes it, a type test, that is no instance: 0 before it is asked, else 1
		 * with 2 for a number or a string, 8 for nil; 4 for anything.
		 */
		int others;

		@Nullable Fn fn;

		/** Why it was first reached, for the statistics. */
		@Nullable String reachedFrom;

		/** Whether its name is one of the run-time's intrinsic functions. */
		final boolean intrinsic;

		/**
		 * Whether a call of it with constants is evaluated: one of the readers of them.
		 */
		boolean constantReader;

		/** Whether its name is one of the questions of a class's members. */
		final boolean classQuestion;

		/**
		 * How many arguments it takes where it is one of the lowering's tables of a
		 * class's members ({@link StartupFold#MEMBER_TABLES}), else 0.
		 */
		final int memberTable;

		/** Whether its name is the stream target. */
		final boolean streamTarget;

		/**
		 * The search over the structures' tags of its one parameter that is all its body,
		 * of several lists, or null: which list has the tag of what it is called with is
		 * told where it is called, for as many as that may be ({@link #searched}). The
		 * walks of a body this long are few ({@link #cap}).
		 */
		@Nullable LispCons search;

		/** Whether {@link #builtStruct} was worked out. */
		boolean buildsKnown;

		/** The structure it makes as its constructor written out, or null. */
		@Nullable Struct builtStruct;

		Defun(String name, LispCons form, Params params, LispVal body) {
			super(params, body);
			this.name = name;
			this.form = form;
			this.blockName = name;
			this.intrinsic = INTRINSICS.contains(name);
			this.constantReader = CONSTANT_READERS.contains(name);
			this.classQuestion = CLASS_QUESTIONS.contains(name);
			this.memberTable = MEMBER_TABLES.getOrDefault(name, 0);
			this.streamTarget = STREAM_TARGET.equals(name);
		}

	}

	/** A {@code lambda} form's or a local function's code. */
	private static final class Closure extends Code {

		final LispCons form;

		/** The variables its body takes from where it is made. */
		final List<String> free;

		/** The blocks outside it its body returns to. */
		final Set<String> exits;

		/** For the statistics: what first called it. */
		@Nullable String enteredFrom;

		Closure(LispCons form, Params params, LispVal body, List<String> free, Set<String> exits) {
			super(params, body);
			this.form = form;
			this.free = free;
			this.exits = exits;
		}

	}

	/** A form run whatever the heap holds: a method, a slot's default. */
	private static final class Root extends Code {

		final LispVal form;

		Root(LispVal form) {
			super(new Params(), LispNil.INSTANCE);
			this.form = form;
			this.opaque = true;
		}

	}

	/** A walk of some code for one value of what tells its walks apart. */
	private static final class Item {

		final int id;

		final int hash;

		final Code code;

		/**
		 * What it is of: the first argument's element, the instance a constructor makes,
		 * the walk or the heap's closure a closure is of; null for the rest.
		 */
		final @Nullable Object key;

		/** The receivers behind what it makes. */
		final Ctx ctx;

		final Binding[] params;

		Value result = Value.BOTTOM;

		/** The Java exceptions it may end with. */
		Value thrown = Value.BOTTOM;

		final Readers readers = new Readers();

		boolean queued;

		/** Whether its walk is under way. */
		boolean walking;

		/** How deep in the calls it was first entered: the deeper are walked first. */
		int level;

		/** Whether it may be called with anything, by anything. */
		boolean escaped;

		boolean entered;

		/** A closure's: what it captured, by name. */
		@Nullable HashMap<String, Binding> captured;

		/** A closure's: the local functions its body may call. */
		@Nullable HashMap<String, Item> localFns;

		/** What the closures it makes return to its blocks, by the block's name. */
		@Nullable HashMap<String, Cell> returned;

		/** A closure's: the blocks of its makers its code returns to, by name. */
		@Nullable HashMap<String, List<Cell>> exits;

		/** The variables its closures share with it, by the form that binds each. */
		@Nullable IdentityHashMap<Object, Binding> shared;

		@Nullable Lam lam;

		/** The conditions its {@code handler-case} clauses take, by clause. */
		@Nullable IdentityHashMap<LispCons, Caught> caught;

		int walks;

		/**
		 * Whether what its last walk raised was handed out at the walk's end: what it
		 * threw was anything already.
		 */
		boolean raisedHanded;

		/**
		 * The walks that drop what it answers where it alone answers their call: walked
		 * again when it first returns or what it throws changes, not as its answer grows.
		 */
		@Nullable Readers discards;

		Item(int id, Code code, @Nullable Object key, Ctx ctx) {
			this.id = id;
			this.hash = id * 0x9E3779B9;
			this.code = code;
			this.key = key;
			this.ctx = ctx;
			this.params = new Binding[code.params.count()];
			for (int i = 0; i < this.params.length; i++) {
				this.params[i] = new Binding();
			}
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

	}

	/** A variable's every value so far. */
	private static final class Binding {

		Value value = Value.BOTTOM;

		/** When the walk made it: before a loop began, or within it. */
		int made;

		/** The walks that read it, a variable a closure shares. */
		@Nullable Readers readers;

		/** The binding a refinement of it stands for, which its writes reach. */
		@Nullable Binding base;

		/**
		 * The bindings that hold what it holds: a closure's of every walk that makes it.
		 */
		@Nullable List<Binding> copies;

		/** The bindings a write to it reaches: the variables a closure's copy is of. */
		@Nullable List<Binding> backs;

		/** The walk walked again when it changes: a closure's captured variable's. */
		@Nullable Item owner;

		/** A parameter's: whether a call may leave it out. */
		boolean missing;

		/** The type tests it failed while it was anything. */
		@Nullable List<LispCons> failed;

		Binding() {
		}

		Binding(Value value, int made) {
			this.value = value;
			this.made = made;
		}

	}

	/** A lexical scope: one variable, local function or block, and what is outside it. */
	private static final class Scope {

		static final int VAR = 0;

		static final int FN = 1;

		static final int BLOCK = 2;

		final @Nullable Scope parent;

		final int kind;

		final String name;

		final int nameHash;

		final Object bound;

		Scope(@Nullable Scope parent, int kind, String name, Object bound) {
			this.parent = parent;
			this.kind = kind;
			this.name = name;
			this.nameHash = name.hashCode();
			this.bound = bound;
		}

		static @Nullable Binding var(@Nullable Scope scope, String name) {
			int hash = name.hashCode();
			for (Scope s = scope; s != null; s = s.parent) {
				if (s.kind == VAR && s.nameHash == hash && (s.name == name || s.name.equals(name))) {
					return (Binding) s.bound;
				}
			}
			return null;
		}

		static @Nullable Item fn(@Nullable Scope scope, String name) {
			int hash = name.hashCode();
			for (Scope s = scope; s != null; s = s.parent) {
				if (s.kind == FN && s.nameHash == hash && (s.name == name || s.name.equals(name))) {
					return (Item) s.bound;
				}
			}
			return null;
		}

		static @Nullable Binding block(@Nullable Scope scope, String name) {
			int hash = name.hashCode();
			for (Scope s = scope; s != null; s = s.parent) {
				if (s.kind == BLOCK && s.nameHash == hash && (s.name == name || s.name.equals(name))) {
					return (Binding) s.bound;
				}
			}
			return null;
		}

	}

	/** A loop the walk is in: whether a variable older than it changed in its body. */
	private static final class Loop {

		final int began;

		boolean changed;

		/** How many times its body was walked. */
		int rounds;

		Loop(int began) {
			this.began = began;
		}

	}

	// --- the elements every analysis shares
	// ----------------------------------------------

	private static final Imm NIL_EL = new Imm(0, "nil", LispNil.INSTANCE);

	private static final Imm T_EL = new Imm(1, "t", LispTrue.INSTANCE);

	/**
	 * Something not nil that holds no object of the program: a string, a number, a
	 * character, a stream.
	 */
	private static final Sort OTHER_EL = new Sort(2, "other");

	/** A function that is none of the program's: a built-in taken as a value. */
	private static final Sort BUILTIN_EL = new Sort(3, "builtin");

	private static final Value NIL = Value.of(NIL_EL);

	private static final Value T = Value.of(T_EL);

	private static final Value OTHER = Value.of(OTHER_EL);

	private static final Value BOOL = new Value(new El[] { NIL_EL, T_EL }, false);

	private static final Value OTHER_OR_NIL = new Value(new El[] { NIL_EL, OTHER_EL }, false);

	private int nextId = 4;

	private final HashMap<String, Imm> imms = new HashMap<>();

	/** The text each literal string of the program is. */
	private final IdentityHashMap<LispString, Imm> texts = new IdentityHashMap<>();

	/** The immediate each immediate value seen is, by the object it was seen as. */
	private final IdentityHashMap<LispVal, Imm> immByValue = new IdentityHashMap<>();

	/**
	 * A vector of the heap a run fills as it asks, holding here at each place what a run
	 * puts there ({@link #filledAsAsked}): null where the program has none.
	 */
	private @Nullable LispArray filled;

	/**
	 * What the vector holds for this walk alone, where a walk that shares the vector with
	 * another ({@link StartupImage}) gave its own: the vector's own data otherwise.
	 */
	private LispVal @Nullable [] filledData;

	/** The places of it a run finds empty until it asks. */
	private BitSet filledLate = new BitSet();

	/** The function that fills a place of it, the place its first argument. */
	private @Nullable Defun filler;

	/** Everything it holds, joined. */
	private @Nullable Value filledAll;

	private final IdentityHashMap<LispVal, Ref> refs = new IdentityHashMap<>();

	private final IdentityHashMap<LispCons, HashMap<NewKey, New>> news = new IdentityHashMap<>();

	/** The instances each place makes, by structure. */
	private final IdentityHashMap<LispCons, HashMap<Struct, Place>> places = new IdentityHashMap<>();

	private final IdentityHashMap<LispCons, LinkedHashMap<Ctx, Made>> mades = new IdentityHashMap<>();

	private final HashMap<Ctx, Ctx> ctxs = new HashMap<>();

	// --- the program
	// ---------------------------------------------------------------------

	private final LinkedHashMap<String, Defun> defuns = new LinkedHashMap<>();

	private final Set<String> globalNames = new HashSet<>();

	private final HashMap<String, Cell> globals = new HashMap<>();

	private final LinkedHashMap<String, Struct> structs = new LinkedHashMap<>();

	private final HashMap<String, String> includes = new HashMap<>();

	private final HashMap<String, Struct> predicates = new HashMap<>();

	private final HashMap<String, Struct> constructors = new HashMap<>();

	private final HashMap<String, Accessor> accessors = new HashMap<>();

	/**
	 * What a name is to {@link #evalDataCons} and {@link #call}: its operator kind, and
	 * what {@link #call} knows it as -- a predicate ({@link #PREDICATE}), an
	 * {@link Accessor}, a {@link Defun} or a constructor's {@link Struct} -- by the
	 * precedence of {@link #call}.
	 */
	private final NameMap targets = new NameMap();

	private static final Object PREDICATE = new Object();

	/** Names to targets: an open-addressed table of string keys. */
	private static final class NameMap {

		private String[] keys = new String[64];

		private Target[] values = new Target[64];

		private int size;

		@Nullable Target get(String key) {
			String[] ks = this.keys;
			int mask = ks.length - 1;
			int h = key.hashCode();
			int slot = (h ^ (h >>> 16)) & mask;
			while (true) {
				String at = ks[slot];
				if (at == key || at != null && at.equals(key)) {
					return this.values[slot];
				}
				if (at == null) {
					return null;
				}
				slot = (slot + 1) & mask;
			}
		}

		void put(String key, Target value) {
			if ((this.size + 1) * 2 >= this.keys.length) {
				grow();
			}
			insert(key, value);
		}

		private void insert(String key, Target value) {
			String[] ks = this.keys;
			int mask = ks.length - 1;
			int h = key.hashCode();
			int slot = (h ^ (h >>> 16)) & mask;
			while (true) {
				String at = ks[slot];
				if (at == key || at != null && at.equals(key)) {
					this.values[slot] = value;
					return;
				}
				if (at == null) {
					ks[slot] = key;
					this.values[slot] = value;
					this.size++;
					return;
				}
				slot = (slot + 1) & mask;
			}
		}

		private void grow() {
			String[] oldKeys = this.keys;
			Target[] oldValues = this.values;
			this.keys = new String[oldKeys.length * 2];
			this.values = new Target[oldKeys.length * 2];
			this.size = 0;
			for (int i = 0; i < oldKeys.length; i++) {
				if (oldKeys[i] != null) {
					insert(oldKeys[i], oldValues[i]);
				}
			}
		}

	}

	/** An operator kind's name and what {@link #call} knows it as, or null. */
	private static final class Target {

		final int kind;

		final @Nullable Object callable;

		Target(int kind, @Nullable Object callable) {
			this.kind = kind;
			this.callable = callable;
		}

	}

	/** The structure whose functions' names begin with a prefix: its accessors' own. */
	private final HashMap<String, Struct> owners = new HashMap<>();

	/**
	 * The lambda list of a constructor taking its slots by position; none for keywords.
	 */
	private final HashMap<String, LispVal> positional = new HashMap<>();

	private final List<String> exports = new ArrayList<>();

	private final List<LispVal> alwaysRun = new ArrayList<>();

	/** The program's cons of each cons of the resolved copy. */
	private final IdentityHashMap<LispCons, LispCons> sources;

	private final IdentityHashMap<LispCons, LispCons> resolvedOf;

	private final IdentityHashMap<LispCons, Closure> closures = new IdentityHashMap<>();

	// --- the heap
	// -------------------------------------------------------------------------

	/** The heap's functions named by a {@code defun}. */
	private final List<LispLambda> heapFunctions = new ArrayList<>();

	/** The heap's closures, in the heap's order, and the resolved lambda form of each. */
	private final List<LispLambda> heapClosures = new ArrayList<>();

	private final IdentityHashMap<LispLambda, LispCons> heapLambdas = new IdentityHashMap<>();

	private final IdentityHashMap<LispLambda, Item> heapItems = new IdentityHashMap<>();

	/** The functions the heap's symbols name. */
	private final LinkedHashSet<String> heapNames = new LinkedHashSet<>();

	/** What reached code puts in a container the walk knows nothing of. */
	private final Cell writtenSomewhere = new Cell();

	/** Every Java exception reached code throws. */
	private final Cell thrownAnywhere = new Cell();

	/** What tells a thrown exception's text: the functions handed to the throw. */
	private final Cell describers = new Cell();

	// --- the walk
	// -------------------------------------------------------------------------

	/**
	 * A walk waiting to be made again, with how many times it had been made when it was
	 * woken: made since, at once by a call, it waits no more.
	 */
	private record Waiting(Item item, int walks) {
	}

	/**
	 * The walks to be made again: the least made first, of those the deepest first
	 * entered. What many calls feed waits for them all, where walked as each of them
	 * comes it wakes its callers each time ({@code .kb/startup-image.md}, "The fold": the
	 * order of the walks).
	 */
	private final java.util.PriorityQueue<Waiting> queue = new java.util.PriorityQueue<>((a, b) -> {
		if (a.walks != b.walks) {
			return Integer.compare(a.walks, b.walks);
		}
		return a.item.level != b.item.level ? b.item.level - a.item.level : a.item.id - b.item.id;
	});

	/**
	 * How often a walk is made before a call handing it something new no more has it made
	 * again at once, the caller going on with what it answers then, but leaves it to its
	 * turn.
	 */
	private static final int AT_ONCE = 4;

	private Item current;

	/** The Java exceptions the walk has met and no clause took. */
	private Value raised = Value.BOTTOM;

	/** How deep the walk is in forms it decides nothing in. */
	private int opaque;

	/** The bindings the walk made so far. */
	private int made;

	private ArrayList<Loop> loops = new ArrayList<>();

	private int itemCount;

	/** The cells of a body whose form a walk evaluated. */
	private final Set<LispCons> walkedCells = Collections.newSetFromMap(new IdentityHashMap<>());

	private final IdentityHashMap<LispCons, LispVal> tailCause = new IdentityHashMap<>();

	/**
	 * The rests of bodies a walk left out: after a form that never returns, of a clause
	 * not taken.
	 */
	private final Set<LispCons> cutTails = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * Of each {@code if} walked: 1 its consequent taken, 2 its alternative; 0 where its
	 * test never returned.
	 */
	private final IdentityHashMap<LispCons, int[]> arms = new IdentityHashMap<>();

	/**
	 * Of each call of a function walked: the most arguments a walk evaluated where one
	 * never returned, and 1 where a walk made the call.
	 */
	private final IdentityHashMap<LispCons, int[]> calls = new IdentityHashMap<>();

	/** The calls of a function held unreached, made by no run ({@link #HELD_DEAD}). */
	private final Set<LispCons> heldCalls = Collections.newSetFromMap(new IdentityHashMap<>());

	private final LinkedHashMap<String, Defun> reached = new LinkedHashMap<>();

	private boolean globalsUnknown;

	/**
	 * How many values the analysis may join before it gives up deciding anything
	 * ({@code -Drontolisp.startup-image.fold.budget-joins}): what its time goes to, and a
	 * count rather than a time, so that a loaded machine decides what a quiet one does;
	 * about a minute and a half's fold on a JVM ({@code .kb/startup-image.md}, "The
	 * run").
	 */
	private static final long BUDGET_JOINS = Long.getLong("rontolisp.startup-image.fold.budget-joins", 200_000_000L);

	/**
	 * How many values the fine walk ({@link #finely}) may join before it gives way to the
	 * one keeping less apart ({@code -Drontolisp.startup-image.fold.fine-joins=N}, 0 for
	 * none): a program whose reach it closes ends well below, one it does not close walks
	 * nearly all it has either way ({@code .kb/startup-image.md}, "The fine walk").
	 */
	static final long FINE_JOINS = Long.getLong("rontolisp.startup-image.fold.fine-joins", 10_000_000L);

	/** How many class objects of the heap a value keeps apart in the fine walk. */
	private static final int CLASS_OBJECTS = 128;

	/**
	 * Whether this walk keeps apart more than a program of a wide reach can pay
	 * ({@link #finely}).
	 */
	private boolean fine;

	/** The joins this walk may make. */
	private long budget = BUDGET_JOINS;

	private long walks;

	private long joins;

	/** Whether the analysis ran past its budget: then it decides nothing. */
	private volatile boolean abandoned;

	/** Whether it was told to stop: another walk of the same program closed instead. */
	private volatile boolean cancelled;

	private boolean readsUnknown;

	private boolean slotsUnknown;

	/**
	 * Whether a call of anything was met: every function that is a value may be called.
	 */
	private boolean anythingCalled;

	/** The synonym streams of the heap, and the readers of the ones made after it. */
	private final List<LispInstance> heapSynonyms = new ArrayList<>();

	private final Cell synonymReaders = new Cell();

	private final List<String> anythingCalledWhere = new ArrayList<>();

	private @Nullable String anythingCalledAt;

	/** The functions a quoted symbol of reached code names. */
	private final LinkedHashSet<String> quotedNames = new LinkedHashSet<>();

	/** The closures made after the start-up, each walk's. */
	private final List<Item> madeClosures = new ArrayList<>();

	/** The functions reached code takes as values. */
	private final LinkedHashSet<Defun> takenFunctions = new LinkedHashSet<>();

	private final IdentityHashMap<LispVal, Boolean> scanned = new IdentityHashMap<>();

	/** What the analysis could not follow, by what it was: for the statistics. */
	private final HashMap<String, int[]> unknowns = new HashMap<>();

	/**
	 * The program resolved, and each form of the program beside the form resolved: the
	 * same for every walk of one program, which reads it and writes none of it.
	 */
	static final class Prepared {

		final List<LispVal> resolved;

		final IdentityHashMap<LispCons, LispCons> sources;

		final IdentityHashMap<LispCons, LispCons> resolvedOf;

		Prepared(List<LispVal> program) {
			this.resolved = new PackageResolver().resolveProgram(program);
			int conses = consCount(program);
			this.sources = new IdentityHashMap<>(conses);
			this.resolvedOf = new IdentityHashMap<>(conses);
			ArrayDeque<LispVal> originals = new ArrayDeque<>();
			ArrayDeque<LispVal> made = new ArrayDeque<>();
			for (int i = 0; i < program.size(); i++) {
				originals.push(program.get(i));
				made.push(this.resolved.get(i));
				while (!originals.isEmpty()) {
					LispVal original = originals.pop();
					LispVal resolved = made.pop();
					if (!(original instanceof LispCons from) || !(resolved instanceof LispCons to)
							|| this.sources.containsKey(to)) {
						continue;
					}
					this.sources.put(to, from);
					this.resolvedOf.putIfAbsent(from, to);
					originals.push(from.cdr());
					originals.push(from.car());
					made.push(to.cdr());
					made.push(to.car());
				}
			}
		}

		/** The conses of the program, which bound the conses of the resolved copy. */
		private static int consCount(List<LispVal> program) {
			int count = 0;
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			for (LispVal form : program) {
				work.push(form);
			}
			while (!work.isEmpty()) {
				if (work.pop() instanceof LispCons cons) {
					count++;
					work.push(cons.car());
					work.push(cons.cdr());
				}
			}
			return count;
		}

	}

	/**
	 * @param program the program's top-level forms
	 * @param prepared the program resolved, and each form beside the form resolved
	 * @param frozen the value a global's definition (a form of the program) holds where
	 * the start-up left it, or {@code null} for none
	 * @param heap the objects the program's globals hold, and every one they reach
	 * @param heapLambda the program's {@code lambda} form of a closure of the heap
	 * @param filled the vector a run fills as it asks, holding at each place what a run
	 * puts there, or {@code null} for none
	 * @param data what that vector holds for this walk alone, or {@code null} for what
	 * the vector itself holds
	 * @param restamped the cells of the heap's objects the module writes again from its
	 * clock as it starts, by object: an instance's slots, a cons's car as 0
	 */
	StartupFold(List<LispVal> program, Prepared prepared, Function<LispCons, @Nullable LispVal> frozen,
			List<LispVal> heap, Function<LispLambda, @Nullable LispCons> heapLambda, @Nullable LispArray filled,
			LispVal @Nullable [] data, IdentityHashMap<LispVal, BitSet> restamped) {
		this.restamped = restamped;
		this.current = new Item(0, new Root(LispNil.INSTANCE), null, Ctx.EMPTY);
		this.heap = heap;
		this.heapLambda = heapLambda;
		this.filled = filled;
		this.filledData = data;
		// before any object of the heap is the walk's: each knows its group
		groupHeap(heap);
		this.sources = prepared.sources;
		this.resolvedOf = prepared.resolvedOf;
		List<LispVal> resolved = prepared.resolved;
		for (LispVal form : resolved) {
			indexStructs(form);
		}
		linkStructs();
		for (LispVal form : resolved) {
			index(form);
		}
		for (LispVal object : heap) {
			if (object instanceof LispInstance instance && instance.layout().tag().startsWith(STRUCT_PREFIX)) {
				structOf(instance).instances.add(instance);
			}
			else if (object instanceof LispInstance instance
					&& am.ik.rontolisp.LispLayout.SYNONYM_STREAM_TAG.equals(instance.layout().tag())) {
				this.heapSynonyms.add(instance);
			}
			else if (object instanceof LispLambda named && named.name() != null) {
				this.heapFunctions.add(named);
			}
			else if (object instanceof LispLambda closure) {
				LispCons form = heapLambda.apply(closure);
				LispCons made = form == null ? null : this.resolvedOf.get(form);
				if (made != null) {
					this.heapLambdas.put(closure, made);
				}
				this.heapClosures.add(closure);
			}
			else if (object instanceof LispSymbol symbol && this.defuns.containsKey(symbol.name())) {
				this.heapNames.add(symbol.name());
			}
		}
		for (Struct struct : new ArrayList<>(this.structs.values())) {
			if (!struct.instances.isEmpty()) {
				exists(struct);
			}
		}
		for (LispVal form : resolved) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& ("DEFVAR".equals(head.name()) || "DEFPARAMETER".equals(head.name()))
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
				LispCons source = this.sources.get(cons);
				LispVal value = source == null ? null : frozen.apply(source);
				Cell cell = new Cell();
				cell.value = value == null ? Value.TOP : valueOf(value);
				this.globals.put(name.name(), cell);
			}
		}
		declare();
		indexCallables();
		indexTexts();
		if (hasEndFlush(program)) {
			// SocketsLibrary spliced sockets.lisp: its run time -- the provider's Lisp
			// and the library's socket helpers -- is walked as code called by anything,
			// its branches none decided, so an image for a program that reaches a socket
			// on a request keeps every path the request takes
			for (Defun defun : this.defuns.values()) {
				if (!isJavaName(defun.name)) {
					defun.opaque = true;
				}
			}
		}
	}

	/**
	 * The flush of buffered socket output SocketsLibrary appends at a served component's
	 * end.
	 */
	private static final String END_FLUSH = "RONTOLISP::%SOCK-FLUSH-ALL";

	/**
	 * Whether a program ends in the flush SocketsLibrary appends: it was spliced
	 * {@code sockets.lisp}.
	 */
	private static boolean hasEndFlush(List<LispVal> program) {
		if (program.isEmpty()) {
			return false;
		}
		return program.getLast() instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& END_FLUSH.equals(head.name()) && cons.cdr() instanceof LispNil;
	}

	/**
	 * Whether a function is one of the lowered Java program's: its name has a letter the
	 * reader would have upcased. A function of the run-time library may be named by the
	 * backend where no form does, so only these are dropped.
	 */
	static boolean isJavaName(String name) {
		if (name.contains("::") || name.startsWith(":")) {
			return false;
		}
		for (int i = 0; i < name.length(); i++) {
			if (Character.isLowerCase(name.charAt(i))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The names {@link #evalDataCons} and {@link #call} know, by the precedence
	 * {@link #call} tries them in.
	 */
	private void indexCallables() {
		for (Map.Entry<String, Integer> each : OP_KINDS.entrySet()) {
			this.targets.put(each.getKey(), new Target(each.getValue(), null));
		}
		for (String name : this.predicates.keySet()) {
			callable(name, PREDICATE);
		}
		for (Map.Entry<String, Accessor> each : this.accessors.entrySet()) {
			callable(each.getKey(), each.getValue());
		}
		for (Map.Entry<String, Defun> each : this.defuns.entrySet()) {
			callable(each.getKey(), each.getValue());
		}
		for (Map.Entry<String, Struct> each : this.constructors.entrySet()) {
			callable(each.getKey(), each.getValue());
		}
	}

	private void callable(String name, Object callable) {
		Target at = this.targets.get(name);
		if (at == null) {
			this.targets.put(name, new Target(OP_CALLABLE, callable));
		}
		else if (at.callable == null) {
			this.targets.put(name, new Target(at.kind | OP_CALLABLE, callable));
		}
	}

	/** A parameter one function hands as it is to a parameter of another. */
	private record Handed(Defun from, int param, Defun to, int at) {
	}

	/**
	 * Says that a vector of the heap is filled as a run asks: each of the places given is
	 * empty where a run starts, and holds here what a run puts there the first time it
	 * calls, with the place, the one function of the program the function given names --
	 * which writes the vector there and nowhere else, is called with the place of nothing
	 * else, and makes what it puts of nothing a run changes. The walk then knows what a
	 * place holds before a run has filled it: a read of the place answers that or nil,
	 * the function filling it answers that and no instance of the place in its code that
	 * makes every one, and its write is of what is there.
	 * @param vector the vector, holding at each of the places what a run puts there
	 * @param places the places a run finds empty until it asks
	 * @param asking the function of a place answering what the vector holds there, which
	 * calls the one that fills it where it is empty
	 * @return whether the program has the two functions: nothing is said where it has not
	 */
	boolean filledAsAsked(LispArray vector, BitSet places, String asking) {
		Defun asks = this.defuns.get(asking);
		Defun fills = null;
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		if (asks != null) {
			work.push(asks.body);
		}
		while (!work.isEmpty()) {
			if (!(work.pop() instanceof LispCons cons)) {
				continue;
			}
			Defun named = cons.car() instanceof LispSymbol name ? this.defuns.get(name.name()) : null;
			if (named != null && named != asks && named != fills) {
				if (fills != null) {
					return false;
				}
				fills = named;
			}
			work.push(cons.cdr());
			work.push(cons.car());
		}
		if (fills == null || fills.params.required.isEmpty()) {
			return false;
		}
		if (vector != this.filled || this.filledData == null) {
			this.filled = vector;
			this.filledData = vector.data();
		}
		this.filledLate = places;
		this.filler = fills;
		return true;
	}

	/**
	 * What a vector of the heap holds for this walk: its own data, or what the vector
	 * held for the walk where it was lent with data of its own.
	 */
	private @Nullable LispVal[] data(LispArray array) {
		LispVal[] own = this.filledData;
		return array == this.filled && own != null ? own : array.data();
	}

	/**
	 * What the function filling the vector answers where it is called with a place: what
	 * the vector holds at each place that may be, of any place everything it holds; what
	 * its walk answered where the vector holds nothing at one.
	 */
	private Value filledAt(Value place, Value walked) {
		LispArray vector = this.filled;
		if (vector == null || walked.isBottom()) {
			return walked;
		}
		@Nullable LispVal[] data = data(vector);
		if (!place.top) {
			Value result = Value.BOTTOM;
			boolean known = true;
			for (El el : place.els) {
				if (!(el instanceof Imm imm) || !(imm.value instanceof LispInteger i)) {
					known = false;
					break;
				}
				LispVal held = i.value() >= 0 && i.value() < data.length ? data[(int) i.value()] : null;
				result = join(result, held == null || held instanceof LispNil ? walked : valueOf(held));
			}
			if (known) {
				return result;
			}
		}
		Value all = this.filledAll;
		if (all == null) {
			all = Value.BOTTOM;
			for (LispVal held : data) {
				if (held != null && !(held instanceof LispNil)) {
					all = join(all, valueOf(held));
				}
			}
			this.filledAll = all;
		}
		return all;
	}

	/**
	 * Marks the parameters whose text tells a function's walks apart: one compared by
	 * {@code equal} with a text, by {@code eql} with an integer, a character or a symbol
	 * (a case's key, through the let binding it), or handed as it is to a marked one.
	 * Which are marked decides how the calls are shared among the walks, never what a
	 * walk finds.
	 */
	private void indexTexts() {
		HashMap<Defun, List<Handed>> into = new HashMap<>();
		ArrayDeque<Defun> changed = new ArrayDeque<>();
		LispVal[] work = new LispVal[64];
		int depth = 0;
		// a reader of constants handed a name: its call is evaluated text by text
		Defun named = this.defuns.get(TEXT_NAMED);
		if (named != null && named.params.required.size() == 2) {
			markText(named, 1, changed);
		}
		for (Defun defun : this.defuns.values()) {
			if (defun.typeTest || defun.params.required.isEmpty()) {
				continue;
			}
			// the variables a let binds to a parameter as it is: a case's key among them
			HashMap<String, Integer> aliases = null;
			depth = 0;
			work[depth++] = defun.body;
			while (depth > 0) {
				LispVal form = work[--depth];
				if (!(form instanceof LispCons cons)) {
					continue;
				}
				LispVal car = cons.car();
				LispVal cdr = cons.cdr();
				if (cdr instanceof LispCons) {
					if (depth == work.length) {
						work = Arrays.copyOf(work, depth * 2);
					}
					work[depth++] = cdr;
				}
				if (car instanceof LispCons) {
					if (depth == work.length) {
						work = Arrays.copyOf(work, depth * 2);
					}
					work[depth++] = car;
				}
				if (!(car instanceof LispSymbol head)) {
					continue;
				}
				String op = head.name();
				if ("LET".equals(op) || "LET*".equals(op)) {
					if (cdr instanceof LispCons bindings) {
						for (LispVal b = bindings.car(); b instanceof LispCons c; b = c.cdr()) {
							if (c.car() instanceof LispCons pair && pair.car() instanceof LispSymbol var
									&& pair.cdr() instanceof LispCons value && value.cdr() instanceof LispNil) {
								int param = paramOf(defun, value.car(), aliases);
								if (param >= 0) {
									if (aliases == null) {
										aliases = new HashMap<>();
									}
									aliases.put(var.name(), param);
								}
							}
						}
					}
					continue;
				}
				if ("EQUAL".equals(op) || "EQL".equals(op) || "EQ".equals(op)) {
					if (cdr instanceof LispCons a && a.cdr() instanceof LispCons b && b.cdr() instanceof LispNil) {
						boolean texts = "EQUAL".equals(op);
						int param = keyLiteral(a.car(), texts) ? paramOf(defun, b.car(), aliases)
								: keyLiteral(b.car(), texts) ? paramOf(defun, a.car(), aliases) : -1;
						if (param >= 0) {
							markText(defun, param, changed);
						}
					}
					continue;
				}
				Defun callee = this.defuns.get(op);
				if (callee == null || callee.typeTest) {
					continue;
				}
				int at = 0;
				int count = callee.params.required.size();
				for (LispVal arg = cdr; arg instanceof LispCons each && at < count; arg = each.cdr(), at++) {
					int param = paramOf(defun, each.car());
					if (param >= 0) {
						into.computeIfAbsent(callee, key -> new ArrayList<>())
							.add(new Handed(defun, param, callee, at));
					}
				}
			}
		}
		while (!changed.isEmpty()) {
			Defun to = changed.pop();
			boolean[] texts = Objects.requireNonNull(to.texts);
			for (Handed handed : into.getOrDefault(to, List.of())) {
				if (texts[handed.at]) {
					markText(handed.from, handed.param, changed);
				}
			}
		}
	}

	private static void markText(Defun defun, int param, ArrayDeque<Defun> changed) {
		boolean[] texts = defun.texts;
		if (texts == null) {
			texts = new boolean[defun.params.required.size()];
			defun.texts = texts;
		}
		if (!texts[param]) {
			texts[param] = true;
			changed.add(defun);
		}
	}

	/**
	 * Whether a form is a literal a walk is told apart by where a parameter is compared
	 * with it: a text by {@code equal}; by {@code eql} an integer, a character or a
	 * symbol -- a case's key.
	 */
	private boolean keyLiteral(LispVal form, boolean texts) {
		if (texts) {
			return isText(form);
		}
		LispVal datum = form instanceof LispCons quoted && "QUOTE".equals(head(quoted))
				&& quoted.cdr() instanceof LispCons d ? d.car() : form;
		return datum instanceof LispInteger || datum instanceof LispChar
				|| datum instanceof LispSymbol symbol && (datum != form || symbol.name().startsWith(":"));
	}

	/** Whether a form is a text: a literal string, a global the start-up left one in. */
	private boolean isText(LispVal form) {
		if (form instanceof LispString) {
			return true;
		}
		Cell cell = form instanceof LispSymbol global ? this.globals.get(global.name()) : null;
		return cell != null && cell.value.only() instanceof Imm imm && imm.isText();
	}

	/** The text a form is where a walk is: a literal string, a global holding one. */
	private @Nullable Imm textOf(LispVal form, @Nullable Scope scope) {
		if (form instanceof LispString literal) {
			return text(literal);
		}
		if (!(form instanceof LispSymbol global) || Scope.var(scope, global.name()) != null) {
			return null;
		}
		Cell cell = this.globals.get(global.name());
		return cell != null && read(cell).only() instanceof Imm imm && imm.isText() ? imm : null;
	}

	/**
	 * The required parameter a form is: its name, bare or as what an {@code or} begins
	 * with (the test that it is not null); -1 for none.
	 */
	private static int paramOf(Defun defun, LispVal form) {
		LispVal at = subjectOf(form);
		return at instanceof LispSymbol name ? defun.params.required.indexOf(name.name()) : -1;
	}

	/** {@link #paramOf}, or the parameter a variable a let bound to one is. */
	private static int paramOf(Defun defun, LispVal form, @Nullable Map<String, Integer> aliases) {
		int param = paramOf(defun, form);
		if (param < 0 && aliases != null && subjectOf(form) instanceof LispSymbol name) {
			Integer alias = aliases.get(name.name());
			return alias == null ? -1 : alias;
		}
		return param;
	}

	/** The form whose value a form answers where that is not nil. */
	private static LispVal subjectOf(LispVal form) {
		LispVal at = form;
		for (int depth = 0; depth < 4 && at instanceof LispCons cons; depth++) {
			String op = head(cons);
			if ("THE".equals(op) && cons.cdr() instanceof LispCons type && type.cdr() instanceof LispCons value) {
				at = value.car();
			}
			else if ("OR".equals(op) && cons.cdr() instanceof LispCons first) {
				at = first.car();
			}
			else {
				break;
			}
		}
		return at;
	}

	private static @Nullable String head(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head ? head.name() : null;
	}

	private static boolean isSymbol(LispVal form) {
		return form instanceof LispSymbol;
	}

	private void indexStructs(LispVal form) {
		String op = head(form);
		if (op == null) {
			return;
		}
		LispCons cons = (LispCons) form;
		if ("DEFSTRUCT".equals(op)) {
			indexStruct(cons);
		}
		else if ("%STRUCT-DEFINITION".equals(op) && cons.cdr() instanceof LispCons defined
				&& "DEFSTRUCT".equals(head(defined.car()))) {
			// a structure whose functions the program already holds: its layout
			indexStruct((LispCons) defined.car());
		}
		else if ("PROGN".equals(op)) {
			for (LispVal item = cons.cdr(); item instanceof LispCons c; item = c.cdr()) {
				indexStructs(c.car());
			}
		}
	}

	private void index(LispVal form) {
		String op = head(form);
		if (op == null) {
			return;
		}
		LispCons cons = (LispCons) form;
		switch (op) {
			case "DEFUN", "RONTOLISP:ASYNC-DEFUN" -> {
				if (cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
						&& rest.cdr() instanceof LispCons list && !this.defuns.containsKey(name.name())) {
					Defun defun = new Defun(name.name(), cons, params(list.car(), list.cdr()), list.cdr());
					defun.async = !"DEFUN".equals(op);
					this.defuns.put(name.name(), defun);
					indexDefun(defun);
				}
			}
			case "DEFVAR", "DEFPARAMETER", "DEFCONSTANT" -> {
				if (cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
					this.globalNames.add(name.name());
					if ("DEFCONSTANT".equals(op) && rest.cdr() instanceof LispCons value) {
						Cell cell = new Cell();
						cell.value = constantValue(value.car());
						this.globals.put(name.name(), cell);
					}
				}
			}
			case "RONTOLISP:WASM-EXPORT" -> {
				if (cons.cdr() instanceof LispCons rest && designator(rest.car()) instanceof String name) {
					this.exports.add(name);
				}
			}
			case "PROGN" -> {
				for (LispVal item = cons.cdr(); item instanceof LispCons c; item = c.cdr()) {
					index(c.car());
				}
			}
			case "DEFMETHOD", "DEFCLASS", "DEFINE-CONDITION", "DEFGENERIC" -> this.alwaysRun.add(cons);
			default -> {
			}
		}
	}

	// --- what a parameter is declared
	// -----------------------------------------------------------

	/** What a parameter declared a {@code String} is: null or a string. */
	private static final Object A_STRING = new Object();

	/** The functions named by a signature, until {@link #declare} has read it. */
	private final List<Defun> signed = new ArrayList<>();

	/**
	 * Reads what a Java method's parameters are declared off its name, which spells the
	 * erasure of each ({@code JavaClass.Method.signature}). What such a method is given
	 * is null or of that type: the language tests a value where it is cast, a JDK's
	 * bridge method and the arm of a call through an interface what they hand on, and a
	 * value read through a type argument is trusted -- another one gets there through an
	 * unchecked cast alone, where the language throws a {@code ClassCastException}. Told
	 * are a string, a class whose instances are a structure's, an interface a test is of;
	 * not {@code Object}, an array, a class whose values are no instances (the boxes, the
	 * string builders), an exception, which is known by its class, nor a name whose
	 * parameters are not those of its function (a constructor's captured variables).
	 * Every caller is the Java program's or its run time's: a program Common Lisp enters,
	 * which hands such a function a Lisp list where it takes a {@code List}, has no Java
	 * entry form and is declined before the fold.
	 */
	private void declare() {
		for (Defun defun : this.signed) {
			String name = defun.name;
			int open = name.indexOf('(');
			int close = name.lastIndexOf(')');
			if (close < open || close != name.length() - 1 && !name.endsWith(")%v")) {
				continue;
			}
			String list = name.substring(open + 1, close);
			String[] types = list.isEmpty() ? new String[0] : list.split(",");
			List<String> required = defun.params.required;
			int first = required.size() - types.length;
			if (first != 0 && !(first == 1 && ("this".equals(required.get(0)) || name.endsWith(")%v")))) {
				continue;
			}
			for (int i = 0; i < types.length; i++) {
				Object type = declared(types[i]);
				if (type != null) {
					if (defun.declared == null) {
						defun.declared = new Object[required.size()];
					}
					defun.declared[first + i] = type;
				}
			}
		}
		this.signed.clear();
	}

	private @Nullable Object declared(String type) {
		if (type.equals("String")) {
			return A_STRING;
		}
		// a signature spells a class as the prefix of its fields' accessors does
		Struct struct = this.owners.get(type + ".");
		if (struct != null) {
			for (Struct at = struct; at != null; at = at.parent) {
				if (at.classed || "java.lang.Throwable".equals(at.name)) {
					return null;
				}
			}
			return "java.lang.Object".equals(struct.name) || "java.lang.Number".equals(struct.name) ? null : struct;
		}
		Defun test = this.defuns.get(type + "%is");
		return test != null && test.typeTest ? test : null;
	}

	/** The arguments of a call, each null or of the type its parameter is declared. */
	private List<Value> declared(Defun defun, List<Value> args) {
		@Nullable Object[] types = defun.declared;
		if (types == null) {
			return args;
		}
		List<Value> out = args;
		for (int i = 0; i < types.length && i < args.size(); i++) {
			Object type = types[i];
			Value given = args.get(i);
			Value told = type == null ? given : ofDeclared(type, given);
			if (!told.same(given)) {
				if (out == args) {
					out = new ArrayList<>(args);
				}
				out.set(i, told);
			}
		}
		return out;
	}

	/**
	 * Of a value, what a parameter declared a type takes: null and what is of the type.
	 */
	private Value ofDeclared(Object type, Value value) {
		if (value.top) {
			if (type == A_STRING) {
				return OTHER_OR_NIL;
			}
			Value whole = type instanceof Struct struct ? read(value.handed ? struct.handing : struct.existing)
					: passingTop((Defun) type, value.handed);
			if (whole.top) {
				return value;
			}
			whole = listed(whole, NIL);
			if (value.els.length > 0) {
				// and of the instances a value handed out keeps apart, those of the type
				whole = listed(whole, ofDeclared(type, apart(value)));
			}
			return whole.top ? value : whole;
		}
		int kept = 0;
		El[] out = null;
		for (int i = 0; i < value.els.length; i++) {
			El el = value.els[i];
			boolean passes;
			if (el == NIL_EL) {
				passes = true;
			}
			else if (type == A_STRING) {
				passes = el == OTHER_EL || el instanceof Imm imm && imm.isText();
			}
			else if (type instanceof Struct struct) {
				Struct of = classOf(el);
				passes = of != null && of.isA(struct);
			}
			else {
				passes = !Boolean.FALSE.equals(passesDefun((Defun) type, el));
			}
			if (passes) {
				if (out != null) {
					out[kept] = el;
				}
				kept++;
			}
			else if (out == null) {
				out = new El[value.els.length];
				System.arraycopy(value.els, 0, out, 0, i);
			}
		}
		if (out == null) {
			return value;
		}
		return kept == 0 ? Value.BOTTOM : new Value(Arrays.copyOf(out, kept), false);
	}

	/** What a function is to the walk, by its name and its body's shape. */
	private void indexDefun(Defun defun) {
		defun.typeTest = isTypeTest(defun);
		if (defun.typeTest) {
			defun.opaque = true;
			defun.passing = passingTags(defun);
			return;
		}
		if (defun.params.count() == 1 && defun.params.required.size() == 1 && defun.body instanceof LispCons body
				&& body.cdr() instanceof LispNil && "%OBJ-WHICH".equals(head(body.car()))
				&& ((LispCons) body.car()).cdr() instanceof LispCons object && object.car() instanceof LispSymbol asked
				&& asked.name().equals(defun.params.required.get(0))) {
			defun.search = (LispCons) body.car();
			defun.opaque = true;
			return;
		}
		String name = defun.name;
		int paren = name.indexOf('(');
		int dot = paren < 0 ? -1 : name.lastIndexOf('.', paren);
		if (dot > 0 && !defun.params.required.isEmpty() && "this".equals(defun.params.required.get(0))) {
			defun.owner = this.owners.get(name.substring(0, dot + 1));
		}
		if (paren > 0) {
			defun.method = true;
			this.signed.add(defun);
		}
		if (name.contains(".new(")) {
			List<LispCons> makes = new ArrayList<>();
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(defun.body);
			while (!work.isEmpty() && makes.size() < 2) {
				if (work.pop() instanceof LispCons c) {
					if (c.car() instanceof LispSymbol called && this.constructors.containsKey(called.name())) {
						makes.add(c);
					}
					work.push(c.cdr());
					work.push(c.car());
				}
			}
			if (makes.size() == 1) {
				defun.allocation = makes.get(0);
				defun.allocates = this.constructors.get(((LispSymbol) makes.get(0).car()).name());
			}
		}
	}

	/** The lambda list of a function, and what its body declares of its parameters. */
	private static Params params(LispVal list, LispVal body) {
		Params params = new Params();
		int mode = 0;
		for (LispVal entry = list; entry instanceof LispCons c; entry = c.cdr()) {
			LispVal spec = c.car();
			if (spec instanceof LispSymbol symbol && symbol.name().startsWith("&")) {
				mode = switch (symbol.name()) {
					case "&OPTIONAL" -> 1;
					case "&REST", "&BODY" -> 2;
					case "&KEY" -> 3;
					case "&AUX" -> 4;
					default -> mode;
				};
				continue;
			}
			LispVal named = spec instanceof LispCons pair ? pair.car() : spec;
			String keyword = null;
			if (named instanceof LispCons keyed && keyed.car() instanceof LispSymbol k
					&& keyed.cdr() instanceof LispCons var) {
				keyword = k.name();
				named = var.car();
			}
			if (!(named instanceof LispSymbol symbol)) {
				continue;
			}
			LispVal initial = spec instanceof LispCons pair && pair.cdr() instanceof LispCons init ? init.car()
					: LispNil.INSTANCE;
			if (spec instanceof LispCons pair && pair.cdr() instanceof LispCons init
					&& init.cdr() instanceof LispCons supplied && supplied.car() instanceof LispSymbol flag) {
				params.others.add(flag.name());
			}
			switch (mode) {
				case 0 -> params.required.add(symbol.name());
				case 1 -> {
					params.optional.add(symbol.name());
					params.optionalDefaults.add(initial);
				}
				case 2 -> params.rest = symbol.name();
				case 3 -> {
					params.keys.add(symbol.name());
					params.keywords.add(keyword != null ? keyword : ":" + bare(symbol.name()));
					params.keyDefaults.add(initial);
				}
				default -> params.others.add(symbol.name());
			}
		}
		declaredData(body, params.data);
		return params;
	}

	/**
	 * The variables the declarations a body begins with say are numbers or characters.
	 */
	private static void declaredData(LispVal body, Set<String> data) {
		for (LispVal form = body; form instanceof LispCons cons && isDeclare(cons.car()); form = cons.cdr()) {
			for (LispVal spec = ((LispCons) cons.car()).cdr(); spec instanceof LispCons s; spec = s.cdr()) {
				if (s.car() instanceof LispCons declaration && declaration.car() instanceof LispSymbol kind
						&& "TYPE".equals(kind.name()) && declaration.cdr() instanceof LispCons type
						&& isDataType(type.car())) {
					for (LispVal var = type.cdr(); var instanceof LispCons v; var = v.cdr()) {
						if (v.car() instanceof LispSymbol name) {
							data.add(name.name());
						}
					}
				}
			}
		}
	}

	private static final Set<String> DATA_TYPES = Set.of("SIGNED-BYTE", "UNSIGNED-BYTE", "INTEGER", "FIXNUM",
			"DOUBLE-FLOAT", "SINGLE-FLOAT", "CHARACTER", "MOD", "BIT", "FLOAT", "SIMPLE-STRING", "STRING");

	/** Whether a type is one of numbers, characters or strings alone. */
	private static boolean isDataType(LispVal type) {
		if (type instanceof LispSymbol symbol) {
			return DATA_TYPES.contains(symbol.name());
		}
		return type instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& DATA_TYPES.contains(head.name());
	}

	private Value constantValue(LispVal form) {
		if (form instanceof LispCons quoted && quoted.car() instanceof LispSymbol q && "QUOTE".equals(q.name())
				&& quoted.cdr() instanceof LispCons datum) {
			return immediate(datum.car());
		}
		if (form instanceof LispSymbol symbol && !symbol.name().startsWith(":")) {
			return Value.TOP;
		}
		if (form instanceof LispCons) {
			return Value.TOP;
		}
		return immediate(form);
	}

	private Value immediate(LispVal form) {
		if (form instanceof LispString literal) {
			return Value.of(text(literal));
		}
		Imm imm = imm(form);
		return imm != null ? Value.of(imm) : OTHER;
	}

	/**
	 * A literal string of the program as its text. No code writes one: a write through a
	 * place holding it puts a string made there in the place, on every backend
	 * ({@code .kb/string-write-runtime.md}).
	 */
	private Imm text(LispString literal) {
		Imm known = this.texts.get(literal);
		if (known == null) {
			known = imm("n" + literal.value(), literal);
			this.texts.put(literal, known);
		}
		return known;
	}

	private @Nullable Imm imm(LispVal value) {
		if (value instanceof LispCons || value instanceof LispArray) {
			return null;
		}
		Imm known = this.immByValue.get(value);
		if (known != null) {
			return known;
		}
		Imm made = switch (value) {
			case LispNil nil -> NIL_EL;
			case LispTrue t -> T_EL;
			case LispInteger i -> imm("i" + i.value(), value);
			case LispChar c -> imm("c" + c.codePoint(), value);
			case LispSymbol s ->
				"NIL".equals(s.name()) ? NIL_EL : "T".equals(s.name()) ? T_EL : imm("s" + s.name(), value);
			default -> null;
		};
		if (made != null) {
			this.immByValue.put(value, made);
		}
		return made;
	}

	private Imm imm(String key, LispVal value) {
		Imm known = this.imms.get(key);
		if (known == null) {
			known = new Imm(this.nextId++, key, value);
			this.imms.put(key, known);
		}
		return known;
	}

	private Value integer(long value) {
		return Value.of(imm("i" + value, new LispInteger(value)));
	}

	private void indexStruct(LispCons cons) {
		if (!(cons.cdr() instanceof LispCons rest)) {
			return;
		}
		String name;
		String predicate;
		String conc;
		List<String> made = new ArrayList<>();
		boolean defaultConstructor = true;
		boolean askedDefaultConstructor = false;
		if (rest.car() instanceof LispCons spec && spec.car() instanceof LispSymbol named) {
			name = named.name();
			predicate = name + "-P";
			conc = name + "-";
			for (LispVal option = spec.cdr(); option instanceof LispCons o; option = o.cdr()) {
				if (!(o.car() instanceof LispCons opt) || !(opt.car() instanceof LispSymbol key)) {
					continue;
				}
				LispVal arg = opt.cdr() instanceof LispCons a ? a.car() : null;
				switch (key.name()) {
					case ":INCLUDE" -> {
						if (arg instanceof LispSymbol parent) {
							this.includes.put(name, parent.name());
						}
					}
					case ":PREDICATE" -> predicate = arg instanceof LispSymbol p ? p.name() : null;
					case ":CONC-NAME" -> conc = arg instanceof LispSymbol c ? c.name() : "";
					case ":CONSTRUCTOR" -> {
						if (arg == null) {
							askedDefaultConstructor = true;
						}
						else {
							defaultConstructor = false;
						}
						if (arg instanceof LispSymbol c) {
							made.add(c.name());
							if (opt.cdr() instanceof LispCons a && a.cdr() instanceof LispCons list) {
								this.positional.put(c.name(), list.car());
							}
						}
					}
					default -> {
					}
				}
			}
		}
		else if (rest.car() instanceof LispSymbol named) {
			name = named.name();
			predicate = name + "-P";
			conc = name + "-";
		}
		else {
			return;
		}
		Struct struct = this.structs.computeIfAbsent(name, Struct::new);
		if (predicate != null) {
			this.predicates.put(predicate, struct);
		}
		if (defaultConstructor || askedDefaultConstructor) {
			made.add("MAKE-" + name);
		}
		for (String constructor : made) {
			this.constructors.put(constructor, struct);
		}
		if (!conc.isEmpty()) {
			this.owners.putIfAbsent(conc, struct);
		}
		for (LispVal slot = rest.cdr(); slot instanceof LispCons c; slot = c.cdr()) {
			LispVal spec = c.car();
			LispSymbol slotName = spec instanceof LispSymbol s ? s
					: spec instanceof LispCons sc && sc.car() instanceof LispSymbol s ? s : null;
			if (slotName == null) {
				continue;
			}
			String bare = bare(slotName.name());
			this.accessors.put(conc + bare, new Accessor(bare, struct));
			struct.ownSlots.put(bare,
					spec instanceof LispCons sc && sc.cdr() instanceof LispCons def ? def.car() : LispNil.INSTANCE);
			// Slot defaults run where an instance is made, whatever made it.
			if (spec instanceof LispCons sc && sc.cdr() instanceof LispCons def && def.car() instanceof LispCons) {
				this.alwaysRun.add(new LispCons(def.car(), LispNil.INSTANCE));
			}
		}
	}

	/**
	 * After every structure is known: what each includes, its slots and their defaults.
	 */
	private void linkStructs() {
		for (Map.Entry<String, String> include : this.includes.entrySet()) {
			Struct struct = this.structs.get(include.getKey());
			Struct parent = this.structs.get(include.getValue());
			if (struct != null && parent != null) {
				struct.parent = parent;
			}
		}
		Struct throwable = this.structs.get("java.lang.Throwable");
		for (Struct struct : this.structs.values()) {
			layOut(struct, null);
			for (Struct at = struct; at != null; at = at.parent) {
				at.family.add(struct);
			}
			struct.classed = throwable != null && struct.isA(throwable);
		}
	}

	private void layOut(Struct struct, @Nullable List<String> layout) {
		List<Struct> chain = new ArrayList<>();
		for (Struct at = struct; at != null && !chain.contains(at); at = at.parent) {
			chain.add(at);
		}
		LinkedHashMap<String, Value> slots = new LinkedHashMap<>();
		for (int i = chain.size() - 1; i >= 0; i--) {
			for (Map.Entry<String, LispVal> slot : chain.get(i).ownSlots.entrySet()) {
				slots.put(slot.getKey(), slotDefault(slot.getValue()));
			}
		}
		if (layout != null) {
			// the heap's instances say where each slot is
			LinkedHashMap<String, Value> ordered = new LinkedHashMap<>();
			for (String slot : layout) {
				ordered.put(slot, slots.getOrDefault(slot, Value.TOP));
			}
			slots = ordered;
		}
		struct.slots = slots.keySet().toArray(String[]::new);
		struct.defaults = slots.values().toArray(Value[]::new);
		struct.slotIndex.clear();
		for (int i = 0; i < struct.slots.length; i++) {
			struct.slotIndex.put(struct.slots[i], i);
		}
	}

	/** A slot's default where an instance is made: its form's value, if a constant. */
	private Value slotDefault(LispVal form) {
		if (form instanceof LispCons quoted && quoted.car() instanceof LispSymbol q && "QUOTE".equals(q.name())
				&& quoted.cdr() instanceof LispCons datum) {
			return immediate(datum.car());
		}
		if (form instanceof LispCons) {
			return Value.TOP;
		}
		if (form instanceof LispSymbol symbol && !symbol.name().startsWith(":") && !"NIL".equals(symbol.name())
				&& !"T".equals(symbol.name())) {
			return Value.TOP;
		}
		return immediate(form);
	}

	/**
	 * The structure of one of the heap's instances: the program's, or one made of its
	 * layout.
	 */
	private Struct structOf(LispInstance instance) {
		String name = structureOf(instance.layout().tag());
		Struct struct = this.structs.get(name);
		if (struct == null) {
			struct = this.structs.get(bare(name));
		}
		List<String> layout = instance.layout().slotNames();
		if (struct == null) {
			struct = new Struct(name);
			struct.family.add(struct);
			this.structs.put(name, struct);
			layOut(struct, layout);
		}
		else if (struct.instances.isEmpty() && !layout.equals(Arrays.asList(struct.slots))) {
			layOut(struct, layout);
		}
		return struct;
	}

	private static String bare(String name) {
		int at = name.lastIndexOf(':');
		return at >= 0 ? name.substring(at + 1) : name;
	}

	/**
	 * Whether a function's body tests its one parameter's type and nothing else
	 * ({@code C%is} and its kin): a call of it is decided element by element, a test's
	 * answer. A body whose answer may be the parameter itself is none: a method answering
	 * its object (an iterator's {@code iterator()} that is its own iterable) decided as a
	 * boolean would cut what the object it answers reaches.
	 */
	private boolean isTypeTest(Defun defun) {
		if (defun.params.count() != 1 || defun.params.required.size() != 1 || defun.params.rest != null
				|| !(defun.body instanceof LispCons body) || !(body.cdr() instanceof LispNil)) {
			return false;
		}
		return typeTestForm(body.car(), Set.of(defun.params.required.get(0)), Set.of(), true, 0);
	}

	/**
	 * Whether a form tests no more than the type of what {@code subjects} hold: the forms
	 * {@link #isTypeTest} takes. Where its value is the answer ({@code answer}) a subject
	 * is not one, a local bound to an answer ({@code answers}) is: {@code or}'s value is
	 * an argument's, {@code and}'s its last's, {@code if}'s an arm's. Nor is what
	 * {@code %obj-which} answers of several lists, which one it is.
	 */
	private boolean typeTestForm(LispVal form, Set<String> subjects, Set<String> answers, boolean answer, int depth) {
		if (depth > 64) {
			return false;
		}
		if (form instanceof LispNil || form instanceof LispTrue) {
			return true;
		}
		if (form instanceof LispSymbol symbol) {
			return answers.contains(symbol.name()) || !answer && subjects.contains(symbol.name());
		}
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		List<LispVal> args = cons.cdr() instanceof LispCons a ? a.toList() : List.of();
		String op = head.name();
		return switch (op) {
			case "NOT", "NULL" -> args.stream().allMatch(arg -> typeTestForm(arg, subjects, answers, false, depth + 1));
			case "OR" -> args.stream().allMatch(arg -> typeTestForm(arg, subjects, answers, answer, depth + 1));
			case "IF", "AND" -> {
				for (int i = 0; i < args.size(); i++) {
					boolean answered = answer && ("IF".equals(op) ? i > 0 : i == args.size() - 1);
					if (!typeTestForm(args.get(i), subjects, answers, answered, depth + 1)) {
						yield false;
					}
				}
				yield true;
			}
			case "LET" -> {
				if (args.size() != 2 || !(args.get(0) instanceof LispCons bindings)) {
					yield false;
				}
				Set<String> innerSubjects = new HashSet<>(subjects);
				Set<String> innerAnswers = new HashSet<>(answers);
				for (LispVal b : bindings.toList()) {
					if (!(b instanceof LispCons pair) || !(pair.car() instanceof LispSymbol v)
							|| !(pair.cdr() instanceof LispCons init)) {
						yield false;
					}
					if (typeTestForm(init.car(), subjects, answers, true, depth + 1)) {
						innerAnswers.add(v.name());
						innerSubjects.remove(v.name());
					}
					else if (typeTestForm(init.car(), subjects, answers, false, depth + 1)) {
						innerSubjects.add(v.name());
						innerAnswers.remove(v.name());
					}
					else {
						yield false;
					}
				}
				yield typeTestForm(args.get(1), innerSubjects, innerAnswers, answer, depth + 1);
			}
			case "%OBJ-WHICH",
					"%OBJ-IS" ->
				args.size() >= 2 && !(answer && args.size() > 2) && args.get(0) instanceof LispSymbol s
						&& (subjects.contains(s.name()) || answers.contains(s.name()))
						&& args.subList(1, args.size()).stream().allMatch(LispCons.class::isInstance);
			default -> (this.predicates.containsKey(op) || TYPE_PREDICATES.contains(op)) && args.size() == 1
					&& args.get(0) instanceof LispSymbol s
					&& (subjects.contains(s.name()) || answers.contains(s.name()));
		};
	}

	/**
	 * The tags that pass a test whose body is
	 * {@code (if (%obj-which o '(tag ..)) t nil)}, or null for another shape.
	 */
	private static @Nullable Set<String> passingTags(Defun defun) {
		LispVal form = ((LispCons) defun.body).car();
		if (!"IF".equals(head(form)) || !(((LispCons) form).cdr() instanceof LispCons test)
				|| !"%OBJ-WHICH".equals(head(test.car())) || !(test.cdr() instanceof LispCons then)
				|| !(then.car() instanceof LispTrue) || !(then.cdr() instanceof LispCons otherwise)
				|| !(otherwise.car() instanceof LispNil) || !(otherwise.cdr() instanceof LispNil)) {
			return null;
		}
		LispCons which = (LispCons) test.car();
		if (!(which.cdr() instanceof LispCons object) || !(object.cdr() instanceof LispCons lists)
				|| !(lists.cdr() instanceof LispNil) || !(lists.car() instanceof LispCons quoted)
				|| !"QUOTE".equals(head(quoted)) || !(quoted.cdr() instanceof LispCons datum)) {
			return null;
		}
		Set<String> tags = new HashSet<>();
		for (LispVal tag = datum.car(); tag instanceof LispCons t; tag = t.cdr()) {
			if (!(t.car() instanceof LispSymbol named)) {
				return null;
			}
			tags.add(structureOf(named.name()));
		}
		return tags;
	}

	/** The built-in tests of a type no structure's instance passes. */
	private static final Set<String> TYPE_PREDICATES = Set.of("SIMPLE-STRING-P", "STRINGP", "INTEGERP", "FLOATP",
			"CHARACTERP", "NUMBERP", "SYMBOLP", "CONSP", "LISTP", "VECTORP", "ARRAYP", "SIMPLE-VECTOR-P", "KEYWORDP",
			"HASH-TABLE-P", "RATIONALP", "REALP", "FUNCTIONP", "ATOM");

	// --- values of the heap
	// --------------------------------------------------------------

	private Ref ref(LispVal object) {
		Ref known = this.refs.get(object);
		if (known == null) {
			Struct struct = object instanceof LispInstance instance ? structOf(instance) : null;
			known = new Ref(this.nextId++, object, struct);
			this.refs.put(object, known);
			if (struct != null) {
				known.group = groupOf(object, struct);
			}
		}
		return known;
	}

	/** What a value of the heap, or a constant of the code, is to the walk. */
	private Value valueOf(LispVal value) {
		Imm imm = imm(value);
		if (imm != null) {
			return Value.of(imm);
		}
		switch (value) {
			case LispInstance instance -> {
				if (!instance.layout().tag().startsWith(STRUCT_PREFIX)) {
					traceTop("an instance of the heap tagged " + instance.layout().tag());
					return Value.TOP;
				}
				return Value.of(ref(value));
			}
			case LispCons cons -> {
				return Value.of(ref(value));
			}
			case LispHashTable table -> {
				return Value.of(ref(value));
			}
			case LispArray array -> {
				if (array.elementTypeCode() != am.ik.rontolisp.ArrayElementTypes.T) {
					return OTHER;
				}
				if (array.displacedTo() != null || array.dimensions().length != 1) {
					traceTop("an array of the heap that is no simple vector");
					return Value.TOP;
				}
				return Value.of(ref(value));
			}
			case LispLambda function -> {
				if (function.name() == null) {
					return Value.of(ref(value));
				}
				Defun defun = this.defuns.get(function.name());
				return defun != null ? Value.of(fn(defun)) : Value.of(BUILTIN_EL);
			}
			case LispFunction function -> {
				Defun defun = this.defuns.get(function.name());
				return defun != null ? Value.of(fn(defun)) : Value.of(BUILTIN_EL);
			}
			case LispString string -> {
				// a string the start-up made may be written; a literal it kept is not
				return string.sourceLiteral() ? Value.of(text(string)) : OTHER;
			}
			case am.ik.rontolisp.LispBigInteger number -> {
				return OTHER;
			}
			case am.ik.rontolisp.LispRatio number -> {
				return OTHER;
			}
			case am.ik.rontolisp.LispDouble number -> {
				return OTHER;
			}
			case am.ik.rontolisp.LispComplex number -> {
				return OTHER;
			}
			case am.ik.rontolisp.LispFloatArray numbers -> {
				return OTHER;
			}
			case am.ik.rontolisp.LispIntVector numbers -> {
				return OTHER;
			}
			case am.ik.rontolisp.LispStream stream -> {
				return OTHER;
			}
			default -> {
				traceTop("a value of the heap: " + value.getClass().getSimpleName());
				return Value.TOP;
			}
		}
	}

	private Fn fn(Defun defun) {
		Fn fn = defun.fn;
		if (fn == null) {
			fn = new Fn(this.nextId++, defun);
			defun.fn = fn;
		}
		return fn;
	}

	private AnyOf anyOf(Struct struct) {
		AnyOf any = struct.any;
		if (any == null) {
			any = new AnyOf(this.nextId++, struct, false);
			struct.any = any;
		}
		return any;
	}

	/** Any instance of exactly a structure that was handed out. */
	private AnyOf handedOf(Struct struct) {
		AnyOf any = struct.anyHanded;
		if (any == null) {
			any = new AnyOf(this.nextId++, struct, true);
			struct.anyHanded = any;
		}
		return any;
	}

	private Ctx ctx(Object[] atoms) {
		if (atoms.length == 0) {
			return Ctx.EMPTY;
		}
		Ctx made = new Ctx(atoms);
		Ctx known = this.ctxs.putIfAbsent(made, made);
		return known != null ? known : made;
	}

	/**
	 * The receivers behind what a walk of this element makes: itself, then those behind
	 * it.
	 */
	private Ctx ctxOf(El key) {
		if (DEPTH == 0) {
			return Ctx.EMPTY;
		}
		Object first;
		Ctx behind = Ctx.EMPTY;
		switch (key) {
			case Ref ref -> first = ref.object;
			case New made -> {
				first = made.site;
				behind = made.ctx;
			}
			case Made made -> {
				first = made.site;
				behind = made.ctx;
			}
			default -> first = key;
		}
		int kept = Math.min(behind.atoms.length, DEPTH - 1);
		Object[] atoms = new Object[1 + kept];
		atoms[0] = first;
		System.arraycopy(behind.atoms, 0, atoms, 1, kept);
		return ctx(atoms);
	}

	/**
	 * What an instance a constructor makes is of, in the fine walk: the one instance the
	 * constructor is given first -- the map of a view of it, the view of its iterator,
	 * the iterator of the entry it gives. The receivers behind a place are
	 * {@link #DEPTH}: past as many views of one another, those of two maps are one, which
	 * gives out what either holds. One of an instance its own place made, itself or
	 * behind others it is of, is told apart by the receivers alone: so the instances have
	 * an end.
	 * @param site the place that makes it
	 * @param args what the constructor is given
	 * @return the instance, or {@code null} for none
	 */
	private @Nullable El ofWhat(LispCons site, List<Value> args) {
		if (!this.fine || args.isEmpty() || args.get(0).top) {
			return null;
		}
		El[] first = args.get(0).els;
		// nil beside it is what the slot it is read from holds before it is set
		El of = first.length == 1 ? first[0] : first.length == 2 && first[0] == NIL_EL ? first[1] : null;
		boolean one = of instanceof New made ? made.ctx != Ctx.PLACE : of instanceof Ref ref && ref.struct != null;
		if (!one) {
			return null;
		}
		for (El behind = of; behind instanceof New made; behind = made.of) {
			if (made.site == site) {
				return null;
			}
		}
		return of;
	}

	private New newAt(Struct struct, LispCons site, Ctx ctx, @Nullable El of) {
		HashMap<NewKey, New> at = this.news.computeIfAbsent(site, key -> new HashMap<>());
		NewKey key = new NewKey(ctx, struct, of);
		New known = at.get(key);
		if (known == null) {
			known = new New(this.nextId++, struct, site, ctx, of);
			at.put(key, known);
			struct.made++;
			Place place = this.places.computeIfAbsent(site, key2 -> new HashMap<>())
				.computeIfAbsent(struct, key2 -> new Place());
			known.place = place;
			place.each.add(known);
			if (place.standing != null) {
				// the one standing for every instance of the place may be this one: what
				// was written through it is this one's, and so is its being handed out
				Value[] through = place.through;
				if (through != null) {
					for (int i = 0; i < through.length; i++) {
						if (!through[i].isBottom()) {
							writeOwn(cell(known, i), known.handed, struct, i, through[i]);
						}
					}
				}
				if (place.handed) {
					handOutInstance(known, struct);
				}
			}
		}
		return known;
	}

	/**
	 * Whether an instance holds what calling through it calls: a structure of one slot,
	 * which holds a function -- a lambda's object of a Java program.
	 */
	private static boolean holdsCode(New made) {
		Cell held = made.struct.slots.length == 1 ? made.cells[0] : null;
		if (held == null) {
			return false;
		}
		for (El el : held.value.els) {
			if (el instanceof Lam || el instanceof Fn || el instanceof Ref ref && ref.isFunction()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The instance standing for every instance of a structure the place of this one
	 * makes.
	 */
	private New standing(New made) {
		Place place = Objects.requireNonNull(made.place);
		New standing = place.standing;
		if (standing == null) {
			standing = new New(this.nextId++, made.struct, made.site, Ctx.PLACE, null);
			standing.place = place;
			place.standing = standing;
		}
		return standing;
	}

	private Made madeAt(LispCons site, Ctx ctx, int kind) {
		LinkedHashMap<Ctx, Made> at = this.mades.computeIfAbsent(site, key -> new LinkedHashMap<>());
		Made known = at.get(ctx);
		if (known == null) {
			known = new Made(this.nextId++, site, ctx, kind);
			Made wide = ctx == Ctx.EMPTY ? null : at.get(Ctx.EMPTY);
			if (wide != null && wide.through != null) {
				known.held.value = wide.through[0];
				known.keys.value = wide.through[1];
				known.tails.value = wide.through[2];
			}
			if (wide != null && wide.escaped) {
				// the one standing for every container of the place was handed out: this
				// may be the one; what it holds was handed out with it (through)
				known.escaped = true;
			}
			at.put(ctx, known);
		}
		return known;
	}

	/**
	 * The receivers behind a container the walk under way makes: a walk for no receiver
	 * in particular makes one more container of the place, not the one standing for each.
	 */
	private Ctx makingCtx() {
		return this.current.ctx == Ctx.EMPTY ? Ctx.WILD : this.current.ctx;
	}

	private static boolean isNil(Value value) {
		return !value.top && value.els.length == 1 && value.els[0] == NIL_EL;
	}

	private static boolean isNotNil(Value value) {
		return !value.top && value.els.length > 0 && value.els[0] != NIL_EL;
	}

	private static boolean hasNil(Value value) {
		return value.top || value.els.length > 0 && value.els[0] == NIL_EL;
	}

	/** A value but nil: what a test that passed leaves of it. */
	private static Value notNil(Value value) {
		if (value.top || value.els.length == 0 || value.els[0] != NIL_EL) {
			return value;
		}
		return value.els.length == 1 ? Value.BOTTOM
				: new Value(Arrays.copyOfRange(value.els, 1, value.els.length), false);
	}

	private static @Nullable LispVal constant(Value value) {
		return !value.top && value.els.length == 1 && value.els[0] instanceof Imm imm ? imm.value : null;
	}

	private Value join(Value a, Value b) {
		this.joins++;
		if (a == b || b.isBottom()) {
			return a;
		}
		if (a.isBottom()) {
			return b;
		}
		if (a.top || b.top) {
			if (a == Value.TOP || b == Value.TOP || this.listing > 0) {
				// with anything, a value is handed out: that may go where only what was
				// handed out comes back from -- a container handed out, code the walk
				// does not see -- and what it stands for must be there to be read; a
				// list of classes past what a value keeps says nothing (listing)
				handOut(a);
				handOut(b);
				return a == Value.TOP || b == Value.TOP ? Value.TOP : Value.ESCAPED;
			}
			return handedJoin(a, b);
		}
		El[] x = a.els;
		El[] y = b.els;
		if (y.length == 1 && a.has(y[0])) {
			return a;
		}
		if (x.length == 1 && b.has(x[0])) {
			return b;
		}
		El[] out = union(x, y);
		if (out == x) {
			return a;
		}
		if (out == y) {
			return b;
		}
		return widened(out);
	}

	/**
	 * Two sets of elements, each in the order of their ids, as one: one of the two where
	 * it holds the other.
	 */
	private static El[] union(El[] x, El[] y) {
		if (x.length == 0) {
			return y;
		}
		if (y.length == 0) {
			return x;
		}
		if (x[x.length - 1].id < y[0].id) {
			El[] out = new El[x.length + y.length];
			System.arraycopy(x, 0, out, 0, x.length);
			System.arraycopy(y, 0, out, x.length, y.length);
			return out;
		}
		if (y[y.length - 1].id < x[0].id) {
			El[] out = new El[x.length + y.length];
			System.arraycopy(y, 0, out, 0, y.length);
			System.arraycopy(x, 0, out, y.length, x.length);
			return out;
		}
		El[] out = new El[x.length + y.length];
		int i = 0;
		int j = 0;
		int n = 0;
		while (i < x.length && j < y.length) {
			int order = x[i].id - y[j].id;
			if (order == 0) {
				out[n++] = x[i];
				i++;
				j++;
			}
			else if (order < 0) {
				out[n++] = x[i++];
			}
			else {
				out[n++] = y[j++];
			}
		}
		if (i < x.length) {
			int rest = x.length - i;
			System.arraycopy(x, i, out, n, rest);
			n += rest;
		}
		if (j < y.length) {
			int rest = y.length - j;
			System.arraycopy(y, j, out, n, rest);
			n += rest;
		}
		if (n == x.length) {
			return x;
		}
		if (n == y.length) {
			return y;
		}
		return n == out.length ? out : Arrays.copyOf(out, n);
	}

	/**
	 * A join with what was handed out ({@code .kb/startup-image.md}, "The fold"): any
	 * instance of a class either side holds, of which none was handed out, stays apart
	 * beside it, so that who reads the value finds the class without its being handed out
	 * whole -- what a write through the value reaches, what a method called on it runs,
	 * are those instances' own; the rest is handed out, as before. Code the walk does not
	 * see finds such an instance only where it is handed to it: a container handed out
	 * hands out what is put in it ({@link #writeMade}, {@link #writeElement}), so does a
	 * call of it. A class kept so stands for each of its instances: one known apart
	 * joined with it is not handed out.
	 */
	private Value handedJoin(Value a, Value b) {
		boolean anyApart = false;
		for (El el : a.els) {
			if (apart(el)) {
				anyApart = true;
				break;
			}
		}
		if (!anyApart) {
			for (El el : b.els) {
				if (apart(el)) {
					anyApart = true;
					break;
				}
			}
		}
		if (!anyApart) {
			// what was handed out, and no class kept apart: every element is handed out
			El[] xs = a.els;
			El[] ys = b.els;
			int i = 0;
			int j = 0;
			while (i < xs.length && j < ys.length) {
				int order = xs[i].id - ys[j].id;
				if (order == 0) {
					handOut(xs[i++]);
					j++;
				}
				else if (order < 0) {
					handOut(xs[i++]);
				}
				else {
					handOut(ys[j++]);
				}
			}
			while (i < xs.length) {
				handOut(xs[i++]);
			}
			while (j < ys.length) {
				handOut(ys[j++]);
			}
			return Value.ESCAPED;
		}
		El[] all = union(a.els, b.els);
		El[] kept = new El[all.length];
		int n = 0;
		for (El el : all) {
			if (apart(el)) {
				kept[n++] = el;
			}
		}
		for (El el : all) {
			if (!apart(el) && !stoodFor(kept, n, el)) {
				handOut(el);
			}
		}
		if (n == 0) {
			return Value.ESCAPED;
		}
		Value wide = widened(n == all.length ? all : Arrays.copyOf(kept, n));
		if (wide.top) {
			// past what a value keeps: widened has handed them out
			return Value.ESCAPED;
		}
		if (a.top && Arrays.equals(wide.els, a.els)) {
			return a;
		}
		if (b.top && Arrays.equals(wide.els, b.els)) {
			return b;
		}
		return Value.handedOr(wide.els);
	}

	/**
	 * Whether an element joined with what was handed out stays apart beside it: any
	 * instance of a class none of which was handed out. An instance known apart is handed
	 * out ({@code .kb/startup-image.md}, "The fold": kept apart one by one, the walks
	 * churn past the budget).
	 */
	private static boolean apart(El el) {
		return el instanceof AnyOf any && !any.handed && !any.struct.allHanded;
	}

	/** Whether one of the first classes stands for an instance known apart. */
	private static boolean stoodFor(El[] classes, int count, El el) {
		Struct struct = el instanceof AnyOf ? null : classOf(el);
		if (struct != null) {
			for (int i = 0; i < count; i++) {
				if (classOf(classes[i]) == struct) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The classes a value handed out keeps apart, as a value of their own; a value that
	 * is not top as it is.
	 */
	private static Value apart(Value value) {
		if (!value.top) {
			return value;
		}
		return value.els.length == 0 ? Value.BOTTOM : new Value(value.els, false);
	}

	/**
	 * A set of elements as a value: with what another of them already stands for left
	 * out, and past what it keeps, the instances of one place holding a function as the
	 * one standing for each, then the instances of a class as the class, the closures of
	 * a form and the containers of a place as one, the integers as a number -- then
	 * anything.
	 */
	private Value widened(El[] els) {
		// the class objects the fine walk keeps apart are no instances here
		int classObjects = 0;
		if (this.fine) {
			for (El el : els) {
				if (isClassObject(el)) {
					classObjects++;
				}
				else if (el instanceof Group group && group.struct == this.classStruct) {
					// beside the group they are of, they are it
					classObjects = CLASS_OBJECTS + 1;
					break;
				}
			}
		}
		final boolean classesApart = classObjects > 0 && classObjects <= CLASS_OBJECTS;
		int instances = 0;
		int integers = 0;
		int functions = 0;
		int lams = 0;
		int mades = 0;
		int rest = 0;
		int texts = 0;
		boolean classes = false;
		boolean other = false;
		boolean data = false;
		boolean wilds = false;
		boolean handeds = false;
		boolean anyWhole = false;
		boolean madeEmpty = false;
		boolean lamWild = false;
		int standings = 0;
		int groups = 0;
		int grouped = 0;
		for (El el : els) {
			switch (el.kind) {
				case El.K_REF_INSTANCE -> {
					if (classesApart && isClassObject(el)) {
						continue;
					}
					instances++;
					if (((Ref) el).group != null) {
						grouped++;
					}
				}
				case El.K_REF_FUNCTION -> functions++;
				case El.K_REF_REST -> rest++;
				case El.K_NEW -> {
					instances++;
					if (((New) el).ctx == Ctx.PLACE) {
						standings++;
					}
				}
				case El.K_GROUP -> {
					instances++;
					groups++;
				}
				case El.K_ANY_CLASS -> {
					classes = true;
					anyWhole = true;
					rest++;
				}
				case El.K_ANY_HANDED -> {
					handeds = true;
					rest++;
				}
				case El.K_INTEGER -> integers++;
				case El.K_DATA -> {
					data = true;
					rest++;
				}
				case El.K_TEXT -> {
					data = true;
					texts++;
				}
				case El.K_LAM -> {
					functions++;
					lams++;
					boolean keyless = ((Lam) el).closure.key == null;
					wilds |= keyless;
					lamWild |= keyless;
				}
				case El.K_FN -> functions++;
				case El.K_MADE -> {
					mades++;
					rest++;
					boolean empty = ((Made) el).ctx == Ctx.EMPTY;
					wilds |= empty;
					madeEmpty |= empty;
				}
				case El.K_OTHER -> other = true;
				default -> rest++;
			}
		}
		if (!(classes && (instances > 0 || classesApart || handeds)) && !(other && (integers > 0 || data))
				&& instances <= OBJECTS && integers <= INTEGERS && texts <= TEXTS && lams <= PER_SITE
				&& mades <= PER_SITE && functions <= FUNCTIONS && rest <= ELEMENTS
				&& !(wilds && (lams > 1 || mades > 1)) && !(standings > 0 && instances > standings)
				&& !(groups > 0 && grouped > 0)) {
			return new Value(els, false);
		}
		// one copy of what the steps below change: els where nothing is replaced
		El[] kept = els;
		int count = els.length;
		boolean copied = false;
		boolean replaced = false;
		boolean ordered = true;
		// a code's count and mark hold the number of the call that set them, which a
		// call made inside this one (a closure made below can widen a value) moves on
		int call = ++this.widenings;
		if (lams > PER_SITE) {
			for (int k = 0; k < count; k++) {
				if (kept[k] instanceof Lam lam) {
					Code code = lam.closure.code;
					if (code.countedIn != call) {
						code.countedIn = call;
						code.closures = 0;
					}
					code.closures++;
				}
			}
			// all decided before the first is made: making a closure can widen a value
			boolean[] shared = new boolean[count];
			for (int k = 0; k < count; k++) {
				shared[k] = kept[k] instanceof Lam lam && lam.closure.key != null && lam.closure.code.closures > 1;
			}
			for (int k = 0; k < count; k++) {
				if (shared[k]) {
					if (!copied) {
						kept = kept.clone();
						copied = true;
					}
					kept[k] = lam(wild(((Lam) kept[k]).closure.code));
					replaced = true;
					ordered = false;
				}
			}
		}
		if (mades > PER_SITE) {
			IdentityHashMap<LispCons, Integer> counts = new IdentityHashMap<>();
			for (int k = 0; k < count; k++) {
				if (kept[k] instanceof Made made) {
					counts.merge(made.site, 1, Integer::sum);
				}
			}
			for (int k = 0; k < count; k++) {
				El el = kept[k];
				if (el instanceof Made made && made.ctx != Ctx.EMPTY && counts.getOrDefault(made.site, 0) > 1) {
					if (!copied) {
						kept = kept.clone();
						copied = true;
					}
					kept[k] = madeAt(made.site, Ctx.EMPTY, made.kind);
					replaced = true;
					ordered = false;
				}
			}
		}
		if (instances > OBJECTS) {
			// the instances of one place that hold a function as the one standing for
			// each, before their class: calling through their class calls what any of
			// its instances holds
			boolean any = false;
			for (int k = 0; k < count && !any; k++) {
				any = kept[k] instanceof New made && made.ctx != Ctx.PLACE && holdsCode(made);
			}
			if (any) {
				IdentityHashMap<Place, Integer> perPlace = new IdentityHashMap<>();
				for (int k = 0; k < count; k++) {
					if (kept[k] instanceof New made && made.ctx != Ctx.PLACE && holdsCode(made)) {
						perPlace.merge(Objects.requireNonNull(made.place), 1, Integer::sum);
					}
				}
				for (int k = 0; k < count; k++) {
					El el = kept[k];
					if (el instanceof New made && made.ctx != Ctx.PLACE && perPlace.getOrDefault(made.place, 0) > 1) {
						if (!copied) {
							kept = kept.clone();
							copied = true;
						}
						kept[k] = standing(made);
						replaced = true;
						ordered = false;
					}
				}
			}
		}
		if (standings > 0 || instances > OBJECTS) {
			// an instance of a place whose standing one is beside it is that one
			Set<Place> standing = null;
			boolean removed = false;
			if (standings > 0) {
				standing = Collections.newSetFromMap(new IdentityHashMap<>());
				for (int k = 0; k < count; k++) {
					if (kept[k] instanceof New made && made.ctx == Ctx.PLACE) {
						standing.add(made.place);
					}
				}
				for (int k = 0; k < count; k++) {
					if (kept[k] instanceof New made && made.ctx != Ctx.PLACE && standing.contains(made.place)) {
						removed = true;
						break;
					}
				}
			}
			if (removed || replaced) {
				if (!copied) {
					kept = kept.clone();
					copied = true;
				}
				int n = 0;
				IdentityHashMap<El, Boolean> seen = replaced ? new IdentityHashMap<>() : null;
				for (int k = 0; k < count; k++) {
					El el = kept[k];
					if (standing != null && el instanceof New made && made.ctx != Ctx.PLACE
							&& standing.contains(made.place)) {
						continue;
					}
					if (seen != null && seen.put(el, Boolean.TRUE) != null) {
						continue;
					}
					kept[n++] = el;
				}
				count = n;
				instances = 0;
				for (int k = 0; k < count; k++) {
					El el = kept[k];
					if (el instanceof New || el instanceof Group
							|| el instanceof Ref ref && ref.struct != null && !(classesApart && isClassObject(ref))) {
						instances++;
					}
				}
			}
		}
		if (groups > 0 || grouped > 0 && instances > OBJECTS) {
			// the instances of one group of the heap as the group, before their class; an
			// instance of a group beside it is the group
			Set<Group> present = Collections.newSetFromMap(new IdentityHashMap<>());
			IdentityHashMap<Group, Integer> perGroup = instances > OBJECTS ? new IdentityHashMap<>() : null;
			for (int k = 0; k < count; k++) {
				El el = kept[k];
				if (el instanceof Group group) {
					present.add(group);
				}
				else if (perGroup != null && el instanceof Ref ref && ref.group != null
						&& !(classesApart && isClassObject(ref))) {
					perGroup.merge(ref.group, 1, Integer::sum);
				}
			}
			if (perGroup != null) {
				for (Map.Entry<Group, Integer> each : perGroup.entrySet()) {
					if (each.getValue() > 1) {
						present.add(each.getKey());
					}
				}
			}
			if (!present.isEmpty()) {
				for (int k = 0; k < count; k++) {
					El el = kept[k];
					if (el instanceof Ref ref && ref.group != null && present.contains(ref.group)) {
						if (!copied) {
							kept = kept.clone();
							copied = true;
						}
						kept[k] = ref.group;
						replaced = true;
						ordered = false;
					}
				}
				if (replaced) {
					int n = 0;
					IdentityHashMap<El, Boolean> seen = new IdentityHashMap<>();
					for (int k = 0; k < count; k++) {
						El el = kept[k];
						if (seen.put(el, Boolean.TRUE) != null) {
							continue;
						}
						kept[n++] = el;
					}
					count = n;
					instances = 0;
					for (int k = 0; k < count; k++) {
						El el = kept[k];
						if (el instanceof New || el instanceof Group || el instanceof Ref ref && ref.struct != null
								&& !(classesApart && isClassObject(ref))) {
							instances++;
						}
					}
				}
			}
		}
		if (instances > OBJECTS) {
			LinkedHashMap<Struct, Integer> counts = new LinkedHashMap<>();
			for (int k = 0; k < count; k++) {
				El el = kept[k];
				Struct struct = classOf(el);
				if (struct != null && !(el instanceof AnyOf) && !(classesApart && isClassObject(el))) {
					counts.merge(struct, 1, Integer::sum);
				}
			}
			List<Struct> order = new ArrayList<>(counts.keySet());
			order.sort((p, q) -> {
				int more = counts.getOrDefault(q, 0) - counts.getOrDefault(p, 0);
				return more != 0 ? more : p.name.compareTo(q.name);
			});
			Set<Struct> collapsed = new HashSet<>();
			int left = instances;
			for (Struct struct : order) {
				if (left <= OBJECTS) {
					break;
				}
				collapsed.add(struct);
				left -= counts.getOrDefault(struct, 0);
			}
			if (!collapsed.isEmpty()) {
				for (int k = 0; k < count; k++) {
					El el = kept[k];
					Struct struct = classOf(el);
					if (struct != null && !(el instanceof AnyOf) && collapsed.contains(struct)) {
						if (!copied) {
							kept = kept.clone();
							copied = true;
						}
						kept[k] = anyOf(struct);
						replaced = true;
						ordered = false;
					}
				}
			}
		}
		// the closures of a form and the containers of a place known as one stand for
		// each
		int mark = ++this.widenings;
		IdentityHashMap<LispCons, Boolean> placesAsOne = null;
		if (anyWhole || madeEmpty || lamWild) {
			for (int k = 0; k < count; k++) {
				El el = kept[k];
				int kind = el.kind;
				if (kind == El.K_ANY_CLASS) {
					((AnyOf) el).struct.wholeIn = mark;
				}
				else if (kind == El.K_MADE) {
					Made made = (Made) el;
					if (made.ctx == Ctx.EMPTY) {
						if (placesAsOne == null) {
							placesAsOne = new IdentityHashMap<>();
						}
						placesAsOne.put(made.site, Boolean.TRUE);
					}
				}
				else if (kind == El.K_LAM) {
					Lam lam = (Lam) el;
					if (lam.closure.key == null) {
						lam.closure.code.oneIn = mark;
					}
				}
			}
		}
		boolean number = other || integers > INTEGERS || texts > TEXTS;
		El[] out = new El[count + (number && !other ? 1 : 0)];
		int n = 0;
		int counted = 0;
		int called = 0;
		for (int k = 0; k < count; k++) {
			El el = kept[k];
			int kind = el.kind;
			if (anyWhole && kind != El.K_ANY_CLASS) {
				Struct struct = el.elStruct;
				if (struct != null && struct.wholeIn == mark) {
					continue;
				}
			}
			if (madeEmpty && kind == El.K_MADE && ((Made) el).ctx != Ctx.EMPTY && placesAsOne != null
					&& placesAsOne.containsKey(((Made) el).site)
					|| lamWild && kind == El.K_LAM && ((Lam) el).closure.key != null
							&& ((Lam) el).closure.code.oneIn == mark) {
				continue;
			}
			if (number && (kind == El.K_INTEGER || kind == El.K_DATA || kind == El.K_TEXT)) {
				continue;
			}
			out[n++] = el;
			if (kind == El.K_FN || kind == El.K_LAM || kind == El.K_REF_FUNCTION) {
				called++;
			}
			else if (kind != El.K_INTEGER && kind != El.K_DATA && kind != El.K_TEXT && kind != El.K_REF_INSTANCE
					&& kind != El.K_NEW && kind != El.K_GROUP) {
				counted++;
			}
		}
		if (number && !other) {
			if (ordered) {
				int low = 0;
				int high = n;
				while (low < high) {
					int middle = (low + high) >>> 1;
					if (out[middle].id < OTHER_EL.id) {
						low = middle + 1;
					}
					else {
						high = middle;
					}
				}
				System.arraycopy(out, low, out, low + 1, n - low);
				out[low] = OTHER_EL;
			}
			else {
				out[n] = OTHER_EL;
			}
			n++;
			counted++;
		}
		int m = n;
		if (!ordered) {
			Arrays.sort(out, 0, n, (p, q) -> p.id - q.id);
			m = 0;
			counted = 0;
			called = 0;
			for (int k = 0; k < n; k++) {
				El el = out[k];
				if (m > 0 && out[m - 1] == el) {
					continue;
				}
				out[m++] = el;
				int kind = el.kind;
				if (kind == El.K_FN || kind == El.K_LAM || kind == El.K_REF_FUNCTION) {
					called++;
				}
				else if (kind != El.K_INTEGER && kind != El.K_DATA && kind != El.K_TEXT && kind != El.K_REF_INSTANCE
						&& kind != El.K_NEW && kind != El.K_GROUP) {
					counted++;
				}
			}
		}
		if (this.listing > 0 && (called > FUNCTIONS || counted > ELEMENTS + 1)) {
			// a list of classes past what a value keeps: who reads it keeps what it asked
			// of
			return Value.ESCAPED;
		}
		if (called > FUNCTIONS || counted > ELEMENTS + 1) {
			// past what a value keeps, its elements are handed out
			note("a value past what it keeps");
			for (int i = 0; i < m; i++) {
				handOut(out[i]);
			}
			return Value.ESCAPED;
		}
		return new Value(m == out.length ? out : Arrays.copyOf(out, m), false);
	}

	/** Whether an element is a class object of the heap. */
	private boolean isClassObject(El el) {
		return el instanceof Ref ref && ref.struct != null && ref.struct == this.classStruct;
	}

	private static @Nullable Struct classOf(El el) {
		return el.elStruct;
	}

	/** The calls of {@link #widened} past its first test, which the codes' marks name. */
	private int widenings;

	private void note(String what) {
		if (STATS) {
			this.unknowns.computeIfAbsent(what, key -> new int[1])[0]++;
		}
	}

	// --- cells
	// --------------------------------------------------------------------------

	private Value read(Cell cell) {
		Readers readers = cell.readers;
		if (readers == null) {
			readers = new Readers();
			cell.readers = readers;
		}
		readers.add(this.current);
		return cell.value;
	}

	/**
	 * What a cell holds comes to hold a value too, its readers walked again. A cell a
	 * walk may find is written here alone: a join hands out, and an instance handed out
	 * is written to what those handed out hold -- the very cell, where a slot of the
	 * class holds one of it --, which a join made before that has not seen.
	 */
	private boolean write(Cell cell, Value value) {
		Value held = cell.value;
		Value joined = join(held, value);
		while (cell.value != held) {
			held = cell.value;
			joined = join(held, joined);
		}
		if (joined.same(cell.value)) {
			return false;
		}
		if (joined == Value.TOP) {
			traceTop("a cell");
		}
		cell.value = joined;
		wake(cell.readers);
		if (cell instanceof PlaceCell slot && slot.place.all != null) {
			Cell all = slot.place.all[slot.index];
			if (all != null) {
				write(all, value);
			}
		}
		if (cell instanceof GroupCell slot && slot.group.all != null) {
			Cell all = slot.group.all[slot.index];
			if (all != null) {
				write(all, value);
			}
		}
		return true;
	}

	private static final int TOPS = Integer.getInteger("rontolisp.startup-image.fold.tops", 0);

	private int topsTraced;

	/**
	 * Under {@code -Drontolisp.startup-image.fold.tops=N}, the first N places something
	 * became anything.
	 */
	private void traceTop(String what) {
		if (this.topsTraced < TOPS) {
			String line = what + " in " + (this.current == null ? "the start" : this.current.code instanceof Defun defun
					? defun.name
					: this.current.code instanceof Root root ? "a root " + abbreviated(root.form) : "a closure");
			if (this.topsSeen.add(line)) {
				this.topsTraced++;
				System.err.println("  anything: " + line + " for "
						+ (this.current == null || this.current.key == null ? "any" : describe(this.current.key)));
			}
		}
	}

	private final Set<String> topsSeen = new HashSet<>();

	private void wake(@Nullable Readers readers) {
		if (readers != null) {
			for (int i = 0; i < readers.size; i++) {
				enqueue(readers.items[i]);
			}
		}
	}

	// --- the classes that exist
	// ----------------------------------------------------------

	/** The type tests asked which of the instances that exist pass them. */
	private final List<Defun> askedTests = new ArrayList<>();

	/**
	 * A structure has its first instance: every test it passes, every include of it, sees
	 * one more class.
	 */
	private void exists(Struct struct) {
		this.listing++;
		try {
			existsListed(struct);
		}
		finally {
			this.listing--;
		}
		if (struct.classed) {
			// an exception is known by its class, wherever it is thrown to
			handOutClass(struct);
		}
	}

	/**
	 * While above zero, a value is joined to list classes: nothing is handed out by it,
	 * and a list past what a value keeps says nothing to who reads it.
	 */
	private int listing;

	/** The type tests asked which of the instances handed out pass them. */
	private final List<Defun> askedHandedTests = new ArrayList<>();

	private static Cell handedWrites(Struct struct, int index) {
		Cell[] cells = struct.handedWrites;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			struct.handedWrites = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
		}
		return cell;
	}

	private static Cell handedAll(Struct struct, int index) {
		Cell[] cells = struct.handedAll;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			struct.handedAll = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
		}
		return cell;
	}

	/**
	 * An instance is handed to code the walk does not see: from then on a value handed
	 * out may be it. What was written through such a value is in its slots too, and what
	 * its slots hold is what a slot of a value handed out may hold.
	 */
	private void handOutInstance(El el, Struct struct) {
		if (this.listing > 0) {
			return;
		}
		if (el instanceof Ref ref) {
			if (ref.handed) {
				return;
			}
			ref.handed = true;
		}
		else if (el instanceof New made) {
			if (made.handed) {
				return;
			}
			made.handed = true;
			if (made.ctx == Ctx.PLACE) {
				// the one standing for every instance of its place may be any of them
				Place place = Objects.requireNonNull(made.place);
				place.handed = true;
				for (int k = 0; k < place.each.size(); k++) {
					handOutInstance(place.each.get(k), struct);
				}
			}
		}
		struct.handedList.add(el);
		if (WHY_HANDED != null && struct.handedList.size() <= 3) {
			whyHanded("an instance " + describe(el), struct);
		}
		if (struct.allHanded) {
			return;
		}
		Group group = el instanceof Ref member ? member.group : null;
		if (group != null) {
			group.handed = true;
		}
		for (int i = 0; i < struct.slots.length; i++) {
			Cell own = el instanceof Ref ref ? cell(ref, i) : cell((New) el, i);
			Cell written = struct.handedWrites == null ? null : struct.handedWrites[i];
			if (written != null && !written.value.isBottom()) {
				write(own, written.value);
			}
			write(handedAll(struct, i), own.value);
			Cell through = group == null || group.through == null ? null : group.through[i];
			if (through != null) {
				write(handedAll(struct, i), through.value);
			}
		}
		if (struct.handedList.size() == 1) {
			handing(struct, Value.of(handedOf(struct)));
		}
	}

	/**
	 * Under {@code -Drontolisp.startup-image.fold.why-handed}: a structure handed out,
	 * the walk under way and the fold's own calls that hand it out -- which join, read or
	 * write, the line numbers of this build.
	 */
	private void whyHanded(String what, Struct struct) {
		Set<String> names = Objects.requireNonNull(WHY_HANDED);
		if (!names.contains("*") && !names.contains(struct.name)) {
			return;
		}
		StringBuilder line = new StringBuilder("  handed out: ").append(struct.name)
			.append(' ')
			.append(what)
			.append(" in ")
			.append(nameOf(this.current.code))
			.append(" for ")
			.append(this.current.key == null ? "any" : describe(this.current.key));
		int frames = 0;
		for (StackTraceElement frame : new Throwable().getStackTrace()) {
			if (frame.getClassName().startsWith(StartupFold.class.getName()) && frames++ < 24) {
				line.append(" <- ").append(frame.getMethodName()).append(':').append(frame.getLineNumber());
			}
		}
		System.err.println(line);
	}

	/**
	 * An instance known by its class alone is handed out: every instance of the class is.
	 */
	private void handOutClass(Struct struct) {
		if (this.listing > 0 || struct.allHanded) {
			return;
		}
		struct.allHanded = true;
		if (WHY_HANDED != null) {
			whyHanded("whole", struct);
		}
		if (struct.handedWrites != null) {
			for (int i = 0; i < struct.slots.length; i++) {
				Cell written = struct.handedWrites[i];
				if (written != null && !written.value.isBottom()) {
					write(byClass(struct, i), written.value);
					write(all(struct, i), written.value);
				}
			}
		}
		write(struct.wholeHanded, T);
		handing(struct, Value.of(anyOf(struct)));
	}

	/**
	 * A structure has an instance handed out: every test it passes sees one more class.
	 */
	private void handing(Struct struct, Value any) {
		this.listing++;
		try {
			for (Struct at = struct; at != null; at = at.parent) {
				if (!write(at.handing, any)) {
					wake(at.handing.readers);
				}
			}
			for (Defun test : this.askedHandedTests) {
				Cell handing = test.handing;
				if (handing != null && !Boolean.FALSE.equals(passesTest(test, struct))) {
					write(handing, any);
				}
			}
			List<Which> whiches = struct.whiches;
			if (whiches != null) {
				for (int i = 0; i < whiches.size(); i++) {
					Which which = whiches.get(i);
					Integer at = which.index.get(struct);
					if (at != null) {
						write(which.handedExisting, integer(at));
					}
					write(which.handedClasses, any);
				}
			}
		}
		finally {
			this.listing--;
		}
		for (Struct at = struct; at != null; at = at.parent) {
			if (at.unknownHandedWrites != null) {
				for (Map.Entry<String, Value> written : new ArrayList<>(at.unknownHandedWrites.entrySet())) {
					Integer index = struct.slotIndex.get(written.getKey());
					if (index != null) {
						writeHanded(struct, index, written.getValue());
					}
				}
			}
		}
	}

	/** A write to a slot through a receiver handed out: to each instance handed out. */
	private void writeHanded(Struct struct, int index, Value value) {
		write(all(struct, index), value);
		if (struct.allHanded) {
			write(byClass(struct, index), value);
			return;
		}
		write(handedWrites(struct, index), value);
		write(handedAll(struct, index), value);
		for (int k = 0; k < struct.handedList.size(); k++) {
			El el = struct.handedList.get(k);
			write(el instanceof Ref ref ? cell(ref, index) : cell((New) el, index), value);
		}
	}

	/** What a slot of an instance handed out may hold. */
	private Value readHanded(Struct struct, int index) {
		read(struct.wholeHanded);
		if (struct.allHanded) {
			return readAll(struct, index);
		}
		return join(read(handedAll(struct, index)), read(byClass(struct, index)));
	}

	/** The instances handed out that pass a type test, each as its class. */
	private Value handing(Defun test) {
		Cell cell = test.handing;
		if (cell == null) {
			cell = new Cell();
			test.handing = cell;
			this.askedHandedTests.add(test);
			this.listing++;
			try {
				for (Struct struct : this.structs.values()) {
					if (struct.anyHandedOut() && !Boolean.FALSE.equals(passesTest(test, struct))) {
						cell.value = join(cell.value, Value.of(struct.allHanded ? anyOf(struct) : handedOf(struct)));
					}
				}
			}
			finally {
				this.listing--;
			}
		}
		return read(cell);
	}

	private void existsListed(Struct struct) {
		Value any = Value.of(anyOf(struct));
		for (Struct at = struct; at != null; at = at.parent) {
			write(at.existing, any);
			if (at.unknownWrites != null) {
				int held = this.listing;
				this.listing = 0;
				for (Map.Entry<String, Value> written : new ArrayList<>(at.unknownWrites.entrySet())) {
					Integer index = struct.slotIndex.get(written.getKey());
					if (index != null) {
						write(byClass(struct, index), written.getValue());
						write(all(struct, index), written.getValue());
					}
				}
				this.listing = held;
			}
		}
		for (Defun test : this.askedTests) {
			Cell existing = test.existing;
			if (existing != null && !Boolean.FALSE.equals(passesTest(test, struct))) {
				write(existing, any);
			}
		}
		List<Which> whiches = struct.whiches;
		if (whiches != null) {
			for (int i = 0; i < whiches.size(); i++) {
				Which which = whiches.get(i);
				Integer at = which.index.get(struct);
				if (at != null) {
					write(which.existing, integer(at));
				}
				write(which.classes, any);
			}
		}
	}

	/** An instance of a structure is made after the start-up. */
	private void fresh(Struct struct) {
		if (struct.fresh) {
			return;
		}
		struct.fresh = true;
		if (struct.instances.isEmpty()) {
			exists(struct);
		}
		for (int i = 0; i < struct.slots.length; i++) {
			write(all(struct, i), struct.defaults[i]);
		}
	}

	/**
	 * The instances that exist and pass a type test, each as its class; anything past
	 * what a value keeps.
	 */
	private Value existing(Defun test) {
		Cell cell = test.existing;
		if (cell == null) {
			cell = new Cell();
			test.existing = cell;
			this.askedTests.add(test);
			this.listing++;
			try {
				for (Struct struct : this.structs.values()) {
					if (struct.exists() && !Boolean.FALSE.equals(passesTest(test, struct))) {
						cell.value = join(cell.value, Value.of(anyOf(struct)));
					}
				}
			}
			finally {
				this.listing--;
			}
		}
		return read(cell);
	}

	private static Cell byClass(Struct struct, int index) {
		Cell[] cells = struct.byClass;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			struct.byClass = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
		}
		return cell;
	}

	private static Cell all(Struct struct, int index) {
		Cell[] cells = struct.all;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			struct.all = cells;
			struct.allLoaded = new boolean[struct.slots.length];
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
		}
		return cell;
	}

	// --- the fixpoint
	// --------------------------------------------------------------------

	/** Runs the analysis to its fixpoint. */
	void run() {
		for (String name : INTRINSICS) {
			Defun defun = this.defuns.get(name);
			if (defun != null) {
				defun.opaque = true;
			}
		}
		for (String export : this.exports) {
			Defun defun = this.defuns.get(export);
			if (defun != null) {
				escapeDefun(defun);
			}
		}
		for (LispVal form : this.alwaysRun) {
			enqueue(newItem(new Root(form), null, Ctx.EMPTY));
		}
		while (!this.queue.isEmpty()) {
			if (this.abandoned || this.cancelled) {
				// past its budget the analysis decides nothing: the program compiles as
				// it is
				this.queue.clear();
				break;
			}
			Waiting next = this.queue.poll();
			if (next.item.queued && next.walks == next.item.walks) {
				walk(next.item);
			}
		}
		if (this.cancelled) {
			this.abandoned = true;
		}
		if (!this.abandoned) {
			// a closure of the heap no walk called: its body is none a run reaches --
			// whatever the last walk was of
			this.opaque = 0;
			for (LispLambda closure : this.heapClosures) {
				LispCons form = this.heapLambdas.get(closure);
				if (form != null && form.cdr() instanceof LispCons list) {
					cut(list.cdr(), form);
				}
			}
		}
	}

	/**
	 * The functions the walk gives a meaning of its own, and walks as called by anything.
	 */
	private static final Set<String> INTRINSICS = Set.of("RONTOLISP::%JAVA-THROW", "RONTOLISP::%JAVA-THROWN",
			"%STREAM-TARGET");

	/**
	 * The function that answers the stream a designator stands for. A synonym stream
	 * holds a closure that reads the variable it names, which this calls; only
	 * {@code (%obj-new '%SYNONYM-STREAM ..)} makes one, so the closures it may call are
	 * the ones of the heap's synonym streams and of the program's such forms.
	 */
	private static final String STREAM_TARGET = "%STREAM-TARGET";

	private Value streamTarget(Value designator) {
		// the designator itself, or what a synonym's closure answers: handed out, each,
		// so the stream is none of what the walk keeps to itself
		handOut(designator);
		for (LispInstance synonym : this.heapSynonyms) {
			if (synonym.cellCount() > 1) {
				handOut(funcall(valueOf(synonym.slot(1)), List.of(), false, null));
			}
		}
		Value readers = read(this.synonymReaders);
		if (!readers.isBottom()) {
			handOut(funcall(readers, List.of(), false, null));
		}
		return Value.ESCAPED;
	}

	private final List<Item> allItems = new ArrayList<>();

	/** The Java exceptions a form run whatever the heap holds may end with. */
	private final Cell ambient = new Cell();

	private Item newItem(Code code, @Nullable Object key, Ctx ctx) {
		this.itemCount++;
		Item item = new Item(this.itemCount, code, key, ctx);
		item.level = this.depth + 1;
		this.allItems.add(item);
		return item;
	}

	/** How many walks are under way, one inside another. */
	private int depth;

	/** How deep one walk may start another; past it the other waits its turn. */
	private static final int NEST = 200;

	/**
	 * A walk another needs the answer of, made at once where it can be: the one under way
	 * goes on with what it found.
	 */
	private void walkNow(Item item) {
		if (this.abandoned || this.cancelled) {
			return;
		}
		if (item.walking || this.depth >= NEST) {
			enqueue(item);
			return;
		}
		Item current = this.current;
		Value raised = this.raised;
		int made = this.made;
		int opaque = this.opaque;
		ArrayList<Loop> loops = this.loops;
		this.loops = new ArrayList<>();
		this.depth++;
		walk(item);
		this.depth--;
		this.loops = loops;
		this.opaque = opaque;
		this.made = made;
		this.raised = raised;
		this.current = current;
	}

	/**
	 * A function the walk gives a meaning of its own: its body walked for what it calls.
	 */
	private void touch(Defun defun) {
		reach(defun);
		if (!defun.touched) {
			defun.touched = true;
			Item item = wild(defun);
			for (Binding param : item.params) {
				param.value = Value.TOP;
				param.missing = true;
			}
			item.entered = true;
			enqueue(item);
		}
	}

	private Item wild(Code code) {
		Item wild = code.wild;
		if (wild == null) {
			wild = newItem(code, null, Ctx.EMPTY);
			if (code instanceof Closure) {
				wild.captured = new HashMap<>();
				wild.localFns = new HashMap<>();
			}
			code.wild = wild;
		}
		return wild;
	}

	private void enqueue(Item item) {
		if (!item.queued && !this.cancelled) {
			item.queued = true;
			this.queue.add(new Waiting(item, item.walks));
		}
	}

	/** The calls the walk found, under {@code -Drontolisp.startup-image.fold.edges}. */
	private final LinkedHashSet<String> edges = new LinkedHashSet<>();

	/** For the statistics: the function a {@code lambda} form is written in. */
	private @Nullable IdentityHashMap<LispVal, String> lambdaHomes;

	private String nameOf(Code code) {
		if (code instanceof Defun defun) {
			return defun.name;
		}
		if (!(code instanceof Closure closure)) {
			return "a root";
		}
		IdentityHashMap<LispVal, String> homes = this.lambdaHomes;
		if (homes == null) {
			homes = new IdentityHashMap<>();
			this.lambdaHomes = homes;
			for (Defun defun : this.defuns.values()) {
				ArrayDeque<LispVal> within = new ArrayDeque<>();
				within.push(defun.body);
				while (!within.isEmpty()) {
					if (within.pop() instanceof LispCons c) {
						homes.putIfAbsent(c, defun.name);
						within.push(c.cdr());
						within.push(c.car());
					}
				}
			}
		}
		String home = homes.get(closure.form);
		return "a closure of " + (home == null ? "the heap or a root" : home);
	}

	private void reach(Defun defun) {
		if (EDGES != null) {
			this.edges.add(nameOf(this.current.code) + "\t" + defun.name);
		}
		if (!defun.reached) {
			defun.reached = true;
			this.reached.put(defun.name, defun);
			if (STATS) {
				defun.reachedFrom = nameOf(this.current.code);
			}
		}
	}

	private void walk(Item item) {
		if (!STATS) {
			walkIt(item);
			return;
		}
		long before = this.joins;
		long outer = this.walkedJoins;
		this.walkedJoins = 0;
		walkIt(item);
		long all = this.joins - before;
		item.code.joins += all - this.walkedJoins;
		this.walkedJoins = outer + all;
	}

	/** For the statistics: the joins of the walks a walk under way started. */
	private long walkedJoins;

	private void walkIt(Item item) {
		this.current = item;
		this.raised = Value.BOTTOM;
		this.made = 0;
		this.loops.clear();
		this.opaque = item.code.opaque ? 1 : 0;
		item.walks++;
		item.queued = false;
		item.walking = true;
		this.walks++;
		if (this.joins > this.budget) {
			this.abandoned = true;
		}
		Code code = item.code;
		if (code instanceof Root root) {
			walkAll(root.form, null);
			write(this.ambient, thrownKept(this.raised));
			item.walking = false;
			return;
		}
		Scope scope = null;
		if (item.captured != null) {
			for (Map.Entry<String, Binding> captured : item.captured.entrySet()) {
				scope = new Scope(scope, Scope.VAR, captured.getKey(), captured.getValue());
			}
		}
		if (item.localFns != null) {
			for (Map.Entry<String, Item> local : item.localFns.entrySet()) {
				scope = new Scope(scope, Scope.FN, local.getKey(), local.getValue());
			}
		}
		scope = bind(item, scope);
		Binding block = new Binding();
		if (code.blockName != null) {
			scope = new Scope(scope, Scope.BLOCK, code.blockName, block);
		}
		Value result = code instanceof Defun defun && defun.streamTarget
				? streamTarget(item.params.length == 0 ? Value.BOTTOM : item.params[0].value)
				: join(body(code.body, scope), block.value);
		if (code == this.filler) {
			result = filledAt(item.params[0].value, result);
		}
		// what it throws is anything already: the join hands out what it raised
		item.raisedHanded = item.thrown == Value.TOP;
		Value thrown = thrownKept(join(item.thrown, this.raised));
		Value joined = join(item.result, result);
		item.walking = false;
		if (TOPS > 0 && joined == Value.TOP && item.result != Value.TOP) {
			traceTop("the answer");
		}
		if (item.escaped) {
			handOut(joined);
		}
		boolean answered = !joined.same(item.result);
		boolean threw = !thrown.same(item.thrown);
		if (answered || threw) {
			boolean first = item.result.isBottom();
			item.result = joined;
			item.thrown = thrown;
			if (answered) {
				wake(item.readers);
			}
			else {
				wakeThrown(item.readers, thrown);
			}
			Readers discards = item.discards;
			if (discards != null && answered && first) {
				wake(discards);
			}
			else if (discards != null && threw) {
				wakeThrown(discards, thrown);
			}
		}
	}

	/**
	 * What a walk throws changed, what it answers did not: each caller is walked again,
	 * but one that throws anything already and takes no exception in a clause of its own,
	 * where what it raised was handed out and so is what the walk throws now -- its walk
	 * would end as it ended ({@code .kb/startup-image.md}, "The fold": the fold's cost).
	 */
	private void wakeThrown(Readers readers, Value thrown) {
		boolean handed = handedAlready(thrown);
		for (int i = 0; i < readers.size; i++) {
			Item reader = readers.items[i];
			if (!handed || reader.thrown != Value.TOP || !reader.raisedHanded || reader.code instanceof Root
					|| catches(reader.code)) {
				enqueue(reader);
			}
		}
	}

	/** Whether handing a value out marks nothing new: classes handed out whole. */
	private static boolean handedAlready(Value value) {
		for (El el : value.els) {
			if (!(el instanceof AnyOf any && (any.handed || any.struct.allHanded))) {
				return false;
			}
		}
		return true;
	}

	/** Whether some code takes an exception in a clause: a handler-case in its body. */
	private static boolean catches(Code code) {
		if (code.catches == 0) {
			boolean found = false;
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(code.body);
			while (!work.isEmpty() && !found) {
				if (work.pop() instanceof LispCons c) {
					found = c.car() instanceof LispSymbol head && "HANDLER-CASE".equals(head.name());
					work.push(c.cdr());
					work.push(c.car());
				}
			}
			code.catches = found ? 1 : 2;
		}
		return code.catches == 1;
	}

	/**
	 * How many classes of exception a walk is known to end with; past it, any thrown
	 * anywhere.
	 */
	private static final int THROWN = 4;

	private Value thrownKept(Value thrown) {
		// the fine walk keeps as many as a value does
		return this.fine || thrown.top || thrown.els.length <= THROWN ? thrown : Value.TOP;
	}

	/** Something every walk may have read changed: each is walked again. */
	private void everything() {
		for (int i = 0; i < this.allItems.size(); i++) {
			Item item = this.allItems.get(i);
			if (item.entered) {
				enqueue(item);
			}
		}
	}

	/**
	 * Binds a walk's parameters: each to what it was called with, one a call may leave
	 * out to its default too, the rest to anything.
	 */
	private @Nullable Scope bind(Item item, @Nullable Scope scope) {
		Code code = item.code;
		Params params = code.params;
		Set<String> shared = shared(code);
		Scope inner = scope;
		int index = 0;
		for (String name : params.required) {
			Value value = item.params[index].value;
			if (index == 0 && value.top && code instanceof Defun defun && defun.owner != null) {
				value = owned(defun.owner, value);
			}
			inner = bound(inner, name, value, params, shared, item);
			index++;
		}
		for (int i = 0; i < params.optional.size(); i++, index++) {
			Binding param = item.params[index];
			Value value = param.value;
			if (param.missing) {
				value = join(value, eval(params.optionalDefaults.get(i), inner));
			}
			inner = bound(inner, params.optional.get(i), value, params, shared, item);
		}
		for (int i = 0; i < params.keys.size(); i++, index++) {
			Binding param = item.params[index];
			Value value = param.value;
			if (param.missing) {
				value = join(value, eval(params.keyDefaults.get(i), inner));
			}
			inner = bound(inner, params.keys.get(i), value, params, shared, item);
		}
		if (params.rest != null) {
			inner = new Scope(inner, Scope.VAR, params.rest, new Binding(Value.TOP, 0));
		}
		for (String name : params.others) {
			inner = new Scope(inner, Scope.VAR, name, new Binding(Value.TOP, 0));
		}
		return inner;
	}

	private Scope bound(@Nullable Scope scope, String name, Value value, Params params, @Nullable Set<String> shared,
			Item item) {
		Value held = value.top && params.data.contains(name) ? OTHER : value;
		Binding binding;
		if (shared != null && shared.contains(name)) {
			binding = shared(item, name);
			join(binding, held);
		}
		else {
			binding = new Binding(held, 0);
		}
		return new Scope(scope, Scope.VAR, name, binding);
	}

	/**
	 * The binding of a variable a walk's closures share with it, by the form that binds
	 * it.
	 */
	private static Binding shared(Item item, Object site) {
		IdentityHashMap<Object, Binding> all = item.shared;
		if (all == null) {
			all = new IdentityHashMap<>();
			item.shared = all;
		}
		Binding binding = all.get(site);
		if (binding == null) {
			binding = new Binding();
			binding.readers = new Readers();
			all.put(site, binding);
		}
		return binding;
	}

	private static final Set<String> ASSIGNERS = Set.of("SETQ", "SETF", "PSETQ", "PSETF", "INCF", "DECF", "PUSH", "POP",
			"PUSHNEW", "MULTIPLE-VALUE-SETQ");

	/**
	 * The names the closures made in some code's body may read or write: every symbol in
	 * a {@code lambda} form or a local function there; and of those, the ones an
	 * assignment there names.
	 */
	private static @Nullable Set<String> shared(Code code) {
		if (code.sharedKnown) {
			return code.shared;
		}
		code.sharedKnown = true;
		Set<String> names = null;
		Set<String> assigned = null;
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(code.body);
		while (!work.isEmpty()) {
			if (!(work.pop() instanceof LispCons cons)) {
				continue;
			}
			String op = head(cons);
			LispVal inside = null;
			if ("LAMBDA".equals(op)) {
				inside = cons;
			}
			else if (("FLET".equals(op) || "LABELS".equals(op)) && cons.cdr() instanceof LispCons defs) {
				inside = defs.car();
				work.push(defs.cdr());
			}
			else if ("QUOTE".equals(op)) {
				continue;
			}
			if (inside == null) {
				work.push(cons.cdr());
				work.push(cons.car());
				continue;
			}
			if (names == null || assigned == null) {
				names = new HashSet<>();
				assigned = new HashSet<>();
			}
			ArrayDeque<LispVal> within = new ArrayDeque<>();
			within.push(inside);
			while (!within.isEmpty()) {
				LispVal next = within.pop();
				if (next instanceof LispSymbol symbol) {
					names.add(symbol.name());
				}
				else if (next instanceof LispCons c) {
					String assigner = head(c);
					if (assigner != null && ASSIGNERS.contains(assigner)) {
						for (LispVal item = c.cdr(); item instanceof LispCons each; item = each.cdr()) {
							if (each.car() instanceof LispSymbol target) {
								assigned.add(target.name());
							}
							else {
								for (LispVal sub = each.car(); sub instanceof LispCons more; sub = more.cdr()) {
									if (more.car() instanceof LispSymbol target) {
										assigned.add(target.name());
									}
								}
							}
						}
					}
					within.push(c.cdr());
					within.push(c.car());
				}
			}
		}
		code.shared = names;
		code.assigned = assigned;
		return names;
	}

	private void join(Binding binding, Value value) {
		Value joined = join(binding.value, value);
		if (joined.same(binding.value)) {
			return;
		}
		for (int i = this.loops.size() - 1; i >= 0; i--) {
			Loop loop = this.loops.get(i);
			if (binding.made < loop.began) {
				loop.changed = true;
				if (loop.rounds >= ROUNDS && !joined.top) {
					// a variable a loop's body keeps adding to: anything, at once
					if (STATS && this.widenedLoops++ < 12) {
						System.err
							.println("  a loop past its rounds: " + describe(binding.value) + " -> " + describe(joined)
									+ " in " + (this.current.code instanceof Defun defun ? defun.name : "a closure"));
					}
					note("a loop past its rounds");
					// the integers a loop keeps making are a number; what else it keeps
					// making, anything, which what it made is handed out with (join)
					joined = join(joined, hasInteger(joined) ? OTHER : Value.TOP);
				}
			}
		}
		binding.value = joined;
		wake(binding.readers);
		if (binding.owner != null && binding.owner.entered) {
			enqueue(binding.owner);
		}
		if (binding.copies != null) {
			for (Binding copy : binding.copies) {
				join(copy, joined);
			}
		}
	}

	private static boolean hasInteger(Value value) {
		for (El el : value.els) {
			if (el instanceof Imm imm && imm.isInteger()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * How many times a loop's body is walked before what it changes each time is
	 * anything.
	 */
	private static final int ROUNDS = 12;

	private int widenedLoops;

	private void assignBinding(Binding local, Value value) {
		join(local, value);
		if (local.base != null) {
			assignBinding(local.base, value);
		}
		if (local.backs != null) {
			for (Binding back : local.backs) {
				join(back, value);
			}
		}
	}

	private void assign(String name, Value value, @Nullable Scope scope) {
		Binding local = Scope.var(scope, name);
		if (local != null) {
			assignBinding(local, value);
			return;
		}
		writeGlobal(name, value);
	}

	private void writeGlobal(String name, Value value) {
		Cell cell = this.globals.get(name);
		if (cell == null) {
			if (!this.globalNames.contains(name)) {
				// a variable of the system's: read where the walk knows not
				escape(value);
				return;
			}
			cell = new Cell();
			cell.value = Value.TOP;
			this.globals.put(name, cell);
		}
		write(cell, value);
	}

	private void globalsAnyhow() {
		if (this.globalsUnknown) {
			return;
		}
		this.globalsUnknown = true;
		for (Cell cell : this.globals.values()) {
			write(cell, Value.ESCAPED);
		}
	}

	private Value variable(String name, @Nullable Scope scope) {
		Binding local = Scope.var(scope, name);
		if (local != null) {
			if (local.readers != null) {
				local.readers.add(this.current);
			}
			return local.value;
		}
		if (name.startsWith(":")) {
			return Value.of(imm("s" + name, new LispSymbol(name)));
		}
		if ("T".equals(name)) {
			return T;
		}
		if ("NIL".equals(name)) {
			return NIL;
		}
		Cell cell = this.globals.get(name);
		// a variable the program does not define holds what was handed out
		return cell != null ? read(cell) : this.globalNames.contains(name) ? Value.TOP : Value.ESCAPED;
	}

	private void raise(Value thrown) {
		this.raised = join(this.raised, thrown);
	}

	// --- the evaluation
	// ------------------------------------------------------------------

	/**
	 * After a test one arm of which never returns, the scope the other arm leaves; after
	 * an assignment, the one where the variable holds what was assigned
	 * ({@link #isBranch}).
	 */
	private @Nullable Scope after;

	/** The form a body evaluates next whose value it drops: one before its last. */
	private @Nullable LispVal discarded;

	private Value body(LispVal forms, @Nullable Scope scope) {
		Value last = NIL;
		Scope at = scope;
		for (LispVal form = forms; form instanceof LispCons cons; form = cons.cdr()) {
			this.walkedCells.add(cons);
			if (isDeclare(cons.car())) {
				continue;
			}
			this.after = null;
			this.discarded = cons.cdr() instanceof LispCons ? cons.car() : null;
			last = eval(cons.car(), at);
			this.discarded = null;
			Scope next = this.after;
			this.after = null;
			if (last.isBottom() && this.opaque == 0) {
				// a form that never returns: no run reaches what follows it
				if (cons.cdr() instanceof LispCons tail) {
					cut(tail, cons.car());
				}
				return Value.BOTTOM;
			}
			if (next != null && isBranch(cons.car())) {
				at = next;
			}
		}
		return last;
	}

	/**
	 * Whether a form of a body leaves the forms after it the scope it says
	 * ({@link #after}): a test one arm of which never returns, an assignment, a
	 * {@code handler-case} no clause of which runs.
	 */
	private static boolean isBranch(LispVal form) {
		String op = head(form);
		return op != null && ("IF".equals(op) || "WHEN".equals(op) || "UNLESS".equals(op) || "OR".equals(op)
				|| "SETQ".equals(op) || "HANDLER-CASE".equals(op));
	}

	/**
	 * The scope after a local is assigned: the variable holds what was assigned, its
	 * writes reaching its binding as a refinement's do. Not of a variable a closure
	 * shares, which one may assign or read at any time: the scope as it was.
	 */
	private @Nullable Scope assignedScope(@Nullable Scope scope, String name, Value value) {
		Binding bound = Scope.var(scope, name);
		if (bound == null) {
			return scope;
		}
		Binding root = bound;
		while (root.base != null) {
			root = root.base;
		}
		Set<String> assigned = this.current.code.assigned;
		if (root.readers != null || root.copies != null || root.backs != null
				|| assigned != null && assigned.contains(name)) {
			return scope;
		}
		Binding made = new Binding(value, ++this.made);
		made.base = bound;
		return new Scope(scope, Scope.VAR, name, made);
	}

	/** The rest of a body this walk leaves out: dead where no walk ever takes it. */
	private void cut(LispVal tail, LispVal cause) {
		if (this.opaque == 0 && tail instanceof LispCons cell) {
			this.cutTails.add(cell);
			this.tailCause.putIfAbsent(cell, cause);
		}
	}

	private static boolean isDeclare(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && "DECLARE".equals(head.name());
	}

	/** Walks every subform as code, deciding nothing. */
	private void walkAll(LispVal form, @Nullable Scope scope) {
		this.opaque++;
		try {
			for (LispVal item = form; item instanceof LispCons cons; item = cons.cdr()) {
				if (cons.car() instanceof LispCons) {
					escape(eval(cons.car(), scope));
				}
			}
		}
		finally {
			this.opaque--;
		}
	}

	Value eval(LispVal form, @Nullable Scope scope) {
		switch (form) {
			case LispNil nil -> {
				return NIL;
			}
			case LispTrue t -> {
				return T;
			}
			case LispSymbol symbol -> {
				return variable(symbol.name(), scope);
			}
			case LispCons cons -> {
				return evalCons(cons, scope);
			}
			default -> {
				return immediate(form);
			}
		}
	}

	private Value evalCons(LispCons cons, @Nullable Scope scope) {
		if (!(cons.car() instanceof LispSymbol head)) {
			if (cons.car() instanceof LispCons lambda && "LAMBDA".equals(head(lambda))) {
				Value fn = eval(lambda, scope);
				List<Value> args = values(cons.cdr(), scope);
				return blocked(args) ? Value.BOTTOM : funcall(fn, args, false, cons);
			}
			// no form: a lambda list, a clause -- each part walked for the code in it
			walkAll(cons, scope);
			return Value.TOP;
		}
		String op = head.name();
		LispVal rest = cons.cdr();
		switch (op) {
			case "QUOTE" -> {
				return rest instanceof LispCons datum ? quoted(datum.car()) : NIL;
			}
			case "FUNCTION" -> {
				return function(rest instanceof LispCons f ? f.car() : LispNil.INSTANCE, scope);
			}
			case "LAMBDA" -> {
				return lambda(cons, cons, scope, null);
			}
			case "IF" -> {
				return evalIf(cons, scope);
			}
			case "PROGN", "LOCALLY" -> {
				return body(rest, scope);
			}
			case "THE" -> {
				if (!(rest instanceof LispCons type) || !(type.cdr() instanceof LispCons value)) {
					return Value.TOP;
				}
				Value v = eval(value.car(), scope);
				return v.top && isDataType(type.car()) ? OTHER : v;
			}
			case "DECLARE" -> {
				return NIL;
			}
			case "LET", "LET*" -> {
				return let(rest, "LET*".equals(op), scope);
			}
			case "SETQ", "PSETQ" -> {
				Value last = NIL;
				// each pair of a setq is assigned before the next is evaluated: what
				// follows reads what was assigned (assignedScope)
				Scope at = scope;
				boolean sequential = "SETQ".equals(op) && this.opaque == 0;
				for (LispVal pair = rest; pair instanceof LispCons var
						&& var.cdr() instanceof LispCons value; pair = value.cdr()) {
					last = eval(value.car(), at);
					if (last.isBottom() && this.opaque == 0) {
						return Value.BOTTOM;
					}
					if (var.car() instanceof LispSymbol name) {
						assign(name.name(), last, at);
						if (sequential) {
							at = assignedScope(at, name.name(), last);
						}
					}
				}
				this.after = at == scope ? null : at;
				return last;
			}
			case "SETF" -> {
				return setf(rest, scope);
			}
			case "FUNCALL", "APPLY", "MULTIPLE-VALUE-CALL" -> {
				if (!(rest instanceof LispCons fn)) {
					return Value.TOP;
				}
				boolean discarded = this.discarded == cons && "FUNCALL".equals(op);
				this.discarded = null;
				Value set = setterCall(fn, scope);
				if (set != null) {
					return set;
				}
				Value f = eval(fn.car(), scope);
				if (f.isBottom() && this.opaque == 0) {
					return Value.BOTTOM;
				}
				List<Value> args = values(fn.cdr(), scope);
				return blocked(args) ? Value.BOTTOM : funcall(f, args, !"FUNCALL".equals(op), cons, discarded);
			}
			case "BLOCK" -> {
				if (!(rest instanceof LispCons named) || !(named.car() instanceof LispSymbol name)) {
					return Value.TOP;
				}
				Binding block = new Binding();
				Value result = body(named.cdr(), new Scope(scope, Scope.BLOCK, name.name(), block));
				return join(result, block.value);
			}
			case "%BLOCK" -> {
				Binding block = new Binding();
				Value result = body(rest, new Scope(scope, Scope.BLOCK, "NIL", block));
				return join(result, block.value);
			}
			case "RETURN-FROM", "RETURN" -> {
				String name = "NIL";
				LispVal value = rest;
				if ("RETURN-FROM".equals(op)) {
					if (!(rest instanceof LispCons named) || !(named.car() instanceof LispSymbol to)) {
						return Value.BOTTOM;
					}
					name = to.name();
					value = named.cdr();
				}
				Value v = value instanceof LispCons form ? eval(form.car(), scope) : NIL;
				Binding block = Scope.block(scope, name);
				if (block != null) {
					block.value = join(block.value, v);
				}
				else if (this.current.exits != null) {
					// a block of what made this closure
					for (Cell cell : this.current.exits.getOrDefault(name, List.of())) {
						write(cell, v);
					}
				}
				return Value.BOTTOM;
			}
			case "WHILE" -> {
				return evalWhile(rest, scope);
			}
			case "DO", "DO*" -> {
				return evalDo(rest, scope);
			}
			case "AND" -> {
				return evalAnd(rest, scope);
			}
			case "OR" -> {
				return evalOr(rest, scope);
			}
			case "COND" -> {
				return evalCond(rest, scope);
			}
			case "WHEN", "UNLESS" -> {
				if (!(rest instanceof LispCons test)) {
					return NIL;
				}
				Value t = eval(test.car(), scope);
				if (t.isBottom() && this.opaque == 0) {
					cut(test.cdr(), test.car());
					return Value.BOTTOM;
				}
				boolean when = "WHEN".equals(op);
				boolean runs = this.opaque > 0 || (when ? !isNil(t) : !isNotNil(t));
				boolean skips = this.opaque > 0 || (when ? !isNotNil(t) : !isNil(t));
				Value result = Value.BOTTOM;
				Scope inner = null;
				if (runs) {
					inner = this.opaque > 0 ? scope : refineScope(test.car(), scope, when);
					result = body(test.cdr(), inner);
				}
				else {
					cut(test.cdr(), test.car());
				}
				this.after = null;
				if (this.opaque == 0 && runs && result.isBottom() && skips) {
					this.after = refineScope(test.car(), scope, !when);
				}
				else if (this.opaque == 0 && runs && !skips) {
					this.after = inner;
				}
				return skips ? join(result, NIL) : result;
			}
			case "CASE", "ECASE" -> {
				return evalCase(rest, "ECASE".equals(op), scope);
			}
			case "HANDLER-CASE" -> {
				return handlerCase(rest, scope);
			}
			case "UNWIND-PROTECT" -> {
				if (!(rest instanceof LispCons f)) {
					return NIL;
				}
				Value first = eval(f.car(), scope);
				Value cleanup = body(f.cdr(), scope);
				return cleanup.isBottom() && this.opaque == 0 ? Value.BOTTOM : first;
			}
			case "MULTIPLE-VALUE-PROG1", "PROG1" -> {
				if (!(rest instanceof LispCons f)) {
					return NIL;
				}
				Value first = eval(f.car(), scope);
				if (first.isBottom() && this.opaque == 0) {
					cut(f.cdr(), f.car());
					return Value.BOTTOM;
				}
				Value then = body(f.cdr(), scope);
				return then.isBottom() && this.opaque == 0 ? Value.BOTTOM : first;
			}
			case "RONTOLISP:WITH-MUTEX" -> {
				if (rest instanceof LispCons spec) {
					for (LispVal m = spec.car(); m instanceof LispCons mc; m = mc.cdr()) {
						eval(mc.car(), scope);
					}
					return body(spec.cdr(), scope);
				}
				return Value.TOP;
			}
			case "FLET", "LABELS" -> {
				return flet(rest, "LABELS".equals(op), scope);
			}
			case "MULTIPLE-VALUE-BIND", "DESTRUCTURING-BIND" -> {
				if (!(rest instanceof LispCons vars) || !(vars.cdr() instanceof LispCons valueForm)) {
					return Value.TOP;
				}
				Value value = eval(valueForm.car(), scope);
				if (value.isBottom() && this.opaque == 0) {
					cut(valueForm.cdr(), valueForm.car());
					return Value.BOTTOM;
				}
				Scope inner = bindAnything(vars.car(), scope);
				return body(valueForm.cdr(), inner);
			}
			case "DOLIST", "DOTIMES" -> {
				return evalDolist(rest, "DOLIST".equals(op), scope);
			}
			default -> {
				return evalMoreCons(cons, op, rest, scope);
			}
		}
	}

	/** The rarer special forms of {@link #evalCons}, split off for the method's size. */
	private Value evalMoreCons(LispCons cons, String op, LispVal rest, @Nullable Scope scope) {
		switch (op) {
			case "CATCH" -> {
				if (rest instanceof LispCons tag) {
					eval(tag.car(), scope);
					body(tag.cdr(), scope);
				}
				return Value.TOP;
			}
			case "THROW" -> {
				values(rest, scope);
				return Value.BOTTOM;
			}
			case "TAGBODY" -> {
				Loop loop = enterLoop();
				do {
					loop.changed = false;
					loop.rounds++;
					this.opaque++;
					for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
						if (c.car() instanceof LispCons) {
							eval(c.car(), scope);
						}
					}
					this.opaque--;
				}
				while (loop.changed);
				exitLoop();
				return NIL;
			}
			case "GO" -> {
				return Value.BOTTOM;
			}
			case "VALUES" -> {
				List<Value> all = argumentsOf(cons, rest, scope);
				return blocked(all) ? Value.BOTTOM : all.isEmpty() ? NIL : all.get(0);
			}
			case "PROGV" -> {
				globalsAnyhow();
				walkAll(rest, scope);
				return Value.TOP;
			}
			case "SET" -> {
				Value value = Value.TOP;
				if (rest instanceof LispCons target && target.cdr() instanceof LispCons v) {
					value = eval(v.car(), scope);
					String global = designator(target.car());
					if (global != null) {
						writeGlobal(global, value);
					}
					else {
						eval(target.car(), scope);
						globalsAnyhow();
						escape(value);
					}
				}
				return value;
			}
			case "SYMBOL-VALUE", "BOUNDP" -> {
				String global = rest instanceof LispCons a ? designator(a.car()) : null;
				if (global == null) {
					this.readsUnknown = true;
					globalsAnyhow();
				}
				values(rest, scope);
				return global != null && "SYMBOL-VALUE".equals(op) ? variable(global, null) : Value.TOP;
			}
			case "MACROLET", "SYMBOL-MACROLET", "EVAL-WHEN", "LOAD-TIME-VALUE" -> {
				walkAll(rest, scope);
				return Value.TOP;
			}
			case "EQ", "EQL" -> {
				return compare(cons, rest, scope);
			}
			case "NULL", "NOT" -> {
				Value v = rest instanceof LispCons a ? eval(a.car(), scope) : Value.TOP;
				return isNil(v) ? T : isNotNil(v) ? NIL : v.isBottom() ? Value.BOTTOM : BOOL;
			}
			case "ERROR", "%ERROR" -> {
				return evalError(rest, scope);
			}
			case "TYPEP" -> {
				return evalTypep(cons, scope);
			}
			case "PUSH" -> {
				if (!(rest instanceof LispCons item) || !(item.cdr() instanceof LispCons place)) {
					return Value.TOP;
				}
				Value v = eval(item.car(), scope);
				Value old = eval(place.car(), scope);
				if ((v.isBottom() || old.isBottom()) && this.opaque == 0) {
					return Value.BOTTOM;
				}
				Value made = madeWith(cons, KIND_CONS, v, old);
				store(place.car(), made, scope);
				return made;
			}
			case "POP" -> {
				if (!(rest instanceof LispCons place)) {
					return Value.TOP;
				}
				Value old = eval(place.car(), scope);
				store(place.car(), consPart(old, false), scope);
				return consPart(old, true);
			}
			case "INCF", "DECF" -> {
				if (!(rest instanceof LispCons place)) {
					return Value.TOP;
				}
				Value old = eval(place.car(), scope);
				List<Value> more = values(place.cdr(), scope);
				if ((old.isBottom() || blocked(more)) && this.opaque == 0) {
					return Value.BOTTOM;
				}
				store(place.car(), OTHER, scope);
				return OTHER;
			}
			case "WITH-OUTPUT-TO-STRING" -> {
				if (!(rest instanceof LispCons spec)) {
					return OTHER;
				}
				Scope inner = scope;
				if (spec.car() instanceof LispCons var && var.car() instanceof LispSymbol name) {
					inner = bindVar(scope, name.name(), OTHER, var);
				}
				Value result = body(spec.cdr(), inner);
				return result.isBottom() && this.opaque == 0 ? Value.BOTTOM : OTHER;
			}
			case "CHECK-TYPE" -> {
				if (rest instanceof LispCons place) {
					eval(place.car(), scope);
				}
				return NIL;
			}
			case "LOOP" -> {
				return evalLoop(rest, scope);
			}
			default -> {
				return evalDataCons(cons, op, rest, scope);
			}
		}
	}

	private Loop enterLoop() {
		Loop loop = new Loop(this.made + 1);
		this.loops.add(loop);
		return loop;
	}

	private void exitLoop() {
		this.loops.remove(this.loops.size() - 1);
	}

	/** A variable bound where the walk is: one its closures share, or the walk's own. */
	private Scope bindVar(@Nullable Scope scope, String name, Value value, Object site) {
		Set<String> shared = shared(this.current.code);
		Binding binding;
		if (shared != null && shared.contains(name)) {
			binding = shared(this.current, site);
			join(binding, value);
		}
		else {
			binding = new Binding(value, ++this.made);
		}
		return new Scope(scope, Scope.VAR, name, binding);
	}

	private Value evalWhile(LispVal rest, @Nullable Scope scope) {
		if (!(rest instanceof LispCons test)) {
			return NIL;
		}
		Loop loop = enterLoop();
		Value t;
		boolean ran = false;
		do {
			loop.changed = false;
			loop.rounds++;
			t = eval(test.car(), scope);
			if (t.isBottom() && this.opaque == 0) {
				break;
			}
			if (!isNil(t) || this.opaque > 0) {
				ran = true;
				body(test.cdr(), this.opaque > 0 ? scope : refineScope(test.car(), scope, true));
			}
		}
		while (loop.changed);
		exitLoop();
		if (!ran) {
			cut(test.cdr(), test.car());
		}
		if (this.opaque > 0) {
			return NIL;
		}
		// a test that never fails: the loop ends by a return, never by its test
		return t.isBottom() || isNotNil(t) ? Value.BOTTOM : NIL;
	}

	private Value evalAnd(LispVal rest, @Nullable Scope scope) {
		Value result = Value.BOTTOM;
		Scope at = scope;
		for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
			this.walkedCells.add(c);
			Value v = eval(c.car(), at);
			if (!(c.cdr() instanceof LispCons)) {
				return join(result, v);
			}
			if (this.opaque == 0) {
				if (v.isBottom()) {
					cut(c.cdr(), c.car());
					return result;
				}
				if (isNil(v)) {
					cut(c.cdr(), c.car());
					return join(result, NIL);
				}
				at = refineScope(c.car(), at, true);
			}
			if (!isNotNil(v)) {
				result = join(result, NIL);
			}
		}
		return result.isBottom() ? T : result;
	}

	private Value evalOr(LispVal rest, @Nullable Scope scope) {
		Value result = Value.BOTTOM;
		Scope at = scope;
		LispVal first = rest instanceof LispCons f ? f.car() : null;
		int count = 0;
		for (LispVal item = rest; item instanceof LispCons c; item = c.cdr(), count++) {
			this.walkedCells.add(c);
			Value v = eval(c.car(), at);
			if (!(c.cdr() instanceof LispCons)) {
				this.after = null;
				if (count == 1 && v.isBottom() && this.opaque == 0 && first != null) {
					// (or x (fail)): what follows sees x not nil
					this.after = refineScope(first, scope, true);
				}
				return join(result, v);
			}
			if (this.opaque == 0) {
				if (count > 0) {
					// the scope a form after the first leaves is no scope of what
					// follows:
					// an earlier one may have answered
					this.after = null;
				}
				if (v.isBottom()) {
					cut(c.cdr(), c.car());
					return result;
				}
				if (isNotNil(v)) {
					cut(c.cdr(), c.car());
					return join(result, v);
				}
				at = refineScope(c.car(), at, false);
			}
			result = join(result, notNil(v));
		}
		return result.isBottom() ? NIL : result;
	}

	private Value evalCond(LispVal rest, @Nullable Scope scope) {
		Value result = Value.BOTTOM;
		Scope at = scope;
		boolean decided = false;
		for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
			if (!(c.car() instanceof LispCons clause)) {
				continue;
			}
			if (decided) {
				cut(clause.cdr(), clause.car());
				continue;
			}
			Value test = eval(clause.car(), at);
			if (this.opaque == 0) {
				if (test.isBottom()) {
					decided = true;
					cut(clause.cdr(), clause.car());
					continue;
				}
				if (isNil(test)) {
					cut(clause.cdr(), clause.car());
					continue;
				}
			}
			Scope inner = this.opaque > 0 ? at : refineScope(clause.car(), at, true);
			Value v = clause.cdr() instanceof LispCons ? body(clause.cdr(), inner) : notNil(test);
			result = join(result, v);
			if (this.opaque == 0) {
				if (isNotNil(test)) {
					decided = true;
					continue;
				}
				at = refineScope(clause.car(), at, false);
			}
		}
		return decided && this.opaque == 0 ? result : join(result, NIL);
	}

	/** {@code (case key (keys form ..) ..)}: the clauses a key the value may be names. */
	private Value evalCase(LispVal rest, boolean exhaustive, @Nullable Scope scope) {
		if (!(rest instanceof LispCons keyForm)) {
			return NIL;
		}
		Value key = eval(keyForm.car(), scope);
		if (key.isBottom() && this.opaque == 0) {
			for (LispVal item = keyForm.cdr(); item instanceof LispCons c; item = c.cdr()) {
				if (c.car() instanceof LispCons clause) {
					cut(clause.cdr(), keyForm.car());
				}
			}
			return Value.BOTTOM;
		}
		boolean known = !key.top && this.opaque == 0;
		if (known) {
			for (El el : key.els) {
				known &= el instanceof Imm imm && !(imm.value instanceof LispString);
			}
		}
		Set<El> left = new HashSet<>();
		if (known) {
			left.addAll(Arrays.asList(key.els));
		}
		Value result = Value.BOTTOM;
		for (LispVal item = keyForm.cdr(); item instanceof LispCons c; item = c.cdr()) {
			if (!(c.car() instanceof LispCons clause)) {
				continue;
			}
			LispVal keys = clause.car();
			boolean taken = !known;
			if (known) {
				if (keys instanceof LispTrue
						|| keys instanceof LispSymbol s && ("T".equals(s.name()) || "OTHERWISE".equals(s.name()))) {
					taken = !left.isEmpty();
					left.clear();
				}
				else if (keys instanceof LispCons list) {
					for (LispVal k = list; k instanceof LispCons kc; k = kc.cdr()) {
						Imm imm = imm(kc.car());
						taken |= imm != null && left.remove(imm);
					}
				}
				else {
					Imm imm = imm(keys);
					taken = imm != null && left.remove(imm);
				}
			}
			if (taken) {
				result = join(result, body(clause.cdr(), scope));
			}
			else {
				cut(clause.cdr(), keyForm.car());
			}
		}
		return exhaustive || known && left.isEmpty() ? result : join(result, NIL);
	}

	private Value evalDolist(LispVal rest, boolean list, @Nullable Scope scope) {
		if (!(rest instanceof LispCons spec) || !(spec.car() instanceof LispCons var)) {
			return Value.TOP;
		}
		Value over = var.cdr() instanceof LispCons o ? eval(o.car(), scope) : NIL;
		if (over.isBottom() && this.opaque == 0) {
			cut(spec.cdr(), var);
			return Value.BOTTOM;
		}
		Binding block = new Binding();
		Scope inner = new Scope(scope, Scope.BLOCK, "NIL", block);
		Value each = list ? items(over) : OTHER;
		if (var.car() instanceof LispSymbol name) {
			inner = bindVar(inner, name.name(), each, var);
		}
		if (!each.isBottom() || this.opaque > 0) {
			Loop loop = enterLoop();
			do {
				loop.changed = false;
				loop.rounds++;
				body(spec.cdr(), inner);
			}
			while (loop.changed);
			exitLoop();
		}
		else {
			cut(spec.cdr(), var);
		}
		Value result = NIL;
		if (var.cdr() instanceof LispCons o && o.cdr() instanceof LispCons r) {
			result = eval(r.car(), inner);
		}
		return join(result, block.value);
	}

	private Value evalDo(LispVal rest, @Nullable Scope scope) {
		if (!(rest instanceof LispCons specs) || !(specs.cdr() instanceof LispCons end)) {
			return Value.TOP;
		}
		Binding block = new Binding();
		Scope inner = new Scope(scope, Scope.BLOCK, "NIL", block);
		List<LispCons> steps = new ArrayList<>();
		for (LispVal spec = specs.car(); spec instanceof LispCons s; spec = s.cdr()) {
			if (s.car() instanceof LispCons var && var.car() instanceof LispSymbol name) {
				Value init = var.cdr() instanceof LispCons v ? eval(v.car(), scope) : NIL;
				inner = bindVar(inner, name.name(), init, var);
				steps.add(var);
			}
			else if (s.car() instanceof LispSymbol name) {
				inner = bindVar(inner, name.name(), NIL, s);
			}
		}
		Value result = NIL;
		Loop loop = enterLoop();
		do {
			loop.changed = false;
			loop.rounds++;
			if (end.car() instanceof LispCons test) {
				eval(test.car(), inner);
				result = body(test.cdr(), inner);
			}
			this.opaque++;
			body(end.cdr(), inner);
			for (LispCons var : steps) {
				if (var.cdr() instanceof LispCons v && v.cdr() instanceof LispCons step) {
					assign(((LispSymbol) var.car()).name(), eval(step.car(), inner), inner);
				}
			}
			this.opaque--;
		}
		while (loop.changed);
		exitLoop();
		return join(result, block.value);
	}

	/** {@code (loop ..)}: its variables anything, its forms walked deciding nothing. */
	private Value evalLoop(LispVal rest, @Nullable Scope scope) {
		Binding block = new Binding();
		Scope inner = new Scope(scope, Scope.BLOCK, "NIL", block);
		boolean simple = true;
		for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
			simple &= c.car() instanceof LispCons;
		}
		if (simple) {
			// forms alone: they run again and again, and the loop ends by a return
			Loop loop = enterLoop();
			do {
				loop.changed = false;
				loop.rounds++;
			}
			while (!body(rest, inner).isBottom() && loop.changed);
			exitLoop();
			return block.value;
		}
		boolean binds = false;
		for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
			if (binds && !(c.car() instanceof LispNil)) {
				inner = bindAnything(c.car(), inner);
			}
			binds = c.car() instanceof LispSymbol word && ("FOR".equals(word.name()) || "WITH".equals(word.name())
					|| "AS".equals(word.name()) || "INTO".equals(word.name()) || "AND".equals(word.name()));
		}
		Loop loop = enterLoop();
		this.opaque++;
		do {
			loop.changed = false;
			loop.rounds++;
			for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
				if (c.car() instanceof LispCons) {
					escape(eval(c.car(), inner));
				}
			}
		}
		while (loop.changed);
		this.opaque--;
		exitLoop();
		return Value.TOP;
	}

	/** Binds every name of a pattern to anything. */
	private @Nullable Scope bindAnything(LispVal vars, @Nullable Scope scope) {
		Scope inner = scope;
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(vars);
		while (!work.isEmpty()) {
			LispVal next = work.pop();
			if (next instanceof LispSymbol symbol && !symbol.name().startsWith("&")) {
				inner = bindVar(inner, symbol.name(), Value.TOP, symbol);
			}
			else if (next instanceof LispCons c) {
				work.push(c.cdr());
				work.push(c.car());
			}
		}
		return inner;
	}

	private Value let(LispVal rest, boolean sequential, @Nullable Scope scope) {
		if (!(rest instanceof LispCons bindingsForm)) {
			return Value.TOP;
		}
		Scope inner = scope;
		for (LispVal spec = bindingsForm.car(); spec instanceof LispCons s; spec = s.cdr()) {
			String name;
			Value value = NIL;
			if (s.car() instanceof LispSymbol symbol) {
				name = symbol.name();
			}
			else if (s.car() instanceof LispCons pair && pair.car() instanceof LispSymbol symbol) {
				name = symbol.name();
				if (pair.cdr() instanceof LispCons init) {
					value = eval(init.car(), sequential ? inner : scope);
					if (value.isBottom() && this.opaque == 0) {
						cut(bindingsForm.cdr(), init.car());
						return Value.BOTTOM;
					}
				}
			}
			else {
				continue;
			}
			if (this.globalNames.contains(name) && Scope.var(scope, name) == null) {
				// a dynamic binding: the global holds it while the body runs
				writeGlobal(name, value);
				continue;
			}
			inner = bindVar(inner, name, value, s);
		}
		return body(bindingsForm.cdr(), inner);
	}

	private Value flet(LispVal rest, boolean recursive, @Nullable Scope scope) {
		if (!(rest instanceof LispCons defs)) {
			return Value.TOP;
		}
		Scope inner = scope;
		List<LispCons> fns = new ArrayList<>();
		List<Item> items = new ArrayList<>();
		for (LispVal def = defs.car(); def instanceof LispCons d; def = d.cdr()) {
			if (d.car() instanceof LispCons fn && fn.car() instanceof LispSymbol name
					&& fn.cdr() instanceof LispCons lambda) {
				Item item = closureItem(closure(fn, lambda, name.name()));
				fns.add(fn);
				items.add(item);
				inner = new Scope(inner, Scope.FN, name.name(), item);
			}
		}
		for (int i = 0; i < fns.size(); i++) {
			// a local function captures what its scope holds, as a lambda does
			Item item = items.get(i);
			Closure code = (Closure) item.code;
			cut(code.body, fns.get(i));
			capture(item, code, recursive ? inner : scope);
			Item wild = wild(code);
			if (wild != item) {
				capture(wild, code, recursive ? inner : scope);
			}
		}
		return body(defs.cdr(), inner);
	}

	private Value evalIf(LispCons cons, @Nullable Scope scope) {
		if (!(cons.cdr() instanceof LispCons test) || !(test.cdr() instanceof LispCons then)) {
			values(cons.cdr(), scope);
			return Value.TOP;
		}
		Value t = eval(test.car(), scope);
		boolean both = this.opaque > 0;
		if (t.isBottom() && !both) {
			// neither arm: dead both where no walk's test returns
			this.arms.computeIfAbsent(cons, key -> new int[1]);
			return Value.BOTTOM;
		}
		int[] taken = both ? null : this.arms.computeIfAbsent(cons, key -> new int[1]);
		boolean thenRuns = both || !isNil(t);
		boolean elseRuns = both || !isNotNil(t);
		Value thenValue = Value.BOTTOM;
		Value elseValue = Value.BOTTOM;
		Scope thenScope = scope;
		Scope elseScope = scope;
		if (thenRuns) {
			if (taken != null) {
				thenScope = refineScope(test.car(), scope, true);
				taken[0] |= 1;
			}
			thenValue = eval(then.car(), thenScope);
		}
		if (elseRuns) {
			if (taken != null) {
				elseScope = refineScope(test.car(), scope, false);
				taken[0] |= 2;
			}
			elseValue = then.cdr() instanceof LispCons otherwise ? eval(otherwise.car(), elseScope) : NIL;
		}
		this.after = null;
		if (!both) {
			if (thenRuns && (!elseRuns || elseValue.isBottom()) && !thenValue.isBottom()) {
				this.after = thenScope;
			}
			else if (elseRuns && (!thenRuns || thenValue.isBottom()) && !elseValue.isBottom()) {
				this.after = elseScope;
			}
		}
		return join(thenValue, elseValue);
	}

	// --- conditions
	// ---------------------------------------------------------------------

	/**
	 * What a {@code handler-case} clause takes: the tests of a thrown Java exception that
	 * pass it.
	 */
	private static final class Catch {

		/** The type tests one of which the exception passes, or null where any may. */
		@Nullable List<Defun> tests;

		/** With the tests: the classes one of which the exception is an instance of. */
		List<Struct> classes = List.of();

		/** Whether it takes every Java exception. */
		boolean all;

		/** Whether it may take a condition that is no Java exception. */
		boolean lisp;

	}

	private final IdentityHashMap<LispVal, Catch> catches = new IdentityHashMap<>();

	private static final Set<String> EVERY_CONDITION = Set.of("ERROR", "CONDITION", "SERIOUS-CONDITION", "T");

	private Catch catchOf(LispVal spec) {
		Catch known = this.catches.get(spec);
		if (known != null) {
			return known;
		}
		Catch made = new Catch();
		made.lisp = true;
		if (spec instanceof LispTrue) {
			made.all = true;
		}
		else if (spec instanceof LispSymbol symbol) {
			made.all = EVERY_CONDITION.contains(symbol.name());
			if ("RONTOLISP::%JAVA-THROWABLE".equals(symbol.name())) {
				made.all = true;
				made.lisp = false;
			}
			else if (!made.all) {
				made.tests = List.of();
			}
		}
		else if (spec instanceof LispCons satisfies && "SATISFIES".equals(head(satisfies))
				&& satisfies.cdr() instanceof LispCons named && named.car() instanceof LispSymbol predicate) {
			Defun defun = this.defuns.get(predicate.name());
			if (defun != null) {
				escapeDefun(defun);
				parseCatch(defun, made);
			}
		}
		this.catches.put(spec, made);
		return made;
	}

	/**
	 * The shape of a catch predicate: {@code (X? thrown)} or
	 * {@code (let ((v thrown)) (or (X? v) ..))}, {@code thrown} being
	 * {@code (%java-thrown c)} or {@code (or (%java-thrown c) (%lisp-error c))}.
	 */
	private void parseCatch(Defun defun, Catch made) {
		if (defun.params.required.size() != 1 || !(defun.body instanceof LispCons body)
				|| !(body.cdr() instanceof LispNil) || !(body.car() instanceof LispCons form)) {
			return;
		}
		String condition = defun.params.required.get(0);
		List<Defun> tests = new ArrayList<>();
		List<Struct> classes = new ArrayList<>();
		LispVal thrown;
		if ("LET".equals(head(form)) && form.cdr() instanceof LispCons bindings
				&& bindings.car() instanceof LispCons list && list.cdr() instanceof LispNil
				&& list.car() instanceof LispCons pair && pair.car() instanceof LispSymbol var
				&& pair.cdr() instanceof LispCons init && bindings.cdr() instanceof LispCons letBody
				&& letBody.cdr() instanceof LispNil && "OR".equals(head(letBody.car()))) {
			thrown = init.car();
			for (LispVal test = ((LispCons) letBody.car()).cdr(); test instanceof LispCons t; test = t.cdr()) {
				if (!(t.car() instanceof LispCons call) || !(call.cdr() instanceof LispCons arg)
						|| !(arg.cdr() instanceof LispNil) || !(arg.car() instanceof LispSymbol subject)
						|| !subject.name().equals(var.name()) || !typeTest(call.car(), tests, classes)) {
					return;
				}
			}
		}
		else if (form.cdr() instanceof LispCons arg && arg.cdr() instanceof LispNil
				&& typeTest(form.car(), tests, classes)) {
			thrown = arg.car();
		}
		else {
			return;
		}
		boolean lisp;
		if (isThrownOf(thrown, condition)) {
			lisp = false;
		}
		else if ("OR".equals(head(thrown)) && ((LispCons) thrown).cdr() instanceof LispCons first
				&& isThrownOf(first.car(), condition) && first.cdr() instanceof LispCons second
				&& second.cdr() instanceof LispNil && "%lisp-error".equals(head(second.car()))) {
			lisp = true;
		}
		else {
			return;
		}
		made.tests = tests;
		made.classes = classes;
		made.lisp = lisp;
	}

	/**
	 * Whether a name is a type test -- a function that is one, a structure's predicate
	 * --, added to the tests or the classes.
	 */
	private boolean typeTest(LispVal name, List<Defun> tests, List<Struct> classes) {
		if (!(name instanceof LispSymbol test)) {
			return false;
		}
		Defun tested = this.defuns.get(test.name());
		if (tested != null) {
			if (tested.typeTest) {
				tests.add(tested);
			}
			return tested.typeTest;
		}
		Struct predicate = this.predicates.get(test.name());
		if (predicate != null) {
			classes.add(predicate);
		}
		return predicate != null;
	}

	private static boolean isThrownOf(LispVal form, String condition) {
		return "RONTOLISP::%JAVA-THROWN".equals(head(form)) && ((LispCons) form).cdr() instanceof LispCons arg
				&& arg.cdr() instanceof LispNil && arg.car() instanceof LispSymbol subject
				&& subject.name().equals(condition);
	}

	/** Whether a thrown exception passes a clause: true, false, or null for either. */
	private @Nullable Boolean caughtBy(Catch clause, El thrown) {
		if (clause.all) {
			return Boolean.TRUE;
		}
		List<Defun> tests = clause.tests;
		if (tests == null) {
			return null;
		}
		for (Struct predicate : clause.classes) {
			if (passesStruct(predicate, thrown)) {
				return Boolean.TRUE;
			}
		}
		boolean unknown = false;
		for (Defun test : tests) {
			Boolean passes = passesDefun(test, thrown);
			if (Boolean.TRUE.equals(passes)) {
				return Boolean.TRUE;
			}
			unknown |= passes == null;
		}
		return unknown ? null : Boolean.FALSE;
	}

	private Value handlerCase(LispVal rest, @Nullable Scope scope) {
		if (!(rest instanceof LispCons protectedForm)) {
			return Value.TOP;
		}
		Value outer = this.raised;
		this.raised = Value.BOTTOM;
		this.after = null;
		Value result = eval(protectedForm.car(), scope);
		// where no clause runs, what follows sees the scope the protected form leaves
		Scope protectedAfter = isBranch(protectedForm.car()) ? this.after : null;
		boolean clauseRuns = false;
		Value left = join(this.raised, read(this.ambient));
		this.raised = outer;
		for (LispVal item = protectedForm.cdr(); item instanceof LispCons c; item = c.cdr()) {
			if (!(c.car() instanceof LispCons clause) || !(clause.cdr() instanceof LispCons vars)) {
				continue;
			}
			Catch kind = catchOf(clause.car());
			Value passing = Value.BOTTOM;
			if (left.top) {
				passing = anywhere(kind);
				if (kind.all) {
					left = Value.BOTTOM;
				}
			}
			else {
				List<El> kept = new ArrayList<>();
				for (El el : left.els) {
					Boolean caught = caughtBy(kind, el);
					if (!Boolean.FALSE.equals(caught)) {
						passing = join(passing, Value.of(el));
					}
					if (!Boolean.TRUE.equals(caught)) {
						kept.add(el);
					}
				}
				if (kept.size() != left.els.length) {
					left = kept.isEmpty() ? Value.BOTTOM : new Value(kept.toArray(El[]::new), false);
				}
			}
			if (this.opaque == 0 && !kind.lisp && passing.isBottom()) {
				// no exception the protected form throws passes this clause
				cut(vars.cdr(), clause.car());
				continue;
			}
			Caught caught = caught(clause);
			caught.lisp |= kind.lisp;
			write(caught.thrown, passing);
			Scope inner = scope;
			if (vars.car() instanceof LispCons v && v.car() instanceof LispSymbol name) {
				inner = bindVar(scope, name.name(), Value.of(caught), v);
			}
			clauseRuns = true;
			result = join(result, body(vars.cdr(), inner));
		}
		raise(left);
		this.after = clauseRuns || this.opaque > 0 ? null : protectedAfter;
		return result;
	}

	/** The exceptions thrown anywhere that pass a clause. */
	private Value anywhere(Catch kind) {
		Value everywhere = read(this.thrownAnywhere);
		List<Defun> tests = kind.tests;
		if (kind.all || tests == null) {
			return everywhere;
		}
		Value passing = Value.BOTTOM;
		if (!everywhere.top) {
			for (El el : everywhere.els) {
				if (!Boolean.FALSE.equals(caughtBy(kind, el))) {
					passing = join(passing, Value.of(el));
				}
			}
			return passing;
		}
		for (Defun test : tests) {
			passing = join(passing, passingTop(test, false));
		}
		for (Struct predicate : kind.classes) {
			passing = join(passing, read(predicate.existing));
		}
		return passing;
	}

	/** A thrown value as the classes it is of: an exception is known by its class. */
	private Value classesOf(Value thrown) {
		if (thrown.top) {
			return anyThrown();
		}
		Value result = Value.BOTTOM;
		for (El el : thrown.els) {
			Struct struct = classOf(el);
			result = join(result, struct == null ? anyThrown() : Value.of(anyOf(struct)));
		}
		return result;
	}

	/**
	 * What is thrown where nothing says what: an instance of a class of exceptions that
	 * has one.
	 */
	private Value anyThrown() {
		Struct throwable = this.structs.get("java.lang.Throwable");
		return throwable == null ? Value.TOP : read(throwable.existing);
	}

	private Caught caught(LispCons clause) {
		IdentityHashMap<LispCons, Caught> all = this.current.caught;
		if (all == null) {
			all = new IdentityHashMap<>();
			this.current.caught = all;
		}
		Caught known = all.get(clause);
		if (known == null) {
			known = new Caught(this.nextId++);
			all.put(clause, known);
		}
		return known;
	}

	/**
	 * {@code (error datum ..)}, or {@code (%error text)}: never returns; a Java exception
	 * where the datum is one.
	 */
	private Value evalError(LispVal rest, @Nullable Scope scope) {
		List<Value> args = values(rest, scope);
		if (blocked(args)) {
			return Value.BOTTOM;
		}
		if (rest instanceof LispCons datum && "RONTOLISP::%JAVA-THROWABLE".equals(designator(datum.car()))) {
			Value object = Value.TOP;
			Value describe = Value.BOTTOM;
			int at = 1;
			for (LispVal key = datum.cdr(); key instanceof LispCons k && k.cdr() instanceof LispCons v
					&& at + 1 < args.size(); key = v.cdr(), at += 2) {
				if (k.car() instanceof LispSymbol named && ":OBJECT".equals(named.name())) {
					object = args.get(at + 1);
				}
				else if (k.car() instanceof LispSymbol named && ":TO-STRING".equals(named.name())) {
					describe = args.get(at + 1);
				}
			}
			if (!(this.current.code instanceof Defun defun && defun.intrinsic) || this.current.escaped) {
				throwJava(object, describe);
			}
		}
		else if (!args.isEmpty()) {
			Value datum = args.get(0);
			if (datum.top) {
				raise(read(this.thrownAnywhere));
			}
			else {
				for (El el : datum.els) {
					if (el instanceof Caught caught) {
						raise(read(caught.thrown));
					}
				}
			}
		}
		return Value.BOTTOM;
	}

	/** A Java exception thrown: the walk's, and its describer's call with it. */
	private void throwJava(Value object, Value describe) {
		Value thrown = classesOf(notNil(object));
		raise(thrown);
		write(this.thrownAnywhere, thrown);
		write(this.describers, describe);
		if (!describe.isBottom()) {
			Value outer = this.raised;
			funcall(describe, List.of(thrown), false, null);
			this.raised = outer;
		}
	}

	/** {@code (%java-thrown c)}: the Java exception a condition holds, or nil. */
	private Value thrownOf(Value condition) {
		if (condition.top) {
			return join(read(this.thrownAnywhere), NIL);
		}
		Value result = Value.BOTTOM;
		for (El el : condition.els) {
			if (el instanceof Caught caught) {
				result = join(result, read(caught.thrown));
				if (caught.lisp) {
					result = join(result, NIL);
				}
			}
			else {
				result = join(result, join(read(this.thrownAnywhere), NIL));
			}
		}
		return result;
	}

	// --- data
	// ---------------------------------------------------------------------------

	/** The values of arguments, in order, up to one that never has a value. */
	private List<Value> values(LispVal args, @Nullable Scope scope) {
		int count = 0;
		for (LispVal item = args; item instanceof LispCons; item = ((LispCons) item).cdr()) {
			count++;
		}
		List<Value> out = new ArrayList<>(count);
		for (LispVal item = args; item instanceof LispCons c; item = c.cdr()) {
			Value v = eval(c.car(), scope);
			if (v.isBottom()) {
				if (this.opaque == 0) {
					out.add(v);
					break;
				}
				v = Value.TOP;
			}
			out.add(v);
		}
		return out;
	}

	/**
	 * The arguments of a call of a function, recorded: the call is dead where no walk
	 * makes it -- one of its arguments never returns --, and what no walk evaluated of it
	 * with it ({@link #deadCalls}).
	 */
	private List<Value> argumentsOf(LispCons site, LispVal args, @Nullable Scope scope) {
		List<Value> values = values(args, scope);
		recorded(site, values, !blocked(values));
		return values;
	}

	/**
	 * A call recorded by this walk: made, or not -- an argument never returning, the
	 * callee refusing what it is called on -- with the arguments a run may evaluate.
	 */
	private void recorded(LispCons site, List<Value> values, boolean made) {
		int[] seen = this.calls.get(site);
		if (seen == null) {
			seen = new int[2];
			this.calls.put(site, seen);
		}
		if (made && !this.heldCalls.contains(site)) {
			seen[1] = 1;
		}
		else {
			seen[0] = Math.max(seen[0], values.size());
		}
	}

	/** Whether an argument never has a value: the call is none any run makes. */
	private static boolean blocked(List<Value> values) {
		for (int i = 0, n = values.size(); i < n; i++) {
			if (values.get(i).isBottom()) {
				return true;
			}
		}
		return false;
	}

	private Value quoted(LispVal datum) {
		if (datum instanceof LispSymbol named) {
			nameQuoted(named.name());
			return immediate(datum);
		}
		if (datum instanceof LispCons || datum instanceof LispArray) {
			if (this.scanned.put((LispVal) datum, Boolean.TRUE) == null) {
				ArrayDeque<LispVal> work = new ArrayDeque<>();
				work.push(datum);
				while (!work.isEmpty()) {
					LispVal next = work.pop();
					if (next instanceof LispSymbol named) {
						nameQuoted(named.name());
					}
					else if (next instanceof LispCons c) {
						work.push(c.cdr());
						work.push(c.car());
					}
					else if (next instanceof LispArray array) {
						for (LispVal element : data(array)) {
							if (element != null) {
								work.push(element);
							}
						}
					}
				}
			}
		}
		return valueOf(datum);
	}

	/** A quoted symbol that names a function: a call of anything may call it. */
	private void nameQuoted(String name) {
		Defun defun = this.defuns.get(name);
		if (defun != null && this.quotedNames.add(name) && this.anythingCalled) {
			escapeDefun(defun);
		}
	}

	/**
	 * The built-ins that answer a string, a number, a character, a stream: never nil,
	 * never an object.
	 */
	private static final Set<String> DATA_RESULTS = Set.of("MAKE-STRING", "%STRING-CONCAT", "PRINC-TO-STRING",
			"PRIN1-TO-STRING", "WRITE-TO-STRING", "STRING", "STRING-UPCASE", "STRING-DOWNCASE", "%SUBSTRING", "%STRING",
			"%DECIMAL-PIECE", "%NORMALIZE-STRING", "%STRING-UPCASE-PIECE", "%STRING-DOWNCASE-PIECE", "%PRINC-PIECE",
			"%PRIN1-PIECE", "%PRINC-TO-STRING", "%PRIN1-TO-STRING", "%SHORTEST-DECIMAL", "%SHORTEST-GENERAL",
			"%SHORTEST-SCIENTIFIC", "%DOUBLE-TEXT", "%SINGLE-TEXT", "GET-OUTPUT-STREAM-STRING",
			"%STRING-STREAM-CONTENTS", "%PRINT-IN-BASE", "%SYMBOL-NAME", "MAKE-STRING-OUTPUT-STREAM",
			"MAKE-STRING-INPUT-STREAM", "STRING-TRIM", "STRING-LEFT-TRIM", "STRING-RIGHT-TRIM", "RONTOLISP:MAKE-MUTEX",
			"RONTOLISP::%RANDOM-BYTE", "RONTOLISP::%RANDOM-LONG", "RANDOM", "GET-UNIVERSAL-TIME",
			"GET-INTERNAL-REAL-TIME", "LENGTH", "+", "-", "*", "/", "1+", "1-", "TRUNCATE", "FLOOR", "CEILING", "ROUND",
			"REM", "MOD", "ABS", "MAX", "MIN", "EXPT", "CHAR-CODE", "CODE-CHAR", "CHAR", "SCHAR", "%STRING-CODE",
			"%STRING-HASH", "INTEGER-LENGTH", "%SINGLE-FLOAT", "FLOAT", "CHAR-UPCASE", "CHAR-DOWNCASE", "%NANO-TIME",
			"%UNIX-NANO-TIME", "SIGNUM", "LOGCOUNT", "ARRAY-RANK", "ARRAY-TOTAL-SIZE", "FILL-POINTER",
			"HASH-TABLE-COUNT", "NUMERATOR", "DENOMINATOR", "SXHASH", "INTEGER-DECODE-FLOAT", "SCALE-FLOAT", "SQRT",
			"EXP", "LOG", "SIN", "COS", "TAN", "ATAN", "ASIN", "ACOS", "%STRICT-MATH", "GCD", "LCM", "ISQRT", "FFLOOR",
			"FCEILING", "FROUND", "FTRUNCATE", "DECODE-FLOAT", "FLOAT-DIGITS", "RATIONAL", "RATIONALIZE", "DPB", "LDB",
			"LOGANDC1", "LOGANDC2", "LOGEQV", "%REVERSED-CHARS-TO-STRING");

	/** The built-ins that answer t or nil. */
	private static final Set<String> BOOLEAN_RESULTS = Set.of("EQUAL", "EQUALP", "CHAR=", "CHAR/=", "STRING=",
			"STRING-EQUAL", "ENDP", "ZEROP", "PLUSP", "MINUSP", "EVENP", "ODDP", "LOGBITP", "ARRAY-HAS-FILL-POINTER-P",
			"ADJUSTABLE-ARRAY-P", "CHAR<", "CHAR>", "CHAR<=", "CHAR>=", "UPPER-CASE-P", "LOWER-CASE-P", "ALPHA-CHAR-P",
			"ALPHANUMERICP", "%OBJ-P", "CHAR-EQUAL", "%ARRAYP", "%ARRAY-TYPE-P", "RONTOLISP:STREAMP",
			"RONTOLISP:FUTUREP", "BOTH-CASE-P", "GRAPHIC-CHAR-P", "STREAMP", "SUBTYPEP", "LOGTEST", "CLOSE",
			"RONTOLISP:MUTEX-ACQUIRE", "RONTOLISP:MUTEX-RELEASE", "REMHASH");

	/** The built-ins that answer a string, a number, a character -- or nil. */
	private static final Set<String> DATA_OR_NIL = Set.of("FORMAT", "%HOST-GETENV", "%HOST-GETCWD", "WRITE-STRING",
			"WRITE-LINE", "WRITE-CHAR", "TERPRI", "FINISH-OUTPUT", "FORCE-OUTPUT", "%STRING-SEARCH", "SEARCH",
			"ARRAY-DIMENSIONS", "ARRAY-DIMENSION", "CHAR-NAME", "NAME-CHAR", "SLEEP", "DIGIT-CHAR-P", "PARSE-INTEGER",
			"POSITION", "POSITION-IF", "DIGIT-CHAR", "MISMATCH", "LIST-LENGTH", "STRING<", "STRING>", "STRING<=",
			"STRING>=", "STRING/=", "UNREAD-CHAR", "%OBJ-SLOT-INDEX");

	/**
	 * The data-structure, string and arithmetic operators of {@link #evalCons}, split off
	 * to stay under HotSpot's 8,000-byte HugeMethodLimit.
	 */
	private Value evalDataCons(LispCons cons, String op, LispVal rest, @Nullable Scope scope) {
		Target target = this.targets.get(op);
		int kind = target == null ? 0 : target.kind;
		if ((kind & (OP_DATA | OP_BOOLEAN | OP_DATA_OR_NIL)) != 0) {
			List<Value> args = argumentsOf(cons, rest, scope);
			if (blocked(args)) {
				return Value.BOTTOM;
			}
			if (this.fine && ("REMHASH".equals(op) || "CLRHASH".equals(op))) {
				removesKeys(args.get(args.size() - 1));
			}
			if ((kind & OP_BOOLEAN) != 0) {
				return "EQUAL".equals(op) && args.size() == 2 ? equal(args.get(0), args.get(1)) : BOOL;
			}
			if ((kind & OP_DATA_OR_NIL) != 0) {
				called(args);
				return OTHER_OR_NIL;
			}
			if ((kind & OP_CONSTANT) != 0) {
				Value evaluated = constantCall(op, args);
				if (evaluated != null) {
					return evaluated;
				}
			}
			if ((kind & OP_LENGTH) != 0 && args.size() == 1) {
				Value lengths = heapLengths(args.get(0));
				if (lengths != null) {
					return lengths;
				}
			}
			if ((kind & OP_REM) != 0) {
				Value remainders = remainders(args);
				if (remainders != null) {
					return remainders;
				}
			}
			return OTHER;
		}
		switch (op) {
			case "%OBJ-IS" -> {
				return typeTest(cons, scope);
			}
			case "%OBJ-WHICH" -> {
				return which(cons, scope);
			}
			case "=", "/=", "<", ">", "<=", ">=" -> {
				List<Value> args = argumentsOf(cons, rest, scope);
				return blocked(args) ? Value.BOTTOM : arithmeticTest(op, args);
			}
			case "CAR", "CDR", "FIRST", "REST" -> {
				Value object = rest instanceof LispCons o ? eval(o.car(), scope) : Value.TOP;
				return consPart(object, "CAR".equals(op) || "FIRST".equals(op));
			}
			case "%SCHAR-SET" -> {
				List<Value> args = argumentsOf(cons, rest, scope);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				rebound(rest, arg(args, 0), scope);
				return builtin(cons, op, args);
			}
			default -> {
			}
		}
		if ((kind & OP_TYPE_PREDICATE) != 0) {
			return typeTest(cons, scope);
		}
		Item local = Scope.fn(scope, op);
		if ((kind & OP_CALLABLE) != 0 || local != null) {
			return call(cons, op, rest, scope, target == null ? null : target.callable, local);
		}
		// a built-in function's arguments, in order: a call of one whose argument never
		// returns is made by no run. An operator the walk does not know may be a macro.
		List<Value> args = (kind & OP_SAME) != 0 || op.startsWith("%CHECK-KEYWORDS-") ? argumentsOf(cons, rest, scope)
				: values(rest, scope);
		if (blocked(args)) {
			return Value.BOTTOM;
		}
		return builtin(cons, op, args);
	}

	private static Value arg(List<Value> args, int index) {
		return index < args.size() ? args.get(index) : Value.TOP;
	}

	/** A built-in called with its arguments' values. */
	private Value builtin(LispCons site, String op, List<Value> args) {
		switch (op) {
			case "%OBJ-NEW" -> {
				String tag = site.cdr() instanceof LispCons t ? designator(t.car()) : null;
				Struct struct = tag == null ? null : this.structs.get(structureOf(tag));
				if (struct == null) {
					if (am.ik.rontolisp.LispLayout.SYNONYM_STREAM_TAG.equals(tag)) {
						write(this.synonymReaders, arg(args, 2));
					}
					note("%obj-new of a tag no structure has");
					for (int i = 1; i < args.size(); i++) {
						handOut(args.get(i));
					}
					return Value.TOP;
				}
				Value held = NIL;
				for (int i = 1; i < args.size(); i++) {
					held = join(held, args.get(i));
				}
				New made = newAt(struct, site, this.current.ctx, null);
				fresh(struct);
				for (int i = 0; i < struct.slots.length; i++) {
					writeOwn(cell(made, i), made.handed, struct, i, held);
					write(all(struct, i), held);
				}
				return Value.of(made);
			}
			case "%OBJ-TAG" -> {
				return tagOf(arg(args, 0));
			}
			case "%OBJ-BARE-NAME" -> {
				return structureNameOf(arg(args, 0));
			}
			case "SYMBOL-NAME" -> {
				Value symbol = arg(args, 0);
				if (symbol.top) {
					return OTHER;
				}
				Value result = Value.BOTTOM;
				for (El el : symbol.els) {
					result = join(result, el instanceof Imm imm && imm.value instanceof LispSymbol named
							? Value.of(imm("n" + named.name(), new LispString(named.name()))) : OTHER);
				}
				return result;
			}
			case "SLOT-VALUE" -> {
				LispVal named = args.size() == 2 ? constant(args.get(1)) : null;
				if (named instanceof LispSymbol slot) {
					return slotByName(args.get(0), bare(slot.name()));
				}
				note("a slot read by a computed name");
				return Value.TOP;
			}
			case "COPY-STRUCTURE" -> {
				return copied(arg(args, 0), site);
			}
			case "%OBJ-REF" -> {
				return args.size() < 2 ? Value.TOP : slotByIndex(args.get(0), args.get(1));
			}
			case "%OBJ-SET" -> {
				Value value = arg(args, 2);
				if (args.size() > 1) {
					writeSlotByIndex(args.get(0), args.get(1), value);
				}
				return value;
			}
			case "%OBJ-SLOTS" -> {
				return listOf(site, everySlot(arg(args, 0)));
			}
			case "AREF", "SVREF", "ROW-MAJOR-AREF", "ELT" -> {
				return element(arg(args, 0), args.size() == 2 ? args.get(1) : null);
			}
			case "NTH" -> {
				return join(items(arg(args, 1)), NIL);
			}
			case "CADR", "SECOND", "THIRD", "FOURTH", "FIFTH", "SIXTH", "CADDR", "CAAR", "CDAR", "CADAR" -> {
				if (!args.isEmpty() && args.get(0).handed) {
					// a part of what was handed out is handed out (an instance kept apart
					// beside it is no list)
					return Value.ESCAPED;
				}
				if (args.isEmpty() || args.get(0).top) {
					return Value.TOP;
				}
				// a part of a part of a list of the heap is anything, which the list is
				// handed out with
				return hasRef(args.get(0)) ? join(args.get(0), Value.TOP)
						: join(items(args.get(0)), join(tails(args.get(0)), NIL));
			}
			case "CDDR", "LAST", "BUTLAST" -> {
				return tails(arg(args, 0));
			}
			case "NTHCDR", "MEMBER" -> {
				called(args);
				return tails(arg(args, 1));
			}
			case "ASSOC", "FIND", "FIND-IF", "GETF" -> {
				called(args);
				Value from = "GETF".equals(op) ? arg(args, 0) : arg(args, 1);
				Value found = join(items(from), NIL);
				return "GETF".equals(op) && args.size() > 2 ? join(found, args.get(2)) : found;
			}
			case "%ASET" -> {
				Value value = args.isEmpty() ? Value.TOP : args.get(args.size() - 1);
				if (!args.isEmpty()) {
					writeElement(args.get(0), args.size() == 3 ? args.get(1) : null, value);
				}
				return value;
			}
			case "GETHASH" -> {
				Value found = args.size() < 2 ? Value.TOP : gethash(args.get(0), args.get(1));
				return args.size() > 2 ? join(found, args.get(2)) : found;
			}
			case "%PUTHASH" -> {
				if (args.size() == 3) {
					puthash(args.get(0), args.get(1), args.get(2));
				}
				return arg(args, 2);
			}
			case "RPLACA", "RPLACD" -> {
				if (args.size() == 2) {
					writeCons(args.get(0), "RPLACA".equals(op), args.get(1));
				}
				return arg(args, 0);
			}
			case "VECTOR-PUSH", "VECTOR-PUSH-EXTEND" -> {
				if (args.size() >= 2) {
					writeElement(args.get(1), null, args.get(0));
				}
				return OTHER_OR_NIL;
			}
			case "FILL" -> {
				if (args.size() >= 2) {
					writeElement(args.get(0), null, args.get(1));
				}
				return writtenWhole(arg(args, 0));
			}
			case "REPLACE" -> {
				if (args.size() >= 2) {
					writeElement(args.get(0), null, items(args.get(1)));
				}
				return writtenWhole(arg(args, 0));
			}
			case "ADJUST-ARRAY" -> {
				Value held = Value.BOTTOM;
				for (int i = 2; i < args.size(); i++) {
					held = join(held, args.get(i));
				}
				if (!args.isEmpty()) {
					writeElement(args.get(0), null, held);
				}
				return writtenWhole(arg(args, 0));
			}
			case "CONS" -> {
				return madeWith(site, KIND_CONS, arg(args, 0), arg(args, 1));
			}
			case "LIST", "LIST*", "MAKE-LIST" -> {
				if ("LIST".equals(op) && args.isEmpty()) {
					return NIL;
				}
				Value held = Value.BOTTOM;
				int cars = "LIST*".equals(op) ? args.size() - 1 : args.size();
				for (int i = "MAKE-LIST".equals(op) ? 1 : 0; i < cars; i++) {
					held = join(held, args.get(i));
				}
				Made made = madeAt(site, makingCtx(), KIND_CONS);
				hold(made, "MAKE-LIST".equals(op) ? join(held, NIL) : held);
				tail(made, join(Value.of(made), "LIST*".equals(op) ? args.get(args.size() - 1) : NIL));
				return "MAKE-LIST".equals(op) ? join(Value.of(made), NIL) : Value.of(made);
			}
			case "VECTOR" -> {
				Value held = Value.BOTTOM;
				for (Value arg : args) {
					held = join(held, arg);
				}
				return madeWith(site, KIND_VECTOR, held, Value.BOTTOM);
			}
			case "MAKE-ARRAY" -> {
				return makeArray(site, args);
			}
			case "MAKE-HASH-TABLE" -> {
				called(args);
				return madeWith(site, KIND_TABLE, Value.BOTTOM, Value.BOTTOM);
			}
			case "COPY-SEQ", "SUBSEQ", "REVERSE", "COPY-LIST", "APPEND", "COERCE", "REMOVE", "REMOVE-IF",
					"REMOVE-IF-NOT", "DELETE", "DELETE-IF", "NREVERSE", "SORT", "STABLE-SORT", "CONCATENATE", "NCONC",
					"SUBSTITUTE", "REMOVE-DUPLICATES", "DELETE-DUPLICATES", "COPY-TREE", "COPY-ALIST", "MAPCAR", "MAPC",
					"MAPCAN", "MAP", "ADJOIN", "REVAPPEND", "NRECONC", "LDIFF", "UNION", "INTERSECTION",
					"SET-DIFFERENCE", "MERGE" -> {
				return sequence(site, op, args);
			}
			case "MAPHASH" -> {
				if (args.size() == 2) {
					funcall(args.get(0), List.of(keysOf(args.get(1)), items(args.get(1))), false, null);
				}
				return NIL;
			}
			case "%MASK-SIGNED-FIELD" -> {
				return masked(arg(args, 0), arg(args, 1));
			}
			case "LOGAND", "LOGIOR", "LOGXOR", "ASH", "LOGNOT" -> {
				return folded(op, args);
			}
			case "FUNCTIONP" -> {
				return testValue(arg(args, 0), el -> builtinPasses("FUNCTIONP", el), null);
			}
			case "IDENTITY" -> {
				return arg(args, 0);
			}
			case "ARRAY-ELEMENT-TYPE" -> {
				// what the array may hold, none of its elements: a symbol, or a list of a
				// symbol and integers, which nothing the walk keeps is -- the array is
				// not handed out
				return Value.ESCAPED;
			}
			case "%ARRAY-JAVA-CLASS" -> {
				if (args.size() == 2) {
					// of whichever array, a later question finds it
					write(this.classesGiven, args.get(1));
					return join(args.get(1), NIL);
				}
				return arrayClass(arg(args, 0));
			}
			case "RONTOLISP::%JAVA-THROWABLE-DESCRIBE" -> {
				return read(this.describers);
			}
			case "RONTOLISP::%JAVA-THROWABLE-OBJECT" -> {
				return notNil(thrownOf(arg(args, 0)));
			}
			default -> {
				return unknown(op, args);
			}
		}
	}

	/** The classes reached code gives arrays ({@code %array-java-class}), of any. */
	private final Cell classesGiven = new Cell();

	/** The class the start-up gave an array of the heap, by the array. */
	private Map<LispVal, LispVal> arrayClasses = Map.of();

	/**
	 * Tells the walk the class each array of the heap was given.
	 * @param classes the classes, by the array's identity
	 */
	void arrayClasses(IdentityHashMap<LispVal, LispVal> classes) {
		this.arrayClasses = classes;
	}

	/**
	 * The class an array was given, nil for none: what the start-up gave it, of an array
	 * of the heap, what a question gave it, of one it made, or what reached code gives
	 * any array.
	 */
	private Value arrayClass(Value array) {
		if (array.isBottom()) {
			return Value.BOTTOM;
		}
		Value result = join(read(this.classesGiven), NIL);
		if (array.top) {
			for (LispVal given : this.arrayClasses.values()) {
				result = join(result, valueOf(given));
			}
			return result;
		}
		for (El el : array.els) {
			if (el instanceof Ref ref && ref.object instanceof LispArray of) {
				LispVal given = ref.anew ? of.javaClass() : this.arrayClasses.get(of);
				if (given != null) {
					result = join(result, valueOf(given));
				}
			}
		}
		return result;
	}

	/**
	 * A built-in the walk knows nothing of: it may call a function it is handed, and
	 * answer anything.
	 */
	private Value unknown(String op, List<Value> args) {
		note("built-in " + op);
		writesInPlace(op, args);
		// what it is handed is handed out: a function it may call, a container it may
		// read and write; and it answers nothing else the walk keeps to itself
		for (Value arg : args) {
			escape(arg);
		}
		return Value.ESCAPED;
	}

	/** The functions among a built-in's arguments: it may call each with anything. */
	private void called(List<Value> args) {
		for (Value arg : args) {
			if (!arg.top) {
				for (El el : arg.els) {
					if (isCallable(el)) {
						escape(Value.of(el));
					}
				}
			}
		}
	}

	/** Whether an element is a function of the program, or names one. */
	private boolean isCallable(El el) {
		return el instanceof Fn || el instanceof Lam || el instanceof Ref ref && ref.isFunction()
				|| el instanceof Imm imm && imm.value instanceof LispSymbol named
						&& this.defuns.containsKey(named.name());
	}

	private static boolean hasRef(Value value) {
		for (El el : value.els) {
			if (el instanceof Ref) {
				return true;
			}
		}
		return false;
	}

	/** {@code (%obj-tag object)}: the symbol naming an instance's structure, or nil. */
	private Value tagOf(Value object) {
		return ofStructures(object, struct -> {
			String tag = STRUCT_PREFIX + struct.name;
			return imm("s" + tag, new LispSymbol(tag));
		});
	}

	/**
	 * {@code (%obj-bare-name object)}: the name of an instance's structure, or nil. Only
	 * a program whose structures are all bare asks.
	 */
	private Value structureNameOf(Value object) {
		return ofStructures(object, struct -> imm("n" + struct.name, new LispString(struct.name)));
	}

	private Value ofStructures(Value object, java.util.function.Function<Struct, Imm> told) {
		if (object.top) {
			// a symbol, a string or nil, whatever it is of: data
			return Value.ESCAPED;
		}
		Value result = Value.BOTTOM;
		for (El el : object.els) {
			Struct struct = classOf(el);
			if (struct != null) {
				result = join(result, Value.of(told.apply(struct)));
			}
			else if (el instanceof Caught || el == OTHER_EL) {
				return Value.ESCAPED;
			}
			else {
				result = join(result, NIL);
			}
		}
		return result;
	}

	/**
	 * {@code (make-array n :initial-element x :initial-contents c ..)}: a vector holding
	 * what it is made with.
	 */
	private Value makeArray(LispCons site, List<Value> args) {
		Value held = Value.BOTTOM;
		boolean data = false;
		boolean typed = false;
		boolean initial = false;
		LispVal form = site.cdr() instanceof LispCons dims ? dims.cdr() : LispNil.INSTANCE;
		for (int i = 1; i + 1 < args.size() && form instanceof LispCons key
				&& key.cdr() instanceof LispCons value; i += 2, form = value.cdr()) {
			String keyword = key.car() instanceof LispSymbol named ? named.name() : "";
			switch (keyword) {
				case ":INITIAL-ELEMENT" -> {
					held = join(held, args.get(i + 1));
					initial = true;
				}
				case ":INITIAL-CONTENTS" -> {
					held = join(held, items(args.get(i + 1)));
					initial = true;
				}
				case ":ELEMENT-TYPE" -> {
					// the leftmost of a repeated keyword counts
					LispVal type = designatorDatum(value.car());
					data = typed ? data : type != null && !(type instanceof LispTrue)
							&& !(type instanceof LispSymbol t && "T".equals(t.name()));
					typed = true;
				}
				case ":ADJUSTABLE", ":FILL-POINTER" -> {
				}
				default -> held = join(held, args.get(i + 1));
			}
		}
		if (data) {
			return OTHER;
		}
		return madeWith(site, KIND_VECTOR, initial ? held : join(held, NIL), Value.BOTTOM);
	}

	private static @Nullable LispVal designatorDatum(LispVal form) {
		return form instanceof LispCons c && "QUOTE".equals(head(c)) && c.cdr() instanceof LispCons d ? d.car() : null;
	}

	/**
	 * A built-in that answers a sequence of what its arguments hold, calling the
	 * functions among them.
	 */
	private Value sequence(LispCons site, String op, List<Value> args) {
		writesInPlace(op, args);
		int typed = TYPED_SEQUENCE.getOrDefault(op, -1);
		String type = typed < 0 ? "LIST" : typeNamed(site, typed);
		if ("COERCE".equals(op) && !type.contains("STRING") && !CONTAINER_TYPES.contains(type)) {
			return unknown(op, args);
		}
		int copied = COPIED_SEQUENCE.getOrDefault(op, -1);
		// a string made is data, no sequence made: the copy of one, or what a call that
		// names no list and no vector answers
		boolean string = !CONTAINER_TYPES.contains(type)
				|| copied >= 0 && copied < args.size() && mayBeString(args.get(copied));
		// a string is a vector, which a coerce to one answers as it is
		boolean itself = string && "COERCE".equals(op) && "VECTOR".equals(type);
		if (string && ("COERCE".equals(op) || "SUBSEQ".equals(op) || "COPY-SEQ".equals(op))) {
			Value rest = withoutStrings(arg(args, 0));
			if (rest.isBottom() && itself) {
				return arg(args, 0);
			}
			if (rest.isBottom() && !"COERCE".equals(op)) {
				return OTHER;
			}
			if (!itself && (rest.isBottom() || rest.only() == NIL_EL)) {
				// nil for the list of a string without a character
				return type.contains("STRING") ? OTHER : OTHER_OR_NIL;
			}
		}
		Value held = Value.BOTTOM;
		Value fn = Value.BOTTOM;
		List<Value> each = new ArrayList<>();
		boolean maps = op.startsWith("MAP") && !"MAP".equals(op);
		for (int i = 0; i < args.size(); i++) {
			Value arg = args.get(i);
			if (i == 0 && maps) {
				fn = arg;
				continue;
			}
			Value inside = items(arg);
			each.add(inside);
			held = join(held, inside);
		}
		if (type.contains("STRING") && ("CONCATENATE".equals(op) || "COERCE".equals(op))) {
			return OTHER;
		}
		if (maps) {
			Value results = funcall(fn, each, false, null);
			if ("MAPC".equals(op)) {
				return arg(args, 1);
			}
			held = "MAPCAN".equals(op) ? items(results) : results;
		}
		else {
			if ("MAP".equals(op) && args.size() > 1) {
				held = funcall(args.get(1), each.subList(Math.min(2, each.size()), each.size()), false, null);
			}
			else if ("SORT".equals(op) || "STABLE-SORT".equals(op) || "MERGE".equals(op)) {
				for (int i = 1; i < args.size(); i++) {
					Value arg = args.get(i);
					if (hasFunction(arg)) {
						funcall(arg, List.of(held, held), false, null);
					}
				}
			}
			else {
				called(args);
			}
		}
		Made made = madeAt(site, makingCtx(), KIND_SEQUENCE);
		hold(made, held);
		Value tail = join(Value.of(made), NIL);
		if ("APPEND".equals(op) || "NCONC".equals(op) || "REVAPPEND".equals(op) || "NRECONC".equals(op)) {
			tail = join(tail, args.isEmpty() ? NIL : args.get(args.size() - 1));
		}
		tail(made, tail);
		Value result = join(Value.of(made), NIL);
		if (string) {
			result = join(result, itself ? strings(arg(args, 0)) : OTHER);
		}
		if ("SORT".equals(op) || "STABLE-SORT".equals(op) || "NREVERSE".equals(op) || "DELETE".equals(op)
				|| "DELETE-IF".equals(op) || "NCONC".equals(op) || "APPEND".equals(op) || "ADJOIN".equals(op)) {
			// the sequence itself may be the answer
			for (Value arg : args) {
				if (!hasFunction(arg)) {
					result = join(result, containersOf(arg));
				}
			}
		}
		return result;
	}

	/**
	 * A write of a character through a place: a variable holding a literal string is left
	 * holding a string made there, the literal as it was
	 * ({@code .kb/string-write-runtime.md}).
	 */
	private void rebound(LispVal place, Value string, @Nullable Scope scope) {
		writesText(string);
		if (!(place instanceof LispCons target) || !(target.car() instanceof LispSymbol variable) || string.top) {
			return;
		}
		for (El el : string.els) {
			if (el instanceof Imm imm && imm.isText()) {
				assign(variable.name(), OTHER, scope);
				return;
			}
		}
	}

	/**
	 * What a built-in that writes a sequence whole answers: the sequence, and for a
	 * literal string the copy the write landed on ({@code .kb/string-write-runtime.md}).
	 */
	private Value writtenWhole(Value sequence) {
		if (sequence.top) {
			return sequence;
		}
		Value result = Value.BOTTOM;
		for (El el : sequence.els) {
			result = join(result, el instanceof Imm imm && imm.isText() ? OTHER : Value.of(el));
		}
		return result;
	}

	/** The built-ins answering a sequence of the type an argument names, and which. */
	private static final Map<String, Integer> TYPED_SEQUENCE = Map.of("CONCATENATE", 0, "MAP", 0, "MERGE", 0, "COERCE",
			1);

	/** The types no string is of, nor of which a string's copy is one. */
	private static final Set<String> CONTAINER_TYPES = Set.of("LIST", "VECTOR", "SIMPLE-VECTOR", "NIL");

	/** The built-ins answering a sequence of the kind they are given, and which. */
	private static final Map<String, Integer> COPIED_SEQUENCE = Map.ofEntries(Map.entry("COPY-SEQ", 0),
			Map.entry("SUBSEQ", 0), Map.entry("REVERSE", 0), Map.entry("NREVERSE", 0), Map.entry("COERCE", 0),
			Map.entry("SORT", 0), Map.entry("STABLE-SORT", 0), Map.entry("REMOVE-DUPLICATES", 0),
			Map.entry("DELETE-DUPLICATES", 0), Map.entry("REMOVE", 1), Map.entry("REMOVE-IF", 1),
			Map.entry("REMOVE-IF-NOT", 1), Map.entry("DELETE", 1), Map.entry("DELETE-IF", 1),
			Map.entry("SUBSTITUTE", 2));

	private static boolean mayBeString(Value value) {
		if (value.top) {
			return true;
		}
		for (El el : value.els) {
			if (el == OTHER_EL || el instanceof Imm imm && imm.isText()) {
				return true;
			}
		}
		return false;
	}

	/** Of a value, its strings: some string, where it is anything. */
	private Value strings(Value value) {
		if (value.top) {
			return OTHER;
		}
		Value strings = Value.BOTTOM;
		for (El el : value.els) {
			if (el == OTHER_EL || el instanceof Imm imm && imm.isText()) {
				strings = join(strings, Value.of(el));
			}
		}
		return strings;
	}

	/** Of a value, what is no string: anything, where it is. */
	private static Value withoutStrings(Value value) {
		if (value.top) {
			return value;
		}
		List<El> rest = new ArrayList<>();
		for (El el : value.els) {
			if (el != OTHER_EL && !(el instanceof Imm imm && imm.isText())) {
				rest.add(el);
			}
		}
		return rest.isEmpty() ? Value.BOTTOM : new Value(rest.toArray(El[]::new), false);
	}

	/** The type an argument of a call names by a quoted symbol, "" for any other. */
	private static String typeNamed(LispCons site, int at) {
		LispVal arg = site.cdr();
		for (int i = 0; i < at && arg instanceof LispCons c; i++) {
			arg = c.cdr();
		}
		if (!(arg instanceof LispCons c)) {
			return "";
		}
		LispVal type = c.car() instanceof LispNil ? c.car() : designatorDatum(c.car());
		return type instanceof LispNil ? "NIL" : type instanceof LispSymbol named ? named.name() : "";
	}

	private boolean hasFunction(Value value) {
		if (value.top) {
			return true;
		}
		for (El el : value.els) {
			if (el == BUILTIN_EL || isCallable(el)) {
				return true;
			}
		}
		return false;
	}

	/** The containers among a value's elements. */
	private Value containersOf(Value value) {
		if (value.top) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : value.els) {
			if (el instanceof Made || el instanceof Ref ref && ref.struct == null && !ref.isFunction()) {
				result = join(result, Value.of(el));
			}
		}
		return result;
	}

	/** {@code (%mask-signed-field n x)}: an integer that fits is itself. */
	private Value masked(Value width, Value value) {
		LispVal bits = constant(width);
		if (value.top || !(bits instanceof LispInteger n) || n.value() < 1 || n.value() > 63) {
			return OTHER;
		}
		Value result = Value.BOTTOM;
		for (El el : value.els) {
			if (el instanceof Imm imm && imm.value instanceof LispInteger i) {
				long shift = 64 - n.value();
				result = join(result, integer((i.value() << shift) >> shift));
			}
			else {
				return OTHER;
			}
		}
		return result;
	}

	/**
	 * The lengths of vectors of the heap, each a simple vector -- no fill pointer, not
	 * adjustable --, whose length no run changes ({@code .kb/adjustable-arrays.md}: an
	 * array that is not adjustable is adjusted into a new one), and of texts; null where
	 * the value may be anything else.
	 */
	private @Nullable Value heapLengths(Value value) {
		if (value.top || value.els.length == 0) {
			return null;
		}
		Value result = Value.BOTTOM;
		for (El el : value.els) {
			Value length;
			if (el instanceof Ref ref && ref.object instanceof LispArray array && !array.adjustable()
					&& !array.hasFillPointer() && array.dimensions().length == 1) {
				length = integer(array.dimensions()[0]);
			}
			else if (el instanceof Imm imm && imm.isText()) {
				length = constantCall("LENGTH", List.of(Value.of(imm)));
			}
			else {
				return null;
			}
			if (length == null) {
				return null;
			}
			result = join(result, length);
		}
		return result;
	}

	/**
	 * {@code rem} of the integers its arguments may be, where they are few and no divisor
	 * is 0: Java's remainder of longs, which truncates as {@code rem} does.
	 */
	private @Nullable Value remainders(List<Value> args) {
		if (args.size() != 2) {
			return null;
		}
		long[][] ints = new long[2][];
		for (int i = 0; i < 2; i++) {
			Value arg = args.get(i);
			if (arg.top || arg.els.length == 0 || arg.els.length > 16) {
				return null;
			}
			ints[i] = new long[arg.els.length];
			for (int j = 0; j < arg.els.length; j++) {
				if (!(arg.els[j] instanceof Imm imm) || !(imm.value instanceof LispInteger v)) {
					return null;
				}
				ints[i][j] = v.value();
			}
		}
		if (ints[0].length * ints[1].length > 64) {
			return null;
		}
		Value result = Value.BOTTOM;
		for (long a : ints[0]) {
			for (long b : ints[1]) {
				if (b == 0) {
					return null;
				}
				result = join(result, integer(a % b));
			}
		}
		return result;
	}

	/** A bit operation over the integers its arguments may be, where they are few. */
	private Value folded(String op, List<Value> args) {
		int needed = "LOGNOT".equals(op) ? 1 : 2;
		if (args.size() != needed) {
			return OTHER;
		}
		long[][] ints = new long[needed][];
		int product = 1;
		for (int i = 0; i < needed; i++) {
			Value arg = args.get(i);
			if (arg.top || arg.els.length == 0 || arg.els.length > 16) {
				return OTHER;
			}
			ints[i] = new long[arg.els.length];
			for (int j = 0; j < arg.els.length; j++) {
				if (!(arg.els[j] instanceof Imm imm) || !(imm.value instanceof LispInteger v)) {
					return OTHER;
				}
				ints[i][j] = v.value();
			}
			product *= arg.els.length;
		}
		if (product > 64) {
			return OTHER;
		}
		Value result = Value.BOTTOM;
		for (long a : ints[0]) {
			if (needed == 1) {
				result = join(result, integer(~a));
				continue;
			}
			for (long b : ints[1]) {
				switch (op) {
					case "LOGAND" -> result = join(result, integer(a & b));
					case "LOGIOR" -> result = join(result, integer(a | b));
					case "LOGXOR" -> result = join(result, integer(a ^ b));
					default -> {
						if (b > 40 || b < -63 || b > 0 && Long.numberOfLeadingZeros(Math.abs(a)) <= b + 1) {
							return OTHER;
						}
						result = join(result, integer(b >= 0 ? a << b : a >> -b));
					}
				}
			}
		}
		return result;
	}

	/**
	 * A comparison of numbers: decided where every pair of the integers each may be is.
	 */
	private Value arithmeticTest(String op, List<Value> args) {
		if (args.size() != 2 || args.get(0).top || args.get(1).top) {
			return BOOL;
		}
		boolean any = false;
		boolean all = true;
		for (El a : args.get(0).els) {
			for (El b : args.get(1).els) {
				if (!(a instanceof Imm x && x.value instanceof LispInteger i)
						|| !(b instanceof Imm y && y.value instanceof LispInteger j)) {
					return BOOL;
				}
				boolean holds = switch (op) {
					case "=" -> i.value() == j.value();
					case "/=" -> i.value() != j.value();
					case "<" -> i.value() < j.value();
					case ">" -> i.value() > j.value();
					case "<=" -> i.value() <= j.value();
					default -> i.value() >= j.value();
				};
				any |= holds;
				all &= holds;
			}
		}
		return all ? T : any ? BOOL : NIL;
	}

	/**
	 * Whether an element is one thing: an immediate that is no string, an object of the
	 * heap.
	 */
	private static boolean isOne(El el) {
		return el instanceof Imm imm && !(imm.value instanceof LispString) || el instanceof Ref ref && !ref.anew
				|| el instanceof Fn;
	}

	/** Whether two elements may be the same thing. */
	private static boolean mayBeSame(El a, El b) {
		if (a == b) {
			return true;
		}
		if (a instanceof Caught || b instanceof Caught) {
			return a instanceof Caught && b instanceof Caught;
		}
		if (a == OTHER_EL || b == OTHER_EL) {
			El other = a == OTHER_EL ? b : a;
			return other instanceof Imm imm && imm.isData();
		}
		if (a instanceof Imm || b instanceof Imm) {
			return false;
		}
		if (a instanceof Group || b instanceof Group) {
			Group group = (Group) (a instanceof Group ? a : b);
			El other = a instanceof Group ? b : a;
			return other instanceof Ref ref ? ref.group == group
					: other instanceof AnyOf any && any.struct == group.struct;
		}
		Struct sa = classOf(a);
		Struct sb = classOf(b);
		if (sa != null || sb != null) {
			if (sa != sb) {
				return false;
			}
			return !(a instanceof Ref && b instanceof Ref || a instanceof Ref && b instanceof New
					|| a instanceof New && b instanceof Ref);
		}
		if (a instanceof Made x && b instanceof Made y) {
			return x.site == y.site;
		}
		if (a instanceof Lam x && b instanceof Lam y) {
			return x.closure.code == y.closure.code;
		}
		boolean fa = a instanceof Fn || a instanceof Lam || a == BUILTIN_EL || a instanceof Ref ra && ra.isFunction();
		boolean fb = b instanceof Fn || b instanceof Lam || b == BUILTIN_EL || b instanceof Ref rb && rb.isFunction();
		if (fa != fb) {
			return false;
		}
		if (fa) {
			// a function of the heap and one named are the same where the names are
			return !(a instanceof Lam || b instanceof Lam) && !(a instanceof Fn && b instanceof Fn)
					&& !(a instanceof Ref ra && b instanceof Ref rb && ra.object instanceof LispLambda la
							&& rb.object instanceof LispLambda lb && la.name() == null && lb.name() == null);
		}
		return !(a instanceof Ref && b instanceof Ref || a instanceof Ref && b instanceof Made
				|| a instanceof Made && b instanceof Ref);
	}

	/**
	 * {@code (equal x y)}: decided where every pair of what the two may be is: a text and
	 * a text by their characters, an immediate and anything by what it is.
	 */
	private Value equal(Value x, Value y) {
		if (x.top || y.top) {
			return BOOL;
		}
		boolean same = false;
		boolean other = false;
		for (El a : x.els) {
			for (El b : y.els) {
				Boolean equal = equal(a, b);
				if (equal == null) {
					return BOOL;
				}
				same |= equal;
				other |= !equal;
			}
		}
		return same && other ? BOOL : same ? T : NIL;
	}

	/** Whether two elements are {@code equal}: true, false, or null for either. */
	private static @Nullable Boolean equal(El a, El b) {
		if (a instanceof Imm && b instanceof Imm) {
			return a == b;
		}
		if (!(a instanceof Imm) && !(b instanceof Imm)) {
			return null;
		}
		Imm imm = (Imm) (a instanceof Imm ? a : b);
		El other = a instanceof Imm ? b : a;
		return switch (other) {
			// a string, a number or a character of the run's
			case Sort sort -> sort == OTHER_EL && imm.isData() ? null : Boolean.FALSE;
			// a sequence a built-in made may be a string
			case Made made -> imm.isText() && made.kind != KIND_CONS && made.kind != KIND_TABLE ? null : Boolean.FALSE;
			case Caught caught -> null;
			default -> Boolean.FALSE;
		};
	}

	private Value compare(LispCons site, LispVal rest, @Nullable Scope scope) {
		List<Value> args = argumentsOf(site, rest, scope);
		if (blocked(args)) {
			return Value.BOTTOM;
		}
		if (args.size() != 2 || args.get(0).top || args.get(1).top) {
			return BOOL;
		}
		Value x = args.get(0);
		Value y = args.get(1);
		if (x.els.length == 1 && y.els.length == 1 && x.els[0] == y.els[0] && isOne(x.els[0])) {
			return T;
		}
		for (El a : x.els) {
			for (El b : y.els) {
				if (mayBeSame(a, b)) {
					return BOOL;
				}
			}
		}
		return NIL;
	}

	/** The name a function designator spells: {@code 'f} or {@code #'f}. */
	private static @Nullable String designator(LispVal form) {
		if (form instanceof LispCons c && c.car() instanceof LispSymbol head
				&& ("QUOTE".equals(head.name()) || "FUNCTION".equals(head.name())) && c.cdr() instanceof LispCons d
				&& d.car() instanceof LispSymbol named) {
			return named.name();
		}
		return null;
	}

	private Value evalTypep(LispCons cons, @Nullable Scope scope) {
		List<Value> args = values(cons.cdr(), scope);
		if (blocked(args)) {
			return Value.BOTTOM;
		}
		LispVal type = args.size() == 2 ? constant(args.get(1)) : null;
		Struct struct = type instanceof LispSymbol named ? this.structs.get(named.name()) : null;
		if (struct != null) {
			return testValue(args.get(0), el -> passesStruct(struct, el),
					() -> read(args.get(0).handed ? struct.handing : struct.existing));
		}
		return BOOL;
	}

	// --- functions
	// ----------------------------------------------------------------------

	private Value function(LispVal target, @Nullable Scope scope) {
		if (target instanceof LispSymbol named) {
			Item local = Scope.fn(scope, named.name());
			if (local != null) {
				return Value.of(lam(local));
			}
			Defun defun = this.defuns.get(named.name());
			if (defun != null) {
				if (this.takenFunctions.add(defun) && this.anythingCalled) {
					escapeDefun(defun);
				}
				return Value.of(fn(defun));
			}
			Struct struct = this.constructors.get(named.name());
			if (struct != null) {
				// a constructor called where the walk keeps no track: its slots hold
				// anything
				fresh(struct);
				for (int i = 0; i < struct.slots.length; i++) {
					write(byClass(struct, i), Value.TOP);
					write(all(struct, i), Value.TOP);
				}
			}
			// a built-in taken as a value: what calls it is anything
			return Value.of(BUILTIN_EL);
		}
		if (target instanceof LispCons lambda && "LAMBDA".equals(head(lambda))) {
			return lambda(lambda, lambda, scope, null);
		}
		if (target instanceof LispCons setf && "SETF".equals(head(setf)) && setf.cdr() instanceof LispCons named
				&& named.car() instanceof LispSymbol accessor) {
			Accessor slot = this.accessors.get(accessor.name());
			if (slot != null) {
				writeSlot(Value.TOP, slot, Value.TOP);
			}
			else {
				note("a setter taken as a value: " + accessor.name());
			}
		}
		return Value.of(BUILTIN_EL);
	}

	private Lam lam(Item closure) {
		Lam lam = closure.lam;
		if (lam == null) {
			lam = new Lam(this.nextId++, closure);
			closure.lam = lam;
			this.madeClosures.add(closure);
			if (this.anythingCalled) {
				escapeItem(closure);
			}
		}
		return lam;
	}

	/**
	 * A closure of a {@code lambda} form made where the walk is: its captured variables
	 * take what the scope holds of them.
	 */
	private Value lambda(LispCons form, LispCons lambda, @Nullable Scope scope, @Nullable String blockName) {
		if (!(lambda.cdr() instanceof LispCons list)) {
			return Value.of(BUILTIN_EL);
		}
		Closure code = closure(form, list, blockName);
		cut(code.body, form);
		Item item = closureItem(code);
		capture(item, code, scope);
		Item wild = wild(code);
		if (wild != item) {
			capture(wild, code, scope);
		}
		// A return out of its body to a block of the scope that makes it: the block
		// answers
		// what the closure's walks return to it, which this walk reads.
		for (String exit : code.exits) {
			Binding block = Scope.block(scope, exit);
			List<Cell> cells;
			if (block != null) {
				HashMap<String, Cell> returned = this.current.returned;
				if (returned == null) {
					returned = new HashMap<>();
					this.current.returned = returned;
				}
				Cell cell = returned.computeIfAbsent(exit, key -> new Cell());
				block.value = join(block.value, read(cell));
				cells = List.of(cell);
			}
			else {
				// a block of what made the closure the walk is in
				cells = this.current.exits == null ? List.of() : this.current.exits.getOrDefault(exit, List.of());
			}
			for (Cell cell : cells) {
				exitTo(item, exit, cell);
				exitTo(wild, exit, cell);
			}
		}
		return Value.of(lam(item));
	}

	private static void exitTo(Item closure, String block, Cell cell) {
		HashMap<String, List<Cell>> exits = closure.exits;
		if (exits == null) {
			exits = new HashMap<>();
			closure.exits = exits;
		}
		List<Cell> cells = exits.computeIfAbsent(block, key -> new ArrayList<>());
		if (!cells.contains(cell)) {
			cells.add(cell);
		}
	}

	/** The walk of a closure's code for the closures the current walk makes of it. */
	private Item closureItem(Closure code) {
		Item maker = this.current;
		Item item = code.items.get(maker);
		if (item == null) {
			if (this.itemCount >= ALL_CONTEXTS || code.items.size() >= cap(code)) {
				note("closures of one form past what is kept apart");
				return wild(code);
			}
			item = newItem(code, maker, maker.ctx);
			item.captured = new HashMap<>();
			item.localFns = new HashMap<>();
			code.items.put(maker, item);
		}
		return item;
	}

	private void capture(Item item, Closure code, @Nullable Scope scope) {
		HashMap<String, Binding> captured = item.captured;
		HashMap<String, Item> fns = item.localFns;
		if (captured == null || fns == null) {
			return;
		}
		boolean wild = item == code.wild;
		for (String name : code.free) {
			Binding outer = Scope.var(scope, name);
			if (outer == null) {
				continue;
			}
			Binding cap = captured.get(name);
			if (cap == null) {
				cap = new Binding();
				cap.owner = item;
				captured.put(name, cap);
			}
			Binding root = outer;
			while (root.base != null) {
				root = root.base;
			}
			if (root.readers != null) {
				// a variable the closures share: what one assigns the others see
				List<Binding> copies = root.copies;
				if (copies == null) {
					copies = new ArrayList<>();
					root.copies = copies;
				}
				if (!copies.contains(cap)) {
					copies.add(cap);
				}
				List<Binding> backs = cap.backs;
				if (backs == null) {
					backs = new ArrayList<>();
					cap.backs = backs;
				}
				if (!backs.contains(root)) {
					backs.add(root);
				}
				root.readers.add(this.current);
			}
			join(cap, outer.value);
		}
		for (Scope s = scope; s != null; s = s.parent) {
			if (s.kind == Scope.FN) {
				Item local = (Item) s.bound;
				fns.putIfAbsent(s.name, wild ? wild(local.code) : local);
			}
		}
	}

	/**
	 * The blocks a body returns to by name ({@code nil} for {@code return}) and does not
	 * itself establish, quoted data aside.
	 */
	private static Set<String> exits(LispVal body) {
		Set<String> names = new HashSet<>();
		exits(body, List.of(), names, 0);
		return names;
	}

	private static final Set<String> NIL_BLOCKS = Set.of("%BLOCK", "DO", "DO*", "DOLIST", "DOTIMES", "LOOP", "PROG",
			"PROG*");

	private static void exits(LispVal form, List<String> within, Set<String> names, int depth) {
		if (!(form instanceof LispCons c) || depth > 2000) {
			return;
		}
		List<String> inner = within;
		if (c.car() instanceof LispSymbol head) {
			switch (head.name()) {
				case "QUOTE" -> {
					return;
				}
				case "RETURN-FROM" -> {
					if (c.cdr() instanceof LispCons named && named.car() instanceof LispSymbol name
							&& !within.contains(name.name())) {
						names.add(name.name());
					}
				}
				case "RETURN" -> {
					if (!within.contains("NIL")) {
						names.add("NIL");
					}
				}
				case "BLOCK" -> {
					if (c.cdr() instanceof LispCons named && named.car() instanceof LispSymbol name) {
						inner = new ArrayList<>(within);
						inner.add(name.name());
					}
				}
				default -> {
					if (NIL_BLOCKS.contains(head.name())) {
						inner = new ArrayList<>(within);
						inner.add("NIL");
					}
				}
			}
		}
		for (LispVal item = c; item instanceof LispCons each; item = each.cdr()) {
			exits(each.car(), inner, names, depth + 1);
		}
	}

	/** The code of a {@code lambda} form: one for every closure of it. */
	private Closure closure(LispCons form, LispCons lambda, @Nullable String blockName) {
		Closure closure = this.closures.get(form);
		if (closure == null) {
			List<String> free = new ArrayList<>(
					FreeVarAnalyzer.findFreeVars(List.of(new LispCons(new LispSymbol("LAMBDA"), lambda)), Set.of(),
							this.defuns.keySet(), this.globalNames));
			Collections.sort(free);
			closure = new Closure(form, params(lambda.car(), lambda.cdr()), lambda.cdr(), free, exits(lambda.cdr()));
			closure.blockName = blockName;
			this.closures.put(form, closure);
		}
		return closure;
	}

	/** The walk of a closure of the heap, what it captured as the start-up left it. */
	private @Nullable Item heapItem(LispLambda made) {
		Item known = this.heapItems.get(made);
		if (known != null) {
			return known;
		}
		LispCons form = this.heapLambdas.get(made);
		if (form == null || !(form.cdr() instanceof LispCons list)) {
			return null;
		}
		Closure code = closure(form, list, null);
		Item item = newItem(code, made, ctx(new Object[] { made }));
		item.captured = new HashMap<>();
		item.localFns = new HashMap<>();
		if (made.closure() instanceof Environment scope) {
			for (String name : code.free) {
				LispVal value = scope.lookupOrNull(name);
				if (value != null && value != Environment.SPECIAL) {
					Binding cap = new Binding(valueOf(value), 0);
					cap.owner = item;
					item.captured.put(name, cap);
				}
			}
		}
		this.heapItems.put(made, item);
		return item;
	}

	// --- calls
	// --------------------------------------------------------------------------

	/** A call of a function value: of each function it may be. */
	private Value funcall(Value fn, List<Value> args, boolean spread, @Nullable LispCons site) {
		return funcall(fn, args, spread, site, false);
	}

	/**
	 * @param discarded whether the caller drops the call's answer: of one function, that
	 * function's walk alone answers it
	 */
	private Value funcall(Value fn, List<Value> args, boolean spread, @Nullable LispCons site, boolean discarded) {
		boolean alone = discarded && !fn.top && fn.els.length == 1;
		if (fn.handed) {
			// a function handed out is walked as called with anything already; an
			// instance kept apart beside it is no function: calling it signals
			for (Value arg : args) {
				handOut(arg);
			}
			raise(read(this.thrownAnywhere));
			return Value.ESCAPED;
		}
		if (fn.top) {
			// every function, walked as called with what was handed out: so are these
			callsAnything(site == null ? "a call of anything" : site.print());
			for (Value arg : args) {
				handOut(arg);
			}
			raise(read(this.thrownAnywhere));
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : fn.els) {
			switch (el) {
				case Fn named ->
					result = join(result, spread ? escaped(named.defun) : callDefun(named.defun, args, site, alone));
				case Lam lam -> result = join(result, spread ? escaped(lam.closure) : enter(lam.closure, args, alone));
				case Ref ref when ref.object instanceof LispLambda made -> {
					Defun defun = made.name() != null ? this.defuns.get(made.name()) : null;
					Item item = defun != null || made.name() != null ? null : heapItem(made);
					if (defun != null) {
						result = join(result, spread ? escaped(defun) : callDefun(defun, args, site, alone));
					}
					else if (item != null) {
						result = join(result, spread ? escaped(item) : enter(item, args, alone));
					}
					else {
						note("a closure of the heap whose code is not the program's");
						for (Value arg : args) {
							escape(arg);
						}
						result = Value.TOP;
					}
				}
				case Imm imm when imm.value instanceof LispSymbol named && this.defuns.get(named.name()) != null ->
					result = join(result, spread ? escaped(this.defuns.get(named.name()))
							: callDefun(this.defuns.get(named.name()), args, site, alone));
				case Imm imm -> {
					if (imm.value instanceof LispSymbol named && !named.isKeyword()) {
						result = join(result, unknown("of a symbol", args));
					}
					else if (imm != NIL_EL) {
						// a keyword, a number, a character: calling it signals
						note("a call of what is no function");
					}
				}
				case Sort sort -> {
					if (sort == BUILTIN_EL) {
						for (Value arg : args) {
							escape(arg);
						}
						result = Value.ESCAPED;
					}
					else {
						note("a call of what is no function");
					}
				}
				case Ref ref when ref.object instanceof LispFunction -> {
					for (Value arg : args) {
						escape(arg);
					}
					result = Value.ESCAPED;
				}
				default -> {
					if (el instanceof Made || el instanceof New || el instanceof AnyOf || el instanceof Group
							|| el instanceof Caught || el instanceof Ref ref && (ref.struct != null
									|| ref.object instanceof LispArray || ref.object instanceof LispHashTable)) {
						// a container, an instance of a structure, a condition: calling
						// it signals
						note("a call of what is no function");
					}
					else {
						note("a call of an object");
						for (Value arg : args) {
							escape(arg);
						}
						result = Value.TOP;
					}
				}
			}
		}
		return result;
	}

	private Value escaped(Defun defun) {
		Item item = escapeDefun(defun);
		item.readers.add(this.current);
		raise(item.thrown);
		return item.result;
	}

	private Value escaped(Item closure) {
		escapeItem(closure);
		closure.readers.add(this.current);
		raise(closure.thrown);
		return closure.result;
	}

	/**
	 * A walk called with these arguments: what it answers so far, the caller told when
	 * that changes.
	 */
	private Value enter(Item item, List<Value> args) {
		return enter(item, args, false);
	}

	/**
	 * @param discarded whether the caller drops the answer, this walk alone answering the
	 * call: only whether it returns is read
	 */
	private Value enter(Item item, List<Value> args, boolean discarded) {
		if (STATS && item.code instanceof Closure entered && entered.enteredFrom == null) {
			entered.enteredFrom = nameOf(this.current.code);
		}
		if (EDGES != null && item.code instanceof Closure) {
			this.edges.add(nameOf(this.current.code) + "\t" + nameOf(item.code));
		}
		Params params = item.code.params;
		boolean changed = false;
		int positional = params.required.size() + params.optional.size();
		for (int i = 0; i < positional; i++) {
			Binding param = item.params[i];
			if (i < args.size()) {
				changed |= feed(item, i, args.get(i));
			}
			else if (i >= params.required.size() && !param.missing) {
				param.missing = true;
				changed = true;
			}
		}
		if (!params.keys.isEmpty()) {
			boolean[] given = new boolean[params.keys.size()];
			for (int i = positional; i + 1 < args.size(); i += 2) {
				LispVal key = constant(args.get(i));
				int at = key instanceof LispSymbol named ? params.keywords.indexOf(named.name()) : -1;
				if (at >= 0) {
					changed |= feed(item, positional + at, args.get(i + 1));
					given[at] = true;
				}
				else if (!(key instanceof LispSymbol)) {
					for (int k = 0; k < given.length; k++) {
						changed |= feed(item.params[positional + k], args.get(i + 1));
					}
				}
			}
			for (int k = 0; k < given.length; k++) {
				Binding param = item.params[positional + k];
				if (!given[k] && !param.missing) {
					param.missing = true;
					changed = true;
				}
			}
		}
		if (!item.entered) {
			item.entered = true;
			walkNow(item);
		}
		else if (changed) {
			if (item.walks < AT_ONCE) {
				walkNow(item);
			}
			else {
				enqueue(item);
			}
		}
		if (discarded) {
			Readers discards = item.discards;
			if (discards == null) {
				discards = new Readers();
				item.discards = discards;
			}
			discards.add(this.current);
		}
		else {
			item.readers.add(this.current);
		}
		raise(item.thrown);
		return item.result;
	}

	private boolean feed(Binding param, Value value) {
		Value joined = join(param.value, value);
		if (joined.same(param.value)) {
			return false;
		}
		param.value = joined;
		return true;
	}

	private boolean feed(Item item, int index, Value value) {
		boolean changed = feed(item.params[index], value);
		if (changed && TOPS > 0 && item.params[index].value == Value.TOP) {
			traceTop("parameter " + index + " of " + (item.code instanceof Defun defun ? defun.name : "a closure"));
		}
		return changed;
	}

	/**
	 * What may be the receiver of a method of a structure: its instances. A Java method
	 * is never entered with no object -- a call of one on null throws first, at the
	 * call's null check, a dispatcher's test of the class or reflection's refusal
	 * ({@code .kb/startup-image.md}, "The fold": no method is entered with nil).
	 */
	private Value owned(Struct owner, Value receiver) {
		if (receiver.top) {
			Value classes = read(receiver.handed ? owner.handing : owner.existing);
			// and of the instances a value handed out keeps apart, those that may be it
			Value apart = receiver.els.length == 0 ? Value.BOTTOM : owned(owner, apart(receiver));
			if (classes.top) {
				return apart.isBottom() ? receiver.handed ? Value.ESCAPED : receiver : Value.handedOr(apart.els);
			}
			if (apart.isBottom()) {
				return classes;
			}
			Value both = listed(classes, apart);
			return both.top ? receiver : both;
		}
		boolean all = true;
		for (El el : receiver.els) {
			Struct struct = classOf(el);
			all &= struct != null && struct.isA(owner);
		}
		if (all) {
			return receiver;
		}
		note("a receiver that is no instance of its method's class");
		List<El> kept = new ArrayList<>();
		for (El el : receiver.els) {
			Struct struct = classOf(el);
			if (struct != null && struct.isA(owner)) {
				kept.add(el);
			}
		}
		return kept.isEmpty() ? Value.BOTTOM : new Value(kept.toArray(El[]::new), false);
	}

	/** A join that lists classes: it hands nothing out. */
	private Value listed(Value a, Value b) {
		this.listing++;
		try {
			return join(a, b);
		}
		finally {
			this.listing--;
		}
	}

	private static boolean keyable(El el) {
		return switch (el) {
			case Imm imm -> !(imm.value instanceof LispChar) && !(imm.value instanceof LispString);
			case Sort sort -> false;
			case Caught caught -> false;
			default -> true;
		};
	}

	/** How many walks of some code are kept apart: more of a small body's. */
	private int cap(Code code) {
		if (code.cap == 0) {
			int size = 0;
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(code.body);
			while (!work.isEmpty() && size < 4096) {
				if (work.pop() instanceof LispCons c) {
					size++;
					work.push(c.cdr());
					work.push(c.car());
				}
			}
			code.cap = Math.max(CONTEXTS, BODY_BUDGET / Math.max(1, size));
		}
		return code.cap;
	}

	private static final int BODY_BUDGET = 65_536;

	private Item itemFor(Code code, El key) {
		if (!keyable(key)) {
			return wild(code);
		}
		Item item = code.items.get(key);
		if (item == null) {
			if (this.itemCount >= ALL_CONTEXTS || code.items.size() >= cap(code)) {
				Struct struct = key instanceof AnyOf ? null : classOf(key);
				if (struct != null) {
					// past what is kept apart, an instance is known by its class
					note("walks of one function for a class");
					return classItem(code, struct);
				}
				note("walks of one function past what is kept apart");
				return key instanceof Made || key instanceof Ref ref && !ref.isFunction() ? overflow(code) : wild(code);
			}
			item = newItem(code, key, ctxOf(key));
			code.items.put(key, item);
		}
		return item;
	}

	/**
	 * The walk of some code for the containers its first argument may be past those it
	 * keeps apart: one of their own, not the wild one ({@link #wild}) -- the calls
	 * handing it what was handed out share that, and a container joined there would be
	 * handed out with what it holds ({@code .kb/startup-image.md}, "The fold": past a
	 * function's walks).
	 */
	private Item overflow(Code code) {
		Item item = code.overflow;
		if (item == null) {
			item = newItem(code, null, Ctx.EMPTY);
			code.overflow = item;
		}
		return item;
	}

	/**
	 * A function of the program called: once for each thing its first argument may be.
	 */
	private Value callDefun(Defun defun, List<Value> args, @Nullable LispCons site) {
		return callDefun(defun, args, site, false);
	}

	/**
	 * @param discarded whether the caller drops the call's answer: only whether it
	 * returns is read
	 */
	private Value callDefun(Defun defun, List<Value> args, @Nullable LispCons site, boolean discarded) {
		if (HELD_DEAD && HELD_ANY && site != null && HELD.contains(defun.name)) {
			this.heldCalls.add(site);
			int[] seen = this.calls.computeIfAbsent(site, key -> new int[2]);
			seen[0] = Math.max(seen[0], args.size());
			seen[1] = 0;
		}
		if (ARRAY_OF_SHORT.equals(defun.name) && !args.isEmpty() && !args.get(0).isBottom()) {
			args = new ArrayList<>(args);
			args.set(0, Value.ESCAPED);
		}
		boolean filling = defun == this.filler && !args.isEmpty();
		Value answer = called(defun, args, site, discarded && !filling);
		if (site != null && !discarded && defun.constantReader) {
			// walked all the same, for what it reaches: a run calls it
			Value evaluated = constantCall(defun.name, args);
			if (evaluated != null) {
				answer = evaluated;
			}
		}
		if (this.asks && site != null && !discarded && !args.isEmpty() && defun.classQuestion) {
			// walked all the same, for what it reaches and throws
			Value asked = asked(defun, args);
			if (asked != null) {
				answer = asked;
			}
		}
		if (this.tells && site != null && !discarded && defun.memberTable != 0 && defun.memberTable == args.size()) {
			// walked all the same, for what it reaches and throws
			Value told = told(defun, args);
			if (told != null) {
				answer = told;
			}
		}
		if (site != null && !answer.isBottom() && IDENTITY_NUMBER.equals(defun.name) && !args.isEmpty()) {
			// walked all the same: the number of an object the start-up numbered
			Value numbered = identityNumbers(args.get(0));
			if (numbered != null) {
				answer = numbered;
			}
		}
		// what the vector holds at the place of this call, whichever walk is of it
		return filling ? filledAt(args.get(0), answer) : answer;
	}

	/**
	 * What java.lisp keeps the arrays of {@code short} whose class can be asked with: it
	 * compares the array it is given with those of its list, may put it there, and hands
	 * none out. Any array whose type is widened is given to it here, which knows no
	 * element type: joined in that list, each would be handed out with one that was.
	 */
	private static final String ARRAY_OF_SHORT = "RONTOLISP::%JAVA-ARRAY-OF-SHORT";

	private static final String IDENTITY_NUMBER = "RONTOLISP::%JAVA-IDENTITY-NUMBER";

	/** The run time's table of the identity numbers given, an {@code eq} table. */
	private static final String IDENTITIES = "RONTOLISP::%JAVA-IDENTITIES";

	/** The numbers the start-up gave, by object; null before it is asked. */
	private @Nullable IdentityHashMap<LispVal, LispVal> numbered;

	/**
	 * The identity numbers of objects of the heap the start-up numbered, or null where
	 * the value may be another object. {@code %java-identity-number} alone names its
	 * table, writes it only for an object it holds no number of, and nothing removes one:
	 * a number the start-up gave is the one every run reads, while the global holds the
	 * heap's table.
	 */
	private @Nullable Value identityNumbers(Value value) {
		Cell cell = this.globals.get(IDENTITIES);
		if (cell == null || value.top || value.els.length == 0) {
			return null;
		}
		if (!(read(cell).only() instanceof Ref table) || !(table.object instanceof LispHashTable frozen)) {
			return null;
		}
		IdentityHashMap<LispVal, LispVal> numbers = this.numbered;
		if (numbers == null) {
			numbers = new IdentityHashMap<>();
			for (LispHashTable.Entry entry : frozen.entries()) {
				numbers.put(entry.key(), entry.value());
			}
			this.numbered = numbers;
		}
		Value result = Value.BOTTOM;
		for (El el : value.els) {
			LispVal number = el instanceof Ref ref ? numbers.get(ref.object) : null;
			if (number == null) {
				return null;
			}
			result = join(result, valueOf(number));
		}
		return result;
	}

	// --- calls of constants evaluated where the program is compiled
	// ---------------------------------------------------------------

	/**
	 * What evaluates a call of a function where the program is compiled: the interpreter
	 * the start-up ran on ({@link StartupImage}).
	 */
	interface Evaluator {

		/**
		 * @param function the function's name, as the walk resolves it
		 * @param arguments the arguments
		 * @return the call's value, or {@code null} where it signalled or took more steps
		 * than a call may
		 */
		@Nullable LispVal call(String function, List<LispVal> arguments);

		/**
		 * As {@link #call}, of a question about a class object
		 * ({@link StartupFold#CLASS_QUESTIONS}), which makes what it answers: the heap
		 * and the program's globals are left as they were, and no class is initialized.
		 * @return the answer, or {@code null} too where leaving them so lost what a run
		 * would find
		 */
		@Nullable LispVal ask(String function, List<LispVal> arguments);

		/**
		 * As {@link #ask}, of one of the lowering's tables of a class's members
		 * ({@link StartupFold#MEMBER_TABLES}), which reads a line of a text: in more
		 * steps than a question may take.
		 */
		@Nullable LispVal tell(String function, List<LispVal> arguments);

	}

	private @Nullable Evaluator evaluator;

	/**
	 * The questions about a class object the fine walk has evaluated ({@link #asked}):
	 * methods of the library's {@code java.lang.Class} answering of their receiver's
	 * fields, all final, of their arguments and of the lowering's tables over the class
	 * objects alone, what they make made anew for each call and kept nowhere. Not among
	 * them: one that looks a name up ({@code forName}), answers one object each time
	 * ({@code getPackage}, {@code arrayType}) or runs the program's code
	 * ({@code getEnumConstants}).
	 */
	static final Set<String> CLASS_QUESTIONS = Set.of("Class.getInterfaces()", "Class.getDeclaredMethods()",
			"Class.getMethods()", "Class.getDeclaredConstructors()", "Class.getConstructors()",
			"Class.getDeclaredFields()", "Class.getFields()", "Class.getDeclaredAnnotations()",
			"Class.getAnnotations()", "Class.getDeclaredAnnotation(Class)", "Class.getAnnotation(Class)",
			"Class.getTypeParameters()", "Class.getGenericSuperclass()", "Class.getGenericInterfaces()",
			"Class.getRecordComponents()", "Class.isAssignableFrom(Class)");

	/**
	 * The lowering's tables over the class objects that answer a class's members
	 * ({@code JavaLowering}), each with how many arguments it takes: the members of a
	 * kind ({@code %class-members}: 0 its methods, 1 its fields, 2 its constructors, 3
	 * its public methods with those of the classes above), the method of no parameter and
	 * the field of a name, the constructor of no parameter. Each answers of a class
	 * object and immediates what the tables' texts and arms say of the class -- a run
	 * changes none of them --, made anew for each call. A table reads its class's line of
	 * a text where the program runs, which the walk reads nothing of: so of a class
	 * object of the heap its answer is the one the start-up's interpreter gives
	 * ({@link #told}).
	 */
	static final Map<String, Integer> MEMBER_TABLES = Map.of("%class-members", 2, "%class-method", 2, "%class-field", 2,
			"%class-constructor", 1);

	/**
	 * The kinds of {@code %class-members} that are members; the others the walk reads.
	 */
	private static final int MEMBER_KINDS = 3;

	/** Whether the tables of {@link #MEMBER_TABLES} are asked. */
	private boolean tells;

	private int told;

	/**
	 * Has the walk ask the start-up's interpreter what the tables of a class's members
	 * answer ({@link #MEMBER_TABLES}).
	 * @param tells whether every class object is made: one a question made would be
	 * another than the one a run makes
	 */
	void telling(boolean tells) {
		this.tells = tells;
		this.classStruct = this.structs.get("java.lang.Class");
	}

	/**
	 * What a table of {@link #MEMBER_TABLES} answers of each class object of the heap it
	 * may be asked of, and each immediate beside it, evaluated where the program is
	 * compiled; the walk of it finds what it reaches and throws.
	 * @return the answers joined, or {@code null} where one is not so evaluated
	 */
	private @Nullable Value told(Defun defun, List<Value> args) {
		if (this.evaluator == null) {
			return null;
		}
		int combinations = 1;
		for (int i = 0; i < args.size(); i++) {
			Value arg = args.get(i);
			combinations *= arg.els.length;
			if (arg.top || combinations == 0 || combinations > CLASS_OBJECTS) {
				return null;
			}
			for (El el : arg.els) {
				if (i == 0 ? !(isClassObject(el) && !((Ref) el).anew)
						: !(el instanceof Imm imm && (imm.value instanceof LispInteger || imm.isText()))) {
					return null;
				}
			}
		}
		if (args.size() == 2 && "%class-members".equals(defun.name)) {
			for (El el : args.get(1).els) {
				if (!(((Imm) el).value instanceof LispInteger kind) || kind.value() < 0
						|| kind.value() > MEMBER_KINDS) {
					return null;
				}
			}
		}
		Value result = Value.BOTTOM;
		int[] at = new int[args.size()];
		while (true) {
			List<Object> key = new ArrayList<>(at.length + 1);
			key.add(defun.name);
			List<LispVal> values = new ArrayList<>(at.length);
			for (int i = 0; i < at.length; i++) {
				El el = args.get(i).els[at[i]];
				key.add(el);
				values.add(el instanceof Ref ref ? ref.object : ((Imm) el).value);
			}
			LispVal answer = this.constants.get(key);
			if (answer == null) {
				LispVal made = this.evaluator.tell(defun.name, values);
				answer = made == null ? UNEVALUATED : made;
				this.constants.put(key, answer);
				if (made != null) {
					anew(made);
				}
				else if (STATS) {
					note("a table of a class's members not evaluated: " + defun.name);
				}
			}
			if (answer == UNEVALUATED) {
				return null;
			}
			result = join(result, valueOf(answer));
			int i = 0;
			while (i < at.length && ++at[i] == args.get(i).els.length) {
				at[i] = 0;
				i++;
			}
			if (i == at.length) {
				break;
			}
		}
		this.told++;
		return result;
	}

	/**
	 * The structure of a class object of the Java library ({@code java.lang.Class}) and
	 * its slots holding the methods its first questions listed, which the next ones copy
	 * from ({@code Class.publicListed}, {@code Class.declaredListed}).
	 */
	static final String CLASS_STRUCTURE = am.ik.rontolisp.LispLayout.STRUCT_TAG_PREFIX + "java.lang.Class";

	static final List<String> CLASS_CACHES = List.of("publicMethods", "declaredMethods");

	/** The structure of the class objects, or null. */
	private @Nullable Struct classStruct;

	/** The table of the heap whose entries the image may leave out, or null. */
	private @Nullable LispHashTable partial;

	/** Whether the questions of {@link #CLASS_QUESTIONS} are asked. */
	private boolean asks;

	/**
	 * The objects of the heap, and those questions made, once one was asked
	 * ({@link #taken}).
	 */
	private @Nullable IdentityHashMap<LispVal, Boolean> taken;

	/**
	 * Has the walk keep apart more than a program of a wide reach can pay: every class of
	 * exception a walk ends with, up to {@link #CLASS_OBJECTS} class objects of the heap
	 * in a value, the walks of a method of no receiver by the class objects it is given,
	 * the instances of a place by the one each is of, a key the start-up left in a table
	 * from one that is not there, and what a question about a class object answers, or
	 * whether a constant text starts with another, evaluated where the program is
	 * compiled. Where each of a request's reflective lookups is so told, nothing is asked
	 * of any class; one left wide floods the rest whatever the others tell, at several
	 * times the joins: so past {@link #FINE_JOINS} the walk is given up
	 * ({@link #abandoned}), for one not told this.
	 * @param partial the table of the heap the image may hold less of, any key of which a
	 * run may find absent, or null
	 * @param asks whether every class object is made: one a question made would be
	 * another than the one a run makes
	 */
	void finely(@Nullable LispHashTable partial, boolean asks) {
		this.fine = true;
		this.partial = partial;
		this.asks = asks;
		this.budget = FINE_JOINS;
		this.classStruct = this.structs.get("java.lang.Class");
		Defun startsWith = this.defuns.get(STARTS_WITH);
		if (startsWith != null) {
			startsWith.constantReader = true;
		}
	}

	/**
	 * What a question of {@link #CLASS_QUESTIONS} answers of each class object of the
	 * heap it may be asked of, evaluated where the program is compiled; the walk of it
	 * finds what it reaches and throws.
	 * @return the answers joined, or {@code null} where one is not so evaluated
	 */
	private @Nullable Value asked(Defun defun, List<Value> given) {
		if (this.evaluator == null || defun.owner == null) {
			return null;
		}
		List<Value> args = new ArrayList<>(given);
		args.set(0, owned(defun.owner, args.get(0)));
		int combinations = 1;
		for (Value arg : args) {
			combinations *= arg.els.length;
			if (arg.top || combinations == 0 || combinations > CLASS_OBJECTS) {
				return null;
			}
			for (El el : arg.els) {
				if (el != NIL_EL && !isClassObject(el)) {
					return null;
				}
			}
		}
		Value result = Value.BOTTOM;
		int[] at = new int[args.size()];
		while (true) {
			List<Object> key = new ArrayList<>(at.length + 1);
			key.add(defun.name);
			List<LispVal> values = new ArrayList<>(at.length);
			for (int i = 0; i < at.length; i++) {
				El el = args.get(i).els[at[i]];
				key.add(el);
				values.add(el instanceof Ref ref ? ref.object : LispNil.INSTANCE);
			}
			LispVal answer = this.constants.get(key);
			if (answer == null) {
				LispVal made = this.evaluator.ask(defun.name, values);
				answer = made == null ? UNEVALUATED : made;
				this.constants.put(key, answer);
				if (made != null) {
					anew(made);
				}
			}
			if (answer == UNEVALUATED) {
				return null;
			}
			result = join(result, valueOf(answer));
			int i = 0;
			while (i < at.length && ++at[i] == args.get(i).els.length) {
				at[i] = 0;
				i++;
			}
			if (i == at.length) {
				break;
			}
		}
		this.questions++;
		return result;
	}

	private int questions;

	/**
	 * Takes in what a question answered: each object of it that is none of the heap
	 * stands for the one a run makes each time it asks ({@link Ref#anew}), an instance
	 * that exists, whose slots a read through its class finds.
	 */
	private void anew(LispVal answer) {
		IdentityHashMap<LispVal, Boolean> known = taken();
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(answer);
		while (!work.isEmpty()) {
			LispVal value = work.pop();
			switch (value) {
				case LispInstance instance when known.put(value, Boolean.TRUE) == null -> {
					ref(instance).anew = true;
					Struct struct = structOf(instance);
					fresh(struct);
					for (int i = 0; i < instance.cellCount(); i++) {
						LispVal held = instance.slot(i);
						if (held != null) {
							work.push(held);
						}
					}
					for (int i = 0; i < struct.slots.length; i++) {
						write(all(struct, i), frozenSlot(instance, struct.slots[i]));
					}
				}
				case LispArray array when known.put(value, Boolean.TRUE) == null -> {
					ref(array).anew = true;
					if (array.javaClass() != null) {
						write(this.classesGiven, valueOf(array.javaClass()));
					}
					for (LispVal element : data(array)) {
						if (element != null) {
							work.push(element);
						}
					}
				}
				case LispCons cons when known.put(value, Boolean.TRUE) == null -> {
					ref(cons).anew = true;
					work.push(cons.car());
					work.push(cons.cdr());
				}
				case LispLambda closure when closure.name() == null && known.put(value, Boolean.TRUE) == null -> {
					ref(closure).anew = true;
					LispCons form = this.heapLambda.apply(closure);
					LispCons made = form == null ? null : this.resolvedOf.get(form);
					if (made != null && made.cdr() instanceof LispCons list
							&& closure.closure() instanceof Environment scope) {
						this.heapLambdas.put(closure, made);
						for (String name : closure(made, list, null).free) {
							LispVal captured = scope.lookupOrNull(name);
							if (captured != null && captured != Environment.SPECIAL) {
								work.push(captured);
							}
						}
					}
				}
				default -> {
				}
			}
		}
	}

	private IdentityHashMap<LispVal, Boolean> taken() {
		IdentityHashMap<LispVal, Boolean> known = this.taken;
		if (known == null) {
			known = new IdentityHashMap<>();
			for (LispVal object : this.heap) {
				known.put(object, Boolean.TRUE);
			}
			this.taken = known;
		}
		return known;
	}

	/** What the program's globals hold, and the program's form of a closure of it. */
	private final List<LispVal> heap;

	private final Function<LispLambda, @Nullable LispCons> heapLambda;

	/**
	 * The cells of the heap's objects the module writes again from its own clock as it
	 * starts ({@code StartupImage.Restamp}), by object: an instance's slots by index, a
	 * cons's car as 0. What a run reads there is a number the walk does not know.
	 */
	private final IdentityHashMap<LispVal, BitSet> restamped;

	private boolean restamped(LispVal object, int cell) {
		BitSet cells = this.restamped.get(object);
		return cells != null && cells.get(cell);
	}

	/**
	 * Sets what evaluates a call of constants ({@link #constantCall}).
	 * @param texts whether a string such a call answers is known by its characters
	 */
	void evaluatesWith(@Nullable Evaluator evaluator, boolean texts) {
		this.evaluator = evaluator;
		this.constantTexts = texts ? 0 : -1;
	}

	/**
	 * The reader answering the place of the class object a binary name finds (its second
	 * argument), which keys the walks of what hands it the name: {@code Class.forName} of
	 * a text answers that text's class.
	 */
	private static final String TEXT_NAMED = "RONTOLISP::%JAVA-TEXT-NAMED";

	/**
	 * The run time's readers of the texts the lowering writes its tables as: each answers
	 * of its arguments alone, reads no global, writes nothing it is handed and calls
	 * nothing it is handed.
	 */
	private static final Set<String> CONSTANT_READERS = Set.of("RONTOLISP::%JAVA-TEXT-LINE",
			"RONTOLISP::%JAVA-LINE-FIELD", "RONTOLISP::%JAVA-LINE-NUMBER", "RONTOLISP::%JAVA-TEXT-NUMBER",
			"RONTOLISP::%JAVA-TEXT-PLACED", "RONTOLISP::%JAVA-TEXT-SPARSE", TEXT_NAMED);

	/**
	 * {@code String.startsWith}: one of the same kind in the fine walk alone. What a walk
	 * past what it keeps apart finds turns on the order of its steps, so there one test
	 * more decided is as soon a few functions more as a few less.
	 */
	private static final String STARTS_WITH = "RONTOLISP::%JAVA-STARTS-WITH";

	/** The built-ins of the same kind, of what the walk knows as data. */
	private static final Set<String> CONSTANT_BUILTINS = Set.of("CHAR", "SCHAR", "CHAR-CODE", "%STRING-CODE", "LENGTH");

	// What evalDataCons knows an operator as, by one lookup of the operator's name.
	private static final int OP_DATA = 1;

	private static final int OP_BOOLEAN = 2;

	private static final int OP_DATA_OR_NIL = 4;

	private static final int OP_TYPE_PREDICATE = 8;

	private static final int OP_SAME = 16;

	private static final int OP_CONSTANT = 32;

	private static final int OP_LENGTH = 64;

	private static final int OP_REM = 128;

	private static final int OP_CALLABLE = 256;

	private static final HashMap<String, Integer> OP_KINDS = opKinds();

	private static HashMap<String, Integer> opKinds() {
		HashMap<String, Integer> kinds = new HashMap<>();
		for (String name : DATA_RESULTS) {
			kinds.merge(name, OP_DATA, (a, b) -> a | b);
		}
		for (String name : BOOLEAN_RESULTS) {
			kinds.merge(name, OP_BOOLEAN, (a, b) -> a | b);
		}
		for (String name : DATA_OR_NIL) {
			kinds.merge(name, OP_DATA_OR_NIL, (a, b) -> a | b);
		}
		for (String name : TYPE_PREDICATES) {
			kinds.merge(name, OP_TYPE_PREDICATE, (a, b) -> a | b);
		}
		for (String name : CONSTANT_BUILTINS) {
			kinds.merge(name, OP_CONSTANT, (a, b) -> a | b);
		}
		for (String name : StartupBuiltins.sameNames()) {
			kinds.merge(name, OP_SAME, (a, b) -> a | b);
		}
		kinds.merge("LENGTH", OP_LENGTH, (a, b) -> a | b);
		kinds.merge("REM", OP_REM, (a, b) -> a | b);
		return kinds;
	}

	/** The calls evaluated: the function and its arguments' elements, its value. */
	private final HashMap<List<Object>, LispVal> constants = new HashMap<>();

	/** The value of an evaluation that answered nothing. */
	private static final LispVal UNEVALUATED = new am.ik.rontolisp.LispJavaObject(new Object());

	private int constantCalls;

	/**
	 * The strings among the answers of {@link #constantCall}, or -1 where such strings
	 * are not known by their characters.
	 */
	private int constantTexts;

	/** The texts a call of constants answered. */
	private final Set<Imm> evaluatedTexts = new HashSet<>();

	/** For the statistics: where such a text may be written in place first. */
	private @Nullable String textWrittenIn;

	/**
	 * Whether reached code may write in place a string the walk knows by its characters:
	 * one a call of constants answered may be it -- a part of a text is a character
	 * vector a write changes in place --, which the walk then knew wrongly.
	 */
	private boolean textWritten;

	/**
	 * Whether a string a call of constants answered was known by its characters where
	 * reached code may write one in place: the fold is then walked again without such
	 * calls ({@link StartupImage}).
	 * @return whether this fold's decisions may rest on a string written since
	 */
	boolean textsUnsound() {
		return this.textWritten && this.constantTexts > 0;
	}

	/**
	 * The built-ins writing in place a sequence they are handed, by the argument it is,
	 * beside the element and character stores ({@link #writeElement}, {@link #rebound}).
	 */
	private static final Map<String, Integer> WRITES_IN_PLACE = Map.ofEntries(Map.entry("NREVERSE", 0),
			Map.entry("SORT", 0), Map.entry("STABLE-SORT", 0), Map.entry("DELETE", 1), Map.entry("DELETE-IF", 1),
			Map.entry("DELETE-IF-NOT", 1), Map.entry("DELETE-DUPLICATES", 0), Map.entry("NSTRING-UPCASE", 0),
			Map.entry("NSTRING-DOWNCASE", 0), Map.entry("NSTRING-CAPITALIZE", 0), Map.entry("MAP-INTO", 0),
			Map.entry("NSUBSTITUTE", 2), Map.entry("NSUBSTITUTE-IF", 2), Map.entry("NSUBSTITUTE-IF-NOT", 2),
			Map.entry("%SCHAR-SET", 0), Map.entry("%SCHAR-SET-RUNTIME", 0), Map.entry("%ARRAY-BECOME", 0),
			Map.entry("%ROW-MAJOR-ASET", 0), Map.entry("%SET-FILL-POINTER", 0), Map.entry("VECTOR-POP", 0));

	/** A built-in's write in place of a sequence it is handed. */
	private void writesInPlace(String op, List<Value> args) {
		Integer written = WRITES_IN_PLACE.get(op);
		if (written != null && written < args.size()) {
			writesText(args.get(written));
		}
	}

	/**
	 * A write in place of a string the walk may know by its characters: of a text a call
	 * of constants answered -- a literal is never written in place, a write through a
	 * variable holding one rebinds it ({@link #rebound}).
	 */
	private void writesText(Value target) {
		if (target.top || this.evaluatedTexts.isEmpty()) {
			return;
		}
		for (El el : target.els) {
			if (el instanceof Imm imm && this.evaluatedTexts.contains(imm)) {
				if (!this.textWritten) {
					this.textWrittenIn = nameOf(this.current.code) + ": " + imm.key;
				}
				this.textWritten = true;
				return;
			}
		}
	}

	/**
	 * A call of a function of {@link #CONSTANT_READERS} or {@link #CONSTANT_BUILTINS},
	 * each argument an immediate or a text -- each combination of what they may be, a few
	 * --, evaluated where the program is compiled: a run answers what it does.
	 * @return the answers joined, or {@code null} where a call is not so evaluated
	 */
	private @Nullable Value constantCall(String name, List<Value> args) {
		if (this.evaluator == null) {
			return null;
		}
		int combinations = 1;
		for (Value arg : args) {
			if (arg.top || arg.els.length == 0) {
				return null;
			}
			for (El el : arg.els) {
				if (!(el instanceof Imm imm) || imm.value instanceof LispSymbol && imm != NIL_EL && imm != T_EL) {
					return null;
				}
			}
			combinations *= arg.els.length;
			if (combinations > 16) {
				return null;
			}
		}
		Value result = Value.BOTTOM;
		int[] at = new int[args.size()];
		while (true) {
			List<Object> key = new ArrayList<>(args.size() + 1);
			key.add(name);
			List<LispVal> values = new ArrayList<>(args.size());
			for (int i = 0; i < at.length; i++) {
				Imm imm = (Imm) args.get(i).els[at[i]];
				key.add(imm);
				values.add(imm.value);
			}
			LispVal answer = this.constants.get(key);
			if (answer == null) {
				LispVal made = this.evaluator.call(name, values);
				answer = made == null ? UNEVALUATED : made;
				this.constants.put(key, answer);
			}
			Value one = switch (answer) {
				case LispNil nil -> NIL;
				case LispTrue t -> T;
				case LispInteger i -> integer(i.value());
				case LispChar c -> Value.of(imm("c" + c.codePoint(), c));
				case LispString string when this.constantTexts >= 0 && string.fillPointer() < 0
						&& !string.adjustable() -> {
					this.constantTexts++;
					Imm text = imm("n" + string.value(), string);
					this.evaluatedTexts.add(text);
					yield Value.of(text);
				}
				default -> null;
			};
			if (one == null) {
				return null;
			}
			result = join(result, one);
			int i = 0;
			while (i < at.length && ++at[i] == args.get(i).els.length) {
				at[i] = 0;
				i++;
			}
			if (i == at.length) {
				break;
			}
		}
		this.constantCalls++;
		return result;
	}

	private Value called(Defun defun, List<Value> given, @Nullable LispCons site, boolean discarded) {
		if (HELD_ANY && HELD.contains(defun.name)) {
			return Value.BOTTOM;
		}
		List<Value> args = declared(defun, given);
		reach(defun);
		if (defun.typeTest) {
			return args.isEmpty() ? Value.TOP
					: testValue(args.get(0), el -> passesDefun(defun, el), () -> passingTop(defun, args.get(0).handed));
		}
		if (defun.streamTarget) {
			return streamTarget(arg(args, 0));
		}
		if (defun.intrinsic) {
			touch(defun);
			if (defun.name.endsWith("THROWN")) {
				return thrownOf(arg(args, 0));
			}
			throwJava(arg(args, 0), args.size() > 1 ? args.get(1) : Value.BOTTOM);
			return Value.BOTTOM;
		}
		Struct allocates = defun.allocates;
		if (allocates != null && site != null) {
			if (allocates.classed || allocates.made >= NEWS) {
				return enter(classItem(defun, allocates), args, discarded);
			}
			return enter(itemFor(defun, newAt(allocates, site, this.current.ctx, ofWhat(site, args))), args, discarded);
		}
		if (args.isEmpty() || defun.params.required.isEmpty()) {
			return enter(wild(defun), args, discarded);
		}
		if (this.fine && defun.method && defun.owner == null) {
			List<List<Value>> each = eachClassObject(args);
			if (each.size() > 1) {
				Value result = Value.BOTTOM;
				for (List<Value> one : each) {
					result = join(result, calledEach(defun, one, false));
				}
				return result;
			}
		}
		return calledEach(defun, args, discarded);
	}

	/**
	 * The calls that a call of a method of no receiver is: one for each class object a
	 * parameter past the first may be, where it is given class objects of the heap alone,
	 * or nil beside them -- what the method does with one of them is that one's, as what
	 * a method does is its receiver's. Others as they are, and past 256 calls.
	 */
	private List<List<Value>> eachClassObject(List<Value> args) {
		List<List<Value>> all = List.of(args);
		for (int i = 1; i < args.size(); i++) {
			Value given = args.get(i);
			if (given.top || given.els.length < 2 || given.els.length > CLASS_OBJECTS + 1
					|| all.size() * given.els.length > 256) {
				continue;
			}
			boolean alone = true;
			for (El el : given.els) {
				alone &= el == NIL_EL || isClassObject(el);
			}
			if (!alone) {
				continue;
			}
			List<List<Value>> more = new ArrayList<>();
			for (List<Value> one : all) {
				for (El el : given.els) {
					List<Value> of = new ArrayList<>(one);
					of.set(i, Value.of(el));
					more.add(of);
				}
			}
			all = more;
		}
		return all;
	}

	/** A call once for each thing its first argument may be. */
	private Value calledEach(Defun defun, List<Value> args, boolean discarded) {
		Value first = args.get(0);
		if (defun.owner != null) {
			first = owned(defun.owner, first);
		}
		boolean marked = defun.texts != null || (this.fine && defun.method && defun.owner == null);
		if (first.top && first.els.length == 0) {
			@Nullable El[] key = marked ? textsOf(defun, args, null) : null;
			List<Value> narrowed = args;
			if (args.get(0) != first) {
				// of a value handed out, no instance it keeps apart is one of the class
				narrowed = new ArrayList<>(args);
				narrowed.set(0, first);
			}
			return enter(key == null ? wild(defun) : textItem(defun, null, key), narrowed, discarded);
		}
		Value result = Value.BOTTOM;
		List<Value> own = null;
		if (first.top) {
			// what was handed out walked as before; each instance it keeps apart below,
			// for itself
			@Nullable El[] key = marked ? textsOf(defun, args, null) : null;
			own = new ArrayList<>(args);
			own.set(0, Value.ESCAPED);
			result = enter(key == null ? wild(defun) : textItem(defun, null, key), own);
		}
		// one walk alone answering the call: no join of answers made where it is dropped
		boolean alone = discarded && !first.top && first.els.length == 1;
		El[] els = first.els;
		for (int i = 0; i < els.length; i++) {
			El el = els[i];
			@Nullable El[] key = marked ? textsOf(defun, args, el) : null;
			Item item = key == null ? itemFor(defun, el) : textItem(defun, el, key);
			Value passed = Value.of(item.key instanceof AnyOf known ? known : el);
			if (own == null && !first.top && els.length == 1 && passed.same(args.get(0))) {
				result = join(result, enter(item, args, alone));
				continue;
			}
			if (own == null) {
				own = new ArrayList<>(args);
			}
			own.set(0, passed);
			result = join(result, enter(item, own, alone));
		}
		return result;
	}

	/**
	 * What tells apart the walks of a function for the texts (and the other immediates)
	 * it is called with, in the fine walk the class objects a method of no receiver is
	 * too.
	 */
	private static final class TextKey {

		final @Nullable Object first;

		/**
		 * The text or immediate handed to each parameter marked for it, the class object,
		 * or null.
		 */
		final @Nullable El[] texts;

		TextKey(@Nullable Object first, @Nullable El[] texts) {
			this.first = first;
			this.texts = texts;
		}

		@Override
		public boolean equals(@Nullable Object other) {
			return other instanceof TextKey key && key.first == this.first && Arrays.equals(key.texts, this.texts);
		}

		@Override
		public int hashCode() {
			return 31 * System.identityHashCode(this.first) + Arrays.hashCode(this.texts);
		}

	}

	/**
	 * The texts a call hands the parameters marked for it, and the class objects it hands
	 * a method of no receiver past the first ({@link #eachClassObject}), each at its
	 * parameter's place; null where it hands none.
	 */
	private @Nullable El @Nullable [] textsOf(Defun defun, List<Value> args, @Nullable El first) {
		boolean[] texts = defun.texts;
		boolean classes = this.fine && defun.method && defun.owner == null;
		if (texts == null && !classes) {
			return null;
		}
		int count = defun.params.required.size();
		@Nullable El[] key = null;
		for (int i = 0; i < count && i < args.size(); i++) {
			El only = i == 0 ? first : args.get(i).only();
			if (texts != null && texts[i] && only instanceof Imm
					|| classes && i > 0 && only != null && isClassObject(only)) {
				if (key == null) {
					key = new El[count];
				}
				key[i] = only;
			}
		}
		return key;
	}

	/**
	 * The walk of a function for one thing its first argument may be and the texts it is
	 * called with; past what is kept apart, the walk for every text.
	 */
	private Item textItem(Defun defun, @Nullable El el, @Nullable El[] texts) {
		Object first = el != null && keyable(el) ? el : null;
		TextKey key = new TextKey(first, texts);
		HashMap<TextKey, Item> items = defun.textItems;
		if (items == null) {
			items = new HashMap<>();
			defun.textItems = items;
		}
		Item item = items.get(key);
		if (item == null) {
			if (this.itemCount >= ALL_CONTEXTS || items.size() >= cap(defun)) {
				note("walks of one function for its texts past what is kept apart");
				return el == null ? wild(defun) : itemFor(defun, el);
			}
			item = newItem(defun, first, first == null ? Ctx.EMPTY : ctxOf((El) first));
			items.put(key, item);
		}
		return item;
	}

	/** How many instances of one class made after the start-up are kept apart. */
	private static final int NEWS = 512;

	/**
	 * The walk of a function for any instance of a class: where its instances are not
	 * kept apart.
	 */
	private Item classItem(Code code, Struct struct) {
		AnyOf key = anyOf(struct);
		Item item = code.items.get(key);
		if (item == null) {
			item = newItem(code, key, Ctx.EMPTY);
			code.items.put(key, item);
		}
		return item;
	}

	/**
	 * A call by name: a local function, a structure's function, the program's, a
	 * built-in.
	 */
	private Value call(LispCons site, String name, LispVal args, @Nullable Scope scope, @Nullable Object target,
			@Nullable Item local) {
		boolean discarded = this.discarded == site;
		this.discarded = null;
		if (local != null) {
			List<Value> values = argumentsOf(site, args, scope);
			return blocked(values) ? Value.BOTTOM : enter(local, values, discarded);
		}
		if (target == PREDICATE) {
			return typeTest(site, scope);
		}
		if (target instanceof Accessor slot) {
			List<Value> values = argumentsOf(site, args, scope);
			return blocked(values) ? Value.BOTTOM : values.isEmpty() ? Value.TOP : slot(values.get(0), slot);
		}
		Defun defun = target instanceof Defun found ? found : null;
		if (defun != null && defun.typeTest) {
			reach(defun);
			return typeTest(site, scope);
		}
		List<Value> values = values(args, scope);
		// a method called on what can be no instance of its class: no run makes the call
		// either, its arguments, then the trap
		boolean entered = !blocked(values) && (defun == null || defun.owner == null || values.isEmpty()
				|| !owned(defun.owner, values.get(0)).isBottom());
		recorded(site, values, entered);
		if (!entered) {
			return Value.BOTTOM;
		}
		if (defun != null) {
			if (defun.search != null) {
				reach(defun);
				return searched(defun.search, values.get(0));
			}
			if ("%java-annotation-line".equals(name) && values.size() == 1) {
				// the annotations line a class object keeps (JavaLowering): the members
				// text's line, which the cache around it answers alike, kept apart so
				// the walk reads the line as it did
				Defun members = this.defuns.get("%class-members");
				if (members != null) {
					reach(defun);
					return callDefun(members, List.of(values.get(0), valueOf(new LispInteger(5))), site, discarded);
				}
			}
			Struct built = builds(defun);
			if (built != null) {
				// a structure's constructor: the instance is made where it is called
				reach(defun);
				return construct(name, built, values, site);
			}
			return callDefun(defun, values, site, discarded);
		}
		Struct made = target instanceof Struct found ? found : null;
		return made != null ? construct(name, made, values, site) : unknown(name, values);
	}

	/**
	 * The structure a function makes where it is a structure's constructor written out --
	 * its body one {@code %obj-new} of the structure's tag, each slot its parameter of
	 * that name or the slot's default, its parameters those its lambda list gives the
	 * constructor --, else null. Walked as a function, its walks were of its first
	 * argument, so one walk joined what every call gave it.
	 */
	private @Nullable Struct builds(Defun defun) {
		if (!defun.buildsKnown) {
			defun.buildsKnown = true;
			defun.builtStruct = findBuilds(defun);
		}
		return defun.builtStruct;
	}

	private @Nullable Struct findBuilds(Defun defun) {
		Struct struct = this.constructors.get(defun.name);
		LispVal positional = this.positional.get(defun.name);
		if (struct == null || positional == null || !(defun.body instanceof LispCons body)
				|| !(body.cdr() instanceof LispNil) || !(body.car() instanceof LispCons made)
				|| !(made.car() instanceof LispSymbol op) || !"%OBJ-NEW".equals(op.name())
				|| !(made.cdr() instanceof LispCons tagged)) {
			return null;
		}
		String tag = designator(tagged.car());
		if (tag == null || this.structs.get(structureOf(tag)) != struct) {
			return null;
		}
		List<String> params = new ArrayList<>();
		for (LispVal p = positional; p instanceof LispCons c; p = c.cdr()) {
			if (!(c.car() instanceof LispSymbol s) || s.name().startsWith("&")) {
				return null;
			}
			params.add(s.name());
		}
		if (!params.equals(defun.params.required) || defun.params.count() != params.size()
				|| defun.params.rest != null) {
			return null;
		}
		int i = 0;
		for (LispVal arg = tagged.cdr(); arg instanceof LispCons c; arg = c.cdr(), i++) {
			if (i >= struct.slots.length) {
				return null;
			}
			if (c.car() instanceof LispSymbol s && params.contains(s.name())) {
				if (!bare(s.name()).equals(struct.slots[i])) {
					return null;
				}
			}
			else if (c.car() instanceof LispCons || !valueOf(c.car()).same(struct.defaults[i])) {
				return null;
			}
		}
		return i == struct.slots.length ? struct : null;
	}

	// --- escapes
	// ------------------------------------------------------------------------

	/**
	 * A value handed to code the walk does not see, which may call it where the walk is:
	 * its functions are called with anything, what they throw is thrown here.
	 */
	private void escape(Value value) {
		// of what was handed out, the instances it keeps apart: the rest is out already
		for (El el : value.els) {
			Item item = handOut(el);
			if (item != null) {
				item.readers.add(this.current);
				raise(item.thrown);
			}
		}
	}

	/**
	 * A value handed to code the walk does not see: of what was handed out, the instances
	 * it keeps apart.
	 */
	private void handOut(Value value) {
		for (El el : value.els) {
			handOut(el);
		}
	}

	/**
	 * An element handed to code the walk does not see: a function is walked as called
	 * with anything, a container holds what was handed out from then on and what it held
	 * is handed out with it. An instance is marked: a value handed out is one of the
	 * instances so marked, never one the walk kept to itself. Its slots stay the walk's,
	 * read by the program's own code alone.
	 */
	private @Nullable Item handOut(El el) {
		if (el instanceof Ref ref) {
			if (ref.struct != null ? ref.handed || this.listing > 0 : ref.escaped) {
				return null;
			}
		}
		else if (el instanceof AnyOf any) {
			if (any.handed || any.struct.allHanded || this.listing > 0) {
				return null;
			}
		}
		else if (el instanceof Made made) {
			if (made.escaped) {
				return null;
			}
		}
		else if (el instanceof New made) {
			if (made.handed || this.listing > 0) {
				return null;
			}
		}
		else if (el instanceof Group group) {
			if (this.listing > 0 || group.handedOut) {
				return null;
			}
		}
		switch (el) {
			case Fn fn -> {
				return escapeDefun(fn.defun);
			}
			case Lam lam -> {
				escapeItem(lam.closure);
				return lam.closure;
			}
			case Ref ref when ref.object instanceof LispLambda made -> {
				Defun defun = made.name() != null ? this.defuns.get(made.name()) : null;
				if (defun != null) {
					return escapeDefun(defun);
				}
				Item item = made.name() == null ? heapItem(made) : null;
				if (item != null) {
					escapeItem(item);
				}
				return item;
			}
			case Imm imm when imm.value instanceof LispSymbol named && this.defuns.get(named.name()) != null -> {
				return escapeDefun(this.defuns.get(named.name()));
			}
			case Ref ref when ref.struct != null -> handOutInstance(ref, ref.struct);
			case New made -> handOutInstance(made, made.struct);
			case Group group -> {
				for (LispVal member : group.members) {
					handOutInstance(ref(member), group.struct);
				}
				group.handedOut = true;
			}
			case AnyOf any -> {
				if (!any.handed) {
					handOutClass(any.struct);
				}
			}
			case Made made -> {
				if (!made.escaped) {
					// what it holds is handed out with it, and what is put in it from now
					// on (writeMade): code the walk does not see may read it
					made.escaped = true;
					handOut(made.held.value);
					handOut(made.keys.value);
					handOut(made.tails.value);
					stored(made, 0, Value.ESCAPED);
					stored(made, 2, Value.ESCAPED);
					stored(made, 1, Value.ESCAPED);
					HashMap<Ctx, Made> at = made.ctx == Ctx.EMPTY ? this.mades.get(made.site) : null;
					if (at != null && at.get(Ctx.EMPTY) == made) {
						// the one standing for every container of its place: each may be
						// the one handed out
						for (Made each : List.copyOf(at.values())) {
							handOut(each);
						}
					}
				}
			}
			case Ref ref when ref.object instanceof LispCons cons -> {
				if (!ref.escaped) {
					// what reached code put in a cons of the heap, whichever
					handOut(this.consWritten.value);
				}
				LispCons cell = cons;
				for (Ref at = ref; !at.escaped;) {
					at.escaped = true;
					handOut(valueOf(cell.car()));
					if (!(cell.cdr() instanceof LispCons next)) {
						handOut(valueOf(cell.cdr()));
						break;
					}
					cell = next;
					at = ref(next);
				}
			}
			case Ref ref when ref.object instanceof LispArray || ref.object instanceof LispHashTable -> {
				if (!ref.escaped) {
					// what reached code put in it is handed out with it, and what it puts
					// there from now on (writeElement, puthash)
					ref.escaped = true;
					handOut(written(ref).value);
					handOut(keysRead(ref).value);
					write(written(ref), Value.ESCAPED);
					write(writtenAnywhere(ref), Value.ESCAPED);
					write(keysRead(ref), Value.ESCAPED);
					handOut(frozen(ref));
					if (ref.object instanceof LispHashTable table) {
						for (LispHashTable.Entry entry : table.entries()) {
							handOut(valueOf(entry.key()));
						}
					}
				}
			}
			default -> {
			}
		}
		return null;
	}

	private Item escapeDefun(Defun defun) {
		if (HELD_ANY && HELD.contains(defun.name)) {
			return wild(defun);
		}
		reach(defun);
		Item item = wild(defun);
		escapeItem(item);
		return item;
	}

	private void escapeItem(Item item) {
		if (item.escaped) {
			return;
		}
		item.escaped = true;
		if (EDGES != null && item.code instanceof Closure) {
			this.edges.add(nameOf(this.current.code) + "\t" + nameOf(item.code));
		}
		for (Binding param : item.params) {
			param.value = join(param.value, Value.ESCAPED);
			param.missing = true;
		}
		item.entered = true;
		handOut(item.result);
		enqueue(item);
	}

	/**
	 * A call of anything: every function that is a value somewhere may be the one called,
	 * with anything.
	 */
	private void callsAnything(String where) {
		String at = where + " in " + (this.current.code instanceof Defun defun ? defun.name : "a closure");
		if (STATS && this.anythingCalledWhere.isEmpty()) {
			StringBuilder first = new StringBuilder(at).append(" for ")
				.append(this.current.key == null ? "any" : describe(this.current.key));
			for (int i = 0; i < this.current.params.length; i++) {
				first.append("; param ").append(i).append(" = ").append(describe(this.current.params[i].value));
			}
			at = first.toString();
		}
		if (this.anythingCalledWhere.size() < 40 && !this.anythingCalledWhere.contains(at)) {
			this.anythingCalledWhere.add(at);
		}
		if (this.anythingCalled) {
			return;
		}
		this.anythingCalled = true;
		this.anythingCalledAt = where;
		for (LispLambda function : this.heapFunctions) {
			Defun defun = this.defuns.get(function.name());
			if (defun != null) {
				escapeDefun(defun);
			}
		}
		for (LispLambda closure : this.heapClosures) {
			Item item = heapItem(closure);
			if (item != null) {
				escapeItem(item);
			}
		}
		for (int i = 0; i < this.madeClosures.size(); i++) {
			escapeItem(this.madeClosures.get(i));
		}
		for (Defun defun : new ArrayList<>(this.takenFunctions)) {
			escapeDefun(defun);
		}
		for (String name : new ArrayList<>(this.quotedNames)) {
			Defun quoted = this.defuns.get(name);
			if (quoted != null) {
				escapeDefun(quoted);
			}
		}
		for (String name : this.heapNames) {
			Defun held = this.defuns.get(name);
			if (held != null) {
				escapeDefun(held);
			}
		}
	}

	// --- structures
	// ---------------------------------------------------------------------

	private Cell cell(Ref ref, int index) {
		Struct struct = Objects.requireNonNull(ref.struct);
		Cell[] cells = ref.cells;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			ref.cells = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = ref.group == null ? new Cell() : new GroupCell(ref.group, index);
			cell.value = frozenSlot((LispInstance) ref.object, struct.slots[index]);
			cells[index] = cell;
		}
		return cell;
	}

	private static Cell cell(New made, int index) {
		Cell cell = made.cells[index];
		if (cell == null) {
			Place place = made.ctx == Ctx.PLACE ? null : made.place;
			cell = place == null ? new Cell() : new PlaceCell(place, index);
			made.cells[index] = cell;
		}
		return cell;
	}

	/**
	 * What a slot of any instance of a place holds: what each held when a walk first
	 * reads it, and what is written to any of them from then on.
	 */
	private Cell placeAll(Place place, Struct struct, int index) {
		Cell[] cells = place.all;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			place.all = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
			for (int k = 0; k < place.each.size(); k++) {
				Cell own = place.each.get(k).cells[index];
				if (own != null) {
					write(cell, own.value);
				}
			}
		}
		return cell;
	}

	private Value frozenSlot(LispInstance instance, String slot) {
		int at = instance.layout().slotIndex(slot);
		if (at < 0 || at >= instance.cellCount()) {
			return Value.BOTTOM;
		}
		if (CLASS_CACHES.contains(slot) && CLASS_STRUCTURE.equals(instance.layout().tag())) {
			// emptied before the fold, and after each question that fills one: a question
			// under way on the other walk's thread may hold one filled
			return NIL;
		}
		if (restamped(instance, at)) {
			return OTHER;
		}
		LispVal held = instance.slot(at);
		return valueOf(held == null ? LispNil.INSTANCE : held);
	}

	/** Everything a slot of any instance of exactly a structure may hold. */
	private Value readAll(Struct struct, int index) {
		Cell cell = all(struct, index);
		boolean[] loaded = Objects.requireNonNull(struct.allLoaded);
		if (!loaded[index]) {
			loaded[index] = true;
			Value frozen = Value.BOTTOM;
			for (LispInstance instance : struct.instances) {
				frozen = join(frozen, frozenSlot(instance, struct.slots[index]));
				if (frozen == Value.TOP) {
					break;
				}
			}
			write(cell, frozen);
		}
		return read(cell);
	}

	/** What is written to a slot no name says, of anything: any slot may hold it. */
	private final Cell anySlot = new Cell();

	private Value slot(Value object, Accessor accessor) {
		if (object.isBottom()) {
			return Value.BOTTOM;
		}
		Value result = this.slotsUnknown ? read(this.anySlot) : Value.BOTTOM;
		if (object.handed) {
			Struct declared = accessor.struct;
			read(declared.handing);
			for (Struct struct : declared.family) {
				Integer index = struct.anyHandedOut() ? struct.slotIndex.get(accessor.slot) : null;
				if (index != null) {
					result = join(result, readHanded(struct, index));
				}
			}
			// and the instances it keeps apart, each its own (below)
		}
		else if (object.top) {
			Struct declared = accessor.struct;
			read(declared.existing);
			for (Struct struct : declared.family) {
				Integer index = struct.exists() ? struct.slotIndex.get(accessor.slot) : null;
				if (index != null) {
					result = join(result, readAll(struct, index));
				}
			}
			return result;
		}
		for (El el : object.els) {
			Struct struct = classOf(el);
			Integer index = struct == null ? null : struct.slotIndex.get(accessor.slot);
			if (struct == null || index == null) {
				continue;
			}
			result = join(result, slotOf(el, struct, index));
		}
		return result;
	}

	private Value slotOf(El el, Struct struct, int index) {
		return switch (el) {
			case Ref ref -> ref.group == null ? join(read(cell(ref, index)), read(byClass(struct, index)))
					: join(join(read(cell(ref, index)), read(byClass(struct, index))), read(through(ref.group, index)));
			case Group group -> readGroup(group, struct, index);
			case New made when made.ctx == Ctx.PLACE -> readPlace(made, struct, index);
			case New made -> join(read(cell(made, index)), read(byClass(struct, index)));
			case AnyOf any when any.handed -> readHanded(struct, index);
			default -> readAll(struct, index);
		};
	}

	private void writeSlot(Value object, Accessor accessor, Value value) {
		if (object.isBottom() || value.isBottom()) {
			return;
		}
		if (object.handed) {
			Struct declared = accessor.struct;
			HashMap<String, Value> unknown = declared.unknownHandedWrites;
			if (unknown == null) {
				unknown = new HashMap<>();
				declared.unknownHandedWrites = unknown;
			}
			unknown.put(accessor.slot, join(unknown.getOrDefault(accessor.slot, Value.BOTTOM), value));
			for (Struct struct : declared.family) {
				Integer index = struct.anyHandedOut() ? struct.slotIndex.get(accessor.slot) : null;
				if (index != null) {
					writeHanded(struct, index, value);
				}
			}
			// and the instances it keeps apart, each its own (below)
		}
		else if (object.top) {
			Struct declared = accessor.struct;
			HashMap<String, Value> unknown = declared.unknownWrites;
			if (unknown == null) {
				unknown = new HashMap<>();
				declared.unknownWrites = unknown;
			}
			unknown.put(accessor.slot, join(unknown.getOrDefault(accessor.slot, Value.BOTTOM), value));
			if (TOPS > 0) {
				traceTop("slot " + declared.name + "." + accessor.slot + " of anything written"
						+ (value == Value.TOP ? " with anything" : ""));
			}
			for (Struct struct : declared.family) {
				Integer index = struct.exists() ? struct.slotIndex.get(accessor.slot) : null;
				if (index != null) {
					write(byClass(struct, index), value);
					write(all(struct, index), value);
				}
			}
			return;
		}
		for (El el : object.els) {
			Struct struct = classOf(el);
			Integer index = struct == null ? null : struct.slotIndex.get(accessor.slot);
			if (struct != null && index != null) {
				writeSlotOf(el, struct, index, value);
			}
		}
	}

	private void writeSlotOf(El el, Struct struct, int index, Value value) {
		if (TOPS > 0 && value == Value.TOP) {
			traceTop("slot " + struct.name + "." + struct.slots[index] + " written");
		}
		switch (el) {
			case Ref ref -> writeOwn(cell(ref, index), ref.handed, struct, index, value);
			case Group group -> writeGroup(group, struct, index, value);
			case New made when made.ctx == Ctx.PLACE -> writePlace(made, struct, index, value);
			case New made -> writeOwn(cell(made, index), made.handed, struct, index, value);
			case AnyOf any when any.handed -> writeHanded(struct, index, value);
			default -> write(byClass(struct, index), value);
		}
		write(all(struct, index), value);
	}

	/** A slot read through a group: what any of its instances holds. */
	private Value readGroup(Group group, Struct struct, int index) {
		return join(join(read(groupAll(group, struct, index)), read(byClass(struct, index))),
				read(through(group, index)));
	}

	/**
	 * A write through a group: what each of its instances may hold, which each one's read
	 * reads.
	 */
	private void writeGroup(Group group, Struct struct, int index, Value value) {
		write(through(group, index), value);
		if (group.handed && !struct.allHanded) {
			write(handedAll(struct, index), value);
		}
	}

	/** What was written through a group to a slot. */
	private static Cell through(Group group, int index) {
		Cell[] cells = group.through;
		if (cells == null) {
			cells = new Cell[group.struct.slots.length];
			group.through = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
		}
		return cell;
	}

	/**
	 * What a slot of any instance of a group holds: what each held when a walk first
	 * reads it, and what is written to any of them from then on.
	 */
	private Cell groupAll(Group group, Struct struct, int index) {
		Cell[] cells = group.all;
		if (cells == null) {
			cells = new Cell[struct.slots.length];
			group.all = cells;
		}
		Cell cell = cells[index];
		if (cell == null) {
			cell = new Cell();
			cells[index] = cell;
			for (LispVal member : group.members) {
				write(cell, cell(ref(member), index).value);
			}
		}
		return cell;
	}

	/** The group of the heap's instances an instance of the heap is one of, or null. */
	private @Nullable Group groupOf(LispVal object, Struct struct) {
		Object key = this.groupKeys.get(object);
		if (key == null) {
			return null;
		}
		Group group = this.groups.get(key);
		if (group == null) {
			group = new Group(this.nextId++, struct, Objects.requireNonNull(this.groupMembers.get(key)));
			this.groups.put(key, group);
		}
		return group;
	}

	/** Of each instance of the heap in a group of two or more, the group's key. */
	private final IdentityHashMap<LispVal, Object> groupKeys = new IdentityHashMap<>();

	/** By a group's key, its instances. */
	private final IdentityHashMap<Object, List<LispVal>> groupMembers = new IdentityHashMap<>();

	private final IdentityHashMap<Object, Group> groups = new IdentityHashMap<>();

	/**
	 * The heap's instances in groups: those of one structure a vector of the heap holds,
	 * and those of it their slots hold, to the end -- a union of each with what it is
	 * found beside.
	 */
	private void groupHeap(List<LispVal> heap) {
		IdentityHashMap<LispVal, LispVal> parent = new IdentityHashMap<>();
		// the instances in the order the heap is walked, which orders each group's: an
		// identity map's order is the run's, and the walk is to be the same each build
		List<LispVal> order = new ArrayList<>();
		for (LispVal object : heap) {
			if (object instanceof LispInstance instance && instance.layout().tag().startsWith(STRUCT_PREFIX)) {
				String tag = instance.layout().tag();
				for (int i = 0; i < instance.cellCount(); i++) {
					if (instance.slot(i) instanceof LispInstance held && held != instance
							&& tag.equals(held.layout().tag())) {
						union(parent, order, instance, held);
					}
				}
			}
			else if (object instanceof LispArray array
					&& array.elementTypeCode() == am.ik.rontolisp.ArrayElementTypes.T) {
				HashMap<String, LispInstance> first = new HashMap<>();
				for (LispVal element : data(array)) {
					if (element instanceof LispInstance instance && instance.layout().tag().startsWith(STRUCT_PREFIX)) {
						LispInstance seen = first.putIfAbsent(instance.layout().tag(), instance);
						if (seen != null && seen != instance) {
							union(parent, order, seen, instance);
						}
					}
				}
			}
		}
		IdentityHashMap<LispVal, List<LispVal>> byRoot = new IdentityHashMap<>();
		for (LispVal object : order) {
			byRoot.computeIfAbsent(root(parent, object), key -> new ArrayList<>()).add(object);
		}
		for (Map.Entry<LispVal, List<LispVal>> each : byRoot.entrySet()) {
			if (each.getValue().size() > 1) {
				this.groupMembers.put(each.getKey(), each.getValue());
				for (LispVal member : each.getValue()) {
					this.groupKeys.put(member, each.getKey());
				}
			}
		}
	}

	private static LispVal root(IdentityHashMap<LispVal, LispVal> parent, LispVal object) {
		LispVal at = object;
		while (true) {
			LispVal up = parent.getOrDefault(at, at);
			if (up == at) {
				break;
			}
			at = up;
		}
		LispVal walk = object;
		while (walk != at) {
			LispVal up = parent.getOrDefault(walk, walk);
			parent.put(walk, at);
			walk = up;
		}
		return at;
	}

	private static void union(IdentityHashMap<LispVal, LispVal> parent, List<LispVal> order, LispVal a, LispVal b) {
		if (parent.putIfAbsent(a, a) == null) {
			order.add(a);
		}
		if (parent.putIfAbsent(b, b) == null) {
			order.add(b);
		}
		LispVal ra = root(parent, a);
		LispVal rb = root(parent, b);
		if (ra != rb) {
			parent.put(rb, ra);
		}
	}

	/**
	 * A slot read through the instance standing for every instance of its place: what any
	 * of them holds.
	 */
	private Value readPlace(New standing, Struct struct, int index) {
		Place place = Objects.requireNonNull(standing.place);
		return join(join(read(cell(standing, index)), read(byClass(struct, index))),
				read(placeAll(place, struct, index)));
	}

	/**
	 * A write through the instance standing for every instance of its place: into each,
	 * and into each made later.
	 */
	private void writePlace(New standing, Struct struct, int index, Value value) {
		writeOwn(cell(standing, index), standing.handed, struct, index, value);
		Place place = Objects.requireNonNull(standing.place);
		Value[] through = place.through;
		if (through == null) {
			through = new Value[struct.slots.length];
			Arrays.fill(through, Value.BOTTOM);
			place.through = through;
		}
		through[index] = join(through[index], value);
		for (int k = 0; k < place.each.size(); k++) {
			New each = place.each.get(k);
			writeOwn(cell(each, index), each.handed, struct, index, value);
		}
	}

	/**
	 * A write to the slot of one instance: its own, and what an instance handed out holds
	 * if it is one.
	 */
	private void writeOwn(Cell own, boolean handed, Struct struct, int index, Value value) {
		write(own, value);
		if (handed && !struct.allHanded) {
			write(handedAll(struct, index), value);
		}
	}

	private Value slotByName(Value object, String slot) {
		if (object.top) {
			note("a slot of anything read by name");
			return Value.TOP;
		}
		Value result = this.slotsUnknown ? read(this.anySlot) : Value.BOTTOM;
		boolean unknown = false;
		for (El el : object.els) {
			Struct struct = classOf(el);
			Integer index = struct == null ? null : struct.slotIndex.get(slot);
			if (struct != null && index != null) {
				result = join(result, slotOf(el, struct, index));
			}
			else {
				unknown |= el != NIL_EL;
			}
		}
		// what the others hold is anything, which the slots read are handed out with
		return unknown ? join(result, Value.TOP) : result;
	}

	private Value slotByIndex(Value object, Value index) {
		LispVal at = constant(index);
		if (object.top || !(at instanceof LispInteger i)) {
			note("a slot read by a computed place");
			// anything, which what any slot of each instance holds is handed out with
			return join(everySlot(object), Value.TOP);
		}
		Value result = this.slotsUnknown ? read(this.anySlot) : Value.BOTTOM;
		boolean unknown = false;
		for (El el : object.els) {
			Struct struct = classOf(el);
			if (struct != null && i.value() >= 0 && i.value() < struct.slots.length) {
				result = join(result, slotOf(el, struct, (int) i.value()));
			}
			else {
				unknown |= el != NIL_EL;
			}
		}
		return unknown ? join(result, Value.TOP) : result;
	}

	private void writeSlotByIndex(Value object, Value index, Value value) {
		LispVal at = constant(index);
		if (at instanceof LispInteger i && i.value() < 0) {
			// a cell past the slots (a stream's pushback): no accessor reads it
			return;
		}
		if (!object.top) {
			boolean known = true;
			for (El el : object.els) {
				Struct struct = classOf(el);
				if (struct == null) {
					known &= el == NIL_EL || el == OTHER_EL;
				}
				else if (at instanceof LispInteger i) {
					if (i.value() < struct.slots.length) {
						writeSlotOf(el, struct, (int) i.value(), value);
					}
				}
				else {
					for (int s = 0; s < struct.slots.length; s++) {
						writeSlotOf(el, struct, s, value);
					}
				}
			}
			if (known) {
				return;
			}
		}
		// a slot no name says, of anything: every slot read anywhere
		note("a slot written by a computed place");
		if (!this.slotsUnknown) {
			this.slotsUnknown = true;
			everything();
		}
		write(this.anySlot, value);
	}

	/** Everything the slots of a value's instances hold. */
	private Value everySlot(Value object) {
		if (object.top) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : object.els) {
			Struct struct = classOf(el);
			for (int i = 0; struct != null && i < struct.slots.length; i++) {
				result = join(result, slotOf(el, struct, i));
			}
		}
		return result;
	}

	/** A copy of a structure: a new instance of its class holding what its slots hold. */
	private Value copied(Value original, LispCons site) {
		if (original.top) {
			note("a copy of anything");
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : original.els) {
			Struct struct = classOf(el);
			if (struct == null) {
				continue;
			}
			New made = newAt(struct, site, this.current.ctx, null);
			fresh(struct);
			for (int i = 0; i < struct.slots.length; i++) {
				Value held = slotOf(el, struct, i);
				writeOwn(cell(made, i), made.handed, struct, i, held);
				write(all(struct, i), held);
			}
			result = join(result, Value.of(made));
		}
		return result;
	}

	/**
	 * A structure's constructor called: a new instance whose slots hold what the call
	 * gives them -- by position or by keyword -- else their defaults.
	 */
	private Value construct(String constructor, Struct struct, List<Value> args, LispCons site) {
		boolean own = this.current.code instanceof Defun defun && defun.allocation == site;
		El made;
		if (own && this.current.key instanceof New mine && mine.struct == struct) {
			made = mine;
		}
		else if (struct.classed || own && this.current.key instanceof AnyOf any && any.struct == struct
				|| struct.made >= NEWS) {
			made = anyOf(struct);
		}
		else {
			made = newAt(struct, site, this.current.ctx, null);
		}
		fresh(struct);
		Value[] given = new Value[struct.slots.length];
		LispVal list = this.positional.get(constructor);
		if (list != null) {
			int index = 0;
			boolean plain = true;
			for (LispVal entry = list; entry instanceof LispCons c; entry = c.cdr()) {
				if (!(c.car() instanceof LispSymbol param) || param.name().startsWith("&")) {
					plain = false;
					break;
				}
				Integer at = struct.slotIndex.get(bare(param.name()));
				if (index < args.size() && at != null) {
					given[at] = args.get(index);
				}
				index++;
			}
			if (!plain) {
				Value any = Value.BOTTOM;
				for (Value arg : args) {
					any = join(any, arg);
				}
				for (int i = 0; i < given.length; i++) {
					given[i] = join(struct.defaults[i], any);
				}
			}
		}
		else {
			for (int i = 0; i + 1 < args.size(); i += 2) {
				LispVal key = constant(args.get(i));
				int at = -1;
				if (key instanceof LispSymbol keyword && keyword.name().startsWith(":")) {
					String name = keyword.name().substring(1);
					Integer exact = struct.slotIndex.get(name);
					at = exact != null ? exact : -1;
					for (int s = 0; at < 0 && s < struct.slots.length; s++) {
						if (struct.slots[s].equalsIgnoreCase(name)) {
							at = s;
						}
					}
				}
				if (at >= 0) {
					given[at] = given[at] == null ? args.get(i + 1) : join(given[at], args.get(i + 1));
				}
				else {
					for (int s = 0; s < given.length; s++) {
						given[s] = join(given[s] == null ? struct.defaults[s] : given[s], args.get(i + 1));
					}
				}
			}
		}
		for (int i = 0; i < given.length; i++) {
			Value held = given[i] != null ? given[i] : struct.defaults[i];
			if (made instanceof New one) {
				writeOwn(cell(one, i), one.handed, struct, i, held);
			}
			// one known by its class is a new instance, made with what is no other's: a
			// read through it reads every instance's (readAll), so the cell of a write
			// through any instance, which each instance's read reads, is not written
			write(all(struct, i), held);
		}
		return Value.of(made);
	}

	// --- containers
	// ---------------------------------------------------------------------

	/** What reached code puts in a cons of the heap, whichever. */
	private final Cell consWritten = new Cell();

	private void hold(Made made, Value value) {
		if (made.ctx == Ctx.EMPTY) {
			toPlace(made, 0, value);
			return;
		}
		writeMade(made, made.held, value);
		toPlace(madeAt(made.site, Ctx.EMPTY, made.kind), 0, value);
	}

	private void tail(Made made, Value value) {
		if (made.ctx == Ctx.EMPTY) {
			toPlace(made, 2, value);
			return;
		}
		writeMade(made, made.tails, value);
		Made wild = madeAt(made.site, Ctx.EMPTY, made.kind);
		toPlace(wild, 2, value);
		toPlace(wild, 2, Value.of(wild));
	}

	private void key(Made made, Value value) {
		if (made.ctx == Ctx.EMPTY) {
			toPlace(made, 1, value);
			return;
		}
		writeMade(made, made.keys, value);
		toPlace(madeAt(made.site, Ctx.EMPTY, made.kind), 1, value);
	}

	/**
	 * A write to a part of a container made after the start-up: what is put in one handed
	 * out is handed out with it -- code the walk does not see may read it there.
	 */
	private void writeMade(Made made, Cell part, Value value) {
		if (made.escaped) {
			handOut(value);
		}
		write(part, value);
	}

	/**
	 * A part of the container standing for every container of its place takes what one of
	 * them is given. What was handed out, or anything, is joined into it only once a walk
	 * reads the part ({@link #partOf}): joined at once, what every other container of the
	 * place holds would be handed out with it -- a walk for no receiver in particular
	 * copying what was handed out would hand out what every other walk copies there.
	 */
	private void toPlace(Made place, int part, Value value) {
		Cell cell = part == 0 ? place.held : part == 1 ? place.keys : place.tails;
		if (place.escaped) {
			handOut(value);
		}
		if (!place.read[part] && value.top) {
			place.unread[part] = Math.max(place.unread[part], value == Value.TOP ? 2 : 1);
			if (value.els.length > 0) {
				write(cell, new Value(value.els, false));
			}
			return;
		}
		write(cell, value);
	}

	/**
	 * What a part of a container made after the start-up holds -- 0 what it holds, 1 its
	 * keys, 2 what follows a cons --, read by the walk under way.
	 */
	private Value partOf(Made made, int part) {
		Cell cell = part == 0 ? made.held : part == 1 ? made.keys : made.tails;
		if (made.ctx == Ctx.EMPTY && !made.read[part]) {
			made.read[part] = true;
			int unread = made.unread[part];
			if (unread > 0) {
				write(cell, unread == 2 ? Value.TOP : Value.ESCAPED);
			}
		}
		return read(cell);
	}

	/**
	 * A write into a container that exists, where {@link #hold}, {@link #key} and
	 * {@link #tail} say what one is made with: the one standing for every container of
	 * its place may be any of them, so each then holds what is written through it, and so
	 * does one of the place the walk comes to later ({@link #madeAt}).
	 * @param part 0 what it holds, 1 a key, 2 what follows a cons
	 */
	private void stored(Made made, int part, Value value) {
		switch (part) {
			case 0 -> hold(made, value);
			case 1 -> key(made, value);
			default -> tail(made, value);
		}
		LinkedHashMap<Ctx, Made> at = made.ctx == Ctx.EMPTY ? this.mades.get(made.site) : null;
		if (at == null || at.get(Ctx.EMPTY) != made) {
			return;
		}
		Value[] through = made.through;
		if (through == null) {
			through = new Value[] { Value.BOTTOM, Value.BOTTOM, Value.BOTTOM };
			made.through = through;
		}
		through[part] = join(through[part], value);
		for (Made each : List.copyOf(at.values())) {
			if (each != made) {
				writeMade(each, part == 0 ? each.held : part == 1 ? each.keys : each.tails, value);
			}
		}
	}

	/** A container made where the walk is, holding what it is made with. */
	private Value madeWith(LispCons site, int kind, Value held, Value tails) {
		Made made = madeAt(site, makingCtx(), kind);
		hold(made, held);
		tail(made, tails);
		return Value.of(made);
	}

	/** A list made where the walk is, of these. */
	private Value listOf(LispCons site, Value held) {
		Made made = madeAt(site, makingCtx(), KIND_CONS);
		hold(made, held);
		tail(made, join(Value.of(made), NIL));
		return Value.of(made);
	}

	private Cell written(Ref ref) {
		Cell cell = ref.written;
		if (cell == null) {
			cell = new Cell();
			ref.written = cell;
		}
		return cell;
	}

	private Cell writtenAnywhere(Ref ref) {
		Cell cell = ref.writtenAnywhere;
		if (cell == null) {
			cell = new Cell();
			ref.writtenAnywhere = cell;
		}
		return cell;
	}

	private Cell writtenAt(Ref ref, long index) {
		HashMap<Long, Cell> at = ref.writtenAt;
		if (at == null) {
			at = new HashMap<>();
			ref.writtenAt = at;
		}
		return at.computeIfAbsent(index, key -> new Cell());
	}

	private Cell keys(Ref ref) {
		Cell cell = ref.keys;
		if (cell == null) {
			cell = new Cell();
			ref.keys = cell;
		}
		return cell;
	}

	/**
	 * A key put in a table of the heap. One no walk reads is kept apart until one does
	 * ({@link #keysRead}): joined with a key that was handed out, it would be handed out
	 * with it, and so would its class where it is an instance known by it -- the run
	 * time's identity table is keyed by every object whose identity hash a run takes
	 * ({@code %java-identity-number}), and reads its keys nowhere.
	 */
	private void putKey(Ref ref, Value key) {
		if (ref.keysRead) {
			write(keys(ref), key);
			return;
		}
		if (key.top) {
			ref.keysApartTop = Math.max(ref.keysApartTop, key == Value.TOP ? 2 : 1);
			if (key.els.length == 0) {
				return;
			}
		}
		LinkedHashSet<El> apart = ref.keysApart;
		if (apart == null) {
			apart = new LinkedHashSet<>();
			ref.keysApart = apart;
		}
		Collections.addAll(apart, key.els);
	}

	/**
	 * The keys of a table of the heap as a walk reads them, or code the walk does not
	 * see: those kept apart joined in them first ({@link #putKey}).
	 */
	private Cell keysRead(Ref ref) {
		Cell cell = keys(ref);
		if (!ref.keysRead) {
			ref.keysRead = true;
			LinkedHashSet<El> apart = ref.keysApart;
			ref.keysApart = null;
			if (apart != null) {
				Value all = Value.BOTTOM;
				for (El el : apart) {
					all = join(all, Value.of(el));
				}
				write(cell, all);
			}
			if (ref.keysApartTop > 0) {
				write(cell, ref.keysApartTop == 2 ? Value.TOP : Value.ESCAPED);
			}
		}
		return cell;
	}

	/**
	 * Everything the start-up left in a container of the heap: a table's values, a list's
	 * items.
	 */
	private Value frozen(Ref ref) {
		Value known = ref.frozen;
		if (known != null) {
			return known;
		}
		known = Value.BOTTOM;
		switch (ref.object) {
			case LispArray array -> {
				for (LispVal element : data(array)) {
					known = join(known, valueOf(element == null ? LispNil.INSTANCE : element));
				}
			}
			case LispHashTable table -> {
				for (LispHashTable.Entry entry : table.entries()) {
					known = join(known, valueOf(entry.value()));
				}
			}
			case LispCons cons -> {
				int count = 0;
				LispVal at = cons;
				for (; at instanceof LispCons c && count < 100_000; at = c.cdr(), count++) {
					known = join(known, valueOf(c.car()));
				}
				if (at instanceof LispCons) {
					known = join(known, Value.TOP);
				}
			}
			default -> known = Value.TOP;
		}
		ref.frozen = known;
		return known;
	}

	/** What an element of a vector, a sequence may be. */
	private Value element(Value container, @Nullable Value index) {
		if (container.isBottom()) {
			return Value.BOTTOM;
		}
		if (container.top) {
			// an element of anything is anything; of what was handed out, handed out too:
			// an instance kept apart beside it is no container
			return container.handed ? Value.ESCAPED : container;
		}
		Value result = read(this.writtenSomewhere);
		LispVal at = index == null ? null : constant(index);
		for (El el : container.els) {
			switch (el) {
				case Made made -> result = join(result, partOf(made, 0));
				case Ref ref when ref.object instanceof LispArray array -> {
					int length = data(array).length;
					if (at instanceof LispInteger i && i.value() >= 0 && i.value() < length) {
						LispVal held = data(array)[(int) i.value()];
						result = join(result, valueOf(held == null ? LispNil.INSTANCE : held));
						if (array == this.filled && this.filledLate.get((int) i.value())) {
							// empty until a run asks for it
							result = join(result, NIL);
						}
						result = join(result, read(writtenAt(ref, i.value())));
						result = join(result, read(writtenAnywhere(ref)));
					}
					else {
						result = join(result, join(frozen(ref), read(written(ref))));
						if (array == this.filled) {
							result = join(result, NIL);
						}
					}
				}
				case Ref ref when ref.object instanceof LispCons -> {
					result = join(result, join(frozen(ref), read(this.consWritten)));
					if (ref.escaped) {
						result = join(result, Value.ESCAPED);
					}
				}
				case Ref ref when ref.object instanceof LispHashTable ->
					result = join(result, join(frozen(ref), read(written(ref))));
				case Imm imm -> {
					if (imm.isText()) {
						// a character of the string
						result = join(result, OTHER);
					}
				}
				case Sort sort -> {
					if (sort == OTHER_EL) {
						result = join(result, OTHER);
					}
				}
				default -> {
					// no container: reading an element of it answers nothing
				}
			}
			if (result == Value.TOP) {
				return result;
			}
		}
		return result;
	}

	/** Every item of a list, every element of a sequence, every value of a table. */
	private Value items(Value container) {
		return element(container, null);
	}

	private Value keysOf(Value table) {
		if (table.top) {
			return table.handed ? Value.ESCAPED : table;
		}
		Value result = Value.BOTTOM;
		for (El el : table.els) {
			if (el instanceof Made made) {
				result = join(result, partOf(made, 1));
			}
			else if (el instanceof Ref ref && ref.object instanceof LispHashTable frozen) {
				for (LispHashTable.Entry entry : frozen.entries()) {
					result = join(result, valueOf(entry.key()));
				}
				result = join(result, read(keysRead(ref)));
			}
			else if (el == OTHER_EL) {
				// a table that holds no object of the program: its keys are data
				return Value.ESCAPED;
			}
		}
		return result;
	}

	private void writeElement(Value container, @Nullable Value index, Value value) {
		if (container.isBottom() || value.isBottom()) {
			return;
		}
		writesText(container);
		if (container.handed) {
			// a container handed out: what is put in it is handed out with it (an
			// instance kept apart beside it is no container)
			handOut(value);
			return;
		}
		if (container.top) {
			// anything: which may be a container handed out
			note("an element of anything written");
			handOut(value);
			write(this.writtenSomewhere, value);
			return;
		}
		LispVal at = index == null ? null : constant(index);
		for (El el : container.els) {
			switch (el) {
				case Made made -> stored(made, 0, value);
				case Ref ref when ref.object == this.filled && this.current.code == this.filler -> {
					// the write of the function filling it: of what the place holds here
				}
				case Ref ref when ref.object instanceof LispArray -> {
					if (ref.escaped) {
						handOut(value);
					}
					if (at instanceof LispInteger i) {
						write(writtenAt(ref, i.value()), value);
					}
					else {
						write(writtenAnywhere(ref), value);
					}
					write(written(ref), value);
				}
				case Ref ref when ref.object instanceof LispCons -> {
					if (ref.escaped) {
						handOut(value);
					}
					write(this.consWritten, value);
				}
				case Ref ref when ref.object instanceof LispHashTable -> {
					if (ref.escaped) {
						handOut(value);
					}
					write(written(ref), value);
				}
				case Imm imm -> {
				}
				case Sort sort -> {
				}
				default -> {
					// no container: writing an element of it signals, as reading one
					// answers nothing
					note("an element written of what is no container");
				}
			}
		}
	}

	private Value consPart(Value container, boolean car) {
		if (container.isBottom()) {
			return Value.BOTTOM;
		}
		if (container.top) {
			// of what was handed out, a part handed out: an instance kept apart beside it
			// is no cons
			return container.handed ? Value.ESCAPED : container;
		}
		Value result = Value.BOTTOM;
		for (El el : container.els) {
			switch (el) {
				case Made made -> result = join(result, partOf(made, car ? 0 : 2));
				case Ref ref when ref.object instanceof LispCons cons -> {
					Value part = car && restamped(cons, 0) ? OTHER : valueOf(car ? cons.car() : cons.cdr());
					result = join(result, join(part, read(this.consWritten)));
					if (ref.escaped) {
						result = join(result, Value.ESCAPED);
					}
				}
				case Imm imm -> {
					if (imm == NIL_EL) {
						result = join(result, NIL);
					}
				}
				case Sort sort -> {
					if (sort == OTHER_EL) {
						result = join(result, OTHER_OR_NIL);
					}
				}
				default -> {
					// a function, an instance: CAR and CDR signal, nothing is answered
					note("a part of what is no cons");
				}
			}
		}
		return result;
	}

	/** The rests of a list: the list itself, what follows each of its conses, nil. */
	private Value tails(Value list) {
		if (list.top) {
			return list.handed ? Value.ESCAPED : list;
		}
		Value result = NIL;
		for (El el : list.els) {
			if (el instanceof Made made) {
				result = join(result, join(Value.of(made), partOf(made, 2)));
			}
			else if (el == OTHER_EL) {
				result = join(result, OTHER);
			}
			else if (el instanceof Ref ref && ref.object instanceof LispCons) {
				return Value.TOP;
			}
		}
		return result;
	}

	private void writeCons(Value container, boolean car, Value value) {
		if (container.handed) {
			handOut(value);
			return;
		}
		if (container.top) {
			note("a part of anything written");
			handOut(value);
			write(this.writtenSomewhere, value);
			return;
		}
		for (El el : container.els) {
			if (el instanceof Made made) {
				stored(made, car ? 0 : 2, value);
			}
			else if (el instanceof Ref ref && ref.object instanceof LispCons) {
				if (ref.escaped) {
					handOut(value);
				}
				write(this.consWritten, value);
			}
			// no cons: writing a part of it signals, as reading one answers nothing
		}
	}

	/** The start-up's entries of a table, by the key an immediate spells. */
	private @Nullable HashMap<String, LispVal> entries(Ref ref, LispHashTable table) {
		HashMap<String, LispVal> known = ref.entries;
		if (known == null) {
			known = new HashMap<>();
			boolean byText = table.testCode() == LispHashTable.TEST_EQUAL;
			for (LispHashTable.Entry entry : table.entries()) {
				String key = switch (entry.key()) {
					case LispInteger i -> "i" + i.value();
					case LispChar c -> "c" + c.codePoint();
					case LispSymbol s -> "s" + s.name();
					case LispString s -> byText ? "n" + s.value() : null;
					default -> null;
				};
				if (key == null || table.testCode() == LispHashTable.TEST_EQUALP) {
					known.put("", LispNil.INSTANCE);
				}
				else {
					known.put(key, entry.value());
				}
			}
			ref.entries = known;
		}
		return known.containsKey("") ? null : known;
	}

	/**
	 * A key taken out of a table: from then on a key read may be absent, which the fine
	 * walk's {@link #gethash} answers only where nothing is taken out.
	 */
	private void removesKeys(Value table) {
		for (El el : table.els) {
			if (el instanceof Made made) {
				stored(made, 0, NIL);
			}
			else if (el instanceof Ref ref && ref.object instanceof LispHashTable) {
				write(written(ref), NIL);
			}
		}
		if (table.top) {
			write(this.writtenSomewhere, NIL);
		}
	}

	private Value gethash(Value key, Value table) {
		if (table.isBottom() || key.isBottom()) {
			return Value.BOTTOM;
		}
		if (table.top) {
			return table.handed ? Value.ESCAPED : table;
		}
		// nil beside what is there, but in the fine walk for a key the start-up left in a
		// table nothing is stored in or taken out of, which the image holds whole
		Value result = read(this.writtenSomewhere);
		boolean absent = !this.fine;
		for (El el : table.els) {
			if (el instanceof Made made) {
				result = join(result, partOf(made, 0));
				absent = true;
			}
			else if (el instanceof Ref ref && ref.object instanceof LispHashTable frozen) {
				Value written = read(written(ref));
				HashMap<String, LispVal> entries = written.isBottom() && !key.top ? entries(ref, frozen) : null;
				boolean exact = entries != null;
				for (int i = 0; exact && i < key.els.length; i++) {
					exact = key.els[i] instanceof Imm;
				}
				if (entries != null && exact) {
					for (El k : key.els) {
						LispVal held = entries.get(((Imm) k).key);
						if (held != null) {
							result = join(result, valueOf(held));
						}
						absent |= held == null || frozen == this.partial;
					}
				}
				else {
					result = join(result, join(frozen(ref), written));
					absent = true;
				}
			}
			else if (el == OTHER_EL) {
				// a table that holds no object of the program
				result = join(result, OTHER);
				absent = true;
			}
			// anything else is no table: GETHASH signals, nothing is answered
		}
		return absent ? join(result, NIL) : result;
	}

	private void puthash(Value key, Value table, Value value) {
		if (table.handed) {
			handOut(value);
			handOut(key);
			return;
		}
		if (table.top) {
			note("an entry of anything written");
			handOut(value);
			handOut(key);
			write(this.writtenSomewhere, value);
			return;
		}
		for (El el : table.els) {
			if (el instanceof Made made) {
				stored(made, 0, value);
				stored(made, 1, key);
			}
			else if (el instanceof Ref ref && ref.object instanceof LispHashTable) {
				if (ref.escaped) {
					handOut(value);
					handOut(key);
				}
				// a key no walk reads stays apart from what was handed out (join): one a
				// walk reads (keysOf) is found by it there
				write(written(ref), value);
				putKey(ref, key);
			}
			else if (el != NIL_EL) {
				write(this.writtenSomewhere, value);
			}
		}
	}

	// --- places
	// -------------------------------------------------------------------------

	/** {@code (funcall #'(setf accessor) value object)}: a slot written. */
	private @Nullable Value setterCall(LispCons fn, @Nullable Scope scope) {
		if (!(fn.car() instanceof LispCons function) || !"FUNCTION".equals(head(function))
				|| !(function.cdr() instanceof LispCons named) || !(named.car() instanceof LispCons setf)
				|| !"SETF".equals(head(setf)) || !(setf.cdr() instanceof LispCons accessor)
				|| !(accessor.car() instanceof LispSymbol name)) {
			return null;
		}
		List<Value> args = values(fn.cdr(), scope);
		if (blocked(args)) {
			return Value.BOTTOM;
		}
		Value value = args.isEmpty() ? Value.TOP : args.get(0);
		Accessor slot = this.accessors.get(name.name());
		if (slot != null && args.size() == 2) {
			writeSlot(args.get(1), slot, value);
			return value;
		}
		note("a setter called: " + name.name());
		if (args.size() >= 2) {
			writeElement(args.get(1), null, value);
		}
		return value;
	}

	private Value setf(LispVal rest, @Nullable Scope scope) {
		Value last = NIL;
		for (LispVal pair = rest; pair instanceof LispCons place
				&& place.cdr() instanceof LispCons value; pair = value.cdr()) {
			last = eval(value.car(), scope);
			if (last.isBottom() && this.opaque == 0) {
				return Value.BOTTOM;
			}
			store(place.car(), last, scope);
		}
		return last;
	}

	/** A value put in a place: a variable, a slot, an element. */
	private void store(LispVal place, Value value, @Nullable Scope scope) {
		if (place instanceof LispSymbol name) {
			assign(name.name(), value, scope);
			return;
		}
		if (!(place instanceof LispCons accessor) || !(accessor.car() instanceof LispSymbol head)) {
			return;
		}
		String op = head.name();
		if ("THE".equals(op) && accessor.cdr() instanceof LispCons type && type.cdr() instanceof LispCons inner) {
			store(inner.car(), value, scope);
			return;
		}
		List<Value> args = values(accessor.cdr(), scope);
		if (blocked(args)) {
			return;
		}
		Accessor slot = this.accessors.get(op);
		if (slot != null && args.size() == 1) {
			writeSlot(args.get(0), slot, value);
			return;
		}
		switch (op) {
			case "SYMBOL-VALUE" -> {
				String global = accessor.cdr() instanceof LispCons a ? designator(a.car()) : null;
				if (global != null) {
					writeGlobal(global, value);
				}
				else {
					globalsAnyhow();
					escape(value);
				}
			}
			case "%OBJ-REF" -> {
				if (args.size() == 2) {
					writeSlotByIndex(args.get(0), args.get(1), value);
				}
			}
			case "SLOT-VALUE" -> {
				LispVal named = args.size() == 2 ? constant(args.get(1)) : null;
				if (named instanceof LispSymbol slotName && !args.get(0).top) {
					String bare = bare(slotName.name());
					for (El el : args.get(0).els) {
						Struct struct = classOf(el);
						Integer index = struct == null ? null : struct.slotIndex.get(bare);
						if (struct != null && index != null) {
							writeSlotOf(el, struct, index, value);
						}
					}
				}
				else if (!args.isEmpty()) {
					writeSlotByIndex(args.get(0), Value.TOP, value);
				}
			}
			case "AREF", "SVREF", "ROW-MAJOR-AREF", "ELT" -> {
				if (!args.isEmpty()) {
					rebound(accessor.cdr(), args.get(0), scope);
					writeElement(args.get(0), args.size() == 2 ? args.get(1) : null, value);
				}
			}
			case "NTH" -> {
				if (args.size() == 2) {
					writeCons(args.get(1), true, value);
				}
			}
			case "GETHASH" -> {
				if (args.size() >= 2) {
					puthash(args.get(0), args.get(1), value);
				}
			}
			case "CAR", "FIRST", "CADR", "SECOND", "THIRD", "CADDR" -> {
				if (!args.isEmpty()) {
					writeCons("CAR".equals(op) || "FIRST".equals(op) ? args.get(0) : tails(args.get(0)), true, value);
				}
			}
			case "CDR", "REST", "CDDR" -> {
				if (!args.isEmpty()) {
					writeCons("CDDR".equals(op) ? tails(args.get(0)) : args.get(0), false, value);
				}
			}
			case "CHAR", "SCHAR" -> {
				if (!args.isEmpty()) {
					rebound(accessor.cdr(), args.get(0), scope);
				}
			}
			case "FILL-POINTER", "SBIT", "BIT" -> {
			}
			case "GETF" -> {
				if (accessor.cdr() instanceof LispCons list) {
					Value held = join(arg(args, 1), value);
					store(list.car(), join(arg(args, 0), listOf(accessor, held)), scope);
				}
			}
			default -> {
				// a place the walk knows nothing of: what it holds is read where the walk
				// keeps no track
				note("a place written: " + op);
				escape(value);
				for (Value arg : args) {
					// of what was handed out, the instances it keeps apart
					for (El el : arg.els) {
						Struct struct = classOf(el);
						if (struct != null) {
							writeSlotByIndex(Value.of(el), Value.TOP, value);
						}
						else if (el instanceof Made || el instanceof Ref) {
							writeElement(Value.of(el), null, value);
						}
					}
					if (arg == Value.TOP) {
						// of what was handed out, the place is read where the value
						// handed out above is known as such
						write(this.writtenSomewhere, value);
					}
				}
			}
		}
	}

	// --- types
	// --------------------------------------------------------------------------

	/**
	 * The tag lists of a {@code %obj-which} or the tags of a {@code %obj-is}, by
	 * structure.
	 */
	private static final class Which {

		final HashMap<Struct, Integer> index = new HashMap<>();

		/** The indices of the lists that name a structure with an instance. */
		final Cell existing = new Cell();

		/** The structures named that have an instance, each as its class. */
		final Cell classes = new Cell();

		/** The indices of the structures named that have an instance handed out. */
		final Cell handedExisting = new Cell();

		/** Those structures, each as its class. */
		final Cell handedClasses = new Cell();

		/** Whether an operand is no quoted tag or list of tags: nothing is decided. */
		boolean unknown;

		/**
		 * Whether a tag is no structure's: an object of the run-time's own may have it.
		 */
		boolean foreign;

		/** The indices of all the lists that name a structure ({@link #searched}). */
		@Nullable Value all;

	}

	private final IdentityHashMap<LispCons, Which> whiches = new IdentityHashMap<>();

	private Which whichOf(LispCons form) {
		Which known = this.whiches.get(form);
		if (known != null) {
			return known;
		}
		Which made = new Which();
		int index = 0;
		LispVal lists = form.cdr() instanceof LispCons a ? a.cdr() : LispNil.INSTANCE;
		boolean single = "%OBJ-IS".equals(head(form));
		for (LispVal list = lists; list instanceof LispCons each; list = each.cdr(), index++) {
			LispVal datum = designatorDatum(each.car());
			if (datum == null) {
				made.unknown = true;
				continue;
			}
			LispVal tags = datum instanceof LispSymbol ? new LispCons(datum, LispNil.INSTANCE) : datum;
			for (LispVal tag = tags; tag instanceof LispCons t; tag = t.cdr()) {
				Struct struct = t.car() instanceof LispSymbol named ? this.structs.get(structureOf(named.name()))
						: null;
				if (struct == null) {
					made.foreign = true;
					continue;
				}
				if (made.index.containsKey(struct)) {
					continue;
				}
				int at = single ? 0 : index;
				made.index.put(struct, at);
				List<Which> all = struct.whiches;
				if (all == null) {
					all = new ArrayList<>();
					struct.whiches = all;
				}
				all.add(made);
				if (struct.exists()) {
					this.listing++;
					made.existing.value = join(made.existing.value, integer(at));
					made.classes.value = join(made.classes.value, Value.of(anyOf(struct)));
					this.listing--;
				}
				if (struct.anyHandedOut()) {
					this.listing++;
					made.handedExisting.value = join(made.handedExisting.value, integer(at));
					made.handedClasses.value = join(made.handedClasses.value,
							Value.of(struct.allHanded ? anyOf(struct) : handedOf(struct)));
					this.listing--;
				}
			}
		}
		this.whiches.put(form, made);
		return made;
	}

	/**
	 * {@code (%obj-which object '(tag ..) '(tag ..) ..)}: the index of the first list
	 * naming the object's tag, or nil.
	 */
	private Value which(LispCons form, @Nullable Scope scope) {
		List<Value> args = values(form.cdr(), scope);
		return blocked(args) || args.isEmpty() ? Value.BOTTOM : which(whichOf(form), args.get(0));
	}

	private Value which(Which which, Value object) {
		if (which.unknown) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		if (object.top) {
			result = which.foreign ? OTHER_OR_NIL
					: join(read(object.handed ? which.handedExisting : which.existing), NIL);
			// and each instance a value handed out keeps apart (below)
		}
		for (El el : object.els) {
			Struct struct = classOf(el);
			Integer index = struct == null ? null : which.index.get(struct);
			result = join(result, index != null ? integer(index)
					: which.foreign && (el == OTHER_EL || el instanceof Caught) ? OTHER_OR_NIL : NIL);
		}
		return result;
	}

	/**
	 * What a function that is one search ({@link Defun#search}) answers of an object: of
	 * one nothing is known of any of the lists' indices, those naming no structure with
	 * an instance too. What it answers finds a class object, and those of the instances
	 * alone may be as many as a value keeps apart ({@link #CLASS_OBJECTS}): every method
	 * of a class would then be walked for each.
	 */
	private Value searched(LispCons search, Value object) {
		Which which = whichOf(search);
		if (!object.top || which.unknown || which.foreign) {
			return which(which, object);
		}
		Value all = which.all;
		if (all == null) {
			all = NIL;
			this.listing++;
			for (int at : new TreeSet<>(which.index.values())) {
				all = join(all, integer(at));
			}
			this.listing--;
			which.all = all;
		}
		return all;
	}

	private static final Made CONS_PROBE = new Made(-1, new LispCons(LispNil.INSTANCE, LispNil.INSTANCE), Ctx.EMPTY,
			KIND_CONS);

	private static final Made VECTOR_PROBE = new Made(-2, new LispCons(LispNil.INSTANCE, LispNil.INSTANCE), Ctx.EMPTY,
			KIND_VECTOR);

	private static final Made TABLE_PROBE = new Made(-3, new LispCons(LispNil.INSTANCE, LispNil.INSTANCE), Ctx.EMPTY,
			KIND_TABLE);

	/** The value of a test of a value's type, decided element by element. */
	private Value typeTest(LispCons test, @Nullable Scope scope) {
		List<Value> args = argumentsOf(test, test.cdr(), scope);
		if (blocked(args)) {
			return Value.BOTTOM;
		}
		if (args.isEmpty()) {
			return BOOL;
		}
		Value value = args.get(0);
		return testValue(value, el -> passes(test, el), () -> passingTop(test, value.handed));
	}

	private Value testValue(Value value, Function<El, @Nullable Boolean> test,
			java.util.function.@Nullable Supplier<Value> passingTop) {
		if (value.isBottom()) {
			return Value.BOTTOM;
		}
		boolean any = false;
		boolean all = true;
		if (value.top) {
			if (passingTop == null || !passingTop.get().isBottom()) {
				return BOOL;
			}
			// nothing it stands for passes; of the instances a value handed out keeps
			// apart, each is told below
			all = false;
		}
		for (El el : value.els) {
			Boolean passes = test.apply(el);
			if (passes == null) {
				any = true;
				all = false;
			}
			else {
				any |= passes;
				all &= passes;
			}
		}
		return all ? T : any ? BOOL : NIL;
	}

	/** Whether an element passes a type test: true, false, or null for either. */
	private @Nullable Boolean passes(LispCons test, El el) {
		String op = ((LispSymbol) test.car()).name();
		if ("%OBJ-WHICH".equals(op) || "%OBJ-IS".equals(op)) {
			Which which = whichOf(test);
			if (which.unknown) {
				return null;
			}
			Struct struct = classOf(el);
			if (struct == null && which.foreign && (el == OTHER_EL || el instanceof Caught)) {
				return null;
			}
			return struct != null && which.index.containsKey(struct);
		}
		Struct predicate = this.predicates.get(op);
		if (predicate != null) {
			return passesStruct(predicate, el);
		}
		if (TYPE_PREDICATES.contains(op)) {
			return builtinPasses(op, el);
		}
		Defun defun = this.defuns.get(op);
		return defun != null && defun.typeTest ? passesDefun(defun, el) : null;
	}

	private static Boolean passesStruct(Struct predicate, El el) {
		Struct struct = classOf(el);
		return struct != null && struct.isA(predicate);
	}

	private @Nullable Boolean passesDefun(Defun test, El el) {
		Struct struct = classOf(el);
		if (struct == null) {
			return decide(((LispCons) test.body).car(), Map.of(test.params.required.get(0), el), 0);
		}
		return passesTest(test, struct);
	}

	/** Whether the instances of exactly a structure pass a type test. */
	private static final Object UNKNOWN_PASSES = new Object();

	private @Nullable Boolean passesTest(Defun test, Struct struct) {
		Object known = test.passes.get(struct);
		if (known != null) {
			return known == UNKNOWN_PASSES ? null : (Boolean) known;
		}
		Set<String> passing = test.passing;
		Boolean passes = passing != null ? (Boolean) passing.contains(struct.name)
				: decide(((LispCons) test.body).car(), Map.of(test.params.required.get(0), anyOf(struct)), 0);
		test.passes.put(struct, passes == null ? UNKNOWN_PASSES : passes);
		return passes;
	}

	/**
	 * A type test's body over one element: true, false, or null for either. A variable is
	 * the element, or what an inner test of it answered.
	 */
	private @Nullable Boolean decide(LispVal form, Map<String, Object> vars, int depth) {
		if (depth > 64) {
			return null;
		}
		if (form instanceof LispNil) {
			return Boolean.FALSE;
		}
		if (form instanceof LispTrue) {
			return Boolean.TRUE;
		}
		if (form instanceof LispSymbol symbol) {
			Object bound = vars.get(symbol.name());
			return bound instanceof El el ? (Boolean) (el != NIL_EL) : bound instanceof Boolean known ? known : null;
		}
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		List<LispVal> args = cons.cdr() instanceof LispCons a ? a.toList() : List.of();
		String op = head.name();
		switch (op) {
			case "IF" -> {
				if (args.size() < 2) {
					return null;
				}
				Boolean test = decide(args.get(0), vars, depth + 1);
				Boolean then = Boolean.FALSE.equals(test) ? null : decide(args.get(1), vars, depth + 1);
				Boolean otherwise = Boolean.TRUE.equals(test) ? null
						: args.size() > 2 ? decide(args.get(2), vars, depth + 1) : Boolean.FALSE;
				if (test != null) {
					return test ? then : otherwise;
				}
				return then != null && then.equals(otherwise) ? then : null;
			}
			case "OR", "AND" -> {
				boolean or = "OR".equals(op);
				boolean unknown = false;
				for (LispVal arg : args) {
					Boolean each = decide(arg, vars, depth + 1);
					if (each == null) {
						unknown = true;
					}
					else if (each == or) {
						return or;
					}
				}
				return unknown ? null : (Boolean) !or;
			}
			case "NOT", "NULL" -> {
				Boolean each = args.size() == 1 ? decide(args.get(0), vars, depth + 1) : null;
				return each == null ? null : (Boolean) !each;
			}
			case "LET" -> {
				if (args.size() != 2 || !(args.get(0) instanceof LispCons bindings)) {
					return null;
				}
				Map<String, Object> inner = new HashMap<>(vars);
				for (LispVal b : bindings.toList()) {
					if (!(b instanceof LispCons pair) || !(pair.car() instanceof LispSymbol v)
							|| !(pair.cdr() instanceof LispCons init)) {
						return null;
					}
					if (init.car() instanceof LispSymbol alias && vars.get(alias.name()) instanceof El el) {
						inner.put(v.name(), el);
					}
					else {
						Boolean known = decide(init.car(), vars, depth + 1);
						if (known == null) {
							inner.remove(v.name());
						}
						else {
							inner.put(v.name(), known);
						}
					}
				}
				return decide(args.get(1), inner, depth + 1);
			}
			default -> {
				if (args.isEmpty() || !(args.get(0) instanceof LispSymbol subject)
						|| !(vars.get(subject.name()) instanceof El el)) {
					return null;
				}
				return passes(cons, el);
			}
		}
	}

	/** A built-in type test of an element: true, false, or null for either. */
	private static @Nullable Boolean builtinPasses(String op, El el) {
		boolean atom = "ATOM".equals(op);
		return switch (el) {
			case Imm imm -> builtinTest(op, imm.value);
			case Ref ref -> ref.struct != null ? (Boolean) atom
					: ref.isFunction() ? (Boolean) (atom || "FUNCTIONP".equals(op)) : builtinTest(op, ref.object);
			case New made -> atom;
			case AnyOf any -> atom;
			case Group group -> atom;
			case Fn fn -> atom || "FUNCTIONP".equals(op);
			case Lam lam -> atom || "FUNCTIONP".equals(op);
			case Caught caught -> atom;
			case Made made -> switch (made.kind) {
				case KIND_CONS -> "CONSP".equals(op) || "LISTP".equals(op);
				case KIND_VECTOR -> "SIMPLE-VECTOR-P".equals(op) ? null
						: (Boolean) (atom || "VECTORP".equals(op) || "ARRAYP".equals(op));
				case KIND_TABLE -> atom || "HASH-TABLE-P".equals(op);
				default -> switch (op) {
					case "CONSP", "LISTP", "VECTORP", "ARRAYP", "SIMPLE-VECTOR-P", "ATOM" -> null;
					default -> Boolean.FALSE;
				};
			};
			case Sort sort -> {
				if (sort == BUILTIN_EL) {
					yield atom || "FUNCTIONP".equals(op);
				}
				yield switch (op) {
					case "SYMBOLP", "KEYWORDP", "HASH-TABLE-P", "FUNCTIONP" -> Boolean.FALSE;
					default -> null;
				};
			}
			default -> null;
		};
	}

	/** A built-in type test of a known value: true, false, or null for not known here. */
	private static @Nullable Boolean builtinTest(String op, LispVal value) {
		return switch (op) {
			case "INTEGERP", "RATIONALP", "NUMBERP", "REALP" -> value instanceof LispInteger;
			case "FLOATP" -> false;
			case "CHARACTERP" -> value instanceof LispChar;
			case "SYMBOLP" -> value instanceof LispSymbol || value instanceof LispNil || value instanceof LispTrue;
			case "KEYWORDP" -> value instanceof LispSymbol s && s.name().startsWith(":");
			case "CONSP" -> value instanceof LispCons;
			case "LISTP" -> value instanceof LispCons || value instanceof LispNil;
			case "ATOM" -> !(value instanceof LispCons);
			case "STRINGP" -> value instanceof LispString;
			case "SIMPLE-STRING-P" -> value instanceof LispString;
			case "HASH-TABLE-P" -> value instanceof LispHashTable;
			case "VECTORP", "ARRAYP" -> value instanceof LispString || value instanceof LispArray;
			case "SIMPLE-VECTOR-P" -> value instanceof LispArray ? null : Boolean.FALSE;
			case "FUNCTIONP" -> value instanceof LispLambda || value instanceof LispFunction;
			default -> null;
		};
	}

	/** The built-in tests only a number, a character or a string passes. */
	private static final Set<String> DATA_PREDICATES = Set.of("SIMPLE-STRING-P", "STRINGP", "INTEGERP", "FLOATP",
			"CHARACTERP", "NUMBERP", "RATIONALP", "REALP");

	/**
	 * What anything is where it passes a type test: the instances that exist and pass, a
	 * number or a string, or anything.
	 */
	private Value passingTop(LispCons test, boolean handed) {
		String op = ((LispSymbol) test.car()).name();
		if ("%OBJ-WHICH".equals(op) || "%OBJ-IS".equals(op)) {
			Which which = whichOf(test);
			return which.unknown || which.foreign ? Value.TOP : read(handed ? which.handedClasses : which.classes);
		}
		Struct predicate = this.predicates.get(op);
		if (predicate != null) {
			return read(handed ? predicate.handing : predicate.existing);
		}
		if (TYPE_PREDICATES.contains(op)) {
			return DATA_PREDICATES.contains(op) ? OTHER : Value.TOP;
		}
		Defun defun = this.defuns.get(op);
		return defun != null && defun.typeTest ? passingTop(defun, handed) : Value.TOP;
	}

	private Value passingTop(Defun test, boolean handed) {
		if (test.others == 0) {
			LispVal body = ((LispCons) test.body).car();
			String param = test.params.required.get(0);
			int others = 1;
			for (El probe : new El[] { T_EL, BUILTIN_EL, CONS_PROBE, VECTOR_PROBE, TABLE_PROBE }) {
				if (!Boolean.FALSE.equals(decide(body, Map.of(param, probe), 0))) {
					others = 4;
				}
			}
			if (others != 4) {
				if (!Boolean.FALSE.equals(decide(body, Map.of(param, OTHER_EL), 0))) {
					others |= 2;
				}
				if (!Boolean.FALSE.equals(decide(body, Map.of(param, NIL_EL), 0))) {
					others |= 8;
				}
			}
			test.others = others;
		}
		if (test.others == 4) {
			return Value.TOP;
		}
		Value result = handed ? handing(test) : existing(test);
		if ((test.others & 2) != 0) {
			result = listed(result, OTHER);
		}
		if ((test.others & 8) != 0) {
			result = listed(result, NIL);
		}
		return result;
	}

	/** The elements of a value that pass a type test, or that do not. */
	private Value refine(Value value, LispCons test, boolean passing) {
		if (value.top) {
			// of the instances a value handed out keeps apart, those that pass or not
			Value apart = value.els.length == 0 ? Value.BOTTOM : refine(apart(value), test, passing);
			Value whole = value.els.length == 0 ? value : Value.ESCAPED;
			if (!passing) {
				return apart.isBottom() ? whole : Value.handedOr(apart.els);
			}
			// what passes of what was handed out was handed out
			Value narrowed = passingTop(test, value.handed);
			if (narrowed.top) {
				return apart.isBottom() ? whole : Value.handedOr(apart.els);
			}
			if (apart.isBottom()) {
				return narrowed;
			}
			Value both = listed(narrowed, apart);
			return both.top ? value : both;
		}
		int kept = 0;
		El[] out = null;
		for (int i = 0; i < value.els.length; i++) {
			El el = value.els[i];
			Boolean passes = passes(test, el);
			if (passes == null || passes == passing) {
				if (out != null) {
					out[kept] = el;
				}
				kept++;
			}
			else if (out == null) {
				out = new El[value.els.length];
				System.arraycopy(value.els, 0, out, 0, i);
			}
		}
		if (out == null) {
			return value;
		}
		return kept == 0 ? Value.BOTTOM : new Value(Arrays.copyOf(out, kept), false);
	}

	private boolean isTypeTestCall(LispCons cons) {
		if (!(cons.car() instanceof LispSymbol head) || !(cons.cdr() instanceof LispCons a)
				|| !(a.car() instanceof LispSymbol)) {
			return false;
		}
		String op = head.name();
		if ("%OBJ-WHICH".equals(op) || "%OBJ-IS".equals(op)) {
			return true;
		}
		if (!(a.cdr() instanceof LispNil)) {
			return false;
		}
		if (this.predicates.containsKey(op) || TYPE_PREDICATES.contains(op)) {
			return true;
		}
		Defun defun = this.defuns.get(op);
		return defun != null && defun.typeTest;
	}

	// --- what a test tells
	// --------------------------------------------------------------

	private static final int NOT_NIL = 0;

	private static final int IS_NIL = 1;

	private static final int PASSES = 2;

	private static final int FAILS = 3;

	private static final int SAME = 4;

	private static final int NOT_SAME = 5;

	private static final int EQUAL = 6;

	private static final int EQUAL_OR_NIL = 7;

	/**
	 * The scope of an arm: each variable a test tells of holds what passes it, or what
	 * does not.
	 */
	private @Nullable Scope refineScope(LispVal test, @Nullable Scope scope, boolean passing) {
		if (test instanceof LispSymbol symbol) {
			return refineVar(scope, symbol.name(), passing ? NOT_NIL : IS_NIL, null, null);
		}
		if (!(test instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return scope;
		}
		LispVal rest = cons.cdr();
		switch (head.name()) {
			case "NULL", "NOT" -> {
				return rest instanceof LispCons a && a.cdr() instanceof LispNil ? refineScope(a.car(), scope, !passing)
						: scope;
			}
			case "AND", "OR" -> {
				boolean each = "AND".equals(head.name()) == passing;
				if (!each && !(rest instanceof LispCons one && one.cdr() instanceof LispNil)) {
					return eitherScope(rest, scope, passing);
				}
				Scope at = scope;
				for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
					at = refineScope(c.car(), at, passing);
				}
				return at;
			}
			case "THE" -> {
				return rest instanceof LispCons type && type.cdr() instanceof LispCons value
						? refineScope(value.car(), scope, passing) : scope;
			}
			case "EQ", "EQL" -> {
				if (!(rest instanceof LispCons a) || !(a.cdr() instanceof LispCons b)
						|| !(b.cdr() instanceof LispNil)) {
					return scope;
				}
				El right = constantOf(b.car());
				if (a.car() instanceof LispSymbol var && right != null && constantOf(var) == null) {
					return refineVar(scope, var.name(), passing ? SAME : NOT_SAME, null, right);
				}
				El left = constantOf(a.car());
				if (b.car() instanceof LispSymbol var && left != null && constantOf(var) == null) {
					return refineVar(scope, var.name(), passing ? SAME : NOT_SAME, null, left);
				}
				return scope;
			}
			case "EQUAL" -> {
				if (!(rest instanceof LispCons a) || !(a.cdr() instanceof LispCons b)
						|| !(b.cdr() instanceof LispNil)) {
					return scope;
				}
				Imm text = textOf(b.car(), scope);
				LispVal subject = text != null ? a.car() : b.car();
				text = text != null ? text : textOf(a.car(), scope);
				// under an or, the variable may be nil where what follows it is the text
				boolean orNil = subject != subjectOf(subject);
				if (text != null && subjectOf(subject) instanceof LispSymbol var && constantOf(var) == null) {
					return refineVar(scope, var.name(), !passing ? NOT_SAME : orNil ? EQUAL_OR_NIL : EQUAL, null, text);
				}
				return scope;
			}
			default -> {
				if (isTypeTestCall(cons)) {
					String var = ((LispSymbol) ((LispCons) rest).car()).name();
					return refineVar(scope, var, passing ? PASSES : FAILS, cons, null);
				}
				return scope;
			}
		}
	}

	/**
	 * The scope of the arm of an {@code or} that passes, or of an {@code and} that does
	 * not: one of its forms does, so where each tells of one variable alone -- a Java
	 * cast's {@code (or (null x) (test x))} --, the variable holds what passes one of
	 * them. A form that tells of another variable, or of none, leaves the scope as it
	 * was.
	 */
	private @Nullable Scope eitherScope(LispVal forms, @Nullable Scope scope, boolean passing) {
		String name = null;
		Value either = Value.BOTTOM;
		for (LispVal item = forms; item instanceof LispCons c; item = c.cdr()) {
			Scope refined = refineScope(c.car(), scope, passing);
			if (refined == scope || refined == null) {
				return scope;
			}
			// the bindings the form made, the newest first: all of one variable
			Scope at = refined;
			while (at != scope) {
				if (at == null || at.kind != Scope.VAR || name != null && !name.equals(at.name)) {
					return scope;
				}
				name = at.name;
				at = at.parent;
			}
			either = listed(either, ((Binding) refined.bound).value);
		}
		if (name == null) {
			return scope;
		}
		Binding bound = Scope.var(scope, name);
		if (bound == null || either.same(bound.value)) {
			return scope;
		}
		Binding made = new Binding(either, ++this.made);
		made.base = bound;
		made.failed = either.top ? bound.failed : null;
		return new Scope(scope, Scope.VAR, name, made);
	}

	/**
	 * The immediate a constant form spells: a quoted symbol, a number, a character, a
	 * keyword.
	 */
	private @Nullable El constantOf(LispVal form) {
		if (form instanceof LispNil || form instanceof LispTrue || form instanceof LispInteger
				|| form instanceof LispChar) {
			return imm(form);
		}
		if (form instanceof LispSymbol symbol) {
			return symbol.name().startsWith(":") || "T".equals(symbol.name()) || "NIL".equals(symbol.name()) ? imm(form)
					: null;
		}
		LispVal datum = designatorDatum(form);
		return datum == null || datum instanceof LispString ? null : imm(datum);
	}

	private @Nullable Scope refineVar(@Nullable Scope scope, String name, int how, @Nullable LispCons test,
			@Nullable El constant) {
		Binding bound = Scope.var(scope, name);
		if (bound == null) {
			return scope;
		}
		Binding root = bound;
		while (root.base != null) {
			root = root.base;
		}
		if (root.readers != null) {
			// a variable the walk's closures share: one of them may assign it meanwhile
			Set<String> assigned = this.current.code.assigned;
			if (assigned != null && assigned.contains(name)) {
				return scope;
			}
			root.readers.add(this.current);
		}
		Value value = bound.value;
		Value refined = value;
		List<LispCons> failed = bound.failed;
		switch (how) {
			case NOT_NIL -> refined = notNil(value);
			case IS_NIL -> {
				refined = hasNil(value) ? NIL : Value.BOTTOM;
				failed = null;
			}
			case PASSES -> {
				refined = refine(value, Objects.requireNonNull(test), true);
				if (value.top && !refined.top && failed != null) {
					for (LispCons before : failed) {
						refined = refine(refined, before, false);
					}
				}
				if (!refined.top) {
					failed = null;
				}
			}
			case FAILS -> {
				if (value.top) {
					failed = failed == null ? new ArrayList<>() : new ArrayList<>(failed);
					failed.add(Objects.requireNonNull(test));
					if (value.els.length > 0) {
						// the instances a value handed out keeps apart that do not pass
						refined = refine(value, test, false);
					}
				}
				else {
					refined = refine(value, Objects.requireNonNull(test), false);
				}
			}
			case SAME -> {
				El same = Objects.requireNonNull(constant);
				refined = value.top || value.has(same) || same instanceof Imm imm && imm.isData() && value.has(OTHER_EL)
						? Value.of(same) : Value.BOTTOM;
			}
			case EQUAL, EQUAL_OR_NIL -> {
				// what may be equal to the text; a string of the run's that is stays one
				// the run may write
				El text = Objects.requireNonNull(constant);
				if (!value.top) {
					List<El> kept = new ArrayList<>(value.els.length);
					for (El el : value.els) {
						if (!Boolean.FALSE.equals(equal(text, el)) || how == EQUAL_OR_NIL && el == NIL_EL) {
							kept.add(el);
						}
					}
					refined = kept.size() == value.els.length ? value
							: kept.isEmpty() ? Value.BOTTOM : new Value(kept.toArray(El[]::new), false);
				}
			}
			default -> {
				if (!value.top && constant != null && value.has(constant)) {
					List<El> kept = new ArrayList<>(Arrays.asList(value.els));
					kept.remove(constant);
					refined = kept.isEmpty() ? Value.BOTTOM : new Value(kept.toArray(El[]::new), false);
				}
			}
		}
		if (refined == value && failed == bound.failed) {
			return scope;
		}
		Binding made = new Binding(refined, ++this.made);
		made.base = bound;
		made.failed = failed;
		return new Scope(scope, Scope.VAR, name, made);
	}

	// --- the answers
	// ----------------------------------------------------------------------

	/**
	 * The arms no run takes, by the program's {@code if}: 1 the consequent, 2 the
	 * alternative.
	 */
	IdentityHashMap<LispCons, Integer> deadArms() {
		IdentityHashMap<LispCons, Integer> dead = new IdentityHashMap<>();
		if (this.abandoned) {
			return dead;
		}
		// the arms taken of each of the program's if, by every copy of it walked
		IdentityHashMap<LispCons, Integer> taken = new IdentityHashMap<>();
		for (Map.Entry<LispCons, int[]> entry : this.arms.entrySet()) {
			LispCons source = this.sources.get(entry.getKey());
			if (source != null) {
				taken.merge(source, entry.getValue()[0], (a, b) -> a | b);
			}
		}
		for (Map.Entry<LispCons, Integer> entry : taken.entrySet()) {
			int arms = entry.getValue();
			if (arms != 3) {
				dead.put(entry.getKey(), arms == 1 ? 2 : arms == 2 ? 1 : BOTH_ARMS);
			}
		}
		return dead;
	}

	/** Of {@link #deadArms}: neither arm, the test of the {@code if} never returning. */
	static final int BOTH_ARMS = 3;

	/**
	 * The calls of a function no run makes, by the program's cell, each with how many of
	 * its arguments a run may evaluate: one of those never returns
	 * ({@code .kb/startup-image.md}, "The fold").
	 */
	IdentityHashMap<LispCons, Integer> deadCalls() {
		IdentityHashMap<LispCons, Integer> dead = new IdentityHashMap<>();
		if (this.abandoned) {
			return dead;
		}
		Set<LispCons> made = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Map.Entry<LispCons, int[]> entry : this.calls.entrySet()) {
			LispCons source = this.sources.get(entry.getKey());
			if (source == null) {
				continue;
			}
			if (entry.getValue()[1] != 0) {
				made.add(source);
			}
			else {
				dead.merge(source, entry.getValue()[0], Math::max);
			}
		}
		dead.keySet().removeAll(made);
		return dead;
	}

	/**
	 * The rests of bodies no run reaches, by the program's cell: what follows a form that
	 * never returns, the body of a clause never taken, of a closure never called -- in
	 * every walk that met it.
	 */
	Set<LispCons> deadTails() {
		Set<LispCons> dead = Collections.newSetFromMap(new IdentityHashMap<>());
		if (this.abandoned) {
			return dead;
		}
		for (LispCons tail : this.cutTails) {
			if (!this.walkedCells.contains(tail)) {
				LispCons source = this.sources.get(tail);
				if (source != null) {
					dead.add(source);
				}
			}
		}
		return dead;
	}

	/** Of each rest of a body no run reaches: the form before it, which never returns. */
	IdentityHashMap<LispCons, LispVal> tailCauses() {
		IdentityHashMap<LispCons, LispVal> causes = new IdentityHashMap<>();
		for (Map.Entry<LispCons, LispVal> entry : this.tailCause.entrySet()) {
			LispCons source = this.sources.get(entry.getKey());
			if (source != null) {
				causes.put(source, entry.getValue());
			}
		}
		return causes;
	}

	/**
	 * The structures no instance of which, nor of a structure including one, the heap
	 * holds or reached code makes: a test of their tags is false wherever a run takes it.
	 * None where the analysis ran past its budget.
	 */
	Set<String> unmadeStructures() {
		Set<String> unmade = new HashSet<>();
		if (this.abandoned) {
			return unmade;
		}
		for (Struct struct : this.structs.values()) {
			boolean made = false;
			for (Struct member : struct.family) {
				made |= member.exists();
			}
			if (!made) {
				unmade.add(struct.name);
			}
		}
		return unmade;
	}

	/** Whether the analysis ran past its budget, and so decided nothing. */
	boolean abandoned() {
		return this.abandoned;
	}

	/** How many functions it found reached, though it gave up. */
	int reachedSoFar() {
		return this.reached.size();
	}

	/** The joins it made. */
	long joins() {
		return this.joins;
	}

	/**
	 * Leaves it the joins another walk of the program did not make of the budget of both.
	 */
	void after(StartupFold other) {
		this.budget = BUDGET_JOINS - other.joins;
	}

	/**
	 * Gives up a walk that ran beside another which abandoned: where its joins pass what
	 * the one budget of both leaves it, it decides nothing, as when it had stopped there
	 * ({@link #after}).
	 * @param other the walk that abandoned
	 */
	void afterAbandoning(StartupFold other) {
		if (this.joins > BUDGET_JOINS - other.joins) {
			this.abandoned = true;
		}
	}

	/**
	 * Stops the walk at its next item: it ends as abandoned, its answers none.
	 */
	void cancel() {
		this.cancelled = true;
	}

	/** The names of the functions some reached code calls: every one, where abandoned. */
	Set<String> reachedFunctions() {
		return this.abandoned ? this.defuns.keySet() : this.reached.keySet();
	}

	/**
	 * Whether a global may be read by a name the program computes: none may be dropped.
	 */
	boolean readsUnknown() {
		return this.readsUnknown || this.globalsUnknown || this.abandoned;
	}

	/**
	 * A call the module makes as it starts, before any code of an export runs: a function
	 * of the program given an object of the heap and what a cell of that object holds
	 * then ({@code StartupImage.Remake}). The walk takes it for code that runs whatever
	 * the heap holds.
	 * @param definition the function's definition, a form of the program
	 * @param object the object, an instance of the heap
	 * @param cell the cell's index among the instance's slots
	 */
	void startsWith(LispVal definition, LispInstance object, int cell) {
		String name = resolvedName(definition);
		if (name == null) {
			throw new IllegalStateException("the function the module starts with is no definition of the program");
		}
		LispVal quoted = new LispCons(new LispSymbol("QUOTE"), new LispCons(object, LispNil.INSTANCE));
		LispVal held = new LispCons(new LispSymbol("%OBJ-REF"),
				new LispCons(quoted, new LispCons(new LispInteger(cell), LispNil.INSTANCE)));
		LispVal call = new LispCons(new LispSymbol(name), new LispCons(quoted, new LispCons(held, LispNil.INSTANCE)));
		this.alwaysRun.add(new LispCons(call, LispNil.INSTANCE));
	}

	/** The resolved name of a definition form of the program. */
	@Nullable String resolvedName(LispVal definition) {
		if (definition instanceof LispCons cons) {
			LispCons made = this.resolvedOf.get(cons);
			if (made != null && made.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
				return name.name();
			}
		}
		return null;
	}

	String summary() {
		int folded = 0;
		int neither = 0;
		for (int[] taken : this.arms.values()) {
			if (taken[0] == 1 || taken[0] == 2) {
				folded++;
			}
			else if (taken[0] == 0) {
				neither++;
			}
		}
		int made = 0;
		for (Struct struct : this.structs.values()) {
			if (struct.fresh) {
				made++;
			}
		}
		int tails = 0;
		for (LispCons tail : this.cutTails) {
			if (!this.walkedCells.contains(tail)) {
				tails++;
			}
		}
		if (STATS) {
			statistics();
		}
		return (this.abandoned ? "ABANDONED past its budget, " : "") + this.walks + " walks of " + this.itemCount
				+ " contexts (" + this.joins + " joins), " + this.reached.size() + " of " + this.defuns.size()
				+ " functions reached, " + folded + " of " + this.arms.size() + " tests decided (" + neither
				+ " never returning), " + tails + " tails cut, " + (this.abandoned ? 0 : deadCalls().size())
				+ " calls no run makes, " + made + " structures made after the start-up"
				+ (this.filled != null ? ", " + this.filledLate.cardinality() + " objects known before a run makes them"
						: "")
				+ (this.constantCalls > 0 ? ", " + this.constantCalls + " calls of constants evaluated" : "")
				+ (this.fine
						? ", walked finely" + (this.questions > 0 ? ", " + this.questions + " questions asked" : "")
						: "")
				+ (this.told > 0 ? ", " + this.told + " tables of members answered" : "")
				+ (this.textWritten ? ", a text of constants written in " + this.textWrittenIn : "")
				+ (this.anythingCalled ? ", a call of anything" : "")
				+ (this.globalsUnknown ? ", globals written by computed names" : "")
				+ (this.readsUnknown ? ", globals read by computed names" : "")
				+ (this.slotsUnknown ? ", slots written by computed places" : "");
	}

	/** What the analysis found hard, on standard error. */
	private void statistics() {
		StringBuilder out = new StringBuilder("startup-fold:");
		for (String at : this.anythingCalledWhere) {
			out.append("\n  a call of anything: ").append(at.length() > 300 ? at.substring(at.length() - 300) : at);
		}
		List<Map.Entry<String, int[]>> notes = new ArrayList<>(this.unknowns.entrySet());
		notes.sort((a, b) -> b.getValue()[0] != a.getValue()[0] ? b.getValue()[0] - a.getValue()[0]
				: a.getKey().compareTo(b.getKey()));
		for (Map.Entry<String, int[]> note : notes) {
			out.append("\n  ").append(note.getValue()[0]).append(' ').append(note.getKey());
		}
		List<Code> codes = new ArrayList<>(this.defuns.values());
		codes.addAll(this.closures.values());
		codes.removeIf(code -> code.items.size() < 2);
		codes.sort((a, b) -> b.items.size() - a.items.size());
		out.append("\n  the most contexts:");
		for (int i = 0; i < Math.min(40, codes.size()); i++) {
			Code code = codes.get(i);
			long walked = 0;
			for (Item item : code.items.values()) {
				walked += item.walks;
			}
			out.append("\n    ")
				.append(code.items.size())
				.append(' ')
				.append(walked)
				.append(' ')
				.append(code instanceof Defun defun ? defun.name : "a closure");
		}
		List<Code> costliest = new ArrayList<>(this.defuns.values());
		costliest.addAll(this.closures.values());
		costliest.sort((a, b) -> Long.compare(b.joins, a.joins));
		out.append("\n  the most joins:");
		for (int i = 0; i < Math.min(30, costliest.size()); i++) {
			Code code = costliest.get(i);
			long walked = code.wild == null ? 0 : code.wild.walks;
			for (Item item : code.items.values()) {
				walked += item.walks;
			}
			out.append("\n    ").append(code.joins).append(' ').append(walked).append(' ').append(nameOf(code));
		}
		List<Item> busiest = new ArrayList<>(this.allItems);
		busiest.sort((a, b) -> b.walks != a.walks ? b.walks - a.walks : a.id - b.id);
		out.append("\n  the most walks:");
		for (int i = 0; i < Math.min(30, busiest.size()); i++) {
			Item item = busiest.get(i);
			out.append("\n    ")
				.append(item.walks)
				.append(' ')
				.append(item.code instanceof Defun defun ? defun.name
						: item.code instanceof Root root ? "a root " + abbreviated(root.form) : "a closure")
				.append(" for ")
				.append(item.key == null ? "any" : describe(item.key));
		}
		String why = System.getProperty("rontolisp.startup-image.fold.why");
		if (why != null) {
			for (String name : why.split(";")) {
				Defun defun = this.defuns.get(name);
				if (defun == null) {
					out.append("\n  no function ").append(name);
					continue;
				}
				out.append("\n  ")
					.append(name)
					.append(defun.reached ? " reached" : " not reached")
					.append(defun.typeTest ? ", a type test" : "")
					.append(defun.opaque ? ", opaque" : "")
					.append(defun.owner != null ? ", of " + defun.owner.name : "")
					.append(defun.allocates != null ? ", makes " + defun.allocates.name : "");
				List<Item> items = new ArrayList<>(defun.items.values());
				if (defun.wild != null) {
					items.add(0, defun.wild);
				}
				if (defun.overflow != null) {
					items.add(0, defun.overflow);
				}
				HashMap<Item, TextKey> texts = new HashMap<>();
				if (defun.textItems != null) {
					defun.textItems.forEach((key, item) -> texts.put(item, key));
					items.addAll(defun.textItems.values());
				}
				for (Item item : items) {
					out.append("\n    ")
						.append(item.key != null ? describe(item.key)
								: texts.containsKey(item) ? "any" : item == defun.overflow ? "past its walks" : "wild")
						.append(texts.containsKey(item) ? " of a text" : "")
						.append(": walks ")
						.append(item.walks)
						.append(item.entered ? "" : ", not entered")
						.append(item.escaped ? ", escaped" : "");
					for (int i = 0; i < item.params.length; i++) {
						out.append("\n      param ")
							.append(i)
							.append(" = ")
							.append(describe(item.params[i].value))
							.append(item.params[i].missing ? " (may be missing)" : "");
					}
					out.append("\n      result = ").append(describe(item.result));
					out.append("\n      thrown = ").append(describe(item.thrown));
				}
			}
		}
		if (EDGES != null) {
			try {
				java.nio.file.Files.write(java.nio.file.Path.of(EDGES), this.edges);
			}
			catch (java.io.IOException ex) {
				out.append("\n  ").append(ex);
			}
		}
		String dump = System.getProperty("rontolisp.startup-image.fold.reached");
		if (dump != null) {
			try {
				List<String> lines = new ArrayList<>();
				for (Defun defun : this.defuns.values()) {
					long walked = (defun.wild == null ? 0 : defun.wild.walks)
							+ (defun.overflow == null ? 0 : defun.overflow.walks);
					for (Item item : defun.items.values()) {
						walked += item.walks;
					}
					if (defun.textItems != null) {
						for (Item item : defun.textItems.values()) {
							walked += item.walks;
						}
					}
					lines.add((defun.reached ? "R " : "- ") + defun.items.size() + " " + walked + " " + defun.name
							+ (defun.reachedFrom == null ? "" : "\t<- " + defun.reachedFrom));
				}
				for (Closure closure : this.closures.values()) {
					if (closure.enteredFrom != null) {
						lines.add("C " + nameOf(closure) + "\t<- " + closure.enteredFrom + "\t"
								+ abbreviated(closure.form));
					}
				}
				java.nio.file.Files.write(java.nio.file.Path.of(dump), lines);
			}
			catch (java.io.IOException ex) {
				out.append("\n  ").append(ex);
			}
		}
		System.err.println(out);
	}

	private static String abbreviated(LispVal form) {
		String text = form.print();
		return text.length() > 120 ? text.substring(0, 120) : text;
	}

	private String describe(Value value) {
		if (value.top && value.els.length == 0) {
			return value.handed ? "handed out" : "anything";
		}
		StringBuilder out = new StringBuilder(value.top ? "handed out or {" : "{");
		for (int i = 0; i < value.els.length && i < 12; i++) {
			out.append(i == 0 ? "" : ", ").append(describe(value.els[i]));
		}
		return out.append(value.els.length > 12 ? ", .. " + value.els.length + "}" : "}").toString();
	}

	private String describe(Object element) {
		return switch (element) {
			case Imm imm -> imm.key.length() > 80 ? imm.key.substring(0, 80) + ".." : imm.key;
			case Ref ref -> ref.struct != null ? "heap " + ref.struct.name + "#" + ref.id
					: ref.object.getClass().getSimpleName() + "#" + ref.id;
			case New made -> (made.ctx == Ctx.PLACE ? "each new " : "new ") + made.struct.name + "#" + made.id;
			case AnyOf any -> (any.handed ? "handed " : "any ") + any.struct.name;
			case Group group -> "a group of " + group.members.size() + " " + group.struct.name + "#" + group.id;
			case Fn fn -> "#'" + fn.defun.name;
			case Lam lam -> "lambda#" + lam.id;
			case Made made -> "made" + made.kind + "#" + made.id;
			case Caught caught -> "caught#" + caught.id;
			case Sort sort -> sort.name;
			default -> String.valueOf(element);
		};
	}

	static String structureOf(String tag) {
		return tag.startsWith(STRUCT_PREFIX) ? tag.substring(STRUCT_PREFIX.length()) : tag;
	}

}
