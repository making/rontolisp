package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.codegen.wasm.WasmLispCompiler.StringTable.StringEntry;
import am.ik.wasm.Instruction;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Bakes every registered {@link LispLayout} into the module's static data segment and
 * returns each instance tag's absolute linear-memory address -- the WASM twin of the JVM
 * backend's {@code String[]} layout constants.
 *
 * <p>
 * An instance carries that address in field 0, so it is self-describing: {@code %obj-tag}
 * reads the tag text out of the record and the printer reads the type name and the slot
 * names, with no per-struct dispatch and no lookup table to keep in sync.
 *
 * <p>
 * Record shape (little-endian, 4-byte aligned), one {@link Format} for every record of a
 * module, each field one load:
 *
 * <pre>
 * WIDE (i32 words):
 * +0  kind      0 = struct (prints "#S(" ... ")"), 1 = class (prints "#&lt;" ... "&gt;"),
 *               2 = pathname (prints #P"ns" / the bare namestring from slot 0),
 *               3 = opaque (prints "#&lt;NAME&gt;", no slot syntax)
 * +4  tagOff    byte offset of the tag text, e.g. "%struct-POINT"  (%obj-tag reads this)
 * +8  tagLen
 * +12 nameOff   byte offset of the printed type name, e.g. "POINT" (the printer reads this)
 * +16 nameLen
 * +20 slotCount
 * +24 slotCount * { +0 slotNameOff, +4 slotNameLen }
 * PACKED:
 * +0  u8 kind, +1 u8 nameLen, +2 u8 tagLen, +3 u8 slotCount
 * +4  u32 tagOff, +8 u32 nameOff
 * +12 slotCount * u32 { slotNameLen | slotNameOff &lt;&lt; 8 }
 * WORD, of a bare structure ({@link LispLayout#bare()}), beside records of either shape:
 * +0  u32 5 + nameLen | tagOff &lt;&lt; 8   (the name is the tag behind its "%struct-")
 * </pre>
 *
 * PACKED where the module's data stays as it is written (a served component) or for a
 * {@code --no-wasi} module, and every record fits it: no text of 256 bytes or more, no
 * slot name at 2^24 or past it, no record of 256 slots. The packed records are one block
 * ahead of the texts they cite. WIDE where {@code WasmDataPack} packs the data (every
 * other target): its LZ4 already squeezes the zeros, and the packed shape came out larger
 * there ({@code .kb/instance-syntax.md}). The words are a block of their own at the
 * lowest addresses of all, whatever the shape of the others: an instance's maker and
 * every test of its class hold a record's address. A program that may ask for a slot by a
 * name it computes ({@code %obj-slot-index}) has no words, its bare structures records
 * like any other's but for their kind.
 *
 * <p>
 * Both the tag and the print name are stored: {@code %obj-tag} must yield the tag while
 * the printer needs the name, and the two prefixes differ in length ({@code "%struct-"}
 * is 8, {@code "%class-"} is 7), so one cannot be derived from the other without a
 * kind-dependent skip.
 *
 * <p>
 * ORDERING: this must run after the string table is created and BEFORE Pass 2a, because
 * {@code %obj-new} bakes a record's address into an ordinary function body as an
 * {@code i32.const} -- unlike the eval registry, the intern table and the case-fold
 * tables, which are consumed only by runtime helper bodies built after their append. It
 * must also, like them, run before the data segment is snapshotted.
 *
 * <p>
 * EVERY registered layout is baked, not just the ones the program references, because the
 * tags a program uses only become known during Pass 2 (a {@code make-instance} or an
 * {@code error} deep inside a function body expands then), which is after the addresses
 * have to exist. The shake takes the ones no body names; without it the cost is the ~21
 * seeded condition layouts plus their names. The JVM backend can afford to intern on
 * demand only because its layout constants are minted while bodies are compiled.
 */
final class WasmInstanceLayouts {

	private WasmInstanceLayouts() {
	}

	/** The kind of a struct layout. */
	static final int KIND_STRUCT = 0;

	/** The kind of a class layout. */
	static final int KIND_CLASS = 1;

	/**
	 * The kind of the fixed PATHNAME layout ({@code LispLayout.PATHNAME}): the printer
	 * renders {@code #P"namestring"} / the bare namestring from slot 0 instead of the
	 * slot-name syntax of the other two kinds.
	 */
	static final int KIND_PATHNAME = 2;

	/**
	 * The kind of the fixed OPAQUE layout ({@code LispLayout.STREAM}): the printer
	 * renders {@code #<NAME>} with no slot syntax -- the {@code %STREAM} handle is
	 * backend-local and must never reach the output
	 * ({@code .kb/emitted-output-determinism.md}).
	 */
	static final int KIND_OPAQUE = 3;

	/**
	 * The kind of a bare structure ({@link LispLayout#bare()}) that has a record of the
	 * others' shape: printed as an {@link #KIND_OPAQUE} one, compared as a
	 * {@link #KIND_STRUCT} one. A greater number is a word's.
	 */
	static final int KIND_BARE = 4;

	/** What the low byte of a word is over the length of the name. */
	private static final int WORD_BASE = KIND_BARE + 1;

	/** The bytes of a structure's tag in front of its type's name. */
	private static final int STRUCT_PREFIX = LispLayout.STRUCT_TAG_PREFIX.length();

	/** The largest slot name offset a packed record holds, plus one. */
	private static final int PACKED_OFFSETS = 1 << 24;

	/** The longest text, and the most slots, a packed record holds, plus one. */
	private static final int PACKED_LENGTHS = 1 << 8;

	/** Which kinds the bare structures of a module add. */
	private enum Bare {

		/** There is no bare structure. */
		NONE,

		/** {@link #KIND_BARE}. */
		RECORDS,

		/** Words. */
		WORDS

	}

	/**
	 * The shape of a module's records. The readers a module emits read the one its
	 * records have; each method below consumes the address it reads from the stack and
	 * pushes an {@code i32}, or is given what pushes the address.
	 *
	 * @param packed 12 bytes and 4 a slot, against 24 and 8
	 * @param bareStructures the kinds its bare structures add
	 */
	record Format(boolean packed, Bare bareStructures) {

		/** The wide records, of a module with no bare structure. */
		static final Format WIDE = new Format(false, Bare.NONE);

		private int header() {
			return this.packed ? 12 : 24;
		}

		private int slotBytes() {
			return this.packed ? 4 : 8;
		}

		/** Whether an instance can be of a bare structure. */
		boolean bare() {
			return this.bareStructures != Bare.NONE;
		}

		/** Whether a record can be a word. */
		boolean words() {
			return this.bareStructures == Bare.WORDS;
		}

		/**
		 * Pushes whether a record is a word, where one can be.
		 * @param w the code
		 * @param address pushes the record's address
		 */
		void isWord(WasmWriter w, Consumer<WasmWriter> address) {
			address.accept(w);
			kind(w);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(KIND_BARE);
			w.write(Instruction.I32_GT_U);
		}

		/**
		 * Pushes the offset and the length of a record's tag text and has them taken.
		 * @param w the code
		 * @param address pushes the record's address
		 * @param result writes the block type of what {@code taken} leaves
		 * @param taken takes the two
		 */
		void tag(WasmWriter w, Consumer<WasmWriter> address, Consumer<WasmWriter> result, Consumer<WasmWriter> taken) {
			text(w, address, 0, STRUCT_PREFIX, result, taken, record -> {
				address.accept(record);
				record.write(Instruction.I32_LOAD, 0x02, 4);
				address.accept(record);
				field(record, 2, 8);
			});
		}

		/**
		 * Pushes the offset and the length of a record's printed type name and has them
		 * taken, as {@link #tag} does.
		 * @param w the code
		 * @param address pushes the record's address
		 * @param result writes the block type of what {@code taken} leaves
		 * @param taken takes the two
		 */
		void name(WasmWriter w, Consumer<WasmWriter> address, Consumer<WasmWriter> result, Consumer<WasmWriter> taken) {
			text(w, address, STRUCT_PREFIX, 0, result, taken, record -> {
				address.accept(record);
				nameOffset(record);
				address.accept(record);
				nameLength(record);
			});
		}

		/**
		 * Over the address of a record that is no word: the offset of its printed type
		 * name.
		 */
		void nameOffset(WasmWriter w) {
			w.write(Instruction.I32_LOAD, 0x02, this.packed ? 8 : 12);
		}

		/** Over the address of a record that is no word: the length of that name. */
		void nameLength(WasmWriter w) {
			field(w, 1, 16);
		}

		/** A text of a record: a word's by what it is behind and beyond the name's. */
		private void text(WasmWriter w, Consumer<WasmWriter> address, int behindTag, int beyondName,
				Consumer<WasmWriter> result, Consumer<WasmWriter> taken, Consumer<WasmWriter> ofRecord) {
			if (words()) {
				isWord(w, address);
				w.write(Instruction.IF);
				result.accept(w);
				address.accept(w);
				w.write(Instruction.I32_LOAD, 0x02, 0);
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(8);
				w.write(Instruction.I32_SHR_U);
				added(w, behindTag);
				address.accept(w);
				w.write(Instruction.I32_LOAD8_U, 0x00, 0);
				added(w, beyondName - WORD_BASE);
				taken.accept(w);
				w.write(Instruction.ELSE);
			}
			ofRecord.accept(w);
			taken.accept(w);
			if (words()) {
				w.write(Instruction.END);
			}
		}

		private static void added(WasmWriter w, int more) {
			if (more != 0) {
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(more);
				w.write(Instruction.I32_ADD);
			}
		}

		/** The bytes a record of {@code slots} slots takes. */
		int size(int slots) {
			return header() + slotBytes() * slots;
		}

		/**
		 * Over a record's address: its kind, a number above {@link #KIND_BARE} a word's.
		 */
		void kind(WasmWriter w) {
			field(w, 0, 0);
		}

		/** Over the address of a record that is no word: its slot count. */
		void slotCount(WasmWriter w) {
			field(w, 3, 20);
		}

		/**
		 * Over a record's address and a slot's index: the address the slot's entry is
		 * read from by {@link #slotNameOffset} and {@link #slotNameLength}.
		 */
		void slotEntry(WasmWriter w) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(slotBytes());
			w.write(Instruction.I32_MUL);
			w.write(Instruction.I32_ADD);
		}

		/** Over a slot entry's address ({@link #slotEntry}): the offset of its name. */
		void slotNameOffset(WasmWriter w) {
			w.write(Instruction.I32_LOAD, 0x02, header());
			if (this.packed) {
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(8);
				w.write(Instruction.I32_SHR_U);
			}
		}

		/** Over a slot entry's address ({@link #slotEntry}): the length of its name. */
		void slotNameLength(WasmWriter w) {
			field(w, header(), header() + 4);
		}

		private void field(WasmWriter w, int packedByte, int wideWord) {
			if (this.packed) {
				w.write(Instruction.I32_LOAD8_U, 0x00, packedByte);
			}
			else {
				w.write(Instruction.I32_LOAD, 0x02, wideWord);
			}
		}

	}

	/**
	 * What {@link #emit} baked.
	 *
	 * @param addresses each instance tag's record address
	 * @param format the shape of every record
	 * @param barredKeys whether a shipped layout has a slot name that needs {@code |...|}
	 * bars, which its key has under {@code prin1}
	 * @param keywordsBelow the {@link #keywordsBelow} of the shipped layouts, whose keys
	 * have them under {@code princ} too
	 */
	record Baked(Map<String, Integer> addresses, Format format, boolean barredKeys, int keywordsBelow) {

		/** A module that bakes no layout. */
		static final Baked NONE = new Baked(Map.of(), Format.WIDE, false, 0);

	}

	/**
	 * The address every record lies below whose layout's slot keys print as keywords
	 * ({@link LispLayout.Keys}): 0 where none's do, {@link Integer#MAX_VALUE} where every
	 * one's do. {@link #emit} places the records of the others last.
	 * @param keys how the slot keys of the layouts print
	 * @param layouts the layouts
	 * @param addresses the record addresses of those shipped, by tag
	 * @return the address
	 */
	static int keywordsBelow(LispLayout.Keys keys, Collection<LispLayout> layouts, Map<String, Integer> addresses) {
		return switch (keys) {
			case TEXT, NAME -> 0;
			case KEYWORD -> Integer.MAX_VALUE;
			case BOTH -> layouts.stream()
				.filter(layout -> layout.namedKeys() && addresses.containsKey(layout.tag()))
				.mapToInt(layout -> addresses.get(layout.tag()))
				.min()
				.orElse(Integer.MAX_VALUE);
		};
	}

	/** A layout's texts, interned, before its record is written. */
	private record Interned(LispLayout layout, StringEntry tag, StringEntry name, List<StringEntry> slots) {

		static Interned of(LispLayout layout, WasmLispCompiler.StringTable stringTable) {
			// The print name is the tag minus its %class-/%struct- prefix
			// (LispLayout.printNameOfTag), so it is interned as a VIEW into the tag's own
			// bytes instead of a second copy -- checked against the layout rather than
			// assumed, since the record carries the two strings independently.
			StringEntry tag = stringTable.addLayoutText(layout.tag());
			StringEntry name = layout.printName().equals(LispLayout.printNameOfTag(layout.tag()))
					? stringTable.addTailOf(layout.tag(), layout.tag().length() - layout.printName().length())
					: stringTable.addLayoutText(layout.printName());
			return new Interned(layout, tag, name,
					layout.slotNames().stream().map(stringTable::addLayoutText).toList());
		}

		/** The texts the record names. */
		List<StringEntry> texts() {
			List<StringEntry> texts = new ArrayList<>(this.slots);
			texts.add(this.tag);
			texts.add(this.name);
			return texts;
		}

		byte[] record(Format format) {
			ByteArrayOutputStream record = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			int kind = switch (this.layout.kind()) {
				case STRUCT -> this.layout.bare() ? KIND_BARE : KIND_STRUCT;
				case CLASS -> KIND_CLASS;
				case PATHNAME -> KIND_PATHNAME;
				case OPAQUE -> KIND_OPAQUE;
			};
			if (format.packed()) {
				write32(record, kind | this.name.length() << 8 | this.tag.length() << 16 | this.slots.size() << 24);
				write32(record, this.tag.offset());
				write32(record, this.name.offset());
				for (StringEntry slot : this.slots) {
					write32(record, slot.length() | slot.offset() << 8);
				}
			}
			else {
				write32(record, kind);
				write32(record, this.tag.offset());
				write32(record, this.tag.length());
				write32(record, this.name.offset());
				write32(record, this.name.length());
				write32(record, this.slots.size());
				for (StringEntry slot : this.slots) {
					write32(record, slot.offset());
					write32(record, slot.length());
				}
			}
			return record.toByteArray();
		}

	}

	/**
	 * Interns every layout's strings and places its record in the static data segment.
	 * @param registry the compilation's CLOS/struct registry
	 * @param stringTable the module's string table, still open for appends
	 * @param usedTags the {@code %class-}/{@code %struct-} tags the program can reach
	 * (see {@code WasmLispCompiler.usedLayoutTags}), or null to bake every layout -- the
	 * pre-narrowing behavior, kept whenever the tag set is unknowable ({@code --dynamic},
	 * an embedded eval runtime, subclass enumeration)
	 * @param packable whether the module's data stays as it is written: then the records
	 * are packed when every one fits, as one block ahead of the texts they cite;
	 * otherwise each is wide and follows its own texts
	 * @param slotsByName whether the program may ask for the slot of a name it computes
	 * @return each instance tag's record address, and the records' shape
	 */
	static Baked emit(ClosRegistry registry, WasmLispCompiler.StringTable stringTable, @Nullable Set<String> usedTags,
			boolean packable, boolean slotsByName) {
		List<LispLayout> shipped = new ArrayList<>();
		for (LispLayout layout : registry.layouts().values()) {
			// A layout outside the two prefixed families (the unbound marker, PATHNAME)
			// is runtime plumbing and always ships.
			if (usedTags == null || usedTags.contains(layout.tag())
					|| !(layout.tag().startsWith(LispLayout.CLASS_TAG_PREFIX)
							|| layout.tag().startsWith(LispLayout.STRUCT_TAG_PREFIX))) {
				shipped.add(layout);
			}
		}
		Map<String, Integer> addresses = new LinkedHashMap<>();
		Bare bareStructures = shipped.stream().noneMatch(LispLayout::bare) ? Bare.NONE
				: !slotsByName && emitWords(shipped, stringTable, addresses) ? Bare.WORDS : Bare.RECORDS;
		LispLayout.Keys keys = LispLayout.Keys.of(shipped);
		if (keys == LispLayout.Keys.BOTH) {
			shipped.sort(Comparator.comparing(LispLayout::namedKeys));
		}
		Format format = new Format(packable && !shipped.isEmpty() && fitsPacked(shipped, stringTable.nextOffset()),
				bareStructures);
		if (format.packed()) {
			// A record's size is known before its texts are interned, so the block is
			// reserved first and written once the offsets exist: the records take the
			// lowest addresses, where the i32.const %obj-new bakes is shortest, and lie
			// side by side, which compresses better than each after its own texts.
			int from = stringTable.nextOffset();
			int at = stringTable
				.reserveBlob(shipped.stream().mapToInt(layout -> format.size(layout.slotNames().size())).sum());
			for (LispLayout layout : shipped) {
				Interned texts = Interned.of(layout, stringTable);
				byte[] record = texts.record(format);
				stringTable.patch(at, record);
				stringTable.addLayoutRecord(from, at, at + record.length, texts.texts());
				addresses.put(layout.tag(), at);
				at += record.length;
				from = at;
			}
		}
		else {
			for (LispLayout layout : shipped) {
				// Every string is interned BEFORE a record is serialized: the record
				// holds their offsets.
				Interned texts = Interned.of(layout, stringTable);
				int from = stringTable.nextOffset();
				int at = stringTable.appendBlob(texts.record(format));
				stringTable.addLayoutRecord(from, at, stringTable.nextOffset(), texts.texts());
				addresses.put(layout.tag(), at);
			}
		}
		return new Baked(addresses, format, keys != LispLayout.Keys.TEXT, keywordsBelow(keys, shipped, addresses));
	}

	/**
	 * Places the bare structures' words, a block ahead of their tags, and takes their
	 * layouts out of the ones left to place.
	 * @param shipped the layouts to place
	 * @param stringTable the module's string table
	 * @param addresses takes each word's address by tag
	 * @return whether they are placed: not where one does not fit its word
	 */
	private static boolean emitWords(List<LispLayout> shipped, WasmLispCompiler.StringTable stringTable,
			Map<String, Integer> addresses) {
		List<LispLayout> bare = shipped.stream().filter(LispLayout::bare).toList();
		long bound = stringTable.nextOffset() + 3L + (long) Integer.BYTES * bare.size();
		for (LispLayout layout : bare) {
			int tag = WasmLispCompiler.StringTable.encoded(layout.tag()).length;
			if (tag - STRUCT_PREFIX + WORD_BASE >= PACKED_LENGTHS
					|| !layout.tag().equals(LispLayout.STRUCT_TAG_PREFIX + layout.printName())) {
				return false;
			}
			bound += tag;
		}
		if (bound >= PACKED_OFFSETS) {
			return false;
		}
		int from = stringTable.nextOffset();
		int at = stringTable.reserveBlob(Integer.BYTES * bare.size());
		for (LispLayout layout : bare) {
			StringEntry tag = stringTable.addLayoutText(layout.tag());
			ByteArrayOutputStream word = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			write32(word, tag.length() - STRUCT_PREFIX + WORD_BASE | tag.offset() << 8);
			stringTable.patch(at, word.toByteArray());
			stringTable.addLayoutRecord(from, at, at + Integer.BYTES, List.of(tag));
			addresses.put(layout.tag(), at);
			at += Integer.BYTES;
			from = at;
		}
		shipped.removeAll(bare);
		return true;
	}

	/**
	 * Whether every record fits the packed shape: each text shorter than 256 bytes, fewer
	 * than 256 slots, and every slot name below 2^24 -- bounded before any is interned,
	 * by the table's end plus every byte the layouts could add.
	 */
	private static boolean fitsPacked(List<LispLayout> shipped, int end) {
		long bound = end + 3L;
		for (LispLayout layout : shipped) {
			int tag = WasmLispCompiler.StringTable.encoded(layout.tag()).length;
			int name = WasmLispCompiler.StringTable.encoded(layout.printName()).length;
			if (tag >= PACKED_LENGTHS || name >= PACKED_LENGTHS || layout.slotNames().size() >= PACKED_LENGTHS) {
				return false;
			}
			bound += tag + name + new Format(true, Bare.NONE).size(layout.slotNames().size());
			for (String slot : layout.slotNames()) {
				int length = WasmLispCompiler.StringTable.encoded(slot).length;
				if (length >= PACKED_LENGTHS) {
					return false;
				}
				bound += length;
			}
		}
		return bound < PACKED_OFFSETS;
	}

	private static void write32(ByteArrayOutputStream target, int value) {
		target.write(value & 0xFF);
		target.write((value >>> 8) & 0xFF);
		target.write((value >>> 16) & 0xFF);
		target.write((value >>> 24) & 0xFF);
	}

}
