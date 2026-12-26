package am.ik.wasm;

import java.nio.file.Path;
import java.util.List;

import am.ik.wasm.WasmBodyCases.Case;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static am.ik.wasm.WasmBodyCases.BOXED;
import static am.ik.wasm.WasmBodyCases.HELPERS;
import static am.ik.wasm.WasmBodyCases.NEVER_NULL;
import static am.ik.wasm.WasmBodyCases.OBJECT;
import static am.ik.wasm.WasmBodyCases.WIDE;
import static am.ik.wasm.WasmBodyCases.spelled;
import static am.ik.wasm.WasmBodyCases.text;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A value computed again, on a hand-assembled module: what has been computed on every
 * path to where it is computed again is kept in a local for it, or read of the local that
 * holds it; what may be another value there, and what may trap or leave where nothing has
 * shown that it does not, is computed again; and every function answers what it answered.
 */
class WasmValuesOnceTest {

	private static final String THE_BOX = "the box a number came in";

	// The integer of the object in local 0, or -1 for what is none.
	private static final String EITHER = "block i32; block eqref; local.get 0; br_on_cast_fail 0 1; struct.get 1 0; "
			+ "br 1; end; drop; i32.const -1; end";

	// The integer the cell holds, or 0 for no number.
	private static final String HELD = "block i32; block eqref; global.get 1; struct.get 2 0; "
			+ "br_on_cast_fail 0 i31; i31.get_s; br 1; end; drop; i32.const 0; end";

	private static final List<Case> CASES = List.of(
			new Case("the slots twice", OBJECT, "SLOTS; FIRST; SLOTS; SECOND; i32.add",
					"(local 0?); SLOTS; local.tee 2; FIRST; local.get 2; SECOND; i32.add", 15),
			Case.stays("one read pays for no local", OBJECT, "SLOTS; FIRST", 5),
			Case.stays("the local assigned between the two", OBJECT,
					"SLOTS; FIRST; global.get 0; local.set 0; SLOTS; SECOND; i32.add", 45),
			new Case("read through another local that holds the object", OBJECT,
					"(local eqref); SLOTS; FIRST; local.get 0; local.set 2; "
							+ "local.get 2; ref.cast 1; struct.get 1 1; SECOND; i32.add",
					"(local eqref 0?); SLOTS; local.tee 3; FIRST; local.get 0; local.set 2; local.get 3; SECOND; i32.add",
					15),
			new Case("in one arm of an if, then behind it, then again", OBJECT,
					"FIVE; if i32; SLOTS; FIRST; else; i32.const 0; end; SLOTS; SECOND; SLOTS; FIRST; i32.add; i32.add",
					"(local 0?); FIVE; if i32; SLOTS; FIRST; else; i32.const 0; end; "
							+ "SLOTS; local.tee 2; SECOND; local.get 2; FIRST; i32.add; i32.add",
					20),
			new Case("in either arm, then behind the if", OBJECT,
					"FIVE; if i32; SLOTS; FIRST; else; SLOTS; SECOND; end; SLOTS; SECOND; SLOTS; FIRST; i32.add; i32.add",
					"(local 0?); FIVE; if i32; SLOTS; local.tee 2; FIRST; else; SLOTS; local.tee 2; SECOND; end; "
							+ "local.get 2; SECOND; local.get 2; FIRST; i32.add; i32.add",
					20),
			new Case("in front of an if, then in an arm", OBJECT,
					"SLOTS; FIRST; FIVE; if i32; SLOTS; SECOND; else; i32.const 0; end; i32.add",
					"(local 0?); SLOTS; local.tee 2; FIRST; "
							+ "FIVE; if i32; local.get 2; SECOND; else; i32.const 0; end; i32.add",
					15),
			Case.stays("behind a branch that leaves in front of it", OBJECT,
					"block; FIVE; br_if 0; SLOTS; FIRST; drop; end; SLOTS; SECOND", 10),
			new Case("in front of a branch that leaves", OBJECT,
					"block; SLOTS; FIRST; drop; FIVE; br_if 0; i32.const 9; drop; end; SLOTS; SECOND",
					"(local 0?); block; SLOTS; local.tee 2; FIRST; drop; FIVE; br_if 0; i32.const 9; drop; end; "
							+ "local.get 2; SECOND",
					10),
			new Case("behind a cast that branches", OBJECT,
					"block eqref; local.get 0; br_on_cast_fail 0 1; struct.get 1 1; FIRST; SLOTS; SECOND; i32.add; "
							+ "return; end; drop; i32.const -1",
					"(local 0?); block eqref; local.get 0; br_on_cast_fail 0 1; struct.get 1 1; local.tee 2; FIRST; "
							+ "local.get 2; SECOND; i32.add; return; end; drop; i32.const -1",
					15),
			new Case("a cast that branches where one has held", OBJECT,
					"SLOTS; FIRST; drop; block eqref; local.get 0; br_on_cast_fail 0 1; struct.get 1 1; SECOND; "
							+ "return; end; drop; i32.const -1",
					"(local 0?); SLOTS; local.tee 2; FIRST; drop; block eqref; local.get 2; SECOND; "
							+ "return; end; drop; i32.const -1",
					10),
			new Case("in front of a loop, then in it", OBJECT, "SLOTS; FIRST; loop i32; SLOTS; SECOND; end; i32.add",
					"(local 0?); SLOTS; local.tee 2; FIRST; loop i32; local.get 2; SECOND; end; i32.add", 15),
			Case.stays("in a loop that assigns the local", OBJECT,
					"SLOTS; FIRST; loop i32; SLOTS; SECOND; global.get 0; local.set 0; end; i32.add", 15),
			new Case("in front of a try_table, then where it lands", OBJECT,
					"SLOTS; FIRST; block; try_table i32 0 0; call 5; i32.const 0; end; return; end; SLOTS; SECOND; i32.add",
					"(local 0?); SLOTS; local.tee 2; FIRST; block; try_table i32 0 0; call 5; i32.const 0; end; "
							+ "return; end; local.get 2; SECOND; i32.add",
					15),
			Case.stays("where a try_table lands that assigns the local", OBJECT,
					"SLOTS; FIRST; block; try_table i32 0 0; global.get 0; local.set 0; call 5; i32.const 0; end; "
							+ "return; end; SLOTS; SECOND; i32.add",
					45),
			Case.stays("where one lands whose body reads it, or not", OBJECT,
					"block; try_table i32 0 0; call 5; SLOTS; FIRST; end; return; end; SLOTS; SECOND", 10),
			// What a frame answers.
			new Case("a frame that answers on two ways", OBJECT, EITHER + "; " + EITHER + "; i32.add",
					"(local i32); " + EITHER + "; local.tee 2; local.get 2; i32.add", 14),
			Case.stays("the local it reads assigned between the two", OBJECT,
					EITHER + "; global.get 0; local.set 0; " + EITHER + "; i32.add", 15),
			new Case("one that reads what is stored", OBJECT, HELD + "; " + HELD + "; i32.add",
					"(local i32); " + HELD + "; local.tee 2; local.get 2; i32.add", 6),
			Case.stays("a store between the two", OBJECT, HELD + "; call 4; " + HELD + "; i32.add", 12),
			Case.stays("one a branch leaves", OBJECT,
					"block i32; " + EITHER.replace("br 1", "br 2") + "; " + EITHER.replace("br 1", "br 2")
							+ "; i32.add; end",
					7),
			// Numbers.
			new Case("a number made of others twice", OBJECT,
					"i32.const 700; FIVE; i32.div_s; i32.const 700; FIVE; i32.div_s; i32.add",
					"(local i32); i32.const 700; FIVE; i32.div_s; local.tee 2; local.get 2; i32.add", 1400),
			new Case("a long constant twice", OBJECT,
					"i64.const 1099511627777; i64.const 1099511627777; i64.add; i32.wrap_i64",
					"(local i64); i64.const 1099511627777; local.tee 2; local.get 2; i64.add; i32.wrap_i64", 2),
			// What the module stores.
			new Case("a stored field twice", OBJECT, "CELL; CELL; i32.add",
					"(local i32); CELL; local.tee 2; local.get 2; i32.add", 6),
			Case.stays("a store of it between the two", OBJECT,
					"CELL; global.get 1; i32.const 9; ref.i31; struct.set 2 0; CELL; i32.add", 12),
			new Case("a read of what a local's value was stored in", OBJECT,
					"(local i31?); i32.const 9; ref.i31; local.set 2; global.get 1; local.get 2; struct.set 2 0; CELL",
					"(local i31?); i32.const 9; ref.i31; local.set 2; global.get 1; local.get 2; struct.set 2 0; "
							+ "local.get 2; ref.cast i31; i31.get_s",
					9),
			new Case("a store of another field between the two", OBJECT,
					"CELL; global.get 1; ref.null 0; struct.set 2 1; CELL; i32.add",
					"(local i32); CELL; local.tee 2; global.get 1; ref.null 0; struct.set 2 1; local.get 2; i32.add",
					6),
			Case.stays("a call that stores between the two", OBJECT, "CELL; call 4; CELL; i32.add", 12),
			new Case("a call that stores nothing between the two", BOXED,
					"CELL; local.get 0; call 6; drop; CELL; i32.add",
					"(local i32); CELL; local.tee 2; local.get 0; call 6; drop; local.get 2; i32.add", 6),
			new Case("a call that stores where it throws, between the two", OBJECT,
					"CELL; local.get 0; call 8; drop; CELL; i32.add",
					"(local i32); CELL; local.tee 2; local.get 0; call 8; drop; local.get 2; i32.add", 6),
			Case.stays("where the throw lands", OBJECT,
					"CELL; block; try_table i32 0 0; ref.null eqref; call 8; end; return; end; CELL; i32.add", 12),
			Case.stays("a call that stores and catches what it throws, between the two", OBJECT,
					"CELL; local.get 0; call 9; drop; CELL; i32.add", 12),
			Case.stays("in a loop whose turn stores it", OBJECT, "CELL; loop i32; CELL; call 4; end; i32.add", 6),
			new Case("an element, one at another index stored between the two", OBJECT,
					"SLOTS; FIRST; SLOTS; i32.const 1; ref.null eqref; array.set 0; SLOTS; FIRST; i32.add",
					"(local i32 0?); SLOTS; local.tee 3; FIRST; local.tee 2; "
							+ "local.get 3; i32.const 1; ref.null eqref; array.set 0; local.get 2; i32.add",
					10),
			new Case("an element, itself stored between the two", OBJECT,
					"SLOTS; FIRST; SLOTS; i32.const 0; i32.const 8; ref.i31; array.set 0; SLOTS; FIRST; i32.add",
					"(local i31? 0?); SLOTS; local.tee 3; FIRST; "
							+ "local.get 3; i32.const 0; i32.const 8; ref.i31; local.tee 2; array.set 0; "
							+ "local.get 2; ref.cast i31; i31.get_s; i32.add",
					13),
			new Case("a call of a function that only computes, a store between the two", BOXED,
					"local.get 0; ref.cast 3; call 6; call 4; local.get 0; ref.cast 3; call 6; i32.add",
					"(local i32); local.get 0; ref.cast 3; call 6; local.tee 2; call 4; local.get 2; i32.add",
					-2147483638),
			new Case("a call of a function that reads what is stored", OBJECT,
					"local.get 0; ref.cast 1; call 7; local.get 0; ref.cast 1; call 7; i32.add",
					"(local i32); local.get 0; ref.cast 1; call 7; local.tee 2; local.get 2; i32.add", 6),
			Case.stays("one that reads it, a store between the two", OBJECT,
					"local.get 0; ref.cast 1; call 7; call 4; local.get 0; ref.cast 1; call 7; i32.add", 12),
			// Numbers in boxes.
			new Case("a number boxed twice", OBJECT, "BOX; call 6; BOX; ref.is_null; i32.add",
					"(local eqref); BOX; local.tee 2; call 6; local.get 2; ref.is_null; i32.add", 5),
			new Case("a box read twice", BOXED, "NUMBER; NUMBER; i64.add; i32.wrap_i64",
					"(local i64); NUMBER; local.tee 2; local.get 2; i64.add; i32.wrap_i64", -2147483638),
			new Case(THE_BOX, BOXED, "(local i64); NUMBER; local.set 2; BOX_OF_2; call 6",
					"(local i64); NUMBER; local.set 2; local.get 0; call 6", 1073741829),
			Case.stays("the box of what no read has shown to be a number", OBJECT, "NUMBER; call 0; ref.is_null", null),
			new Case("of what one has", BOXED, "NUMBER; drop; NUMBER; call 0; ref.is_null",
					"NUMBER; drop; local.get 0; ref.is_null", 0),
			Case.stays("a read of 32 bits behind one of any number", WIDE, "NUMBER; drop; INT; i32.wrap_i64", null),
			new Case("a read of any number behind one of 32 bits", BOXED, "INT; NUMBER; i64.add; i32.wrap_i64",
					"(local i64); INT; local.tee 2; local.get 2; i64.add; i32.wrap_i64", -2147483638),
			new Case("a read of 32 bits of the box of an i32", BOXED,
					"(local i64); local.get 1; i32.wrap_i64; i64.extend_i32_s; local.set 2; BOX_OF_2; local.set 0; "
							+ "INT; i64.const 5; i64.eq",
					"(local i64); local.get 1; i32.wrap_i64; i64.extend_i32_s; local.set 2; BOX_OF_2; local.set 0; "
							+ "local.get 2; i64.const 5; i64.eq",
					1),
			Case.stays("of the box of any number", BOXED, "BOX; local.set 0; INT; i32.wrap_i64", 5),
			new Case("a read of a box behind one of the i31 it is", "local.get 0; ref.i31",
					"(local i64); local.get 0; ref.cast i31; i31.get_s; i64.extend_i32_s; local.set 2; "
							+ "INT; i64.const 5; i64.eq",
					"(local i64); local.get 0; ref.cast i31; i31.get_s; i64.extend_i32_s; local.set 2; "
							+ "local.get 2; i64.const 5; i64.eq",
					1),
			new Case("a read that leaves twice", BOXED,
					"block; LEAVE; LEAVE; i64.add; i32.wrap_i64; return; end; i32.const -1",
					"(local i64); block; LEAVE; local.tee 2; local.get 2; i64.add; i32.wrap_i64; return; end; "
							+ "i32.const -1",
					-2147483638),
			Case.stays("the box of a read that leaves", OBJECT,
					"block; LEAVE; call 0; ref.is_null; return; end; i32.const -1", -1),
			// Locals of another type than the value.
			new Case("a wider local, for what takes any reference alone", OBJECT,
					"(local eqref); local.get 0; ref.cast 1; local.set 2; local.get 0; ref.cast 1; struct.get 1 0; "
							+ "local.get 0; ref.cast 1; ref.is_null; i32.add",
					"(local eqref); local.get 0; ref.cast 1; local.set 2; local.get 0; ref.cast 1; struct.get 1 0; "
							+ "local.get 2; ref.is_null; i32.add",
					7),
			Case.stays("a local that is never null, set in a block", OBJECT,
					"(local 1); block; local.get 0; ref.cast 1; local.set 2; end; local.get 0; ref.cast 1; ref.is_null",
					0));

	@Test
	void whatWasComputedOnEveryPathIsKeptForWhereItIsComputedAgain(@TempDir Path dir) throws Exception {
		byte[] module = WasmBodyCases.module(CASES, false);

		byte[] once = WasmValuesOnce.rewrite(module, 0);

		assertThat(text(once, HELPERS - 1)).isEqualTo(spelled(NEVER_NULL));
		assertThat(WasmValuesOnce.rewrite(once, 0)).isEqualTo(once);
		// A function that boxes another number than it is handed is no box of it, nor is
		// one the caller names none.
		int came = HELPERS + CASES.stream().map(Case::name).toList().indexOf(THE_BOX);
		assertThat(text(WasmValuesOnce.rewrite(WasmBodyCases.module(CASES, true), 0), came))
			.isEqualTo(text(module, came));
		assertThat(text(WasmValuesOnce.rewrite(module, -1), came)).isEqualTo(text(module, came));
		WasmBodyCases.check(dir, CASES, module, once);
	}

}
