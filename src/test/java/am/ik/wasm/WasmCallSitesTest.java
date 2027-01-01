package am.ik.wasm;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link WasmCallSites} takes from the calls of a function and what it has to leave,
 * behind {@link WasmDeadEnds}, on modules of
 * {@link WasmUntargetedBlocksTest#module(List)}, a function a line: the first is the one
 * called.
 */
class WasmCallSitesTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("modules")
	void aFunctionDoesWhatEveryCallOfItDoes(String what, String functions, String left) {
		byte[] module = WasmUntargetedBlocksTest.module(functions.lines().toList());
		assertThat(functions(module)).isEqualTo(functions);
		WasmLadderArmsTest.validate(module);

		byte[] marked = WasmDeadEnds.mark(module);
		byte[] absorbed = WasmCallSites.absorb(marked);

		WasmLadderArmsTest.validate(marked);
		WasmLadderArmsTest.validate(absorbed);
		assertThat(functions(absorbed)).isEqualTo(left.isEmpty() ? functions : left);
		for (int threads : new int[] { 1, 8 }) {
			assertThat(WasmCallSites.absorb(marked, threads)).isEqualTo(absorbed);
		}
	}

	private static String functions(byte[] module) {
		return String.join("\n", WasmUntargetedBlocksTest.functions(module)) + "\n";
	}

	// What there is and what is left of it, nothing where that is all.
	static Stream<Arguments> modules() {
		return Stream.of(Arguments.of("an argument the body never reads, a constant, one passed twice", """
				i32 i32 i32 i32 -> i32: local.get 1, local.get 2, i32.add, local.get 3, i32.add, end
				i32 -> i32: local.get 0, i32.const 7, local.get 0, i32.const 0, call_indirect 0, local.tee 1, \
				local.get 1, call 0, end
				i32 -> i32: i32.const 1, i32.const 7, local.get 0, local.get 0, call 0, end
				""", """
				i32 -> i32: i32.const 7, local.get 0, i32.add, local.get 0, i32.add, end
				i32 -> i32: local.get 0, i32.const 0, call_indirect 0, call 0, end
				i32 -> i32: local.get 0, call 0, end
				"""), Arguments.of("ones the body stores into, one only itself is passed on", """
				i32 i32 i32 -> i32: local.get 1, i32.const 5, i32.add, local.set 1, local.get 1, if i32, \
				local.get 1, local.get 1, local.get 2, call 0, else, i32.const 1, end, local.get 0, local.get 1, \
				i32.add, i32.add, end
				i32 -> i32: local.get 0, local.get 0, i32.const 60, call 0, end
				""", """
				i32 -> i32: local.get 0, i32.const 5, i32.add, local.tee 1, if i32, local.get 1, call 0, else, \
				i32.const 1, end, local.get 0, local.get 1, i32.add, i32.add, end
				i32 -> i32: local.get 0, call 0, end
				"""), Arguments.of("not two that held one value and may not, nor the two one call leaves", """
				i32 eqref eqref -> i32: local.get 0, local.get 1, ref.is_null, i32.add, local.get 2, ref.is_null, \
				i32.add, end
				i32 -> i32: local.get 0, ref.i31, local.tee 2, local.set 3, local.get 0, if, ref.null, \
				local.set 2, end, local.get 0, local.get 2, local.get 3, call 0, end
				i32 eqref eqref -> i32: local.get 0, local.get 1, ref.is_null, i32.add, local.get 2, ref.is_null, \
				i32.add, end
				i32 -> i32: local.get 0, ref.i31, local.get 0, ref.i31, call 4, local.set 2, local.set 3, \
				local.get 0, local.get 2, local.get 3, call 2, end
				eqref eqref -> eqref eqref: local.get 0, local.get 1, end
				""", """
				i32 eqref eqref -> i32: local.get 0, local.get 2, ref.is_null, i32.add, local.get 1, ref.is_null, \
				i32.add, end
				i32 -> i32: local.get 0, local.get 0, ref.i31, local.tee 1, local.get 0, if, ref.null, \
				local.set 1, end, local.get 1, call 0, end
				i32 eqref eqref -> i32: local.get 0, local.get 2, ref.is_null, i32.add, local.get 1, ref.is_null, \
				i32.add, end
				i32 -> i32: local.get 0, local.get 0, ref.i31, local.get 0, ref.i31, call 4, call 2, end
				eqref eqref -> eqref eqref: local.get 0, local.get 1, end
				"""), Arguments.of("in front, an operand of it the parameter", """
				i32 i32 -> i32: local.get 0, local.get 1, i32.add, local.get 1, i32.add, end
				i32 -> i32: local.get 0, i32.const 5, i32.const 0, call_indirect 0, call 0, end
				i32 -> i32: i32.const 9, local.get 0, i32.const 0, call_indirect 0, call 0, end
				""", """
				i32 i32 -> i32: local.get 0, local.get 1, i32.const 0, call_indirect 0, local.tee 2, i32.add, \
				local.get 2, i32.add, end
				i32 -> i32: local.get 0, i32.const 5, call 0, end
				i32 -> i32: i32.const 9, local.get 0, call 0, end
				"""), Arguments.of("in front of the last argument", """
				i32 i32 -> i32: local.get 0, local.get 1, i32.add, local.get 1, i32.add, end
				i32 -> i32: i32.const 5, i32.const 0, call_indirect 0, local.get 0, call 0, end
				i32 -> i32: local.get 0, i32.const 0, call_indirect 0, i32.const 9, call 0, end
				""", """
				i32 i32 -> i32: local.get 0, i32.const 0, call_indirect 0, local.get 1, i32.add, local.get 1, \
				i32.add, end
				i32 -> i32: i32.const 5, local.get 0, call 0, end
				i32 -> i32: local.get 0, i32.const 9, call 0, end
				"""), Arguments.of("not in front of a global's value", """
				i32 i32 -> i32: local.get 0, local.get 1, i32.add, local.get 1, i32.add, end
				i32 -> i32: i32.const 5, i32.const 0, call_indirect 0, global.get 0, call 0, end
				i32 -> i32: local.get 0, i32.const 0, call_indirect 0, i32.const 9, call 0, end
				""", ""), Arguments.of("behind, on every way out", """
				i32 -> i32: local.get 0, if, local.get 0, i32.const 0, call_indirect 0, return, end, i32.const 1, \
				end
				i32 -> i32: local.get 0, call 0, i32.const 0, call_indirect 0, i32.eqz, end
				i32 -> i32: i32.const 9, call 0, i32.const 0, call_indirect 0, i32.eqz, i32.const 1, i32.add, \
				end
				""", """
				i32 -> i32: local.get 0, if i32, local.get 0, i32.const 0, call_indirect 0, else, i32.const 1, \
				end, i32.const 0, call_indirect 0, i32.eqz, end
				i32 -> i32: local.get 0, call 0, end
				i32 -> i32: i32.const 9, call 0, i32.const 1, i32.add, end
				"""), Arguments.of("behind, over a value under the call's", """
				i32 -> i32: local.get 0, if, local.get 0, i32.const 0, call_indirect 0, return, end, i32.const 1, \
				end
				i32 -> i32: local.get 0, local.get 0, call 0, i32.add, i32.const 0, call_indirect 0, i32.eqz, \
				i32.eqz, i32.eqz, end
				i32 -> i32: i32.const 9, i32.const 8, call 0, i32.add, i32.const 0, call_indirect 0, i32.eqz, \
				i32.eqz, i32.eqz, end
				""", """
				i32 i32 -> i32: local.get 0, local.get 1, if i32, local.get 1, i32.const 0, call_indirect 0, \
				else, i32.const 1, end, i32.add, i32.const 0, call_indirect 0, i32.eqz, i32.eqz, i32.eqz, end
				i32 -> i32: local.get 0, local.get 0, call 0, end
				i32 -> i32: i32.const 9, i32.const 8, call 0, end
				"""), Arguments.of("a call of a caller, only where the function's frame is gone by then", """
				i32 -> i32: local.get 0, i32.const 5, i32.add, end
				i32 -> i32: local.get 0, if, local.get 0, call 0, call 1, i32.eqz, return, end, i32.const 3, end
				i32 -> i32: local.get 0, call 0, call 1, i32.eqz, i32.const 1, i32.add, end
				i32 -> i32: local.get 0, call 0, call 1, i32.eqz, i32.const 2, i32.add, end
				""", """
				i32 -> i32: local.get 0, i32.const 5, i32.add, return_call 1, end
				i32 -> i32: local.get 0, if, local.get 0, call 0, i32.eqz, return, end, i32.const 3, end
				i32 -> i32: local.get 0, call 0, i32.eqz, i32.const 1, i32.add, end
				i32 -> i32: local.get 0, call 0, i32.eqz, i32.const 2, i32.add, end
				"""), Arguments.of("not one that leaves nothing, over what the function does", """
				i32 -> i32: local.get 0, i32.const 5, i32.add, end
				 -> : global.get 0, if, global.get 0, call 2, drop, i32.const 6, call 2, local.set 0, end, end
				i32 -> i32: local.get 0, call 0, call 1, i32.const 1, i32.add, end
				i32 -> i32: local.get 0, call 0, call 1, i32.const 2, i32.add, end
				""", ""), Arguments.of("not a call out of a try_table in front of a tail call", """
				i32 -> i32: local.get 0, end
				i32 -> i32: block i32, try_table i32 catch 1 0, local.get 0, i32.const 0, call_indirect 0, \
				return_call 0, end, end, end
				i32 -> i32: block i32, try_table i32 catch 1 0, i32.const 5, i32.const 0, call_indirect 0, \
				return_call 0, end, end, end
				""", ""), Arguments.of("the arguments in the order the calls compute them", """
				i32 i32 i32 -> i32: local.get 0, i32.eqz, if, local.get 1, local.get 2, local.get 0, call 0, \
				return, end, local.get 1, local.get 2, i32.eqz, i32.add, end
				i32 -> i32: local.get 0, i32.const 0, call_indirect 0, local.set 1, i32.const 5, i32.const 0, \
				call_indirect 0, i32.eqz, local.get 1, local.get 0, call 0, end
				i32 -> i32: i32.const 6, i32.const 0, call_indirect 0, local.set 1, i32.const 7, i32.const 0, \
				call_indirect 0, local.get 1, i32.const 8, call 0, end
				i32 -> i32: i32.const 6, i32.const 0, call_indirect 0, local.tee 1, i32.const 7, i32.const 0, \
				call_indirect 0, local.get 1, i32.eqz, call 0, end
				""", """
				i32 i32 i32 -> i32: local.get 1, i32.eqz, if, local.get 2, local.get 0, local.get 1, \
				return_call 0, end, local.get 0, local.get 2, i32.eqz, i32.add, end
				i32 -> i32: local.get 0, i32.const 0, call_indirect 0, i32.const 5, i32.const 0, \
				call_indirect 0, i32.eqz, local.get 0, call 0, end
				i32 -> i32: i32.const 6, i32.const 0, call_indirect 0, i32.const 7, i32.const 0, \
				call_indirect 0, i32.const 8, call 0, end
				i32 -> i32: i32.const 6, i32.const 0, call_indirect 0, local.tee 1, local.set 2, i32.const 7, \
				i32.const 0, call_indirect 0, local.get 2, local.get 1, i32.eqz, call 0, end
				"""), Arguments.of("not where more of them compute them as they are", """
				i32 i32 i32 -> i32: local.get 0, i32.eqz, local.get 1, i32.add, local.get 2, i32.eqz, i32.add, end
				i32 -> i32: local.get 0, i32.const 0, call_indirect 0, local.set 1, i32.const 5, i32.const 0, \
				call_indirect 0, i32.eqz, local.get 1, local.get 0, call 0, end
				i32 -> i32: i32.const 6, i32.const 0, call_indirect 0, i32.const 7, i32.const 0, \
				call_indirect 0, i32.const 8, call 0, end
				i32 -> i32: i32.const 7, i32.const 0, call_indirect 0, i32.const 8, i32.const 0, \
				call_indirect 0, i32.eqz, i32.const 8, call 0, end
				""", ""), Arguments.of("nothing behind one that never returns", """
				i32 -> i32: local.get 0, if, local.get 0, throw 1, end, local.get 0, i32.eqz, call 0, end
				i32 -> i32: local.get 0, if i32, local.get 0, call 0, i32.eqz, else, local.get 0, i32.const 0, \
				call_indirect 0, end, end
				i32 -> i32: local.get 0, if, local.get 0, call 0, drop, global.get 0, return, end, i32.const 9, end
				i32 -> i32: local.get 0, if, local.get 0, call 0, drop, else, i32.const 5, throw 1, end, \
				i32.const 0, call 1, end
				i32 -> i32: block, local.get 0, br_if 0, local.get 0, call 0, drop, end, local.get 0, call 2, end
				i32 -> i32: local.get 0, if, local.get 0, return_call 4, end, local.get 0, call 3, end
				i32 -> i32: local.get 0, call 5, i32.eqz, end
				i32 -> i32: local.get 0, call 6, return_call 7, end
				i32 -> i32: local.get 0, if, local.get 0, call 7, drop, end, local.get 0, call 6, end
				""", """
				i32 -> i32: local.get 0, if, local.get 0, throw 1, end, local.get 0, i32.eqz, call 0, end
				i32 -> i32: local.get 0, if i32, local.get 0, call 0, else, local.get 0, i32.const 0, \
				call_indirect 0, end, end
				i32 -> i32: local.get 0, if, local.get 0, call 0, unreachable, end, i32.const 9, end
				i32 -> i32: local.get 0, if, local.get 0, call 0, unreachable, else, i32.const 5, throw 1, end, \
				unreachable, end
				i32 -> i32: block, local.get 0, br_if 0, local.get 0, call 0, unreachable, end, local.get 0, \
				call 2, end
				i32 -> i32: local.get 0, if, local.get 0, return_call 4, end, local.get 0, call 3, end
				i32 -> i32: local.get 0, call 5, i32.eqz, end
				i32 -> i32: local.get 0, call 6, return_call 7, end
				i32 -> i32: local.get 0, if, local.get 0, call 7, unreachable, end, local.get 0, call 6, end
				"""));
	}

}
