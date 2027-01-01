package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Function bodies a module pass is tested on, written as text: one module of all of them,
 * what the pass leaves of each, and that each answers what it answered.
 */
final class WasmBodyCases {

	/** The instructions the functions are written in: a sub-opcode behind its prefix. */
	private static final Map<String, Integer> OPCODES = Map.ofEntries(Map.entry("unreachable", 0x00),
			Map.entry("block", 0x02), Map.entry("loop", 0x03), Map.entry("if", 0x04), Map.entry("else", 0x05),
			Map.entry("throw", 0x08), Map.entry("end", 0x0B), Map.entry("br_if", 0x0D), Map.entry("br", 0x0C),
			Map.entry("return", 0x0F), Map.entry("call", 0x10), Map.entry("return_call", 0x12), Map.entry("drop", 0x1A),
			Map.entry("try_table", 0x1F), Map.entry("local.get", 0x20), Map.entry("local.set", 0x21),
			Map.entry("local.tee", 0x22), Map.entry("global.get", 0x23), Map.entry("global.set", 0x24),
			Map.entry("i32.const", 0x41), Map.entry("i64.const", 0x42), Map.entry("i32.eq", 0x46),
			Map.entry("i64.eq", 0x51), Map.entry("i64.ne", 0x52), Map.entry("i64.lt_u", 0x54),
			Map.entry("i32.add", 0x6A), Map.entry("i32.div_s", 0x6D), Map.entry("i64.add", 0x7C),
			Map.entry("i64.shl", 0x86), Map.entry("i64.shr_s", 0x87), Map.entry("i32.wrap_i64", 0xA7),
			Map.entry("i64.extend_i32_s", 0xAC), Map.entry("i64.extend32_s", 0xC4), Map.entry("ref.null", 0xD0),
			Map.entry("ref.is_null", 0xD1), Map.entry("struct.new", 0xFB00), Map.entry("struct.get", 0xFB02),
			Map.entry("struct.set", 0xFB05), Map.entry("array.new_fixed", 0xFB08), Map.entry("array.get", 0xFB0B),
			Map.entry("array.set", 0xFB0E), Map.entry("ref.test", 0xFB14), Map.entry("ref.cast", 0xFB16),
			Map.entry("br_on_cast_fail", 0xFB19), Map.entry("ref.i31", 0xFB1C), Map.entry("i31.get_s", 0xFB1D));

	/**
	 * What the functions are written with besides: the slots of the object in local 0 and
	 * the integers in them; the integer in field 0 of the cell global 1 holds, which
	 * function 4 stores; whether the integer a case is handed is the 5 all are run with;
	 * the number in the box local 0 holds, for one past the i31 range by the function
	 * that reads any and the one that traps for more than 32 bits, or leaving the block
	 * around where it is no number; the box of the number in a local.
	 */
	private static final Map<String, String> SHORT = Map.of("SLOTS", "local.get 0; ref.cast 1; struct.get 1 1", "FIRST",
			"i32.const 0; array.get 0; ref.cast i31; i31.get_s", "SECOND",
			"i32.const 1; array.get 0; ref.cast i31; i31.get_s", "CELL",
			"global.get 1; struct.get 2 0; ref.cast i31; i31.get_s", "FIVE", "local.get 1; i64.const 5; i64.eq",
			"NUMBER", unbox("call 1"), "INT", unbox("call 2"), "LEAVE", unbox("call 3; br_if 1"), "BOX", box(1),
			"BOX_OF_2", box(2));

	private static String unbox(String boxed) {
		return "local.get 0; block 5; block 7; br_on_cast_fail 0 i31; i31.get_s; i64.extend_i32_s; br 1; end; " + boxed
				+ "; end";
	}

	static String box(int local) {
		String number = "local.get " + local;
		return number + "; i64.const 33; i64.shl; i64.const 33; i64.shr_s; " + number + "; i64.eq; if eqref; " + number
				+ "; i32.wrap_i64; ref.i31; else; " + number + "; call 0; end";
	}

	/** An object: 7, then two slots, the integer it is made of and twice that. */
	static final String OBJECT = "i32.const 7; local.get 0; ref.i31; "
			+ "local.get 0; local.get 0; i32.add; ref.i31; array.new_fixed 0 2; struct.new 1";

	/** A boxed integer past the i31 range, of 32 bits. */
	static final String BOXED = "local.get 0; i64.extend_i32_s; i64.const 1073741824; i64.add; call 0";

	/** Computes again what it answers, a reference that is not null. */
	static final String NEVER_NULL = "local.get 0; ref.cast 1; drop; local.get 0; ref.cast 1";

	/** One of more than 32 bits. */
	static final String WIDE = "local.get 0; i64.extend_i32_s; i64.const 1099511627776; i64.add; call 0";

	/**
	 * A function {@code (eqref, i64) -> i32}, handed what {@code given} makes of 5 and 5.
	 *
	 * @param body its instructions, the locals it declares in front
	 * @param once those the pass leaves, the same where they stay
	 * @param answer what it answers, null where it traps
	 */
	record Case(String name, String given, String body, String once, @Nullable Integer answer) {

		static Case stays(String name, String given, String body, @Nullable Integer answer) {
			return new Case(name, given, body, body, answer);
		}

	}

	/** The functions in front of the cases'. */
	static final int HELPERS = 11;

	private WasmBodyCases() {
	}

	/**
	 * A module of the cases, behind {@link #HELPERS} functions. Types: 0 an array of
	 * eqref, 1 struct { i32, slots } whose fields nothing here stores, 2 struct { eqref,
	 * slots } whose fields functions store, 3 struct { i64 }, the box; 4 (i64) -> eqref,
	 * 5 (eqref) -> i64, 6 (eqref) -> (i64, i32), 7 (eqref) -> eqref, 8 a case's, 9
	 * (eqref) -> i32, 10 () -> (), 11 (i32) -> i32, 12 (i32) -> an i32 a case that
	 * answers, 13 (eqref) -> (ref 1). Function 8 stores where it throws alone, by a call
	 * that does not come back, 9 catches what it throws behind a store, and the last in
	 * front of the cases answers what no null local can. The exports run a case each that
	 * traps, and all others.
	 * @param next whether function 0 boxes the number behind the one it is handed
	 */
	static byte[] module(List<Case> cases, boolean next) {
		List<String> bodies = new ArrayList<>(List.of(
				(next ? "local.get 0; i64.const 1; i64.add; local.tee 0; " : "local.get 0; ")
						+ "i64.const 1073741824; i64.add; i64.const 2147483648; i64.lt_u; if eqref; "
						+ "local.get 0; i32.wrap_i64; ref.i31; else; local.get 0; struct.new 3; end",
				"local.get 0; ref.cast 3; struct.get 3 0",
				"(local i64); local.get 0; ref.cast 3; struct.get 3 0; local.tee 1; i64.extend32_s; local.get 1; "
						+ "i64.ne; if; unreachable; end; local.get 1",
				"block eqref; local.get 0; br_on_cast_fail 0 3; struct.get 3 0; i32.const 0; return; end; drop; "
						+ "i64.const 0; i32.const 1",
				"global.get 1; i32.const 9; ref.i31; struct.set 2 0", "throw 0", "NUMBER; i32.wrap_i64", "CELL",
				"local.get 0; ref.is_null; if; call 4; call 5; end; i32.const 1",
				"block; try_table i32 0 0; call 4; call 5; i32.const 0; end; unreachable; end; i32.const 2",
				NEVER_NULL));
		List<Integer> types = new ArrayList<>(List.of(4, 5, 5, 6, 10, 10, 9, 9, 9, 9, 13));
		List<String> runs = new ArrayList<>();
		for (Case of : cases) {
			runs.add("global.get 1; i32.const 3; ref.i31; struct.set 2 0; " + of.given()
					+ "; local.get 0; i64.extend_i32_s; call " + bodies.size());
			types.add(8);
			bodies.add(of.body());
		}
		List<Integer> trapping = new ArrayList<>();
		List<String> answering = new ArrayList<>();
		for (int i = 0; i < cases.size(); i++) {
			if (cases.get(i).answer() != null) {
				answering.add(runs.get(i));
				continue;
			}
			trapping.add(i);
			bodies.add(runs.get(i));
			types.add(11);
		}
		bodies.add(String.join("; ", answering));
		types.add(12);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(section -> section.addRecGroup(group -> group.addSubFinalArray(w -> {
				w.writeRefType(true, Type.EQ);
				w.write(Mutability.VAR);
			})
				.addSubFinalStruct(fields -> fields.addField(true, w -> w.write(Type.I32))
					.addField(true, w -> w.writeRefType(true, 0)))
				.addSubFinalStruct(fields -> fields.addField(true, w -> w.writeRefType(true, Type.EQ))
					.addField(true, w -> w.writeRefType(true, 0))))
				.addRecGroup(group -> group.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I64))))
				.addFunc(new Type[] { Type.I64 }, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I64 })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I64, Type.I32 })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.EQ, Type.I64 }, new Type[] { Type.I32 })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I32 })
				.addFunc(new Type[] {}, new Type[] {})
				.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[] { Type.I32 }, answering.stream().map(run -> Type.I32).toArray(Type[]::new))
				.add(w -> w.write(Type.FUNC, 1, Type.EQ, 1).writeRefType(false, 1)))
			.writeFunction(functions -> types.forEach(functions::addFunction))
			.writeTagSection(tags -> tags.addTag(10))
			.writeGlobal(globals -> globals
				.addGlobal(Type.EQ, Mutability.VAR,
						w -> w.write((Object) code("i32.const 8; i32.const 30; ref.i31; i32.const 40; ref.i31; "
								+ "array.new_fixed 0 2; struct.new 1")))
				.add(w -> w.writeRefType(false, 2)
					.write(Mutability.CONST)
					.write((Object) code("i32.const 3; ref.i31; ref.null 0; struct.new 2"))
					.write(Instruction.END)))
			.writeExport(exports -> {
				exports.addExport("all", ExternalKind.FUNCTION, bodies.size() - 1);
				for (int i = 0; i < trapping.size(); i++) {
					exports.addExport("run-" + trapping.get(i), ExternalKind.FUNCTION, HELPERS + cases.size() + i);
				}
			})
			.writeCode(section -> bodies.forEach(body -> section.addFunction(entry(body))));
		return out.toByteArray();
	}

	/** The instructions of a text, those it is short for among them. */
	static List<String> spelled(String text) {
		return Stream.of(text.split(";"))
			.map(String::trim)
			.flatMap(part -> SHORT.containsKey(part) ? spelled(SHORT.get(part)).stream() : Stream.of(part))
			.toList();
	}

	static ValType type(String name) {
		boolean nullable = name.endsWith("?");
		return switch (name) {
			case "i32" -> ValType.I32;
			case "i64" -> ValType.I64;
			case "eqref" -> new ValType(0x63, WasmCodeModel.HEAP_EQ, true);
			default -> new ValType(nullable ? 0x63 : 0x64, heap(name.replace("?", "")), nullable);
		};
	}

	static String name(ValType type) {
		if (!type.isRef()) {
			return type.isI32() ? "i32" : "i64";
		}
		return type.heap() == WasmCodeModel.HEAP_EQ ? "eqref" : heap(type.heap()) + (type.nullable() ? "?" : "");
	}

	private static int heap(String name) {
		return switch (name) {
			case "i31" -> WasmCodeModel.HEAP_I31;
			case "eqref" -> WasmCodeModel.HEAP_EQ;
			default -> Integer.parseInt(name);
		};
	}

	private static String heap(int heap) {
		return heap == WasmCodeModel.HEAP_I31 ? "i31" : heap == WasmCodeModel.HEAP_EQ ? "eqref" : "" + heap;
	}

	static byte[] entry(String text) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		List<ValType> locals = new ArrayList<>();
		if (text.startsWith("(local ")) {
			String declared = text.substring("(local ".length(), text.indexOf(')'));
			Stream.of(declared.split(" ")).map(WasmBodyCases::type).forEach(locals::add);
			text = text.substring(text.indexOf(';') + 1);
		}
		WasmCodeModel.writeLocals(out, locals);
		out.writeBytes(code(text));
		out.write(Instruction.END);
		return out.toByteArray();
	}

	static byte[] code(String text) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (String instruction : spelled(text)) {
			String[] parts = instruction.split(" ");
			int opcode = Objects.requireNonNull(OPCODES.get(parts[0]), instruction);
			if (opcode > 0xFF) {
				out.write(Instruction.GC_PREFIX);
			}
			out.write(opcode & 0xFF);
			switch (parts[0]) {
				case "block", "loop", "if", "try_table" -> {
					if (parts.length == 1) {
						out.write(0x40);
					}
					else if (Character.isDigit(parts[1].charAt(0))) {
						WasmSections.writeS(out, Integer.parseInt(parts[1]));
					}
					else {
						WasmCodeModel.writeValType(out, type(parts[1]));
					}
					if (opcode == Instruction.TRY_TABLE) {
						out.writeBytes(new byte[] { 1, Instruction.CATCH, Byte.parseByte(parts[2]),
								Byte.parseByte(parts[3]) });
					}
				}
				case "i32.const", "i64.const" -> new WasmWriter(out).writeSignedLeb128(Long.parseLong(parts[1]));
				case "ref.null", "ref.test", "ref.cast" -> WasmSections.writeS(out, heap(parts[1]));
				case "br_on_cast_fail" -> {
					// from an eqref to a reference that is not null
					out.write(1);
					WasmSections.writeU(out, Integer.parseInt(parts[1]));
					WasmSections.writeS(out, WasmCodeModel.HEAP_EQ);
					WasmSections.writeS(out, heap(parts[2]));
				}
				default -> {
					for (int i = 1; i < parts.length; i++) {
						WasmSections.writeU(out, Integer.parseInt(parts[i]));
					}
				}
			}
		}
		return out.toByteArray();
	}

	/** What a function's entry holds, written as {@link #spelled} leaves a case's. */
	static List<String> text(byte[] module, int function) {
		List<Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(function);
		WasmCodeModel.Body body = WasmCodeModel.decode(entry, types);
		List<String> out = new ArrayList<>();
		if (!body.locals().isEmpty()) {
			out.add("(local " + body.locals().stream().map(WasmBodyCases::name).collect(Collectors.joining(" ")) + ")");
		}
		for (Instr in : body.code().subList(0, body.code().size() - 1)) {
			int opcode = in.op == Instruction.GC_PREFIX ? in.op << 8 | in.sub : in.op;
			String name = OPCODES.entrySet()
				.stream()
				.filter(of -> of.getValue() == opcode)
				.map(Map.Entry::getKey)
				.findFirst()
				.orElseThrow();
			int[] at = { in.start + 1 };
			out.add(name + switch (name) {
				case "block", "loop", "if", "try_table" -> {
					int type = entry[at[0]] & 0xFF;
					String result = type == 0x40 ? ""
							: " " + (type < 0x40 ? "" + type : name(WasmCodeModel.readValType(entry, at)));
					yield in.catches == null ? result
							: result + " " + in.catches.get(0).tag() + " " + in.catches.get(0).label();
				}
				case "i32.const" -> " " + in.a;
				case "i64.const" -> " " + signed(entry, in.start + 1);
				case "ref.null", "ref.test", "ref.cast" -> " " + heap((int) in.a);
				case "br_on_cast_fail" -> " " + in.a + " " + heap(Objects.requireNonNull(in.cast).to());
				case "struct.get", "struct.set", "array.new_fixed" -> " " + in.a + " " + in.b;
				case "br", "br_if", "call", "return_call", "throw", "local.get", "local.set", "local.tee", "global.get",
						"global.set", "struct.new", "array.get", "array.set" ->
					" " + in.a;
				default -> "";
			});
		}
		return out;
	}

	private static long signed(byte[] entry, int from) {
		long value = 0;
		int shift = 0;
		for (int i = from;; i++) {
			value |= (long) (entry[i] & 0x7F) << shift;
			shift += 7;
			if (entry[i] >= 0) {
				return (entry[i] & 0x40) != 0 && shift < Long.SIZE ? value | -1L << shift : value;
			}
		}
	}

	/**
	 * Has each case be what the pass leaves of it, and answer what it answered.
	 * @param dir where the modules may be written
	 * @param module the {@link #module} of the cases
	 * @param done what the pass made of it
	 */
	static void check(Path dir, List<Case> cases, byte[] module, byte[] done) throws Exception {
		for (int i = 0; i < cases.size(); i++) {
			assertThat(text(done, HELPERS + i)).as(cases.get(i).name()).isEqualTo(spelled(cases.get(i).once()));
		}
		assumeTrue(onPath("wasm-tools"), "wasm-tools not on PATH; skipping validation");
		List<Path> files = List.of(Files.write(dir.resolve("before.wasm"), module),
				Files.write(dir.resolve("after.wasm"), done));
		for (Path file : files) {
			run(true, "wasm-tools", "validate", file.toString());
		}
		assumeTrue(onPath("wasmtime"), "wasmtime not on PATH; skipping execution");
		String answers = cases.stream()
			.map(Case::answer)
			.filter(Objects::nonNull)
			.map(String::valueOf)
			.collect(Collectors.joining("\n"));
		for (Path file : files) {
			assertThat(run(true, "wasmtime", "run", "--invoke", "all", file.toString(), "5").lines()
				.filter(line -> !line.startsWith("warning"))
				.collect(Collectors.joining("\n"))).isEqualTo(answers);
			for (int i = 0; i < cases.size(); i++) {
				if (cases.get(i).answer() == null) {
					run(false, "wasmtime", "run", "--invoke", "run-" + i, file.toString(), "5");
				}
			}
		}
	}

	static String run(boolean succeeds, String... command) throws Exception {
		Process process = new ProcessBuilder(command).redirectErrorStream(true)
			.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor() == 0).as("%s:%n%s", String.join(" ", command), output).isEqualTo(succeeds);
		return output;
	}

	static boolean onPath(String command) {
		return Stream.of(Objects.requireNonNullElse(System.getenv("PATH"), "").split(File.pathSeparator))
			.anyMatch(dir -> Files.isExecutable(Path.of(dir, command)));
	}

}
