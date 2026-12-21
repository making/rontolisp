package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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
 * Functions the same but for the functions they call as one body taking those callees as
 * {@code funcref} parameters. Two or more defined functions of one type whose code
 * entries differ in nothing but the callee immediates of some {@code call} /
 * {@code return_call} instructions share a function appended for them: the body calls the
 * callee a parameter holds with {@code call_ref} (or {@code return_call_ref}), the locals
 * numbered past the added parameters. Each such callee is declared in a declarative
 * element segment so {@code ref.func} may name it.
 * <p>
 * Each member is then whichever is fewer bytes: a stub passing its parameters and
 * {@code ref.func} of its callees on to the shared body by a {@code return_call}, or
 * nothing, every call of it pushing its callees' {@code ref.func}s and calling the shared
 * body -- only for a function nothing but a call names (no export, start or
 * {@code ref.func}). A function that appears as a varying callee stays (a stub, or
 * untouched when not a member): a call of a dropped member pushes its own callees'
 * references, which must name live functions. Members with the same callees are one
 * function to the duplicate-body fold behind this pass ({@link WasmBodyFolder}), so they
 * are counted, stubbed or dropped as one; callees that fold make one callee, so the
 * members calling them count as the same callees too. A group is merged with the members
 * that pay, where they save more than the shared body, its type cost and the runs the
 * outliner would share over those bodies (charged {@code 1 + 1/(k-1)} times for k
 * distinct bodies: its later rounds share the calls of the functions it made, the most
 * for a pair).
 * <p>
 * Sound as folding identical bodies is: a direct call and a {@code call_ref} of a
 * {@code ref.func} of the same callee run the same function, and a parameter holds the
 * function the constant instruction named. The pass appends functions and renumbers none;
 * a function no call names any more is the tree shaker's to drop, and the declarative
 * element segment (which nothing executes) has its entries rewritten and the ones naming
 * dropped functions dropped. A function no call names but a {@code ref.func} does is not
 * gone: {@code ref.func} is an edge the shake follows.
 */
public final class WasmCalleeParams {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA_COUNT = 12;

	/**
	 * The fewest bytes a group of two bodies is counted to save to be merged: below it
	 * the changes after this pass (the outliner's later rounds, a type index the
	 * outliner's types push past 127) can turn the saving into a loss -- a pair counted
	 * at 13 B made `httpbin-tiny-routes` 53 B larger.
	 */
	private static final int MIN_SAVING_PAIR = 16;

	/**
	 * The fewest bytes a group of more bodies is counted to save, per member: groups of 8
	 * and 24 counted at 1 and 5 B made `httpbin-ningle` 126 and 13 B larger.
	 */
	private static final int MIN_SAVING_PER_MEMBER = 1;

	/**
	 * The most parameters a shared body takes: node 24 and wasmtime refuse a function
	 * type of more.
	 */
	private static final int MAX_PARAMS = 1000;

	private WasmCalleeParams() {
	}

	/**
	 * The merged module, and what each function it appended was made from.
	 *
	 * @param module the module
	 * @param members for the {@code i}-th function appended -- index {@code n + i}, where
	 * {@code n} is the number of functions of the module received -- the functions it
	 * holds the body of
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
		return merge(module, kept, List.of());
	}

	/**
	 * Merges every group the rules above pay for, with the shake's host-cell hooks
	 * excluded from the roots as the shake excludes them.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param kept the functions that stay as they are, by index (one this pass appends is
	 * never asked about)
	 * @param hostCellHooks the exports the shake may drop, so a function reachable only
	 * through one is no candidate
	 * @return the merged module, the input itself when no group pays
	 */
	public static Merged merge(byte[] module, IntPredicate kept, List<WasmTreeShaker.HostCellHook> hostCellHooks) {
		return merge(module, kept, hostCellHooks, WasmParallel.threads());
	}

	/**
	 * Merges as above, spreading the per-function scans over {@code threads} threads: the
	 * answer is the same whatever the count.
	 * @param module the module
	 * @param kept the functions that stay as they are
	 * @param hostCellHooks the exports the shake may drop
	 * @param threads the threads the per-function work may use
	 * @return the merged module
	 */
	static Merged merge(byte[] module, IntPredicate kept, List<WasmTreeShaker.HostCellHook> hostCellHooks,
			int threads) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section importSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		@Nullable Section exportSec = null;
		@Nullable Section startSec = null;
		@Nullable Section globalSec = null;
		@Nullable Section elementSec = null;
		for (Section s : sections) {
			switch (s.id()) {
				// A function a table holds is called with the table's signature.
				case SEC_TABLE -> {
					return new Merged(module, new int[0][]);
				}
				case SEC_TYPE -> typeSec = s;
				case SEC_IMPORT -> importSec = s;
				case SEC_FUNCTION -> functionSec = s;
				case SEC_CODE -> codeSec = s;
				case SEC_EXPORT -> exportSec = s;
				case SEC_START -> startSec = s;
				case SEC_GLOBAL -> globalSec = s;
				case SEC_ELEMENT -> elementSec = s;
				default -> {
				}
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return new Merged(module, new int[0][]);
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypes.length) {
			return new Merged(module, new int[0][]);
		}
		int imported = WasmSections.importedFunctionCount(module);
		int total = imported + entries.size();
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections, entries, hostCellHooks);
		String[] typeKeys = WasmBodyFolder.typeEquivalenceKeys(typeSec.payload());
		// Imported functions' declared type indices, in import order.
		int[] importTypes = new int[imported];
		if (importSec != null) {
			int n = 0;
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_FUNC) {
					importTypes[n++] = e.refs().get(0).index();
				}
			}
		}

		// named[f]: something other than a call names f, so f keeps its index and body
		// (or a stub). calls[f]: the calls of f the bodies the shake may keep make.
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
		int[] existingElementFuncs = elementSec == null ? new int[0]
				: WasmSections.scanDeclarativeElementSection(elementSec.payload());
		for (int f : existingElementFuncs) {
			mark(named, f);
		}
		int[] calls = new int[total];
		int bodies = entries.size();
		Object[] scanned = new Object[bodies];
		boolean[] reach = new boolean[bodies];
		for (int d = 0; d < bodies; d++) {
			reach[d] = reachable[d];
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
				if (!isCall(entry, r)) {
					mark(named, r.index());
				}
				else if (reach[d]) {
					calls[r.index()]++;
				}
			}
		}

		// The callees the shake's fold makes one function are one callee here
		// (.kb/optimize-dead-code-elimination.md, "Functions the same but for their
		// callees, one body", what the count misses).
		int[] canonical = canonicalFunctions(module, total, imported, reach);

		// The candidates by shape, in function order. Each body is decoded and keyed on
		// its own; the shapes are grouped afterwards in ordinal order.
		Object[] keyed = new Object[bodies];
		boolean[] keptFlag = new boolean[bodies];
		for (int d = 0; d < bodies; d++) {
			keptFlag[d] = kept.test(imported + d);
		}
		WasmParallel.forEach(bodies, threads, d -> {
			int f = imported + d;
			if (!reach[d] || f == start || keptFlag[d]) {
				return;
			}
			byte[] entry = entries.get(d);
			List<Instr> code;
			try {
				code = WasmCodeModel.decode(entry, types).code();
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: the function stays as it is.
				return;
			}
			int callCount = 0;
			for (Instr in : code) {
				if (isCallOp(in.op)) {
					callCount++;
				}
			}
			if (callCount == 0) {
				return;
			}
			int[] callStart = new int[callCount];
			int[] callEnd = new int[callCount];
			int[] callOp = new int[callCount];
			int[] callees = new int[callCount];
			int c = 0;
			boolean renamed = false;
			ByteArrayOutputStream key = new UnsynchronizedByteArrayOutputStream(entry.length);
			key.write(entry, 0, code.isEmpty() ? entry.length : code.get(0).start);
			for (Instr in : code) {
				if (isCallOp(in.op)) {
					callStart[c] = in.start;
					callEnd[c] = in.end;
					callOp[c] = in.op;
					int callee = (int) in.a;
					callees[c] = callee >= 0 && callee < total ? canonical[callee] : callee;
					renamed |= callees[c] != callee;
					c++;
					key.write(in.op);
					key.write(0x00);
				}
				else {
					key.write(entry, in.start, in.end - in.start);
				}
			}
			FuncType type = types.func(defTypes[d]);
			keyed[d] = new Keyed(new Shape(type, key.toByteArray()),
					new Candidate(f, d, renamed ? renameCallees(entry, code, callees) : entry, type, defTypes[d],
							callStart, callEnd, callOp, callees));
		});
		Map<Shape, List<Candidate>> shapes = new LinkedHashMap<>();
		for (int d = 0; d < bodies; d++) {
			if (keyed[d] instanceof Keyed k) {
				shapes.computeIfAbsent(k.shape(), s -> new ArrayList<>()).add(k.candidate());
			}
		}

		// What the outliner would save over the candidate bodies the merge replaces,
		// the outliner running after the shake: the runs it would share across them are
		// bytes this pass does not win. Its later rounds share the calls of the functions
		// it made over the same bodies, so a group pays more than that estimate: a pair
		// twice, k distinct bodies 1 + 1/(k-1) times
		// (.kb/optimize-dead-code-elimination.md, "Functions the same but for their
		// callees, one body").
		BitSet candidateFunctions = new BitSet(total);
		boolean anyGroup = false;
		for (List<Candidate> group : shapes.values()) {
			anyGroup |= group.size() >= 2;
			for (Candidate c : group) {
				candidateFunctions.set(c.function());
			}
		}
		int[] outlinerSaving = anyGroup
				? WasmOutliner.savingByFunction(module, f -> f >= 0 && f < total && candidateFunctions.get(f), threads)
				: new int[total];
		// The plans, with every function a plan's callees name kept (it must exist for
		// the ref.func the plan emits to name it).
		List<Plan> plans = new ArrayList<>();
		List<byte[]> appendedTypes = new ArrayList<>();
		Map<FuncType, Integer> typeIndex = existingTypeIndex(types);
		while (true) {
			plans.clear();
			appendedTypes.clear();
			typeIndex = existingTypeIndex(types);
			Set<Integer> declaredSoFar = new HashSet<>();
			boolean anyDeclared = existingElementFuncs.length > 0;
			for (int f : existingElementFuncs) {
				declaredSoFar.add(f);
			}
			for (Map.Entry<Shape, List<Candidate>> group : shapes.entrySet()) {
				if (group.getValue().size() < 2) {
					continue;
				}
				@Nullable Plan plan = plan(group.getValue(), types, typeIndex, appendedTypes, defTypes, imported, importTypes,
						typeKeys, named, calls, total + plans.size(), declaredSoFar, anyDeclared, outlinerSaving);
				if (plan != null) {
					if (plan.newType != null) {
						typeIndex.put(plan.sharedType, plan.sharedTypeIndex);
						appendedTypes.add(plan.newType);
					}
					plans.add(plan);
					anyDeclared = true;
					for (Candidate c : plan.members) {
						for (int si = 0; si < plan.sites; si++) {
							if (plan.varies[si]) {
								declaredSoFar.add(c.callees()[si]);
							}
						}
					}
				}
			}
			BitSet referenced = new BitSet(total);
			for (Plan plan : plans) {
				for (int si = 0; si < plan.sites; si++) {
					if (plan.varies[si]) {
						for (int callee : plan.calleesOfSite.get(si)) {
							referenced.set(callee);
						}
					}
				}
			}
			boolean changed = false;
			for (Plan plan : plans) {
				for (int m = 0; m < plan.members.size(); m++) {
					int f = plan.members.get(m).function();
					if (!plan.stubbed[m] && referenced.get(f) && !named[f]) {
						named[f] = true;
						changed = true;
					}
				}
			}
			if (!changed) {
				break;
			}
		}
		if (plans.isEmpty()) {
			return new Merged(module, new int[0][]);
		}
		// The stubs, and the callees each call of a function that is gone pushes.
		List<byte[]> rewritten = new ArrayList<>(entries);
		boolean[] changed = new boolean[entries.size()];
		byte[] @Nullable [] pushed = new byte[total][];
		int[] target = new int[total];
		Set<Integer> declared = new TreeSet<>();
		for (int f : existingElementFuncs) {
			declared.add(f);
		}
		for (int p = 0; p < plans.size(); p++) {
			Plan plan = plans.get(p);
			int shared = total + p;
			for (int m = 0; m < plan.members.size(); m++) {
				Candidate c = plan.members.get(m);
				int params = c.type().params().size();
				if (plan.stubbed[m]) {
					rewritten.set(c.defined(), stub(c, plan, params, shared));
					changed[c.defined()] = true;
				}
				else {
					pushed[c.function()] = push(plan, c);
					target[c.function()] = shared;
				}
				for (int si = 0; si < plan.sites; si++) {
					if (plan.varies[si]) {
						declared.add(c.callees()[si]);
					}
				}
			}
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + plans.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (Plan plan : plans) {
			WasmSections.writeU(functions, plan.sharedTypeIndex);
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, rewritten.size() + plans.size());
		for (int d = 0; d < rewritten.size(); d++) {
			byte[] entry = rewritten.get(d);
			List<Ref> found = changed[d] ? WasmSections.scanBody(entry) : refs.get(d);
			writeEntry(codes, redirect(entry, found, pushed, target));
		}
		for (Plan plan : plans) {
			writeEntry(codes, redirect(plan.entry, WasmSections.scanBody(plan.entry), pushed, target));
		}
		int[] declaredArray = new int[declared.size()];
		int di = 0;
		for (int f : declared) {
			declaredArray[di++] = f;
		}
		byte[] elementPayload = WasmSections.declarativeElementPayload(declaredArray);
		List<Section> rebuilt = new ArrayList<>(sections.size() + 1);
		boolean elementWritten = false;
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE ->
					rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), appendedTypes)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> {
					if (!elementWritten && elementPayload.length > 1) {
						rebuilt.add(new Section(SEC_ELEMENT, elementPayload));
						elementWritten = true;
					}
					rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				}
				case SEC_ELEMENT -> rebuilt.add(new Section(SEC_ELEMENT, elementPayload));
				default -> rebuilt.add(s);
			}
		}
		int[][] members = new int[plans.size()][];
		for (int p = 0; p < plans.size(); p++) {
			Plan plan = plans.get(p);
			members[p] = new int[plan.members.size()];
			for (int m = 0; m < members[p].length; m++) {
				members[p][m] = plan.members.get(m).function();
			}
		}
		byte[] result = WasmSections.assemble(rebuilt);
		return new Merged(result, members);
	}

	private static Map<FuncType, Integer> existingTypeIndex(TypeSection types) {
		Map<FuncType, Integer> typeIndex = new HashMap<>();
		for (int t = types.count() - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType ft && types.groupSize()[types.groupOf()[t]] == 1) {
				typeIndex.put(ft, t);
			}
		}
		return typeIndex;
	}

	/**
	 * A function that may join a group: its code entry, its type and its call sites (the
	 * opcode and callee of each, in body order).
	 */
	private record Keyed(Shape shape, Candidate candidate) {
	}

	@SuppressWarnings("unchecked")
	private static List<Ref> refsOf(Object refs) {
		return (List<Ref>) refs;
	}

	private record Candidate(int function, int defined, byte[] entry, FuncType type, int defTypeIdx, int[] callStart,
			int[] callEnd, int[] callOp, int[] callees) {
	}

	/**
	 * What a function is the same as another in: its type, and every instruction but the
	 * callees of the call sites.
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
	 * A group's shared body as it is planned: the entry, the type index for its
	 * signature, and the members (each a stub or gone).
	 */
	private static final class Plan {

		final byte[] entry;

		final FuncType sharedType;

		final int sharedTypeIndex;

		final byte @Nullable [] newType;

		final List<Candidate> members;

		final boolean[] stubbed;

		final boolean[] varies;

		final int sites;

		final List<int[]> calleesOfSite;

		Plan(byte[] entry, FuncType sharedType, int sharedTypeIndex, byte @Nullable [] newType, List<Candidate> members,
				boolean[] stubbed, boolean[] varies, int sites, List<int[]> calleesOfSite) {
			this.entry = entry;
			this.sharedType = sharedType;
			this.sharedTypeIndex = sharedTypeIndex;
			this.newType = newType;
			this.members = members;
			this.stubbed = stubbed;
			this.varies = varies;
			this.sites = sites;
			this.calleesOfSite = calleesOfSite;
		}

	}

	private static @Nullable Plan plan(List<Candidate> group, TypeSection types, Map<FuncType, Integer> typeIndex,
			List<byte[]> appendedTypes, int[] defTypes, int imported, int[] importTypes, String[] typeKeys,
			boolean[] named, int[] calls, int shared, Set<Integer> declaredSoFar, boolean anyDeclared,
			int[] outlinerSaving) {
		Map<ByteBuffer, List<Candidate>> setsMap = new LinkedHashMap<>();
		for (Candidate c : group) {
			setsMap.computeIfAbsent(ByteBuffer.wrap(c.entry()), e -> new ArrayList<>()).add(c);
		}
		List<List<Candidate>> sets = new ArrayList<>(setsMap.values());
		while (true) {
			if (sets.size() < 2) {
				return null;
			}
			Candidate first = sets.get(0).get(0);
			int sites = first.callees().length;
			boolean[] varies = new boolean[sites];
			boolean anyVaries = false;
			for (int si = 0; si < sites; si++) {
				for (List<Candidate> set : sets) {
					Candidate c = set.get(0);
					if (c.callees()[si] != first.callees()[si]) {
						varies[si] = true;
						anyVaries = true;
						break;
					}
				}
			}
			if (!anyVaries) {
				return null;
			}
			int params = first.type().params().size();
			List<ValType> sharedParams = new ArrayList<>(first.type().params());
			int[] callRefTypeIdx = new int[sites];
			List<int[]> calleesOfSite = new ArrayList<>(sites);
			for (int si = 0; si < sites; si++) {
				int[] callees = new int[sets.size()];
				for (int k = 0; k < sets.size(); k++) {
					callees[k] = sets.get(k).get(0).callees()[si];
				}
				calleesOfSite.add(callees);
				if (!varies[si]) {
					continue;
				}
				String typeKey = calleeTypeKey(first.callees()[si], imported, importTypes, defTypes, typeKeys);
				if (typeKey == null) {
					return null;
				}
				for (List<Candidate> set : sets) {
					String other = calleeTypeKey(set.get(0).callees()[si], imported, importTypes, defTypes, typeKeys);
					if (other == null || !typeKey.equals(other)) {
						// A call_ref needs one type for the site; callees of different
						// signatures are left alone.
						return null;
					}
				}
				int ti = calleeTypeIndex(first.callees()[si], imported, importTypes, defTypes);
				callRefTypeIdx[si] = ti;
				sharedParams.add(new ValType(0x63, ti, true));
			}
			if (sharedParams.size() > MAX_PARAMS) {
				return null;
			}
			int added = sharedParams.size() - params;
			FuncType sharedType = new FuncType(List.copyOf(sharedParams), first.type().results());
			Integer known = typeIndex.get(sharedType);
			int sharedTypeIndex = known != null ? known : types.count() + appendedTypes.size();
			int typeCost = known != null ? 0 : WasmCodeModel.encodeFuncType(sharedType).length;
			byte[] sharedEntry = sharedEntry(first, varies, callRefTypeIdx, params, added, types);
			// The declarative element segment is added once; each new callee it names
			// costs its own index entry and the header the first one pays.
			int elementCost = anyDeclared ? 0 : 4;
			Set<Integer> newlyDeclared = new HashSet<>();
			for (int si = 0; si < sites; si++) {
				if (!varies[si]) {
					continue;
				}
				for (List<Candidate> set : sets) {
					int callee = set.get(0).callees()[si];
					if (!declaredSoFar.contains(callee) && newlyDeclared.add(callee)) {
						elementCost += 1 + sizeU(callee);
					}
				}
			}
			int sharedCost = sharedEntry.length + sizeU(sharedEntry.length) + sizeU(sharedTypeIndex) + typeCost
					+ elementCost;
			List<List<Candidate>> paying = new ArrayList<>(sets.size());
			List<Boolean> stubbed = new ArrayList<>(sets.size());
			int saved = 0;
			for (List<Candidate> set : sets) {
				Candidate c = set.get(0);
				int typeBytes = sizeU(c.defTypeIdx());
				int whole = c.entry().length + sizeU(c.entry().length) + typeBytes;
				int pushBytes = 0;
				for (int si = 0; si < sites; si++) {
					if (varies[si]) {
						pushBytes += 1 + sizeU(c.callees()[si]);
					}
				}
				int stubLength = 1 + localGetsBytes(params) + pushBytes + 1 + sizeU(shared) + 1;
				int stubCost = stubLength + sizeU(stubLength) + typeBytes;
				long pushes = 0;
				// The call's operand changes from the member's index to the shared
				// body's; only a growth is counted.
				int targetDelta = Math.max(0, sizeU(shared) - sizeU(c.function()));
				for (Candidate m : set) {
					pushes = named[m.function()] ? Long.MAX_VALUE / 2
							: pushes + (long) calls[m.function()] * (pushBytes + targetDelta);
				}
				long cost = Math.min(stubCost, pushes);
				if (cost < whole) {
					paying.add(set);
					stubbed.add(stubCost <= pushes);
					saved += whole - (int) cost;
				}
			}
			if (paying.size() < sets.size()) {
				sets = paying;
				continue;
			}
			int sharedWithOutliner = 0;
			int memberCount = 0;
			for (List<Candidate> set : sets) {
				memberCount += set.size();
				for (Candidate m : set) {
					sharedWithOutliner += outlinerSaving[m.function()];
				}
			}
			long charged = (long) sharedWithOutliner * (100 + 100 / (sets.size() - 1)) / 100;
			long floor = sets.size() == 2 ? MIN_SAVING_PAIR : (long) MIN_SAVING_PER_MEMBER * memberCount;
			if ((long) saved - sharedCost - charged < floor) {
				return null;
			}
			List<Candidate> members = new ArrayList<>();
			List<Boolean> stubFlags = new ArrayList<>();
			for (int i = 0; i < sets.size(); i++) {
				for (Candidate m : sets.get(i)) {
					members.add(m);
					stubFlags.add(stubbed.get(i));
				}
			}
			boolean[] stubArray = new boolean[members.size()];
			for (int m = 0; m < stubArray.length; m++) {
				stubArray[m] = stubFlags.get(m);
			}
			byte @Nullable [] encoded = known == null ? WasmCodeModel.encodeFuncType(sharedType) : null;
			return new Plan(sharedEntry, sharedType, sharedTypeIndex, encoded, members, stubArray, varies, sites,
					calleesOfSite);
		}
	}

	// Each function's canonical callee: the first reachable function (or import) the
	// fold of identical bodies makes it one with, itself when none.
	private static int[] canonicalFunctions(byte[] module, int total, int imported, boolean[] reach) {
		int[] canonical = new int[total];
		for (int f = 0; f < total; f++) {
			canonical[f] = f;
		}
		WasmBodyFolder.@Nullable Fold fold = WasmBodyFolder.fold(module);
		if (fold == null) {
			return canonical;
		}
		int[] remap = fold.remap();
		Map<Integer, Integer> first = new HashMap<>();
		for (int f = 0; f < total; f++) {
			if (f < imported || reach[f - imported]) {
				first.putIfAbsent(remap[f], f);
			}
		}
		for (int f = 0; f < total; f++) {
			canonical[f] = first.getOrDefault(remap[f], f);
		}
		return canonical;
	}

	// The entry with each call naming the callee given for it, in order.
	private static byte[] renameCallees(byte[] entry, List<Instr> code, int[] callees) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		out.write(entry, 0, code.get(0).start);
		int c = 0;
		for (Instr in : code) {
			if (isCallOp(in.op)) {
				out.write(in.op);
				WasmSections.writeU(out, callees[c++]);
			}
			else {
				out.write(entry, in.start, in.end - in.start);
			}
		}
		return out.toByteArray();
	}

	private static @Nullable String calleeTypeKey(int f, int imported, int[] importTypes, int[] defTypes,
			String[] typeKeys) {
		int ti = calleeTypeIndex(f, imported, importTypes, defTypes);
		return ti < 0 || ti >= typeKeys.length ? null : typeKeys[ti];
	}

	private static int calleeTypeIndex(int f, int imported, int[] importTypes, int[] defTypes) {
		if (f < 0) {
			return -1;
		}
		if (f < imported) {
			return importTypes[f];
		}
		int d = f - imported;
		return d < defTypes.length ? defTypes[d] : -1;
	}

	// The shared body: the member's entry with each varying call the pushed callee
	// parameter and a call_ref, its locals numbered past the parameters added.
	private static byte[] sharedEntry(Candidate c, boolean[] varies, int[] callRefTypeIdx, int params, int added,
			TypeSection types) {
		byte[] entry = c.entry();
		List<Instr> code = WasmCodeModel.decode(entry, types).code();
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 8);
		out.write(entry, 0, code.isEmpty() ? entry.length : code.get(0).start);
		int site = 0;
		int varyingOrdinal = 0;
		for (Instr in : code) {
			if (isCallOp(in.op)) {
				if (varies[site]) {
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, params + varyingOrdinal);
					varyingOrdinal++;
					out.write(in.op == Instruction.CALL ? Instruction.CALL_REF : Instruction.RETURN_CALL_REF);
					WasmSections.writeU(out, callRefTypeIdx[site]);
				}
				else {
					out.write(entry, in.start, in.end - in.start);
				}
				site++;
			}
			else if ((in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL
					|| in.op == Instruction.TEE_LOCAL) && in.a >= params) {
				out.write(in.op);
				WasmSections.writeU(out, (int) in.a + added);
			}
			else {
				out.write(entry, in.start, in.end - in.start);
			}
		}
		return out.toByteArray();
	}

	// A member's stub: its parameters and its callees' references on to the shared body.
	private static byte[] stub(Candidate c, Plan plan, int params, int shared) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(0); // no locals
		for (int p = 0; p < params; p++) {
			out.write(Instruction.GET_LOCAL);
			WasmSections.writeU(out, p);
		}
		for (int si = 0; si < plan.sites; si++) {
			if (plan.varies[si]) {
				out.write(Instruction.REF_FUNC);
				WasmSections.writeU(out, c.callees()[si]);
			}
		}
		out.write(Instruction.RETURN_CALL);
		WasmSections.writeU(out, shared);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	// What every call of a dropped member pushes before calling the shared body.
	private static byte[] push(Plan plan, Candidate c) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		for (int si = 0; si < plan.sites; si++) {
			if (plan.varies[si]) {
				out.write(Instruction.REF_FUNC);
				WasmSections.writeU(out, c.callees()[si]);
			}
		}
		return out.toByteArray();
	}

	// The entry with every call of a function that is gone pushing its callees'
	// references and calling the shared body instead.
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
			int opcode = r.start() - 1;
			int op = entry[opcode] & 0xff;
			if (op != Instruction.CALL && op != Instruction.RETURN_CALL) {
				continue;
			}
			if (out == null) {
				out = new UnsynchronizedByteArrayOutputStream(entry.length + 16);
			}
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

	private static boolean isCallOp(int op) {
		return op == Instruction.CALL || op == Instruction.RETURN_CALL;
	}

	private static boolean isCall(byte[] entry, Ref r) {
		int op = entry[r.start() - 1] & 0xff;
		return isCallOp(op);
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
