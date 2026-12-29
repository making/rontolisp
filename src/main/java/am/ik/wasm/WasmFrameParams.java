package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Values in front of a frame, the frame's to take. One is what both ways out of a
 * condition load first ({@link WasmIfParams}), one what every way into a loop stores
 * ({@link WasmLoopParams}). The third is stored there: where nothing between a
 * {@code local.set} and the {@code block}, {@code if} or {@code try_table} behind it
 * names the local, each arm stores the value instead, its parameter: one that loads it
 * first keeps it on the operand stack then, and one that never reads it drops it
 * ({@link WasmLocalSink}, {@link WasmFrameEnds}). A body is changed where it is shorter
 * by that, and the module takes on a type for such a frame where the bodies save more
 * than its bytes.
 * <p>
 * A store is moved, the body written and shortened, and the change kept where that is
 * shorter, one store after the other. That is as many times the body as it has such
 * stores: in a long one what reads the local later ({@link WasmLocalFlow}) tells which
 * stores make it shorter, and all of those move at once.
 */
public final class WasmFrameParams {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/**
	 * The bytes of a long body: up to them trying each store costs no more than asking.
	 */
	private static final int LONG = 10_000;

	/**
	 * A store and the frame that is to take its value.
	 *
	 * @param nodes the list both stand in
	 * @param store the store
	 * @param from where it stands there
	 * @param frame the frame
	 * @param to where that does
	 * @param type the type the frame has then
	 * @param saves the bytes that saves as far as the loads tell
	 */
	private record Entry(List<Node> nodes, Node store, int from, Frame frame, int to, FuncType type, int saves) {

		/** The lists the value stands in: this one, then the arms of the frame. */
		List<List<Node>> lists() {
			List<List<Node>> lists = new ArrayList<>(this.frame.arms());
			lists.add(this.nodes);
			return lists;
		}

		/**
		 * Whether this value and another one stand on the operand stack as both frames
		 * want them: one behind the other, or one over the other.
		 */
		boolean beside(Entry other) {
			if (this.nodes != other.nodes) {
				return under(other) && other.under(this);
			}
			Entry first = this.from < other.from ? this : other;
			Entry second = first == this ? other : this;
			return first.to < second.from || second.to < first.to;
		}

		// Whether another value is not over this one where an arm loads this one first.
		private boolean under(Entry other) {
			for (List<Node> arm : this.frame.arms()) {
				if (arm == other.nodes) {
					int load = WasmFrameStores.first(arm, (int) this.store.in.a, this.frame);
					return load < other.from || other.to < load;
				}
			}
			return true;
		}

	}

	/**
	 * A body some frames of which take a value.
	 *
	 * @param entry the code entry
	 * @param saved what the frames of each type save, those of the module's under one
	 */
	private record Body(byte[] entry, Map<FuncType, Integer> saved) {
	}

	/**
	 * The types a frame may have: the module's, by index, and behind them the ones added,
	 * which are any a frame would have as long as those are sought.
	 */
	private static final class Types {

		private final Map<FuncType, Integer> index;

		private final List<FuncType> added;

		private final boolean open;

		/** What a body's indices mean with the added ones. */
		private WasmFrameEnds.Context context;

		Types(WasmFrameEnds.Context module, Map<FuncType, Integer> index, @Nullable Set<FuncType> added) {
			this.index = index;
			this.added = added == null ? new ArrayList<>() : List.copyOf(added);
			this.open = added == null;
			this.context = with(module, this.added);
		}

		/** Whether the module has the type. */
		boolean known(FuncType type) {
			return this.index.containsKey(type);
		}

		@Nullable Integer index(FuncType type) {
			Integer known = this.index.get(type);
			if (known != null) {
				return known;
			}
			int at = this.added.indexOf(type);
			if (at >= 0) {
				return this.context.types().count() - this.added.size() + at;
			}
			if (!this.open) {
				return null;
			}
			this.added.add(type);
			this.context = with(this.context, List.of(type));
			return this.context.types().count() - 1;
		}

		private static WasmFrameEnds.Context with(WasmFrameEnds.Context context, List<FuncType> added) {
			TypeSection types = context.types();
			List<TypeDef> all = new ArrayList<>(types.types());
			all.addAll(added);
			return new WasmFrameEnds.Context(
					new TypeSection(all, types.groupOf(), types.groupStart(), types.groupSize()),
					context.functionTypes(), context.imported(), context.globals());
		}

	}

	private final WasmBodyTree tree;

	private final Types types;

	/** How often the body loads each local. */
	private final int[] loads;

	/** By frame, the index of the instruction a branch to it goes on at. */
	private final Map<Frame, Integer> goes = new HashMap<>();

	private final List<Entry> found = new ArrayList<>();

	/**
	 * What of the locals is read later; null as long as nothing has asked, and where
	 * telling so takes more than {@link WasmLocalFlow#MAX_BITS}.
	 */
	private WasmLocalFlow.@Nullable Live live;

	private boolean asked;

	private WasmFrameParams(WasmBodyTree tree, Types types) {
		this.tree = tree;
		this.types = types;
		this.loads = WasmFrameStores.loads(tree);
	}

	/**
	 * Has frames take the values stored in front of them.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module; the input itself where that saves nothing
	 */
	public static byte[] enter(byte[] module) {
		return enter(module, WasmParallel.threads());
	}

	/**
	 * Does as {@link #enter(byte[])}, spreading the bodies over {@code threads} threads:
	 * the answer is the same whatever the count.
	 * @param module the module
	 * @param threads the threads
	 * @return the module
	 */
	static byte[] enter(byte[] module, int threads) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		int imported = functionTypes.length - entries.size();
		WasmFrameEnds.Context context = new WasmFrameEnds.Context(types, functionTypes, imported,
				WasmCodeModel.globalTypes(sections));
		Map<FuncType, Integer> index = new HashMap<>();
		for (int t = types.count() - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType type) {
				index.put(type, t);
			}
		}
		// First with any type, then the bodies that have one the module does not again,
		// with the ones that are fewer bytes than they save.
		Body[] bodies = new Body[entries.size()];
		WasmParallel.forEach(bodies.length, threads, d -> bodies[d] = entered(entries.get(d),
				context.function(imported + d), new Types(context, index, null)));
		@Nullable Set<FuncType> added = null;
		while (true) {
			// In the order of the bodies, whatever the threads.
			Map<FuncType, Integer> saved = new LinkedHashMap<>();
			for (Body body : bodies) {
				body.saved().forEach((type, bytes) -> saved.merge(type, bytes, Integer::sum));
			}
			if (saved.isEmpty()) {
				return module;
			}
			Set<FuncType> kept = new LinkedHashSet<>(added == null ? saved.keySet() : added);
			kept.removeAll(index.keySet());
			kept.removeIf(type -> saved.getOrDefault(type, 0) <= WasmCodeModel.encodeFuncType(type).length);
			if (kept.equals(added)) {
				return written(sections, bodies, kept);
			}
			added = kept;
			Types fixed = new Types(context, index, kept);
			WasmParallel.forEach(bodies.length, threads, d -> {
				if (!index.keySet().containsAll(bodies[d].saved().keySet())) {
					bodies[d] = entered(entries.get(d), context.function(imported + d), fixed);
				}
			});
		}
	}

	private static byte[] written(List<Section> sections, Body[] bodies, Set<FuncType> added) {
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies.length);
		for (Body body : bodies) {
			WasmSections.writeU(code, body.entry().length);
			WasmSections.writeRaw(code, body.entry());
		}
		List<byte[]> types = added.stream().map(WasmCodeModel::encodeFuncType).toList();
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), types));
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

	private static Body entered(byte[] entry, FuncType type, Types types) {
		Body body = new Body(entry, new LinkedHashMap<>());
		@Nullable WasmBodyTree tree = read(entry, type, types.context);
		if (tree == null) {
			return body;
		}
		Map<FuncType, Integer> taken = new LinkedHashMap<>(WasmLoopParams.take(tree, types::index));
		WasmIfParams.take(tree, types.context.globals(), types::index)
			.forEach((t, bytes) -> taken.merge(t, bytes, Integer::sum));
		if (!taken.isEmpty()) {
			byte[] shorter = shortened(tree, type, types);
			if (shorter.length < entry.length) {
				body = new Body(shorter, taken);
			}
			tree = Objects.requireNonNull(read(body.entry(), type, types.context));
		}
		// Then the stores, as long as one makes the body shorter.
		boolean atOnce = body.entry().length > LONG;
		List<Entry> found = new WasmFrameParams(tree, types).find(atOnce);
		for (int next = 0; next < found.size();) {
			if (atOnce) {
				found.forEach(e -> take(e, types));
			}
			else if (types.index(found.get(next).type()) != null) {
				take(found.get(next), types);
			}
			else {
				next++;
				continue;
			}
			byte[] shorter = shortened(tree, type, types);
			int saved = body.entry().length - shorter.length;
			if (saved > 0) {
				body.saved().merge(found.get(next).type(), saved, Integer::sum);
				body = new Body(shorter, body.saved());
				next = 0;
			}
			else if (atOnce) {
				break;
			}
			else {
				next++;
			}
			tree = Objects.requireNonNull(read(body.entry(), type, types.context));
			found = new WasmFrameParams(tree, types).find(atOnce);
		}
		return body;
	}

	private static byte[] shortened(WasmBodyTree tree, FuncType type, Types types) {
		return WasmFrameEnds.shorten(
				WasmLocalSink.sinkBody(tree.write(), types.context.types(), type.params().size(), true), type,
				types.context);
	}

	private static @Nullable WasmBodyTree read(byte[] entry, FuncType type, WasmFrameEnds.Context context) {
		try {
			WasmBodyTree tree = WasmBodyTree.of(entry, type, context.types(), context.functionTypes());
			return tree != null && tree.measure() ? tree : null;
		}
		catch (RuntimeException ex) {
			// A body outside the code model's subset stays as it is.
			return null;
		}
	}

	// The stores to try, the one that saves the most first, or to move at once.
	private List<Entry> find(boolean atOnce) {
		find(this.tree.root.body, false);
		this.found.sort(Comparator.comparingInt(Entry::saves).reversed());
		return atOnce ? together() : this.found;
	}

	// The stores that make the body shorter, but for those one that saves more leaves no
	// place. Of a type the module lacks only those of that one, to tell what it saves.
	private List<Entry> together() {
		Map<List<Node>, List<Entry>> taken = new IdentityHashMap<>();
		List<Entry> moves = new ArrayList<>();
		for (Entry entry : this.found) {
			if (pays(entry) && entry.lists()
				.stream()
				.flatMap(list -> taken.getOrDefault(list, List.of()).stream())
				.allMatch(entry::beside)) {
				entry.lists().forEach(list -> taken.computeIfAbsent(list, l -> new ArrayList<>()).add(entry));
				moves.add(entry);
			}
		}
		if (!moves.isEmpty()) {
			FuncType first = moves.get(0).type();
			boolean known = this.types.known(first);
			moves.removeIf(e -> known ? !this.types.known(e.type()) : !e.type().equals(first));
		}
		return moves;
	}

	private void find(List<Node> nodes, boolean guarded) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			Frame frame = node.frame;
			if (frame == null) {
				continue;
			}
			this.goes.put(frame, frame.op == Instruction.LOOP ? opener(node) : node.in.match);
			frame.arms().forEach(arm -> find(arm, guarded || frame.op == Instruction.TRY_TABLE));
			if (node.before != WasmBodyTree.UNREACHABLE && frame.op != Instruction.LOOP && frame.params.isEmpty()) {
				for (int store : WasmFrameStores.of(nodes, i, frame.base, guarded).values()) {
					Entry entry = entry(nodes, store, i, frame);
					if (entry != null) {
						this.found.add(entry);
					}
				}
			}
		}
	}

	// The store and the frame, null where the loads say that it saves nothing.
	private @Nullable Entry entry(List<Node> nodes, int store, int at, Frame frame) {
		int local = (int) nodes.get(store).in.a;
		ValType type = this.tree.locals.get(local);
		int inside = frame.arms().stream().mapToInt(arm -> WasmFrameStores.loads(arm, local)).sum();
		if (type.isRef() && !type.nullable() && inside != this.loads[local]) {
			// Validation asks for a store in front of a load, which one in a frame is not
			// for what stands behind it.
			return null;
		}
		int access = local < 128 ? 2 : 3;
		int saves = access;
		boolean first = false;
		for (List<Node> arm : frame.arms()) {
			int loads = WasmFrameStores.loads(arm, local);
			if (WasmFrameStores.first(arm, local, frame) >= 0) {
				first = true;
				saves += loads == 1 ? access : 0;
			}
			else {
				saves -= loads > 0 ? access : dropped(arm);
			}
		}
		if (frame.op == Instruction.IF && frame.other == null) {
			saves -= 2; // an `else` and a `drop`
		}
		FuncType wanted = new FuncType(List.of(type), frame.results);
		return first && saves > 0 ? new Entry(nodes, nodes.get(store), store, frame, at, wanted, saves) : null;
	}

	// The bytes of a `drop` an arm has for a value nothing in it reads.
	private static int dropped(List<Node> arm) {
		return arm.isEmpty() || !arm.get(arm.size() - 1).transfers() ? 1 : 0;
	}

	// Whether the body is shorter by it: by the store, and by the load an arm begins with
	// where nothing else reads what it loads; less a store in each arm behind which
	// something else than that load reads the local, a `drop` in one where nothing does,
	// and the bytes of the type.
	private boolean pays(Entry entry) {
		Integer type = this.types.index(entry.type());
		if (type == null || !tells()) {
			return false;
		}
		Node node = entry.nodes().get(entry.to());
		Frame frame = entry.frame();
		int local = (int) entry.store().in.a;
		int access = local < 128 ? 2 : 3;
		int saved = access + frame.typeSize() - WasmSections.sizeS(type);
		int start = opener(node) + 1;
		for (List<Node> arm : frame.arms()) {
			int load = WasmFrameStores.first(arm, local, frame);
			if (load >= 0) {
				saved += readBeside(arm, start, load, local) ? 0 : access;
			}
			else {
				saved -= read(start, local) ? access : dropped(arm);
			}
			start = node.in.elseIndex + 1;
		}
		if (frame.op == Instruction.IF && frame.other == null) {
			saved -= 1 + (read(node.in.match, local) ? access : 1);
		}
		return saved > 0;
	}

	private int opener(Node frame) {
		return this.tree.code.get(frame.in.match).match;
	}

	// Finds what of the locals is read later. Answers whether that is told.
	private boolean tells() {
		if (!this.asked) {
			this.asked = true;
			WasmLocalFlow flow = new WasmLocalFlow(this.tree.code);
			int locals = this.tree.locals.size();
			this.live = (long) flow.nodes() * locals > WasmLocalFlow.MAX_BITS ? null : flow.live(locals);
		}
		return this.live != null;
	}

	// Whether a path from the instruction reads the local before it stores it.
	private boolean read(int at, int local) {
		return Objects.requireNonNull(this.live).read()[at].get(local);
	}

	// Whether a path from the start of an arm reads the local before it stores it other
	// than by the load at `load`: behind that, or where what stands in front of it leaves
	// for or throws to.
	private boolean readBeside(List<Node> arm, int start, int load, int local) {
		int at = start;
		for (Node node : arm.subList(0, load)) {
			BitSet caught = Objects.requireNonNull(this.live).caught()[at];
			if (leaves(node, new HashSet<>(), local)
					|| caught != null && caught.get(local) && WasmFrameStores.calls(node)) {
				return true;
			}
			at = node.frame == null ? at + 1 : node.in.match + 1;
		}
		return read(at + 1, local);
	}

	// Whether the node may go on elsewhere than behind it, where the local is read.
	private boolean leaves(Node node, Set<Frame> inside, int local) {
		Frame frame = node.frame;
		if (frame != null) {
			inside.add(frame);
		}
		for (Frame target : frame == null ? node.targets : frame.landings) {
			if (target != this.tree.root && !inside.contains(target)
					&& read(Objects.requireNonNull(this.goes.get(target)), local)) {
				return true;
			}
		}
		return frame != null && frame.arms().stream().flatMap(List::stream).anyMatch(n -> leaves(n, inside, local));
	}

	// Has the frame's arms store the value.
	private static void take(Entry entry, Types types) {
		Frame frame = entry.frame();
		if (frame.op == Instruction.IF && frame.other == null) {
			frame.other = new ArrayList<>();
		}
		frame.arms().forEach(arm -> arm.add(0, Node.of(Instruction.SET_LOCAL, (int) entry.store().in.a)));
		frame.takes(entry.type().params(), Objects.requireNonNull(types.index(entry.type())));
		entry.nodes().remove(entry.store());
	}

}
