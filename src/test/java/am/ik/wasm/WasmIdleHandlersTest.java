package am.ik.wasm;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which {@code try_table}s are blocks, over modules written as
 * {@link WasmUntargetedBlocksTest} writes them, whose tags 0 and 1 go with the last
 * instruction that names one. The functions behind the first are the ones it calls.
 */
class WasmIdleHandlersTest {

	private static final String HANDLED = "block i32, try_table i32 catch 0 0, %s, end, end, end";

	private static final String PLAIN = "block i32, block i32, %s, end, end, end";

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodies")
	void aHandlerNothingThrowsToIsABlock(String what, List<String> functions, List<String> left, boolean tagged) {
		byte[] module = WasmUntargetedBlocksTest.module(functions.stream().map(body -> "i32 -> i32: " + body).toList());
		WasmLadderArmsTest.validate(module);

		byte[] rewritten = WasmIdleHandlers.drop(module, (from, field) -> false);

		WasmLadderArmsTest.validate(rewritten);
		assertThat(WasmUntargetedBlocksTest.functions(rewritten))
			.isEqualTo(left.stream().map(body -> "i32 -> i32: " + body).toList());
		assertThat(WasmSections.find(WasmSections.parseSections(rewritten), 13) != null).isEqualTo(tagged);
	}

	static Stream<Arguments> bodies() {
		String call = "local.get 0, call 1";
		String quiet = "local.get 0, end";
		String loud = "local.get 0, throw 0, end";
		String nested = "block i32, try_table i32 catch 0 0, block i32, try_table i32 catch 1 0, local.get 0, end, end, "
				+ "throw 0, end, end, end";
		return Stream.of(
				Arguments.of("around a call of what only returns", List.of(HANDLED.formatted(call), quiet),
						List.of(PLAIN.formatted(call), quiet), false),
				Arguments.of("around a call of what calls a throw",
						List.of(HANDLED.formatted(call), "local.get 0, call 2, end", loud),
						List.of(HANDLED.formatted(call), "local.get 0, call 2, end", loud), true),
				Arguments.of("around a call of a function value",
						List.of(HANDLED.formatted("local.get 0, i32.const 0, call_indirect 0")),
						List.of(HANDLED.formatted("local.get 0, i32.const 0, call_indirect 0")), true),
				Arguments.of("the inner of two", List.of(nested),
						List.of(nested.replace("try_table i32 catch 1 0", "block i32")), true),
				Arguments.of("beside a throw outside it",
						List.of("block i32, try_table i32 catch 0 0, local.get 0, end, end, throw 1, end"),
						List.of("block i32, block i32, local.get 0, end, end, throw 1, end"), true),
				Arguments.of("no handler at all", List.of(quiet), List.of(quiet), false));
	}

}
