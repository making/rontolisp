package am.ik.wasm;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static am.ik.wasm.WasmKeyedConstantsTest.answers;
import static am.ik.wasm.WasmKeyedConstantsTest.body;
import static am.ik.wasm.WasmKeyedConstantsTest.constant;
import static am.ik.wasm.WasmKeyedConstantsTest.dispatch;
import static am.ik.wasm.WasmKeyedConstantsTest.module;
import static am.ik.wasm.WasmKeyedConstantsTest.returning;
import static am.ik.wasm.WasmKeyedConstantsTest.section;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code br_table} mostly of one label as the parts of it that hold another, on a
 * hand-assembled module: a stretch of labels a table of its own in a block, one label a
 * comparison, a stretch of one label a bound, the parts beside the default's label or
 * beside an arm's most indices come to; and a table the parts are no fewer bytes for.
 */
class WasmTablePartsTest {

	@TempDir
	Path tempDir;

	@Test
	void aTableMostlyOfOneLabelIsThePartsThatHoldAnother() throws Exception {
		List<Consumer<WasmWriter>> arms = new ArrayList<>();
		for (int k = 0; k <= 6; k++) {
			arms.add(returning(10 + k));
		}
		List<byte[]> bodies = new ArrayList<>();
		bodies.add(body(0, w -> constant(w, 1)));
		// 1: labels from the first index on, one alone, a stretch of one and a stretch of
		// several, the default's between them.
		int[] far = labels(420, 6);
		for (int i = 0; i < 24; i++) {
			far[i] = i % 3;
		}
		far[200] = 3;
		Arrays.fill(far, 300, 340, 4);
		for (int i = 400; i < 412; i++) {
			far[i] = i % 2 == 0 ? 5 : 1;
		}
		bodies.add(dispatch(arms, far, 6, 0x40, w -> {
		}));
		// 2: most indices the first arm's, a stretch of others and the default's among
		// them. 3: all of them. 4: none in front of the fortieth.
		int[] most = labels(100, 0);
		most[0] = 6;
		most[50] = 1;
		for (int i = 60; i < 70; i++) {
			most[i] = i % 4;
		}
		bodies.add(dispatch(arms, most, 6, 0x40, w -> {
		}));
		bodies.add(dispatch(arms, labels(64, 2), 6, 0x40, w -> {
		}));
		int[] late = labels(50, 6);
		for (int i = 40; i < 50; i++) {
			late[i] = i % 5;
		}
		bodies.add(dispatch(arms, late, 6, 0x40, w -> {
		}));
		// 5: the first one's labels, the blocks handing the first parameter to the arms.
		List<Consumer<WasmWriter>> handed = new ArrayList<>();
		for (int k = 0; k <= 6; k++) {
			int added = k;
			handed.add(w -> {
				constant(w, added);
				w.write(Instruction.I32_ADD);
				w.write(Instruction.RETURN);
			});
		}
		bodies.add(dispatch(handed, far, 6, 2, w -> {
		}));
		// 6: holes that are fewer bytes than another part.
		bodies.add(dispatch(arms, new int[] { 0, 1, 6, 6, 6, 2, 6, 6, 3, 6, 4 }, 6, 0x40, w -> {
		}));
		bodies.add(answers(1, 6, f -> 430));
		byte[] module = module(bodies, f -> f < 7 ? 0 : 1);
		WasmLadderArmsTest.validate(module);

		byte[] cut = WasmTableParts.cut(module);

		WasmLadderArmsTest.validate(cut);
		List<byte[]> entries = WasmSections.parseCodeEntries(section(cut, 10));
		String parts = "2001 2202 41ac02 6b 4128 49 0d04" // $i - 300 < 40: 4
				+ "2002 41c801 46 0d03" // $i == 200: 3
				+ "02%s 2002 0e18" + "010203".repeat(8) + "00 0b" // 0 .. 23
				+ "2002 419003 6b 0e0c" + "0501".repeat(6) + "06"; // 400 .. 411
		assertThat(selector(entries.get(1))).isEqualTo(hex(parts.formatted("40")));
		assertThat(selector(entries.get(2))).isEqualTo(hex("2001 2202 45 0d06" // 0: 6
				+ "0240 2002 4132 6b 0e14 02" + "00".repeat(9) + "00020304".repeat(2) + "0002 00 0b" // 50
				+ "2002 41e400 49 0d00 0c06")); // the rest below 100: 0
		assertThat(selector(entries.get(3))).isEqualTo(hex("2001 41c000 49 0d02 0c06"));
		assertThat(selector(entries.get(4))).isEqualTo(hex("2001 4128 6b 0e0a" + "0001020304".repeat(2) + "06"));
		assertThat(selector(entries.get(5))).isEqualTo(hex(parts.formatted("02")));
		assertThat(entries.get(6)).isEqualTo(bodies.get(6));
		assertThat(WasmOperandParamsTest.invoke(this.tempDir, cut, "f"))
			.isEqualTo(WasmOperandParamsTest.invoke(this.tempDir, module, "f"));
	}

	// What stands between the blocks and the first arm.
	private static String selector(byte[] entry) {
		String code = HexFormat.of().formatHex(entry);
		return code.substring(code.indexOf("2001"), code.indexOf(code.startsWith("01017f20") ? "0b4100" : "0b410a"));
	}

	private static String hex(String spaced) {
		return spaced.replace(" ", "");
	}

	private static int[] labels(int count, int label) {
		int[] labels = new int[count];
		Arrays.fill(labels, label);
		return labels;
	}

}
