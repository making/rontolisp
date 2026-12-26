package am.ik.wasm;

import java.nio.file.Path;
import java.util.List;

import am.ik.wasm.WasmBodyCases.Case;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static am.ik.wasm.WasmBodyCases.OBJECT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A field tested again of one local, on a hand-assembled module: a test that has run on
 * every path to another keeps the field for it, not where the local is assigned between
 * the two or the module stores the field; and every function answers what it answered.
 */
class WasmFieldsOnceTest {

	// Whether field 0 of the object in local 0, 7, is a constant: the last of the arm of
	// a frame that leaves an i32.
	private static String test(int constant) {
		return "block eqref; local.get 0; br_on_cast_fail 0 1; struct.get 1 0; i32.const " + constant
				+ "; i32.eq; br 1; end; drop; i32.const 0";
	}

	// The field, or a constant no test compares it with, and whether it is another.
	private static String keeps(int none, int constant) {
		return "block i32; block eqref; local.get 0; br_on_cast_fail 0 1; struct.get 1 0; br 1; end; drop; i32.const "
				+ none + "; end; local.tee 2; i32.const " + constant + "; i32.eq";
	}

	private static String reads(int constant) {
		return "local.get 2; i32.const " + constant + "; i32.eq";
	}

	private static final String CHAIN = "block i32; " + test(0) + "; end; if i32; i32.const 100; else; block i32; "
			+ test(7) + "; end; if i32; i32.const 200; else; i32.const 300; end; end";

	private static final String CHAINED = "(local i32); " + keeps(1, 0) + "; if i32; i32.const 100; else; " + reads(7)
			+ "; if i32; i32.const 200; else; i32.const 300; end; end";

	private static final String FIVE = "local.get 1; i64.const 5; i64.eq";

	private static final List<Case> CASES = List
		.of(new Case("a test where one fails", OBJECT, CHAIN, CHAINED, 200),
				new Case("of what is no object", "local.get 0; ref.i31", CHAIN, CHAINED, 300),
				// A frame its arm shares keeps the test's block one of its own.
				new Case("one in either arm, then one behind the if", OBJECT,
						FIVE + "; if i32; " + test(7) + "; else; " + test(8) + "; end; drop; block i32; " + test(7)
								+ "; end",
						"(local i32); " + FIVE + "; if i32; " + keeps(0, 7) + "; else; " + keeps(0, 8) + "; end; drop; "
								+ reads(7),
						1),
				Case.stays("one in an arm alone, then one behind the if", OBJECT,
						FIVE + "; if i32; " + test(7) + "; else; i32.const 0; end; drop; block i32; " + test(7)
								+ "; end",
						1),
				Case.stays("behind the local's assignment", OBJECT,
						"block i32; " + test(7) + "; end; global.get 0; local.set 0; block i32; " + test(7)
								+ "; end; i32.add",
						1),
				new Case("in a loop", OBJECT,
						"block i32; " + test(8) + "; end; loop i32; block i32; " + test(7) + "; end; end; i32.add",
						"(local i32); " + keeps(0, 8) + "; loop i32; " + reads(7) + "; end; i32.add", 1),
				Case.stays("in a loop that assigns the local", OBJECT,
						"block i32; " + test(8) + "; end; loop i32; block i32; " + test(7)
								+ "; end; global.get 0; local.set 0; end; i32.add",
						1),
				Case.stays("where a try_table lands that assigns the local", OBJECT,
						"block i32; " + test(7) + "; end; block; try_table i32 0 0; global.get 0; local.set 0; call 5; "
								+ "i32.const 0; end; return; end; block i32; " + test(7) + "; end; i32.add",
						1),
				Case.stays("behind a branch that leaves in front of it", OBJECT, "block; " + FIVE
						+ "; br_if 0; block i32; " + test(8) + "; end; drop; end; block i32; " + test(7) + "; end", 1));

	@Test
	void aFieldTestedAgainBehindATestOfItReadsWhatThatOneKept(@TempDir Path dir) throws Exception {
		byte[] module = WasmBodyCases.module(CASES, false);

		byte[] once = WasmFieldsOnce.rewrite(module);

		assertThat(WasmFieldsOnce.rewrite(once)).isEqualTo(once);
		byte[] storing = WasmBodyCases.module(List.of(CASES.get(0), Case.stays("stores the field", OBJECT,
				"local.get 0; ref.cast 1; i32.const 0; struct.set 1 0; i32.const 0", 0)), false);
		assertThat(WasmFieldsOnce.rewrite(storing)).isEqualTo(storing);
		WasmBodyCases.check(dir, CASES, module, once);
	}

}
