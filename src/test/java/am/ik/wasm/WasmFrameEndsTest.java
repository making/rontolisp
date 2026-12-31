package am.ik.wasm;

import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link WasmFrameEnds}, {@link WasmFrameParams}, {@link WasmNullBranches},
 * {@link WasmOperandOrder} and {@link WasmLocalSink} spell in fewer bytes and what they
 * have to leave, each on the one function of
 * {@link WasmUntargetedBlocksTest#module(String)}.
 */
class WasmFrameEndsTest {

	private static final UnaryOperator<byte[]> ENDS = WasmFrameEnds::shorten;

	private static final UnaryOperator<byte[]> PARAMS = module -> WasmFrameParams
		.enter(WasmFrameEnds.shorten(WasmLocalSink.sink(module)));

	private static final UnaryOperator<byte[]> NULLS = WasmNullBranches::rewrite;

	private static final UnaryOperator<byte[]> ORDER = module -> WasmOperandOrder.order(module, false);

	private static final UnaryOperator<byte[]> STORES = WasmLocalSink::sink;

	@ParameterizedTest(name = "{0}")
	@MethodSource({ "ends", "held", "nulls", "order", "params", "stores" })
	void spellsAFramesEndInFewerBytes(String what, UnaryOperator<byte[]> pass, String body, String left) {
		byte[] module = WasmUntargetedBlocksTest.module(body);
		assertThat(WasmUntargetedBlocksTest.code(module)).isEqualTo(body);
		WasmLadderArmsTest.validate(module);

		byte[] rewritten = pass.apply(module);

		WasmLadderArmsTest.validate(rewritten);
		assertThat(WasmUntargetedBlocksTest.code(rewritten)).isEqualTo(left);
	}

	/** Whose stores all move at once, where a short body has each tried. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("params")
	void aFrameOfALongBodyTakesTheSameValues(String what, UnaryOperator<byte[]> pass, String body, String left) {
		String front = "i32.const 1, call 0, if, i32.const 2, " + "call 0, ".repeat(5_000) + "return_call 0, end, ";

		byte[] rewritten = pass.apply(WasmUntargetedBlocksTest.module(front + body));

		assertThat(WasmUntargetedBlocksTest.code(rewritten)).isEqualTo(front + left);
	}

	static Stream<Arguments> ends() {
		return Stream.of(
				Arguments.of("a branch where control goes, and one an if ends in", ENDS,
						"block i32, local.get 0, if, i32.const 1, local.set 1, i32.const 4, br 1, end, i32.const 5, "
								+ "local.set 1, i32.const 6, br 0, end, local.get 1, i32.add, end",
						"local.get 0, if i32, i32.const 1, local.set 1, i32.const 4, else, i32.const 5, "
								+ "local.set 1, i32.const 6, end, local.get 1, i32.add, end"),
				Arguments.of("a call in front of a return, outside a try_table", ENDS,
						"block, block i32, try_table i32 catch 1 0, local.get 0, if, local.get 0, call 0, return, end, "
								+ "i32.const 1, call 0, end, end, local.set 1, end, local.get 1, if, local.get 1, call 0, "
								+ "return, end, i32.const 2, end",
						"block i32, try_table i32 catch 1 0, local.get 0, if, local.get 0, call 0, return, end, "
								+ "i32.const 1, call 0, end, end, local.tee 1, if, local.get 1, return_call 0, end, "
								+ "i32.const 2, end"),
				Arguments.of("what both arms end in, over a value each computes", ENDS,
						"local.get 0, if i32, i32.const 1, call 0, i32.const 9, i32.add, call 0, else, i32.const 2, "
								+ "i32.const 9, i32.add, call 0, end, end",
						"local.get 0, if i32, i32.const 1, call 0, else, i32.const 2, end, i32.const 9, i32.add, "
								+ "call 0, end"),
				Arguments.of("what an arm that leaves and the frame behind it end in", ENDS,
						"local.get 0, if, i32.const 1, local.set 1, local.get 1, call 0, i32.const 3, i32.add, return, end, "
								+ "i32.const 2, local.set 1, local.get 1, call 0, i32.const 3, i32.add, end",
						"local.get 0, if i32, i32.const 1, else, i32.const 2, end, call 0, i32.const 3, i32.add, end"),
				Arguments.of("what arms in a row end in, more of it the last ones", ENDS,
						"local.get 0, if, i32.const 1, call 0, i32.const 3, i32.add, return, end, local.get 1, if, "
								+ "i32.const 2, i32.const 9, i32.add, call 0, call 0, i32.const 3, i32.add, return, end, "
								+ "i32.const 5, i32.const 9, i32.add, call 0, call 0, i32.const 3, i32.add, end",
						"local.get 0, if i32, i32.const 1, else, local.get 1, if i32, i32.const 2, else, i32.const 5, end, "
								+ "i32.const 9, i32.add, call 0, end, call 0, i32.const 3, i32.add, end"),
				Arguments.of("a value dropped behind a frame", ENDS,
						"block i32, local.get 0, if, i32.const 1, br 1, end, i32.const 0, call 0, local.tee 1, end, drop, "
								+ "loop i32, local.get 1, br_if 0, i32.const 2, end, drop, local.get 1, end",
						"local.get 0, if, else, i32.const 0, call 0, local.set 1, end, loop, local.get 1, "
								+ "br_if 0, end, local.get 1, end"),
				Arguments.of("a value nothing but a drop takes", ENDS,
						"local.get 0, local.get 1, i32.add, drop, local.get 0, call 0, drop, local.get 1, end",
						"local.get 0, call 0, drop, local.get 1, end"),
				Arguments.of("a condition two tests make, asked by an if", ENDS,
						"local.get 0, if i32, local.get 1, call 0, else, i32.const 0, end, if, i32.const 5, local.set 1, end, "
								+ "local.get 1, end",
						"local.get 0, if, local.get 1, call 0, if, i32.const 5, local.set 1, end, end, "
								+ "local.get 1, end"),
				Arguments.of("a condition two tests make, asked by a br_if", ENDS,
						"block, local.get 0, if i32, i32.const 1, else, local.get 1, call 0, end, br_if 0, i32.const 5, "
								+ "local.set 1, end, local.get 1, end",
						"block, local.get 0, br_if 0, local.get 1, call 0, br_if 0, i32.const 5, local.set 1, "
								+ "end, local.get 1, end"),
				Arguments.of("two tests of which the second does nothing else", ENDS,
						"local.get 0, i32.eqz, if i32, local.get 1, i32.eqz, else, i32.const 0, end, end",
						"local.get 0, i32.eqz, local.get 1, i32.eqz, i32.and, end"),
				Arguments.of("not joined where the constant is another number", ENDS,
						"local.get 0, i32.eqz, if i32, local.get 1, i32.eqz, else, i32.const 200, end, end",
						"i32.const 200, local.get 0, br_if 0, drop, local.get 1, i32.eqz, end"),
				Arguments.of("tests nested in each other's arms, answering the same", ENDS,
						"local.get 0, call 0, if i32, local.get 0, call 0, if i32, local.get 0, call 0, if i32, "
								+ "local.get 1, call 0, else, i32.const 200, end, else, i32.const 200, end, else, "
								+ "i32.const 200, end, end",
						"i32.const 200, local.get 0, call 0, i32.eqz, br_if 0, local.get 0, call 0, i32.eqz, "
								+ "br_if 0, local.get 0, call 0, i32.eqz, br_if 0, local.get 1, return_call 0, end"),
				Arguments.of("ifs that leave with the same constant", ENDS,
						"local.get 0, call 0, if, i32.const 7, return, end, local.get 1, call 0, if, i32.const 7, return, end, "
								+ "local.get 1, call 0, local.set 1, i32.const 7, end",
						"local.get 0, call 0, if, else, local.get 1, call 0, br_if 0, local.get 1, call 0, drop, end, "
								+ "i32.const 7, end"),
				Arguments.of("a loop a br_if of the negation leaves", ENDS,
						"block, loop, local.get 0, i32.eqz, br_if 1, local.get 0, call 0, local.set 0, br 0, end, end, "
								+ "local.get 1, end",
						"loop, local.get 0, if, local.get 0, call 0, local.set 0, br 1, end, end, local.get 1, "
								+ "end"),
				Arguments.of("an if a block ends in, the condition negated", ENDS,
						"block, local.get 0, call 0, br_if 0, i32.const 5, local.set 1, local.get 0, i32.eqz, if, "
								+ "i32.const 4, call 0, local.set 1, end, end, local.get 1, end",
						"block, local.get 0, call 0, br_if 0, i32.const 5, local.set 1, local.get 0, br_if 0, "
								+ "i32.const 4, call 0, local.set 1, end, local.get 1, end"),
				Arguments.of("ones the arms of an if end in, of a comparison and with nothing in an arm", ENDS,
						"local.get 0, if, local.get 1, local.get 0, i32.lt_s, if, local.get 0, call 0, local.set 1, end, "
								+ "else, local.get 0, call 0, if, else, i32.const 4, call 0, local.set 1, end, end, "
								+ "local.get 1, end",
						"local.get 0, if, local.get 1, local.get 0, i32.ge_s, br_if 0, local.get 0, call 0, "
								+ "local.set 1, else, local.get 0, call 0, br_if 0, i32.const 4, call 0, local.set 1, end, "
								+ "local.get 1, end"),
				Arguments.of("an if with nothing in an arm, asked by a comparison", ENDS,
						"local.get 1, local.get 0, i32.lt_s, if, else, i32.const 4, call 0, local.set 1, end, local.get 1, "
								+ "end",
						"local.get 1, local.get 0, i32.ge_s, if, i32.const 4, call 0, local.set 1, end, local.get 1, "
								+ "end"),
				Arguments.of("drops in front of a transfer, but where one takes from under them", ENDS,
						"local.get 0, call 0, drop, local.get 0, local.get 1, call 0, drop, local.get 1, call 0, i32.add, "
								+ "local.get 0, call 0, drop, call 0, end",
						"local.get 0, call 0, local.get 0, local.get 1, call 0, drop, local.get 1, call 0, "
								+ "i32.add, local.get 0, call 0, drop, return_call 0, end"),
				Arguments.of("drops in front of a tail call through the table, a store and its load around one", ENDS,
						"local.get 0, call 0, local.get 0, local.get 0, call_indirect 0, local.set 1, drop, local.get 1, "
								+ "i32.const 0, return_call_indirect 0, end",
						"local.get 0, call 0, local.get 0, local.get 0, call_indirect 0, i32.const 0, "
								+ "return_call_indirect 0, end"),
				Arguments.of("of ten drops the last eight, however many rounds", ENDS,
						"local.get 0, call 0, drop, ".repeat(10) + "local.get 0, call 0, end",
						"local.get 0, call 0, drop, ".repeat(2) + "local.get 0, call 0, ".repeat(8)
								+ "local.get 0, return_call 0, end"),
				Arguments.of("stores nothing reads", ENDS,
						"local.get 0, call 0, local.set 1, local.get 0, local.tee 1, end",
						"local.get 0, call 0, drop, local.get 0, end"));
	}

	static Stream<Arguments> held() {
		String made = "local.get 0, call 0, ";
		String stored = made + "local.set 1, ";
		String run = "local.get 0, call 0, drop, ";
		String handled = "block, try_table catch_all 0, " + stored + run + "local.get 1, call 0, return, end, end, ";
		String either = stored + "local.get 0, if, i32.const 2, call 0, local.set 1, end, local.get 1, call 0, drop, "
				+ "i32.const 1, end";
		String read = stored + "local.get 0, if, i32.const 2, call 0, local.set 0, end, local.get 0, local.get 1, "
				+ "i32.add, end";
		String framed = stored + "block i32, i32.const 7, local.get 0, br_if 0, drop, i32.const 3, call 0, end, "
				+ "local.get 1, i32.add, end";
		String sum = "i32.add, ";
		return Stream.of(Arguments.of("a value stored and loaded once, a call between", ENDS,
				stored + run + "local.get 1, i32.const 1, i32.add, end", made + run + "i32.const 1, i32.add, end"),
				Arguments.of("over frames a branch, a throw and tail calls leave", ENDS,
						stored + "loop, local.get 0, if, local.get 0, throw 1, end, block, ref.null, br_on_null 0, "
								+ "local.get 0, ref.null 0, return_call_ref 0, end, block eqref, ref.null, "
								+ "br_on_non_null 0, local.get 0, i32.const 0, return_call_indirect 0, end, drop, "
								+ "local.get 0, br_if 0, end, local.get 1, i32.const 1, i32.add, end",
						made + "loop, local.get 0, if, local.get 0, throw 1, end, block, ref.null, br_on_null 0, "
								+ "local.get 0, ref.null 0, return_call_ref 0, end, block eqref, ref.null, "
								+ "br_on_non_null 0, local.get 0, i32.const 0, return_call_indirect 0, end, drop, "
								+ "local.get 0, br_if 0, end, i32.const 1, i32.add, end"),
				Arguments.of("stored on the way where another path reads it", ENDS,
						stored + "local.get 0, if, local.get 1, return, end, local.get 1, i32.const 1, i32.add, end",
						made + "local.tee 1, local.get 0, if, local.get 1, return, end, i32.const 1, i32.add, end"),
				Arguments.of("and where the handler of a call does", ENDS, handled + "local.get 1, end",
						"block, try_table catch_all 0, " + made + "local.tee 1, " + run
								+ "call 0, return, end, end, local.get 1, end"),
				Arguments.of("not where it does not", ENDS, handled + "i32.const 1, end",
						"block, try_table catch_all 0, " + made + run + "call 0, return, end, end, i32.const 1, end"),
				Arguments.of("not one that may be another by then", ENDS, either, either),
				Arguments.of("a local that is never null, read elsewhere too", ENDS,
						"i32.const 1, ref.i31, local.set 4, local.get 0, if, local.get 4, ref.is_null, return_call 0, "
								+ "end, local.get 4, ref.is_null, end",
						"i32.const 1, ref.i31, local.tee 1, local.get 0, if, local.get 1, ref.is_null, return_call 0, "
								+ "end, ref.is_null, end"),
				Arguments.of("the operands in front of the load, ahead of it", ENDS,
						stored + run + "local.get 0, i32.eqz, local.get 1, i32.add, end",
						"local.get 0, i32.eqz, " + made + run + "i32.add, end"),
				Arguments.of("not where what runs changes them", ENDS, read, read),
				Arguments.of("nor where one of them calls, in a frame", ENDS, framed, framed),
				Arguments.of("the operands it takes from under the value, behind it", ENDS,
						"local.get 0, i32.const 4, call 0, local.set 1, call 0, drop, local.get 1, end",
						"i32.const 4, call 0, local.get 0, call 0, drop, end"),
				Arguments.of("one of two that stand in each other's way", ENDS,
						stored + "i32.const 3, call 0, local.set 0, local.get 1, call 0, drop, local.get 0, end",
						made + "i32.const 3, call 0, local.set 0, call 0, drop, local.get 0, end"),
				Arguments.of("two over an operand of a local stored again on the way", ENDS,
						stored + "local.get 0, i32.const 5, call 0, ref.i31, local.set 2, " + made
								+ "local.set 0, local.get 1, local.get 2, ref.is_null, i32.add, i32.add, local.get 0, "
								+ "i32.add, end",
						"local.get 0, " + made + "i32.const 5, call 0, ref.i31, " + made
								+ "local.set 0, ref.is_null, i32.add, i32.add, local.get 0, i32.add, end"),
				Arguments.of("over fourteen values", ENDS,
						made.repeat(14) + stored + run + "local.get 1, " + sum.repeat(14) + "end",
						made.repeat(15) + run + sum.repeat(14) + "end"),
				Arguments.of("not over fifteen", ENDS,
						made.repeat(15) + stored + run + "local.get 1, " + sum.repeat(15) + "end",
						made.repeat(15) + stored + run + "local.get 1, " + sum.repeat(15) + "end"));
	}

	static Stream<Arguments> order() {
		return Stream.of(
				Arguments.of("an operand computed ahead of the ones in front of it", ORDER,
						"local.get 0, call 0, local.set 1, i32.const 7, local.get 0, i32.eqz, i32.add, local.get 1, "
								+ "i32.add, end",
						"i32.const 7, local.get 0, i32.eqz, i32.add, local.get 0, call 0, i32.add, end"),
				Arguments.of("the local read again, and what stands in a frame", ORDER,
						"local.get 0, if i32, local.get 0, call 0, else, i32.const 5, end, local.set 1, local.get 0, "
								+ "local.get 1, i32.add, local.get 1, i32.add, end",
						"local.get 0, local.get 0, if i32, local.get 0, call 0, else, i32.const 5, end, local.tee 1, "
								+ "i32.add, local.get 1, i32.add, end"),
				Arguments.of("two operands ahead, of which the body reads one's local elsewhere", ORDER,
						"local.get 0, call 0, local.set 1, i32.const 4, call 0, local.set 0, local.get 1, local.get 0, "
								+ "i32.add, end",
						"local.get 0, call 0, i32.const 4, call 0, local.tee 0, i32.add, end"),
				Arguments.of("not where an operand in front reads what the value stores", ORDER,
						"i32.const 3, local.tee 0, call 0, local.set 1, local.get 0, local.get 1, i32.add, end",
						"i32.const 3, local.tee 0, call 0, local.set 1, local.get 0, local.get 1, i32.add, end"),
				Arguments.of("nor where one of them calls", ORDER,
						"local.get 0, call 0, local.set 1, i32.const 4, call 0, local.get 1, i32.add, end",
						"local.get 0, call 0, local.set 1, i32.const 4, call 0, local.get 1, i32.add, end"),
				Arguments.of("a value the table's function computes", ORDER,
						"local.get 0, local.get 0, call_indirect 0, local.set 1, local.get 0, local.get 1, i32.add, end",
						"local.get 0, local.get 0, local.get 0, call_indirect 0, i32.add, end"),
				Arguments.of("which may store the global an operand reads", ORDER,
						"local.get 0, local.get 0, call_indirect 0, local.set 1, global.get 0, local.get 1, i32.add, end",
						"local.get 0, local.get 0, call_indirect 0, local.set 1, global.get 0, local.get 1, i32.add, end"));
	}

	static Stream<Arguments> params() {
		String x = "block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, ";
		String asked = "ref.is_null, local.get 0, br_if 0, i32.const 3, i32.add, end, ";
		String stored = x + "local.set 2, block i32, local.get 2, " + asked;
		String behind = "drop, " + x + "local.tee 2, ref.is_null, local.get 2, ref.is_null, i32.add, end";
		String between = "i32.const 4, call 0, local.get 1, i32.add, if";
		String arms = " i32, local.get 1, i32.eqz, else, local.get 1, i32.const 3, i32.add, end, end";
		String leaving = "i32.const 4, call 0, if, local.get 1, call 0, return, end, ";
		String over = "i32.const 4, call 0, if (i32) i32, return_call 0, end, ";
		String pair = "local.get 0, if i32, i32.const 7, local.get 1, call 0, i32.add, else, i32.const 7, local.get 1, "
				+ "i32.add, end, call 0, drop, ";
		String taken = "i32.const 7, local.get 1, local.get 0, if (i32 i32) i32, call 0, i32.add, else, i32.add, end, "
				+ "call 0, ";
		String nested = "local.get 0, call 0, if i32, local.get 0, call 0, if i32, i32.const 7, call 0, else, "
				+ "i32.const 7, local.get 0, i32.add, end, local.get 1, i32.and, else, i32.const 7, local.get 1, "
				+ "i32.add, end, call 0, drop, ";
		String round = "local.get 0, call 0, local.set 1, loop, local.get 1, call 0, local.tee 1, br_if 0, end, "
				+ "local.get 1, i32.const 3, i32.add, end";
		String neverNull = ("i32.const 1, ref.i31, local.set 4, loop, local.get 4, ref.is_null, if, i32.const 2, "
				+ "ref.i31, local.set 4, br 1, end, end, ")
			.repeat(4) + "local.get 4, ref.is_null, end";
		String over4 = "i32.const 4, local.get 0, call 0, local.tee 1, i32.add, if" + arms;
		String inLoop = "local.get 0, if i32, local.get 1, i32.eqz, else, loop, i32.const 2, call 0, local.set 1, "
				+ "local.get 1, br_if 0, end, local.get 1, call 0, end, end";
		String named = "local.get 0, if i32, global.get 0, i32.eqz, else, global.get 0, call 0, end, if, local.get 0, "
				+ "local.get 0, br_if 0, return, end, local.get 0, i32.eqz, end";
		String handler = "i32.const 7, call 0, local.set 1, block, try_table catch_all 0, local.get 0, call 0, "
				+ "local.set 1, i32.const 4, call 0, if, local.get 1, i32.const 3, i32.add, return, end, i32.const 5, "
				+ "return, end, end, local.get 1, end";
		String branch = "local.get 0, call 0, drop, block, block, local.get 0, call 0, local.set 1, local.get 0, "
				+ "i32.eqz, if, i32.const 4, call 0, br_if 2, i32.const 6, call 0, br_if 1, i32.const 8, call 0, drop, "
				+ "end, i32.const 4, call 0, if, local.get 1, call 0, drop, i32.const 1, local.set 1, end, end, "
				+ "i32.const 9, call 0, drop, end, local.get 1, end";
		String early = "block, local.get 0, call 0, local.set 1, i32.const 9, call 0, if i32, i32.const 4, call 0, "
				+ "br_if 1, local.get 1, call 0, else, i32.const 5, call 0, local.get 1, i32.add, end, call 0, "
				+ "local.set 1, end, i32.const 8, local.get 1, i32.add, call 0, local.get 1, i32.add, end";
		String second = "i32.const 7, call 0, if, local.get 0, call 0, drop, end, i32.const 1, end";
		return Stream.of(Arguments.of("a value both arms load first", PARAMS,
				"local.get 0, call 0, local.set 1, local.get 0, if i32, local.get 1, i32.eqz, else, local.get 1, "
						+ "i32.const 3, i32.add, end, end",
				"local.get 0, call 0, local.get 0, if (i32) i32, i32.eqz, else, i32.const 3, i32.add, end, end"),
				Arguments.of("one an arm loads again and the other does not", PARAMS,
						"local.get 0, call 0, local.set 1, local.get 0, if i32, local.get 1, call 0, local.get 1, "
								+ "i32.add, else, local.get 0, call 0, end, end",
						"local.get 0, call 0, local.get 0, if (i32) i32, local.tee 1, call 0, local.get 1, i32.add, "
								+ "else, local.get 0, return_call 0, end, end"),
				Arguments.of("one an if with one arm loads, a frame in front of it", PARAMS,
						"local.get 0, call 0, local.set 1, block, local.get 0, br_if 0, i32.const 4, call 0, drop, end, "
								+ "local.get 0, if, local.get 1, call 0, drop, end, i32.const 5, end",
						"local.get 0, call 0, local.get 0, i32.eqz, if, i32.const 4, call 0, drop, end, local.get 0, "
								+ "if (i32), call 0, drop, else, drop, end, i32.const 5, end"),
				Arguments.of("one a try_table loads", PARAMS,
						"block, local.get 0, call 0, local.set 1, try_table catch_all 0, local.get 1, call 0, drop, end, "
								+ "end, i32.const 1, end",
						"block, local.get 0, call 0, try_table (i32) catch_all 0, call 0, drop, end, end, i32.const 1, end"),
				Arguments.of("one the condition loads too", PARAMS,
						"local.get 0, call 0, local.set 1, " + between + arms,
						"local.get 0, call 0, local.tee 1, " + between
								+ " (i32) i32, i32.eqz, else, i32.const 3, i32.add, end, end"),
				Arguments.of("one from further up, an arm's load behind a call", PARAMS,
						"local.get 0, call 0, local.set 1, i32.const 9, call 0, drop, local.get 0, if i32, local.get 0, "
								+ "call 0, drop, local.get 1, call 0, else, local.get 1, i32.eqz, end, local.get 1, "
								+ "i32.add, end",
						"local.get 0, call 0, local.tee 1, i32.const 9, call 0, drop, local.get 0, if (i32) i32, "
								+ "local.get 0, call 0, drop, call 0, else, i32.eqz, end, local.get 1, i32.add, end"),
				Arguments.of("one the condition stores, its first operand", PARAMS,
						"local.get 0, call 0, local.tee 1, i32.const 4, i32.add, if" + arms,
						"local.get 0, call 0, local.tee 1, local.get 1, i32.const 4, i32.add, if (i32) i32, i32.eqz, else, "
								+ "i32.const 3, i32.add, end, end"),
				Arguments.of("one the arms of two ifs that leave load, and what follows them", PARAMS,
						leaving + leaving + "local.get 1, i32.const 3, i32.add, end",
						"local.get 1, " + over + over + "i32.const 3, i32.add, end"),
				Arguments.of("one an arm only leaves with", PARAMS,
						"block i32, local.get 0, call 0, local.set 1, i32.const 4, call 0, if, local.get 1, br 1, end, "
								+ "i32.const 5, call 0, if, local.get 1, return, end, i32.const 6, call 0, if, local.get 1, "
								+ "br 1, end, local.get 1, call 0, end, i32.const 3, i32.add, end",
						"local.get 0, call 0, i32.const 4, call 0, if (i32) i32, else, i32.const 5, call 0, br_if 1, "
								+ "i32.const 6, call 0, br_if 0, call 0, end, i32.const 3, i32.add, end"),
				Arguments.of("one every way into a loop stores", PARAMS,
						"local.get 0, call 0, local.set 1, loop, local.get 1, if, local.get 1, call 0, local.set 1, "
								+ "br 1, end, end, i32.const 5, end",
						"local.get 0, call 0, loop (i32), local.tee 1, if, local.get 1, call 0, br 1, end, end, "
								+ "i32.const 5, end"),
				Arguments.of("one a loop alone loads, once", PARAMS,
						"local.get 0, call 0, local.set 1, loop, local.get 1, call 0, if, i32.const 4, local.set 1, br 1, "
								+ "end, local.get 0, call 0, if, i32.const 5, local.set 1, br 1, end, end, i32.const 6, end",
						"local.get 0, call 0, loop (i32), call 0, if, i32.const 4, br 1, end, i32.const 5, local.get 0, "
								+ "call 0, br_if 0, drop, end, i32.const 6, end"),
				Arguments.of("one a way into a loop does not store", PARAMS,
						"local.get 0, call 0, local.set 1, loop, local.get 1, call 0, if, i32.const 4, local.set 1, br 1, "
								+ "end, local.get 0, call 0, if, local.get 1, call 0, local.set 0, br 1, end, end, "
								+ "i32.const 6, end",
						"local.get 0, call 0, loop (i32), local.tee 1, call 0, if, i32.const 4, br 1, end, local.get 0, "
								+ "call 0, if, local.get 1, call 0, local.set 0, local.get 1, br 1, end, end, i32.const 6, "
								+ "end"),
				Arguments.of("not one of a loop a br_if goes round", PARAMS, round, round),
				Arguments.of("nor one never null, loaded behind the loop", PARAMS, neverNull,
						neverNull.replace(" 4", " 1")),
				Arguments.of("two values, a type for four frames", PARAMS, pair.repeat(4) + "local.get 0, end",
						taken.repeat(4) + "local.get 0, return, end"),
				Arguments.of("the first of them where the type is more bytes", PARAMS, pair + "local.get 0, end",
						"i32.const 7, local.get 0, if (i32) i32, local.get 1, call 0, i32.add, else, local.get 1, "
								+ "i32.add, end, call 0, drop, local.get 0, end"),
				Arguments.of("one an if in an arm takes, not a second one behind that", PARAMS,
						nested.repeat(4) + "local.get 0, end",
						("i32.const 7, local.get 0, call 0, if (i32) i32, local.get 0, call 0, if (i32) i32, call 0, else, "
								+ "local.get 0, i32.add, end, local.get 1, i32.and, else, local.get 1, i32.add, end, "
								+ "call 0, ")
							.repeat(4) + "local.get 0, return, end"),
				Arguments.of("not one the condition stores over another", PARAMS, over4, over4),
				Arguments.of("nor one an arm stores in front of its load", PARAMS, inLoop,
						inLoop.replace("local.set 1, local.get 1", "local.tee 1")),
				Arguments.of("nor a global something assigns, nor where a branch names the if", PARAMS, named, named),
				Arguments.of("nor where a handler reads the local as it was", PARAMS, handler, handler),
				Arguments.of("nor where a branch goes to a load of it", PARAMS, branch, branch),
				Arguments.of("nor where an arm goes there before its own load, beside one", PARAMS,
						"local.get 0, call 0, local.set 1, local.get 0, if, local.get 1, call 0, drop, end, " + early,
						"local.get 0, call 0, local.get 0, if (i32), call 0, drop, else, drop, end, " + early),
				Arguments.of("nor the second of two the frames take in the order of the stores", PARAMS,
						"local.get 0, call 0, local.set 1, i32.const 5, call 0, local.set 0, i32.const 6, call 0, if, "
								+ "local.get 1, call 0, drop, end, " + second,
						"local.get 0, call 0, i32.const 5, call 0, local.set 0, i32.const 6, call 0, if (i32), call 0, "
								+ "drop, else, drop, end, " + second),
				Arguments.of("nor one an arm loads between another store and its frame", PARAMS,
						"local.get 0, call 0, local.set 1, i32.const 9, call 0, if, i32.const 5, call 0, local.set 0, "
								+ "local.get 1, call 0, if, local.get 0, call 0, drop, end, end, i32.const 1, end",
						"local.get 0, call 0, local.set 1, i32.const 9, call 0, if, i32.const 5, call 0, local.get 1, "
								+ "call 0, if (i32), call 0, drop, else, drop, end, end, i32.const 1, end"),
				Arguments.of("nor where that takes a type of more bytes", PARAMS, stored + behind,
						(stored + behind).replace(" 2", " 1")),
				Arguments.of("a type for two frames", PARAMS, stored + stored + "i32.add, " + behind,
						(x + "block (eqref) i32, " + asked).repeat(2) + "i32.add, " + behind.replace(" 2", " 1")));
	}

	static Stream<Arguments> stores() {
		String twice = "local.get 1, local.get 1, i32.add, end";
		String handled = "block i32, try_table catch 1 0, i32.const 5, local.set 1, local.get 0, %s, end, local.get 1, "
				+ "return, end, local.get 1, i32.add, end";
		String run = "local.get 0, call 0, drop, ";
		String either = "local.get 0, if, i32.const 2, local.set 1, else, i32.const 3, local.set 1, end, " + twice;
		String neverNull = "i32.const 1, ref.i31, local.set 4, local.get 0, if, i32.const 2, ref.i31, local.set 4, else, "
				+ "i32.const 3, ref.i31, local.set 4, end, local.get 4, ref.is_null, local.get 4, ref.is_null, i32.add, "
				+ "end";
		return Stream.of(Arguments.of("a store another follows on every path", STORES,
				"local.get 0, call 0, local.tee 1, call 0, local.set 1, local.get 0, if, i32.const 2, local.set 1, "
						+ "else, i32.const 3, local.set 1, end, " + twice,
				"local.get 0, call 0, call 0, drop, local.get 0, if, i32.const 2, local.set 1, else, "
						+ "i32.const 3, local.set 1, end, " + twice),
				kept("one path of two reads",
						"local.get 0, call 0, local.set 1, local.get 0, if, i32.const 2, local.set 1, end, " + twice),
				kept("a loop's next round reads",
						"i32.const 7, local.set 1, loop, local.get 1, call 0, drop, local.get 0, call 0, local.set 1, "
								+ "local.get 0, br_if 0, end, i32.const 1, end"),
				kept("the handler of a call reads", handled.formatted("call 0, local.set 1")),
				kept("the handler of a call through the table reads",
						handled.formatted("local.get 0, call_indirect 0, local.set 1")),
				kept("the handler of a throw reads", handled.formatted("throw 1")),
				Arguments.of("a store in front of a call whose handler does not read it", STORES,
						"block i32, try_table catch 1 0, i32.const 5, local.set 1, local.get 0, call 0, local.set 1, end, "
								+ twice.replace("end", "return, end, end"),
						"block i32, try_table catch 1 0, local.get 0, call 0, local.set 1, end, "
								+ twice.replace("end", "return, end, end")),
				kept("a branch for a null leads to a read of",
						"block, i32.const 5, local.set 1, ref.null, br_on_null 0, drop, i32.const 6, local.set 1, end, "
								+ twice),
				kept("a branch for a reference leads to a read of",
						"block eqref, i32.const 5, local.set 1, ref.null, br_on_non_null 0, i32.const 6, local.set 1, "
								+ "ref.null, end, drop, " + twice),
				kept("a label of several leads to a read of",
						"block, block, i32.const 5, local.set 1, local.get 0, br_table 0 1, end, i32.const 6, "
								+ "local.set 1, end, " + twice),
				Arguments.of("a store in front of a tail call through the table", STORES,
						"local.get 1, drop, local.get 0, call 0, local.set 1, local.get 0, i32.const 0, "
								+ "return_call_indirect 0, end",
						"local.get 1, drop, local.get 0, call 0, drop, local.get 0, i32.const 0, "
								+ "return_call_indirect 0, end"),
				Arguments.of("a parameter's, and that of a local read as it starts", STORES,
						"local.get 1, local.get 0, call 0, local.tee 0, i32.add, local.tee 1, end",
						"local.get 1, local.get 0, call 0, i32.add, end"),
				Arguments.of("not a store validation asks for, the local never null", STORES, neverNull,
						neverNull.replace(" 4", " 1")),
				Arguments.of("one of a local's values, read once: made there", STORES,
						"i32.const 7, local.set 1, " + run + "local.get 1, call 0, drop, i32.const 8, local.tee 1, "
								+ "call 0, drop, " + run + "local.get 1, call 0, drop, " + either,
						run + "i32.const 7, call 0, drop, i32.const 8, call 0, drop, " + run
								+ "i32.const 8, call 0, drop, " + either),
				kept("a branch over its one read near by leads to another of",
						"block, i32.const 7, local.set 1, local.get 0, br_if 0, local.get 1, call 0, drop, i32.const 6, "
								+ "local.set 1, end, " + twice),
				kept("read once, its operand stored again on the way",
						"local.get 1, i32.const 3, i32.add, local.set 0, i32.const 4, call 0, local.set 1, "
								+ "local.get 0, call 0, drop, local.get 1, call 0, local.set 0, i32.const 5, call 0, "
								+ "drop, " + either));
	}

	private static Arguments kept(String what, String body) {
		return Arguments.of("not a store " + what, STORES, body, body);
	}

	static Stream<Arguments> nulls() {
		String x = "block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, ";
		return Stream.of(
				Arguments.of("the reference or another", NULLS,
						x + "local.tee 2, ref.is_null, if eqref, ref.null, else, local.get 2, end, ref.is_null, end",
						"block eqref, block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, "
								+ "br_on_non_null 0, ref.null, end, ref.is_null, end"),
				Arguments.of("an arm that leaves, the local read later too", NULLS,
						x + "local.tee 2, ref.is_null, if, i32.const 1, return, end, local.get 2, drop, local.get 2, "
								+ "ref.is_null, end",
						"block eqref, block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, "
								+ "local.tee 2, br_on_non_null 0, i32.const 1, return, end, drop, local.get 2, "
								+ "ref.is_null, end"),
				Arguments.of("an arm that stores another", NULLS,
						x + "local.tee 2, ref.is_null, if, ref.null, local.set 2, end, local.get 2, drop, local.get 2, "
								+ "ref.is_null, end",
						"block eqref, block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, "
								+ "br_on_non_null 0, ref.null, end, local.tee 2, drop, local.get 2, ref.is_null, end"),
				Arguments.of("the null a branch out of the arm takes to a read of the local", NULLS,
						"block, " + x
								+ "local.tee 2, ref.is_null, if, local.get 0, br_if 1, ref.null, local.set 2, end, "
								+ "local.get 2, drop, end, local.get 2, ref.is_null, end",
						"block, block eqref, block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, "
								+ "local.tee 2, br_on_non_null 0, local.get 0, br_if 1, ref.null, end, local.tee 2, drop, "
								+ "end, local.get 2, ref.is_null, end"),
				Arguments.of("a constant for a null, the reference used", NULLS, x
						+ "local.tee 2, ref.is_null, if i32, i32.const 0, else, local.get 2, drop, i32.const 4, call 0, end, "
						+ "end",
						"i32.const 0, block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, "
								+ "br_on_null 0, drop, i32.const 4, call 0, return, end"),
				Arguments.of("another answer for a null, the reference used", NULLS,
						x + "local.tee 2, ref.is_null, i32.eqz, if i32, local.get 2, drop, i32.const 4, call 0, else, "
								+ "i32.const 3, call 0, end, end",
						"block, block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, br_on_null 0, "
								+ "drop, i32.const 4, call 0, return, end, i32.const 3, call 0, end"),
				Arguments.of("in arms of each other", NULLS, x
						+ "local.tee 2, ref.is_null, if i32, i32.const 0, else, local.get 2, drop, " + x
						+ "local.tee 3, ref.is_null, if i32, i32.const 0, else, local.get 3, drop, i32.const 4, "
						+ "call 0, end, end, i32.const 1, i32.add, end",
						"block eqref, ref.null, local.get 0, br_if 0, drop, ref.null, end, local.tee 2, "
								+ "ref.is_null, if i32, i32.const 0, else, local.get 2, drop, i32.const 0, block eqref, "
								+ "ref.null, local.get 0, br_if 0, drop, ref.null, end, br_on_null 0, drop, i32.const 4, "
								+ "call 0, br 0, end, i32.const 1, i32.add, end"));
	}

}
