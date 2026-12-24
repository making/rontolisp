package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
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
 * A value stored in front of a frame, the frame's to take. Where nothing between a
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

	/** The instructions and frames to look over in front of a frame. */
	private static final int REACH = 64;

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
		// The types such frames have that the module does not, in the order of the
		// bodies.
		List<List<Entry>> found = new ArrayList<>(Collections.nCopies(entries.size(), List.of()));
		WasmParallel.forEach(entries.size(), threads,
				d -> found.set(d, find(entries.get(d), context.function(imported + d), context)));
		Set<FuncType> added = new LinkedHashSet<>();
		found.forEach(body -> body.forEach(entry -> added.add(entry.type())));
		types.types().forEach(added::remove);
		while (true) {
			WasmFrameEnds.Context with = with(added, context);
			Map<FuncType, Integer> typeIndex = new HashMap<>();
			for (int t = with.types().count() - 1; t >= 0; t--) {
				if (with.types().types().get(t) instanceof FuncType type) {
					typeIndex.put(type, t);
				}
			}
			Body[] bodies = new Body[entries.size()];
			WasmParallel.forEach(bodies.length, threads,
					d -> bodies[d] = entered(entries.get(d), with.function(imported + d), with, typeIndex));
			Map<FuncType, Integer> saved = new HashMap<>();
			for (Body body : bodies) {
				body.saved().forEach((type, bytes) -> saved.merge(type, bytes, Integer::sum));
			}
			if (saved.isEmpty()) {
				return module;
			}
			// Without the types that are more bytes than they save, where there are such.
			if (!added.removeIf(type -> saved.getOrDefault(type, 0) <= WasmCodeModel.encodeFuncType(type).length)) {
				return written(sections, bodies, added);
			}
		}
	}

	private static WasmFrameEnds.Context with(Set<FuncType> added, WasmFrameEnds.Context context) {
		TypeSection types = context.types();
		List<TypeDef> all = new ArrayList<>(types.types());
		all.addAll(added);
		return new WasmFrameEnds.Context(new TypeSection(all, types.groupOf(), types.groupStart(), types.groupSize()),
				context.functionTypes(), context.imported(), context.globals());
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

	// One change after the other as long as one makes the body shorter.
	private static Body entered(byte[] entry, FuncType type, WasmFrameEnds.Context context,
			Map<FuncType, Integer> typeIndex) {
		Body body = new Body(entry, new HashMap<>());
		@Nullable Body next = body;
		while (next != null) {
			body = next;
			next = null;
			for (Entry e : find(body.entry(), type, context)) {
				Integer index = typeIndex.get(e.type());
				if (index == null) {
					continue;
				}
				WasmBodyTree tree = Objects.requireNonNull(read(body.entry(), type, context));
				take(tree.root.body, e, index, new int[1]);
				byte[] shorter = WasmFrameEnds.shorten(
						WasmLocalSink.sinkBody(tree.write(), context.types(), type.params().size(), true), type,
						context);
				if (shorter.length < body.entry().length) {
					next = new Body(shorter, body.saved());
					next.saved().merge(e.type(), body.entry().length - shorter.length, Integer::sum);
					break;
				}
			}
		}
		return body;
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
	private static List<Entry> find(byte[] entry, FuncType type, WasmFrameEnds.Context context) {
		@Nullable WasmBodyTree tree = read(entry, type, context);
		if (tree == null) {
			return List.of();
		}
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
				find(nodes, i, frame, number, guarded);
			}
		}
	}

	// Back from a frame over what leaves the values under it where they are, the stores
	// of a value that then stands on top of those. Not over what may go on elsewhere,
	// where the local is still to hold what it held.
	private void find(List<Node> nodes, int at, Frame frame, int number, boolean guarded) {
		for (int s = at - 1; s >= Math.max(0, at - REACH); s--) {
			Node node = nodes.get(s);
			if (node.before == WasmBodyTree.UNREACHABLE || node.least < frame.base) {
				return;
			}
			if (node.is(Instruction.SET_LOCAL) && node.least == frame.base
					&& nodes.subList(s + 1, at).stream().allMatch(n -> !names(n, (int) node.in.a))) {
				add(frame, number, s, (int) node.in.a);
			}
			if (leaves(node, Collections.newSetFromMap(new IdentityHashMap<>())) || guarded && calls(node)) {
				return;
			}
		}
	}

	private void add(Frame frame, int number, int store, int local) {
		ValType type = this.locals.get(local);
		int inside = frame.arms().stream().mapToInt(arm -> loads(arm, local)).sum();
		if (type.isRef() && !type.nullable() && inside != this.loads[local]) {
			// Validation asks for a store in front of a load, which one in a frame is not
			// for what stands behind it.
			return;
		}
		int access = local < 128 ? 2 : 3;
		int saves = access;
		boolean first = false;
		for (List<Node> arm : frame.arms()) {
			int loads = loads(arm, local);
			if (first(arm, local, frame)) {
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

	// Whether an arm loads the local in front of anything else that names it, and where
	// the operand stack holds nothing of the arm's.
	private static boolean first(List<Node> arm, int local, Frame frame) {
		for (Node node : arm) {
			if (names(node, local)) {
				return node.is(Instruction.GET_LOCAL) && node.before == frame.base;
			}
			if (node.transfers()) {
				return false;
			}
		}
		return false;
	}

	private static int loads(List<Node> nodes, int local) {
		int loads = 0;
		for (Node node : nodes) {
			if (node.frame != null) {
				for (List<Node> arm : node.frame.arms()) {
					loads += loads(arm, local);
				}
			}
			else if (node.is(Instruction.GET_LOCAL) && node.in.a == local) {
				loads++;
			}
		}
		return loads;
	}

	private static boolean names(Node node, int local) {
		return node.frame != null ? node.frame.arms().stream().flatMap(List::stream).anyMatch(n -> names(n, local))
				: node.in.a == local && (node.is(Instruction.GET_LOCAL) || node.is(Instruction.SET_LOCAL)
						|| node.is(Instruction.TEE_LOCAL));
	}

	// Whether control may go on elsewhere than behind the node or the frames in it.
	private static boolean leaves(Node node, Set<Frame> inside) {
		if (node.frame == null) {
			return node.transfers() || !inside.containsAll(Arrays.asList(node.targets));
		}
		inside.add(node.frame);
		return !inside.containsAll(Arrays.asList(node.frame.landings))
				|| node.frame.arms().stream().flatMap(List::stream).anyMatch(n -> leaves(n, inside));
	}

	// Whether it may throw.
	private static boolean calls(Node node) {
		return node.frame != null ? node.frame.arms().stream().flatMap(List::stream).anyMatch(WasmFrameParams::calls)
				: node.is(Instruction.CALL) || node.is(Instruction.CALL_REF) || node.is(Instruction.CALL_INDIRECT)
						|| node.is(Instruction.THROW) || node.is(Instruction.THROW_REF);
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
