package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

import am.ik.wasm.WasmSections.Section;

/**
 * The {@code i32.const} of a module whose value its compiler decides last, as an object
 * file's relocations are: a number of something the module holds, written while its
 * bodies are emitted and given when what it numbers is known.
 * <p>
 * {@link #write} writes the provisional value in a LEB a byte longer than it needs, which
 * no other constant of an emitted module is, and which every reader of the binary format
 * reads as that value: the module is valid, and means what it says, at every step.
 * {@link #resolve} writes the value given in place of each. Constant arithmetic right
 * behind one ({@code i32.const k} and a shift, an addition or a bitwise or) is computed
 * with it, so a word that packs the number with something known from the start ends as
 * one constant.
 * <p>
 * A number is no address. {@link WasmTreeShaker} keeps the data and the host hooks a
 * constant of a surviving body could address, and numbers counted from 0 are the
 * addresses of a module's first cells and strings: so the value given is a byte longer
 * than it needs still, which that pass reads as "no address", until {@link #shorten}. A
 * pass between the two that writes a constant anew writes it as any other, which keeps
 * what it could address. A number known from the start is no address either:
 * {@link #writeNumber} writes it in two bytes more, and {@link #resolve} in one, as the
 * others.
 */
public final class WasmLateConstants {

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_CODE = 10;

	private static final int I32_CONST = 0x41;

	private static final int I32_ADD = 0x6A;

	private static final int I32_OR = 0x72;

	private static final int I32_SHL = 0x74;

	/** The bytes a number given last takes more than it needs. */
	private static final int LATE = 1;

	/** The bytes a number known from the start does. */
	private static final int KNOWN = 2;

	private WasmLateConstants() {
	}

	/**
	 * Writes an {@code i32.const} {@link #resolve} gives its value.
	 * @param w the writer of the body
	 * @param value the provisional value, from 0 and of four bytes of LEB at most
	 */
	public static void write(WasmWriter w, int value) {
		if (value < 0 || WasmSections.sizeS(value) > 4) {
			throw new IllegalArgumentException("no provisional value of a constant: " + value);
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		write(out, value, LATE);
		w.write(out.toByteArray());
	}

	/**
	 * Writes an {@code i32.const} of a number known from the start that a pass must not
	 * read as an address: what a check is to compare with, the bytes of a run of records.
	 * @param w the writer of the body
	 * @param value the number
	 */
	public static void writeNumber(WasmWriter w, int value) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		write(out, value, WasmSections.sizeS(value) + KNOWN > 5 ? 0 : KNOWN);
		w.write(out.toByteArray());
	}

	// The constant in so many bytes more than it needs, where a LEB of 32 bits has them.
	private static void write(ByteArrayOutputStream out, int value, int more) {
		out.write(I32_CONST);
		int bytes = Math.min(5, WasmSections.sizeS(value) + more);
		int left = value;
		for (; bytes > 1; bytes--) {
			out.write(left & 0x7f | 0x80);
			left >>= 7;
		}
		out.write(left & 0x7f);
	}

	/**
	 * Gives the late constants of a module their values, still a byte longer than they
	 * need.
	 * @param module a core WASM module
	 * @param bodies code entries to put in place of the module's own first -- locals and
	 * expression, without the size prefix --, by module function index (imports counted):
	 * each keeps its function's type
	 * @param values a constant's value for its provisional one
	 * @return the module
	 */
	public static byte[] resolve(byte[] module, Map<Integer, byte[]> bodies, IntUnaryOperator values) {
		return rewrite(module, bodies, values, true);
	}

	/**
	 * Writes the late constants of a module in the LEB they need.
	 * @param module a core WASM module
	 * @return the module
	 */
	public static byte[] shorten(byte[] module) {
		return rewrite(module, Map.of(), IntUnaryOperator.identity(), false);
	}

	private static byte[] rewrite(byte[] module, Map<Integer, byte[]> bodies, IntUnaryOperator values, boolean late) {
		List<Section> rebuilt = new ArrayList<>();
		int imported = WasmSections.importedFunctionCount(module);
		for (Section section : WasmSections.parseSections(module)) {
			if (section.id() == SEC_GLOBAL && !late) {
				rebuilt.add(new Section(section.id(), shortened(section.payload())));
				continue;
			}
			if (section.id() != SEC_CODE) {
				rebuilt.add(section);
				continue;
			}
			List<byte[]> entries = WasmSections.parseCodeEntries(section.payload());
			bodies.forEach((function, body) -> entries.set(function - imported, body));
			byte[][] resolved = new byte[entries.size()][];
			WasmParallel.forEach(resolved.length, WasmParallel.threads(),
					i -> resolved[i] = rewrite(entries.get(i), values, late));
			ByteArrayOutputStream payload = new UnsynchronizedByteArrayOutputStream(section.payload().length);
			WasmSections.writeU(payload, resolved.length);
			for (byte[] entry : resolved) {
				WasmSections.writeU(payload, entry.length);
				WasmSections.writeRaw(payload, entry);
			}
			rebuilt.add(new Section(section.id(), payload.toByteArray()));
		}
		return WasmSections.assemble(rebuilt);
	}

	// A global's initializer may have taken one from a body (WasmConstantGlobals).
	private static byte[] shortened(byte[] payload) {
		List<WasmSections.GlobalEntry> globals = WasmSections.scanGlobalEntries(payload);
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(payload.length);
		WasmSections.writeU(out, globals.size());
		for (WasmSections.GlobalEntry global : globals) {
			byte[] entry = WasmSections.slice(payload, global.start(), global.end());
			WasmSections.writeRaw(out, rewrite(entry, WasmSections.initializer(payload, global) - global.start(),
					IntUnaryOperator.identity(), false));
		}
		return out.toByteArray();
	}

	// One code entry, or the entry itself where it has none.
	private static byte[] rewrite(byte[] entry, IntUnaryOperator values, boolean late) {
		if (!mayHoldOne(entry)) {
			return entry;
		}
		int[] p = { 0 };
		int groups = WasmSections.readU(entry, p);
		for (int i = 0; i < groups; i++) {
			WasmSections.readU(entry, p);
			WasmSections.skipValType(entry, p);
		}
		return rewrite(entry, p[0], values, late);
	}

	// The instructions from an offset on, what is in front of them with them.
	private static byte[] rewrite(byte[] entry, int from, IntUnaryOperator values, boolean late) {
		int[] starts = WasmSections.instructionStarts(entry, from);
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (int i = 0; i + 1 < starts.length; i++) {
			if (!isLate(entry, starts[i], starts[i + 1])) {
				continue;
			}
			int value = constant(entry, starts[i]);
			boolean known = starts[i + 1] - starts[i] - 1 == WasmSections.sizeS(value) + KNOWN;
			value = known ? value : values.applyAsInt(value);
			int next = i + 1;
			while (late && !known && next + 2 < starts.length && entry[starts[next]] == I32_CONST
					&& !isLate(entry, starts[next], starts[next + 1]) && folds(entry[starts[next + 1]])) {
				int operand = constant(entry, starts[next]);
				value = switch (entry[starts[next + 1]]) {
					case I32_ADD -> value + operand;
					case I32_OR -> value | operand;
					default -> value << operand;
				};
				next += 2;
			}
			out.write(entry, copied, starts[i] - copied);
			write(out, value, late ? LATE : 0);
			copied = starts[next];
			i = next - 1;
		}
		if (copied == 0) {
			return entry;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	private static boolean folds(int opcode) {
		return opcode == I32_ADD || opcode == I32_OR || opcode == I32_SHL;
	}

	// Whether some byte could be the opcode of one, read without decoding: most entries
	// have none.
	private static boolean mayHoldOne(byte[] entry) {
		for (int i = 0; i + 2 < entry.length; i++) {
			if (entry[i] == I32_CONST && entry[i + 1] < 0) {
				int end = i + 1;
				while (end < entry.length && entry[end] < 0) {
					end++;
				}
				if (end < entry.length && isLate(entry, i, end + 1)) {
					return true;
				}
			}
		}
		return false;
	}

	// Whether the instruction at `from`, up to `to`, is a number and no address: the
	// shaker's scan of a body asks the same (WasmSections.scanInstr).
	static boolean isLate(byte[] entry, int from, int to) {
		return entry[from] == I32_CONST && to - from - 1 > WasmSections.sizeS(constant(entry, from));
	}

	private static int constant(byte[] entry, int at) {
		return WasmSections.readS(entry, new int[] { at + 1 });
	}

}
