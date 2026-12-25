package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 */
public final class WasmFrameParams {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/**
	 * A store and the frame that may take its value.
	 *
	 * @param frame the frame's number, in the order the body opens them
	 * @param store where the store stands in the list the frame stands in
	 * @param local the local
	 * @param type the type the frame has then
	 * @param saves the bytes that saves as far as the loads tell
	 */
	private record Entry(int frame, int store, int local, FuncType type, int saves) {
	}

	/**
	 * A body some frames of which take a value.
	 *
	 * @param entry the code entry
	 * @param saved what the frames of each type save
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

	/** The types of the body's locals, and how often it loads each. */
	private final List<ValType> locals;

	private final int[] loads;

	private final List<Entry> found = new ArrayList<>();

	private int frames;

	private WasmFrameParams(WasmBodyTree tree) {
		this.locals = tree.locals;
		this.loads = new int[tree.locals.size()];
		count(tree.root.body);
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
		// Then the stores, one change after the other as long as one makes the body
		// shorter.
		boolean next = true;
		while (next) {
			next = false;
			for (Entry e : find(tree)) {
				Integer index = types.index(e.type());
				if (index == null) {
					continue;
				}
				tree = Objects.requireNonNull(read(body.entry(), type, types.context));
				take(tree.root.body, e, index, new int[1]);
				byte[] shorter = shortened(tree, type, types);
				if (shorter.length < body.entry().length) {
					body.saved().merge(e.type(), body.entry().length - shorter.length, Integer::sum);
					body = new Body(shorter, body.saved());
					tree = Objects.requireNonNull(read(shorter, type, types.context));
					next = true;
					break;
				}
			}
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

	// The stores to try, the one that saves the most first.
	private static List<Entry> find(WasmBodyTree tree) {
		WasmFrameParams walk = new WasmFrameParams(tree);
		walk.find(tree.root.body, false);
		walk.found.sort(Comparator.comparingInt(Entry::saves).reversed());
		return walk.found;
	}

	private void count(List<Node> nodes) {
		for (Node node : nodes) {
			if (node.frame != null) {
				node.frame.arms().forEach(this::count);
			}
			else if (node.is(Instruction.GET_LOCAL)) {
				this.loads[(int) node.in.a]++;
			}
		}
	}

	private void find(List<Node> nodes, boolean guarded) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			Frame frame = node.frame;
			if (frame == null) {
				continue;
			}
			int number = this.frames++;
			frame.arms().forEach(arm -> find(arm, guarded || frame.op == Instruction.TRY_TABLE));
			if (node.before != WasmBodyTree.UNREACHABLE && frame.op != Instruction.LOOP && frame.params.isEmpty()) {
				WasmFrameStores.of(nodes, i, frame.base, guarded)
					.forEach((local, store) -> add(frame, number, store, local));
			}
		}
	}

	private void add(Frame frame, int number, int store, int local) {
		ValType type = this.locals.get(local);
		int inside = frame.arms().stream().mapToInt(arm -> WasmFrameStores.loads(arm, local)).sum();
		if (type.isRef() && !type.nullable() && inside != this.loads[local]) {
			// Validation asks for a store in front of a load, which one in a frame is not
			// for what stands behind it.
			return;
		}
		int access = local < 128 ? 2 : 3;
		int saves = access;
		boolean first = false;
		for (List<Node> arm : frame.arms()) {
			int loads = WasmFrameStores.loads(arm, local);
			if (WasmFrameStores.first(arm, local, frame)) {
				first = true;
				saves += loads == 1 ? access : 0;
			}
			else {
				saves -= loads > 0 ? access : arm.isEmpty() || !arm.get(arm.size() - 1).transfers() ? 1 : 0;
			}
		}
		if (frame.op == Instruction.IF && frame.other == null) {
			saves -= 2; // an `else` and a `drop`
		}
		if (first && saves > 0) {
			this.found.add(new Entry(number, store, local, new FuncType(List.of(type), frame.results), saves));
		}
	}

	// Moves the store. Answers whether the frame stands in the list or in a frame there.
	private static boolean take(List<Node> nodes, Entry entry, int type, int[] number) {
		for (Node node : nodes) {
			Frame frame = node.frame;
			if (frame == null) {
				continue;
			}
			if (number[0]++ == entry.frame()) {
				if (frame.op == Instruction.IF && frame.other == null) {
					frame.other = new ArrayList<>();
				}
				frame.arms().forEach(arm -> arm.add(0, Node.of(Instruction.SET_LOCAL, entry.local())));
				frame.takes(entry.type().params(), type);
				nodes.remove(entry.store());
				return true;
			}
			for (List<Node> arm : frame.arms()) {
				if (take(arm, entry, type, number)) {
					return true;
				}
			}
		}
		return false;
	}

}
