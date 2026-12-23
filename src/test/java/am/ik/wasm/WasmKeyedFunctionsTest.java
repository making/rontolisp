package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.Section;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static am.ik.wasm.WasmKeyedConstantsTest.answers;
import static am.ik.wasm.WasmKeyedConstantsTest.body;
import static am.ik.wasm.WasmKeyedConstantsTest.constant;
import static am.ik.wasm.WasmKeyedConstantsTest.dispatch;
import static am.ik.wasm.WasmKeyedConstantsTest.module;
import static am.ik.wasm.WasmKeyedConstantsTest.op;
import static am.ik.wasm.WasmKeyedConstantsTest.returning;
import static am.ik.wasm.WasmKeyedConstantsTest.section;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The functions of a dispatch's arms in the module's table, on a hand-assembled module:
 * arms the same but for the function they call, tail-call or hand on are one arm naming
 * it by the key, the slots of one dispatch standing between another's, behind the ones
 * the table holds; and a dispatch stays as it is where that does not pay or the table or
 * the instance has no room.
 */
class WasmKeyedFunctionsTest {

	private static final int CALLEES = 12;

	@TempDir
	Path tempDir;

	@Test
	void theArmsTheSameButForAFunctionAreOneNamingItByTheKey() throws Exception {
		// 0 .. 11: x * (k + 2) + k. 12: f(x) + 1.
		List<byte[]> bodies = new ArrayList<>();
		for (int k = 0; k < CALLEES; k++) {
			int callee = k;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				constant(w, callee + 2);
				w.write(Instruction.I32_MUL);
				constant(w, callee);
				w.write(Instruction.I32_ADD);
			}));
		}
		bodies.add(body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST, 2);
			op(w, Instruction.CALL_REF, 2);
			constant(w, 1);
			w.write(Instruction.I32_ADD);
		}));
		// 13, 14: every other key of an arm calling, or tail-calling, a function of its
		// own; the others the default's or an arm's that reads the key.
		int[] every = new int[2 * CALLEES];
		for (int key = 0; key < every.length; key++) {
			every[key] = key % 2 == 0 ? key / 2 : key == 5 ? CALLEES : CALLEES + 1;
		}
		bodies.add(dispatch(arms(k -> w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, k);
			constant(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.RETURN);
		}), every, CALLEES + 1, 0x40, w -> {
		}));
		bodies.add(dispatch(arms(k -> w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.RETURN_CALL, k);
		}), every, CALLEES + 1, 0x40, w -> {
		}));
		// 15: arms handing a function on, behind the first parameter their blocks hand
		// in. 16: two such arms.
		IntFunction<Consumer<WasmWriter>> handing = k -> w -> {
			op(w, Instruction.REF_FUNC, k);
			op(w, Instruction.RETURN_CALL, CALLEES);
		};
		bodies.add(dispatch(arms(handing), IntStream.range(0, CALLEES).toArray(), CALLEES + 1, 2, w -> {
		}));
		int[] two = new int[8];
		Arrays.setAll(two, key -> key < 2 ? key : CALLEES);
		bodies.add(dispatch(arms(handing), two, CALLEES + 1, 2, w -> {
		}));
		bodies.add(answers(CALLEES + 1, CALLEES + 4, f -> 25));
		byte[] module = with(module(bodies, f -> f < CALLEES ? 2 : f == CALLEES ? 3 : f < bodies.size() - 1 ? 0 : 1), 9,
				WasmSections.elementPayload(List.of(new ElementSegment(-1, IntStream.range(0, CALLEES).toArray()))));
		WasmLadderArmsTest.validate(module);

		byte[] tabled = WasmKeyedFunctions.table(module);

		assertThat(tabled.length).isLessThan(module.length);
		WasmLadderArmsTest.validate(tabled);
		// 13's slots, 14's between them, 15's
		int[] slots = IntStream
			.concat(IntStream.range(0, 2 * CALLEES).map(slot -> slot / 2), IntStream.range(0, CALLEES))
			.toArray();
		assertThat(Objects.requireNonNull(WasmSections.parseElements(section(tabled, 9)))).last()
			.satisfies(segment -> assertThat(segment.offset()).isZero())
			.satisfies(segment -> assertThat(segment.funcs()).containsExactly(slots));
		assertThat(section(tabled, 4)).isEqualTo(WasmTabledArms.tableOf(slots.length));
		List<byte[]> entries = WasmSections.parseCodeEntries(section(tabled, 10));
		assertThat(entries.get(CALLEES + 1)).endsWith(Instruction.END, Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL,
				2, Instruction.CALL_INDIRECT, 2, 0, Instruction.I32_CONST, 1, Instruction.I32_ADD, Instruction.RETURN,
				Instruction.END, Instruction.GET_LOCAL, 1, Instruction.RETURN, Instruction.END, Instruction.I32_CONST,
				7, Instruction.RETURN, Instruction.END);
		assertThat(entries.get(CALLEES + 2)).endsWith(Instruction.END, Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL,
				2, Instruction.I32_CONST, 1, Instruction.I32_ADD, Instruction.RETURN_CALL_INDIRECT, 2, 0,
				Instruction.UNREACHABLE, Instruction.END, Instruction.GET_LOCAL, 1, Instruction.RETURN, Instruction.END,
				Instruction.I32_CONST, 7, Instruction.RETURN, Instruction.END);
		assertThat(entries.get(CALLEES + 3)).endsWith(Instruction.END, Instruction.GET_LOCAL, 2, Instruction.I32_CONST,
				24, Instruction.I32_ADD, 0x25, 0, Instruction.GC_PREFIX, Instruction.REF_CAST, 2,
				Instruction.RETURN_CALL, CALLEES, Instruction.END, Instruction.I32_CONST, 7, Instruction.RETURN,
				Instruction.END);
		assertThat(entries.get(CALLEES + 4)).isEqualTo(
				WasmSections.parseCodeEntries(section(WasmUntargetedBlocks.unwrap(module), 10)).get(CALLEES + 4));
		// the table's labels in parts over it, as the pass behind it leaves them
		byte[] cut = WasmTableParts.cut(tabled);
		assertThat(cut.length).isLessThan(tabled.length);
		WasmLadderArmsTest.validate(cut);
		assertThat(WasmOperandParamsTest.invoke(this.tempDir, cut, "f"))
			.isEqualTo(WasmOperandParamsTest.invoke(this.tempDir, module, "f"));
		// behind the slots of a table, 15's twelve the last there is room for, or none
		assertThat(section(WasmKeyedFunctions.table(with(module, 4, WasmTabledArms.tableOf(19_988))), 4))
			.isEqualTo(WasmTabledArms.tableOf(WasmTabledArms.MAX_SLOTS));
		byte[] full = with(module, 4, WasmTabledArms.tableOf(19_989));
		assertThat(WasmKeyedFunctions.table(full)).isSameAs(full);
		// an instance whose globals leave room for the callees and the export, and for
		// one
		// function less
		byte[] left = with(module, 6, globals(64_998));
		assertThat(WasmKeyedFunctions.table(left).length).isLessThan(left.length);
		byte[] taken = with(module, 6, globals(64_999));
		assertThat(WasmKeyedFunctions.table(taken)).isSameAs(taken);
	}

	// An arm a callee, one that answers the key and the default's.
	private static List<Consumer<WasmWriter>> arms(IntFunction<Consumer<WasmWriter>> arm) {
		List<Consumer<WasmWriter>> arms = new ArrayList<>();
		for (int k = 0; k < CALLEES; k++) {
			arms.add(arm.apply(k));
		}
		arms.add(w -> {
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.RETURN);
		});
		arms.add(returning(7));
		return arms;
	}

	private static byte[] globals(int count) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmSections.writeU(out, count);
		for (int g = 0; g < count; g++) {
			out.writeBytes(new byte[] { 0x7F, 0, Instruction.I32_CONST, 0, Instruction.END });
		}
		return out.toByteArray();
	}

	// The module with a section of an id, in its place.
	private static byte[] with(byte[] module, int id, byte[] payload) {
		List<Section> sections = WasmSections.parseSections(module);
		WasmSections.put(sections, new Section(id, payload));
		return WasmSections.assemble(sections);
	}

}
