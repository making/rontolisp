package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the last pass over a body takes and what it has to leave, each on one function
 * {@code (i32) -> i32} with an i32 local, two of a reference and one of a reference never
 * null besides, in a module whose tags 0 and 1 carry an i32.
 */
class WasmUntargetedBlocksTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodies")
	void takesWhatThePassesBeforeItLeave(String what, String body, String left) {
		byte[] module = module(body);
		assertThat(code(module)).isEqualTo(body);
		WasmLadderArmsTest.validate(module);

		byte[] rewritten = WasmUntargetedBlocks.unwrap(module);

		WasmLadderArmsTest.validate(rewritten);
		assertThat(code(rewritten)).isEqualTo(left);
	}

	static Stream<Arguments> bodies() {
		String named = "local.get 0, if i32, i32.const 1, local.get 0, br_if 0, return, else, i32.const 3, end, end";
		// The payload of tag 1 lands on a throw of it, but a catch_all behind the clause
		// would have it, or the try_table around this one.
		String laterClause = "block i32, block, block i32, try_table i32 catch 1 0 catch_all 1, local.get 0, call 0, "
				+ "end, br 2, end, throw 1, end, i32.const 9, end, i32.const 7, i32.add, end";
		String frameBetween = "block i32, block i32, block i32, try_table i32 catch 1 0, try_table i32 catch 1 2, "
				+ "local.get 0, call 0, end, end, br 2, end, i32.const 1, i32.add, br 1, end, throw 1, end, "
				+ "i32.const 7, i32.add, end";
		return Stream.of(
				Arguments.of("a store and its load", "local.get 0, local.set 1, local.get 1, end",
						"local.get 0, local.tee 1, end"),
				Arguments.of("a value stored twice", "local.get 0, local.tee 1, local.tee 1, end",
						"local.get 0, local.tee 1, end"),
				Arguments.of("a negation in front of two arms",
						"local.get 0, i32.eqz, if i32, i32.const 1, else, i32.const 2, end, end",
						"local.get 0, if i32, i32.const 2, else, i32.const 1, end, end"),
				Arguments.of("an else behind an arm that leaves, in an arm that leaves for it",
						"block i32, local.get 0, if i32, local.get 0, if i32, i32.const 1, br 2, else, i32.const 2, br 2, "
								+ "end, else, i32.const 3, local.get 0, br_if 1, end, i32.const 4, i32.add, end, "
								+ "i32.const 5, i32.add, end",
						"block i32, local.get 0, if, local.get 0, if, i32.const 1, br 2, end, i32.const 2, br 1, end, "
								+ "i32.const 3, local.get 0, br_if 0, i32.const 4, i32.add, end, i32.const 5, i32.add, end"),
				Arguments.of("not the else of an if a branch names", named, named),
				Arguments.of("a branch to the function's end",
						"block i32, block i32, local.get 0, if i32, i32.const 1, br 1, else, i32.const 2, end, end, end, "
								+ "end",
						"local.get 0, if, i32.const 1, return, end, i32.const 2, end"),
				Arguments.of("a catch that throws on",
						"block i32, block i32, block i32, try_table i32 catch 0 0 catch 1 1, local.get 0, call 0, end, "
								+ "br 2, end, i32.const 1, i32.add, br 1, end, throw 1, end, i32.const 7, i32.add, end",
						"block i32, block i32, try_table i32 catch 0 0, local.get 0, call 0, end, br 1, end, i32.const 1, "
								+ "i32.add, br 0, end, i32.const 7, i32.add, end"),
				Arguments.of("under a null test's branch",
						"block, block eqref, block, ref.null, br_on_null 2, br_on_non_null 1, end, ref.null, end, drop, "
								+ "end, local.get 0, end",
						"block, block eqref, ref.null, br_on_null 1, br_on_non_null 0, ref.null, end, drop, end, "
								+ "local.get 0, end"),
				Arguments.of("the ifs of a constant",
						"i32.const 5, if i32, local.get 0, else, i32.const 2, end, i32.const 0, if, i32.const 3, local.set 1, "
								+ "end, i32.const 1, i32.eqz, if, unreachable, end, end",
						"local.get 0, end"),
				Arguments.of("the else of a constant, which a branch leaves",
						"i32.const 0, if i32, i32.const 1, else, i32.const 2, local.get 0, br_if 0, i32.const 3, i32.add, "
								+ "end, end",
						"block i32, i32.const 2, local.get 0, br_if 0, i32.const 3, i32.add, end, end"),
				Arguments.of("the branches on a constant",
						"block i32, local.get 0, i32.const 0, br_if 0, i32.const 1, i32.eqz, br_if 0, i32.const 5, br_if 0, "
								+ "i32.const 7, i32.add, end, end",
						"local.get 0, return, end"),
				Arguments.of("not one a later clause would take", laterClause, laterClause),
				Arguments.of("not one a frame on the way would take", frameBetween, frameBetween));
	}

	static byte[] module(String code) {
		return module(List.of("i32 -> i32: " + code));
	}

	/**
	 * A module of functions, each written {@code parameters -> results: instructions},
	 * its locals behind the parameters the ones of the one above.
	 */
	static byte[] module(List<String> functions) {
		List<String> signatures = new ArrayList<>(List.of("i32 -> i32", "i32 -> "));
		functions.stream()
			.map(f -> f.split(":")[0])
			.filter(f -> !signatures.contains(f))
			.distinct()
			.forEach(signatures::add);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> signatures.stream()
				.map(f -> f.split("->"))
				.forEach(f -> types.addFunc(types(f[0]), types(f[1]))))
			.writeFunction(defined -> functions.forEach(f -> defined.addFunction(signatures.indexOf(f.split(":")[0]))))
			.writeTagSection(tags -> tags.addTag(1).addTag(1))
			.writeGlobal(
					globals -> globals.addGlobal(Type.I32, Mutability.VAR, w0 -> w0.write(Instruction.I32_CONST, 0)))
			.writeCode(bodies -> functions.forEach(f -> bodies.addFunction(body(f.split(": ")[1]))));
		List<WasmSections.Section> sections = WasmSections.parseSections(out.toByteArray());
		WasmSections.put(sections, new WasmSections.Section(4, WasmTabledArms.tableOf(1)));
		return WasmSections.assemble(sections);
	}

	private static Type[] types(String names) {
		return Arrays.stream(names.split(" "))
			.filter(name -> !name.isEmpty())
			.map(name -> name.equals("i32") ? Type.I32 : Type.EQ)
			.toArray(Type[]::new);
	}

	private static byte[] body(String code) {
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(3);
		w.write(1);
		w.write(Type.I32);
		w.write(2);
		w.write(Type.EQ);
		w.write(1);
		w.write(0x64);
		w.writeHeapType(Type.EQ);
		for (String instruction : code.split(", ")) {
			assemble(w, instruction.split(" "));
		}
		return body.toByteArray();
	}

	private static void assemble(WasmWriter w, String[] words) {
		int opcode = switch (words[0]) {
			case "block" -> Instruction.BLOCK;
			case "loop" -> Instruction.LOOP;
			case "if" -> Instruction.IF;
			case "try_table" -> Instruction.TRY_TABLE;
			case "else" -> Instruction.ELSE;
			case "end" -> Instruction.END;
			case "br" -> Instruction.BR;
			case "br_if" -> Instruction.BR_IF;
			case "br_table" -> Instruction.BR_TABLE;
			case "return" -> Instruction.RETURN;
			case "throw" -> Instruction.THROW;
			case "unreachable" -> Instruction.UNREACHABLE;
			case "call" -> Instruction.CALL;
			case "return_call" -> Instruction.RETURN_CALL;
			case "call_indirect" -> Instruction.CALL_INDIRECT;
			case "return_call_indirect" -> Instruction.RETURN_CALL_INDIRECT;
			case "return_call_ref" -> Instruction.RETURN_CALL_REF;
			case "global.get" -> Instruction.GET_GLOBAL;
			case "local.get" -> Instruction.GET_LOCAL;
			case "local.set" -> Instruction.SET_LOCAL;
			case "local.tee" -> Instruction.TEE_LOCAL;
			case "i32.const" -> Instruction.I32_CONST;
			case "i32.add" -> Instruction.I32_ADD;
			case "i32.eqz" -> Instruction.I32_EQZ;
			case "i32.lt_s" -> Instruction.I32_LT_S;
			case "i32.and" -> Instruction.I32_AND;
			case "drop" -> Instruction.DROP;
			case "ref.null" -> Instruction.REF_NULL;
			case "ref.is_null" -> Instruction.REF_IS_NULL;
			case "br_on_null" -> Instruction.BR_ON_NULL;
			case "br_on_non_null" -> Instruction.BR_ON_NON_NULL;
			case "ref.i31" -> Instruction.GC_PREFIX;
			default -> throw new IllegalArgumentException(words[0]);
		};
		w.write(opcode);
		if (opcode == Instruction.REF_NULL && words.length == 1) {
			w.writeHeapType(Type.EQ);
		}
		else if (opcode == Instruction.GC_PREFIX) {
			w.write(0x1C);
		}
		else if (opcode == Instruction.BR_TABLE) {
			w.writeUnsignedLeb128(words.length - 2);
			for (String label : List.of(words).subList(1, words.length)) {
				w.writeUnsignedLeb128(Integer.parseInt(label));
			}
		}
		else if (opcode == Instruction.BLOCK || opcode == Instruction.LOOP || opcode == Instruction.IF
				|| opcode == Instruction.TRY_TABLE) {
			boolean result = words.length > 1 && !words[1].startsWith("catch");
			w.write(!result ? 0x40 : (words[1].equals("eqref") ? Type.EQ : Type.I32).code());
			if (opcode == Instruction.TRY_TABLE) {
				catches(w, List.of(words).subList(result ? 2 : 1, words.length));
			}
		}
		else if (words.length > 1) {
			w.writeUnsignedLeb128(Integer.parseInt(words[1]));
			if (opcode == Instruction.CALL_INDIRECT || opcode == Instruction.RETURN_CALL_INDIRECT) {
				w.write(0);
			}
		}
	}

	private static void catches(WasmWriter w, List<String> words) {
		w.write((int) words.stream().filter(word -> word.startsWith("catch")).count());
		for (String word : words) {
			w.write(switch (word) {
				case "catch" -> Instruction.CATCH;
				case "catch_all" -> Instruction.CATCH_ALL;
				default -> Integer.parseInt(word);
			});
		}
	}

	/** The first function's instructions as {@link #assemble} reads them. */
	static String code(byte[] module) {
		return functions(module).get(0).split(": ")[1];
	}

	/** The functions as {@link #module(List)} reads them. */
	static List<String> functions(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		List<byte[]> entries = WasmSections
			.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload());
		int[] of = WasmSections.functionTypes(sections);
		return IntStream.range(0, entries.size())
			.mapToObj(d -> names(types.func(of[d]).params()) + " -> " + names(types.func(of[d]).results()) + ": "
					+ WasmCodeModel.decode(entries.get(d), types)
						.code()
						.stream()
						.map(WasmUntargetedBlocksTest::name)
						.collect(Collectors.joining(", ")))
			.toList();
	}

	private static String names(List<WasmCodeModel.ValType> types) {
		return types.stream().map(type -> type.isRef() ? "eqref" : "i32").collect(Collectors.joining(" "));
	}

	private static String name(Instr in) {
		return switch (in.op) {
			case Instruction.BLOCK -> "block" + type(in);
			case Instruction.LOOP -> "loop" + type(in);
			case Instruction.IF -> "if" + type(in);
			case Instruction.TRY_TABLE -> {
				StringBuilder name = new StringBuilder("try_table" + type(in));
				for (Catch c : Objects.requireNonNull(in.catches)) {
					name.append(c.kind() == Instruction.CATCH ? " catch " + c.tag() + " " : " catch_all ")
						.append(c.label());
				}
				yield name.toString();
			}
			case Instruction.ELSE -> "else";
			case Instruction.END -> "end";
			case Instruction.BR -> "br " + in.a;
			case Instruction.BR_IF -> "br_if " + in.a;
			case Instruction.BR_TABLE -> "br_table " + Arrays.stream(Objects.requireNonNull(in.labels))
				.mapToObj(String::valueOf)
				.collect(Collectors.joining(" "));
			case Instruction.RETURN -> "return";
			case Instruction.THROW -> "throw " + in.a;
			case Instruction.UNREACHABLE -> "unreachable";
			case Instruction.CALL -> "call " + in.a;
			case Instruction.RETURN_CALL -> "return_call " + in.a;
			case Instruction.CALL_INDIRECT -> "call_indirect " + in.a;
			case Instruction.RETURN_CALL_INDIRECT -> "return_call_indirect " + in.a;
			case Instruction.RETURN_CALL_REF -> "return_call_ref " + in.a;
			case Instruction.GET_GLOBAL -> "global.get " + in.a;
			case Instruction.GET_LOCAL -> "local.get " + in.a;
			case Instruction.SET_LOCAL -> "local.set " + in.a;
			case Instruction.TEE_LOCAL -> "local.tee " + in.a;
			case Instruction.I32_CONST -> "i32.const " + in.a;
			case Instruction.I32_ADD -> "i32.add";
			case Instruction.I32_EQZ -> "i32.eqz";
			case Instruction.I32_LT_S -> "i32.lt_s";
			case Instruction.I32_GE_S -> "i32.ge_s";
			case Instruction.I32_AND -> "i32.and";
			case Instruction.DROP -> "drop";
			case Instruction.REF_NULL -> in.a < 0 ? "ref.null" : "ref.null " + in.a;
			case Instruction.REF_IS_NULL -> "ref.is_null";
			case Instruction.BR_ON_NULL -> "br_on_null " + in.a;
			case Instruction.BR_ON_NON_NULL -> "br_on_non_null " + in.a;
			case Instruction.GC_PREFIX -> in.sub == 0x1C ? "ref.i31" : "0xFB " + in.sub;
			default -> String.format("0x%02X", in.op);
		};
	}

	private static String type(Instr in) {
		BlockType type = Objects.requireNonNull(in.blockType);
		return (type.params().isEmpty() ? "" : " (" + names(type.params()) + ")")
				+ (type.results().isEmpty() ? "" : " " + names(type.results()));
	}

}
