package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Functions the same but for their integer constants as one body taking those constants
 * as parameters. Two or more defined functions of one function type whose code entries
 * differ in nothing but the immediates of some {@code i32.const} / {@code i64.const}
 * share a function appended for them: the body with each constant that differs read from
 * a parameter behind the functions' own, the locals numbered past them. Each of the
 * functions is then whichever is fewer bytes: a stub passing its parameters and its
 * constants on to the shared body by a {@code return_call} (no frame more), or nothing,
 * every call of it pushing its constants and calling the shared body -- that only for a
 * function nothing but a call names (no export, start or {@code ref.func}). Members with
 * the same constants are one function to the duplicate-body fold behind this pass
 * ({@link WasmBodyFolder}), so they are counted, stubbed or dropped as one. A group is
 * merged with the members that pay, where they save more than the shared body and its
 * type cost.
 * <p>
 * Rounds repeat, {@value #ROUNDS} at most: a call rewritten so can leave two callers the
 * same but for constants in turn. A function that only passes its parameters and
 * constants on to one call -- a stub of this pass's among them -- is never a member:
 * merged, it would be a hop to a hop.
 * <p>
 * Sound as folding identical bodies is: nothing observes a function's index but a call,
 * and a parameter holds the value its constant pushed. A float constant stays part of
 * what must be the same. The pass appends functions and renumbers none; a function no
 * call names any more is the tree shaker's to drop. A constant moves to the stubs and the
 * calls of a function only a reachable body calls, so the constants the shaker observes
 * in what it keeps are the same ({@link WasmTreeShaker.DroppableDataRange}).
 */
public final class WasmConstantParams {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	/** The rounds at most. */
	private static final int ROUNDS = 4;

	/**
	 * The fewest bytes a group is counted to save to be merged: below it the counts are
	 * within what the indices' lengths after this pass move them by.
	 */
	private static final int MIN_SAVING = 8;

	/**
	 * The most parameters a shared body takes: node 24 and wasmtime refuse a function
	 * type of more.
	 */
	private static final int MAX_PARAMS = 1000;

	/**
	 * The bytes a call of a shared body is counted to name it with: the indices are
	 * ordered by use after this pass ({@link WasmIndexOrder}).
	 */
	private static final int CALLEE_BYTES = 2;

	private WasmConstantParams() {
	}

	/**
	 * The merged module, and what each function it appended was made from.
	 *
	 * @param module the module
	 * @param members for the {@code i}-th function appended -- index {@code n + i}, where
	 * {@code n} is the number of functions of the module received -- the functions it
	 * holds the body of: the module's own, or one appended before it
	 */
	public record Merged(byte[] module, int[][] members) {
	}

	/**
	 * Merges every group the rules above pay for.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param kept the functions that stay as they are, by index (one this pass appends is
	 * never asked about)
	 * @return the merged module, the input itself when no group pays
	 */
	public static Merged merge(byte[] module, IntPredicate kept) {
		return merge(module, kept, new int[0]);
	}

	/**
	 * Merges as {@link #merge(byte[], IntPredicate)} does, a function one of the
	 * dispatchers calls being a stub or as it was: its call there is a slot of a table
	 * holding it ({@link WasmKeyedCallees}), and one pushing constants would be a
	 * function appended to push them, a stub again.
	 * @param module a core WASM module
	 * @param kept the functions that stay as they are, by index
	 * @param dispatchers the functions whose callees a table holds in the finished module
	 * @return the merged module
	 */
	public static Merged merge(byte[] module, IntPredicate kept, int[] dispatchers) {
		return merge(module, kept, dispatchers, WasmParallel.threads());
	}

	/**
	 * Merges as {@link #merge(byte[], IntPredicate)} does, spreading the per-function
	 * scans over {@code threads} threads: the answer is the same whatever the count.
	 * @param module the module
	 * @param kept the functions that stay as they are
	 * @param dispatchers the functions whose callees a table holds
	 * @param threads the threads the per-function work may use
	 * @return the merged module
	 */
	static Merged merge(byte[] module, IntPredicate kept, int[] dispatchers, int threads) {
		List<int[]> members = new ArrayList<>();
		byte[] merged = module;
		for (int r = 0; r < ROUNDS; r++) {
			@Nullable Round round = planned(merged, kept, dispatchers, f -> false, Integer.MAX_VALUE, threads);
			if (round == null) {
				break;
			}
			merged = merged(merged, round, members);
		}
		return new Merged(merged, members.toArray(new int[0][]));
	}

	/**
	 * The functions {@link #merge} would make one body of, round by round, asked in front
	 * of a pass that moves a function called once into its caller ({@link WasmInliner}):
	 * such a function counts what its moved body does, so that a group holding it is one
	 * that is fewer bytes merged than moved.
	 * @param module a core WASM module
	 * @param kept the functions that stay as they are, by index
	 * @param dispatchers the functions whose callees a table holds in the finished module
	 * @param moved the functions that pass would move
	 * @param longest the longest code entry to look at
	 * @return the members of the groups that pay, by function index
	 */
	static BitSet members(byte[] module, IntPredicate kept, int[] dispatchers, IntPredicate moved, int longest) {
		int own = -1;
		BitSet members = new BitSet();
		byte[] merged = module;
		for (int r = 0; r < ROUNDS; r++) {
			int before = own;
			@Nullable Round round = planned(merged, f -> (before < 0 || f < before) && kept.test(f), dispatchers,
					f -> (before < 0 || f < before) && moved.test(f), longest, WasmParallel.threads());
			if (round == null) {
				break;
			}
			if (own < 0) {
				own = WasmSections.importedFunctionCount(module) + round.entries().size();
			}
			for (Plan plan : round.plans()) {
				for (Candidate c : plan.members()) {
					if (c.function() < own) {
						members.set(c.function());
					}
				}
			}
			merged = merged(merged, round, new ArrayList<>());
		}
		return members;
	}

	/**
	 * A function that may join a group: its code entry and where its integer constants
	 * are in it, each the whole instruction.
	 */
	private record Candidate(int function, byte[] entry, int[] constStart, int[] constEnd) {

		boolean sameConstant(Candidate other, int i) {
			return Arrays.equals(this.entry, this.constStart[i] + 1, this.constEnd[i], other.entry,
					other.constStart[i] + 1, other.constEnd[i]);
		}

		// The constants that differ in the group, in order.
		int pushBytes(boolean[] varies) {
			int bytes = 0;
			for (int i = 0; i < varies.length; i++) {
				if (varies[i]) {
					bytes += this.constEnd[i] - this.constStart[i];
				}
			}
			return bytes;
		}

		void writePush(ByteArrayOutputStream out, boolean[] varies) {
			for (int i = 0; i < varies.length; i++) {
				if (varies[i]) {
					out.write(this.entry, this.constStart[i], this.constEnd[i] - this.constStart[i]);
				}
			}
		}

	}

	/**
	 * What a function is the same as another in: its type, its local declarations and
	 * every instruction but the integer constants' immediates.
	 */
	private static final class Shape {

		private final FuncType type;

		private final byte[] key;

		private final int hash;

		Shape(FuncType type, byte[] key) {
			this.type = type;
			this.key = key;
			this.hash = 31 * type.hashCode() + Arrays.hashCode(key);
		}

		@Override
		public boolean equals(@Nullable Object o) {
			return o instanceof Shape s && s.hash == this.hash && s.type.equals(this.type)
					&& Arrays.equals(s.key, this.key);
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

	}

	/**
	 * A group merged: the shared body, its type, and its members, each a stub (its new
	 * entry) or gone (the constants its calls push).
	 */
	private record Plan(byte[] entry, int type, List<Candidate> members, boolean[] varies, boolean[] stubbed) {
	}

	private record Keyed(Shape shape, Candidate candidate) {
	}

	/** A round's groups, with what was read off the module to find them. */
	private record Round(List<Section> sections, TypeSection types, int[] defTypes, List<byte[]> entries,
			List<List<Ref>> refs, List<byte[]> appendedTypes, List<Plan> plans) {
	}

	@SuppressWarnings("unchecked")
	private static List<Ref> refsOf(Object scanned) {
		return (List<Ref>) scanned;
	}

	// The groups that pay, or null when there is none.
	private static @Nullable Round planned(byte[] module, IntPredicate kept, int[] dispatchers, IntPredicate moved,
			int longest, int threads) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		@Nullable Section exportSec = null;
		@Nullable Section startSec = null;
		@Nullable Section globalSec = null;
		for (Section s : sections) {
			switch (s.id()) {
				// A function a table holds is called with the table's signature.
				case SEC_TABLE, SEC_ELEMENT -> {
					return null;
				}
				case SEC_TYPE -> typeSec = s;
				case SEC_FUNCTION -> functionSec = s;
				case SEC_CODE -> codeSec = s;
				case SEC_EXPORT -> exportSec = s;
				case SEC_START -> startSec = s;
				case SEC_GLOBAL -> globalSec = s;
				default -> {
				}
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return null;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypes.length) {
			return null;
		}
		int imported = WasmSections.importedFunctionCount(module);
		int total = imported + entries.size();
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections, entries);

		// named[f]: something other than a call names f, or a dispatcher calls it, so it
		// keeps its index. calls[f]: the calls of f the bodies the shake may keep make.
		boolean[] named = new boolean[total];
		int start = startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });
		mark(named, start);
		for (int f : WasmSections.exportedFunctions(exportSec)) {
			mark(named, f);
		}
		if (globalSec != null) {
			for (Ref r : WasmSections.scanGlobalSection(globalSec.payload())) {
				if (r.kind() == RefKind.FUNC) {
					mark(named, r.index());
				}
			}
		}
		int[] calls = new int[total];
		int bodies = entries.size();
		Object[] scanned = new Object[bodies];
		boolean[] reach = new boolean[bodies];
		for (int d = 0; d < bodies; d++) {
			reach[d] = reachable[d];
		}
		boolean[] dispatches = new boolean[bodies];
		for (int f : dispatchers) {
			dispatches[f - imported] = true;
		}
		WasmParallel.forEach(bodies, threads, d -> scanned[d] = WasmSections.scanBody(entries.get(d)));
		List<List<Ref>> refs = new ArrayList<>(bodies);
		for (int d = 0; d < bodies; d++) {
			refs.add(refsOf(scanned[d]));
		}
		for (int d = 0; d < bodies; d++) {
			byte[] entry = entries.get(d);
			for (Ref r : refsOf(scanned[d])) {
				if (r.kind() != RefKind.FUNC || r.index() < 0 || r.index() >= total) {
					continue;
				}
				if (!isCall(entry, r) || dispatches[d] && reach[d]) {
					named[r.index()] = true;
				}
				else if (reach[d]) {
					calls[r.index()]++;
				}
			}
		}

		// The candidates by shape, in function order. Each body is decoded and keyed on
		// its own; the shapes are grouped afterwards in ordinal order.
		Object[] keyed = new Object[bodies];
		boolean[] keptFlag = new boolean[bodies];
		for (int d = 0; d < bodies; d++) {
			keptFlag[d] = kept.test(imported + d);
		}
		WasmParallel.forEach(bodies, threads, d -> {
			int f = imported + d;
			// The start function keeps its body: a pass behind this one reads it
			// (WasmLiteralTable).
			byte[] entry = entries.get(d);
			if (!reach[d] || f == start || keptFlag[d] || entry.length > longest) {
				return;
			}
			List<Instr> code;
			try {
				code = WasmCodeModel.decode(entry, types).code();
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: the function stays as it is.
				return;
			}
			int constants = 0;
			for (Instr in : code) {
				if (isConstant(in)) {
					constants++;
				}
			}
			FuncType type = types.func(defTypes[d]);
			if (constants == 0 || forwards(code, type.params().size())) {
				return;
			}
			int[] constStart = new int[constants];
			int[] constEnd = new int[constants];
			ByteArrayOutputStream key = new UnsynchronizedByteArrayOutputStream(entry.length);
			key.write(entry, 0, code.isEmpty() ? entry.length : code.get(0).start);
			int c = 0;
			for (Instr in : code) {
				if (isConstant(in)) {
					constStart[c] = in.start;
					constEnd[c] = in.end;
					c++;
					key.write(in.op);
				}
				else {
					key.write(entry, in.start, in.end - in.start);
				}
			}
			keyed[d] = new Keyed(new Shape(type, key.toByteArray()), new Candidate(f, entry, constStart, constEnd));
		});
		Map<Shape, List<Candidate>> shapes = new LinkedHashMap<>();
		for (int d = 0; d < bodies; d++) {
			if (keyed[d] instanceof Keyed k) {
				shapes.computeIfAbsent(k.shape(), s -> new ArrayList<>()).add(k.candidate());
			}
		}

		// The module's function types, each the only one of its rec group, for the shared
		// bodies' types; one it lacks is appended.
		Map<FuncType, Integer> typeIndex = new HashMap<>();
		for (int t = types.count() - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType ft && types.groupSize()[types.groupOf()[t]] == 1) {
				typeIndex.put(ft, t);
			}
		}
		List<byte[]> appendedTypes = new ArrayList<>();
		List<Plan> plans = new ArrayList<>();
		for (Map.Entry<Shape, List<Candidate>> group : shapes.entrySet()) {
			if (group.getValue().size() < 2) {
				continue;
			}
			@Nullable Plan plan = plan(group.getKey().type, group.getValue(), types, typeIndex, appendedTypes, defTypes, imported,
					named, calls, moved, total + plans.size());
			if (plan != null) {
				plans.add(plan);
			}
		}
		return plans.isEmpty() ? null : new Round(sections, types, defTypes, entries, refs, appendedTypes, plans);
	}

	// The module with a round's groups merged, what each function made holds the body of
	// added to those made before.
	private static byte[] merged(byte[] module, Round round, List<int[]> made) {
		TypeSection types = round.types();
		int[] defTypes = round.defTypes();
		List<byte[]> entries = round.entries();
		List<Plan> plans = round.plans();
		int imported = WasmSections.importedFunctionCount(module);
		int total = imported + entries.size();

		// The stubs, and the constants each call of a function that is gone pushes.
		List<byte[]> rewritten = new ArrayList<>(entries);
		boolean[] changed = new boolean[entries.size()];
		byte[] @Nullable [] pushed = new byte[total][];
		int[] target = new int[total];
		for (int p = 0; p < plans.size(); p++) {
			Plan plan = plans.get(p);
			int shared = total + p;
			int[] members = new int[plan.members().size()];
			for (int m = 0; m < members.length; m++) {
				Candidate c = plan.members().get(m);
				members[m] = c.function();
				int params = types.func(defTypes[c.function() - imported]).params().size();
				if (plan.stubbed()[m]) {
					rewritten.set(c.function() - imported, stub(c, plan.varies(), params, shared));
					changed[c.function() - imported] = true;
				}
				else {
					ByteArrayOutputStream push = new UnsynchronizedByteArrayOutputStream();
					c.writePush(push, plan.varies());
					pushed[c.function()] = push.toByteArray();
					target[c.function()] = shared;
				}
			}
			made.add(members);
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + plans.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (Plan plan : plans) {
			WasmSections.writeU(functions, plan.type());
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, rewritten.size() + plans.size());
		for (int d = 0; d < rewritten.size(); d++) {
			byte[] entry = rewritten.get(d);
			List<Ref> found = changed[d] ? WasmSections.scanBody(entry) : round.refs().get(d);
			writeEntry(codes, redirect(entry, found, pushed, target));
		}
		for (Plan plan : plans) {
			writeEntry(codes, redirect(plan.entry(), WasmSections.scanBody(plan.entry()), pushed, target));
		}
		List<Section> rebuilt = new ArrayList<>(round.sections().size());
		for (Section s : round.sections()) {
			switch (s.id()) {
				case SEC_TYPE ->
					rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), round.appendedTypes())));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * The group's plan, or null when it does not pay. Members with the same constants are
	 * the same function, which the duplicate-body fold behind this pass leaves once
	 * ({@link WasmBodyFolder}): each such set is counted once, and is a stub or gone as
	 * one -- a stub where one of them is named, or where that is fewer bytes than the
	 * calls of all of them pushing their constants. The sets whose stub or calls are
	 * fewer bytes than their body join, while two or more of them remain. The body of a
	 * function to be moved into its caller is without its locals' count, its end and its
	 * call there.
	 * @param shared the index the shared body takes
	 */
	private static @Nullable Plan plan(FuncType type, List<Candidate> group, TypeSection types,
			Map<FuncType, Integer> typeIndex, List<byte[]> appendedTypes, int[] defTypes, int imported, boolean[] named,
			int[] calls, IntPredicate moved, int shared) {
		Map<java.nio.ByteBuffer, List<Candidate>> sets = new LinkedHashMap<>();
		for (Candidate c : group) {
			sets.computeIfAbsent(java.nio.ByteBuffer.wrap(c.entry()), e -> new ArrayList<>()).add(c);
		}
		List<List<Candidate>> chosen = new ArrayList<>(sets.values());
		int params = type.params().size();
		while (true) {
			if (chosen.size() < 2) {
				return null;
			}
			Candidate first = chosen.get(0).get(0);
			int constants = first.constStart().length;
			boolean[] varies = new boolean[constants];
			List<ValType> sharedParams = new ArrayList<>(type.params());
			for (int i = 0; i < constants; i++) {
				for (List<Candidate> set : chosen) {
					if (!set.get(0).sameConstant(first, i)) {
						varies[i] = true;
						sharedParams.add(first.entry()[first.constStart()[i]] == 0x41 ? ValType.I32 : ValType.I64);
						break;
					}
				}
			}
			int added = sharedParams.size() - params;
			if (sharedParams.size() > MAX_PARAMS) {
				return null;
			}
			List<List<Candidate>> paying = new ArrayList<>(chosen.size());
			List<Boolean> stubs = new ArrayList<>(chosen.size());
			int saved = 0;
			for (List<Candidate> set : chosen) {
				Candidate c = set.get(0);
				int typeBytes = sizeU(defTypes[c.function() - imported]);
				int whole = moved.test(c.function()) && !named[c.function()] ? c.entry().length - 2 - 1 - CALLEE_BYTES
						: c.entry().length + sizeU(c.entry().length) + typeBytes;
				int push = c.pushBytes(varies);
				int stubLength = 1 + localGetsBytes(params) + push + 1 + CALLEE_BYTES + 1;
				int stub = stubLength + sizeU(stubLength) + typeBytes;
				long pushes = 0;
				for (Candidate m : set) {
					pushes = named[m.function()] ? Long.MAX_VALUE / 2 : pushes + (long) calls[m.function()] * push;
				}
				long cost = Math.min(stub, pushes);
				if (cost < whole) {
					paying.add(set);
					stubs.add(stub <= pushes);
					saved += whole - (int) cost;
				}
			}
			if (paying.size() < chosen.size()) {
				chosen = paying;
				continue;
			}
			FuncType sharedType = new FuncType(List.copyOf(sharedParams), type.results());
			Integer known = typeIndex.get(sharedType);
			int typeCost = 0;
			if (known == null) {
				known = types.count() + appendedTypes.size();
				typeCost = WasmCodeModel.encodeFuncType(sharedType).length;
			}
			byte[] entry = sharedEntry(first, varies, params, added, types);
			int cost = entry.length + sizeU(entry.length) + sizeU(known) + typeCost;
			if (saved - cost < MIN_SAVING) {
				return null;
			}
			if (typeCost > 0) {
				typeIndex.put(sharedType, known);
				appendedTypes.add(WasmCodeModel.encodeFuncType(sharedType));
			}
			// The members set by set: the first is the one whose body the shared one is.
			List<Candidate> members = new ArrayList<>();
			List<Boolean> stubbed = new ArrayList<>();
			for (int i = 0; i < chosen.size(); i++) {
				for (Candidate m : chosen.get(i)) {
					members.add(m);
					stubbed.add(stubs.get(i));
				}
			}
			boolean[] stubFlags = new boolean[members.size()];
			for (int m = 0; m < stubFlags.length; m++) {
				stubFlags[m] = stubbed.get(m);
			}
			return new Plan(entry, known, members, varies, stubFlags);
		}
	}

	// The shared body: the member's entry with each constant that differs a read of the
	// parameter behind the function's own, its locals numbered past those.
	private static byte[] sharedEntry(Candidate c, boolean[] varies, int params, int added, TypeSection types) {
		byte[] entry = c.entry();
		List<Instr> code = WasmCodeModel.decode(entry, types).code();
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 8);
		out.write(entry, 0, code.isEmpty() ? entry.length : code.get(0).start);
		int constant = 0;
		int param = params;
		for (Instr in : code) {
			if (isConstant(in)) {
				if (varies[constant]) {
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, param++);
				}
				else {
					out.write(entry, in.start, in.end - in.start);
				}
				constant++;
			}
			else if ((in.op == 0x20 || in.op == 0x21 || in.op == 0x22) && in.a >= params) {
				out.write(in.op);
				WasmSections.writeU(out, (int) in.a + added);
			}
			else {
				out.write(entry, in.start, in.end - in.start);
			}
		}
		return out.toByteArray();
	}

	// A member's stub: its parameters and its constants on to the shared body.
	private static byte[] stub(Candidate c, boolean[] varies, int params, int shared) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(0); // no locals
		for (int p = 0; p < params; p++) {
			out.write(Instruction.GET_LOCAL);
			WasmSections.writeU(out, p);
		}
		c.writePush(out, varies);
		out.write(Instruction.RETURN_CALL);
		WasmSections.writeU(out, shared);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	// The entry with every call of a function that is gone pushing its constants and
	// calling the shared body instead.
	private static byte[] redirect(byte[] entry, List<Ref> refs, byte[] @Nullable [] pushed, int[] target) {
		@Nullable ByteArrayOutputStream out = null;
		int copied = 0;
		for (Ref r : refs) {
			if (r.kind() != RefKind.FUNC || r.index() < 0 || r.index() >= pushed.length) {
				continue;
			}
			byte @Nullable [] push = pushed[r.index()];
			if (push == null) {
				continue;
			}
			if (out == null) {
				out = new UnsynchronizedByteArrayOutputStream(entry.length + 16);
			}
			int opcode = r.start() - 1;
			out.write(entry, copied, opcode - copied);
			out.write(push, 0, push.length);
			out.write(entry[opcode]);
			WasmSections.writeU(out, target[r.index()]);
			copied = r.end();
		}
		if (out == null) {
			return entry;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	private static void writeEntry(ByteArrayOutputStream codes, byte[] entry) {
		WasmSections.writeU(codes, entry.length);
		WasmSections.writeRaw(codes, entry);
	}

	/**
	 * Whether a body only passes its parameters, in order, and constants on to one call:
	 * a stub of this pass's, or one like it. Merged, such functions would be a hop to a
	 * hop; their calls are the callee's with the constants pushed, an inliner's to make.
	 */
	private static boolean forwards(List<Instr> code, int params) {
		int i = 0;
		while (i < params && i < code.size() && code.get(i).op == Instruction.GET_LOCAL && code.get(i).a == i) {
			i++;
		}
		if (i < params) {
			return false;
		}
		while (i < code.size() && isConstant(code.get(i))) {
			i++;
		}
		if (i >= code.size() || (code.get(i).op != Instruction.CALL && code.get(i).op != Instruction.RETURN_CALL)) {
			return false;
		}
		i++;
		if (i < code.size() && code.get(i).op == Instruction.RETURN) {
			i++;
		}
		return i == code.size() - 1 && code.get(i).op == Instruction.END;
	}

	// A call or a tail call names the function at r; a ref.func does not call it.
	private static boolean isCall(byte[] entry, Ref r) {
		int op = entry[r.start() - 1] & 0xff;
		return op == 0x10 || op == 0x12;
	}

	private static boolean isConstant(Instr in) {
		return in.op == 0x41 || in.op == 0x42;
	}

	private static void mark(boolean[] named, int f) {
		if (f >= 0 && f < named.length) {
			named[f] = true;
		}
	}

	private static int localGetsBytes(int params) {
		int bytes = 0;
		for (int p = 0; p < params; p++) {
			bytes += 1 + sizeU(p);
		}
		return bytes;
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

}
