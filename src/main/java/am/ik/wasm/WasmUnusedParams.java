package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Drops the parameters a defined function never reads, together with the argument every
 * call of it pushes for them.
 * <p>
 * A parameter qualifies when its function is reached by direct calls alone (no export, no
 * start function, no table: the module's own {@code call} and {@code return_call} are
 * every caller), its body never names the local, and every call site pushes the argument
 * with one instruction that reads nothing a later instruction could miss and cannot trap
 * -- {@code ref.null}, a constant, {@code local.get}, {@code global.get}. The argument's
 * instruction is deleted, the function takes a type without the parameter (one the module
 * has, else one appended), and its remaining locals are renumbered.
 * <p>
 * The argument is found by following the operand stack from the start of the body: each
 * value remembers the instruction that pushed it, a value a branch may carry out of its
 * block is no longer anyone's to delete, and a body holding an instruction outside
 * {@link WasmCodeModel}'s subset keeps every call it makes. A whole-module pass that
 * renumbers no function and moves no body, so every index-addressed claim of the shake
 * that follows still holds.
 */
public final class WasmUnusedParams {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	/** A stack value no single deletable instruction stands for. */
	private static final int OPAQUE = -1;

	/**
	 * The fewest callees the handing callers hand their parameters on to for those
	 * callees to keep theirs: below, no table of them pays for itself.
	 */
	private static final int MIN_HANDED = 24;

	/**
	 * The most other calls of a callee that keeps its first parameter for a handing
	 * caller: each goes on pushing a null for it, two bytes. One is where a Spring Worker
	 * and a Clack one are both smaller (rest-controller's 1,813,072 B with one, 1,813,294
	 * with two; hello-clack's 756,025 against 758,832 with none).
	 */
	private static final int KEPT_SITES = 1;

	private WasmUnusedParams() {
	}

	/**
	 * Drops every parameter the rules above allow.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module without those parameters; the input itself when none qualifies
	 */
	public static byte[] drop(byte[] module) {
		return drop(module, new int[0]);
	}

	/**
	 * Drops every parameter the rules above allow, but the ones the callees of the
	 * handing callers keep. A handing caller is a function whose tail calls of callees of
	 * its own type, its parameters handed on behind a null or a constant in the place of
	 * the first, become slots of a table once the module is finished
	 * ({@link WasmKeyedCallees}: a dispatcher over function values, a callee a function
	 * taken as a value that reads no environment). Such a callee is its own slot only
	 * while it takes the caller's parameters, the first among them; without it the table
	 * holds a function appended to pass the others on. So the callee keeps its first
	 * parameter where at most one other call goes on pushing a null for it, and the
	 * module has callees enough for the table to be made.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param handing the functions whose callees are slots of a table to be
	 * @return the module without those parameters; the input itself when none qualifies
	 */
	public static byte[] drop(byte[] module, int[] handing) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		@Nullable Section exportSec = null;
		@Nullable Section startSec = null;
		for (Section s : sections) {
			if (s.id() == SEC_TABLE || s.id() == SEC_ELEMENT) {
				// A function a table holds is called with the table's signature.
				return module;
			}
			switch (s.id()) {
				case SEC_TYPE -> typeSec = s;
				case SEC_FUNCTION -> functionSec = s;
				case SEC_CODE -> codeSec = s;
				case SEC_EXPORT -> exportSec = s;
				case SEC_START -> startSec = s;
				default -> {
				}
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypeIdx.length) {
			return module;
		}
		int imported = WasmSections.importedFunctionCount(module);
		int total = imported + entries.size();
		int[] funcType = new int[total];
		List<Integer> importTypes = importedFunctionTypes(sections);
		for (int f = 0; f < imported; f++) {
			funcType[f] = importTypes.get(f);
		}
		for (int d = 0; d < entries.size(); d++) {
			funcType[imported + d] = defTypeIdx[d];
		}
		boolean[] pinned = new boolean[total];
		for (int f : WasmSections.exportedFunctions(exportSec)) {
			if (f >= 0 && f < total) {
				pinned[f] = true;
			}
		}
		if (startSec != null) {
			int start = WasmSections.readU(startSec.payload(), new int[] { 0 });
			if (start >= 0 && start < total) {
				pinned[start] = true;
			}
		}
		int bodies0 = entries.size();
		Object[] decoded = new Object[bodies0];
		boolean[] badBody = new boolean[bodies0];
		WasmParallel.forEach(bodies0, WasmParallel.threads(), d -> {
			try {
				decoded[d] = WasmCodeModel.decode(entries.get(d), types);
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: keep the function and every
				// call it makes as they are.
				badBody[d] = true;
			}
		});
		Body @Nullable [] bodies = new Body[bodies0];
		// unread[f]: the parameters of defined function f its body never names, as bits.
		long[] unread = new long[total];
		for (int d = 0; d < bodies0; d++) {
			if (badBody[d]) {
				continue;
			}
			Body body = (Body) decoded[d];
			bodies[d] = body;
			int f = imported + d;
			int params = types.func(defTypeIdx[d]).params().size();
			if (pinned[f] || params == 0 || params > Long.SIZE) {
				continue;
			}
			long mask = params == Long.SIZE ? -1L : (1L << params) - 1;
			for (Instr in : body.code()) {
				if ((in.op == 0x20 || in.op == 0x21 || in.op == 0x22) && in.a < params) {
					mask &= ~(1L << in.a);
				}
			}
			unread[f] = mask;
		}
		// The argument instructions each call site pushes for an unread parameter, and
		// the parameters some call site passes in a way that cannot be deleted. Each
		// body is traced on its own; the results are gathered in ordinal order.
		Object[] traced = new Object[bodies0];
		boolean[] failed = new boolean[bodies0];
		WasmParallel.forEach(bodies0, WasmParallel.threads(), d -> {
			Body body = bodies[d];
			if (body == null) {
				return;
			}
			List<int[]> found = new ArrayList<>();
			// A kept parameter is {callee, param}; a producer is {d, producer, param,
			// callee}.
			if (!Operands.trace(body.code(), types, funcType, unread, types.func(defTypeIdx[d]).results().size(),
					(callee, param, producer) -> {
						if (producer == OPAQUE) {
							found.add(new int[] { callee, param });
						}
						else {
							found.add(new int[] { d, producer, param, callee });
						}
					})) {
				failed[d] = true;
			}
			traced[d] = found;
		});
		Map<Integer, List<int[]>> producers = new HashMap<>();
		long[] kept = new long[total];
		for (int d = 0; d < bodies0; d++) {
			if (bodies[d] == null || failed[d]) {
				// A body outside the model's subset: what it calls keeps every parameter.
				keepCallees(entries.get(d), kept, total);
				continue;
			}
			for (int[] item : foundOf(traced[d])) {
				if (item.length == 2) {
					kept[item[0]] |= 1L << item[1];
				}
				else {
					producers.computeIfAbsent(item[3], k -> new ArrayList<>())
						.add(new int[] { item[0], item[1], item[2] });
				}
			}
		}
		long[] dropped = new long[total];
		boolean any = false;
		boolean[] slots = handing.length == 0 ? new boolean[0] : handedOn(bodies, defTypeIdx, types, imported, handing);
		for (int f = imported; f < total; f++) {
			dropped[f] = unread[f] & ~kept[f];
			if (f < slots.length && slots[f]) {
				dropped[f] &= ~1L;
			}
			any |= dropped[f] != 0;
		}
		if (!any) {
			return module;
		}
		// The types the trimmed functions take: one the module already has, else new.
		List<FuncType> added = new ArrayList<>();
		Map<FuncType, Integer> byShape = new HashMap<>();
		for (int t = 0; t < types.count(); t++) {
			if (types.types().get(t) instanceof FuncType ft) {
				byShape.putIfAbsent(ft, t);
			}
		}
		int[] newDefType = defTypeIdx.clone();
		for (int f = imported; f < total; f++) {
			if (dropped[f] == 0) {
				continue;
			}
			FuncType was = types.func(defTypeIdx[f - imported]);
			List<ValType> params = new ArrayList<>();
			for (int k = 0; k < was.params().size(); k++) {
				if ((dropped[f] & (1L << k)) == 0) {
					params.add(was.params().get(k));
				}
			}
			FuncType shape = new FuncType(List.copyOf(params), was.results());
			Integer index = byShape.get(shape);
			if (index == null) {
				index = types.count() + added.size();
				added.add(shape);
				byShape.put(shape, index);
			}
			newDefType[f - imported] = index;
		}
		// Per body: the instructions to leave out.
		Map<Integer, boolean[]> deleted = new HashMap<>();
		for (Map.Entry<Integer, List<int[]>> e : producers.entrySet()) {
			int callee = e.getKey();
			for (int[] site : e.getValue()) {
				if ((dropped[callee] & (1L << site[2])) != 0) {
					deleted.computeIfAbsent(site[0], k -> new boolean[bodies[k].code().size()])[site[1]] = true;
				}
			}
		}
		Object[] trimmed = new Object[bodies0];
		WasmParallel.forEach(bodies0, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			long gone = dropped[imported + d];
			boolean[] skip = deleted.get(d);
			trimmed[d] = gone == 0 && skip == null ? entry
					: rewrite(entry, java.util.Objects.requireNonNull(bodies[d]), skip, gone);
		});
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies0);
		for (int d = 0; d < bodies0; d++) {
			byte[] out = (byte[]) trimmed[d];
			WasmSections.writeU(code, out.length);
			WasmSections.writeRaw(code, out);
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, newDefType.length);
		for (int t : newDefType) {
			WasmSections.writeU(functions, t);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> added.isEmpty() ? s : new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(),
						added.stream().map(WasmCodeModel::encodeFuncType).toList()));
				case SEC_FUNCTION -> new Section(SEC_FUNCTION, functions.toByteArray());
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

	@SuppressWarnings("unchecked")
	private static List<int[]> foundOf(Object found) {
		return (List<int[]>) found;
	}

	// A code entry without the deleted instructions, its locals renumbered past the
	// parameters it no longer takes.
	private static byte[] rewrite(byte[] entry, Body body, boolean @Nullable [] skip, long gone) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		List<Instr> code = body.code();
		int start = code.isEmpty() ? entry.length : code.get(0).start;
		out.write(entry, 0, start);
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			if (skip != null && skip[i]) {
				continue;
			}
			if (gone != 0 && (in.op == 0x20 || in.op == 0x21 || in.op == 0x22)) {
				int local = (int) in.a;
				int below = local >= Long.SIZE ? Long.bitCount(gone) : Long.bitCount(gone & ((1L << local) - 1));
				out.write(in.op);
				WasmSections.writeU(out, local - below);
				continue;
			}
			out.write(entry, in.start, in.end - in.start);
		}
		return out.toByteArray();
	}

	// The callees that keep their first parameter: the ones a handing caller tail-calls
	// with its own parameters behind a null, of the caller's type, that at most one
	// other call names -- two bytes for its null against the function a table would
	// hold in the callee's place (its entry, the parameters pushed again, the call).
	private static boolean[] handedOn(@Nullable Body[] bodies, int[] defTypeIdx, TypeSection types, int imported,
			int[] handing) {
		int total = imported + bodies.length;
		int[] sites = new int[total];
		int[] handed = new int[total];
		boolean[] hands = new boolean[total];
		for (int f : handing) {
			if (f >= imported && f < total) {
				hands[f] = true;
			}
		}
		for (int d = 0; d < bodies.length; d++) {
			Body body = bodies[d];
			if (body == null) {
				continue;
			}
			List<Instr> code = body.code();
			int params = types.func(defTypeIdx[d]).params().size();
			for (int i = 0; i < code.size(); i++) {
				Instr in = code.get(i);
				if ((in.op != 0x10 && in.op != 0x12) || in.a < imported || in.a >= total) {
					continue;
				}
				int callee = (int) in.a;
				sites[callee]++;
				if (!hands[imported + d] || in.op != 0x12 || params == 0 || i < params
						|| !types.func(defTypeIdx[callee - imported]).equals(types.func(defTypeIdx[d]))
						|| (code.get(i - params).op != 0xD0 && code.get(i - params).op != 0x41)) {
					continue;
				}
				boolean handsOn = true;
				for (int k = 1; k < params && handsOn; k++) {
					Instr argument = code.get(i - params + k);
					handsOn = argument.op == 0x20 && argument.a == k;
				}
				if (handsOn) {
					handed[callee] = params;
					sites[callee]--;
				}
			}
		}
		int callees = 0;
		for (int f = imported; f < total; f++) {
			if (handed[f] > 0) {
				callees++;
			}
		}
		boolean[] slots = new boolean[total];
		if (callees < MIN_HANDED) {
			return slots;
		}
		for (int f = imported; f < total; f++) {
			slots[f] = handed[f] > 0 && sites[f] <= KEPT_SITES;
		}
		return slots;
	}

	private static void keepCallees(byte[] entry, long[] kept, int total) {
		for (WasmSections.Ref r : WasmSections.scanBody(entry)) {
			if (r.kind() == WasmSections.RefKind.FUNC && r.index() >= 0 && r.index() < total) {
				kept[r.index()] = -1L;
			}
		}
	}

	private static List<Integer> importedFunctionTypes(List<Section> sections) {
		@Nullable Section imports = WasmSections.find(sections, 2);
		List<Integer> out = new ArrayList<>();
		if (imports == null) {
			return out;
		}
		for (WasmSections.ImportEntry e : WasmSections.parseImports(imports.payload())) {
			if (e.kind() == 0) {
				out.add(e.refs().get(0).index());
			}
		}
		return out;
	}

	/** Receives, per call of a function with unread parameters, each one's argument. */
	@FunctionalInterface
	interface ArgumentSink {

		/**
		 * @param callee the function called
		 * @param param an unread parameter of it
		 * @param producer the index of the one instruction that pushed the argument, or
		 * {@link #OPAQUE}
		 */
		void argument(int callee, int param, int producer);

	}

	/**
	 * The operand stack of one body, followed instruction by instruction: each value is
	 * the index of the instruction that pushed it when that instruction alone made it and
	 * may be deleted, else {@link #OPAQUE}.
	 */
	static final class Operands {

		private int[] stack = new int[64];

		private int size;

		/** Per open block: its stack height, label arity, whether its rest is dead. */
		private final List<int[]> frames = new ArrayList<>();

		private Operands() {
		}

		/**
		 * Follows one body and reports every argument of an unread parameter.
		 * @return false when the body holds an instruction whose stack effect this cannot
		 * follow, so that its calls must be taken as unknown
		 */
		static boolean trace(List<Instr> code, TypeSection types, int[] funcType, long[] unread, int results,
				ArgumentSink sink) {
			Operands s = new Operands();
			s.frames.add(new int[] { 0, results, 0 });
			for (int i = 0; i < code.size(); i++) {
				Instr in = code.get(i);
				if (!s.step(i, in, types, funcType, unread, sink)) {
					return false;
				}
				if (s.frames.isEmpty()) {
					return true;
				}
			}
			return true;
		}

		private int[] top() {
			return this.frames.get(this.frames.size() - 1);
		}

		private void push(int v) {
			if (this.size == this.stack.length) {
				this.stack = Arrays.copyOf(this.stack, this.size * 2);
			}
			this.stack[this.size++] = v;
		}

		private void pop(int n) {
			int floor = top()[0];
			this.size = Math.max(floor, this.size - n);
		}

		// What a branch to `label` may carry leaves with it: nobody's to delete.
		private void escape(int label, int below) {
			if (label >= this.frames.size()) {
				return;
			}
			int arity = this.frames.get(this.frames.size() - 1 - label)[1];
			int floor = top()[0];
			for (int k = this.size - below - 1; k >= Math.max(floor, this.size - below - arity); k--) {
				this.stack[k] = OPAQUE;
			}
		}

		private void dead() {
			top()[2] = 1;
			this.size = top()[0];
		}

		// A frame: {stack height, label arity, dead, parameters, results}. The
		// parameters a block takes come in as values of its own.
		private void open(int params, int labelArity, int results) {
			pop(params);
			this.frames.add(new int[] { this.size, labelArity, 0, params, results });
			for (int k = 0; k < params; k++) {
				push(OPAQUE);
			}
		}

		private boolean step(int i, Instr in, TypeSection types, int[] funcType, long[] unread, ArgumentSink sink) {
			int op = in.op;
			if (op >= 0x45 && op <= 0xC4) {
				pop(WasmCodeModel.numericPops(op));
				push(OPAQUE);
				return true;
			}
			switch (op) {
				case 0x00 -> dead(); // unreachable
				case 0x01 -> {
				}
				case 0x02, 0x1F -> { // block, try_table
					WasmCodeModel.BlockType bt = java.util.Objects.requireNonNull(in.blockType);
					open(bt.params().size(), bt.results().size(), bt.results().size());
				}
				case 0x03 -> { // loop: a branch to it carries its parameters
					WasmCodeModel.BlockType bt = java.util.Objects.requireNonNull(in.blockType);
					open(bt.params().size(), bt.params().size(), bt.results().size());
				}
				case 0x04 -> { // if
					WasmCodeModel.BlockType bt = java.util.Objects.requireNonNull(in.blockType);
					pop(1);
					open(bt.params().size(), bt.results().size(), bt.results().size());
				}
				case 0x05 -> { // else
					int[] f = top();
					this.size = f[0];
					f[2] = 0;
					for (int k = 0; k < f[3]; k++) {
						push(OPAQUE);
					}
				}
				case 0x0B -> { // end
					int[] f = this.frames.remove(this.frames.size() - 1);
					if (this.frames.isEmpty()) {
						return true;
					}
					this.size = f[0];
					for (int k = 0; k < f[4]; k++) {
						push(OPAQUE);
					}
				}
				case 0x08 -> dead(); // throw
				case 0x0A -> dead(); // throw_ref
				case 0x0C, 0x0F -> dead(); // br, return
				case 0x0D -> { // br_if
					pop(1);
					escape((int) in.a, 0);
				}
				case 0x0E -> dead(); // br_table
				case 0x10, 0x12 -> { // call, return_call
					int callee = (int) in.a;
					FuncType ft = types.func(funcType[callee]);
					int params = ft.params().size();
					long mask = unread[callee];
					if (mask != 0) {
						int base = this.size - params;
						int floor = top()[0];
						for (int k = 0; k < params; k++) {
							if ((mask & (1L << k)) == 0) {
								continue;
							}
							int at = base + k;
							if (at >= floor) {
								sink.argument(callee, k, this.stack[at]);
							}
							else if (top()[2] == 0) {
								sink.argument(callee, k, OPAQUE);
							}
							// else: dead code past the frame's values, where the stack is
							// polymorphic -- the argument has no instruction to delete
							// and
							// the call takes one fewer operand as validly as it took it.
						}
					}
					pop(params);
					if (op == 0x12) {
						dead();
					}
					else {
						for (int k = 0; k < ft.results().size(); k++) {
							push(OPAQUE);
						}
					}
				}
				case 0x1A, 0x21, 0x24 -> pop(1); // drop, local.set, global.set
				case 0x1B -> { // select
					pop(3);
					push(OPAQUE);
				}
				case 0x20, 0x23, 0x41, 0x42, 0x43, 0x44, 0xD0 -> push(i); // pure pushes
				case 0x22, 0xD1 -> { // local.tee, ref.is_null
					pop(1);
					push(OPAQUE);
				}
				case 0xD3 -> { // ref.eq
					pop(2);
					push(OPAQUE);
				}
				case 0xD5 -> { // br_on_null: the operand stays
					pop(1);
					escape((int) in.a, 0);
					push(OPAQUE);
				}
				case 0xD6 -> { // br_on_non_null: the operand rides out
					pop(1);
					escape((int) in.a, 0);
				}
				case 0x3F -> push(OPAQUE); // memory.size
				case 0x40 -> { // memory.grow
					pop(1);
					push(OPAQUE);
				}
				case 0xFB -> {
					return gc(in, types);
				}
				case 0xFC -> {
					if (in.sub <= 0x07) {
						pop(1);
						push(OPAQUE);
					}
					else {
						pop(3); // memory.copy, memory.fill
					}
				}
				case 0xFD -> {
					int[] effect = WasmCodeModel.simdArity(in.sub);
					pop(effect[0]);
					for (int k = 0; k < effect[1]; k++) {
						push(OPAQUE);
					}
				}
				default -> {
					if (op >= 0x28 && op <= 0x35) { // loads
						pop(1);
						push(OPAQUE);
					}
					else if (op >= 0x36 && op <= 0x3E) { // stores
						pop(2);
					}
					else {
						return false;
					}
				}
			}
			return true;
		}

		private boolean gc(Instr in, TypeSection types) {
			switch (in.sub) {
				case 0x00 -> { // struct.new
					if (!(types.types().get((int) in.a) instanceof StructType st)) {
						return false;
					}
					pop(st.fields().size());
					push(OPAQUE);
				}
				case 0x01 -> push(OPAQUE); // struct.new_default
				case 0x02, 0x03, 0x04, 0x07, 0x0F, 0x14, 0x15, 0x16, 0x17, 0x1C, 0x1D, 0x1E -> {
					pop(1);
					push(OPAQUE);
				}
				case 0x05 -> pop(2); // struct.set
				case 0x06, 0x0B, 0x0C, 0x0D -> { // array.new, array.get*
					pop(2);
					push(OPAQUE);
				}
				case 0x08 -> { // array.new_fixed
					pop((int) in.b);
					push(OPAQUE);
				}
				case 0x0E -> pop(3); // array.set
				case 0x10 -> pop(4); // array.fill
				case 0x11 -> pop(5); // array.copy
				case 0x18, 0x19 -> { // br_on_cast, br_on_cast_fail: the operand rides out
					pop(1);
					escape((int) in.a, 0);
					push(OPAQUE);
				}
				default -> {
					return false;
				}
			}
			return true;
		}

	}

}
