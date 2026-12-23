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
 * The dead stores to one global, on hand-assembled modules: a store goes where every path
 * from it -- across calls and returns, and from a throw to the catch that takes it --
 * stores again before a read, and a save and restore around a cleanup go where nothing
 * reads what the restore puts back.
 */
class WasmDeadGlobalStoresTest {

	// Global 0 is the one whose stores are judged; global 1 is another.
	private static byte[] module(List<byte[]> bodies, int exported) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			// Type 0: () -> (); type 1: () -> i32.
			// Type 2: () -> (exnref), a landing's.
			.writeTypeSection(types -> types.addFunc(new Type[] {}, new Type[] {})
				.addFunc(new Type[] {}, new Type[] { Type.I32 })
				.addFunc(new Type[] {}, new Type[] { Type.EXNREF }))
			.writeFunction(functions -> {
				for (int i = 0; i < bodies.size(); i++) {
					functions.addFunction(0);
				}
			})
			.writeTagSection(tags -> tags.addTag(0))
			.writeGlobal(globals -> {
				for (int g = 0; g < 2; g++) {
					globals.add(w -> {
						w.write(Type.I32);
						w.write(Mutability.VAR.code());
						w.write(Instruction.I32_CONST);
						w.writeSignedLeb128(0);
						w.write(Instruction.END);
					});
				}
			})
			.writeExport(exports -> exports.addExport("main", ExternalKind.FUNCTION, exported))
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
			});
		return out.toByteArray();
	}

	// Global 0 is the channel (eqref), global 1 another eqref; type 1 is a struct
	// {mut eqref, mut i32}.
	private static byte[] heapModule(List<byte[]> bodies, int exported) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] {}, new Type[] {})
				.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(true, w -> w.writeRefType(true, Type.EQ.code()));
					fields.addField(true, w -> w.write(Type.I32));
				})))
			.writeFunction(functions -> {
				for (int i = 0; i < bodies.size(); i++) {
					functions.addFunction(0);
				}
			})
			.writeGlobal(globals -> {
				for (int g = 0; g < 2; g++) {
					globals.add(w -> {
						w.writeRefType(true, Type.EQ.code());
						w.write(Mutability.VAR.code());
						w.write(Instruction.REF_NULL);
						w.writeHeapType(Type.EQ.code());
						w.write(Instruction.END);
					});
				}
			})
			.writeExport(exports -> exports.addExport("main", ExternalKind.FUNCTION, exported))
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
			});
		return out.toByteArray();
	}

	private static void refNullEq(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
	}

	private static void structNew(WasmWriter w, int type) {
		refNullEq(w);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(type);
	}

	private static void structSet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	private static void castStruct(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(type);
	}

	private static void structGet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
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

	private static void store(WasmWriter w, int global, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
		op(w, Instruction.SET_GLOBAL, global);
	}

	private static List<String> code(byte[] module, int definedIndex) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(definedIndex);
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decodeStructure(entry).code()) {
			if (in.op == Instruction.GC_PREFIX) {
				out.add(String.format("%02x:%02x %d %d", in.op, in.sub, in.a, in.b));
			}
			else {
				out.add(in.op == Instruction.END || in.op == Instruction.DROP ? String.format("%02x", in.op)
						: String.format("%02x %d", in.op, in.a));
			}
		}
		return out;
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("dead-global-stores", ".wasm");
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
	void aStoreNoReadCanSeeGoesAcrossCallsAndReturnsAndTheOneARestoreOrACatchReadsStays() {
		// 0 (main): stores 1, calls 1 and reads what it left, calls 2, 3 and 4, stores 2.
		// 1: stores 5 -- read by main after the call -- after a store of 6 nothing reads.
		// 2: saves the global, calls 5, restores it: nothing reads what it restores.
		// 3: a try_table whose catch reads the global, around a call of 6, which stores
		// 7 and throws: that store is read by the catch.
		// 4: stores 8 and 9 into global 1, which is not the one judged.
		// 5: stores 3 (the cleanup).
		// 6: stores 7 and throws.
		byte[] main = body(0, w -> {
			store(w, 0, 1);
			op(w, Instruction.CALL, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
			op(w, Instruction.CALL, 2);
			op(w, Instruction.CALL, 3);
			op(w, Instruction.CALL, 4);
			store(w, 0, 2);
		});
		byte[] producer = body(0, w -> {
			store(w, 0, 6);
			store(w, 0, 5);
		});
		byte[] protecting = body(1, w -> {
			op(w, Instruction.GET_GLOBAL, 0);
			op(w, Instruction.SET_LOCAL, 0);
			op(w, Instruction.CALL, 5);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_GLOBAL, 0);
		});
		byte[] catching = body(0, w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.TRY_TABLE);
			w.write(0x40);
			w.writeUnsignedLeb128(1);
			w.write(0x02); // catch_all
			w.writeUnsignedLeb128(0);
			op(w, Instruction.CALL, 6);
			w.write(Instruction.END);
			w.write(Instruction.END);
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
		});
		byte[] other = body(0, w -> {
			store(w, 1, 8);
			store(w, 1, 9);
		});
		byte[] cleanup = body(0, w -> store(w, 0, 3));
		byte[] thrower = body(0, w -> {
			store(w, 0, 7);
			op(w, Instruction.THROW, 0);
		});
		byte[] module = module(List.of(main, producer, protecting, catching, other, cleanup, thrower), 0);

		byte[] dropped = WasmDeadGlobalStores.drop(module, 0);

		validate(dropped);
		// main's first store: 1 stores before main reads; its last: no entry reads the
		// global before writing it, so nothing reads what main leaves.
		assertThat(code(dropped, 0)).containsExactly("10 1", "23 0", "1a", "10 2", "10 3", "10 4", "0b");
		assertThat(code(dropped, 1)).containsExactly("41 5", "24 0", "0b");
		assertThat(code(dropped, 2)).containsExactly("10 5", "0b");
		assertThat(code(dropped, 4)).isEqualTo(code(module, 4));
		assertThat(code(dropped, 5)).containsExactly("0b");
		assertThat(code(dropped, 6)).isEqualTo(code(module, 6));
		assertThat(WasmDeadGlobalStores.drop(dropped, 0)).isEqualTo(dropped);
		// Read where a restore puts it back, the saved value is read where it is saved;
		// the cleanup's store, which the restore overwrites, still goes.
		byte[] reading = body(0, w -> {
			op(w, Instruction.CALL, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
		});
		byte[] saving = body(1, w -> {
			op(w, Instruction.GET_GLOBAL, 0);
			op(w, Instruction.SET_LOCAL, 0);
			op(w, Instruction.CALL, 2);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_GLOBAL, 0);
		});
		byte[] restored = module(List.of(reading, saving, cleanup), 0);
		byte[] kept = WasmDeadGlobalStores.drop(restored, 0);
		validate(kept);
		assertThat(code(kept, 1)).isEqualTo(code(restored, 1));
		assertThat(code(kept, 2)).containsExactly("0b");
		// An entry that reads the global before writing it reads what an entry leaves.
		byte[] leaving = body(0, w -> {
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
			store(w, 0, 4);
		});
		byte[] left = module(List.of(leaving), 0);
		assertThat(WasmDeadGlobalStores.drop(left, 0)).isEqualTo(left);
		// A function no entry reaches reads nothing, and is left as it is: the shake
		// drops it. One reading what the producer left kept the producer's store.
		byte[] unreached = module(List.of(body(0, w -> op(w, Instruction.CALL, 1)), producer, reading), 0);
		byte[] unread = WasmDeadGlobalStores.drop(unreached, 0);
		validate(unread);
		assertThat(code(unread, 1)).containsExactly("0b");
		assertThat(code(unread, 2)).isEqualTo(code(unreached, 2));
	}

	@Test
	void whatAnExceptionLeavesIsNotReadByTheNormalExitItSharesACleanupWith() {
		// block { block (exnref) { try_table (catch_ref 0) { store 1; call 1; store 2 }
		// ref.null exn } save; block { try_table (catch_all 0) { call 2 } } restore;
		// br_on_null 0; throw_ref } read: the first store is seen by an exception's way
		// alone, on which nothing reads what the restore puts back.
		Consumer<WasmWriter> region = w -> {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.BLOCK);
			w.writeSignedLeb128(2);
			w.write(Instruction.TRY_TABLE, 0x40);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.CATCH_REF);
			w.writeUnsignedLeb128(0);
			w.writeUnsignedLeb128(0);
			store(w, 0, 1);
			op(w, Instruction.CALL, 1);
			store(w, 0, 2);
			w.write(Instruction.END);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EXNREF.code());
			w.write(Instruction.END);
			op(w, Instruction.GET_GLOBAL, 0);
			op(w, Instruction.SET_LOCAL, 0);
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.TRY_TABLE, 0x40);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.CATCH_ALL);
			w.writeUnsignedLeb128(0);
			op(w, Instruction.CALL, 2);
			w.write(Instruction.END);
			w.write(Instruction.END);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_GLOBAL, 0);
			op(w, Instruction.BR_ON_NULL, 0);
			w.write(Instruction.THROW_REF);
			w.write(Instruction.END);
		};
		byte[] mayThrow = body(0, w -> {
			op(w, Instruction.GET_GLOBAL, 1);
			w.write(Instruction.IF, 0x40);
			op(w, Instruction.THROW, 0);
			w.write(Instruction.END);
		});
		byte[] cleanup = body(0, w -> store(w, 0, 3));
		byte[] normal = module(List.of(body(1, region.andThen(w -> {
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
		})), mayThrow, cleanup), 0);
		byte[] dropped = WasmDeadGlobalStores.drop(normal, 0);
		validate(dropped);
		List<String> whole = code(normal, 0);
		assertThat(whole).startsWith("02 0", "02 0", "1f 0", "41 1", "24 0", "10 1", "41 2", "24 0", "0b");
		List<String> left = new ArrayList<>(whole);
		left.subList(3, 5).clear();
		assertThat(code(dropped, 0)).isEqualTo(left);
		// A catch around the region that reads the global reads what the first left.
		byte[] caught = module(List.of(body(1, w -> {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.TRY_TABLE, 0x40);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.CATCH_ALL);
			w.writeUnsignedLeb128(0);
			region.accept(w);
			w.write(Instruction.END);
			w.write(Instruction.END);
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
		}), mayThrow, cleanup), 0);
		byte[] kept = WasmDeadGlobalStores.drop(caught, 0);
		validate(kept);
		assertThat(code(kept, 0)).isEqualTo(code(caught, 0));
	}

	@Test
	void aHeapSaveSlotIsDeferredLikeALocalOneAndGoesWhereItsRestoreIsDead() {
		// A struct field every save fills from the channel and every read empties back
		// into it is a save slot in the heap: dead where no restore is live.
		byte[] dead = body(0, w -> {
			refNullEq(w);
			op(w, Instruction.SET_GLOBAL, 0);
			structNew(w, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			structSet(w, 1, 0);
		});
		byte[] dropped = WasmDeadGlobalStores.drop(heapModule(List.of(dead), 0), 0);
		validate(dropped);
		assertThat(code(dropped, 0)).containsExactly("d0 -19", "41 0", "fb:00 1 0", "1a", "0b");
		// A restore nothing reads afterwards is dead too: its struct.get stays, its store
		// becomes a drop, and the clear and the save go with it.
		byte[] deadRestore = body(0, w -> {
			refNullEq(w);
			op(w, Instruction.SET_GLOBAL, 0);
			structNew(w, 1);
			op(w, Instruction.SET_GLOBAL, 1);
			op(w, Instruction.GET_GLOBAL, 1);
			castStruct(w, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			structSet(w, 1, 0);
			op(w, Instruction.GET_GLOBAL, 1);
			castStruct(w, 1);
			structGet(w, 1, 0);
			op(w, Instruction.SET_GLOBAL, 0);
		});
		byte[] restored = WasmDeadGlobalStores.drop(heapModule(List.of(deadRestore), 0), 0);
		validate(restored);
		assertThat(code(restored, 0)).containsExactly("d0 -19", "41 0", "fb:00 1 0", "24 1", "23 1", "fb:16 1 0", "1a",
				"23 1", "fb:16 1 0", "fb:02 1 0", "1a", "0b");
		// Read after the restore, both the save and what it saved stay.
		byte[] reading = body(0, w -> {
			refNullEq(w);
			op(w, Instruction.SET_GLOBAL, 0);
			structNew(w, 1);
			op(w, Instruction.SET_GLOBAL, 1);
			op(w, Instruction.GET_GLOBAL, 1);
			castStruct(w, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			structSet(w, 1, 0);
			op(w, Instruction.GET_GLOBAL, 1);
			castStruct(w, 1);
			structGet(w, 1, 0);
			op(w, Instruction.SET_GLOBAL, 0);
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
		});
		byte[] live = heapModule(List.of(reading), 0);
		byte[] kept = WasmDeadGlobalStores.drop(live, 0);
		validate(kept);
		assertThat(code(kept, 0)).isEqualTo(code(live, 0));
		// A restore in another function keeps the save alive: the slot is shared across
		// the module.
		byte[] saver = body(0, w -> {
			refNullEq(w);
			op(w, Instruction.SET_GLOBAL, 0);
			structNew(w, 1);
			op(w, Instruction.SET_GLOBAL, 1);
			op(w, Instruction.GET_GLOBAL, 1);
			castStruct(w, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			structSet(w, 1, 0);
			op(w, Instruction.CALL, 1);
		});
		byte[] restorer = body(0, w -> {
			op(w, Instruction.GET_GLOBAL, 1);
			castStruct(w, 1);
			structGet(w, 1, 0);
			op(w, Instruction.SET_GLOBAL, 0);
			op(w, Instruction.GET_GLOBAL, 0);
			w.write(Instruction.DROP);
		});
		byte[] shared = heapModule(List.of(saver, restorer), 0);
		byte[] sharedKept = WasmDeadGlobalStores.drop(shared, 0);
		validate(sharedKept);
		assertThat(sharedKept).isEqualTo(shared);
		// A read that does not feed the channel back fouls the field: the save is a read
		// of the channel, leaving the module as it is.
		byte[] fouled = body(0, w -> {
			refNullEq(w);
			op(w, Instruction.SET_GLOBAL, 0);
			structNew(w, 1);
			op(w, Instruction.GET_GLOBAL, 0);
			structSet(w, 1, 0);
			structNew(w, 1);
			structGet(w, 1, 0);
			w.write(Instruction.DROP);
		});
		byte[] fouledModule = heapModule(List.of(fouled), 0);
		assertThat(WasmDeadGlobalStores.drop(fouledModule, 0)).isEqualTo(fouledModule);
	}

}
