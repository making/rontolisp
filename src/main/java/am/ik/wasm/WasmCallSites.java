package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.IntStream;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * What every call of a function does, done once by the function. Of one nothing but calls
 * name:
 * <ul>
 * <li>a parameter the body never reads, one every call passes the same constant for and
 * one every call passes the value of another for are not passed: the body pushes the
 * constant and reads the other;</li>
 * <li>the instructions in front of every call, the same ones, are what the body begins
 * with, their operands its parameters;</li>
 * <li>the instructions behind every call are what it ends with, the operands they take
 * from under the call's its first parameters, what they leave its result;</li>
 * <li>the parameters come in the order that keeps the most of its calls' arguments out of
 * locals ({@link WasmParameterOrder});</li>
 * <li>where it never returns, nothing stands behind its calls
 * ({@link WasmDeadEnds}).</li>
 * </ul>
 * Each runs as often as it did and in the order it did. A run that calls moves only where
 * the callee cannot come to call the caller again: the function's frame stands between
 * the two then, and a program recurses as deep as it did.
 * <p>
 * A change is made where the module is smaller by it, counted in the finished bytes of
 * the function's other body, for the order in those of its callers too, and the pass goes
 * on until it finds none. It renumbers no function. A pass over a module nothing else is
 * to change: which function's signature is whose follows from its calls alone.
 */
public final class WasmCallSites {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	/** The most instructions a function takes over from one side of its calls at once. */
	private static final int MAX_RUN = 16;

	/** Node 24 and wasmtime refuse a function type of more. */
	private static final int MAX_PARAMS = 1000;

	/** The fewest bytes a change saves. */
	private static final int MIN_SAVING = 2;

	/** What becomes of a parameter that is not another's value. */
	private static final int KEPT = -1;

	private static final int UNREAD = -2;

	private static final int CONSTANT = -3;

	/**
	 * A value on the operand stack.
	 *
	 * @param value what it is: the same object for the same value, a constant the bytes
	 * that push it
	 * @param first the first of the instructions that do nothing but push it, -1 where
	 * others made it
	 * @param last the instruction that left it there, -1 where that is not known
	 * @param bytes what the instructions from the first to the last take
	 * @param local the local it is loaded from, -1 for any other
	 * @param steady whether what pushes it reads no global an instruction may write
	 */
	private record Slot(Object value, int first, int last, int bytes, int local, boolean steady) {

		/** One other instructions than a push made. */
		static Slot made(Object value, int last) {
			return new Slot(value, -1, last, 0, -1, false);
		}

		/** One nothing is known of: no other value is known to be the same. */
		static Slot unknown() {
			return made(new Object(), -1);
		}

	}

	/**
	 * A call. Instructions are numbered in the order the body has them, a frame in front
	 * of its own.
	 *
	 * @param caller the function it stands in
	 * @param callee the function it calls
	 * @param at its number
	 * @param tail whether it is a tail call
	 * @param guarded whether it stands in a {@code try_table}
	 * @param arguments what it passes
	 * @param front the instructions in front of it that may move, then those in front of
	 * its last argument, of the last two and so on, as long as those are pushes alone
	 * @param behind the instructions behind it that may move
	 */
	private record Site(int caller, int callee, int at, boolean tail, boolean guarded, Slot[] arguments, Run[] front,
			Run behind) {
	}

	/**
	 * Instructions next to each other that mean the same in another function.
	 *
	 * @param at the number of the first behind them, or of the first of them where they
	 * are read from there on
	 * @param edges where each starts in the entry, and the last ends; the nearest to the
	 * call first
	 */
	private record Run(int at, int[] edges) {

		int length() {
			return this.edges.length - 1;
		}

		/** The bytes of the instruction {@code k}, the nearest to the call being 0. */
		boolean same(int k, byte[] entry, Run other, byte[] otherEntry) {
			return Arrays.equals(entry, Math.min(this.edges[k], this.edges[k + 1]),
					Math.max(this.edges[k], this.edges[k + 1]), otherEntry,
					Math.min(other.edges[k], other.edges[k + 1]), Math.max(other.edges[k], other.edges[k + 1]));
		}

		/** The bytes of the nearest {@code count}. */
		byte[] bytes(byte[] entry, int count) {
			return Arrays.copyOfRange(entry, Math.min(this.edges[0], this.edges[count]),
					Math.max(this.edges[0], this.edges[count]));
		}

	}

	/** What is read off one body. */
	private static final class Body {

		final List<Site> sites = new ArrayList<>();

		/** The loads of each parameter. */
		final int[] reads;

		/** What each parameter holds where the function starts. */
		final Object[] parameters;

		/** The parameters it stores into. */
		final BitSet stored = new BitSet();

		/** The functions it calls, and the ones it tail-calls. */
		int[] calls = {};

		int[] tails = {};

		/** Whether it calls through a reference or a table, and tail-calls so. */
		boolean indirect;

		boolean indirectTail;

		/** The functions it calls where no path goes. */
		final BitSet unreached = new BitSet();

		/** What it passes the functions it calls, null where that is not read yet. */
		@Nullable Map<Integer, List<WasmParameterOrder.Passing>> passings;

		Body(int parameters) {
			this.reads = new int[parameters];
			this.parameters = new Object[parameters];
		}

	}

	/** What the changes of a round take out of one body, by the instructions' numbers. */
	private static final class Edit {

		final BitSet gone = new BitSet();

		/** The instructions the value of which is dropped right behind them. */
		final BitSet dropped = new BitSet();

		/** Those and the calls of the functions changed. */
		final BitSet claimed = new BitSet();

		/** The function whose change alone it is, -1 where several are. */
		int function;

		Edit(int function) {
			this.function = function;
		}

		boolean frees(Site site, Moved moved) {
			return !this.claimed.get(site.at()) && Arrays.stream(moved.gone()).noneMatch(this.claimed::get)
					&& Arrays.stream(moved.dropped()).noneMatch(this.claimed::get);
		}

		void take(Site site, Moved moved) {
			this.claimed.set(site.at());
			Arrays.stream(moved.gone()).forEach(at -> {
				this.gone.set(at);
				this.claimed.set(at);
			});
			Arrays.stream(moved.dropped()).forEach(at -> {
				this.dropped.set(at);
				this.claimed.set(at);
			});
		}

	}

	/**
	 * What one call loses.
	 *
	 * @param gone the instructions that go
	 * @param dropped the ones whose value is dropped behind them
	 */
	private record Moved(int[] gone, int[] dropped) {

		private static final int[] NONE = {};

		/** Instructions next to each other. */
		static Moved run(int first, int count) {
			return new Moved(IntStream.range(first, first + count).toArray(), NONE);
		}

	}

	/** Makes a function's other body of the one it has. */
	@FunctionalInterface
	private interface Form {

		/**
		 * @param tree the body, its calls as they are to be
		 * @return the entry, null where the body has no such form
		 */
		byte @Nullable [] of(WasmBodyTree tree);

	}

	/** Another signature for a function, and what goes with it. */
	private static final class Change {

		final int function;

		final int type;

		final List<Site> sites;

		final Function<Site, Moved> moved;

		/** The bytes its calls lose. */
		final int bytes;

		final List<Form> forms;

		/** The form of the fewest bytes, and those. */
		@Nullable Form form;

		byte[] entry = {};

		/** What it saves, but for a type the module does not have. */
		int saved = Integer.MIN_VALUE;

		Change(int function, int type, List<Site> sites, Function<Site, Moved> moved, int bytes, Form... forms) {
			this.function = function;
			this.type = type;
			this.sites = sites;
			this.moved = moved;
			this.bytes = bytes;
			this.forms = List.of(forms);
		}

	}

	/** Where the locals of a body go when its function takes other parameters. */
	private static final class Renaming {

		/** The index each has, a parameter no more taken none. */
		private final int[] to;

		/** What stands for the loads of a parameter no more taken. */
		private final Map<Integer, List<Node>> pushes = new HashMap<>();

		/** The types of the locals behind the parameters. */
		final List<ValType> declared;

		/**
		 * @param tree the body
		 * @param now the index each parameter gets, -1 for one it takes no more
		 * @param parameters how many it takes
		 * @param made the ones that are locals from now on
		 */
		Renaming(WasmBodyTree tree, int[] now, int parameters, int[] made) {
			this.to = Arrays.copyOf(now, tree.locals.size());
			List<Integer> order = new ArrayList<>(IntStream.range(now.length, this.to.length).boxed().toList());
			for (int p : made) {
				// beside one of its type, which is one run of the declaration
				int at = order.size();
				while (at > 0 && !tree.locals.get(order.get(at - 1)).equals(tree.locals.get(p))) {
					at--;
				}
				order.add(at == 0 ? order.size() : at, p);
			}
			for (int k = 0; k < order.size(); k++) {
				this.to[order.get(k)] = parameters + k;
			}
			this.declared = order.stream().map(tree.locals::get).toList();
		}

		/** Has the loads of a parameter load another local, or push something else. */
		void instead(int parameter, List<Node> push) {
			this.pushes.put(parameter, push);
		}

		Node local(int op, int local) {
			return Node.of(op, this.to[local]);
		}

		void rename(List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					node.frame.arms().forEach(this::rename);
				}
				if (!node.is(Instruction.GET_LOCAL) && !node.is(Instruction.SET_LOCAL)
						&& !node.is(Instruction.TEE_LOCAL)) {
					continue;
				}
				@Nullable List<Node> push = this.pushes.get((int) node.in.a);
				if (push != null) {
					nodes.remove(i);
					nodes.addAll(i, push);
					i += push.size() - 1;
				}
				else if (this.to[(int) node.in.a] != node.in.a) {
					nodes.set(i, local(node.in.op, (int) node.in.a));
				}
			}
		}

	}

	/**
	 * What a run of instructions does to the operand stack.
	 *
	 * @param takes what it takes from under it, the topmost last
	 * @param leaves what it leaves there
	 */
	private record Effect(List<ValType> takes, List<ValType> leaves) {
	}

	private final List<Section> sections;

	private final TypeSection types;

	/** The types the module came with. */
	private final int declaredTypes;

	private final Map<FuncType, Integer> typeIndex = new HashMap<>();

	private final List<GlobalType> globals;

	private final int imported;

	private final int[] functionTypes;

	private final byte[][] entries;

	/** What is read off each body; null for one the code model does not read. */
	private final @Nullable Body[] bodies;

	/** The functions something but a call that runs names. */
	private final BitSet fixed = new BitSet();

	/** The functions a call through a reference or a table may reach. */
	private final BitSet valued = new BitSet();

	/** The functions whose body or a call of which a round has not looked at yet. */
	private final BitSet stale = new BitSet();

	/** The bodies another since the order of the parameters was last looked at. */
	private final BitSet fresh = new BitSet();

	/** The last order of each function that did not make the bodies smaller. */
	private final Map<Integer, Order> refused = new HashMap<>();

	private final WasmFrameEnds.Context context;

	private final WasmStackTypes operands;

	private final int threads;

	/** Whether a type of the module knows less of a reference than {@code eqref}. */
	private final boolean anyref;

	private WasmCallSites(List<Section> sections, List<ElementSegment> elements, TypeSection types,
			List<byte[]> entries, int threads) {
		this.sections = sections;
		// The types this pass adds go behind the module's.
		this.types = new TypeSection(new ArrayList<>(types.types()), types.groupOf(), types.groupStart(),
				types.groupSize());
		this.declaredTypes = types.count();
		for (int t = this.declaredTypes - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType type) {
				this.typeIndex.put(type, t);
			}
		}
		this.globals = WasmCodeModel.globalTypes(sections);
		this.functionTypes = WasmSections.functionTypes(sections);
		this.entries = entries.toArray(new byte[0][]);
		this.imported = this.functionTypes.length - this.entries.length;
		this.bodies = new Body[this.entries.length];
		this.threads = threads;
		this.context = new WasmFrameEnds.Context(this.types, this.functionTypes, this.imported, this.globals);
		this.operands = new WasmStackTypes(this.types, this.functionTypes, this.globals);
		this.anyref = anyref();
		for (ElementSegment segment : elements) {
			Arrays.stream(segment.funcs()).forEach(this.valued::set);
		}
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		if (globalSec != null) {
			name(WasmSections.scanGlobalSection(globalSec.payload()), null);
		}
		for (byte[] entry : this.entries) {
			name(WasmSections.scanFinishedBody(entry), entry);
		}
		this.fixed.or(this.valued);
		this.fixed.set(0, this.imported);
		Arrays.stream(WasmSections.exportedFunctions(WasmSections.find(sections, SEC_EXPORT))).forEach(this.fixed::set);
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		if (startSec != null) {
			this.fixed.set(WasmSections.readU(startSec.payload(), new int[] { 0 }));
		}
	}

	/**
	 * Moves what every call of a function does into the function.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with the functions' other signatures; the input itself where
	 * none saves any, or the module holds a table or an element segment of a form the
	 * passes do not write
	 */
	public static byte[] absorb(byte[] module) {
		return absorb(module, WasmParallel.threads());
	}

	/**
	 * Does as {@link #absorb(byte[])}, spreading the per-function work over
	 * {@code threads} threads: the answer is the same whatever the count.
	 * @param module the module
	 * @param threads the threads the per-function work may use
	 * @return the module
	 */
	static byte[] absorb(byte[] module, int threads) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section tableSec = WasmSections.find(sections, SEC_TABLE);
		@Nullable Section elementSec = WasmSections.find(sections, SEC_ELEMENT);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable List<ElementSegment> elements = elementSec == null ? List.of()
				: WasmSections.parseElements(elementSec.payload());
		if (elements == null || tableSec != null && !WasmSections.isFunctionTable(tableSec.payload()) || typeSec == null
				|| functionSec == null || codeSec == null) {
			return module;
		}
		WasmCallSites calls = new WasmCallSites(sections, elements, WasmCodeModel.parseTypeSection(typeSec.payload()),
				WasmSections.parseCodeEntries(codeSec.payload()), threads);
		return calls.absorb() ? calls.written() : module;
	}

	private boolean absorb() {
		boolean changed = deadEnds();
		this.fresh.set(0, this.entries.length);
		read(this.fresh);
		for (int d = 0; d < this.bodies.length; d++) {
			Body body = this.bodies[d];
			if (body == null) {
				name(WasmSections.scanFinishedBody(this.entries[d]), null);
				this.fixed.or(this.valued);
			}
			else {
				this.fixed.or(body.unreached);
			}
		}
		boolean all = true;
		while (true) {
			BitSet touched = new BitSet();
			while (round(touched)) {
				// as long as one leaves another
			}
			boolean more = !touched.isEmpty();
			if (more) {
				// The bodies in fewer bytes again: that brings what stood around a store
				// nothing reads any more beside the calls.
				WasmParallel.forEach(this.entries.length, this.threads, d -> {
					if (touched.get(d)) {
						this.entries[d] = shortened(this.entries[d], this.context.function(this.imported + d),
								this.context);
					}
				});
				read(touched);
				this.fresh.or(touched);
			}
			else {
				more = order();
			}
			changed |= more;
			if (!more && all) {
				return changed;
			}
			// Behind the last change every function once more: a type there now, and
			// functions that no longer call each other, are for all of them.
			all = !more;
			if (all) {
				this.stale.set(this.imported, this.functionTypes.length);
			}
		}
	}

	// Takes out what stands behind the calls that do not come back. Answers whether
	// anything did.
	private boolean deadEnds() {
		byte[][] left = WasmDeadEnds.cut(this.entries, this.context, WasmDeadEnds.Cut.BARE, this.threads);
		if (Arrays.equals(left, this.entries)) {
			return false;
		}
		WasmParallel.forEach(left.length, this.threads, d -> {
			if (left[d] != this.entries[d]) {
				this.entries[d] = shortened(left[d], this.context.function(this.imported + d), this.context);
			}
		});
		return true;
	}

	// Notes the functions named, in a body only those a `ref.func` names where the entry
	// is given.
	private void name(List<Ref> refs, byte @Nullable [] entry) {
		for (Ref r : refs) {
			if (r.kind() == RefKind.FUNC && (entry == null || (entry[r.start() - 1] & 0xff) == Instruction.REF_FUNC)) {
				this.valued.set(r.index());
			}
		}
	}

	private boolean anyref() {
		for (WasmCodeModel.TypeDef def : this.types.types()) {
			List<ValType> named = switch (def) {
				case FuncType type -> {
					List<ValType> all = new ArrayList<>(type.params());
					all.addAll(type.results());
					yield all;
				}
				case WasmCodeModel.StructType type ->
					type.fields().stream().map(WasmCodeModel.FieldType::storage).toList();
				case WasmCodeModel.ArrayType type -> List.of(type.elem().storage());
			};
			if (named.stream().anyMatch(WasmCallSites::isAnyref)) {
				return true;
			}
		}
		return this.globals.stream().anyMatch(g -> isAnyref(g.type()));
	}

	private static boolean isAnyref(ValType type) {
		return type.isRef() && type.heap() == WasmCodeModel.HEAP_ANY;
	}

	private static byte[] shortened(byte[] entry, FuncType type, WasmFrameEnds.Context context) {
		return WasmFrameEnds.shorten(WasmLocalSink.sinkBody(entry, context.types(), type.params().size(), true), type,
				context);
	}

	private void read(BitSet which) {
		int[] bodies = which.stream().toArray();
		stale(bodies);
		WasmParallel.forEach(bodies.length, this.threads, b -> this.bodies[bodies[b]] = read(bodies[b]));
		stale(bodies);
	}

	private void stale(int[] bodies) {
		for (int d : bodies) {
			this.stale.set(this.imported + d);
			Body body = this.bodies[d];
			if (body != null) {
				Arrays.stream(body.calls).forEach(this.stale::set);
			}
		}
	}

	private @Nullable Body read(int d) {
		// What a body that is not read names stays as it is.
		return WasmBodyRefusal.attempt(null, () -> {
			WasmBodyTree tree = WasmBodyTree.of(this.entries[d], this.context.function(this.imported + d), this.types,
					this.functionTypes);
			return tree != null && tree.measure() ? new Reader(tree, this.entries[d], this.imported + d).read() : null;
		});
	}

	// A body that has been read, as a tree of its own.
	private WasmBodyTree tree(int d) {
		return Objects.requireNonNull(WasmBodyTree.of(this.entries[d], this.context.function(this.imported + d),
				this.types, this.functionTypes));
	}

	// Instructions that name no block, as nodes of their own.
	private List<Node> nodes(byte[] instructions) {
		ByteArrayOutputStream entry = new UnsynchronizedByteArrayOutputStream(instructions.length + 2);
		entry.write(0); // no locals
		WasmSections.writeRaw(entry, instructions);
		entry.write(Instruction.END);
		return Objects.requireNonNull(WasmBodyTree.of(entry.toByteArray(), new FuncType(List.of(), List.of()),
				this.types, this.functionTypes)).root.body;
	}

	// --- What the calls pass and stand between --------------------------------------

	/** Reads one body: a value number for every local and every value on the stack. */
	private final class Reader {

		private final WasmBodyTree tree;

		private final byte[] entry;

		private final int function;

		private final Body body;

		private final List<Integer> calls = new ArrayList<>();

		private final List<Integer> tails = new ArrayList<>();

		/** What each local holds. */
		private Object[] locals;

		/** The locals stored into, of the frame the walk is in and those around it. */
		private final List<BitSet> stores = new ArrayList<>(List.of(new BitSet()));

		private int next;

		/** The values the frame the walk is in pushed, and the height under them. */
		private List<Slot> stack = new ArrayList<>();

		private int floor;

		Reader(WasmBodyTree tree, byte[] entry, int function) {
			this.tree = tree;
			this.entry = entry;
			this.function = function;
			this.body = new Body(WasmCallSites.this.context.function(function).params().size());
			this.locals = new Object[tree.locals.size()];
			for (int i = 0; i < this.locals.length; i++) {
				this.locals[i] = new Object();
			}
			System.arraycopy(this.locals, 0, this.body.parameters, 0, this.body.parameters.length);
		}

		Body read() {
			walk(this.tree.root.body, false);
			this.body.calls = this.calls.stream().mapToInt(Integer::intValue).distinct().toArray();
			this.body.tails = this.tails.stream().mapToInt(Integer::intValue).distinct().toArray();
			return this.body;
		}

		private void walk(List<Node> nodes, boolean guarded) {
			List<Slot> outerStack = this.stack;
			int outerFloor = this.floor;
			this.stack = new ArrayList<>();
			this.floor = nodes.isEmpty() ? 0 : Math.max(0, nodes.get(0).before);
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				int at = this.next++;
				if (node.frame != null) {
					walk(node.frame, guarded || node.frame.op == Instruction.TRY_TABLE);
				}
				boolean reached = node.before != WasmBodyTree.UNREACHABLE;
				if (node.is(Instruction.CALL) || node.is(Instruction.RETURN_CALL)) {
					call(nodes, i, at, guarded, reached);
				}
				if (node.is(Instruction.GET_LOCAL) && node.in.a < this.body.reads.length) {
					this.body.reads[(int) node.in.a]++;
				}
				if (!reached) {
					if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
						store((int) node.in.a, new Object());
					}
					continue;
				}
				step(node, at);
			}
			this.stack = outerStack;
			this.floor = outerFloor;
		}

		private void step(Node node, int at) {
			int height;
			int pushes;
			if (node.frame != null) {
				height = node.least;
				pushes = node.frame.results.size();
			}
			else {
				int[] effect = Objects.requireNonNull(
						WasmStackHeights.effect(node.in, WasmCallSites.this.types, WasmCallSites.this.functionTypes));
				height = node.before - effect[0];
				pushes = effect[1];
				if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
					store((int) node.in.a, slot(height).value());
				}
				this.body.indirect |= node.is(Instruction.CALL_REF) || node.is(Instruction.CALL_INDIRECT)
						|| node.is(Instruction.RETURN_CALL_REF) || node.is(Instruction.RETURN_CALL_INDIRECT);
				this.body.indirectTail |= node.is(Instruction.RETURN_CALL_REF)
						|| node.is(Instruction.RETURN_CALL_INDIRECT);
			}
			@Nullable Slot pushed = pushes == 1 ? pushed(node, at, height) : null;
			if (height < this.floor) {
				this.floor = height;
				this.stack.clear();
			}
			this.stack.subList(height - this.floor, this.stack.size()).clear();
			for (int k = 0; k < pushes; k++) {
				this.stack.add(pushed == null ? Slot.unknown() : pushed);
			}
		}

		private Slot slot(int height) {
			int i = height - this.floor;
			return i < 0 || i >= this.stack.size() ? Slot.unknown() : this.stack.get(i);
		}

		// The one value a node leaves at the height.
		private Slot pushed(Node node, int at, int height) {
			if (node.frame != null) {
				return Slot.made(new Object(), at);
			}
			int size = node.in.end - node.in.start;
			if (node.is(Instruction.GET_LOCAL)) {
				return new Slot(this.locals[(int) node.in.a], at, at, size, (int) node.in.a, true);
			}
			if (node.is(Instruction.TEE_LOCAL)) {
				return Slot.made(slot(height).value(), at);
			}
			if (!node.computes()) {
				return Slot.made(new Object(), at);
			}
			if (node.is(Instruction.GET_GLOBAL) && !node.constant(WasmCallSites.this.globals)) {
				return new Slot(new Object(), at, at, size, -1, false);
			}
			int first = at;
			boolean constant = node.in.op != Instruction.GC_PREFIX || node.in.sub >= 0x14;
			boolean steady = true;
			byte[] push = Arrays.copyOfRange(this.entry, node.in.start, node.in.end);
			for (int h = node.before - 1; h >= height; h--) {
				Slot operand = slot(h);
				if (operand.first() < 0 || operand.last() != first - 1) {
					return Slot.made(new Object(), at);
				}
				first = operand.first();
				size += operand.bytes();
				steady &= operand.steady();
				if (operand.value() instanceof ByteBuffer bytes && constant) {
					// it may be loaded from a local here
					push = ByteBuffer.allocate(bytes.capacity() + push.length).put(bytes.array()).put(push).array();
				}
				else {
					constant = false;
				}
			}
			return new Slot(constant ? ByteBuffer.wrap(push) : new Object(), first, at, size, -1, steady);
		}

		private void store(int local, Object value) {
			this.locals[local] = value;
			this.stores.get(this.stores.size() - 1).set(local);
			if (local < this.body.reads.length) {
				this.body.stored.set(local);
			}
		}

		// Where paths meet, a local one of them stores into holds a value of its own.
		private void renew(BitSet stored) {
			stored.stream().forEach(local -> this.locals[local] = new Object());
		}

		private void walk(Frame frame, boolean guarded) {
			if (frame.op == Instruction.LOOP) {
				BitSet inside = new BitSet();
				stored(frame.body, inside);
				renew(inside);
			}
			BitSet stored = new BitSet();
			this.stores.add(stored);
			Object[] before = frame.other == null ? this.locals : this.locals.clone();
			walk(frame.body, guarded);
			if (frame.other != null) {
				this.locals = before;
				walk(frame.other, guarded);
			}
			this.stores.remove(this.stores.size() - 1);
			this.stores.get(this.stores.size() - 1).or(stored);
			renew(stored);
		}

		private static void stored(List<Node> nodes, BitSet into) {
			for (Node node : nodes) {
				if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
					into.set((int) node.in.a);
				}
				if (node.frame != null) {
					node.frame.arms().forEach(arm -> stored(arm, into));
				}
			}
		}

		private void call(List<Node> nodes, int i, int at, boolean guarded, boolean reached) {
			Node node = nodes.get(i);
			int callee = (int) node.in.a;
			boolean tail = node.is(Instruction.RETURN_CALL);
			(tail ? this.tails : this.calls).add(callee);
			if (tail) {
				this.calls.add(callee);
			}
			if (WasmCallSites.this.fixed.get(callee)) {
				return;
			}
			if (!reached) {
				this.body.unreached.set(callee);
				return;
			}
			Slot[] arguments = new Slot[WasmCallSites.this.context.function(callee).params().size()];
			for (int p = 0; p < arguments.length; p++) {
				arguments[p] = slot(node.before - arguments.length + p);
			}
			List<Run> front = new ArrayList<>();
			for (int k = i, p = arguments.length; k >= 0; k -= arguments[p].last() - arguments[p].first() + 1) {
				front.add(front(nodes, k, at - i + k));
				// The run is to stand behind the arguments that follow it.
				if (--p < 0 || arguments[p].first() < 0 || arguments[p].last() != at - i + k - 1
						|| !arguments[p].steady()) {
					break;
				}
			}
			int[] behind = new int[MAX_RUN + 1];
			behind[0] = node.in.end;
			int count = 0;
			while (count < MAX_RUN && i + count + 1 < nodes.size() && moves(nodes.get(i + count + 1))) {
				behind[++count] = nodes.get(i + count).in.end;
			}
			this.body.sites.add(new Site(this.function, callee, at, tail, guarded, arguments, front.toArray(new Run[0]),
					new Run(at + 1, Arrays.copyOf(behind, count + 1))));
		}

		// The instructions in front of the node k, the number of which is at.
		private static Run front(List<Node> nodes, int k, int at) {
			int[] edges = new int[MAX_RUN + 1];
			edges[0] = nodes.get(k).in.start;
			int count = 0;
			while (count < MAX_RUN && k - count > 0 && moves(nodes.get(k - count - 1))) {
				edges[++count] = nodes.get(k - count).in.start;
			}
			return new Run(at, Arrays.copyOf(edges, count + 1));
		}

		// Whether an instruction means the same in another function.
		private static boolean moves(Node node) {
			return node.frame == null && node.targets.length == 0 && !node.in.transfers()
					&& !node.is(Instruction.GET_LOCAL) && !node.is(Instruction.SET_LOCAL)
					&& !node.is(Instruction.TEE_LOCAL) && node.in.isPlain();
		}

	}

	// --- A round ---------------------------------------------------------------------

	// Changes every function it pays for, but one whose calls another change takes an
	// instruction of, among those none has looked at since their bodies are what they
	// are. Answers whether any was.
	private boolean round(BitSet touched) {
		BitSet looked = (BitSet) this.stale.clone();
		looked.andNot(this.fixed);
		this.stale.clear();
		if (looked.isEmpty()) {
			return false;
		}
		List<List<Site>> calls = calls(looked);
		int[] component = components();
		List<Change> changes = new ArrayList<>();
		for (int f = looked.nextSetBit(0); f >= 0; f = looked.nextSetBit(f + 1)) {
			List<Site> sites = calls.get(f);
			Body body = this.bodies[f - this.imported];
			if (sites.isEmpty() || body == null) {
				continue;
			}
			add(changes, passed(f, sites, body));
			if (sites.size() > 1) {
				for (int gap = 0; gap <= this.context.function(f).params().size(); gap++) {
					add(changes, front(f, sites, component, gap));
				}
				add(changes, behind(f, sites, body, component));
			}
		}
		WasmParallel.forEach(changes.size(), this.threads, c -> weigh(changes.get(c)));
		changes.sort((a, b) -> a.saved != b.saved ? Integer.compare(b.saved, a.saved)
				: Integer.compare(a.function, b.function));
		Edit[] edits = new Edit[this.entries.length];
		Change[] changed = new Change[this.entries.length];
		BitSet used = usedTypes();
		boolean any = false;
		for (Change change : changes) {
			if (change.saved < MIN_SAVING + typeBytes(change.type, used)
					|| changed[change.function - this.imported] != null || change.sites.stream().anyMatch(site -> {
						Edit edit = edits[site.caller() - this.imported];
						return edit != null && !edit.frees(site, change.moved.apply(site));
					})) {
				continue;
			}
			for (Site site : change.sites) {
				int caller = site.caller() - this.imported;
				if (edits[caller] == null) {
					edits[caller] = new Edit(change.function);
				}
				edits[caller].take(site, change.moved.apply(site));
				if (edits[caller].function != change.function) {
					edits[caller].function = -1;
				}
			}
			used.set(change.type);
			changed[change.function - this.imported] = change;
			any = true;
		}
		if (!any) {
			return false;
		}
		WasmParallel.forEach(this.entries.length, this.threads, d -> {
			Change change = changed[d];
			Edit edit = edits[d];
			if (change != null && (edit == null || edit.function == change.function)) {
				this.entries[d] = change.entry;
			}
			else if (change != null || edit != null) {
				WasmBodyTree tree = tree(d);
				if (edit != null) {
					edit(tree.root.body, edit, new int[1]);
				}
				this.entries[d] = change == null ? tree.write()
						: Objects.requireNonNull(Objects.requireNonNull(change.form).of(tree));
			}
		});
		BitSet now = new BitSet();
		for (int d = 0; d < changed.length; d++) {
			if (changed[d] != null) {
				this.functionTypes[this.imported + d] = changed[d].type;
			}
			now.set(d, changed[d] != null || edits[d] != null);
		}
		read(now);
		touched.or(now);
		return true;
	}

	// The calls of the functions, by the function; of the others none.
	private List<List<Site>> calls(BitSet functions) {
		List<List<Site>> calls = new ArrayList<>(this.functionTypes.length);
		for (int f = 0; f < this.functionTypes.length; f++) {
			calls.add(functions.get(f) ? new ArrayList<>() : List.of());
		}
		for (Body body : this.bodies) {
			if (body != null) {
				for (Site site : body.sites) {
					if (functions.get(site.callee())) {
						calls.get(site.callee()).add(site);
					}
				}
			}
		}
		return calls;
	}

	private static void add(List<Change> changes, @Nullable Change change) {
		if (change != null) {
			changes.add(change);
		}
	}

	// The functions that can come to call each other share a number; the last one stands
	// for whatever a reference may name.
	private int[] components() {
		int total = this.functionTypes.length;
		int[][] callees = new int[total + 1][];
		Arrays.fill(callees, new int[0]);
		for (int d = 0; d < this.bodies.length; d++) {
			Body body = this.bodies[d];
			callees[this.imported + d] = body == null ? new int[] { total } : !body.indirect ? body.calls
					: IntStream.concat(Arrays.stream(body.calls), IntStream.of(total)).toArray();
		}
		callees[total] = this.valued.stream().toArray();
		return WasmOutliner.components(callees);
	}

	// Finds the form of the fewest bytes, and what it saves.
	private void weigh(Change change) {
		int d = change.function - this.imported;
		Edit own = new Edit(change.function);
		change.sites.stream()
			.filter(site -> site.caller() == change.function)
			.forEach(site -> own.take(site, change.moved.apply(site)));
		WasmFrameEnds.Context context = this.context;
		if (!own.claimed.isEmpty()) {
			// it calls itself by the signature it is to have
			int[] functionTypes = this.functionTypes.clone();
			functionTypes[change.function] = change.type;
			context = new WasmFrameEnds.Context(this.types, functionTypes, this.imported, this.globals);
		}
		for (Form form : change.forms) {
			WasmBodyTree tree = tree(d);
			edit(tree.root.body, own, new int[1]);
			byte @Nullable [] entry = form.of(tree);
			if (entry == null) {
				continue;
			}
			entry = shortened(entry, this.types.func(change.type), context);
			if (change.form == null || entry.length < change.entry.length) {
				change.form = form;
				change.entry = entry;
				change.saved = change.bytes + this.entries[d].length - entry.length;
			}
		}
	}

	private static void edit(List<Node> nodes, Edit edit, int[] next) {
		List<Node> now = new ArrayList<>(nodes.size());
		for (Node node : nodes) {
			int at = next[0]++;
			if (node.frame != null) {
				node.frame.arms().forEach(arm -> edit(arm, edit, next));
			}
			if (!edit.gone.get(at)) {
				now.add(node);
			}
			if (edit.dropped.get(at)) {
				now.add(Node.of(Instruction.DROP, -1));
			}
		}
		if (!now.equals(nodes)) {
			nodes.clear();
			nodes.addAll(now);
		}
	}

	// The types the module holds: the ones it came with and those of its functions.
	private BitSet usedTypes() {
		BitSet used = new BitSet();
		used.set(0, this.declaredTypes);
		Arrays.stream(this.functionTypes).forEach(used::set);
		return used;
	}

	private int typeBytes(int type, BitSet used) {
		return used.get(type) ? 0 : WasmCodeModel.encodeFuncType(this.types.func(type)).length;
	}

	private int typeIndex(List<ValType> params, List<ValType> results) {
		return this.typeIndex.computeIfAbsent(new FuncType(List.copyOf(params), List.copyOf(results)), type -> {
			this.types.types().add(type);
			return this.types.count() - 1;
		});
	}

	// --- What is not passed ----------------------------------------------------------

	// The parameters the body does not read, the ones that are the same constant in every
	// call and the ones that are another in every call.
	private @Nullable Change passed(int f, List<Site> sites, Body body) {
		FuncType type = this.context.function(f);
		int n = type.params().size();
		int[] becomes = new int[n];
		Arrays.fill(becomes, KEPT);
		List<byte[]> constants = new ArrayList<>(Collections.nCopies(n, new byte[0]));
		for (int p = 0; p < n; p++) {
			ValType of = type.params().get(p);
			boolean unread = body.reads[p] == passedOn(f, body, p);
			byte @Nullable [] constant = unread ? null : constant(sites, body, p);
			if (unread ? body.stored.get(p) && !of.nullable() && of.isRef() : constant == null) {
				continue;
			}
			if (pushes(sites, p) > 0) {
				becomes[p] = unread ? UNREAD : CONSTANT;
				constants.set(p, constant == null ? new byte[0] : constant);
			}
		}
		BitSet others = new BitSet();
		for (int p = n - 1; p >= 0; p--) {
			for (int q = 0; q < n && becomes[p] == KEPT && !others.get(p); q++) {
				if (q != p && becomes[q] == KEPT && fits(type.params().get(q), type.params().get(p))
						&& same(sites, body, q, p) && pushes(sites, p) > 0) {
					becomes[p] = q;
					others.set(q);
				}
			}
		}
		int bytes = IntStream.range(0, n).filter(p -> becomes[p] != KEPT).map(p -> pushes(sites, p)).sum();
		if (bytes == 0) {
			return null;
		}
		int[] kept = IntStream.range(0, n).filter(p -> becomes[p] == KEPT).toArray();
		return new Change(f, typeIndex(Arrays.stream(kept).mapToObj(type.params()::get).toList(), type.results()),
				sites, site -> notPassed(site, becomes), bytes, tree -> {
					// One the body stores into is a local, and so is a constant it reads
					// so often that loads are fewer bytes.
					int[] made = IntStream.range(0, n)
						.filter(p -> becomes[p] != KEPT && (body.stored.get(p)
								|| becomes[p] == CONSTANT
										&& body.reads[p] * (constants.get(p).length - 2) > 4 + constants.get(p).length
								|| becomes[p] >= 0 && body.stored.get(becomes[p])))
						.toArray();
					int[] now = new int[n];
					Arrays.fill(now, -1);
					IntStream.range(0, kept.length).forEach(k -> now[kept[k]] = k);
					Renaming renaming = new Renaming(tree, now, kept.length, made);
					List<Node> start = new ArrayList<>();
					for (int p = 0; p < n; p++) {
						int at = p;
						if (becomes[p] == KEPT || becomes[p] == UNREAD) {
							continue;
						}
						List<Node> push = becomes[p] == CONSTANT ? nodes(constants.get(p))
								: List.of(renaming.local(Instruction.GET_LOCAL, becomes[p]));
						if (Arrays.stream(made).anyMatch(m -> m == at)) {
							start.addAll(push);
							start.add(renaming.local(Instruction.SET_LOCAL, p));
						}
						else {
							renaming.instead(p, push);
						}
					}
					renaming.rename(tree.root.body);
					tree.root.body.addAll(0, start);
					return tree.write(renaming.declared);
				});
	}

	// The bytes the calls push a parameter with, less a `drop` where they compute it with
	// something else; 0 where one of them has it from who knows where.
	private static int pushes(List<Site> sites, int p) {
		int bytes = 0;
		for (Site site : sites) {
			Slot argument = site.arguments()[p];
			if (argument.last() < 0) {
				return 0;
			}
			bytes += argument.first() >= 0 ? argument.bytes() : -1;
		}
		return bytes;
	}

	private static Moved notPassed(Site site, int[] becomes) {
		IntStream.Builder gone = IntStream.builder();
		IntStream.Builder dropped = IntStream.builder();
		for (int p = 0; p < becomes.length; p++) {
			Slot argument = site.arguments()[p];
			if (becomes[p] == KEPT) {
				continue;
			}
			if (argument.first() < 0) {
				dropped.add(argument.last());
			}
			for (int at = argument.first(); at >= 0 && at <= argument.last(); at++) {
				gone.add(at);
			}
		}
		return new Moved(gone.build().toArray(), dropped.build().toArray());
	}

	// Whether a call passes a parameter of the function it stands in on to itself.
	private static boolean passesOn(Site site, Body body, int p) {
		return site.caller() == site.callee() && site.arguments()[p].value() == body.parameters[p];
	}

	// The loads of a parameter of a function that only pass it on.
	private static int passedOn(int f, Body body, int p) {
		return (int) body.sites.stream()
			.filter(site -> site.callee() == f && passesOn(site, body, p) && site.arguments()[p].local() == p)
			.count();
	}

	private static byte @Nullable [] constant(List<Site> sites, Body body, int p) {
		@Nullable ByteBuffer constant = null;
		for (Site site : sites) {
			if (passesOn(site, body, p)) {
				continue;
			}
			if (!(site.arguments()[p].value() instanceof ByteBuffer bytes)
					|| constant != null && !constant.equals(bytes)) {
				return null;
			}
			constant = bytes;
		}
		return constant == null ? null : constant.array();
	}

	// Whether a value of a type stands where one of the other is asked for, as far as the
	// two tell without the types' supertypes.
	private boolean fits(ValType type, ValType as) {
		if (type.equals(as)) {
			return true;
		}
		if (!type.isRef() || !as.isRef() || type.nullable() && !as.nullable()) {
			return false;
		}
		return type.heap() == as.heap() || internal(type.heap()) && (as.heap() == WasmCodeModel.HEAP_ANY
				|| as.heap() == WasmCodeModel.HEAP_EQ && type.heap() != WasmCodeModel.HEAP_ANY);
	}

	// Whether the references to a heap type are `anyref`s.
	private boolean internal(int heap) {
		return heap >= 0 ? !(this.types.types().get(heap) instanceof FuncType)
				: heap <= WasmCodeModel.HEAP_ANY && heap >= WasmCodeModel.HEAP_ARRAY || heap == WasmCodeModel.HEAP_NONE;
	}

	private static boolean same(List<Site> sites, Body body, int q, int p) {
		return sites.stream()
			.allMatch(site -> site.arguments()[q].value().equals(site.arguments()[p].value())
					|| passesOn(site, body, q) && passesOn(site, body, p));
	}

	// --- What stands around the calls ------------------------------------------------

	// The instructions in front of every call, or of its last arguments, which are pushes
	// alone: the longest run the function can begin with.
	private @Nullable Change front(int f, List<Site> sites, int[] component, int last) {
		if (sites.stream().anyMatch(site -> site.front().length <= last)) {
			return null;
		}
		int length = common(sites, site -> site.front()[last]);
		if (length == 0) {
			return null;
		}
		byte[] in = this.entries[sites.get(0).caller() - this.imported];
		Run one = sites.get(0).front()[last];
		List<Node> all = nodes(one.bytes(in, length));
		int from = length;
		while (from > 0 && mayRun(all.get(from - 1), f, sites, component)) {
			from--;
		}
		FuncType type = this.context.function(f);
		int n = type.params().size();
		for (; from < length; from++) {
			@Nullable Effect effect = effect(all.subList(from, length), List.of());
			if (effect == null || effect.leaves().size() > n - last
					|| n - effect.leaves().size() + effect.takes().size() > MAX_PARAMS) {
				continue;
			}
			int count = length - from;
			byte[] run = one.bytes(in, count);
			int first = n - last - effect.leaves().size();
			int taken = effect.takes().size();
			List<ValType> params = new ArrayList<>(type.params().subList(0, first));
			params.addAll(effect.takes());
			params.addAll(type.params().subList(n - last, n));
			return new Change(f, typeIndex(params, type.results()), sites,
					site -> Moved.run(site.front()[last].at() - count, count), run.length * sites.size(), tree -> {
						int[] now = IntStream.range(0, n)
							.map(p -> p < first ? p : p < n - last ? -1 : p - (n - last) + first + taken)
							.toArray();
						Renaming renaming = new Renaming(tree, now, params.size(),
								IntStream.range(first, n - last).toArray());
						List<Node> start = new ArrayList<>();
						for (int k = 0; k < taken; k++) {
							start.add(Node.of(Instruction.GET_LOCAL, first + k));
						}
						start.addAll(nodes(run));
						for (int p = n - last - 1; p >= first; p--) {
							start.add(renaming.local(Instruction.SET_LOCAL, p));
						}
						renaming.rename(tree.root.body);
						tree.root.body.addAll(0, start);
						return tree.write(renaming.declared);
					});
		}
		return null;
	}

	// How many instructions the runs begin with that are the same bytes in all.
	private int common(List<Site> sites, Function<Site, Run> runs) {
		Run one = runs.apply(sites.get(0));
		byte[] in = this.entries[sites.get(0).caller() - this.imported];
		int length = one.length();
		for (Site site : sites) {
			if (length == 0) {
				break;
			}
			Run run = runs.apply(site);
			byte[] entry = this.entries[site.caller() - this.imported];
			length = Math.min(length, run.length());
			int same = 0;
			while (same < length && one.same(same, in, run, entry)) {
				same++;
			}
			length = same;
		}
		return length;
	}

	// The instructions behind every call, the longest run the function can end with.
	private @Nullable Change behind(int f, List<Site> sites, Body body, int[] component) {
		FuncType type = this.context.function(f);
		if (type.results().size() > 1 || sites.stream().anyMatch(Site::tail) || body.indirectTail
				|| Arrays.stream(body.tails).anyMatch(g -> component[g] == component[f])) {
			return null;
		}
		int length = common(sites, Site::behind);
		if (length == 0) {
			return null;
		}
		byte[] in = this.entries[sites.get(0).caller() - this.imported];
		Run one = sites.get(0).behind();
		List<Node> all = nodes(one.bytes(in, length));
		int to = 0;
		while (to < length && mayRun(all.get(to), f, sites, component)) {
			to++;
		}
		// A call that may come back to a caller is the last thing the function does: its
		// own frame is gone by then, and a result that stands under the call with it.
		int tail = to < length && all.get(to).is(Instruction.CALL) && all.get(to).in.a != f ? to + 1 : -1;
		for (int count = Math.max(to, tail); count > 0; count--) {
			@Nullable Effect effect = effect(all.subList(0, count), type.results());
			if (effect == null || effect.leaves().size() > 1 || effect.leaves().contains(WasmStackTypes.UNKNOWN)
					|| count == tail && effect.leaves().size() != this.operands.gives(all.get(to).in).size()
					|| effect.takes().size() + type.params().size() > MAX_PARAMS) {
				continue;
			}
			Ending ending = new Ending(type, one.bytes(in, count), effect.takes().size(), count == tail);
			List<ValType> params = new ArrayList<>(effect.takes());
			params.addAll(type.params());
			int taken = count;
			return new Change(f, typeIndex(params, effect.leaves()), sites,
					site -> Moved.run(site.behind().at(), taken), ending.run().length * sites.size(), ending::copied,
					ending::joined);
		}
		return null;
	}

	/**
	 * A run at the end of a body.
	 *
	 * @param type the function's type without it
	 * @param run the instructions
	 * @param under what they take from under what the function leaves
	 * @param tail whether the last of them is to be a tail call
	 */
	private final class Ending {

		private final FuncType type;

		private final byte[] run;

		private final int under;

		private final boolean tail;

		Ending(FuncType type, byte[] run, int under, boolean tail) {
			this.type = type;
			this.run = run;
			this.under = under;
			this.tail = tail;
		}

		byte[] run() {
			return this.run;
		}

		private List<Node> end() {
			List<Node> end = nodes(this.run);
			if (this.tail) {
				int last = end.size() - 1;
				end.set(last, Node.of(Instruction.RETURN_CALL, (int) end.get(last).in.a));
			}
			return end;
		}

		/** The body with it in front of every return too. */
		byte @Nullable [] copied(WasmBodyTree tree) {
			Frame root = tree.root;
			returns(root.body, root);
			Leaves leaves = new Leaves(root);
			leaves.count(root.body, false);
			boolean ends = !root.body.isEmpty() && root.body.get(root.body.size() - 1).transfers();
			boolean calls = end().stream()
				.anyMatch(node -> node.is(Instruction.CALL) || node.is(Instruction.CALL_REF)
						|| node.is(Instruction.CALL_INDIRECT));
			if (ends && leaves.returns == 0 || leaves.others
					|| leaves.returns > 0 && (this.under > 0 || calls && leaves.guarded)) {
				return null;
			}
			inFront(root.body);
			if (!ends) {
				root.body.addAll(end());
			}
			return written(tree);
		}

		/** The body with it behind a block the returns leave. */
		byte @Nullable [] joined(WasmBodyTree tree) {
			Frame root = tree.root;
			returns(root.body, root);
			Leaves leaves = new Leaves(root);
			leaves.count(root.body, false);
			if (leaves.returns == 0 && !leaves.others) {
				return null;
			}
			Node block = Frame.open(Instruction.BLOCK, this.type.results(), root.body);
			leaves.redirect(Objects.requireNonNull(block.frame).body, block.frame);
			root.body = new ArrayList<>(List.of(block));
			root.body.addAll(end());
			return written(tree);
		}

		private byte[] written(WasmBodyTree tree) {
			int n = this.type.params().size();
			Renaming renaming = new Renaming(tree, IntStream.range(this.under, this.under + n).toArray(),
					this.under + n, new int[0]);
			renaming.rename(tree.root.body);
			for (int k = 0; k < this.under; k++) {
				tree.root.body.add(k, Node.of(Instruction.GET_LOCAL, k));
			}
			return tree.write(renaming.declared);
		}

		private void inFront(List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					node.frame.arms().forEach(this::inFront);
				}
				if (node.is(Instruction.RETURN)) {
					List<Node> copy = end();
					if (this.tail) {
						nodes.remove(i--);
					}
					nodes.addAll(this.tail ? i + 1 : i, copy);
					i += copy.size();
				}
			}
		}

	}

	// A tail call as a call and a return, which leaves behind what stands under the call.
	private static void returns(List<Node> nodes, Frame root) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			if (node.frame != null) {
				node.frame.arms().forEach(arm -> returns(arm, root));
			}
			if (node.is(Instruction.RETURN_CALL)) {
				nodes.set(i, Node.of(Instruction.CALL, (int) node.in.a));
				nodes.add(++i, Node.of(Instruction.RETURN, -1, root));
			}
		}
	}

	/** The ways out of a function but its body's end. */
	private static final class Leaves {

		private final Frame root;

		/** The returns. */
		int returns;

		/** Whether one stands in a {@code try_table}. */
		boolean guarded;

		/** Whether a branch that may not go, a table or a catch leaves the function. */
		boolean others;

		Leaves(Frame root) {
			this.root = root;
		}

		void count(List<Node> nodes, boolean inTry) {
			for (Node node : nodes) {
				Frame frame = node.frame;
				if (frame != null) {
					this.others |= Arrays.asList(frame.landings).contains(this.root);
					frame.arms().forEach(arm -> count(arm, inTry || frame.op == Instruction.TRY_TABLE));
				}
				else if (node.is(Instruction.RETURN)) {
					this.returns++;
					this.guarded |= inTry;
				}
				else {
					this.others |= Arrays.asList(node.targets).contains(this.root);
				}
			}
		}

		void redirect(List<Node> nodes, Frame block) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					Collections.replaceAll(Arrays.asList(node.frame.landings), this.root, block);
					node.frame.arms().forEach(arm -> redirect(arm, block));
				}
				else if (node.is(Instruction.RETURN)) {
					nodes.set(i, Node.of(Instruction.BR, -1, block));
				}
				else {
					Collections.replaceAll(Arrays.asList(node.targets), this.root, block);
				}
			}
		}

	}

	// Whether the function may run an instruction its callers run: a call the frame of
	// the function then stands under comes back to none of them, and a throw is caught
	// where it was, which it is not behind a tail call out of a `try_table`.
	private boolean mayRun(Node node, int f, List<Site> sites, int[] component) {
		int callee = node.is(Instruction.CALL) ? (int) node.in.a
				: node.is(Instruction.CALL_REF) || node.is(Instruction.CALL_INDIRECT) ? this.functionTypes.length : -1;
		return callee < 0 || callee != f && sites.stream()
			.noneMatch(site -> component[site.caller()] == component[callee] || site.tail() && site.guarded());
	}

	// What a run does to the stack holding `over`; null where an operand's type is not
	// known.
	private @Nullable Effect effect(List<Node> run, List<ValType> over) {
		List<ValType> stack = new ArrayList<>(over);
		List<ValType> under = new ArrayList<>();
		for (Node node : run) {
			List<ValType> takes = this.operands.takes(node.in);
			for (int k = takes.size() - 1; k >= 0; k--) {
				if (!stack.isEmpty()) {
					stack.remove(stack.size() - 1);
					continue;
				}
				ValType type = takes.get(k);
				if (type.equals(WasmStackTypes.UNKNOWN)) {
					@Nullable ValType tested = tested(node);
					if (tested == null) {
						return null;
					}
					type = tested;
				}
				under.add(0, type);
			}
			stack.addAll(this.operands.gives(node.in));
		}
		return new Effect(under, stack);
	}

	// What a test of a reference's type and a cast take.
	private @Nullable ValType tested(Node node) {
		if (!node.is(Instruction.GC_PREFIX) || node.in.sub < 0x14 || node.in.sub > 0x17) {
			return null;
		}
		return !internal((int) node.in.a) ? null
				: new ValType(0x63, this.anyref ? WasmCodeModel.HEAP_ANY : WasmCodeModel.HEAP_EQ, true);
	}

	// --- The order of the parameters ---------------------------------------------------

	/** Another order for the parameters of a function. */
	private static final class Order {

		final int function;

		final int[] order;

		/** What the one there is and this one cost the calls. */
		final int[] costs;

		/** The function's type then. */
		int type;

		/** The function's body and the ones that call it. */
		final int[] bodies;

		/** What becomes of each by this order alone; none once it is refused. */
		byte[][] entries = {};

		/** What it saves, but for a type the module does not have. */
		int saved;

		Order(int function, int[] order, int[] costs, int[] bodies) {
			this.function = function;
			this.order = order;
			this.costs = costs;
			this.bodies = bodies;
		}

		byte[] alone(int body) {
			return this.entries[IntStream.range(0, this.bodies.length)
				.filter(k -> this.bodies[k] == body)
				.findFirst()
				.orElseThrow()];
		}

		boolean asCostly(@Nullable Order other) {
			return other != null && Arrays.equals(this.order, other.order) && Arrays.equals(this.costs, other.costs)
					&& this.bodies.length == other.bodies.length;
		}

	}

	// Has functions take their parameters in the order that costs their calls the least,
	// where the bodies are smaller by it. Answers whether any does.
	private boolean order() {
		boolean any = false;
		while (!this.fresh.isEmpty()) {
			List<Order> orders = orders();
			this.fresh.clear();
			weigh(orders);
			orders.sort((a, b) -> a.saved != b.saved ? Integer.compare(b.saved, a.saved)
					: Integer.compare(a.function, b.function));
			BitSet used = usedTypes();
			int types = 0;
			List<Order> taken = new ArrayList<>();
			for (Order order : orders) {
				int type = typeBytes(order.type, used);
				if (order.saved < MIN_SAVING + type) {
					this.refused.put(order.function, order);
					order.entries = new byte[0][];
					continue;
				}
				used.set(order.type);
				types += type;
				taken.add(order);
			}
			if (!taken.isEmpty()) {
				take(taken, types);
				read(this.fresh);
				any = true;
			}
		}
		return any;
	}

	// Changes the bodies for all the orders at once, or for the first alone where they
	// save less than that together: the others are looked at again then.
	private void take(List<Order> orders, int typeBytes) {
		List<List<Order>> of = new ArrayList<>(Collections.nCopies(this.entries.length, List.of()));
		for (Order order : orders) {
			for (int d : order.bodies) {
				List<Order> one = of.get(d);
				if (one.isEmpty()) {
					of.set(d, one = new ArrayList<>());
				}
				one.add(order);
			}
		}
		byte[][] entries = this.entries.clone();
		WasmParallel.forEach(entries.length, this.threads, d -> {
			if (!of.get(d).isEmpty()) {
				entries[d] = of.get(d).size() == 1 ? of.get(d).get(0).alone(d) : ordered(d, of.get(d));
			}
		});
		int saved = IntStream.range(0, entries.length).map(d -> this.entries[d].length - entries[d].length).sum();
		if (orders.size() > 1 && saved - typeBytes < orders.get(0).saved) {
			orders.forEach(order -> Arrays.stream(order.bodies).forEach(this.fresh::set));
			take(orders.subList(0, 1), 0);
			return;
		}
		for (Order order : orders) {
			this.functionTypes[order.function] = order.type;
		}
		for (int d = 0; d < entries.length; d++) {
			if (!of.get(d).isEmpty()) {
				this.entries[d] = entries[d];
				this.fresh.set(d);
			}
		}
	}

	private byte[] ordered(int d, List<Order> orders) {
		int[] functionTypes = this.functionTypes.clone();
		WasmFrameEnds.Context then = new WasmFrameEnds.Context(this.types, functionTypes, this.imported, this.globals);
		int function = this.imported + d;
		byte[] entry = this.entries[d];
		for (Order order : orders) {
			WasmBodyTree tree = Objects
				.requireNonNull(WasmBodyTree.of(entry, then.function(function), this.types, functionTypes));
			tree.measure();
			entry = WasmParameterOrder.ordered(tree, function, order.function, order.order, then);
			functionTypes[order.function] = order.type;
		}
		return shortened(entry, then.function(function), then);
	}

	// The orders to try: of the functions whose body or a call of which is another since
	// the last time.
	private List<Order> orders() {
		WasmParallel.forEach(this.entries.length, this.threads, d -> {
			Body body = this.bodies[d];
			if (body != null && body.passings == null) {
				WasmBodyTree tree = tree(d);
				tree.measure();
				Map<Integer, List<WasmParameterOrder.Passing>> passings = new HashMap<>();
				WasmParameterOrder.read(tree, this.context, f -> !this.fixed.get(f),
						(passing, f) -> passings.computeIfAbsent(f, key -> new ArrayList<>()).add(passing));
				body.passings = passings;
			}
		});
		BitSet looked = new BitSet();
		this.fresh.stream().forEach(d -> {
			Body body = this.bodies[d];
			if (body != null) {
				looked.set(this.imported + d);
				body.sites.forEach(site -> looked.set(site.callee()));
			}
		});
		looked.andNot(this.fixed);
		List<List<Site>> calls = calls(looked);
		int[] functions = looked.stream()
			.filter(f -> this.bodies[f - this.imported] != null && !calls.get(f).isEmpty())
			.toArray();
		@Nullable Order[] orders = new Order[functions.length];
		WasmParallel.forEach(functions.length, this.threads, k -> {
			int f = functions[k];
			int[] callers = calls.get(f).stream().mapToInt(site -> site.caller() - this.imported).distinct().toArray();
			List<WasmParameterOrder.Passing> passings = Arrays.stream(callers)
				.mapToObj(d -> passings(d, f))
				.flatMap(List::stream)
				.toList();
			int @Nullable [] order = WasmParameterOrder.best(passings, this.context.function(f).params().size());
			if (order != null) {
				int[] costs = { WasmParameterOrder.cost(passings, IntStream.range(0, order.length).toArray()),
						WasmParameterOrder.cost(passings, order) };
				Order another = new Order(f, order, costs,
						IntStream.concat(IntStream.of(f - this.imported), Arrays.stream(callers)).distinct().toArray());
				orders[k] = another.asCostly(this.refused.get(f)) ? null : another;
			}
		});
		List<Order> found = new ArrayList<>();
		for (Order order : orders) {
			if (order != null) {
				FuncType type = this.context.function(order.function);
				order.type = typeIndex(Arrays.stream(order.order).mapToObj(type.params()::get).toList(),
						type.results());
				found.add(order);
			}
		}
		return found;
	}

	private List<WasmParameterOrder.Passing> passings(int d, int f) {
		Body body = this.bodies[d];
		return body == null || body.passings == null ? List.of() : body.passings.getOrDefault(f, List.of());
	}

	// A function may be called from everywhere: its callers are weighed side by side.
	private void weigh(List<Order> orders) {
		List<Runnable> weighs = new ArrayList<>();
		for (Order order : orders) {
			order.entries = new byte[order.bodies.length][];
			for (int k = 0; k < order.bodies.length; k++) {
				int at = k;
				weighs.add(() -> order.entries[at] = ordered(order.bodies[at], List.of(order)));
			}
		}
		WasmParallel.forEach(weighs.size(), this.threads, w -> weighs.get(w).run());
		for (Order order : orders) {
			order.saved = IntStream.range(0, order.bodies.length)
				.map(k -> this.entries[order.bodies[k]].length - order.entries[k].length)
				.sum();
		}
	}

	// --- The module --------------------------------------------------------------------

	private byte[] written() {
		int[] index = new int[this.types.count()];
		List<byte[]> added = new ArrayList<>();
		BitSet used = usedTypes();
		for (int t = 0; t < index.length; t++) {
			index[t] = t;
			if (t >= this.declaredTypes && used.get(t)) {
				index[t] = this.declaredTypes + added.size();
				added.add(WasmCodeModel.encodeFuncType(this.types.func(t)));
			}
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, this.entries.length);
		WasmSections.writeU(code, this.entries.length);
		for (int d = 0; d < this.entries.length; d++) {
			WasmSections.writeU(functions, index[this.functionTypes[this.imported + d]]);
			WasmSections.writeU(code, this.entries[d].length);
			WasmSections.writeRaw(code, this.entries[d]);
		}
		List<Section> rebuilt = new ArrayList<>(this.sections.size());
		for (Section s : this.sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), added));
				case SEC_FUNCTION -> new Section(SEC_FUNCTION, functions.toByteArray());
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

}
