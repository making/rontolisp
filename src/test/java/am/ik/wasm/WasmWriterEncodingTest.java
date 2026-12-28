package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The emitter must write the SHORTEST LEGAL encoding of every field, not merely a legal
 * one. Both non-minimal forms this pins were once emitted everywhere and cost 2.4%-5.7%
 * of every module the project produces, at no semantic difference whatever -- which is
 * exactly why nothing caught them: the modules validated and ran.
 * <ol>
 * <li>a nullable reference to an abstract heap type has a one-byte shorthand (the heap
 * type's own code IS the value type), and
 * <li>every index, count and length is a {@code u32}, so a SIGNED LEB pads any value in
 * [64, 127] (and every 64th block above it) with a redundant continuation byte.
 * </ol>
 */
class WasmWriterEncodingTest {

	private static byte[] enc(Consumer<WasmWriter> consumer) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		consumer.accept(new WasmWriter(out));
		return out.toByteArray();
	}

	@Test
	void aNullableAbstractReferenceIsOneByte() {
		// 0x6D IS `eqref`; writing `63 6D` for it says the same thing one byte longer.
		assertThat(enc(w -> w.writeRefType(true, Type.EQ))).containsExactly(0x6D);
		assertThat(enc(w -> w.writeRefType(true, Type.I31))).containsExactly(0x6C);
		assertThat(enc(w -> w.writeRefType(true, Type.ANY))).containsExactly(0x6E);
		assertThat(enc(w -> w.writeRefType(true, Type.FUNCREF))).containsExactly(0x70);
		assertThat(enc(w -> w.writeRefType(true, Type.EXNREF))).containsExactly(0x69);
	}

	@Test
	void aNonNullableOrConcreteReferenceKeepsItsConstructorByte() {
		// The shorthand exists for nullable + abstract only: `(ref eq)` is a different
		// type, and a concrete index is an s33 that would be unreadable without the
		// constructor byte.
		assertThat(enc(w -> w.writeRefType(false, Type.EQ))).containsExactly(0x64, 0x6D);
		assertThat(enc(w -> w.writeRefType(true, 3))).containsExactly(0x63, 0x03);
		assertThat(enc(w -> w.writeRefType(false, 3))).containsExactly(0x64, 0x03);
	}

	@Test
	void aTypeIndexIsAnIndexWhateverItsValue() {
		// The s33 of an index from 64 on takes the byte that keeps the sign clear, 105 to
		// 116 -- the codes of the abstract heap types -- among them.
		for (int index : new int[] { 63, 64, 95, 96, 104, 105, 109, 116, 117, 127, 128, 200, 8192 }) {
			byte[] s33 = enc(w -> w.writeSignedLeb128(index));
			assertThat(enc(w -> w.writeHeapType(index))).as("heap type %d", index).containsExactly(s33);
			assertThat(enc(w -> w.writeRefType(true, index))).as("(ref null %d)", index)
				.startsWith(0x63)
				.endsWith(s33)
				.hasSize(1 + s33.length);
			assertThat(enc(w -> w.writeRefType(false, index))).as("(ref %d)", index)
				.startsWith(0x64)
				.endsWith(s33)
				.hasSize(1 + s33.length);
		}
		assertThat(enc(w -> w.writeHeapType(96))).containsExactly(0xE0, 0x00);
		assertThat(enc(w -> w.writeHeapType(109))).containsExactly(0xED, 0x00);
		assertThat(enc(w -> w.writeHeapType(Type.EQ))).containsExactly(0x6D);
		assertThat(enc(w -> w.writeHeapType(128))).containsExactly(0x80, 0x01);
	}

	@Test
	void anIndexOrLengthIsAMinimalU32() {
		// 96 is the first index where the two encodings differ: `60` has bit 6 set, so
		// the signed form needs a second byte to keep the sign clear.
		assertThat(enc(w -> w.writeUnsignedLeb128(96))).containsExactly(0x60);
		assertThat(enc(w -> w.writeSignedLeb128(96))).containsExactly(0xE0, 0x00);
		assertThat(enc(w -> w.writeUnsignedLeb128(63))).containsExactly(0x3F);
		assertThat(enc(w -> w.writeUnsignedLeb128(127))).containsExactly(0x7F);
		assertThat(enc(w -> w.writeUnsignedLeb128(128))).containsExactly(0x80, 0x01);
		assertThat(enc(w -> w.writeUnsignedLeb128(8192))).containsExactly(0x80, 0x40);
		assertThat(enc(w -> w.writeSignedLeb128(8192))).containsExactly(0x80, 0xC0, 0x00);
	}

	@Test
	void aLateConstantIsAByteLongerUntilItIsShortened() {
		// 5 fits a byte and 70,000 three; the byte more says that the value is to come.
		assertThat(enc(w -> WasmLateConstants.write(w, 5))).containsExactly(0x41, 0x85, 0x00);
		assertThat(enc(w -> WasmLateConstants.write(w, 70_000))).containsExactly(0x41, 0xF0, 0xA2, 0x84, 0x00);
		// Two bytes more, where a LEB has them, are a number known already.
		assertThat(enc(w -> WasmLateConstants.writeNumber(w, 5))).containsExactly(0x41, 0x85, 0x80, 0x00);
		assertThat(enc(w -> WasmLateConstants.writeNumber(w, 1 << 27))).containsExactly(0x41, 0x80, 0x80, 0x80, 0xC0,
				0x00);
		// 70,000 becomes 3 and 5 becomes 200, and what shifts the number, adds to it or
		// sets bits beside it is computed with it. A constant that is not one stays, as
		// does the arithmetic that is not on one, and a body without one is the bytes it
		// was. A number known already is the one it was, a byte longer than it needs
		// until all are shortened.
		byte[] none = enc(w -> w.write(0, Instruction.I32_CONST, 5, Instruction.I32_CONST, 1, Instruction.I32_ADD,
				Instruction.DROP, Instruction.END));
		byte[] some = enc(w -> {
			w.write(0);
			WasmLateConstants.write(w, 70_000);
			w.write(Instruction.DROP);
			WasmLateConstants.write(w, 5);
			w.write(Instruction.I32_CONST, 5, Instruction.I32_SUB, Instruction.DROP);
			WasmLateConstants.write(w, 70_000);
			w.write(Instruction.I32_CONST, 16, Instruction.I32_SHL, Instruction.I32_CONST, 0x85, 0x80, 0x04,
					Instruction.I32_ADD, Instruction.DROP);
			WasmLateConstants.write(w, 70_000);
			w.write(Instruction.I32_CONST, 0x80, 0x80, 0x20, Instruction.I32_OR, Instruction.DROP);
			WasmLateConstants.writeNumber(w, 5);
			w.write(Instruction.I32_CONST, 1, Instruction.I32_ADD, Instruction.END);
		});
		byte[] module = enc(w -> w.write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[0], new Type[] { Type.I32 }))
			.writeImportSection(imports -> imports.addImport("env", "f", ExternalKind.FUNCTION, 0))
			.writeFunction(functions -> functions.addFunction(0).addFunction(0).addFunction(0))
			.writeCode(code -> code.addFunction(none).addFunction(some).addFunction(none)));
		byte[] resolved = WasmLateConstants.resolve(module, java.util.Map.of(3, some), value -> value == 5 ? 200 : 3);
		byte[] given = { 0, Instruction.I32_CONST, (byte) 0x83, 0, Instruction.DROP, Instruction.I32_CONST, (byte) 0xC8,
				(byte) 0x81, 0, Instruction.I32_CONST, 5, Instruction.I32_SUB, Instruction.DROP, Instruction.I32_CONST,
				(byte) 0x85, (byte) 0x80, (byte) 0x90, 0, Instruction.DROP, Instruction.I32_CONST, (byte) 0x83,
				(byte) 0x80, (byte) 0xA0, 0, Instruction.DROP, Instruction.I32_CONST, (byte) 0x85, 0,
				Instruction.I32_CONST, 1, Instruction.I32_ADD, Instruction.END };
		assertThat(bodies(resolved)).containsExactly(none, given, given);
		byte[] shortened = { 0, Instruction.I32_CONST, 3, Instruction.DROP, Instruction.I32_CONST, (byte) 0xC8, 0x01,
				Instruction.I32_CONST, 5, Instruction.I32_SUB, Instruction.DROP, Instruction.I32_CONST, (byte) 0x85,
				(byte) 0x80, 0x10, Instruction.DROP, Instruction.I32_CONST, (byte) 0x83, (byte) 0x80, 0x20,
				Instruction.DROP, Instruction.I32_CONST, 5, Instruction.I32_CONST, 1, Instruction.I32_ADD,
				Instruction.END };
		assertThat(bodies(WasmLateConstants.shorten(resolved))).containsExactly(none, shortened, shortened);
	}

	private static java.util.List<byte[]> bodies(byte[] module) {
		return WasmSections.parseCodeEntries(java.util.Objects
			.requireNonNull(WasmSections.find(WasmSections.parseSections(module), Section.CODE.code()))
			.payload());
	}

	@Test
	void aSectionCarriesAMinimalSizePrefixAndAnEmptyOneIsNotWrittenAtAll() {
		// A code section whose single body is 96 bytes long: the section size and the
		// body size are both u32, so neither may pad. The three-byte prologue is the
		// section id, the size, and the entry count.
		byte[] body = new byte[95];
		body[94] = (byte) Instruction.END;
		byte[] section = enc(w -> w.writeCode(code -> code.addFunction(body)));
		assertThat(section).startsWith((byte) Section.CODE.code(), (byte) 97, (byte) 1, (byte) 95);
		assertThat(section).hasSize(3 + 1 + body.length);

		// An absent section and a section holding zero entries mean the same thing, so
		// the empty one is not written -- the case a component core module hits, where
		// the memory is imported and the memory section has nothing to declare.
		assertThat(enc(w -> w.writeMemory(memories -> {
		}))).isEmpty();
		assertThat(enc(w -> w.writeMemory(memories -> memories.addMemory(1)))).isNotEmpty();
	}

	@Test
	void aMemoryLimitIsAU32() {
		// 128 pages (8 MiB) and up take a second LEB byte; a limit written as one raw
		// byte
		// left 200 as 0xC8, a continuation byte the section's size did not cover.
		assertThat(enc(w -> w.writeMemory(memories -> memories.addMemory(200)))).containsExactly(Section.MEMORY.code(),
				4, 1, 0x00, 0xC8, 0x01);
		assertThat(enc(w -> w.writeMemory(memories -> memories.addMemory(127)))).containsExactly(Section.MEMORY.code(),
				3, 1, 0x00, 0x7F);
		assertThat(enc(w -> w.writeMemory(memories -> memories.addMemory(1, 300))))
			.containsExactly(Section.MEMORY.code(), 5, 1, 0x01, 0x01, 0xAC, 0x02);
	}

}
