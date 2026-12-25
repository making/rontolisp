package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Builds a literal where it is read, when that is one place and in cold code
 * ({@link WasmColdCode}). The start function builds every literal a body names into a
 * global of its own, for the bodies that run again and again; for a message named where
 * it is thrown, the global's declaration and the store into it are more bytes than the
 * call that builds it there.
 * <p>
 * Nothing is renumbered. The store into the global stays, one no body reads, which
 * {@link WasmWriteOnlyGlobals} takes.
 */
public final class WasmColdLiterals {

	private static final int SEC_TYPE = 1;

	private static final int SEC_CODE = 10;

	/** The memory's bytes a literal is made of. */
	private record Literal(int offset, int length) {
	}

	private WasmColdLiterals() {
	}

	/**
	 * Builds a module's literals where they are read.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param literals the globals that hold one, which no function assigns but by
	 * {@code i32.const OFFSET; i32.const LENGTH; call F; global.set G} in the start
	 * function or in one it calls
	 * @param build the function that makes a literal of an offset and a length
	 * @param single the functions that run once whatever calls them, the one the host
	 * starts the module with among them
	 * @return the module with the literals read in one place, a cold one, built there;
	 * the input itself where there are none
	 */
	public static byte[] build(byte[] module, IntPredicate literals, int build, IntPredicate single) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections, entries);
		BitSet once = readOnce(entries, reachable, literals);
		if (once.isEmpty()) {
			return module;
		}
		WasmColdCode coldCode = WasmColdCode.of(sections, entries, reachable, single, WasmParallel.threads());
		Map<Integer, Literal> built = new HashMap<>();
		List<List<Instr>> coldReads = new ArrayList<>();
		for (int d = 0; d < reachable.length; d++) {
			List<Instr> reads = new ArrayList<>();
			coldReads.add(reads);
			BitSet cold = coldCode.of(d);
			if (cold == null) {
				continue;
			}
			List<Instr> body = WasmCodeModel.decodeStructure(entries.get(d)).code();
			for (int i = 0; i < body.size(); i++) {
				Instr in = body.get(i);
				if (in.op == Instruction.GET_GLOBAL && once.get((int) in.a) && cold.get(in.start)) {
					reads.add(in);
				}
				else if (in.op == Instruction.SET_GLOBAL && once.get((int) in.a) && i > 2
						&& body.get(i - 1).op == Instruction.CALL && body.get(i - 2).op == Instruction.I32_CONST
						&& body.get(i - 3).op == Instruction.I32_CONST) {
					built.put((int) in.a, new Literal((int) body.get(i - 3).a, (int) body.get(i - 2).a));
				}
			}
		}
		boolean changed = false;
		for (int d = 0; d < reachable.length; d++) {
			List<Instr> reads = coldReads.get(d).stream().filter(in -> built.containsKey((int) in.a)).toList();
			if (!reads.isEmpty()) {
				entries.set(d, built(entries.get(d), reads, built, build));
				changed = true;
			}
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, entries.size());
		for (byte[] entry : entries) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/** The globals of literals the module reads in one place. */
	private static BitSet readOnce(List<byte[]> entries, boolean[] reachable, IntPredicate literals) {
		BitSet once = new BitSet();
		BitSet again = new BitSet();
		for (int d = 0; d < reachable.length; d++) {
			if (!reachable[d]) {
				continue;
			}
			byte[] entry = entries.get(d);
			for (Ref r : WasmSections.scanBody(entry)) {
				if (r.kind() == RefKind.GLOBAL && (entry[r.start() - 1] & 0xff) == Instruction.GET_GLOBAL
						&& literals.test(r.index())) {
					(once.get(r.index()) ? again : once).set(r.index());
				}
			}
		}
		once.andNot(again);
		return once;
	}

	/** A body with the literals built where it read their globals. */
	private static byte[] built(byte[] entry, List<Instr> reads, Map<Integer, Literal> literals, int build) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 8 * reads.size());
		int copied = 0;
		for (Instr in : reads) {
			Literal literal = Objects.requireNonNull(literals.get((int) in.a));
			out.write(entry, copied, in.start - copied);
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, literal.offset());
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, literal.length());
			out.write(Instruction.CALL);
			WasmSections.writeU(out, build);
			copied = in.end;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

}
