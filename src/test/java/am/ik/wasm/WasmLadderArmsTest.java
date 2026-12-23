package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A ladder's arms on hand-assembled modules: the reads they begin with written once in
 * front of blocks that hand the values on, the arms that are the same instructions one,
 * and the ladders left as they are -- a read behind a cast the function has not made, a
 * local the selector writes, a gain under what the blocks could cost.
 */
class WasmLadderArmsTest {

	// How the ladder's function begins, and what its selector does besides selecting.
	private enum Shape {

		/** The function casts its first parameter in front of the ladder. */
		CAST_MADE,

		/** It does not: the arms' cast may trap where the selector misses. */
		NO_CAST,

		/** The selector writes the local the arms read. */
		WRITES,

		/** The default's arm, behind the outermost block, is the first one's again. */
		ENDED_ALIKE,

		/** A table of two pages, each page a table of its own over two of four arms. */
		PAGED

	}

	// Type 0: struct {i32, eqref}, a function value; type 1: (eqref, eqref) -> eqref.
	// Functions 0 and 1 take what an arm hands them; function 2 is the ladder over
	// `arms` cases, an arm calling function 0 or 1 by its number's parity with the
	// field of the value and the second parameter.
	private static byte[] module(Shape shape, int arms) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types
				.addRecGroup(rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I32))
					.addField(false, w -> w.writeRefType(true, Type.EQ.code()))))
				.addFunc(new Type[] { Type.EQ, Type.EQ }, new Type[] { Type.EQ }))
			.writeFunction(functions -> {
				functions.addFunction(1);
				functions.addFunction(1);
				functions.addFunction(1);
			})
			.writeExport(exports -> exports.addExport("f", ExternalKind.FUNCTION, 2))
			.writeCode(code -> {
				code.addFunction(body(0, w -> local(w, 0)));
				code.addFunction(body(0, w -> local(w, 1)));
				code.addFunction(ladder(shape, arms));
			});
		return out.toByteArray();
	}

	private static byte[] body(int i32Locals, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (i32Locals == 0) {
			w.write(0);
		}
		else {
			w.write(1, i32Locals);
			w.write(Type.I32);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void local(WasmWriter w, int index) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(index);
	}

	// local.get 0; ref.cast (ref 0); struct.get 0 field
	private static void field(WasmWriter w, int field) {
		local(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(0);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(field);
	}

	// The selector in two digits: the page by the number's upper bits, behind each
	// page's block a table over the lower bit that names two of the four arms.
	private static byte[] paged() {
		return body(1, w -> {
			field(w, 0);
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(2);
			// the default's block, four arms' and two pages'
			for (int k = 0; k < 7; k++) {
				w.write(Instruction.BLOCK, 0x40);
			}
			local(w, 2);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.I32_SHR_U);
			w.write(Instruction.BR_TABLE);
			w.writeUnsignedLeb128(2);
			w.writeUnsignedLeb128(0);
			w.writeUnsignedLeb128(1);
			w.writeUnsignedLeb128(6);
			// the first page's table inside the second page's block, the second's inside
			// the first arm's
			for (int page = 0; page < 2; page++) {
				w.write(Instruction.END);
				local(w, 2);
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(1);
				w.write(Instruction.I32_AND);
				w.write(Instruction.BR_TABLE);
				w.writeUnsignedLeb128(2);
				w.writeUnsignedLeb128(page == 0 ? 1 : 2);
				w.writeUnsignedLeb128(page == 0 ? 2 : 3);
				w.writeUnsignedLeb128(page == 0 ? 5 : 4);
			}
			for (int k = 0; k < 4; k++) {
				w.write(Instruction.END);
				field(w, 1);
				local(w, 1);
				w.write(Instruction.RETURN_CALL);
				w.writeUnsignedLeb128(k % 2);
			}
			w.write(Instruction.END);
			w.write(Instruction.UNREACHABLE);
		});
	}

	private static byte[] ladder(Shape shape, int arms) {
		if (shape == Shape.PAGED) {
			return paged();
		}
		return body(1, w -> {
			if (shape == Shape.NO_CAST) {
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(0);
			}
			else {
				field(w, 0);
			}
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(2);
			// the default's block, then a block an arm
			for (int k = 0; k <= arms; k++) {
				w.write(Instruction.BLOCK, 0x40);
			}
			if (shape == Shape.WRITES) {
				w.write(Instruction.REF_NULL);
				w.writeHeapType(Type.EQ.code());
				w.write(Instruction.SET_LOCAL);
				w.writeUnsignedLeb128(1);
			}
			local(w, 2);
			w.write(Instruction.BR_TABLE);
			w.writeUnsignedLeb128(arms);
			for (int k = 0; k <= arms; k++) {
				w.writeUnsignedLeb128(k);
			}
			for (int k = 0; k < (shape == Shape.ENDED_ALIKE ? arms + 1 : arms); k++) {
				w.write(Instruction.END);
				field(w, 1);
				local(w, 1);
				w.write(Instruction.RETURN_CALL);
				w.writeUnsignedLeb128(k == arms ? 0 : k % 2);
			}
			if (shape != Shape.ENDED_ALIKE) {
				w.write(Instruction.END);
				w.write(Instruction.UNREACHABLE);
			}
		});
	}

	// The ladder function as its opcodes, a block with its type's index and a table
	// with its labels.
	private static List<String> code(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(2);
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			if (in.op == Instruction.BLOCK) {
				out.add(entry[in.start + 1] == 0x40 ? "block" : "block " + entry[in.start + 1]);
			}
			else if (in.op == Instruction.BR_TABLE) {
				StringBuilder labels = new StringBuilder("br_table");
				for (int label : Objects.requireNonNull(in.labels)) {
					labels.append(' ').append(label);
				}
				out.add(labels.toString());
			}
			else {
				out.add(String.format("%02x", in.op));
			}
		}
		return out;
	}

	static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("ladder-arms", ".wasm");
			Files.write(file, module);
			Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
				.start();
			String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			int exit = process.waitFor();
			Files.deleteIfExists(file);
			assertThat(exit).as("wasm-tools validate failed:%n%s", output).isZero();
		}
		catch (IOException | InterruptedException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Test
	void theReadsTheArmsBeginWithAreWrittenOnceAndTheSameArmsAreOne() {
		byte[] module = module(Shape.CAST_MADE, 6);
		validate(module);

		byte[] rewritten = WasmLadderArms.rewrite(module);

		validate(rewritten);
		assertThat(rewritten.length).isLessThan(module.length);
		// The function's own read of the value, then the field and the parameter once,
		// seven blocks of the block type the pass appended (type 2), the table naming
		// the first two arms for the six, and the two arms left: a call each.
		assertThat(code(rewritten)).containsExactly("20", "fb", "fb", "21", "20", "fb", "fb", "20", "block 2",
				"block 2", "block 2", "block 2", "block 2", "block 2", "block 2", "20", "br_table 0 1 0 1 0 1 6", "0b",
				"12", "0b", "12", "0b", "0b", "0b", "0b", "0b", "00", "0b");
		assertThat(WasmLadderArms.rewrite(rewritten)).isEqualTo(rewritten);
		// The blocks nothing names any more are the last pass's to take.
		byte[] unwrapped = WasmUntargetedBlocks.unwrap(rewritten);
		validate(unwrapped);
		assertThat(code(unwrapped)).containsExactly("20", "fb", "fb", "21", "20", "fb", "fb", "20", "block 2",
				"block 2", "block 2", "20", "br_table 0 1 0 1 0 1 2", "0b", "12", "0b", "12", "0b", "00", "0b");
		// The arm behind the outermost block is the first one's as any other: a trap ends
		// in its place the function's body, which leaves a value.
		byte[] alike = module(Shape.ENDED_ALIKE, 6);
		validate(alike);
		byte[] ended = WasmLadderArms.rewrite(alike);
		validate(ended);
		assertThat(code(ended)).containsExactly("20", "fb", "fb", "21", "20", "fb", "fb", "20", "block 2", "block 2",
				"block 2", "block 2", "block 2", "block 2", "block 2", "20", "br_table 0 1 0 1 0 1 0", "0b", "12", "0b",
				"12", "0b", "0b", "0b", "0b", "0b", "00", "0b");
		// A selector in two digits: a page's table is the selector's too, its blocks
		// hand the values on, and it names the arm kept where it named the one gone.
		byte[] paged = module(Shape.PAGED, 4);
		validate(paged);
		byte[] pages = WasmLadderArms.rewrite(paged);
		validate(pages);
		assertThat(code(pages)).containsExactly("20", "fb", "fb", "21", "20", "fb", "fb", "20", "block 2", "block 2",
				"block 2", "block 2", "block 2", "block 2", "block 2", "20", "41", "76", "br_table 0 1 6", "0b", "20",
				"41", "71", "br_table 1 2 5", "0b", "20", "41", "71", "br_table 0 1 4", "0b", "12", "0b", "12", "0b",
				"0b", "0b", "00", "0b");
	}

	@Test
	void aLadderWhoseReadsMayNotMoveKeepsThemAndAGainUnderItsBlocksIsNotTaken() {
		// No cast in front of the ladder: the field's read stays in the arms, which are
		// one all the same.
		byte[] uncast = WasmLadderArms.rewrite(module(Shape.NO_CAST, 6));
		validate(uncast);
		assertThat(code(uncast)).containsExactly("41", "21", "block", "block", "block", "block", "block", "block",
				"block", "20", "br_table 0 1 0 1 0 1 6", "0b", "20", "fb", "fb", "20", "12", "0b", "20", "fb", "fb",
				"20", "12", "0b", "0b", "0b", "0b", "0b", "00", "0b");
		// The selector writes the parameter: its read stays behind the write, the
		// field's goes in front.
		byte[] written = WasmLadderArms.rewrite(module(Shape.WRITES, 6));
		validate(written);
		assertThat(code(written)).containsExactly("20", "fb", "fb", "21", "20", "fb", "fb", "block 2", "block 2",
				"block 2", "block 2", "block 2", "block 2", "block 2", "d0", "21", "20", "br_table 0 1 0 1 0 1 6", "0b",
				"20", "12", "0b", "20", "12", "0b", "0b", "0b", "0b", "0b", "00", "0b");
		// Two arms that differ: what the reads would save is under what three blocks
		// and a block type could cost.
		byte[] small = module(Shape.CAST_MADE, 2);
		assertThat(WasmLadderArms.rewrite(small)).isEqualTo(small);
	}

}
