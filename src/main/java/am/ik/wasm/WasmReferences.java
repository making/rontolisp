package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The reads of globals and the calls of functions a module's bodies hold, for a compiler
 * that settles how a value is read or a function is called only once every body is
 * written: how many there are of each, and the module with other instructions in the
 * place of some. Nothing is renumbered.
 * <p>
 * A choice by a global is {@code global.get G; ref.is_null; if (result t) i32.const k;
 * call MAKER; else .. end}, all of it: a value the maker makes of a key while the global
 * is null, and another once it is not.
 */
public final class WasmReferences {

	private static final int SEC_CODE = 10;

	private WasmReferences() {
	}

	/**
	 * What a call becomes: more arguments behind its own, and another function.
	 *
	 * @param arguments the instructions pushing them
	 * @param function the function called in the place of the first
	 */
	public record Call(byte[] arguments, int function) {
	}

	/**
	 * How many instructions name each function and global.
	 */
	public static final class Counts {

		private final AtomicIntegerArray calls;

		private final AtomicIntegerArray reads;

		private final AtomicIntegerArray choices;

		private Counts(int functions, int globals) {
			this.calls = new AtomicIntegerArray(functions);
			this.reads = new AtomicIntegerArray(globals);
			this.choices = new AtomicIntegerArray(globals);
		}

		/**
		 * The calls of a function.
		 * @param function its index
		 * @return how many
		 */
		public int calls(int function) {
			return function < this.calls.length() ? this.calls.get(function) : 0;
		}

		/**
		 * The reads of a global, those of its choices among them.
		 * @param global its index
		 * @return how many
		 */
		public int reads(int global) {
			return global < this.reads.length() ? this.reads.get(global) : 0;
		}

		/**
		 * The choices by a global.
		 * @param global its index
		 * @return how many
		 */
		public int choices(int global) {
			return global < this.choices.length() ? this.choices.get(global) : 0;
		}

	}

	/**
	 * Counts the calls of each function and the reads of each global.
	 * @param module a core WASM module
	 * @param globals one past the last global counted
	 * @param maker the function that makes the value of a choice
	 * @param read whether a function's body is read, by its index (imports counted)
	 * @return the counts
	 */
	public static Counts count(byte[] module, int globals, int maker, IntPredicate read) {
		int imported = WasmSections.importedFunctionCount(module);
		List<byte[]> entries = codeEntries(module);
		Counts counts = new Counts(imported + entries.size(), globals);
		WasmParallel.forEach(entries.size(), WasmParallel.threads(), i -> {
			if (!read.test(imported + i)) {
				return;
			}
			byte[] entry = entries.get(i);
			int[] starts = WasmSections.instructionStarts(entry, codeStart(entry));
			for (int s = 0; s + 1 < starts.length; s++) {
				byte opcode = entry[starts[s]];
				@Nullable AtomicIntegerArray named = isCall(opcode) ? counts.calls
						: opcode == Instruction.GET_GLOBAL ? counts.reads : null;
				int index = named == null ? 0 : WasmSections.readU(entry, new int[] { starts[s] + 1 });
				if (named != null && index < named.length()) {
					named.incrementAndGet(index);
					if (named == counts.reads && choiceEnd(entry, starts, s, maker) >= 0) {
						counts.choices.incrementAndGet(index);
					}
				}
			}
		});
		return counts;
	}

	/**
	 * Puts other instructions in the place of the choices by some globals, of their other
	 * reads and of the calls of some functions.
	 * @param module a core WASM module
	 * @param maker the function that makes the value of a choice
	 * @param choices the instructions that push what a choice did, by its global
	 * @param reads the instructions that push what a {@code global.get} did, by its
	 * global
	 * @param calls what a {@code call} or a {@code return_call} becomes, by its function
	 * @return the module
	 */
	public static byte[] replace(byte[] module, int maker, Map<Integer, byte[]> choices, Map<Integer, byte[]> reads,
			Map<Integer, Call> calls) {
		List<Section> rebuilt = new ArrayList<>();
		for (Section section : WasmSections.parseSections(module)) {
			if (section.id() != SEC_CODE) {
				rebuilt.add(section);
				continue;
			}
			List<byte[]> entries = WasmSections.parseCodeEntries(section.payload());
			byte[][] replaced = new byte[entries.size()][];
			WasmParallel.forEach(replaced.length, WasmParallel.threads(),
					i -> replaced[i] = replaceIn(entries.get(i), maker, choices, reads, calls));
			ByteArrayOutputStream payload = new UnsynchronizedByteArrayOutputStream(section.payload().length);
			WasmSections.writeU(payload, replaced.length);
			for (byte[] entry : replaced) {
				WasmSections.writeU(payload, entry.length);
				WasmSections.writeRaw(payload, entry);
			}
			rebuilt.add(new Section(section.id(), payload.toByteArray()));
		}
		return WasmSections.assemble(rebuilt);
	}

	private static byte[] replaceIn(byte[] entry, int maker, Map<Integer, byte[]> choices, Map<Integer, byte[]> reads,
			Map<Integer, Call> calls) {
		int[] starts = WasmSections.instructionStarts(entry, codeStart(entry));
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (int i = 0; i + 1 < starts.length; i++) {
			int start = starts[i];
			byte opcode = entry[start];
			if (opcode != Instruction.GET_GLOBAL && !isCall(opcode)) {
				continue;
			}
			int index = WasmSections.readU(entry, new int[] { start + 1 });
			@Nullable Call call = isCall(opcode) ? calls.get(index) : null;
			byte @Nullable [] pushed = opcode == Instruction.GET_GLOBAL ? choices.get(index) : null;
			int last = pushed != null ? choiceEnd(entry, starts, i, maker) : -1;
			if (last < 0) {
				last = i;
				pushed = opcode == Instruction.GET_GLOBAL ? reads.get(index) : null;
			}
			if (pushed == null && call == null) {
				continue;
			}
			out.write(entry, copied, start - copied);
			if (pushed != null) {
				WasmSections.writeRaw(out, pushed);
			}
			if (call != null) {
				WasmSections.writeRaw(out, call.arguments());
				out.write(opcode);
				WasmSections.writeU(out, call.function());
			}
			copied = starts[last + 1];
			i = last;
		}
		if (copied == 0) {
			return entry;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	// The instruction a choice that starts at one ends in, or -1 where none starts there.
	private static int choiceEnd(byte[] entry, int[] starts, int at, int maker) {
		if (at + 6 >= starts.length || (entry[starts[at + 1]] & 0xff) != Instruction.REF_IS_NULL
				|| entry[starts[at + 2]] != Instruction.IF || entry[starts[at + 2] + 1] == 0x40
				|| entry[starts[at + 3]] != Instruction.I32_CONST || entry[starts[at + 4]] != Instruction.CALL
				|| WasmSections.readU(entry, new int[] { starts[at + 4] + 1 }) != maker
				|| entry[starts[at + 5]] != Instruction.ELSE) {
			return -1;
		}
		int depth = 0;
		for (int i = at + 2; i + 1 < starts.length; i++) {
			switch (entry[starts[i]]) {
				case Instruction.BLOCK, Instruction.LOOP, Instruction.IF, Instruction.TRY_TABLE -> depth++;
				case Instruction.END -> {
					if (--depth == 0) {
						return i;
					}
				}
				default -> {
				}
			}
		}
		return -1;
	}

	private static boolean isCall(byte opcode) {
		return opcode == Instruction.CALL || opcode == Instruction.RETURN_CALL;
	}

	private static List<byte[]> codeEntries(byte[] module) {
		for (Section section : WasmSections.parseSections(module)) {
			if (section.id() == SEC_CODE) {
				return WasmSections.parseCodeEntries(section.payload());
			}
		}
		return List.of();
	}

	// Where the instructions of an entry start, behind its locals.
	private static int codeStart(byte[] entry) {
		int[] p = { 0 };
		int groups = WasmSections.readU(entry, p);
		for (int i = 0; i < groups; i++) {
			WasmSections.readU(entry, p);
			WasmSections.skipValType(entry, p);
		}
		return p[0];
	}

}
