package am.ik.rontolisp;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The nodes of a program's literal data that more than one top-level form reaches,
 * spelled so that the program printed a form a line reads back with each of them one
 * object. A {@code #n=} label ends with the form it is read in ({@link ReadBackLabels}),
 * and a program holds such nodes all the same: a top-level {@code progn} of two
 * definitions sharing a label, which the front end splits, or a macro splicing one
 * constant of its image into two forms.
 *
 * <p>
 * What such a node reaches is reached from both forms too, so the shared nodes are closed
 * downward, and a connected set of them is a UNIT, as the compilers build one
 * ({@code compiler/QuotedSharing}). A unit is defined once, ahead of the first form that
 * reaches it, by a form only a read evaluates --
 * {@code (cl:eval-when (:compile-toplevel :execute) (cl:defparameter
 * rontolisp::%ir-shared-N '(entry...)))}, the entries being the nodes the forms come in
 * through -- and a form holds {@code #.(cl:nth K rontolisp::%ir-shared-N)} where it held
 * the entry: every reader evaluates that where it reads, the interpreter and a compile's
 * front end alike, and is handed the one object.
 */
public final class ReadBackSharing {

	private static final LispSymbol EVAL_WHEN = new LispSymbol(LispNames.CL_PKG + ":EVAL-WHEN");

	private static final LispSymbol DEFPARAMETER = new LispSymbol(LispNames.CL_PKG + ":DEFPARAMETER");

	private static final LispSymbol NTH = new LispSymbol(LispNames.CL_PKG + ":NTH");

	private static final String TABLE_PREFIX = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, "%IR-SHARED-");

	/** The shared nodes, closed downward. */
	private final Set<LispVal> shared;

	/** An entry's unit and its place in the unit's table. */
	private final Map<LispVal, int[]> entries = new IdentityHashMap<>();

	private final Set<LispVal> tables = identitySet();

	private final List<LispVal> forms = new ArrayList<>();

	private ReadBackSharing(Set<LispVal> shared) {
		this.shared = shared;
	}

	/**
	 * Spells the nodes two forms of a program reach.
	 * @param program the top-level forms, each as it is about to be printed on its own
	 * @return the forms to print in their place: the program's own when no node is
	 * shared, else each with a read-time reference where it held an entry of a unit, and
	 * a unit's definition ahead of the first form that reaches it
	 */
	public static ReadBackSharing of(List<LispVal> program) {
		Map<LispVal, Integer> owners = new IdentityHashMap<>();
		Set<LispVal> shared = identitySet();
		Deque<LispVal> pending = new ArrayDeque<>();
		for (int i = 0; i < program.size(); i++) {
			Integer form = i;
			literals(program.get(i), literal -> {
				pending.push(literal);
				while (!pending.isEmpty()) {
					LispVal node = LispCircularLiteral.unwrapped(pending.pop());
					if (!ReadBackLabels.isAggregate(node) || shared.contains(node)) {
						continue;
					}
					Integer owner = owners.putIfAbsent(node, form);
					if (owner == null) {
						ReadBackLabels.pushChildren(node, pending);
					}
					else if (!owner.equals(form)) {
						closeDownward(node, shared);
					}
				}
			});
		}
		ReadBackSharing sharing = new ReadBackSharing(shared);
		if (shared.isEmpty()) {
			sharing.forms.addAll(program);
			return sharing;
		}
		sharing.spell(program);
		return sharing;
	}

	/**
	 * {@return the forms to print, in order}
	 */
	public List<LispVal> forms() {
		return this.forms;
	}

	/**
	 * Whether a form of {@link #forms()} is a unit's definition, which is no form of the
	 * program: nothing of it is to be lowered or guarded.
	 * @param form the form
	 * @return whether this sharing wrote it
	 */
	public boolean defines(LispVal form) {
		return this.tables.contains(form);
	}

	private void spell(List<LispVal> program) {
		// The units: shared nodes an edge connects.
		Map<LispVal, LispVal> parents = new IdentityHashMap<>();
		Deque<LispVal> children = new ArrayDeque<>();
		for (LispVal node : this.shared) {
			ReadBackLabels.pushChildren(node, children);
			while (!children.isEmpty()) {
				LispVal child = LispCircularLiteral.unwrapped(children.pop());
				if (this.shared.contains(child)) {
					LispVal from = find(parents, node);
					LispVal to = find(parents, child);
					if (from != to) {
						parents.put(to, from);
					}
				}
			}
		}
		// The entries, in program order: the shared nodes a form's literal is, or a node
		// only that form reaches points at. A unit's table stands ahead of the first
		// form that comes in through one of its entries.
		Map<LispVal, List<LispVal>> unitEntries = new IdentityHashMap<>();
		List<List<List<LispVal>>> unitsAhead = new ArrayList<>();
		Deque<LispVal> pending = new ArrayDeque<>();
		for (LispVal form : program) {
			List<List<LispVal>> ahead = new ArrayList<>();
			unitsAhead.add(ahead);
			Set<LispVal> seen = identitySet();
			literals(form, literal -> {
				pending.push(literal);
				while (!pending.isEmpty()) {
					LispVal node = LispCircularLiteral.unwrapped(pending.pop());
					if (!ReadBackLabels.isAggregate(node) || !seen.add(node)) {
						continue;
					}
					if (!this.shared.contains(node)) {
						ReadBackLabels.pushChildren(node, pending);
					}
					else if (!this.entries.containsKey(node)) {
						List<LispVal> unit = unitEntries.computeIfAbsent(find(parents, node), root -> {
							List<LispVal> made = new ArrayList<>();
							ahead.add(made);
							return made;
						});
						this.entries.put(node, new int[] { 0, unit.size() });
						unit.add(node);
					}
				}
			});
		}
		int units = 0;
		for (int i = 0; i < program.size(); i++) {
			for (List<LispVal> unit : unitsAhead.get(i)) {
				for (LispVal entry : unit) {
					Objects.requireNonNull(this.entries.get(entry))[0] = units;
				}
				LispVal table = table(units++, unit);
				this.tables.add(table);
				this.forms.add(table);
			}
			this.forms.add(referring(program.get(i)));
		}
	}

	// (cl:eval-when (:compile-toplevel :execute) (cl:defparameter rontolisp::%ir-shared-N
	// '(entry...))): evaluated where it is read and by nothing later -- no compiled
	// program holds the table. The datum is wrapped whole, a circle or not: every walk
	// of the form ahead of its print is a tree's.
	private static LispVal table(int number, List<LispVal> unit) {
		LispVal datum = LispNil.INSTANCE;
		for (int i = unit.size() - 1; i >= 0; i--) {
			datum = new LispCons(unit.get(i), datum);
		}
		LispVal quoted = list(ReaderSymbols.QUOTE, new LispCircularLiteral(datum));
		LispVal situations = list(new LispSymbol(":COMPILE-TOPLEVEL"), new LispSymbol(":EXECUTE"));
		return list(EVAL_WHEN, situations, list(DEFPARAMETER, new LispSymbol(TABLE_PREFIX + number), quoted));
	}

	// (%read-eval (cl:nth K rontolisp::%ir-shared-N)), the reader's own marker of
	// #.(cl:nth K ...), which is how the printer of a text to read back prints it.
	private LispVal reference(LispVal entry) {
		int[] place = Objects.requireNonNull(this.entries.get(entry));
		return list(new LispSymbol(LispNames.READ_EVAL),
				list(NTH, new LispInteger(place[1]), new LispSymbol(TABLE_PREFIX + place[0])));
	}

	// A form with a reference where its literals held an entry.
	private LispVal referring(LispVal code) {
		if (!(code instanceof LispCons)) {
			return (code instanceof LispCircularLiteral || ReadBackLabels.isAggregate(code))
					? referringDatum(code, new IdentityHashMap<>()) : code;
		}
		return LispTrees.rebuildSpine(code, node -> {
			if (!(node instanceof LispCons cell)) {
				return null;
			}
			LispVal quoted = ReadBackLabels.quotedDatum(cell);
			if (quoted == null) {
				return null;
			}
			LispVal referring = referringDatum(quoted, new IdentityHashMap<>());
			return (referring == quoted) ? cell : SourceProvenance.inherit(cell,
					new LispCons(cell.car(), new LispCons(referring, LispNil.INSTANCE)));
		}, this::referring);
	}

	// A literal with a reference in the place of each entry it reaches: a new node per
	// old one leading to an entry, every other node as it stands.
	private LispVal referringDatum(LispVal literal, Map<LispVal, LispVal> copies) {
		Set<LispVal> leading = LispTrees.nodesLeadingTo(literal, this::isEntry,
				node -> isEntry(node) ? List.of() : nodesOf(node));
		return leading.isEmpty() ? literal : copy(literal, leading, copies);
	}

	private boolean isEntry(LispVal node) {
		return this.shared.contains(node);
	}

	// What a node points at that can lead on: the aggregates and the wrappers.
	private static List<LispVal> nodesOf(LispVal node) {
		if (node instanceof LispCircularLiteral literal) {
			return List.of(literal.datum());
		}
		Deque<LispVal> children = new ArrayDeque<>();
		ReadBackLabels.pushChildren(node, children);
		List<LispVal> nodes = new ArrayList<>(children.size());
		for (LispVal child : children) {
			if (child instanceof LispCircularLiteral || ReadBackLabels.isAggregate(child)) {
				nodes.add(child);
			}
		}
		return nodes;
	}

	private LispVal copy(LispVal node, Set<LispVal> leading, Map<LispVal, LispVal> copies) {
		if (!leading.contains(node)) {
			return node;
		}
		if (this.shared.contains(node)) {
			return reference(node);
		}
		LispVal copied = copies.get(node);
		if (copied != null) {
			return copied;
		}
		return switch (node) {
			case LispCircularLiteral literal -> {
				// a wrapped entry is the reference itself, which holds no circle
				LispVal datum = copy(literal.datum(), leading, copies);
				yield this.shared.contains(literal.datum()) ? datum : new LispCircularLiteral(datum);
			}
			case LispCons head -> copySpine(head, leading, copies);
			// (an array the reader cannot write is a value a #. computed, and stands)
			case LispArray array when array.displacedTo() == null && !array.hasFillPointer() && !array.adjustable() -> {
				LispVal[] data = array.data().clone();
				LispVal out = new LispArray(array.dimensions(), data, -1, false, array.elementTypeCode());
				copies.put(array, out);
				for (int i = 0; i < data.length; i++) {
					if (data[i] != null) {
						data[i] = copy(data[i], leading, copies);
					}
				}
				yield out;
			}
			case LispInstance instance -> {
				LispVal[] slots = new LispVal[instance.cellCount()];
				for (int i = 0; i < slots.length; i++) {
					slots[i] = instance.slot(i);
				}
				LispVal out = new LispInstance(instance.layout(), slots);
				copies.put(instance, out);
				for (int i = 0; i < instance.slotCount(); i++) {
					slots[i] = copy(slots[i], leading, copies);
				}
				yield out;
			}
			case LispStructLiteral literal -> {
				LispStructLiteral out = new LispStructLiteral(literal.typeName(), literal.slotNames(),
						literal.slotValues());
				copies.put(literal, out);
				for (int i = 0; i < out.slotValues().size(); i++) {
					out.setSlotValue(i, copy(literal.slotValues().get(i), leading, copies));
				}
				yield out;
			}
			default -> node;
		};
	}

	// Each cell exists before its car is copied, so a circle finds the copy to close on.
	private LispVal copySpine(LispCons head, Set<LispVal> leading, Map<LispVal, LispVal> copies) {
		LispCons first = LispTrees.copyCell(head, copies);
		LispCons last = first;
		LispCons cell = head;
		while (true) {
			last.setCar(copy(cell.car(), leading, copies));
			if (!(cell.cdr() instanceof LispCons next) || !leading.contains(next) || this.shared.contains(next)
					|| copies.containsKey(next)) {
				last.setCdr(copy(cell.cdr(), leading, copies));
				return first;
			}
			LispCons copy = LispTrees.copyCell(next, copies);
			last.setCdr(copy);
			last = copy;
			cell = next;
		}
	}

	/**
	 * Hands on every literal of a form, in the order it prints: what a {@code quote}
	 * holds, and an instance, an array or a wrapped circle in code position. Code is
	 * walked as the printer walks it, a cell two places share again each time.
	 */
	private static void literals(LispVal form, Consumer<LispVal> literal) {
		Deque<LispVal> code = new ArrayDeque<>();
		code.push(form);
		while (!code.isEmpty()) {
			LispVal node = code.pop();
			if (node instanceof LispCons cell) {
				LispVal quoted = ReadBackLabels.quotedDatum(cell);
				if (quoted != null) {
					literal.accept(quoted);
				}
				else {
					code.push(cell.cdr());
					code.push(cell.car());
				}
			}
			else if (node instanceof LispCircularLiteral || ReadBackLabels.isAggregate(node)) {
				literal.accept(node);
			}
		}
	}

	private static void closeDownward(LispVal from, Set<LispVal> shared) {
		Deque<LispVal> pending = new ArrayDeque<>();
		pending.push(from);
		while (!pending.isEmpty()) {
			LispVal node = LispCircularLiteral.unwrapped(pending.pop());
			if (ReadBackLabels.isAggregate(node) && shared.add(node)) {
				ReadBackLabels.pushChildren(node, pending);
			}
		}
	}

	private static LispVal find(Map<LispVal, LispVal> parents, LispVal node) {
		LispVal root = node;
		while (true) {
			LispVal parent = parents.get(root);
			if (parent == null) {
				return root;
			}
			root = parent;
		}
	}

	private static LispVal list(LispVal... elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			result = new LispCons(elements[i], result);
		}
		return result;
	}

	private static Set<LispVal> identitySet() {
		return Collections.newSetFromMap(new IdentityHashMap<>());
	}

}
