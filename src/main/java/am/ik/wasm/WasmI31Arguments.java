package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 * Lets the calls that box a function's last argument -- a {@code ref.i31} the instruction
 * before the call -- pass the {@code i32} itself, the box made where the callee reads the
 * parameter. A function every call of which boxes it, and which nothing but a call names,
 * takes an {@code i32} there itself; for any other the boxed calls call an appended copy
 * of it that does; where a copy does not pay, and a hop is allowed, they call an appended
 * stub that passes its parameters on, the last boxed, in a {@code return_call} of it. A
 * {@code ref.i31} has no identity ({@code ref.eq} compares the {@code i32} it holds), so
 * where the box is made changes nothing a program sees.
 *
 * <p>
 * Each callee is changed only where the bytes it saves -- two a call -- pay for its new
 * type and its copy or stub, or for the boxes its reads take; a parameter the body writes
 * is left as it is. The start function's calls stay as they are, and a body the code
 * model cannot decode keeps its calls (and its callees their parameters). A pass over a
 * finished module: what it appends takes an index its calls have not earned until the
 * indices are ordered again ({@link WasmIndexOrder}).
 */
public final class WasmI31Arguments {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	/**
	 * The fewest bytes a callee's change is counted to save to be made: below it the
	 * counts are within what the indices' lengths after this pass move them by.
	 */
	private static final int MIN_SAVING = 8;

	private WasmI31Arguments() {
	}

	/**
	 * Moves the boxes that pay into their callees.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param hop the callees whose boxed calls may go through a stub, a call more each
	 * @return the module, the input itself when no callee pays
	 */
	public static byte[] unbox(byte[] module, IntPredicate hop) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		@Nullable Section startSec = null;
		@Nullable Section exportSec = null;
		@Nullable Section globalSec = null;
		boolean tables = false;
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE -> typeSec = s;
				case SEC_FUNCTION -> functionSec = s;
				case SEC_CODE -> codeSec = s;
				case SEC_START -> startSec = s;
				case SEC_EXPORT -> exportSec = s;
				case SEC_GLOBAL -> globalSec = s;
				// A function a table holds is called with the table's signature. A
				// declarative element segment holds no table; the functions its
				// ref.func sites name are marked named below, so their signatures stay.
				case SEC_TABLE -> tables = true;
				default -> {
				}
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypes.length) {
			return module;
		}
		int imported = WasmSections.importedFunctionCount(module);
		int total = imported + entries.size();
		int start = startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });

		// named[f]: something other than a call names f, so its type stays. calls[f]: its
		// calls. boxed[f]: those of them this pass rewrites.
		boolean[] named = new boolean[total];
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
		int[] boxed = new int[total];
		// Each body is scanned and decoded on its own; the references, sites and counts
		// are gathered in ordinal order.
		int bodyCount = entries.size();
		Object[] scannedRefs = new Object[bodyCount];
		Object[] scannedSites = new Object[bodyCount];
		WasmParallel.forEach(bodyCount, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			scannedRefs[d] = WasmSections.scanFinishedBody(entry);
			if (imported + d == start || !mayBox(entry)) {
				return;
			}
			List<Instr> code;
			try {
				code = WasmCodeModel.decode(entry, types).code();
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: the body keeps its calls.
				return;
			}
			List<Site> found = new ArrayList<>();
			for (int i = 1; i < code.size(); i++) {
				Instr in = code.get(i);
				Instr before = code.get(i - 1);
				if ((in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL)
						&& before.op == Instruction.GC_PREFIX && before.sub == Instruction.I31_REF_NEW
						&& in.a >= imported && in.a < total) {
					found.add(new Site(before.start, in.op, (int) in.a, in.end));
				}
			}
			if (!found.isEmpty()) {
				scannedSites[d] = found;
			}
		});
		List<@Nullable List<Site>> sites = new ArrayList<>(bodyCount);
		for (int d = 0; d < bodyCount; d++) {
			byte[] entry = entries.get(d);
			for (Ref r : refsOf(scannedRefs[d])) {
				if (r.kind() == RefKind.FUNC && r.index() >= 0 && r.index() < total) {
					int op = entry[r.start() - 1] & 0xff;
					if (op == Instruction.CALL || op == Instruction.RETURN_CALL) {
						calls[r.index()]++;
					}
					else {
						named[r.index()] = true;
					}
				}
			}
			@Nullable List<Site> found = scannedSites[d] instanceof List ? sitesOf(scannedSites[d]) : null;
			if (found != null) {
				for (Site site : found) {
					boxed[site.callee()]++;
				}
			}
			sites.add(found);
		}

		// Each callee's change, the first that pays: its own type where every call boxes
		// and nothing else names it; else a copy of it taking the i32; else, where a hop
		// is allowed, a stub.
		Map<FuncType, Integer> typeIndex = new HashMap<>();
		for (int t = types.count() - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType ft && types.groupSize()[types.groupOf()[t]] == 1) {
				typeIndex.put(ft, t);
			}
		}
		List<byte[]> appendedTypes = new ArrayList<>();
		int[] newType = defTypes.clone();
		int[] target = new int[total];
		boolean[] reboxed = new boolean[total];
		// The appended functions: each a copy of a callee (its index) or a stub (-1 - its
		// callee), and its type.
		List<Integer> appended = new ArrayList<>();
		List<Integer> appendedTypeOf = new ArrayList<>();
		for (int f = imported; f < total; f++) {
			target[f] = -1;
			if (boxed[f] == 0) {
				continue;
			}
			FuncType type = types.func(defTypes[f - imported]);
			int params = type.params().size();
			// A boxed value before the call of a function of no parameters is not its
			// argument.
			if (params == 0) {
				continue;
			}
			List<ValType> unboxedParams = new ArrayList<>(type.params());
			unboxedParams.set(params - 1, ValType.I32);
			FuncType unboxedType = new FuncType(List.copyOf(unboxedParams), type.results());
			@Nullable Integer known = typeIndex.get(unboxedType);
			int typeAt = known != null ? known : types.count() + appendedTypes.size();
			int typeCost = known != null ? 0 : WasmCodeModel.encodeFuncType(unboxedType).length;
			int saved = 2 * boxed[f];
			int reads = reads(entries.get(f - imported), types, params - 1);
			int copy = entries.get(f - imported).length + 2 * reads;
			int stub = stub(params, f).length;
			if (reads >= 0 && boxed[f] == calls[f] && !named[f] && !tables
					&& saved - 2 * reads - typeCost >= MIN_SAVING) {
				reboxed[f] = true;
				target[f] = f;
				newType[f - imported] = typeAt;
			}
			// The copy or the stub takes the boxed calls, and the index they earn once
			// the indices are ordered again.
			else if (reads >= 0 && saved - (copy + sizeU(copy) + sizeU(typeAt) + typeCost) >= MIN_SAVING) {
				target[f] = total + appended.size();
				appended.add(f);
				appendedTypeOf.add(typeAt);
			}
			else if (hop.test(f) && saved - (stub + sizeU(stub) + sizeU(typeAt) + typeCost) >= MIN_SAVING) {
				target[f] = total + appended.size();
				appended.add(-1 - f);
				appendedTypeOf.add(typeAt);
			}
			else {
				continue;
			}
			if (known == null) {
				typeIndex.put(unboxedType, typeAt);
				appendedTypes.add(WasmCodeModel.encodeFuncType(unboxedType));
			}
		}
		if (appended.isEmpty() && java.util.Arrays.equals(newType, defTypes)) {
			return module;
		}

		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + appended.size());
		for (int t : newType) {
			WasmSections.writeU(functions, t);
		}
		for (int t : appendedTypeOf) {
			WasmSections.writeU(functions, t);
		}
		Object[] rewrittenBodies = new Object[bodyCount];
		int importedCount = imported;
		WasmParallel.forEach(bodyCount, WasmParallel.threads(), d -> rewrittenBodies[d] = rewrite(entries.get(d),
				sites.get(d), target, reboxed[importedCount + d], types, defTypes[d]));
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, bodyCount + appended.size());
		for (int d = 0; d < bodyCount; d++) {
			writeEntry(codes, (byte[]) rewrittenBodies[d]);
		}
		for (int a : appended) {
			if (a >= 0) {
				writeEntry(codes, rewrite(entries.get(a - imported), sites.get(a - imported), target, true, types,
						defTypes[a - imported]));
			}
			else {
				writeEntry(codes, stub(types.func(defTypes[-1 - a - imported]).params().size(), -1 - a));
			}
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE ->
					rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), appendedTypes)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * A boxed call: where its {@code ref.i31} starts, the call's opcode and callee, and
	 * where the call ends.
	 */
	private record Site(int boxStart, int op, int callee, int end) {
	}

	/** A span of an entry replaced: from, to, and what stands there instead. */
	private record Edit(int from, int to, byte[] bytes) {
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

	private static void mark(boolean[] named, int f) {
		if (f >= 0 && f < named.length) {
			named[f] = true;
		}
	}

	// Whether an entry holds a ref.i31's two bytes at all: most do not, and are not
	// decoded.
	private static boolean mayBox(byte[] entry) {
		for (int i = 0; i + 1 < entry.length; i++) {
			if ((entry[i] & 0xFF) == Instruction.GC_PREFIX && entry[i + 1] == Instruction.I31_REF_NEW) {
				return true;
			}
		}
		return false;
	}

	// The reads of local `param` in an entry, or -1 where the entry writes it or cannot
	// be
	// decoded.
	private static int reads(byte[] entry, TypeSection types, int param) {
		List<Instr> code;
		try {
			code = WasmCodeModel.decode(entry, types).code();
		}
		catch (RuntimeException ex) {
			return -1;
		}
		int reads = 0;
		for (Instr in : code) {
			if (in.a == param && (in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL)) {
				return -1;
			}
			if (in.a == param && in.op == Instruction.GET_LOCAL) {
				reads++;
			}
		}
		return reads;
	}

	private static void writeEntry(ByteArrayOutputStream codes, byte[] entry) {
		WasmSections.writeU(codes, entry.length);
		WasmSections.writeRaw(codes, entry);
	}

	// A body with its boxed calls moved onto their targets and, where it takes the i32
	// now, its parameter boxed where it is read.
	@SuppressWarnings("unchecked")
	private static List<Ref> refsOf(Object scanned) {
		return (List<Ref>) scanned;
	}

	@SuppressWarnings("unchecked")
	private static List<Site> sitesOf(Object scanned) {
		return (List<Site>) scanned;
	}

	private static byte[] rewrite(byte[] entry, @Nullable List<Site> calls, int[] target, boolean reboxes,
			TypeSection types, int type) {
		int param = types.func(type).params().size() - 1;
		return edit(entry, calls, target, reboxes ? WasmCodeModel.decode(entry, types).code() : null, param);
	}

	// local.get 0 .. n-1, the last boxed, and the callee's return_call.
	private static byte[] stub(int params, int callee) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(0); // no locals
		for (int p = 0; p < params; p++) {
			out.write(Instruction.GET_LOCAL);
			WasmSections.writeU(out, p);
		}
		out.write(Instruction.GC_PREFIX);
		out.write(Instruction.I31_REF_NEW);
		out.write(Instruction.RETURN_CALL);
		WasmSections.writeU(out, callee);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	// The entry with each boxed call of a callee that changes calling its target, its
	// ref.i31 left out, and -- in a callee that boxes its own parameter now -- each read
	// of that parameter followed by the box.
	private static byte[] edit(byte[] entry, @Nullable List<Site> calls, int[] target, @Nullable List<Instr> reboxed,
			int param) {
		List<Edit> edits = new ArrayList<>();
		if (calls != null) {
			for (Site call : calls) {
				int to = target[call.callee()];
				if (to >= 0) {
					ByteArrayOutputStream bytes = new UnsynchronizedByteArrayOutputStream();
					bytes.write(call.op());
					WasmSections.writeU(bytes, to);
					edits.add(new Edit(call.boxStart(), call.end(), bytes.toByteArray()));
				}
			}
		}
		if (reboxed != null) {
			for (Instr in : reboxed) {
				if (in.op == Instruction.GET_LOCAL && in.a == param) {
					byte[] bytes = new byte[in.end - in.start + 2];
					System.arraycopy(entry, in.start, bytes, 0, in.end - in.start);
					bytes[bytes.length - 2] = (byte) Instruction.GC_PREFIX;
					bytes[bytes.length - 1] = Instruction.I31_REF_NEW;
					edits.add(new Edit(in.start, in.end, bytes));
				}
			}
		}
		if (edits.isEmpty()) {
			return entry;
		}
		edits.sort(Comparator.comparingInt(Edit::from));
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 2 * edits.size());
		int copied = 0;
		for (Edit e : edits) {
			out.write(entry, copied, e.from() - copied);
			WasmSections.writeRaw(out, e.bytes());
			copied = e.to();
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

}
