package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Consumer;

import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The literals built where they are read, on hand-assembled modules: the places that run
 * once, or on the way to a trap, and the ones that look like them.
 */
class WasmColdLiteralsTest {

	/** {@code (offset, length)} to a literal, here an i32. */
	private static final int BUILD = 0;

	/** Runs the top level; {@code _lit_init}, the start function, is in front of it. */
	private static final int TOP = 2;

	private static final int FAIL = 3;

	/** The first of a test's own functions, which the host calls again and again. */
	private static final int CALLED = 4;

	private static final int LITERALS = 14;

	/** A global that starts out null, behind the literals'. */
	private static final int FILLED = LITERALS;

	@SafeVarargs
	private static byte[] module(Consumer<WasmWriter> top, Consumer<WasmWriter>... bodies) {
		List<Consumer<WasmWriter>> functions = new ArrayList<>();
		functions.add(w -> w.write(Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL, 1, Instruction.I32_ADD));
		functions.add(w -> {
			for (int g = 0; g < LITERALS; g++) {
				literal(w, g);
				w.write(Instruction.SET_GLOBAL, g);
			}
		});
		functions.add(top);
		functions.add(w -> w.write(Instruction.UNREACHABLE));
		functions.addAll(List.of(bodies));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[0], new Type[0]))
			.writeFunction(section -> {
				for (int f = 0; f < functions.size(); f++) {
					section.addFunction(f == BUILD ? 0 : 1);
				}
			})
			.writeGlobal(globals -> {
				for (int g = 0; g < LITERALS; g++) {
					globals.addGlobal(Type.I32, Mutability.VAR, w -> w.write(Instruction.I32_CONST).write(0));
				}
				globals.addGlobal(Type.FUNCREF, Mutability.VAR,
						w -> w.write(Instruction.REF_NULL, Type.FUNCREF.code()));
			})
			.writeExport(exports -> exports.addExport("_start", ExternalKind.FUNCTION, TOP)
				.addExport("called", ExternalKind.FUNCTION, CALLED))
			.writeStartSection(1)
			.writeCode(code -> functions.forEach(function -> {
				ByteArrayOutputStream body = new ByteArrayOutputStream();
				WasmWriter w = new WasmWriter(body);
				w.write(0);
				function.accept(w);
				w.write(Instruction.END);
				code.addFunction(body.toByteArray());
			}));
		return out.toByteArray();
	}

	/** Literal {@code g} is of the {@code g + 1} bytes from {@code 500 * g}. */
	private static void literal(WasmWriter w, int g) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(500 * g);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(g + 1);
		w.write(Instruction.CALL, BUILD);
	}

	private static void read(WasmWriter w, int g) {
		w.write(Instruction.GET_GLOBAL, g, Instruction.DROP);
	}

	private static void frame(WasmWriter w, int op, Runnable body) {
		if (op == Instruction.IF) {
			w.write(Instruction.I32_CONST, 1);
		}
		w.write(op, 0x40);
		body.run();
		w.write(Instruction.END);
	}

	/** A block a catch leaves, and the body where it says so, which else returns. */
	private static void caught(WasmWriter w, Runnable body) {
		frame(w, Instruction.BLOCK, () -> {
			w.write(Instruction.TRY_TABLE, 0x40, 1, 0x02, 0);
			body.run();
			w.write(Instruction.RETURN, Instruction.END, Instruction.UNREACHABLE);
		});
	}

	private static void branchIf(WasmWriter w, int label) {
		w.write(Instruction.I32_CONST, 1, Instruction.BR_IF, label);
	}

	/** The literals the module builds where it reads them, each as the start does. */
	private static TreeSet<Integer> builtInPlace(byte[] module) {
		byte[] built = WasmColdLiterals.build(module, g -> true, BUILD, f -> f == TOP);
		TreeSet<Integer> places = new TreeSet<>();
		List<byte[]> entries = WasmSections.parseCodeEntries(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(built), 10)).payload());
		for (int f = TOP; f < entries.size(); f++) {
			List<WasmCodeModel.Instr> code = WasmCodeModel.decodeStructure(entries.get(f)).code();
			for (int i = 2; i < code.size(); i++) {
				if (code.get(i).op == Instruction.CALL && code.get(i).a == BUILD) {
					assertThat(code.get(i - 1).a).isEqualTo(code.get(i - 2).a / 500 + 1);
					places.add((int) code.get(i - 2).a / 500);
				}
			}
		}
		assertThat(built == module).isEqualTo(places.isEmpty());
		// What the passes behind it take: the global and the store of each.
		assertThat(shaken(module).length - shaken(built).length).isGreaterThanOrEqualTo(4 * places.size());
		return places;
	}

	private static byte[] shaken(byte[] module) {
		return WasmTreeShaker.shake(WasmPeephole.rewrite(WasmWriteOnlyGlobals.rewrite(module), f -> f == BUILD));
	}

	@Test
	void aLiteralIsBuiltWhereNoPathComesBackFrom() {
		assertThat(builtInPlace(module(w -> {
		}, w -> {
			read(w, 0);
			frame(w, Instruction.IF, () -> {
				read(w, 1);
				w.write(Instruction.UNREACHABLE);
			});
			frame(w, Instruction.IF, () -> read(w, 2));
			// A function that does not return ends the arm that calls it.
			frame(w, Instruction.IF, () -> {
				read(w, 3);
				w.write(Instruction.CALL, FAIL);
			});
			// An arm may be left by a branch or a return.
			frame(w, Instruction.BLOCK, () -> frame(w, Instruction.IF, () -> {
				read(w, 4);
				w.write(Instruction.BR, 1);
			}));
			frame(w, Instruction.IF, () -> {
				read(w, 5);
				w.write(Instruction.RETURN);
			});
			// Behind the last branch out of its arm, not in front of it.
			frame(w, Instruction.BLOCK, () -> {
				read(w, 6);
				branchIf(w, 0);
				read(w, 7);
				w.write(Instruction.UNREACHABLE);
			});
			// A loop comes back by the branches that name it.
			frame(w, Instruction.LOOP, () -> {
				frame(w, Instruction.IF, () -> {
					read(w, 8);
					w.write(Instruction.BR, 1);
				});
				frame(w, Instruction.IF, () -> {
					read(w, 9);
					w.write(Instruction.UNREACHABLE);
				});
				// The arm that fills a global has nothing to do again.
				w.write(Instruction.GET_GLOBAL, FILLED, Instruction.REF_IS_NULL, Instruction.IF, 0x40);
				read(w, 10);
				w.write(Instruction.REF_NULL, Type.FUNCREF.code(), Instruction.SET_GLOBAL, FILLED, Instruction.ELSE);
				read(w, 11);
				w.write(Instruction.END);
				branchIf(w, 0);
			});
			// What only a catch comes to runs no more often than something is thrown.
			frame(w, Instruction.BLOCK, () -> {
				caught(w, () -> {
				});
				read(w, 12);
			});
			frame(w, Instruction.BLOCK, () -> {
				caught(w, () -> branchIf(w, 1));
				read(w, 13);
			});
			// No path comes to a frame behind the end of its arm, whose branches name it.
			w.write(Instruction.RETURN);
			frame(w, Instruction.BLOCK, () -> frame(w, Instruction.IF, () -> w.write(Instruction.BR, 1)));
		}))).containsExactly(1, 3, 7, 9, 10, 12);
	}

	@Test
	void aFunctionsLiteralsAreWhereItsCallsAre() {
		int last = CALLED + 1;
		int both = CALLED + 2;
		int once = CALLED + 3;
		int looped = CALLED + 4;
		assertThat(builtInPlace(module(w -> {
			read(w, 0);
			w.write(Instruction.CALL, once);
			frame(w, Instruction.LOOP, () -> {
				w.write(Instruction.CALL, looped);
				branchIf(w, 0);
			});
		}, w -> {
			frame(w, Instruction.IF, () -> {
				w.write(Instruction.CALL, last, Instruction.CALL, both, Instruction.UNREACHABLE);
			});
			w.write(Instruction.CALL, both);
		}, w -> {
			read(w, 1);
			frame(w, Instruction.LOOP, () -> {
				read(w, 2);
				branchIf(w, 0);
			});
		}, w -> read(w, 3), w -> read(w, 4), w -> read(w, 5)))).containsExactly(0, 1, 4);
		// A literal two places read is the global's, and so is one of a function that
		// calls itself.
		assertThat(builtInPlace(module(w -> {
			read(w, 0);
			read(w, 0);
			w.write(Instruction.CALL, last);
		}, w -> {
		}, w -> {
			read(w, 1);
			frame(w, Instruction.IF, () -> w.write(Instruction.CALL, last));
		}))).isEmpty();
	}

	@Test
	void aProgramsStartMakesTheLiteralsThatAreReadAgain() {
		long none = madeAtTheStart("F", "x");
		assertThat(madeAtTheStart("F", "(cons x \"text\")")).isEqualTo(none + 1);
		assertThat(madeAtTheStart("F", "(if (consp x) (throw 'tag \"text\") x)")).isEqualTo(none);
		assertThat(madeAtTheStart("F", "(cons x '(\"text\" symbol))")).isEqualTo(none);
		// What initializes a Java program's classes runs once, whatever calls it.
		for (String name : List.of("%initialization", "C.<clinit>", "C.<clinit>%run")) {
			assertThat(madeAtTheStart(name, "(cons x \"text\")")).isEqualTo(none);
		}
	}

	/** How many literals the start function makes where a loop calls the function. */
	private static long madeAtTheStart(String name, String body) {
		String program = "(defvar *v* nil) (defun |%s| (x) %s)".formatted(name, body)
				+ "(dolist (f (list #'|%s| #'|%<s|)) (setq *v* (funcall f 1))) (print (consp *v*))".formatted(name);
		List<WasmSections.Section> sections = WasmSections
			.parseSections(WasmLispCompiler.builder().build().compile(LispReader.readAllFromString(program)));
		WasmSections.Section start = WasmSections.find(sections, 8);
		if (start == null) {
			return 0;
		}
		List<byte[]> entries = WasmSections
			.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload());
		int imported = WasmSections.functionTypes(sections).length - entries.size();
		int function = WasmSections.readU(start.payload(), new int[] { 0 }) - imported;
		return WasmCodeModel.decodeStructure(entries.get(function))
			.code()
			.stream()
			.filter(in -> in.op == Instruction.SET_GLOBAL)
			.count();
	}

}
