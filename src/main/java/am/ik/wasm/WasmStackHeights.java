package am.ik.wasm;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import org.jspecify.annotations.Nullable;

/**
 * How many values a body's operand stack holds in front of each instruction, and the
 * least it holds while the instruction runs, as a validator counts them: a frame's end
 * leaves its results whether or not anything reaches it, and behind a transfer nothing is
 * counted up to the frame's {@code else} or {@code end}.
 */
final class WasmStackHeights {

	/** The height in front of an instruction no path in its frame reaches. */
	static final int UNREACHABLE = -1;

	private final int[] before;

	private final int[] least;

	private final int[] base;

	private WasmStackHeights(int instructions) {
		this.before = new int[instructions];
		this.least = new int[instructions];
		this.base = new int[instructions];
		Arrays.fill(this.before, UNREACHABLE);
		Arrays.fill(this.least, UNREACHABLE);
		Arrays.fill(this.base, UNREACHABLE);
	}

	/** The values in front of instruction {@code i}, or {@link #UNREACHABLE}. */
	int before(int i) {
		return this.before[i];
	}

	/** The values under the parameters of the frame {@code opener} opens. */
	int base(int opener) {
		return this.base[opener];
	}

	/**
	 * Whether the instructions {@code from..to}, whole frames, leave the first
	 * {@code floor} values where they are.
	 */
	boolean keeps(int from, int to, int floor) {
		for (int i = from; i < to; i++) {
			if (this.before[i] != UNREACHABLE && this.least[i] < floor) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Counts the values of one body.
	 * @param code the body, decoded with its module's types
	 * @param types the module's types
	 * @param functionTypes the type index of every function, the imported ones first
	 * @return the heights, or null where the body holds an instruction whose operands are
	 * not known
	 */
	static @Nullable WasmStackHeights of(List<Instr> code, TypeSection types, int[] functionTypes) {
		int n = code.size();
		WasmStackHeights heights = new WasmStackHeights(n);
		int[] frames = new int[16];
		int depth = 0;
		int height = 0;
		boolean dead = false;
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			if (!dead) {
				heights.before[i] = height;
				heights.least[i] = height;
			}
			if (in.isOpener()) {
				BlockType type = Objects.requireNonNull(in.blockType);
				if (depth == frames.length) {
					frames = Arrays.copyOf(frames, depth * 2);
				}
				frames[depth++] = i;
				if (!dead) {
					height -= type.params().size() + (in.op == Instruction.IF ? 1 : 0);
					heights.least[i] = height;
					heights.base[i] = height;
					height += type.params().size();
				}
				continue;
			}
			if (in.op == Instruction.ELSE || in.op == Instruction.END) {
				if (depth == 0) {
					continue;
				}
				int opener = frames[depth - 1];
				BlockType type = Objects.requireNonNull(code.get(opener).blockType);
				dead = heights.base[opener] == UNREACHABLE;
				height = heights.base[opener]
						+ (in.op == Instruction.ELSE ? type.params().size() : type.results().size());
				if (in.op == Instruction.END) {
					depth--;
				}
				continue;
			}
			if (dead) {
				continue;
			}
			int @Nullable [] effect = effect(in, types, functionTypes);
			if (effect == null) {
				return null;
			}
			height -= effect[0];
			heights.least[i] = height;
			if (in.isConditionalBranch()) {
				int target = depth - 1 - (int) in.a;
				@Nullable BlockType type = target < 0 ? null : code.get(frames[target]).blockType;
				// What the function's own label takes is not known here.
				heights.least[i] = type == null ? 0 : height
						- under(in, code.get(frames[target]).op == Instruction.LOOP ? type.params() : type.results());
			}
			height += effect[1];
			dead = transfers(in);
		}
		return heights;
	}

	/**
	 * What an instruction that opens or ends no frame takes off the stack and leaves on
	 * it, a transfer neither: {@code {pops, pushes}}, or null for one whose operands are
	 * not known here.
	 */
	static int @Nullable [] effect(Instr in, TypeSection types, int[] functionTypes) {
		return switch (in.op) {
			case Instruction.UNREACHABLE, Instruction.BR, Instruction.RETURN, Instruction.THROW, Instruction.THROW_REF,
					Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF ->
				new int[] { 0, 0 };
			case Instruction.BR_IF, Instruction.BR_TABLE, Instruction.BR_ON_NON_NULL -> new int[] { 1, 0 };
			case Instruction.BR_ON_NULL -> new int[] { 1, 1 };
			case Instruction.REF_FUNC -> new int[] { 0, 1 };
			case Instruction.CALL -> effect(types.func(functionTypes[(int) in.a]), 0);
			case Instruction.CALL_REF -> effect(types.func((int) in.a), 1);
			default -> in.isCastBranch() ? new int[] { 1, 1 } : WasmCodeModel.stackEffect(in, types);
		};
	}

	/**
	 * How many of the values under its own operand a conditional branch takes along when
	 * it goes: they stay where they are when it does not.
	 * @param in the branch
	 * @param label what its label takes, the operand itself included where the branch
	 * hands it on
	 */
	static int under(Instr in, List<ValType> label) {
		return in.op == Instruction.BR_IF || in.op == Instruction.BR_ON_NULL ? label.size() : label.size() - 1;
	}

	private static int[] effect(FuncType callee, int reference) {
		return new int[] { callee.params().size() + reference, callee.results().size() };
	}

	/** Whether nothing behind the instruction in its frame runs. */
	static boolean transfers(Instr in) {
		int op = in.op;
		return op == Instruction.UNREACHABLE || op == Instruction.BR || op == Instruction.BR_TABLE
				|| op == Instruction.RETURN || op == Instruction.THROW || op == Instruction.THROW_REF
				|| op == Instruction.RETURN_CALL || op == Instruction.RETURN_CALL_REF;
	}

}
