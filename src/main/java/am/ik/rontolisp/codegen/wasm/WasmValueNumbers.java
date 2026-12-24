package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;

import am.ik.wasm.Instruction;
import am.ik.wasm.WasmLateConstants;
import am.ik.wasm.WasmWriter;

/**
 * The number each function has as a value in the finished module: what field 0 of a
 * closure holds, a dispatcher selects by, {@link WasmFunctionNames} answers for a name
 * and a wrong count's shape carries. A funcId is a function's place among all the
 * compiler saw, and the values a module is left with are a few thousand of them, most of
 * them lambdas behind every defun: numbered again, from 0, they are constants of a byte
 * or two and the slots of a table.
 *
 * <p>
 * A permutation of the funcIds: the values a kept function makes first, the functions a
 * report names next, then all the others, which nothing the module runs carries. While
 * the bodies are emitted a funcId is a late constant ({@link #write}); every place that
 * holds one is listed in {@code .kb/optimize-dead-code-elimination.md}, "The numbers of
 * the function values".
 */
final class WasmValueNumbers implements IntUnaryOperator {

	/** Every function its funcId: a module whose values keep them. */
	static final WasmValueNumbers FUNC_IDS = new WasmValueNumbers(new int[0]);

	private final int[] numbers;

	private WasmValueNumbers(int[] numbers) {
		this.numbers = numbers;
	}

	/**
	 * The numbers of a finished module.
	 * @param funcIds one past the last funcId
	 * @param live the funcIds of the values some kept function makes, in the order they
	 * are numbered
	 * @param named the funcIds a report names a callee by, whose numbers have to stay
	 * under {@code WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID}
	 * @return the numbers
	 */
	static WasmValueNumbers of(int funcIds, Collection<Integer> live, Collection<Integer> named) {
		Set<Integer> order = new LinkedHashSet<>();
		Set<Integer> values = new LinkedHashSet<>(live);
		long unmade = named.stream().filter(id -> !values.contains(id)).count();
		if (values.size() + unmade >= WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID) {
			order.addAll(named);
		}
		order.addAll(values);
		order.addAll(named);
		List<Integer> ids = new ArrayList<>(order);
		int[] numbers = new int[funcIds];
		java.util.Arrays.fill(numbers, -1);
		int next = 0;
		for (int id : ids) {
			numbers[id] = next++;
		}
		for (int id = 0; id < funcIds; id++) {
			if (numbers[id] < 0) {
				numbers[id] = next++;
			}
		}
		return new WasmValueNumbers(numbers);
	}

	/**
	 * A function's number.
	 * @param funcId its funcId, or a negative one, which numbers no function
	 * @return the number
	 */
	int of(int funcId) {
		return funcId >= 0 && funcId < this.numbers.length ? this.numbers[funcId] : funcId;
	}

	@Override
	public int applyAsInt(int funcId) {
		return of(funcId);
	}

	/**
	 * Pushes a function's number.
	 * @param w the writer
	 * @param funcId its funcId
	 * @param late whether the module numbers its values last ({@code Ctx.lateFuncIds})
	 */
	static void write(WasmWriter w, int funcId, boolean late) {
		if (late) {
			WasmLateConstants.write(w, funcId);
			return;
		}
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(funcId);
	}

	/**
	 * Pushes a word that holds a function's number beside something else:
	 * {@code (number << shift) + rest}.
	 * @param w the writer
	 * @param funcId the function's funcId
	 * @param shift the number's lowest bit
	 * @param rest what the word holds besides
	 * @param late whether the module numbers its values last
	 */
	static void writePacked(WasmWriter w, int funcId, int shift, int rest, boolean late) {
		if (!late) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128((funcId << shift) + rest);
			return;
		}
		WasmLateConstants.write(w, funcId);
		if (shift != 0) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(shift);
			w.write(Instruction.I32_SHL);
		}
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(rest);
		w.write(Instruction.I32_ADD);
	}

}
