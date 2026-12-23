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

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The callees of two ladders over one key through a table the key indexes, on a
 * hand-assembled module: an arm handing the environment and the parameters on is its
 * callee's slot, as is one handing a null on to a callee that reads no environment
 * (behind values the blocks hand in, which it leaves where they are), any other arm that
 * leaves a function appended, an arm reading what the dispatcher wrote stays selected by
 * its key, and the arm the other ladder's keys come to is chosen by the type of the
 * function the table holds.
 */
class WasmKeyedCalleesTest {

	@TempDir
	Path tempDir;

	/** The keys of each dispatcher's callee. */
	private static final int RUN = 40;

	/** One past the largest key: two runs, three keys between them, one of no arm. */
	private static final int KEYS = 2 * RUN + 4;

	// Type 0: struct {i32 key, eqref environment}, a function value. Type 1: (eqref,
	// eqref) -> eqref, the dispatcher of one argument and its callees. Type 2: the same
	// of two arguments. Type 3: (eqref) -> eqref, a callee taking no environment. Type
	// 4: (i32, i32) -> i32, the exports. Type 5: (eqref, eqref) -> (eqref, eqref), a
	// block handing two values on.
	//
	// Functions 0..2 are callees, 3 and 4 the dispatchers, 5 and 6 the exports calling
	// them with a function value of the key and the environment 1000.
	private static byte[] module() {
		return module(false);
	}

	// With `handing`, the dispatcher of two arguments reads the environment and its
	// first argument once in front of blocks that hand them on, as the arms' first reads
	// once (WasmLadderArms).
	private static byte[] module(boolean handing) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types
				.addRecGroup(rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I32))
					.addField(false, w -> w.writeRefType(true, Type.EQ.code()))))
				.addFunc(new Type[] { Type.EQ, Type.EQ }, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.EQ, Type.EQ, Type.EQ }, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[] { Type.EQ, Type.EQ }, new Type[] { Type.EQ, Type.EQ }))
			.writeFunction(functions -> {
				for (int type : new int[] { 1, 3, 2, 1, 2, 4, 4 }) {
					functions.addFunction(type);
				}
			})
			.writeExport(exports -> exports.addExport("one", ExternalKind.FUNCTION, 5)
				.addExport("two", ExternalKind.FUNCTION, 6))
			.writeCode(code -> {
				// 0: environment + x; 1: -x; 2: x + y, its first parameter never read
				code.addFunction(body(w -> sum(w, 0, 1)));
				code.addFunction(body(w -> {
					w.write(Instruction.I32_CONST, 0);
					number(w, 0);
					w.write(Instruction.I32_SUB);
					box(w);
				}));
				code.addFunction(body(w -> sum(w, 1, 2)));
				code.addFunction(one());
				code.addFunction(two(handing));
				code.addFunction(export(3, 1));
				code.addFunction(export(4, 2));
			});
		return out.toByteArray();
	}

	// The dispatcher of one argument. Keys 0..39: the environment and the argument
	// handed on to function 0. Key 40: the environment read and dropped, function 1
	// called. Key 41: instructions of its own, over a local of the dispatcher it writes
	// first. Key 42: a local the dispatcher wrote in front of the ladder. Keys 43..82,
	// the other dispatcher's: the report behind the ladder, -1. Any other key traps.
	private static byte[] one() {
		List<Consumer<WasmWriter>> arms = new ArrayList<>();
		arms.add(w -> {
			field(w, 1);
			local(w, 1);
			op(w, Instruction.RETURN_CALL, 0);
		});
		arms.add(w -> {
			field(w, 1);
			w.write(Instruction.DROP);
			local(w, 1);
			op(w, Instruction.RETURN_CALL, 1);
		});
		arms.add(w -> {
			local(w, 1);
			op(w, Instruction.SET_LOCAL, 4);
			sum(w, 4, 4);
			w.write(Instruction.RETURN);
		});
		arms.add(w -> {
			local(w, 3);
			w.write(Instruction.RETURN);
		});
		arms.add(w -> op(w, Instruction.BR, 1));
		int[] labels = new int[KEYS - 1];
		labels[RUN] = 1;
		labels[RUN + 1] = 2;
		labels[RUN + 2] = 3;
		java.util.Arrays.fill(labels, RUN + 3, KEYS - 1, 4);
		return dispatcher(2, arms, labels, -1, false);
	}

	// The dispatcher of two arguments. Keys 43..82: handed on to function 2 behind a
	// null in the place of the environment, which that function never reads -- over the
	// values handed in, where they are, which the arm leaves under its own. Every key of
	// the other dispatcher: the report, -2.
	private static byte[] two(boolean handing) {
		List<Consumer<WasmWriter>> arms = new ArrayList<>();
		arms.add(w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ.code());
			local(w, 1);
			local(w, 2);
			op(w, Instruction.RETURN_CALL, 2);
		});
		arms.add(w -> op(w, Instruction.BR, 1));
		int[] labels = new int[KEYS - 1];
		java.util.Arrays.fill(labels, 0, RUN + 3, 1);
		return dispatcher(3, arms, labels, -2, handing);
	}

	// A dispatcher as the compiler writes one: the key read off the first parameter
	// into the first local, the second parameter kept in the next (a local written in
	// front of the ladder), then the report's block, the default's and the arms', a
	// table over the key in the innermost, each arm behind its block's end. With
	// `handing` the environment and the first argument are read in front of the blocks,
	// which hand them on, and the report drops them.
	private static byte[] dispatcher(int keyLocal, List<Consumer<WasmWriter>> arms, int[] labels, int report,
			boolean handing) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(2, 1);
		w.write(Type.I32);
		w.write(2);
		w.writeRefType(true, Type.EQ.code());
		field(w, 0);
		op(w, Instruction.SET_LOCAL, keyLocal);
		local(w, 1);
		op(w, Instruction.SET_LOCAL, keyLocal + 1);
		if (handing) {
			field(w, 1);
			local(w, 1);
		}
		for (int block = 0; block < arms.size() + 2; block++) {
			w.write(Instruction.BLOCK, handing ? 5 : 0x40);
		}
		local(w, keyLocal);
		w.write(Instruction.BR_TABLE);
		w.writeUnsignedLeb128(labels.length);
		for (int label : labels) {
			w.writeUnsignedLeb128(label);
		}
		w.writeUnsignedLeb128(arms.size());
		for (Consumer<WasmWriter> arm : arms) {
			w.write(Instruction.END);
			arm.accept(w);
		}
		w.write(Instruction.END);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		if (handing) {
			w.write(Instruction.DROP);
			w.write(Instruction.DROP);
		}
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(report);
		box(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// (key, x) -> the dispatcher's answer for a function value of the key, the
	// environment 1000, and x (then x + 1) for its arguments.
	private static byte[] export(int dispatcher, int arguments) {
		return body(w -> {
			local(w, 0);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1000);
			box(w);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW, 0);
			for (int a = 0; a < arguments; a++) {
				local(w, 1);
				w.write(Instruction.I32_CONST, a);
				w.write(Instruction.I32_ADD);
				box(w);
			}
			op(w, Instruction.CALL, dispatcher);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(Type.I31.code());
			w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		});
	}

	private static byte[] body(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// The sum of the fixnums in the locals, boxed.
	private static void sum(WasmWriter w, int... locals) {
		for (int i = 0; i < locals.length; i++) {
			number(w, locals[i]);
			if (i > 0) {
				w.write(Instruction.I32_ADD);
			}
		}
		box(w);
	}

	private static void number(WasmWriter w, int local) {
		local(w, local);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	private static void box(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	private static void local(WasmWriter w, int index) {
		op(w, Instruction.GET_LOCAL, index);
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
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

	@Test
	void theCalleesOfTwoLaddersGoThroughOneTableByKey() throws Exception {
		byte[] module = module(true);
		validate(module);

		byte[] tabled = WasmKeyedCallees.table(module, new int[] { 3, 4 }, new int[0], KEYS);

		assertThat(tabled.length).isLessThan(module.length);
		validate(tabled);
		List<WasmSections.Section> sections = WasmSections.parseSections(tabled);
		// one table, a slot a key
		assertThat(Objects.requireNonNull(WasmSections.find(sections, 4)).payload()).containsExactly(1, 0x70, 1, KEYS,
				KEYS);
		// keys 0..39 function 0, the callee their arm handed on to; 40 and 41 the
		// functions appended for their arms; 42, which stays an arm, a function neither
		// dispatcher calls, so one segment holds them all; 43..82 function 2
		byte[] element = Objects.requireNonNull(WasmSections.find(sections, 9)).payload();
		assertThat(java.util.Arrays.copyOf(element, 6)).containsExactly(1, 0, Instruction.I32_CONST, 0, Instruction.END,
				KEYS - 1);
		assertThat(java.util.Arrays.copyOfRange(element, 6, 6 + RUN)).containsOnly(0);
		assertThat(java.util.Arrays.copyOfRange(element, 6 + RUN, 6 + RUN + 3)).containsExactly(7, 8, 1);
		assertThat(java.util.Arrays.copyOfRange(element, 6 + RUN + 3, element.length)).hasSize(RUN).containsOnly(2);
		assertThat(WasmSections.parseFunctionSection(Objects.requireNonNull(WasmSections.find(sections, 3)).payload()))
			.containsExactly(1, 3, 2, 1, 2, 4, 4, 1, 1);
		List<byte[]> entries = WasmSections
			.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload());
		// the arm that dropped the environment, without it; the arm of its own
		// instructions, the dispatcher's local its own
		assertThat(entries.get(7)).containsExactly(0, Instruction.GET_LOCAL, 1, Instruction.RETURN_CALL, 1,
				Instruction.END);
		assertThat(entries.get(8)).startsWith(1, 1, 0x6D, Instruction.GET_LOCAL, 1, Instruction.SET_LOCAL, 2,
				Instruction.GET_LOCAL, 2);
		// The dispatcher of one argument: the key's function called where it is one of
		// this dispatcher's type; else key 42 selected, the report chosen by the other
		// dispatcher's type, and any other key the trap.
		ByteArrayOutputStream expected = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(expected);
		w.write(2, 1);
		w.write(Type.I32);
		w.write(2);
		w.writeRefType(true, Type.EQ.code());
		field(w, 0);
		op(w, Instruction.SET_LOCAL, 2);
		local(w, 1);
		op(w, Instruction.SET_LOCAL, 3);
		w.write(Instruction.BLOCK, 0x70);
		field(w, 1);
		local(w, 1);
		local(w, 2);
		w.write(0x25, 0);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL, 1, 0, 0x70, 1);
		op(w, Instruction.RETURN_CALL_REF, 1);
		w.write(Instruction.END, Instruction.DROP);
		for (int block = 0; block < 5; block++) {
			w.write(Instruction.BLOCK, 0x40);
		}
		local(w, 2);
		w.write(Instruction.I32_CONST, RUN + 2, Instruction.I32_EQ, Instruction.BR_IF, 1);
		w.write(Instruction.END);
		local(w, 2);
		w.write(0x25, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST, 2);
		w.write(Instruction.BR_IF, 1, Instruction.BR, 2);
		w.write(Instruction.END);
		local(w, 3);
		w.write(Instruction.RETURN);
		w.write(Instruction.END, Instruction.BR, 1);
		w.write(Instruction.END, Instruction.UNREACHABLE);
		w.write(Instruction.END, Instruction.I32_CONST, 0x7F);
		box(w);
		w.write(Instruction.END);
		assertThat(entries.get(3)).isEqualTo(expected.toByteArray());
		for (String export : List.of("one", "two")) {
			for (int key = 0; key < KEYS - 1; key++) {
				@Nullable String answer = invoke(module, export, key, 5);
				if (answer != null) {
					assertThat(invoke(tabled, export, key, 5)).as("%s of key %d", export, key).isEqualTo(answer);
				}
			}
		}
		// a module with a table is left as it is, and so is one whose ladders are not
		// among the functions named
		assertThat(WasmKeyedCallees.table(tabled, new int[] { 3, 4 }, new int[0], KEYS)).isSameAs(tabled);
		assertThat(WasmKeyedCallees.table(module, new int[] { 5 }, new int[0], KEYS)).isSameAs(module);
	}

	@Test
	void keysPastATablesSlotsStandInRunsAndAReaderChoosesByType() throws Exception {
		// The same module with 20,000 ids in front of every key but 0..39: the table is
		// the two runs of keys one behind the other and a slot that holds nothing, the
		// slot read once in front of the call. The dispatcher of two arguments as a
		// reader calls nothing through the table and still chooses its report by type.
		int far = 20_000;
		byte[] module = far(module(), far);
		validate(module);

		byte[] tabled = WasmKeyedCallees.table(module, new int[] { 3 }, new int[] { 4 }, far + KEYS);

		assertThat(tabled.length).isLessThan(module.length);
		validate(tabled);
		List<WasmSections.Section> sections = WasmSections.parseSections(tabled);
		// keys 0..39, then 20,040 and 20,041, then the slot of every other key
		assertThat(Objects.requireNonNull(WasmSections.find(sections, 4)).payload()).containsExactly(1, 0x70, 1,
				RUN + 3, RUN + 3);
		byte[] element = Objects.requireNonNull(WasmSections.find(sections, 9)).payload();
		assertThat(java.util.Arrays.copyOf(element, 6)).containsExactly(1, 0, Instruction.I32_CONST, 0, Instruction.END,
				RUN + 2);
		assertThat(java.util.Arrays.copyOfRange(element, 6, 6 + RUN)).containsOnly(0);
		assertThat(java.util.Arrays.copyOfRange(element, 6 + RUN, element.length)).containsExactly(7, 8);
		for (String export : List.of("one", "two")) {
			for (int key : new int[] { 0, RUN - 1, far + RUN, far + RUN + 1, far + RUN + 2, far + RUN + 3,
					far + KEYS - 2 }) {
				@Nullable String answer = invoke(module, export, key, 5);
				if (answer != null) {
					assertThat(invoke(tabled, export, key, 5)).as("%s of key %d", export, key).isEqualTo(answer);
				}
			}
		}
	}

	// The module with the keys from 40 on moved up by `far`: each dispatcher's table
	// over the key becomes a table over the first forty keys in a block of its own,
	// which any other key leaves for a table over the others.
	private static byte[] far(byte[] module, int far) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		List<byte[]> entries = new ArrayList<>(
				WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload()));
		for (int dispatcher : new int[] { 3, 4 }) {
			byte[] entry = entries.get(dispatcher);
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			WasmWriter w = new WasmWriter(out);
			int table = 0;
			while (entry[table] != Instruction.BR_TABLE) {
				table++;
			}
			int keyLocal = entry[table - 1];
			int labels = table + 2;
			// block local.get $key br_table <the first keys' arm, one deeper> x 40 0
			// end local.get $key i32.const far + 40 i32.sub br_table <the others>
			out.write(entry, 0, table - 2);
			w.write(Instruction.BLOCK, 0x40);
			local(w, keyLocal);
			w.write(Instruction.BR_TABLE, RUN);
			for (int key = 0; key < RUN; key++) {
				w.write(entry[labels + key] + 1);
			}
			w.write(0);
			w.write(Instruction.END);
			local(w, keyLocal);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(far + RUN);
			w.write(Instruction.I32_SUB);
			w.write(Instruction.BR_TABLE, KEYS - 1 - RUN);
			out.write(entry, labels + RUN, entry.length - (labels + RUN));
			entries.set(dispatcher, out.toByteArray());
		}
		ByteArrayOutputStream code = new ByteArrayOutputStream();
		WasmSections.writeU(code, entries.size());
		for (byte[] entry : entries) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<WasmSections.Section> rebuilt = new ArrayList<>();
		for (WasmSections.Section s : sections) {
			rebuilt.add(s.id() == 10 ? new WasmSections.Section(10, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	private void validate(byte[] module) throws IOException, InterruptedException {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = this.tempDir.resolve("keyed.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	private @Nullable String invoke(byte[] module, String export, int... arguments)
			throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		List<String> command = new ArrayList<>(List.of("wasmtime", "run", "-W",
				"gc=y,function-references=y,tail-call=y", "--invoke", export, file.toString()));
		for (int argument : arguments) {
			command.add(Integer.toString(argument));
		}
		Process run = new ProcessBuilder(command)
			.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
			.start();
		String stdout = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String stderr = new String(run.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(run.waitFor()).as("wasmtime run failed:%n%s", stderr).isZero();
		return stdout.trim();
	}

	private static boolean onPath(String command) {
		String path = System.getenv("PATH");
		if (path == null) {
			return false;
		}
		for (String dir : path.split(java.io.File.pathSeparator)) {
			if (Files.isExecutable(Path.of(dir, command))) {
				return true;
			}
		}
		return false;
	}

}
