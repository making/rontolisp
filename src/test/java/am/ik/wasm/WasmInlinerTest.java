package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Instr;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The single-call-site move, on hand-assembled modules: what it relocates, what it
 * declines, and the two ways it hands the arguments over without paying for a local.
 * <p>
 * The move never deletes anything -- it leaves the callee unreferenced for
 * {@link WasmTreeShaker} -- so every size claim here is made on the SHAKEN module, which
 * is what an artifact actually ships.
 */
class WasmInlinerTest {

	// Type 0: (i32 i32) -> i32; type 1: (i32) -> i32; type 2: () -> i32; type 3, tag 0's:
	// (i32) -> ().
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32 }, new Type[] {});

	private static byte[] module(int[] funcTypes, List<byte[]> bodies, Map<String, Integer> exports) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(TYPES).writeFunction(functions -> {
			for (int t : funcTypes) {
				functions.addFunction(t);
			}
		})
			.writeTagSection(tags -> tags.addTag(3))
			.writeExport(ex -> exports.forEach((name, index) -> ex.addExport(name, ExternalKind.FUNCTION, index)))
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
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
			w.write(1);
			w.write(i32Locals);
			w.write(Type.I32);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	private static void constant(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	// `local.get 0; local.get 1; i32.add`: every parameter read once, in order, at the
	// start -- the shape the arguments can be left on the stack for.
	private static final byte[] ADD = body(0, w -> {
		op(w, Instruction.GET_LOCAL, 0);
		op(w, Instruction.GET_LOCAL, 1);
		w.write(Instruction.I32_ADD);
	});

	// `local.get 0; local.get 0; i32.mul`: one parameter, read twice, so the stack
	// hand-over does not apply and the argument has to be substituted or stored.
	private static final byte[] SQUARE = body(0, w -> {
		op(w, Instruction.GET_LOCAL, 0);
		op(w, Instruction.GET_LOCAL, 0);
		w.write(Instruction.I32_MUL);
	});

	private static Body decode(byte[] module, int definedIndex) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(definedIndex);
		return WasmCodeModel.decode(entry, types);
	}

	private static List<Integer> opcodes(byte[] module, int definedIndex) {
		List<Integer> out = new ArrayList<>();
		for (Instr in : decode(module, definedIndex).code()) {
			out.add(in.op);
		}
		return out;
	}

	/**
	 * {@link WasmInliner#inline(byte[])} plus the oracle the structural assertions cannot
	 * be: a moved body that reaches its parameters across a wrapper block, or leaves
	 * through a branch that now names the wrong label, still DECODES -- only a validator
	 * says it is a module.
	 */
	private static byte[] inlineAndValidate(byte[] module) {
		byte[] inlined = WasmInliner.inline(module);
		validate(inlined);
		validate(WasmTreeShaker.shake(inlined));
		return inlined;
	}

	private static void validate(byte[] module) {
		if (!onPath("wasm-tools")) {
			return;
		}
		try {
			Path file = Files.createTempFile("inliner", ".wasm");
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

	private static boolean onPath(String tool) {
		try {
			return new ProcessBuilder("which", tool).start().waitFor() == 0;
		}
		catch (IOException | InterruptedException ex) {
			return false;
		}
	}

	private static int definedFunctions(byte[] module) {
		return WasmSections
			.parseCodeEntries(
					Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 10)).payload())
			.size();
	}

	@Test
	void movesTheBodyToItsOneCallSiteAndLeavesTheArgumentsOnTheStack() {
		// 0: add; 1: the export, calling it once with two constants.
		byte[] caller = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 0, 2 }, List.of(ADD, caller), Map.of("g", 1));

		byte[] inlined = inlineAndValidate(module);

		// The two pushes are still there and the call is gone; `i32.add` took its place,
		// and the callee's parameters cost no local at all.
		assertThat(opcodes(inlined, 1)).containsExactly(Instruction.I32_CONST, Instruction.I32_CONST,
				Instruction.I32_ADD, Instruction.END);
		assertThat(decode(inlined, 1).locals()).isEmpty();
		// The callee's own entry is untouched -- unreferenced, for the shake to collect.
		assertThat(opcodes(inlined, 0)).isEqualTo(opcodes(module, 0));
		assertThat(definedFunctions(WasmTreeShaker.shake(inlined))).isEqualTo(1);
		assertThat(WasmTreeShaker.shake(inlined).length).isLessThan(WasmTreeShaker.shake(module).length);
	}

	@Test
	void aConstantArgumentIsWrittenAgainAtEveryReadRatherThanStoredInALocal() {
		byte[] caller = body(0, w -> {
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2 }, List.of(SQUARE, caller), Map.of("g", 1));

		byte[] inlined = inlineAndValidate(module);

		// `i32.const 7` twice, no local.set, no local at all: the push was deleted and
		// each of the callee's two parameter reads became the constant again.
		assertThat(opcodes(inlined, 1)).containsExactly(Instruction.I32_CONST, Instruction.I32_CONST,
				Instruction.I32_MUL, Instruction.END);
		assertThat(decode(inlined, 1).locals()).isEmpty();
	}

	@Test
	void aLocalArgumentIsReadAgainAtEveryReadRatherThanCopiedIntoANewLocal() {
		// The caller's own parameter is handed to a callee that reads it twice. The
		// callee never writes the parameter, so each read may name the caller's local.
		byte[] caller = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 1 }, List.of(SQUARE, caller), Map.of("g", 1));

		byte[] inlined = inlineAndValidate(module);

		assertThat(opcodes(inlined, 1)).containsExactly(Instruction.GET_LOCAL, Instruction.GET_LOCAL,
				Instruction.I32_MUL, Instruction.END);
		assertThat(decode(inlined, 1).code().get(0).a).isZero();
		assertThat(decode(inlined, 1).code().get(1).a).isZero();
		assertThat(decode(inlined, 1).locals()).isEmpty();
	}

	@Test
	void anArgumentThatIsNeitherConstantNorLocalIsHandedOverThroughAFreshLocal() {
		// The argument is computed, so it cannot be written again; the callee reads its
		// parameter twice, so it cannot stay on the stack either.
		byte[] caller = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2 }, List.of(SQUARE, caller), Map.of("g", 1));

		byte[] inlined = inlineAndValidate(module);

		assertThat(opcodes(inlined, 1)).containsExactly(Instruction.I32_CONST, Instruction.I32_CONST,
				Instruction.I32_ADD, Instruction.SET_LOCAL, Instruction.GET_LOCAL, Instruction.GET_LOCAL,
				Instruction.I32_MUL, Instruction.END);
		assertThat(decode(inlined, 1).locals()).hasSize(1);

		// A constant behind the computed argument is written again by the last move
		// alone: the one in front of the shake would hand over both through locals, which
		// saves nothing here.
		byte[] squareAndAdd = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] both = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			w.write(Instruction.I32_ADD);
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		byte[] pair = module(new int[] { 0, 2 }, List.of(squareAndAdd, both), Map.of("g", 1));
		assertThat(WasmInliner.inline(pair)).isSameAs(pair);
		byte[] last = WasmInliner.inlineLast(pair, new int[0], f -> false, f -> false, f -> false);
		validate(last);
		assertThat(opcodes(last, 1)).containsExactly(Instruction.I32_CONST, Instruction.I32_CONST, Instruction.I32_ADD,
				Instruction.SET_LOCAL, Instruction.GET_LOCAL, Instruction.GET_LOCAL, Instruction.I32_MUL,
				Instruction.I32_CONST, Instruction.I32_ADD, Instruction.END);
		assertThat(decode(last, 1).locals()).hasSize(1);
	}

	@Test
	void aReturnBecomesABranchOutOfAWrappingBlock() {
		// `if (local.get 0) { i32.const 1; return } i32.const 0`
		byte[] early = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(0x40); // (void)
			constant(w, 1);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			constant(w, 0);
		});
		byte[] caller = body(0, w -> {
			constant(w, 1);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2 }, List.of(early, caller), Map.of("g", 1));

		byte[] inlined = inlineAndValidate(module);

		// A block of the callee's result type wraps the moved body, and the `return`
		// -- which would otherwise leave the CALLER -- is a branch to it.
		List<Instr> code = decode(inlined, 1).code();
		assertThat(code.get(1).op).isEqualTo(Instruction.BLOCK);
		assertThat(code.stream().map(in -> in.op)).doesNotContain(Instruction.RETURN).contains(Instruction.BR);
		assertThat(code.stream().filter(in -> in.op == Instruction.BR).findFirst().orElseThrow().a).isEqualTo(1L);
	}

	@ParameterizedTest
	@ValueSource(ints = { Instruction.BR_ON_CAST_FAIL, Instruction.BR_ON_NON_NULL })
	void aReferenceBranchToTheCalleesOwnLabelLeavesAWrappingBlock(int opcode) {
		// `local.get 0; ref.i31; br_on_cast_fail 0 eqref (ref i31); drop; ref.null eq`,
		// or `br_on_non_null 0; ref.null eq` behind the i31: the branch names the
		// callee's function body -- moved, it names the block that wraps the body, not
		// the caller's.
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.EQ })
				.addFunc(new Type[] {}, new Type[] { Type.I32 }))
			.writeFunction(functions -> functions.addFunction(0).addFunction(1))
			.writeExport(ex -> ex.addExport("g", ExternalKind.FUNCTION, 1))
			.writeCode(code -> code.addFunction(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
				if (opcode == Instruction.BR_ON_NON_NULL) {
					op(w, opcode, 0);
				}
				else {
					w.write(Instruction.GC_PREFIX, opcode);
					w.write(0x01);
					w.writeUnsignedLeb128(0);
					w.writeHeapType(Type.EQ);
					w.writeHeapType(Type.I31);
					w.write(Instruction.DROP);
				}
				w.write(Instruction.REF_NULL);
				w.writeHeapType(Type.EQ);
			})).addFunction(body(0, w -> {
				constant(w, 7);
				op(w, Instruction.CALL, 0);
				w.write(Instruction.REF_IS_NULL);
			})));
		byte[] module = out.toByteArray();

		byte[] inlined = inlineAndValidate(module);

		List<Instr> code = decode(inlined, 1).code();
		assertThat(code.stream().map(in -> in.op)).doesNotContain(Instruction.CALL);
		assertThat(code.get(1).op).isEqualTo(Instruction.BLOCK);
		Instr branch = code.stream().filter(Instr::isBranch).findFirst().orElseThrow();
		assertThat(branch.a).isZero();
		assertThat(code.indexOf(branch)).isGreaterThan(1);
	}

	@Test
	void aCalleeWithTwoCallSitesAnExportOrARecursiveBodyIsLeftAlone() {
		byte[] twice = body(0, w -> {
			constant(w, 1);
			constant(w, 2);
			op(w, Instruction.CALL, 0);
			constant(w, 3);
			constant(w, 4);
			op(w, Instruction.CALL, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] twiceModule = module(new int[] { 0, 2 }, List.of(ADD, twice), Map.of("g", 1));
		assertThat(WasmInliner.inline(twiceModule)).as("two call sites").isSameAs(twiceModule);

		byte[] once = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			op(w, Instruction.CALL, 0);
		});
		// The same module with the callee ALSO exported: an export is a root, so moving
		// its body would leave the export naming a body nothing reaches.
		byte[] exported = module(new int[] { 0, 2 }, List.of(ADD, once), Map.of("g", 1, "add", 0));
		assertThat(WasmInliner.inline(exported)).isSameAs(exported);

		// A body that calls itself: the moved copy would call an entry the shake kills.
		byte[] selfCalling = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, 0);
		});
		byte[] recursive = module(new int[] { 1, 2 }, List.of(selfCalling, once), Map.of("g", 1));
		assertThat(WasmInliner.inline(recursive)).isSameAs(recursive);

		// The second call site in a body nothing reaches, which the shake drops: the
		// body moves to the first where no other move comes. At the size levels one does,
		// behind the merges, and the function is left for them.
		byte[] deadToo = module(new int[] { 0, 2, 2 }, List.of(ADD, once, once), Map.of("g", 1));
		assertThat(definedFunctions(WasmTreeShaker.shake(inlineAndValidate(deadToo)))).isEqualTo(1);
		assertThat(WasmInliner.inlineForSize(deadToo, new int[0], new int[0])).isSameAs(deadToo);
	}

	@Test
	void aBodyTheDuplicateFoldWouldReclaimAnywayIsNotWorthMoving() {
		// Two byte-identical adders. The shake's WasmBodyFolder drops one of them for
		// free and redirects its callers, so moving the once-called one buys nothing --
		// and would leave the caller carrying those bytes for good. Measured on zlib:
		// taking these gave back 530 claimed bytes and cost 804 real ones.
		byte[] onceThenTwice = body(0, w -> {
			constant(w, 1);
			constant(w, 2);
			op(w, Instruction.CALL, 0); // the only call of func 0
			constant(w, 3);
			constant(w, 4);
			op(w, Instruction.CALL, 1); // func 1 is byte-identical to func 0
			w.write(Instruction.I32_ADD);
			constant(w, 5);
			constant(w, 6);
			op(w, Instruction.CALL, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] module = module(new int[] { 0, 0, 2 }, List.of(ADD, ADD, onceThenTwice), Map.of("g", 2));

		assertThat(WasmInliner.inline(module)).isSameAs(module);
		// And the fold does reclaim it: two adders in, one out.
		assertThat(definedFunctions(WasmTreeShaker.shake(module))).isEqualTo(2);
	}

	@Test
	void aBodyTheMergeOfConstantsSharesInFewerBytesIsNotWorthMoving() {
		// ((n * n + K) * n) xor 13, one function a K, each called once: merged, a call
		// is its constant and the shared body's index. Two of them are fewer bytes
		// moved.
		byte[] two = sumOfCalls(2, 0);
		assertThat(WasmInliner.inlineForSize(two, new int[0], new int[0])).isEqualTo(inlineAndValidate(two));
		byte[] six = sumOfCalls(6, 0);
		assertLeftForTheMerge(six, 2);
		// One pinned keeps its body, and the others are a group without it.
		assertThat(WasmInliner.inlineForSize(six, new int[] { 0 }, new int[0])).isSameAs(six);
		// Each called by a function of its own, which is one body with the others' once
		// its callee is, a round later.
		assertLeftForTheMerge(sumOfCalls(6, 1), 3);
		// Each calling a function of its own, the same body six times: one callee.
		byte[] callingTwins = sumOfCalls(6, 2);
		byte[] left = assertLeftForTheMerge(callingTwins, 3);
		boolean[] reachable = new boolean[definedFunctions(callingTwins)];
		java.util.Arrays.fill(reachable, true);
		assertThat(left).isEqualTo(WasmBodyFolder.redirectCalls(callingTwins, reachable, f -> false))
			.isNotEqualTo(callingTwins);
	}

	// What the size levels' inliner leaves of a module every function of which the merge
	// of constants shares, `functions` bodies in the end and fewer bytes than moved.
	private byte[] assertLeftForTheMerge(byte[] module, int functions) {
		byte[] left = WasmInliner.inlineForSize(module, new int[0], new int[0]);
		validate(left);
		assertThat(definedFunctions(left)).isEqualTo(definedFunctions(module));
		byte[] merged = WasmTreeShaker.shake(WasmConstantParams.merge(left, f -> false).module());
		validate(merged);
		assertThat(definedFunctions(merged)).isEqualTo(functions);
		assertThat(merged.length).isLessThan(
				WasmTreeShaker.shake(WasmConstantParams.merge(inlineAndValidate(module), f -> false).module()).length);
		return left;
	}

	// An export adding up what `count` functions the same but for a constant answer, each
	// called once: by the export; by a function of its own the export calls (between 1);
	// or by the export, calling a function of its own itself, those one body (between 2).
	private static byte[] sumOfCalls(int count, int between) {
		List<byte[]> bodies = new ArrayList<>();
		int layers = between == 0 ? 1 : 2;
		int[] types = new int[count * layers + 1];
		java.util.Arrays.fill(types, 1);
		for (int f = 0; f < count; f++) {
			int k = f + 1;
			int callee = count + f;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				if (between == 2) {
					op(w, Instruction.CALL, callee);
				}
				op(w, Instruction.GET_LOCAL, 0);
				w.write(Instruction.I32_MUL);
				constant(w, k);
				w.write(Instruction.I32_ADD);
				op(w, Instruction.GET_LOCAL, 0);
				w.write(Instruction.I32_MUL);
				constant(w, 13);
				w.write(Instruction.I32_XOR);
			}));
		}
		for (int f = 0; f < count * (layers - 1); f++) {
			int callee = f;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				if (between == 1) {
					op(w, Instruction.CALL, callee);
				}
				op(w, Instruction.GET_LOCAL, 0);
				w.write(Instruction.I32_ADD);
				constant(w, 77);
				w.write(Instruction.I32_XOR);
				op(w, Instruction.GET_LOCAL, 0);
				w.write(Instruction.I32_MUL);
			}));
		}
		types[count * layers] = 2;
		bodies.add(body(0, w -> {
			constant(w, 0);
			for (int f = 0; f < count; f++) {
				constant(w, 100 + f);
				op(w, Instruction.CALL, between == 1 ? count + f : f);
				w.write(Instruction.I32_ADD);
			}
		}));
		return module(types, bodies, Map.of("g", count * layers));
	}

	@Test
	void aBodyBiggerThanTheBudgetStaysWhereItIsUntilTheLastMove() {
		// 64 bytes is the measured budget: what the move reclaims is the per-function
		// overhead, never a function of the body's size, and relocating more than that
		// costs the artifact more compressed bytes than it saves raw ones.
		byte[] big = steps(40);
		assertThat(big.length).isBetween(65, 256);
		byte[] caller = body(0, w -> {
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2 }, List.of(big, caller), Map.of("g", 1));
		assertThat(WasmInliner.inline(module)).isSameAs(module);
		// The budget is for a body's own bytes: one of 50 that took another of 50 still
		// moves. Not at the size levels, whose last move takes it.
		byte[] small = steps(15);
		byte[] smallCaller = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, 0);
			for (int i = 0; i < 15; i++) {
				constant(w, 1);
				w.write(Instruction.I32_ADD);
			}
		});
		byte[] outer = body(0, w -> {
			constant(w, 7);
			op(w, Instruction.CALL, 1);
		});
		byte[] chain = module(new int[] { 1, 1, 2 }, List.of(small, smallCaller, outer), Map.of("g", 2));
		assertThat(definedFunctions(WasmTreeShaker.shake(inlineAndValidate(chain)))).isEqualTo(1);
		assertThat(definedFunctions(WasmTreeShaker.shake(WasmInliner.inlineForSize(chain, new int[0], new int[0]))))
			.isEqualTo(2);

		// The last move takes it for good, up to 2,048 bytes with its caller.
		assertMovesLast(true, big, caller, new int[0], f -> false);
		assertMovesLast(true, steps(600), caller, new int[0], f -> false);
		assertMovesLast(false, steps(700), caller, new int[0], f -> false);
		// A dispatcher takes none, and no function that is to stay whole but of a test.
		assertMovesLast(false, big, caller, new int[] { 1 }, f -> false);
		assertMovesLast(false, big, caller, new int[0], f -> f == 1);
		assertMovesLast(true, big, caller, new int[0], f -> f == 1, f -> f == 0, f -> false);
		assertMovesLast(false, big, caller, new int[] { 1 }, f -> f == 1, f -> f == 0, f -> false);

		// A body shared by sites that would each hold it goes to the one left, whatever
		// its size, in either move.
		IntPredicate shared = f -> f == 0;
		assertThat(WasmInliner.inline(module, new int[0], shared)).isNotSameAs(module);
		assertMovesLast(true, steps(700), caller, new int[0], f -> false, f -> false, shared);
		assertMovesLast(false, steps(700), caller, new int[0], f -> f == 1, f -> false, shared);
	}

	/** {@code local 0 + 1 + 1 ...}, {@code count} times. */
	private static byte[] steps(int count) {
		return body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			for (int i = 0; i < count; i++) {
				constant(w, 1);
				w.write(Instruction.I32_ADD);
			}
		});
	}

	/**
	 * Whether the first body, called from the second alone, moves there for good: the
	 * operands' merge drops the function it leaves.
	 */
	private static void assertMovesLast(boolean moves, byte[] callee, byte[] caller, int[] dispatchers,
			IntPredicate whole) {
		assertMovesLast(moves, callee, caller, dispatchers, whole, f -> false, f -> false);
	}

	private static void assertMovesLast(boolean moves, byte[] callee, byte[] caller, int[] dispatchers,
			IntPredicate whole, IntPredicate tests, IntPredicate shared) {
		byte[] module = module(new int[] { 1, 2 }, List.of(callee, caller), Map.of("g", 1));
		validate(module);
		byte[] moved = WasmInliner.inlineLast(module, dispatchers, whole, tests, shared);
		assertThat(moved != module).isEqualTo(moves);
		validate(moved);
		byte[] merged = WasmOperandParams.merge(moved, -1).module();
		validate(merged);
		assertThat(definedFunctions(merged)).isEqualTo(moves ? 1 : 2);
	}

	/** {@code block { try_table (catch_all 0) { GUARDED } }}. */
	private static void guarded(WasmWriter w, Consumer<WasmWriter> guarded) {
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.TRY_TABLE, 0x40);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.CATCH_ALL);
		w.writeUnsignedLeb128(0);
		guarded.accept(w);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	@Test
	void aBodyHoldingATryTableMovesWithItsHandler() {
		// A catch's label counts from outside its try_table: 1 is the callee's own body,
		// tag 0's i32 its answer, which the wrapping block takes over, and 0 the block.
		byte[] body = body(0, w -> {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.TRY_TABLE, 0x40);
			w.writeUnsignedLeb128(2);
			w.write(Instruction.CATCH, 0, 1);
			w.write(Instruction.CATCH_ALL, 0);
			op(w, Instruction.CALL, 2);
			w.write(Instruction.DROP);
			w.write(Instruction.END);
			w.write(Instruction.END);
			op(w, Instruction.GET_LOCAL, 0);
		});
		byte[] caller = body(0, w -> {
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		byte[] called = body(0, w -> constant(w, 3));

		byte[] inlined = inlineAndValidate(
				module(new int[] { 1, 2, 2 }, List.of(body, caller, called), Map.of("g", 1, "h", 2)));

		assertThat(opcodes(inlined, 1)).containsExactly(Instruction.BLOCK, Instruction.BLOCK, Instruction.TRY_TABLE,
				Instruction.CALL, Instruction.DROP, Instruction.END, Instruction.END, Instruction.I32_CONST,
				Instruction.END, Instruction.END);
		assertThat(Objects.requireNonNull(decode(inlined, 1).code().get(2).catches).stream().map(c -> c.label()))
			.containsExactly(1, 0);
	}

	@Test
	void aBodyItsPlaceWouldChangeStaysOutOfLine() {
		Consumer<WasmWriter> tail = w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.RETURN_CALL, 2);
		};
		Consumer<WasmWriter> call = w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, 2);
			w.write(Instruction.RETURN);
		};
		// A tail call leaves its frame's handler, which the plain call it would become
		// runs under.
		byte[] plainSite = body(0, w -> {
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		assertMoves(false, body(0, w -> {
			guarded(w, tail);
			constant(w, 0);
		}), plainSite);
		assertMoves(true, body(0, w -> {
			guarded(w, call);
			constant(w, 0);
		}), plainSite);
		// And the callee of one runs outside the caller's, which its moved body would
		// run under.
		Consumer<WasmWriter> tailSite = w -> {
			constant(w, 7);
			op(w, Instruction.RETURN_CALL, 0);
		};
		assertMoves(false, SQUARE, body(0, w -> {
			guarded(w, tailSite);
			constant(w, 0);
		}));
		assertMoves(true, SQUARE, body(0, tailSite));
		// A local read before it is written holds its type's default at every entry, and
		// what the last pass left there in a loop.
		byte[] readsItsDefault = body(1, w -> {
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.TEE_LOCAL, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] writesItFirst = body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.TEE_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] inALoop = body(0, w -> {
			w.write(Instruction.LOOP, 0x40);
			constant(w, 7);
			op(w, Instruction.CALL, 0);
			op(w, Instruction.BR_IF, 0);
			w.write(Instruction.END);
			constant(w, 0);
		});
		assertMoves(false, readsItsDefault, inALoop);
		assertMoves(true, readsItsDefault, plainSite);
		assertMoves(true, writesItFirst, inALoop);
	}

	/** Whether the first body, called from the second alone, moves there. */
	private static void assertMoves(boolean moves, byte[] callee, byte[] caller) {
		byte[] increment = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] module = module(new int[] { 1, 2, 1 }, List.of(callee, caller, increment), Map.of("g", 1, "h", 2));
		validate(module);
		assertThat(inlineAndValidate(module) != module).isEqualTo(moves);
	}

	@Test
	void aChainIsFilledInFromTheBottomUp() {
		// 0: add; 1: calls 0 once; 2: the export, calling 1 once. Everything collapses
		// into the export.
		byte[] middle = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 1);
			op(w, Instruction.CALL, 0);
		});
		byte[] outer = body(0, w -> {
			constant(w, 9);
			op(w, Instruction.CALL, 1);
		});
		byte[] module = module(new int[] { 0, 1, 2 }, List.of(ADD, middle, outer), Map.of("g", 2));

		byte[] shaken = WasmTreeShaker.shake(inlineAndValidate(module));

		assertThat(definedFunctions(shaken)).isEqualTo(1);
		assertThat(opcodes(shaken, 0)).containsExactly(Instruction.I32_CONST, Instruction.I32_CONST,
				Instruction.I32_ADD, Instruction.END);
	}

	@Test
	void aModuleWithNothingToMoveComesBackAsItWas() {
		byte[] caller = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			w.write(Instruction.I32_ADD);
		});
		byte[] module = module(new int[] { 2 }, List.of(caller), Map.of("g", 0));

		assertThat(WasmInliner.inline(module)).isSameAs(module);
	}

	@Test
	void aPinnedCalleeKeepsItsBody() {
		// The owner of an OwnedDataSegment claim: the claim names it by index, so a
		// moved body would take the segment with it when the shake kills the entry.
		byte[] caller = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 0, 2 }, List.of(ADD, caller), Map.of("g", 1));

		assertThat(WasmInliner.inline(module, new int[] { 0 })).isSameAs(module);
		assertThat(WasmInliner.inline(module, new int[] { 1 })).isNotSameAs(module);
	}

	@Test
	void aTailCallSiteTakesTheMovedBodyFollowedByAReturn() {
		// The one call site is `return_call 0`: the callee's answer is the caller's, so
		// the moved body ends in a `return` -- whatever the caller had after the site (a
		// dispatcher case falls through into the NEXT case's body there).
		byte[] caller = body(0, w -> {
			constant(w, 2);
			constant(w, 3);
			op(w, Instruction.RETURN_CALL, 0);
		});
		byte[] module = module(new int[] { 0, 2 }, List.of(ADD, caller), Map.of("g", 1));

		byte[] inlined = inlineAndValidate(module);

		assertThat(opcodes(inlined, 1)).containsExactly(Instruction.I32_CONST, Instruction.I32_CONST,
				Instruction.I32_ADD, Instruction.RETURN, Instruction.END);
		assertThat(definedFunctions(WasmTreeShaker.shake(inlined))).isEqualTo(1);
	}

	@Test
	void aTailCallInsideAMovedBodyBecomesACallAndABranchOutOfTheWrappingBlock() {
		// `if (local.get 0) { i32.const 1; return_call 2 } i32.const 0`: moved into its
		// caller, the tail call is a plain call followed by the branch a `return` gets
		// -- the callee's frame is gone either way, so the stack is exactly as deep as
		// the tail call left it. Function 2 is exported so it stays a call target.
		assertBecomesACall(w -> op(w, Instruction.RETURN_CALL, 2), Instruction.CALL, 2);
		// And one through a reference, of type 1.
		assertBecomesACall(w -> {
			op(w, Instruction.REF_FUNC, 2);
			op(w, Instruction.RETURN_CALL_REF, 1);
		}, Instruction.CALL_REF, 1);
	}

	private static void assertBecomesACall(Consumer<WasmWriter> tailCall, int opcode, long immediate) {
		byte[] early = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(0x40); // (void)
			constant(w, 1);
			tailCall.accept(w);
			w.write(Instruction.END);
			constant(w, 0);
		});
		byte[] caller = body(0, w -> {
			constant(w, 5);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2, 1 }, List.of(early, caller, SQUARE), Map.of("g", 1, "sq", 2));

		byte[] inlined = inlineAndValidate(module);

		// The argument push stays on the stack under a block declaring the callee's
		// type (the stack hand-over), so the block is the second instruction.
		List<Instr> code = decode(inlined, 1).code();
		assertThat(code.get(1).op).isEqualTo(Instruction.BLOCK);
		assertThat(code.stream().map(in -> in.op)).doesNotContain(Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF,
				Instruction.RETURN);
		int call = -1;
		for (int i = 0; i < code.size(); i++) {
			if (code.get(i).op == opcode) {
				call = i;
			}
		}
		assertThat(call).isPositive();
		assertThat(code.get(call).a).isEqualTo(immediate);
		assertThat(code.get(call + 1).op).isEqualTo(Instruction.BR);
		assertThat(code.get(call + 1).a).isEqualTo(1L);
		assertThat(definedFunctions(WasmTreeShaker.shake(inlined))).isEqualTo(2);
	}

	@Test
	void aTailCallInsideABodyMovedToATailCallSiteStaysATailCall() {
		// The same early tail call, moved to a `return_call` site: the caller's frame is
		// what the callee's frame replaced, so the moved tail call must replace it in
		// turn -- as a plain call it would leave one caller frame per link of a chain
		// (a dispatcher arm calling back through the dispatcher). A `return` stays a
		// `return` there too, so the body needs no wrapping block.
		byte[] early = body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(0x40); // (void)
			constant(w, 1);
			op(w, Instruction.RETURN_CALL, 2);
			w.write(Instruction.END);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(0x40); // (void)
			constant(w, 2);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			constant(w, 0);
		});
		byte[] caller = body(0, w -> {
			constant(w, 5);
			op(w, Instruction.RETURN_CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2, 1 }, List.of(early, caller, SQUARE), Map.of("g", 1, "sq", 2));

		byte[] inlined = inlineAndValidate(module);

		List<Integer> ops = opcodes(inlined, 1);
		assertThat(ops).doesNotContain(Instruction.BLOCK, Instruction.CALL, Instruction.BR);
		assertThat(ops).contains(Instruction.RETURN_CALL, Instruction.RETURN);
		assertThat(definedFunctions(WasmTreeShaker.shake(inlined))).isEqualTo(2);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void aTrailingTailCallMovedToATailCallSiteNeedsAReturnOnlyBehindABranchOut(boolean branch) {
		// A forwarder moved to a `return_call` site is the tail call itself: nothing
		// falls off its end, so the `return` a tail site's body is followed by would be
		// dead. A branch to the callee's own label leaves the wrapping block instead, and
		// the caller's code behind the site is not for it.
		byte[] forwarder = body(0, w -> {
			if (branch) {
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.BR_IF, 0);
				w.write(Instruction.DROP);
			}
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.RETURN_CALL, 2);
		});
		byte[] caller = body(0, w -> {
			constant(w, 1);
			w.write(Instruction.IF);
			w.write(0x40); // (void)
			constant(w, 4);
			op(w, Instruction.RETURN_CALL, 0);
			w.write(Instruction.END);
			constant(w, 7);
		});
		byte[] module = module(new int[] { 1, 2, 1 }, List.of(forwarder, caller, SQUARE), Map.of("g", 1, "sq", 2));

		byte[] inlined = inlineAndValidate(module);

		List<Integer> moved = branch ? List.of(Instruction.BLOCK, Instruction.I32_CONST, Instruction.I32_CONST,
				Instruction.BR_IF, Instruction.DROP, Instruction.I32_CONST, Instruction.RETURN_CALL, Instruction.END,
				Instruction.RETURN) : List.of(Instruction.I32_CONST, Instruction.RETURN_CALL);
		List<Integer> expected = new ArrayList<>(List.of(Instruction.I32_CONST, Instruction.IF));
		expected.addAll(moved);
		expected.addAll(List.of(Instruction.END, Instruction.I32_CONST, Instruction.END));
		assertThat(opcodes(inlined, 1)).isEqualTo(expected);
		assertThat(decode(inlined, 1).code()
			.stream()
			.filter(in -> in.op == Instruction.RETURN_CALL)
			.findFirst()
			.orElseThrow().a).isEqualTo(2L);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void aTrailingExitInAMovedBodyNeedsABlockOnlyOverAnotherValue(boolean over) {
		// A forwarder, as the emitter spells one: `local.get 0; return_call 2; end`. The
		// tail call is the body's last instruction, so as a plain call it falls off the
		// end exactly as the tail call left -- no wrapping block, no branch, and the
		// move is what it was when the forwarder said `call`. A value under its operands
		// leaves with the callee's frame, and takes the branch out here.
		byte[] forwarder = body(0, w -> {
			if (over) {
				constant(w, 9);
			}
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.RETURN_CALL, 2);
		});
		byte[] caller = body(0, w -> {
			constant(w, 4);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 1, 2, 1 }, List.of(forwarder, caller, SQUARE), Map.of("g", 1, "sq", 2));

		byte[] inlined = inlineAndValidate(module);

		if (over) {
			assertThat(opcodes(inlined, 1)).containsExactly(Instruction.BLOCK, Instruction.I32_CONST,
					Instruction.I32_CONST, Instruction.CALL, Instruction.BR, Instruction.END, Instruction.END);
		}
		else {
			assertThat(opcodes(inlined, 1)).containsExactly(Instruction.I32_CONST, Instruction.CALL, Instruction.END);
		}
		assertThat(
				decode(inlined, 1).code().stream().filter(in -> in.op == Instruction.CALL).findFirst().orElseThrow().a)
			.isEqualTo(2L);
		assertThat(definedFunctions(WasmTreeShaker.shake(inlined))).isEqualTo(2);
		// A `return` in its place leaves the same way.
		byte[] returning = body(0, w -> {
			if (over) {
				constant(w, 9);
			}
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.RETURN);
		});
		byte[] returned = inlineAndValidate(module(new int[] { 1, 2 }, List.of(returning, caller), Map.of("g", 1)));
		assertThat(opcodes(returned, 1))
			.isEqualTo(over ? List.of(Instruction.BLOCK, Instruction.I32_CONST, Instruction.I32_CONST, Instruction.BR,
					Instruction.END, Instruction.END) : List.of(Instruction.I32_CONST, Instruction.END));
	}

}
