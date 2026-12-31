package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.ImportEntry;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The {@code try_table}s nothing is thrown in. What throws is a {@code throw}, and a call
 * whose callee may: an import, whose host can, but for one the caller knows only to
 * return; a function value; and a function of the module holding one of those. A
 * {@code try_table} with none of them in it is a {@code block}, which leaves what only
 * its catches led to for the passes over code no path reaches ({@link WasmDeadEnds},
 * {@link WasmUntargetedBlocks}); and where no body throws or catches by a tag any more,
 * the module's tags go. A trap is no exception: no catch takes one.
 * <p>
 * Behind the shake, which takes the functions no call names: a body nothing reaches would
 * hold a tag.
 */
public final class WasmIdleHandlers {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_CODE = 10;

	private static final int SEC_TAG = 13;

	private static final int KIND_TAG = 4;

	private WasmIdleHandlers() {
	}

	/**
	 * Takes the catches of every {@code try_table} nothing is thrown in, and the tags
	 * where that leaves none in use.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param returns whether a function import, by its module and field, only returns or
	 * traps
	 * @return the module; the input itself where every handler has something to catch
	 */
	public static byte[] drop(byte[] module, BiPredicate<String, String> returns) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null || WasmSections.find(sections, SEC_TAG) == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		@Nullable List<Instr>[] bodies = bodies(entries, types);
		BitSet throwing = imports(sections, returns);
		int imported = WasmSections.importedFunctionCount(module);
		throwing(bodies, imported, throwing);
		boolean changed = false;
		boolean tagged = exportsATag(sections);
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, bodies.length);
		for (int d = 0; d < bodies.length; d++) {
			byte[] entry = entries.get(d);
			List<Instr> body = bodies[d];
			BitSet idle = body == null ? new BitSet() : idle(body, throwing);
			tagged |= body == null || namesATag(body, idle);
			byte[] left = body == null || idle.isEmpty() ? entry : opened(entry, body, idle);
			changed |= left != entry;
			WasmSections.writeU(code, left.length);
			WasmSections.writeRaw(code, left);
		}
		if (!changed && tagged) {
			return module;
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			if (s.id() != SEC_TAG || tagged) {
				rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	// The instructions of each body, null for one outside the code model's subset.
	@SuppressWarnings("unchecked")
	private static @Nullable List<Instr>[] bodies(List<byte[]> entries, TypeSection types) {
		@Nullable List<Instr>[] bodies = new List[entries.size()];
		WasmParallel.forEach(bodies.length, WasmParallel.threads(), d -> {
			@Nullable Body body = WasmCodeModel.tryDecode(entries.get(d), types);
			bodies[d] = body == null ? null : body.code();
		});
		return bodies;
	}

	// The imported functions that may throw.
	private static BitSet imports(List<Section> sections, BiPredicate<String, String> returns) {
		BitSet throwing = new BitSet();
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		if (importSec == null) {
			return throwing;
		}
		int function = 0;
		for (ImportEntry e : WasmSections.parseImports(importSec.payload())) {
			if (e.kind() == WasmSections.KIND_FUNC) {
				int[] p = { 0 };
				String module = WasmSections.readName(e.raw(), p);
				throwing.set(function++, !returns.test(module, WasmSections.readName(e.raw(), p)));
			}
		}
		return throwing;
	}

	// Adds the module's own functions that may throw: the ones a throw or a call of such
	// a function is in, wherever in the body it stands.
	private static void throwing(@Nullable List<Instr>[] bodies, int imported, BitSet throwing) {
		List<List<Integer>> callers = new ArrayList<>();
		for (int f = 0; f < imported + bodies.length; f++) {
			callers.add(new ArrayList<>());
		}
		Deque<Integer> work = new ArrayDeque<>(throwing.stream().boxed().toList());
		for (int d = 0; d < bodies.length; d++) {
			List<Instr> body = bodies[d];
			boolean throwsItself = body == null;
			if (body != null) {
				for (Instr in : body) {
					if (calls(in)) {
						callers.get((int) in.a).add(imported + d);
					}
					throwsItself |= throwsHere(in);
				}
			}
			if (throwsItself) {
				throwing.set(imported + d);
				work.add(imported + d);
			}
		}
		while (!work.isEmpty()) {
			for (int caller : callers.get(work.pop())) {
				if (!throwing.get(caller)) {
					throwing.set(caller);
					work.add(caller);
				}
			}
		}
	}

	private static boolean calls(Instr in) {
		return in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL;
	}

	// A throw, or a call of a function value.
	private static boolean throwsHere(Instr in) {
		return switch (in.op) {
			case Instruction.THROW, Instruction.THROW_REF, Instruction.CALL_REF, Instruction.CALL_INDIRECT,
					Instruction.RETURN_CALL_REF, Instruction.RETURN_CALL_INDIRECT ->
				true;
			default -> false;
		};
	}

	// The openers of the try_tables nothing in them throws in.
	private static BitSet idle(List<Instr> body, BitSet throwing) {
		BitSet idle = new BitSet();
		// from the last instruction back, the nearest one behind that throws
		int next = body.size();
		for (int i = body.size() - 1; i >= 0; i--) {
			Instr in = body.get(i);
			if (in.op == Instruction.TRY_TABLE && next > in.match) {
				idle.set(i);
			}
			else if (throwsHere(in) || calls(in) && throwing.get((int) in.a)) {
				next = i;
			}
		}
		return idle;
	}

	private static boolean namesATag(List<Instr> body, BitSet idle) {
		for (int i = 0; i < body.size(); i++) {
			Instr in = body.get(i);
			if (in.op == Instruction.THROW || in.op == Instruction.TRY_TABLE && !idle.get(i)
					&& Objects.requireNonNull(in.catches).stream().anyMatch(WasmIdleHandlers::tagged)) {
				return true;
			}
		}
		return false;
	}

	private static boolean tagged(Catch clause) {
		return clause.kind() == Instruction.CATCH || clause.kind() == Instruction.CATCH_REF;
	}

	// The body with the openers written as blocks.
	private static byte[] opened(byte[] entry, List<Instr> body, BitSet openers) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int from = 0;
		for (int i : openers.stream().toArray()) {
			Instr in = body.get(i);
			BlockType type = Objects.requireNonNull(in.blockType);
			out.write(entry, from, in.start - from);
			out.write(Instruction.BLOCK);
			WasmSections.writeRaw(out, Arrays.copyOfRange(entry, type.rawStart(), type.rawEnd()));
			from = in.end;
		}
		out.write(entry, from, entry.length - from);
		return out.toByteArray();
	}

	private static boolean exportsATag(List<Section> sections) {
		@Nullable Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		if (exportSec == null) {
			return false;
		}
		byte[] payload = exportSec.payload();
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		for (int i = 0; i < count; i++) {
			WasmSections.readName(payload, p);
			if ((payload[p[0]++] & 0xff) == KIND_TAG) {
				return true;
			}
			WasmSections.readU(payload, p);
		}
		return false;
	}

}
