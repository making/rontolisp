package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static am.ik.wasm.WasmBodyCases.box;
import static am.ik.wasm.WasmBodyCases.run;
import static am.ik.wasm.WasmBodyCases.spelled;
import static am.ik.wasm.WasmBodyCases.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * An integer handed on as the number it is, on hand-assembled functions that call one
 * another: a parameter, an answer, a local and what a frame leaves are an {@code i64}
 * where every value they take is an integer, or is read as one before anything else can
 * happen; what may be none, and what something else than a call names, stays a reference;
 * and every program answers, or traps, as it did.
 */
class WasmRawIntegersTest {

	private static final String BOXER = "i64 -> eqref; local.get 0; i64.const 1073741824; i64.add; "
			+ "i64.const 2147483648; i64.lt_u; if eqref; local.get 0; i32.wrap_i64; ref.i31; else; "
			+ "local.get 0; struct.new 0; end";

	/** 2^32, as an object and as the number. */
	private static final String BOXED = "i64.const 4294967296; call 0";

	private static final String NUMBER = "i64.const 4294967296";

	/** What $f throws, or a box. */
	private static final String LANDING = "block eqref; try_table i32 0 0; global.get 0; call $f; i32.wrap_i64; end; drop; "
			+ BOXED + "; end";

	/** Does what is seen. */
	private static final String SEEN = "global.get 1; global.set 2";

	// The number of the reference a local holds too: of an i31, else of the object.
	private static String number(int local) {
		return "ref.test i31; if i64; local.get " + local + "; ref.cast i31; i31.get_s; i64.extend_i32_s; else; "
				+ "local.get " + local + "; ref.cast 0; struct.get 0 0; end";
	}

	private static String read(int local) {
		return "local.get " + local + "; " + number(local);
	}

	private static String past32(int local) {
		return "i64.extend32_s; local.get " + local + "; i64.ne; if; unreachable; end; local.get " + local;
	}

	// The read that traps for more than 32 bits, by way of another local.
	private static String read32(int local, int by) {
		return read(local).replace("struct.get 0 0", "struct.get 0 0; local.tee " + by + "; " + past32(by));
	}

	/**
	 * Functions that call one another as {@code $name}, {@code run} the one that is run.
	 *
	 * @param functions a name, a type and the instructions each
	 * @param handed what the pass leaves of them
	 * @param answer the {@code i32} it answers, null where it traps
	 */
	private record Case(String name, List<String> functions, List<String> handed, @Nullable Integer answer) {

		static Case stays(String name, @Nullable Integer answer, String... functions) {
			return new Case(name, List.of(functions), List.of(functions), answer);
		}

	}

	private static final List<Case> CASES = List.of(
			new Case("a parameter that is read, of numbers boxed for it",
					List.of("f eqref -> i64; " + read(0),
							"run -> i32; (local i64); " + NUMBER + "; local.set 0; " + box(0) + "; call $f; "
									+ "i64.const 7; call 0; call $f; i64.add; i32.wrap_i64"),
					List.of("f i64 -> i64; local.get 0", "run -> i32; (local i64); " + NUMBER
							+ "; local.set 0; local.get 0; call $f; i64.const 7; call $f; i64.add; i32.wrap_i64"),
					7),
			new Case("of constants, of an i32 and of what an i31 cuts off",
					List.of("f eqref -> i64; " + read(0),
							"run -> i32; i32.const 7; ref.i31; call $f; global.get 1; call $f; i64.add; "
									+ "i32.const 1073741824; ref.i31; call $f; i64.add; "
									+ "i64.const 1073741827; i32.wrap_i64; ref.i31; call $f; i64.add; i32.wrap_i64"),
					List.of("f i64 -> i64; local.get 0",
							"run -> i32; i64.const 7; call $f; i64.const 12; call $f; i64.add; "
									+ "i64.const -1073741824; call $f; i64.add; i64.const 1073741827; i32.wrap_i64; "
									+ "ref.i31; i31.get_s; i64.extend_i32_s; call $f; i64.add; i32.wrap_i64"),
					-2147483626),
			new Case("an answer its callers read, on two ways, and by a tail call",
					List.of("f i64 -> eqref; local.get 0; i64.const 0; i64.eq; if; i32.const 9; ref.i31; return; end; "
							+ "local.get 0; return_call 0", "g i64 -> eqref; local.get 0; return_call $f",
							"run -> i32; (local eqref); i64.const 0; call $f; local.tee 0; " + number(0) + "; " + NUMBER
									+ "; call $g; local.tee 0; " + number(0) + "; i64.add; i32.wrap_i64"),
					List.of("f i64 -> i64; local.get 0; i64.const 0; i64.eq; if; i64.const 9; return; end; "
							+ "local.get 0; return", "g i64 -> i64; local.get 0; return_call $f",
							"run -> i32; (local i64); i64.const 0; call $f; local.tee 0; " + NUMBER
									+ "; call $g; local.tee 0; i64.add; i32.wrap_i64"),
					9),
			// The i32 frame behind the box: the box's own if is a frame of the body too.
			new Case("a local, and what a frame leaves it",
					List.of("run -> i32; (local i64 eqref); i64.const 5; local.set 0; " + box(0) + "; local.set 1; "
							+ read(1) + "; i64.const 5; i64.eq; if i32; i32.const 1; else; i32.const 0; end; if eqref; "
							+ BOXED + "; else; i32.const 3; ref.i31; end; local.set 1; " + read(1) + "; " + read(
									1)
							+ "; i64.add; local.get 1; ref.test i31; i64.extend_i32_s; i64.add; i32.wrap_i64"),
					List.of("run -> i32; (local i64 i64); i64.const 5; local.set 0; local.get 0; local.set 1; "
							+ "local.get 1; i64.const 5; i64.eq; if i32; i32.const 1; else; i32.const 0; end; if i64; "
							+ NUMBER + "; else; i64.const 3; end; local.set 1; local.get 1; local.get 1; i64.add; "
							+ "local.get 1; i64.const 1073741824; i64.add; i64.const 2147483648; i64.lt_u; "
							+ "i64.extend_i32_s; i64.add; i32.wrap_i64"),
					0),
			new Case("a number of 32 bits, trapped past them",
					List.of("f eqref -> i64; (local i64); " + read32(0, 1),
							"run -> i32; i64.const 5; call 0; call $f; i64.const 2147483648; call 0; call $f; i64.add; "
									+ "i32.wrap_i64"),
					List.of("f i64 -> i64; (local i64); local.get 0; " + past32(0),
							"run -> i32; i64.const 5; call $f; i64.const 2147483648; call $f; i64.add; i32.wrap_i64"),
					null),
			// What is a reference to anything.
			new Case("a reference the function reads first, read by its caller",
					List.of("f eqref -> i64; " + read(0) + "; " + read(0) + "; i64.add",
							"run -> i32; global.get 0; call $f; " + BOXED + "; call $f; i64.add; i32.wrap_i64"),
					List.of("f i64 -> i64; local.get 0; local.get 0; i64.add",
							"run -> i32; (local eqref); global.get 0; local.tee 0; " + number(0) + "; call $f; "
									+ NUMBER + "; call $f; i64.add; i32.wrap_i64"),
					6),
			new Case("read in front of the call, where something is done behind it",
					List.of("f eqref i32 -> i64; " + read(0) + "; " + read(0) + "; i64.add",
							"run -> i32; global.get 0; " + SEEN + "; i32.const 1; call $f; " + BOXED
									+ "; i32.const 1; call $f; i64.add; i32.wrap_i64"),
					List.of("f i64 i32 -> i64; local.get 0; local.get 0; i64.add",
							"run -> i32; (local i32 eqref); global.get 0; " + SEEN
									+ "; i32.const 1; local.set 0; local.set 1; local.get 1; " + number(1)
									+ "; local.get 0; call $f; " + NUMBER
									+ "; i32.const 1; call $f; i64.add; i32.wrap_i64"),
					6),
			Case.stays("one the function reads behind something it does", 6,
					"f eqref -> i64; " + SEEN + "; " + read(0) + "; " + read(0) + "; i64.add",
					"run -> i32; global.get 0; call $f; " + BOXED + "; call $f; i64.add; i32.wrap_i64"),
			Case.stays("one a path of the function does not read", 1,
					"f eqref i32 -> i64; local.get 1; if i64; " + read(0) + "; " + read(0)
							+ "; i64.add; else; i64.const 1; end",
					"run -> i32; ref.null eqref; i32.const 0; call $f; " + BOXED
							+ "; i32.const 1; call $f; i64.add; i32.wrap_i64"),
			new Case("an answer that is a reference, read by every caller",
					List.of("f -> eqref; global.get 0",
							"run -> i32; (local eqref); call $f; local.tee 0; " + number(0) + "; call $f; local.tee 0; "
									+ number(0) + "; i64.add; i32.wrap_i64"),
					List.of("f -> i64; (local eqref); global.get 0; local.tee 0; " + number(0),
							"run -> i32; (local i64); call $f; local.tee 0; call $f; local.tee 0; i64.add; i32.wrap_i64"),
					6),
			Case.stays("one a caller drops", 6, "f -> eqref; global.get 0",
					"run -> i32; (local eqref); call $f; drop; call $f; local.tee 0; " + number(0)
							+ "; call $f; local.tee 0; " + number(0) + "; i64.add; i32.wrap_i64"),
			Case.stays("a local that is null on a path", 0,
					"run -> i32; (local eqref); global.get 1; ref.is_null; if; " + BOXED
							+ "; local.set 0; end; local.get 0; ref.is_null; if i32; i32.const 0; else; " + read(0)
							+ "; " + read(0) + "; i64.add; i32.wrap_i64; end"),
			new Case("a parameter stored again, of what the next instruction reads",
					List.of("f eqref -> i64; " + read(0) + "; global.get 0; local.set 0; " + read(0) + "; i64.add",
							"run -> i32; " + BOXED + "; call $f; i32.wrap_i64"),
					List.of("f i64 -> i64; (local eqref); local.get 0; global.get 0; local.tee 1; " + number(1)
							+ "; local.set 0; local.get 0; i64.add",
							"run -> i32; " + NUMBER + "; call $f; i32.wrap_i64"),
					3),
			Case.stays("of what it does not", 4,
					"f eqref -> i64; " + read(0) + "; global.get 0; local.set 0; local.get 0; ref.is_null; "
							+ "i64.extend_i32_s; i64.add; i64.const 4; i64.add",
					"run -> i32; " + BOXED + "; call $f; i32.wrap_i64"),
			// Ends of a path.
			new Case("a number under what a path throws",
					List.of("run -> i32; (local eqref); " + BOXED
							+ "; global.get 1; ref.is_null; if; global.get 0; throw 0; end; local.set 0; " + read(0)
							+ "; " + read(0) + "; i64.add; i32.wrap_i64"),
					List.of("run -> i32; (local i64); " + NUMBER
							+ "; global.get 1; ref.is_null; if; global.get 0; throw 0; end; local.set 0; local.get 0; "
							+ "local.get 0; i64.add; i32.wrap_i64"),
					0),
			new Case("a frame a handler lands at, and the local read of it",
					List.of("f eqref -> i64; local.get 0; throw 0",
							"run -> i32; (local eqref); " + LANDING + "; local.set 0; " + read(0) + "; " + read(0)
									+ "; drop; i32.wrap_i64"),
					List.of("f eqref -> i64; local.get 0; throw 0",
							"run -> i32; (local i64 eqref); " + LANDING + "; local.tee 1; " + number(1)
									+ "; local.set 0; local.get 0; local.get 0; drop; i32.wrap_i64"),
					3),
			Case.stays("what code no path reaches leaves", 0,
					"run -> i32; (local eqref); block eqref; " + BOXED
							+ "; br 0; i32.const 1; ref.i31; end; local.set 0; " + read(0) + "; i32.wrap_i64"),
			// Tail calls.
			new Case("an answer read, of one that is a reference to others",
					List.of("f -> eqref; global.get 0", "g -> eqref; return_call $f",
							"run -> i32; (local eqref); call $f; ref.is_null; call $f; ref.is_null; i32.add; "
									+ "i64.extend_i32_s; call $g; local.tee 0; " + number(0)
									+ "; i64.add; call $g; local.tee 0; " + number(0) + "; i64.add; i32.wrap_i64"),
					List.of("f -> eqref; global.get 0",
							"g -> i64; (local eqref); call $f; local.tee 0; " + number(0) + "; return",
							"run -> i32; (local i64); call $f; ref.is_null; call $f; ref.is_null; i32.add; "
									+ "i64.extend_i32_s; call $g; local.tee 0; i64.add; call $g; local.tee 0; i64.add; "
									+ "i32.wrap_i64"),
					6),
			Case.stays("of one that calls it back", 6,
					"f i64 -> eqref; local.get 0; i64.const 0; i64.eq; if; global.get 0; return; end; "
							+ "local.get 0; i64.const -1; i64.add; return_call $g",
					"g i64 -> eqref; local.get 0; return_call $f",
					"run -> i32; (local eqref); i64.const 1; call $f; ref.is_null; i64.const 1; call $f; ref.is_null; "
							+ "i32.add; i64.extend_i32_s; i64.const 1; call $g; local.tee 0; " + number(0)
							+ "; i64.add; i64.const 1; call $g; local.tee 0; " + number(0) + "; i64.add; i32.wrap_i64"),
			// Names.
			Case.stays("a function something else names", 0,
					"named eqref -> i64; " + read(0) + "; " + read(0) + "; i64.add",
					"run -> i32; " + BOXED + "; call $named; i32.wrap_i64"),
			new Case("a second body, for the calls that hand one numbers",
					List.of("f eqref -> i64; " + SEEN + "; " + read(0) + "; " + read(0) + "; i64.add",
							"run -> i32; (local i64); " + NUMBER + "; local.set 0; global.get 0; call $f; " + box(0)
									+ "; call $f; i64.add; " + box(0) + "; call $f; i64.add; " + box(0)
									+ "; call $f; i64.add; i32.wrap_i64"),
					List.of("f eqref -> i64; " + SEEN + "; " + read(0) + "; " + read(0) + "; i64.add",
							"run -> i32; (local i64); " + NUMBER + "; local.set 0; global.get 0; call $f; local.get 0; "
									+ "call $f'; i64.add; local.get 0; call $f'; i64.add; local.get 0; call $f'; i64.add; "
									+ "i32.wrap_i64",
							"f' i64 -> i64; " + SEEN + "; local.get 0; local.get 0; i64.add"),
					6));

	private record Function(String type, String body) {

		// A function of a case, its calls of the others by their indices.
		static Function of(String text, Map<String, Integer> indices) {
			String body = text.substring(text.indexOf(';') + 1).trim();
			for (Map.Entry<String, Integer> name : indices.entrySet()) {
				body = body.replaceAll(java.util.regex.Pattern.quote("$" + name.getKey()) + "(?=;|$)",
						"" + name.getValue());
			}
			return new Function(text.substring(text.indexOf(' ') + 1, text.indexOf(';')).trim(), body);
		}

	}

	private static String name(String function) {
		return function.substring(0, function.indexOf(' '));
	}

	private static List<ValType> types(String names) {
		return Stream.of(names.trim().split(" ")).filter(name -> !name.isEmpty()).map(WasmBodyCases::type).toList();
	}

	private static FuncType type(String text) {
		int arrow = text.indexOf("->");
		return new FuncType(types(text.substring(0, arrow)), types(text.substring(arrow + 2)));
	}

	/** The functions of every case behind the boxer, in the order they stand in. */
	private static Map<Case, Map<String, Integer>> indices() {
		Map<Case, Map<String, Integer>> indices = new LinkedHashMap<>();
		int next = 1;
		for (Case of : CASES) {
			Map<String, Integer> own = new LinkedHashMap<>();
			for (String function : of.functions()) {
				own.put(name(function), next++);
			}
			indices.put(of, own);
		}
		return indices;
	}

	// Type 0 is the box's, 1 the tag's (eqref) -> (). Globals: 0 a reference to the
	// object of 3, 1 an i31 of 12 nothing stores, 2 what is done is stored in. The
	// exports: each case that traps, all others, and what one names.
	private static byte[] module() {
		Map<FuncType, Integer> types = new LinkedHashMap<>();
		List<Integer> functions = new ArrayList<>();
		List<byte[]> bodies = new ArrayList<>();
		java.util.function.Consumer<Function> add = function -> {
			functions.add(types.computeIfAbsent(type(function.type()), t -> types.size() + 2));
			bodies.add(WasmBodyCases.entry(function.body()));
		};
		add.accept(Function.of("boxer " + BOXER, Map.of()));
		Map<String, Integer> exports = new LinkedHashMap<>();
		List<Integer> answering = new ArrayList<>();
		indices().forEach((of, indices) -> {
			of.functions().forEach(function -> add.accept(Function.of(function, indices)));
			int run = Objects.requireNonNull(indices.get("run"));
			if (of.answer() == null) {
				exports.put("run-" + run, run);
			}
			else {
				answering.add(run);
			}
			if (indices.containsKey("named")) {
				exports.put("named", Objects.requireNonNull(indices.get("named")));
			}
		});
		exports.put("all", bodies.size());
		add.accept(new Function("-> " + answering.stream().map(run -> "i32").collect(Collectors.joining(" ")),
				answering.stream().map(run -> "call " + run).collect(Collectors.joining("; "))));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(section -> {
			section
				.addRecGroup(group -> group.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I64))))
				.addFunc(new Type[] { Type.EQ }, new Type[] {});
			types.keySet().forEach(type -> section.add(w -> w.write((Object) WasmCodeModel.encodeFuncType(type))));
		})
			.writeFunction(section -> functions.forEach(section::addFunction))
			.writeTagSection(tags -> tags.addTag(1))
			.writeGlobal(globals -> globals
				.addGlobal(Type.EQ, Mutability.VAR,
						w -> w.write((Object) WasmBodyCases.code("i64.const 3; struct.new 0")))
				.addGlobal(Type.EQ, Mutability.CONST,
						w -> w.write((Object) WasmBodyCases.code("i32.const 12; ref.i31")))
				.addGlobal(Type.EQ, Mutability.VAR, w -> w.write((Object) WasmBodyCases.code("ref.null eqref"))))
			.writeExport(section -> exports
				.forEach((name, function) -> section.addExport(name, ExternalKind.FUNCTION, function)))
			.writeCode(section -> bodies.forEach(section::addFunction));
		return out.toByteArray();
	}

	private static String type(byte[] module, int function) {
		List<Section> sections = WasmSections.parseSections(module);
		FuncType type = WasmCodeModel.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload())
			.func(WasmSections.functionTypes(sections)[function]);
		List<String> names = new ArrayList<>(type.params().stream().map(WasmBodyCases::name).toList());
		names.add("->");
		type.results().stream().map(WasmBodyCases::name).forEach(names::add);
		return String.join(" ", names);
	}

	@Test
	void anIntegerIsHandedOnAsTheNumberWhereNothingElseComesThere(@TempDir Path dir) throws Exception {
		byte[] module = module();

		byte[] handed = WasmRawIntegers.rewrite(module, 0);

		Path before = Files.write(dir.resolve("before.wasm"), module);
		Path after = Files.write(dir.resolve("after.wasm"), handed);
		int made = WasmSections.functionCount(module);
		indices().forEach((of, indices) -> {
			Map<String, Integer> known = new LinkedHashMap<>(indices);
			of.handed().forEach(function -> known.putIfAbsent(name(function), made));
			for (String function : of.handed()) {
				Function expected = Function.of(function, known);
				int index = Objects.requireNonNull(known.get(name(function)));
				assertThat(type(handed, index)).as("%s: %s", of.name(), name(function)).isEqualTo(expected.type());
				assertThat(text(handed, index)).as("%s: %s", of.name(), name(function))
					.isEqualTo(spelled(expected.body()));
			}
		});
		// Without the boxer nothing is known to be a box.
		assertThat(WasmRawIntegers.rewrite(module, -1)).isSameAs(module);
		assumeTrue(WasmBodyCases.onPath("wasm-tools"), "wasm-tools not on PATH; skipping validation");
		for (Path file : List.of(before, after)) {
			run(true, "wasm-tools", "validate", file.toString());
		}
		assumeTrue(WasmBodyCases.onPath("wasmtime"), "wasmtime not on PATH; skipping execution");
		String answers = CASES.stream()
			.map(Case::answer)
			.filter(Objects::nonNull)
			.map(String::valueOf)
			.collect(Collectors.joining("\n"));
		for (Path file : List.of(before, after)) {
			assertThat(run(true, "wasmtime", "run", "--invoke", "all", file.toString()).lines()
				.filter(line -> !line.startsWith("warning"))
				.collect(Collectors.joining("\n"))).isEqualTo(answers);
			for (Map.Entry<Case, Map<String, Integer>> of : indices().entrySet()) {
				if (of.getKey().answer() == null) {
					run(false, "wasmtime", "run", "--invoke", "run-" + of.getValue().get("run"), file.toString());
				}
			}
		}
	}

}
