package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.GlobalEntry;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import am.ik.wasm.WasmStartLiterals.Literal;
import am.ik.wasm.WasmStartLiterals.Run;
import org.jspecify.annotations.Nullable;

/**
 * The literals of a module as the elements of one array, for the size levels: a place
 * that reads a literal is {@code i32.const i; call R}, {@code R} the array's reader. A
 * global of its own costs a literal its declaration and the store into it, more than the
 * reads of one named in a few places are longer by. A literal built where it is read is
 * an element too, its number shorter than its offset and length.
 * <p>
 * The start function fills the array in a loop from a passive segment: of each literal,
 * by offset, its length shifted left by one, the low bit set where the next one does not
 * start where it ends, then the gap between the two; each number seven bits a byte, the
 * highest first, the high bit set in every byte but its last. A literal that starts
 * before the one in front of it ends has no element.
 * <p>
 * Where that is fewer bytes ({@link #shape}) the numbers are of runs: a literal whose
 * text is a double quote, no other and a double quote tells its own length, so those that
 * stand one behind another are their count, any other literal its length, shifted left by
 * two, the low bit telling which and the next the gap.
 * <p>
 * The passes behind see one shape for every literal. {@link #settle} gives the ones the
 * finished module still reads in many places a global again.
 */
public final class WasmLiteralArray {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/** The globals whose index takes one byte once they are ordered by use. */
	private static final int SHORT_INDICES = 128;

	/** The bytes that declare a literal's global. */
	private static final int DECLARATION = 5;

	/** The bytes of a literal the start function looks for the end of are fewer. */
	private static final int SCANNED = 1024;

	/** The bytes of a function that calls the reader and has one more instruction. */
	private static final int SHARING = 10;

	/** No instruction's number. */
	private static final long NONE = -1;

	/** The memory's bytes a literal is made of. */
	private record Text(int offset, int length) implements Comparable<Text> {

		Text(Literal literal) {
			this(literal.offset(), literal.length());
		}

		@Override
		public int compareTo(Text other) {
			int byOffset = Integer.compare(this.offset, other.offset);
			return byOffset != 0 ? byOffset : Integer.compare(this.length, other.length);
		}

	}

	/** The instructions {@code [start, end)} of a body that answer a literal. */
	private record Site(int start, int end, Text text) {
	}

	private final WasmStartLiterals found;

	private final TypeSection types;

	private final List<byte[]> addedTypes = new ArrayList<>();

	/** The run a body opens with, by the body's ordinal. */
	private final Map<Integer, Run> runs = new HashMap<>();

	/** The literals the start function builds, by global. */
	private final Map<Integer, Literal> literals = new HashMap<>();

	/** The elements' numbers. */
	private final Map<Text, Integer> numbers = new HashMap<>();

	/** The element the number 0 names. */
	private int base;

	/** The places that call the array's reader. */
	private int calls;

	private WasmLiteralArray(WasmStartLiterals found) {
		this.found = found;
		this.types = WasmCodeModel.parseTypeSection(found.section(SEC_TYPE).payload());
		for (Run run : found.runs()) {
			this.runs.put(run.func() - found.importedFuncs(), run);
			for (Literal literal : run.literals()) {
				this.literals.put(literal.global(), literal);
			}
		}
	}

	/**
	 * A module with its literals in an array.
	 * @param found the literals its start function builds
	 * @param least the bytes the module has to be under
	 * @return the module, or null where it would be no smaller once the globals nothing
	 * names any more are gone, the indices ordered by use, the runs behind the reads
	 * shared, and {@link #settle} has made the globals that pay
	 */
	static byte @Nullable [] rewrite(WasmStartLiterals found, int least) {
		return new WasmLiteralArray(found).rewrite(least);
	}

	private byte @Nullable [] rewrite(int least) {
		ValType element = WasmCodeModel.readValType(this.found.result(), new int[] { 0 });
		if (element.isRef() && !element.nullable()) {
			return null;
		}
		BitSet held = held();
		List<DataPackSegments.Segment> memory = initialized();
		List<byte[]> entries = this.found.entries();
		Object[] scanned = new Object[entries.size()];
		WasmParallel.forEach(entries.size(), WasmParallel.threads(),
				d -> scanned[d] = sites(entries.get(d), this.runs.get(d), held, memory));
		TreeMap<Text, Integer> reads = new TreeMap<>();
		this.literals.values().forEach(literal -> reads.put(new Text(literal), 0));
		for (Object sites : scanned) {
			sitesOf(sites).forEach(site -> reads.merge(site.text(), 1, Integer::sum));
		}
		List<Text> elements = elements(reads.navigableKeySet());
		if (elements.isEmpty()) {
			return null;
		}
		this.base = base(elements.stream().mapToInt(reads::get).toArray());
		elements.forEach(text -> this.numbers.put(text, this.numbers.size() - this.base));

		int arrayType = type(arrayOf(this.found.result()),
				def -> def instanceof ArrayType a && a.elem().mutable() && a.elem().storage().equals(element));
		int bytesType = type(new byte[] { 0x5E, 0x78, 0x01 },
				def -> def instanceof ArrayType a && a.elem().storage().code() == 0x78);
		FuncType reading = new FuncType(List.of(ValType.I32), List.of(element));
		int readType = type(WasmCodeModel.encodeFuncType(reading), reading::equals);
		int array = this.found.importedGlobals() + count(SEC_GLOBAL);
		int read = this.found.importedFuncs() + this.found.funcTypes().length;
		int segment = count(SEC_DATA);
		Shape shape = shape(elements, arrayType, bytesType, segment, array);
		byte[] table = shape.table();

		List<byte[]> rewritten = new ArrayList<>(entries);
		for (int d = 0; d < scanned.length; d++) {
			byte[] entry = entries.get(d);
			ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
			@Nullable Run run = this.runs.get(d);
			if (run == this.found.runs().get(0)) {
				fill(body, entry, run, bytesType, shape);
				this.literals.values()
					.stream()
					.filter(literal -> held.get(literal.global()) || !this.numbers.containsKey(new Text(literal)))
					.sorted(Comparator.comparingInt(Literal::global))
					.forEach(literal -> {
						answer(body, new Text(literal), read);
						indexed(body, Instruction.SET_GLOBAL, literal.global());
					});
			}
			else if (run != null) {
				body.write(entry, 0, run.start());
			}
			int copied = run == null ? 0 : run.end();
			for (Site site : sitesOf(scanned[d])) {
				if (this.numbers.containsKey(site.text())) {
					body.write(entry, copied, site.start() - copied);
					answer(body, site.text(), read);
					copied = site.end();
				}
			}
			body.write(entry, copied, entry.length - copied);
			rewritten.set(d, body.toByteArray());
		}
		rewritten.add(reader(array, this.base, arrayType));

		// What the passes behind save: the order of the indices, the outliner, settle.
		byte[] module = assembled(rewritten, readType, arrayType, table, segment);
		List<GlobalEntry> declarations = WasmSections.scanGlobalEntries(this.found.section(SEC_GLOBAL).payload());
		int saved = shortened(read, this.calls) + shared(scanned);
		for (Literal literal : this.literals.values()) {
			@Nullable Integer number = this.numbers.get(new Text(literal));
			if (number != null && !held.get(literal.global())) {
				GlobalEntry declaration = declarations.get(literal.global() - this.found.importedGlobals());
				saved += declaration.end() - declaration.start();
				saved += Math.max(0, saving(number, Objects.requireNonNull(reads.get(new Text(literal))), 2));
			}
		}
		return module.length - saved < least ? module : null;
	}

	/**
	 * The bytes {@link WasmIndexOrder} saves the calls of a function the literals are
	 * read through: no other is named at more places.
	 * @param function the last function, as the pass adds it
	 * @param calls the places that call it
	 */
	static int shortened(int function, int calls) {
		return calls * (WasmSections.sizeU(function) - 1);
	}

	/**
	 * The bytes {@link WasmOutliner} saves where the same instruction stands behind the
	 * reads of several places: one function calls the reader and has that instruction.
	 * @param scanned the sites of each body
	 */
	private int shared(Object[] scanned) {
		Map<Long, Integer> places = new HashMap<>();
		for (int d = 0; d < scanned.length; d++) {
			for (Site site : sitesOf(scanned[d])) {
				if (this.numbers.containsKey(site.text())) {
					places.merge(instruction(this.found.entries().get(d), site.end()), 1, Integer::sum);
				}
			}
		}
		places.remove(NONE);
		return places.values().stream().mapToInt(n -> Math.max(0, 2 * n - SHARING)).sum();
	}

	/** One of the instructions a shared run has behind a read, or {@link #NONE}. */
	private static long instruction(byte[] entry, int at) {
		int op = entry[at] & 0xff;
		int[] p = { at + 1 };
		return switch (op) {
			case Instruction.CALL, Instruction.GET_GLOBAL -> (long) op << 32 | WasmSections.readU(entry, p);
			case Instruction.REF_NULL, Instruction.I32_CONST ->
				(long) op << 32 | WasmSections.readS(entry, p) & 0xffffffffL;
			case Instruction.GC_PREFIX -> WasmSections.readU(entry, p) == Instruction.STRUCT_NEW
					? (long) op << 32 | WasmSections.readU(entry, p) : NONE;
			default -> NONE;
		};
	}

	/**
	 * The bytes a global of its own saves an element.
	 * @param number the element's number
	 * @param reads the places that read it
	 * @param index the bytes of the global's index
	 */
	private static int saving(int number, int reads, int index) {
		int read = 1 + WasmSections.sizeS(number) + 2;
		return reads * (read - 1 - index) - (DECLARATION + read + 1 + index);
	}

	/** The globals of literals that something but the start function's runs assigns. */
	private BitSet held() {
		BitSet held = new BitSet();
		for (int g : WasmSections.exported(WasmSections.find(this.found.sections(), SEC_EXPORT),
				WasmSections.KIND_GLOBAL)) {
			held.set(g);
		}
		List<byte[]> entries = this.found.entries();
		for (int d = 0; d < entries.size(); d++) {
			@Nullable Run run = this.runs.get(d);
			byte[] entry = entries.get(d);
			for (Ref r : WasmSections.scanBody(entry)) {
				if (r.kind() == RefKind.GLOBAL && r.start() >= (run == null ? 0 : run.end())
						&& (entry[r.start() - 1] & 0xff) != Instruction.GET_GLOBAL) {
					held.set(r.index());
				}
			}
		}
		return held;
	}

	/**
	 * The active segments: what they write is in the memory where the array is filled.
	 */
	private List<DataPackSegments.Segment> initialized() {
		@Nullable List<DataPackSegments.Segment> segments = DataPackSegments.parseData(this.found.section(SEC_DATA).payload());
		return segments == null ? List.of() : segments.stream().filter(DataPackSegments.Segment::active).toList();
	}

	/** The segment that writes all of a literal's bytes, or null. */
	private static DataPackSegments.@Nullable Segment holding(List<DataPackSegments.Segment> memory, Text text) {
		for (DataPackSegments.Segment s : memory) {
			if (text.offset() >= s.offset()
					&& (long) text.offset() + text.length() <= (long) s.offset() + s.bytes().length) {
				return s;
			}
		}
		return null;
	}

	/** The places a body answers a literal at, in order, behind the run it opens with. */
	private List<Site> sites(byte[] entry, @Nullable Run run, BitSet held, List<DataPackSegments.Segment> memory) {
		List<Site> sites = new ArrayList<>();
		int from = run == null ? 0 : run.end();
		int[] starts = {};
		for (Ref r : WasmSections.scanBody(entry)) {
			if (r.start() < from) {
				continue;
			}
			int op = entry[r.start() - 1] & 0xff;
			if (r.kind() == RefKind.GLOBAL && op == Instruction.GET_GLOBAL && !held.get(r.index())
					&& this.literals.containsKey(r.index())) {
				sites.add(new Site(r.start() - 1, r.end(),
						new Text(Objects.requireNonNull(this.literals.get(r.index())))));
			}
			else if (r.kind() == RefKind.FUNC && op == Instruction.CALL && r.index() == this.found.build()) {
				starts = starts.length == 0 ? instructionStarts(entry) : starts;
				int at = Arrays.binarySearch(starts, r.start() - 1);
				if (at < 2 || starts[at - 2] < from || (entry[starts[at - 2]] & 0xff) != Instruction.I32_CONST
						|| (entry[starts[at - 1]] & 0xff) != Instruction.I32_CONST) {
					continue;
				}
				Text text = new Text(WasmSections.readS(entry, new int[] { starts[at - 2] + 1 }),
						WasmSections.readS(entry, new int[] { starts[at - 1] + 1 }));
				if (holding(memory, text) != null) {
					sites.add(new Site(starts[at - 2], r.end(), text));
				}
			}
		}
		return sites;
	}

	@SuppressWarnings("unchecked")
	private static List<Site> sitesOf(Object scanned) {
		return (List<Site>) scanned;
	}

	private static int[] instructionStarts(byte[] entry) {
		return WasmSections.instructionStarts(entry, WasmCodeModel.readLocals(entry, new ArrayList<>()), true);
	}

	/** The literals that have an element, by offset, none starting inside another. */
	private static List<Text> elements(Iterable<Text> texts) {
		List<Text> elements = new ArrayList<>();
		long end = 0;
		for (Text text : texts) {
			if (text.offset() >= end && text.length() >= 0 && text.length() <= Integer.MAX_VALUE >> 2) {
				elements.add(text);
				end = (long) text.offset() + text.length();
			}
		}
		return elements;
	}

	/**
	 * The element to count the numbers from: the one that gives the most places a number
	 * of one byte, -64 to 63, where those pay for the sum in the reader.
	 * @param reads the places that read each element
	 */
	private static int base(int[] reads) {
		int[] before = new int[reads.length + 1];
		for (int i = 0; i < reads.length; i++) {
			before[i + 1] = before[i] + reads[i];
		}
		int base = 0;
		int most = 0;
		for (int i = 0; i < reads.length; i++) {
			int places = before[Math.min(reads.length, i + 64)] - before[Math.max(0, i - 64)]
					- (i == 0 ? 0 : 2 + WasmSections.sizeS(i));
			if (places > most) {
				most = places;
				base = i;
			}
		}
		return base;
	}

	/**
	 * How the start function finds the elements: the segment it reads their places from,
	 * and its loop over that, behind the array the segment is made.
	 */
	private record Shape(byte[] table, byte[] loop) {

		int size() {
			return this.table.length + this.loop.length;
		}

	}

	/** The shape of fewer bytes. */
	private Shape shape(List<Text> elements, int arrayType, int bytesType, int segment, int array) {
		int locals = locals();
		byte[] lengths = lengths(elements);
		Shape spelled = new Shape(lengths,
				filling(locals, elements.get(0).offset(), arrayType, bytesType, segment, lengths.length, array, false));
		byte[] runs = runs(elements, initialized());
		Shape scanned = new Shape(runs,
				filling(locals, elements.get(0).offset(), arrayType, bytesType, segment, runs.length, array, true));
		return scanned.size() < spelled.size() ? scanned : spelled;
	}

	/**
	 * The segment of a loop that finds the end of a literal by its quotes: of each run of
	 * such ones its length, of any other literal its bytes, shifted left by two, with 1
	 * for the literal and 2 where a gap follows, then the gap.
	 */
	private static byte[] runs(List<Text> elements, List<DataPackSegments.Segment> memory) {
		ByteArrayOutputStream table = new UnsynchronizedByteArrayOutputStream();
		for (int i = 0; i < elements.size();) {
			int run = 0;
			while (i + run < elements.size() && quoted(elements.get(i + run), memory)
					&& (run == 0 || gap(elements, i + run - 1) == 0)) {
				run++;
			}
			int number = run > 0 ? run << 2 : elements.get(i).length() << 2 | 1;
			i += Math.max(1, run);
			int gap = gap(elements, i - 1);
			septets(table, number | (gap != 0 ? 2 : 0));
			if (gap != 0) {
				septets(table, gap);
			}
		}
		return table.toByteArray();
	}

	/** The bytes between an element and the next. */
	private static int gap(List<Text> elements, int i) {
		Text text = elements.get(i);
		return i + 1 == elements.size() ? 0 : elements.get(i + 1).offset() - text.offset() - text.length();
	}

	/** Whether a literal ends at the first double quote behind the one it begins with. */
	private static boolean quoted(Text text, List<DataPackSegments.Segment> memory) {
		DataPackSegments.@Nullable Segment s = text.length() < 2 || text.length() >= SCANNED ? null
				: holding(memory, text);
		if (s == null) {
			return false;
		}
		int from = text.offset() - s.offset();
		int last = from + text.length() - 1;
		if (s.bytes()[from] != '"') {
			return false;
		}
		int at = from + 1;
		while (s.bytes()[at] != '"' && at < last) {
			at++;
		}
		return at == last && s.bytes()[at] == '"';
	}

	/** The segment of a loop that reads the length of each literal. */
	private static byte[] lengths(List<Text> elements) {
		ByteArrayOutputStream table = new UnsynchronizedByteArrayOutputStream();
		for (int i = 0; i < elements.size(); i++) {
			int gap = gap(elements, i);
			septets(table, elements.get(i).length() << 1 | (gap != 0 ? 1 : 0));
			if (gap != 0) {
				septets(table, gap);
			}
		}
		return table.toByteArray();
	}

	private static void septets(ByteArrayOutputStream out, int value) {
		int shift = 0;
		while (value >>> shift > 0x7F) {
			shift += 7;
		}
		for (; shift > 0; shift -= 7) {
			out.write(value >>> shift & 0x7F | 0x80);
		}
		out.write(value & 0x7F);
	}

	private static byte[] arrayOf(byte[] element) {
		byte[] type = new byte[element.length + 2];
		type[0] = 0x5E;
		System.arraycopy(element, 0, type, 1, element.length);
		type[type.length - 1] = (byte) Mutability.VAR.code();
		return type;
	}

	/** The first of the module's types the test takes, or {@code entry} added. */
	private int type(byte[] entry, Predicate<TypeDef> same) {
		for (int t = 0; t < this.types.count(); t++) {
			if (same.test(this.types.types().get(t))) {
				return t;
			}
		}
		this.addedTypes.add(entry);
		return this.types.count() + this.addedTypes.size() - 1;
	}

	private int count(int section) {
		return WasmSections.readU(this.found.section(section).payload(), new int[] { 0 });
	}

	/** Leaves a literal: read from the array, or built where it has no element. */
	private void answer(ByteArrayOutputStream body, Text text, int read) {
		@Nullable Integer number = this.numbers.get(text);
		if (number != null) {
			i32(body, number);
			indexed(body, Instruction.CALL, read);
			this.calls++;
			return;
		}
		i32(body, text.offset());
		i32(body, text.length());
		indexed(body, Instruction.CALL, this.found.build());
	}

	/** The locals of the start function's first function, its parameters none. */
	private int locals() {
		List<ValType> declared = new ArrayList<>();
		Run run = this.found.runs().get(0);
		WasmCodeModel.readLocals(this.found.entries().get(run.func() - this.found.importedFuncs()), declared);
		return declared.size();
	}

	/** The start function's locals, those of the loop behind them, and the loop. */
	private static void fill(ByteArrayOutputStream body, byte[] entry, Run run, int bytesType, Shape shape) {
		int[] p = { 0 };
		WasmSections.writeU(body, WasmSections.readU(entry, p) + 2);
		body.write(entry, p[0], run.start() - p[0]);
		WasmSections.writeU(body, FILLING);
		body.write(Type.I32.code());
		WasmSections.writeU(body, 1);
		body.write(0x63);
		WasmSections.writeS(body, bytesType);
		WasmSections.writeRaw(body, shape.loop());
	}

	/** The {@code i32} locals of the loop. */
	private static final int FILLING = 8;

	/**
	 * The loop that fills the array: <pre>
	 * x = the next number
	 * gap = gap ? 0 : (array[i++] = build(end, x >> 1), x &amp; 1); a length is x >> 1
	 * end += x
	 * </pre> or, where the literals are looked for ({@code scanned}): <pre>
	 * x = the next number
	 * if gap: end += x; gap = 0
	 * else: gap = x &amp; 2; n = x >> 2
	 *   do: at = x &amp; 1 ? (at = end + n, n = 1, at) : behind the first quote behind end
	 *     array[i++] = build(end, at - end); end = at
	 *   while --n
	 * </pre>
	 * @param first the local the loop's begin at
	 * @param offset where the first element is
	 */
	private byte[] filling(int first, int offset, int arrayType, int bytesType, int segment, int size, int array,
			boolean scanned) {
		int i = first;
		int pos = i + 1;
		int end = i + 2;
		int x = i + 3;
		int gap = i + 4;
		int b = i + 5;
		int n = i + 6;
		int at = i + 7;
		int bytes = i + FILLING;
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		i32(body, offset);
		indexed(body, Instruction.SET_LOCAL, end);
		i32(body, 0);
		i32(body, size);
		gc(body, Instruction.ARRAY_NEW_DATA, bytesType);
		WasmSections.writeU(body, segment);
		indexed(body, Instruction.SET_LOCAL, bytes);
		body.write(Instruction.LOOP);
		body.write(0x40);
		body.write(Instruction.LOOP);
		body.write(0x40);
		indexed(body, Instruction.GET_LOCAL, x);
		i32(body, 7);
		body.write(Instruction.I32_SHL);
		indexed(body, Instruction.GET_LOCAL, bytes);
		indexed(body, Instruction.GET_LOCAL, pos);
		gc(body, Instruction.ARRAY_GET_S, bytesType);
		indexed(body, Instruction.TEE_LOCAL, b);
		i32(body, 0x7F);
		body.write(Instruction.I32_AND);
		body.write(Instruction.I32_OR);
		indexed(body, Instruction.SET_LOCAL, x);
		increment(body, pos);
		indexed(body, Instruction.GET_LOCAL, b);
		i32(body, 0);
		body.write(Instruction.I32_LT_S);
		indexed(body, Instruction.BR_IF, 0);
		body.write(Instruction.END);
		indexed(body, Instruction.GET_LOCAL, gap);
		body.write(Instruction.IF);
		if (scanned) {
			body.write(0x40);
			sum(body, end, x);
			indexed(body, Instruction.SET_LOCAL, end);
			i32(body, 0);
			indexed(body, Instruction.SET_LOCAL, gap);
			body.write(Instruction.ELSE);
			masked(body, x, 2);
			indexed(body, Instruction.SET_LOCAL, gap);
			shifted(body, x, 2);
			indexed(body, Instruction.SET_LOCAL, n);
			body.write(Instruction.LOOP);
			body.write(0x40);
			masked(body, x, 1);
			body.write(Instruction.IF);
			body.write(0x40);
			sum(body, end, n);
			indexed(body, Instruction.SET_LOCAL, at);
			i32(body, 1);
			indexed(body, Instruction.SET_LOCAL, n);
			body.write(Instruction.ELSE);
			indexed(body, Instruction.GET_LOCAL, end);
			i32(body, 1);
			body.write(Instruction.I32_ADD);
			indexed(body, Instruction.SET_LOCAL, at);
			body.write(Instruction.LOOP);
			body.write(0x40);
			indexed(body, Instruction.GET_LOCAL, at);
			body.write(Instruction.I32_LOAD8_U);
			body.write(0);
			body.write(0);
			increment(body, at);
			i32(body, '"');
			body.write(Instruction.I32_NE);
			indexed(body, Instruction.BR_IF, 0);
			body.write(Instruction.END);
			body.write(Instruction.END);
			indexed(body, Instruction.GET_GLOBAL, array);
			indexed(body, Instruction.GET_LOCAL, i);
			indexed(body, Instruction.GET_LOCAL, end);
			indexed(body, Instruction.GET_LOCAL, at);
			indexed(body, Instruction.GET_LOCAL, end);
			body.write(Instruction.I32_SUB);
			indexed(body, Instruction.CALL, this.found.build());
			gc(body, Instruction.ARRAY_SET, arrayType);
			increment(body, i);
			indexed(body, Instruction.GET_LOCAL, at);
			indexed(body, Instruction.SET_LOCAL, end);
			indexed(body, Instruction.GET_LOCAL, n);
			i32(body, 1);
			body.write(Instruction.I32_SUB);
			indexed(body, Instruction.TEE_LOCAL, n);
			indexed(body, Instruction.BR_IF, 0);
			body.write(Instruction.END);
			body.write(Instruction.END);
		}
		else {
			body.write(Type.I32.code());
			i32(body, 0);
			body.write(Instruction.ELSE);
			indexed(body, Instruction.GET_GLOBAL, array);
			indexed(body, Instruction.GET_LOCAL, i);
			indexed(body, Instruction.GET_LOCAL, end);
			shifted(body, x, 1);
			indexed(body, Instruction.CALL, this.found.build());
			gc(body, Instruction.ARRAY_SET, arrayType);
			increment(body, i);
			masked(body, x, 1);
			shifted(body, x, 1);
			indexed(body, Instruction.SET_LOCAL, x);
			body.write(Instruction.END);
			indexed(body, Instruction.SET_LOCAL, gap);
			sum(body, end, x);
			indexed(body, Instruction.SET_LOCAL, end);
		}
		i32(body, 0);
		indexed(body, Instruction.SET_LOCAL, x);
		indexed(body, Instruction.GET_LOCAL, i);
		i32(body, this.numbers.size());
		body.write(Instruction.I32_NE);
		indexed(body, Instruction.BR_IF, 0);
		body.write(Instruction.END);
		return body.toByteArray();
	}

	private static void sum(ByteArrayOutputStream body, int local, int other) {
		indexed(body, Instruction.GET_LOCAL, local);
		indexed(body, Instruction.GET_LOCAL, other);
		body.write(Instruction.I32_ADD);
	}

	private static void masked(ByteArrayOutputStream body, int local, int bit) {
		indexed(body, Instruction.GET_LOCAL, local);
		i32(body, bit);
		body.write(Instruction.I32_AND);
	}

	private static void increment(ByteArrayOutputStream body, int local) {
		indexed(body, Instruction.GET_LOCAL, local);
		i32(body, 1);
		body.write(Instruction.I32_ADD);
		indexed(body, Instruction.SET_LOCAL, local);
	}

	private static void shifted(ByteArrayOutputStream body, int local, int bits) {
		indexed(body, Instruction.GET_LOCAL, local);
		i32(body, bits);
		body.write(Instruction.I32_SHR_U);
	}

	/** {@code i -> array[i + base]}. */
	private static byte[] reader(int array, int base, int arrayType) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		body.write(0);
		indexed(body, Instruction.GET_GLOBAL, array);
		indexed(body, Instruction.GET_LOCAL, 0);
		if (base != 0) {
			i32(body, base);
			body.write(Instruction.I32_ADD);
		}
		gc(body, Instruction.ARRAY_GET, arrayType);
		body.write(Instruction.END);
		return body.toByteArray();
	}

	private byte[] assembled(List<byte[]> bodies, int readType, int arrayType, byte[] table, int segment) {
		ByteArrayOutputStream function = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(function, readType);
		ByteArrayOutputStream global = new UnsynchronizedByteArrayOutputStream();
		global.write(0x64);
		WasmSections.writeS(global, arrayType);
		global.write(Mutability.CONST.code());
		i32(global, this.numbers.size());
		gc(global, Instruction.ARRAY_NEW_DEFAULT, arrayType);
		global.write(Instruction.END);
		ByteArrayOutputStream data = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeRaw(data, DataPackSegments.passive(table));
		ByteArrayOutputStream dataCount = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(dataCount, segment + 1);

		List<Section> out = new ArrayList<>();
		for (Section s : this.found.sections()) {
			switch (s.id()) {
				case SEC_TYPE -> out.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), this.addedTypes)));
				case SEC_FUNCTION -> out.add(WasmSections.append(s, 1, function));
				case SEC_GLOBAL -> out.add(WasmSections.append(s, 1, global));
				case SEC_DATA_COUNT -> {
					// Written in front of the code.
				}
				case SEC_CODE -> {
					out.add(new Section(SEC_DATA_COUNT, dataCount.toByteArray()));
					out.add(code(bodies));
				}
				case SEC_DATA -> out.add(WasmSections.append(s, 1, data));
				default -> out.add(s);
			}
		}
		return WasmSections.assemble(out);
	}

	private static Section code(List<byte[]> bodies) {
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies.size());
		for (byte[] body : bodies) {
			WasmSections.writeU(code, body.length);
			WasmSections.writeRaw(code, body);
		}
		return new Section(SEC_CODE, code.toByteArray());
	}

	/** A place of a finished body that reads the element {@code number}. */
	private record Place(int body, int start, int end, int number) {
	}

	/**
	 * Gives the elements a finished module reads in many places a global each, which the
	 * start function fills behind the array.
	 * @param module a module with such an array, whose indices are to be ordered by use
	 * again
	 * @return the module, the input itself where it has no such array or no element pays
	 */
	public static byte[] settle(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (globalSec == null || codeSec == null) {
			return module;
		}
		List<byte[]> bodies = WasmSections.parseCodeEntries(codeSec.payload());
		int importedFuncs = WasmSections.importedFunctionCount(module);
		int importedGlobals = WasmConstantGlobals.importedGlobals(WasmSections.find(sections, SEC_IMPORT));
		List<GlobalEntry> globals = WasmSections.scanGlobalEntries(globalSec.payload());
		int read = -1;
		int array = -1;
		for (int d = 0; d < bodies.size(); d++) {
			int g = arrayRead(bodies.get(d)) - importedGlobals;
			if (g >= 0 && isNewArray(globalSec.payload(), globals.get(g))) {
				read = importedFuncs + d;
				array = importedGlobals + g;
			}
		}
		if (read < 0) {
			return module;
		}

		// The places that read an element, and the start function, the one body beside
		// the reader that names the array.
		int[] uses = new int[importedGlobals + globals.size()];
		int start = -1;
		Map<Integer, List<Place>> places = new TreeMap<>();
		for (int d = 0; d < bodies.size(); d++) {
			byte[] body = bodies.get(d);
			int[] starts = {};
			for (Ref r : WasmSections.scanFinishedBody(body)) {
				if (r.kind() == RefKind.GLOBAL) {
					uses[r.index()]++;
					start = r.index() == array && importedFuncs + d != read ? d : start;
				}
				else if (r.kind() == RefKind.FUNC && r.index() == read
						&& (body[r.start() - 1] & 0xff) == Instruction.CALL) {
					starts = starts.length == 0 ? instructionStarts(body) : starts;
					int at = Arrays.binarySearch(starts, r.start() - 1) - 1;
					if (at >= 0 && (body[starts[at]] & 0xff) == Instruction.I32_CONST) {
						int number = WasmSections.readS(body, new int[] { starts[at] + 1 });
						places.computeIfAbsent(number, k -> new ArrayList<>())
							.add(new Place(d, starts[at], r.end(), number));
					}
				}
			}
		}
		if (start < 0) {
			return module;
		}
		int[] byUse = uses.clone();
		Arrays.sort(byUse);
		int displaced = uses.length < SHORT_INDICES ? 0 : byUse[uses.length - SHORT_INDICES];
		Map<Integer, Integer> globalOf = new TreeMap<>();
		Map<Integer, List<Place>> inBody = new HashMap<>();
		places.forEach((number, all) -> {
			if (saving(number, all.size(), 1) > displaced || saving(number, all.size(), 2) > 0) {
				globalOf.put(number, uses.length + globalOf.size());
				all.forEach(place -> inBody.computeIfAbsent(place.body(), k -> new ArrayList<>()).add(place));
			}
		});
		if (globalOf.isEmpty()) {
			return module;
		}

		ValType element = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, SEC_TYPE)).payload())
			.func(WasmSections.functionTypes(sections)[read])
			.results()
			.get(0);
		ByteArrayOutputStream declarations = new UnsynchronizedByteArrayOutputStream();
		ByteArrayOutputStream stores = new UnsynchronizedByteArrayOutputStream();
		for (Map.Entry<Integer, Integer> e : globalOf.entrySet()) {
			WasmCodeModel.writeValType(declarations, element);
			declarations.write(Mutability.VAR.code());
			declarations.write(element.isRef() ? Instruction.REF_NULL : Instruction.I32_CONST);
			WasmSections.writeS(declarations, element.heap());
			declarations.write(Instruction.END);
			i32(stores, e.getKey());
			indexed(stores, Instruction.CALL, read);
			indexed(stores, Instruction.SET_GLOBAL, e.getValue());
		}
		inBody.computeIfAbsent(start, k -> new ArrayList<>());
		for (Map.Entry<Integer, List<Place>> e : inBody.entrySet()) {
			byte[] body = bodies.get(e.getKey());
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int copied = 0;
			if (e.getKey() == start) {
				copied = loopEnd(body);
				out.write(body, 0, copied);
				WasmSections.writeRaw(out, stores.toByteArray());
			}
			e.getValue().sort(Comparator.comparingInt(Place::start));
			for (Place place : e.getValue()) {
				out.write(body, copied, place.start() - copied);
				indexed(out, Instruction.GET_GLOBAL, Objects.requireNonNull(globalOf.get(place.number())));
				copied = place.end();
			}
			out.write(body, copied, body.length - copied);
			bodies.set(e.getKey(), out.toByteArray());
		}
		return WasmSections.assemble(sections.stream().map(s -> switch (s.id()) {
			case SEC_GLOBAL -> WasmSections.append(s, globalOf.size(), declarations);
			case SEC_CODE -> code(bodies);
			default -> s;
		}).toList());
	}

	/** The global a {@link #reader} reads, -1 for any other body. */
	private static int arrayRead(byte[] body) {
		if (body[0] != 0 || (body[1] & 0xff) != Instruction.GET_GLOBAL) {
			return -1;
		}
		int[] starts = instructionStarts(body);
		int last = starts.length - 3;
		return (last == 2 || last == 4 && (body[starts[2]] & 0xff) == Instruction.I32_CONST
				&& (body[starts[3]] & 0xff) == Instruction.I32_ADD) && (body[starts[1]] & 0xff) == Instruction.GET_LOCAL
				&& (body[starts[last]] & 0xff) == Instruction.GC_PREFIX
				&& (body[starts[last] + 1] & 0xff) == Instruction.ARRAY_GET ? WasmSections.readU(body, new int[] { 2 })
						: -1;
	}

	/** Whether a global is an array its initializer makes, of no value yet. */
	private static boolean isNewArray(byte[] payload, GlobalEntry global) {
		int[] p = { WasmSections.initializer(payload, global) };
		if ((payload[p[0]++] & 0xff) != Instruction.I32_CONST) {
			return false;
		}
		WasmSections.readS(payload, p);
		return (payload[p[0]] & 0xff) == Instruction.GC_PREFIX
				&& (payload[p[0] + 1] & 0xff) == Instruction.ARRAY_NEW_DEFAULT;
	}

	/** Where the first loop of a body, no frame around it, ends. */
	private static int loopEnd(byte[] body) {
		int[] starts = instructionStarts(body);
		int depth = 0;
		for (int i = 0;; i++) {
			switch (body[starts[i]] & 0xff) {
				case Instruction.BLOCK, Instruction.LOOP, Instruction.IF, Instruction.TRY_TABLE -> depth++;
				case Instruction.END -> {
					if (--depth == 0) {
						return starts[i + 1];
					}
				}
				default -> {
				}
			}
		}
	}

	private static void indexed(ByteArrayOutputStream body, int op, int index) {
		body.write(op);
		WasmSections.writeU(body, index);
	}

	private static void gc(ByteArrayOutputStream body, int op, int type) {
		body.write(Instruction.GC_PREFIX);
		WasmSections.writeU(body, op);
		WasmSections.writeU(body, type);
	}

	private static void i32(ByteArrayOutputStream body, int value) {
		body.write(Instruction.I32_CONST);
		WasmSections.writeS(body, value);
	}

}
