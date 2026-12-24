package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Instr;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The locals' coalescing on hand-assembled bodies of one function {@code () -> ()} with
 * i32 locals: locals never live at once share a slot and a copy between two that share
 * goes; a local live where another is written -- read later, read as its default, read
 * again around a loop, read by a catch's code after a call that may throw -- keeps its
 * own, and such a body is left as it was.
 */
class WasmLocalCoalesceTest {

	private static byte[] module(int locals, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.writeUnsignedLeb128(1);
		w.writeUnsignedLeb128(locals);
		w.write(Type.I32.code());
		instructions.accept(w);
		w.write(Instruction.END);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] {}, new Type[] {}))
			.writeFunction(functions -> functions.addFunction(0))
			.writeCode(code -> code.addFunction(body.toByteArray()));
		return out.toByteArray();
	}

	private static void set(WasmWriter w, int local, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void read(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
		w.write(Instruction.DROP);
	}

	private static Body decoded(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(0);
		return WasmCodeModel.decode(entry, types);
	}

	/** Each local instruction as its opcode's name and its index. */
	private static List<String> localOps(Body body) {
		List<String> out = new ArrayList<>();
		for (Instr in : body.code()) {
			if (in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
				out.add((in.op == Instruction.GET_LOCAL ? "get " : in.op == Instruction.SET_LOCAL ? "set " : "tee ")
						+ in.a);
			}
		}
		return out;
	}

	@Test
	void localsNeverLiveAtOnceShareASlotAndACopyBetweenThemGoes() {
		// 0 is read before 1 is written, and 2 is a copy of 1 that outlives it
		byte[] module = module(3, w -> {
			set(w, 0, 1);
			read(w, 0);
			set(w, 1, 2);
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(2);
			read(w, 2);
		});
		byte[] coalesced = WasmLocalCoalesce.coalesce(module);

		Body body = decoded(coalesced);
		assertThat(body.locals()).hasSize(1);
		assertThat(localOps(body)).containsExactly("set 0", "get 0", "set 0", "get 0");
		// the copy's four bytes
		assertThat(coalesced.length).isEqualTo(module.length - 4);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("liveAtAWrite")
	void aLocalLiveWhereAnotherIsWrittenKeepsItsSlot(String what, Consumer<WasmWriter> instructions) {
		// two locals, each live where the other is written
		byte[] module = module(2, instructions);

		assertThat(WasmLocalCoalesce.coalesce(module)).isSameAs(module);
	}

	static Stream<Arguments> liveAtAWrite() {
		return Stream.of(Arguments.of("read after the write", (Consumer<WasmWriter>) w -> {
			set(w, 0, 1);
			set(w, 1, 2);
			read(w, 0);
			read(w, 1);
		}), Arguments.of("its default read after the write", (Consumer<WasmWriter>) w -> {
			set(w, 1, 7);
			read(w, 0);
			read(w, 1);
		}), Arguments.of("read again around a loop", (Consumer<WasmWriter>) w -> {
			// 0 = 1; loop { read 0; 1 = 2; br_if (get 1) loop }
			set(w, 0, 1);
			w.write(Instruction.LOOP, 0x40);
			read(w, 0);
			set(w, 1, 2);
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
		}), Arguments.of("read again where a null test goes on", (Consumer<WasmWriter>) w -> {
			// block { 0 = 1; br_on_null (null) block; drop; 1 = 2; read 1; 0 = 3 } read 0
			w.write(Instruction.BLOCK, 0x40);
			set(w, 0, 1);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ.code());
			w.write(Instruction.BR_ON_NULL, 0);
			w.write(Instruction.DROP);
			set(w, 1, 2);
			read(w, 1);
			set(w, 0, 3);
			w.write(Instruction.END);
			read(w, 0);
			set(w, 0, 4);
			set(w, 1, 5);
			read(w, 0);
			read(w, 1);
		}), Arguments.of("read by a catch's code after a call that may throw", caught(w -> {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(0);
		})), Arguments.of("read by a catch's code after a call through a reference", caught(w -> {
			w.write(Instruction.REF_NULL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.CALL_REF);
			w.writeUnsignedLeb128(0);
		})), Arguments.of("read by a catch's code after a call through a table", caught(w -> {
			w.write(Instruction.I32_CONST, 0);
			w.write(Instruction.CALL_INDIRECT, 0, 0);
		})));
	}

	/**
	 * block $done { block $caught { try_table (catch_all $caught) { 0 = 1; 1 = 2; read 1;
	 * CALL; 0 = 3; br $done } } read 0 }: what the catch reads is 0 as the call found it.
	 */
	private static Consumer<WasmWriter> caught(Consumer<WasmWriter> call) {
		return w -> {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.TRY_TABLE, 0x40);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.CATCH_ALL);
			w.writeUnsignedLeb128(0);
			set(w, 0, 1);
			set(w, 1, 2);
			read(w, 1);
			call.accept(w);
			set(w, 0, 3);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(2);
			w.write(Instruction.END);
			w.write(Instruction.END);
			read(w, 0);
			w.write(Instruction.END);
		};
	}

}
