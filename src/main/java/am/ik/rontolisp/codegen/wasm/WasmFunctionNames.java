package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * The names of the functions in a module's static data, and the bodies of the two that
 * read them: {@code _lookup} ({@code (i32) -> i32}) answers the number of the function a
 * symbol's name reaches, or -1, and {@code _fun_name} ({@code (i32) -> ()}) prints the
 * function value of a number, {@code #<function NAME>} or {@code #<lambda>}.
 *
 * <p>
 * A module is emitted with rows for each of the two ({@link Emitted}, {@link Rows}). Once
 * the values left are numbered ({@code WasmValueNumbers}) the names left are told in the
 * shape that makes the module least ({@link #least}): the rows, a word a name
 * ({@link Words}), or one list for both where a name is a byte ({@link Runs}).
 */
abstract class WasmFunctionNames {

	/**
	 * A name of a function.
	 *
	 * @param address where the static data holds it
	 * @param length its bytes
	 * @param funcId the function
	 */
	record Name(int address, int length, int funcId) {
	}

	/**
	 * The rows a module is emitted with, of three words each, which are the room the
	 * other shapes have.
	 *
	 * @param foundStart the address of the padding in front of {@code _lookup}'s rows
	 * @param foundBase the address of {@code _lookup}'s rows: a name's address, its
	 * function's number and a word nothing reads
	 * @param found the names a symbol reaches a function by, in the order they answer
	 * @param printedBase the address of {@code _fun_name}'s rows: a number, its name's
	 * address and length
	 * @param printed the names function values print as, by funcId
	 */
	record Emitted(int foundStart, int foundBase, List<Name> found, int printedBase, List<Name> printed) {

		/** The bytes of {@code _fun_name}'s rows, the numbers the funcIds. */
		byte[] printedRows() {
			ByteArrayOutputStream rows = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			this.printed.forEach(name -> rows.writeBytes(printedRow(name, name.funcId())));
			return rows.toByteArray();
		}

		private static byte[] printedRow(Name name, int number) {
			return bytes(number, name.address(), name.length());
		}

		private Span foundRoom() {
			return new Span(this.foundStart, this.foundBase + this.found.size() * ROW_BYTES, false);
		}

		private Span printedRoom() {
			return new Span(this.printedBase, this.printedBase + this.printed.size() * ROW_BYTES, false);
		}

	}

	/**
	 * Bytes of the static data the shake may drop.
	 *
	 * @param start the address of the first
	 * @param end one past the last
	 * @param printed whether {@code _fun_name} reads them; nothing else does
	 */
	record Span(int start, int end, boolean printed) {
	}

	private static final int ROW_BYTES = 12;

	/**
	 * The names, those of the two counted apart, from which on {@link Runs} are the
	 * least: their bodies are some 115 bytes more than those of the other two.
	 */
	private static final int MANY = 48;

	private final WasmValueNumbers numbers;

	private WasmFunctionNames(WasmValueNumbers numbers) {
		this.numbers = numbers;
	}

	/**
	 * The names while a function's number is its funcId.
	 * @param emitted the rows
	 * @return the names
	 */
	static WasmFunctionNames emitted(Emitted emitted) {
		return new Rows(emitted, new BitSet(), emitted.printed(), WasmValueNumbers.FUNC_IDS);
	}

	/**
	 * The names left, once the values left can be numbered.
	 * @param emitted the rows the module is emitted with
	 * @param dead the indices of the names of {@code _lookup}'s rows no symbol can hit
	 * @param printed the names the values left print as, by funcId
	 * @param prints whether {@code _fun_name} can run
	 * @param packing how the module's static data is packed
	 * @param reported the functions a wrong-count report names, whose numbers are the
	 * least to tell apart where they are together
	 * @param numbering numbers the values left, the functions it is given first
	 * @return the names in the shape that makes the module least
	 */
	static WasmFunctionNames least(Emitted emitted, BitSet dead, List<Name> printed, boolean prints, Packing packing,
			Set<Integer> reported, Function<List<Integer>, WasmValueNumbers> numbering) {
		List<Name> found = new ArrayList<>();
		Set<Integer> answered = new HashSet<>();
		for (int row = 0; row < emitted.found().size(); row++) {
			Name name = emitted.found().get(row);
			if (!dead.get(row) && answered.add(name.address())) {
				found.add(name);
			}
		}
		List<Name> read = prints ? printed : List.of();
		@Nullable WasmFunctionNames names = null;
		int count = found.size() + read.size();
		if (count >= MANY) {
			names = Runs.of(emitted, found, read, reported, numbering);
		}
		else if (count > 0 && packing != Packing.BY_BLOCKS) {
			names = Words.of(emitted, found, read, numbering);
		}
		return names != null ? names
				: new Rows(emitted, dead, printed, numbering.apply(printed.stream().map(Name::funcId).toList()));
	}

	/** How a module's static data is packed. */
	enum Packing {

		/** Not at all. */
		NONE,
		/** {@code WasmDataPack}. */
		BY_BYTES,
		/** {@code WasmHuffmanDataPack}, or the other where that is less. */
		BY_BLOCKS

	}

	/** The numbers of the module's functions. */
	final WasmValueNumbers numbers() {
		return this.numbers;
	}

	/** The bytes of the names, by the address they are at. */
	abstract Map<Integer, byte[]> data();

	/**
	 * What the shake may drop of the rows the module was emitted with.
	 * @param longest the longest run of bytes it may: one more stays behind each
	 * @return the bytes
	 */
	final List<Span> droppable(int longest) {
		List<Span> spans = new ArrayList<>();
		for (Span span : droppable()) {
			for (long at = span.start(); at < span.end(); at += longest + 1L) {
				spans.add(new Span((int) at, (int) Math.min(at + longest, span.end()), span.printed()));
			}
		}
		return spans;
	}

	abstract List<Span> droppable();

	/**
	 * Builds {@code _lookup}, whose argument is the address of a symbol's name.
	 * @return the body
	 */
	final byte[] lookupBody() {
		if (!finds()) {
			return WasmEvalRuntimeBuilder.buildLookupStub();
		}
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		emitLookup(w);
		constant(w, -1);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds {@code _fun_name}, which writes the whole tag, so that prin1 and princ
	 * answer a function value alike.
	 * @param st the string table holding the pieces of the tag
	 * @return the body
	 */
	final byte[] funNameBody(WasmLispCompiler.StringTable st) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		if (printed() == 0) {
			w.write(0);
		}
		else {
			emitPrinted(w, st);
		}
		WasmRuntimeBuilder.emitWriteString(w, st.lambdaStr);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** Whether there is a name a symbol reaches a function by. */
	abstract boolean finds();

	/** How many names a function value prints as. */
	abstract int printed();

	// The locals of _lookup, then a return where the name at the address in local 0 is.
	abstract void emitLookup(WasmWriter w);

	// The locals of _fun_name, then a return where the number in local 0 has a name.
	abstract void emitPrinted(WasmWriter w, WasmLispCompiler.StringTable st);

	// Writes the tag of the name whose address and length are pushed, and returns.
	private static void emitTag(WasmWriter w, WasmLispCompiler.StringTable st, Runnable name) {
		WasmRuntimeBuilder.emitWriteString(w, st.funcPrefix);
		name.run();
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR);
		WasmRuntimeBuilder.emitWriteString(w, st.hashTableEnd);
		w.write(Instruction.RETURN);
	}

	// The tag where the number in local 0 is a place in the list of the names printed.
	final void emitTagInPlace(WasmWriter w, WasmLispCompiler.StringTable st, Runnable name) {
		w.write(0);
		emitIfPrinted(w);
		emitTag(w, st, name);
		w.write(Instruction.END);
	}

	final void emitIfPrinted(WasmWriter w) {
		w.write(Instruction.GET_LOCAL, 0);
		constant(w, printed());
		w.write(Instruction.I32_LT_U, Instruction.IF, 0x40);
	}

	// Local 1 over the rows of the bytes up to `end`: `hit` where `test` pushes true.
	private static void emitScan(WasmWriter w, int row, int end, Runnable test, Runnable hit) {
		w.write(1, 1, Type.I32);
		w.write(Instruction.LOOP, 0x40);
		test.run();
		w.write(Instruction.IF, 0x40);
		hit.run();
		w.write(Instruction.END);
		add(w, 1, row);
		w.write(Instruction.TEE_LOCAL, 1);
		constant(w, end);
		w.write(Instruction.I32_LT_U, Instruction.BR_IF, 0, Instruction.END);
	}

	private static void constant(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	// Pushes a local and a constant's sum.
	private static void add(WasmWriter w, int local, int value) {
		w.write(Instruction.GET_LOCAL, local);
		constant(w, value);
		w.write(Instruction.I32_ADD);
	}

	// Pushes what stands behind `address` by as much as a local holds.
	private static void load(WasmWriter w, int local, int instruction, int address) {
		w.write(Instruction.GET_LOCAL, local, instruction, 0);
		w.writeUnsignedLeb128(address);
	}

	private static void put(ByteArrayOutputStream out, int bytes, int value) {
		for (int i = 0; i < bytes; i++) {
			out.write(value >> 8 * i);
		}
	}

	private static byte[] bytes(int... words) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		for (int word : words) {
			put(out, 4, word);
		}
		return out.toByteArray();
	}

	/**
	 * The rows the module was emitted with, those no symbol can hit and those of no value
	 * left out: where the static data is packed by blocks and the names are few. There
	 * the rows are some 5 bytes each, and other bytes in their place are as likely to be
	 * 40 more as 40 less ({@code .kb/optimize-dead-code-elimination.md}, "The numbers of
	 * the function values").
	 */
	private static final class Rows extends WasmFunctionNames {

		private final Emitted emitted;

		private final BitSet dead;

		private final List<Name> printed;

		Rows(Emitted emitted, BitSet dead, List<Name> printed, WasmValueNumbers numbers) {
			super(numbers);
			this.emitted = emitted;
			this.dead = dead;
			this.printed = printed.stream().sorted(Comparator.comparingInt(name -> numbers.of(name.funcId()))).toList();
		}

		@Override
		Map<Integer, byte[]> data() {
			Map<Integer, byte[]> data = new HashMap<>();
			for (int row = 0; row < this.emitted.found().size(); row++) {
				data.put(this.emitted.foundBase() + row * ROW_BYTES + 4,
						bytes(numbers().of(this.emitted.found().get(row).funcId())));
			}
			for (int row = 0; row < this.printed.size(); row++) {
				Name name = this.printed.get(row);
				data.put(this.emitted.printedBase() + row * ROW_BYTES,
						Emitted.printedRow(name, numbers().of(name.funcId())));
			}
			return data;
		}

		@Override
		List<Span> droppable() {
			List<Span> spans = new ArrayList<>();
			this.dead.stream().forEach(row -> {
				int start = this.emitted.foundBase() + row * ROW_BYTES;
				spans.add(new Span(row == 0 ? this.emitted.foundStart() : start, start + ROW_BYTES, false));
			});
			Span rows = this.emitted.printedRoom();
			int end = rows.start() + this.printed.size() * ROW_BYTES;
			spans.add(new Span(rows.start(), end, true));
			spans.add(new Span(end, rows.end(), false));
			return spans;
		}

		@Override
		boolean finds() {
			return this.dead.cardinality() < this.emitted.found().size();
		}

		@Override
		int printed() {
			return this.printed.size();
		}

		@Override
		void emitLookup(WasmWriter w) {
			emitScan(w, ROW_BYTES, this.emitted.found().size() * ROW_BYTES, () -> {
				load(w, 1, Instruction.I32_LOAD, this.emitted.foundBase());
				w.write(Instruction.GET_LOCAL, 0, Instruction.I32_EQ);
			}, () -> {
				load(w, 1, Instruction.I32_LOAD, this.emitted.foundBase() + 4);
				w.write(Instruction.RETURN);
			});
		}

		@Override
		void emitPrinted(WasmWriter w, WasmLispCompiler.StringTable st) {
			int rows = this.emitted.printedBase();
			if (numbers().of(this.printed.getLast().funcId()) == this.printed.size() - 1) {
				emitTagInPlace(w, st, () -> {
					w.write(Instruction.GET_LOCAL, 0);
					constant(w, ROW_BYTES);
					w.write(Instruction.I32_MUL, Instruction.TEE_LOCAL, 0, Instruction.I32_LOAD, 0);
					w.writeUnsignedLeb128(rows + 4);
					load(w, 0, Instruction.I32_LOAD, rows + 8);
				});
				return;
			}
			emitScan(w, ROW_BYTES, this.printed.size() * ROW_BYTES, () -> {
				load(w, 1, Instruction.I32_LOAD, rows);
				w.write(Instruction.GET_LOCAL, 0, Instruction.I32_EQ);
			}, () -> emitTag(w, st, () -> {
				load(w, 1, Instruction.I32_LOAD, rows + 4);
				load(w, 1, Instruction.I32_LOAD, rows + 8);
			}));
		}

	}

	/**
	 * A table in the greater of the rooms of the rows, the functions it names numbered
	 * first.
	 */
	private abstract static class Table extends WasmFunctionNames {

		private final Emitted emitted;

		private byte[] table = {};

		Table(Emitted emitted, WasmValueNumbers numbers) {
			super(numbers);
			this.emitted = emitted;
		}

		private Span room() {
			Span found = this.emitted.foundRoom();
			Span printed = this.emitted.printedRoom();
			return found.end() - found.start() >= printed.end() - printed.start() ? found : printed;
		}

		final int base() {
			return room().start();
		}

		// Whether the table has room for the bytes.
		final boolean holds(byte[] table) {
			this.table = table;
			return table.length <= room().end() - base();
		}

		@Override
		final Map<Integer, byte[]> data() {
			return Map.of(base(), this.table);
		}

		// The bytes at the start of the table which `_fun_name` alone reads.
		abstract int printedBytes();

		final int tableBytes() {
			return this.table.length;
		}

		@Override
		final List<Span> droppable() {
			Span room = room();
			return List.of(new Span(base(), base() + printedBytes(), true),
					new Span(base() + tableBytes(), room.end(), false),
					room.equals(this.emitted.foundRoom()) ? this.emitted.printedRoom() : this.emitted.foundRoom());
		}

	}

	/**
	 * A word a name for each of the two, which holds its address and, in the low byte,
	 * what that one answers by it: the length of the name at a function's number, or the
	 * number of a function a symbol reaches.
	 */
	private static final class Words extends Table {

		private final List<Name> found;

		private final List<Name> printed;

		private Words(Emitted emitted, List<Name> found, List<Name> printed, WasmValueNumbers numbers) {
			super(emitted, numbers);
			this.found = found;
			this.printed = printed;
		}

		static @Nullable WasmFunctionNames of(Emitted emitted, List<Name> found, List<Name> printed,
				Function<List<Integer>, WasmValueNumbers> numbering) {
			List<Integer> first = new ArrayList<>(printed.stream().map(Name::funcId).toList());
			first.addAll(found.stream().map(Name::funcId).toList());
			Words words = new Words(emitted, found, printed, numbering.apply(first));
			return words.fit() ? words : null;
		}

		private boolean fit() {
			int[] words = new int[this.printed.size() + this.found.size()];
			boolean fits = true;
			for (int i = 0; i < words.length; i++) {
				boolean prints = i < this.printed.size();
				Name name = prints ? this.printed.get(i) : this.found.get(i - this.printed.size());
				int number = numbers().of(name.funcId());
				int low = prints ? name.length() : number;
				fits &= low < 1 << 8 && name.address() < 1 << 24 && (!prints || number == i);
				words[i] = name.address() << 8 | low;
			}
			return fits && holds(bytes(words));
		}

		@Override
		int printedBytes() {
			return this.printed.size() * 4;
		}

		@Override
		boolean finds() {
			return !this.found.isEmpty();
		}

		@Override
		int printed() {
			return this.printed.size();
		}

		@Override
		void emitLookup(WasmWriter w) {
			int words = base() + printedBytes();
			emitScan(w, 4, this.found.size() * 4, () -> {
				load(w, 1, Instruction.I32_LOAD, words);
				constant(w, 8);
				w.write(Instruction.I32_SHR_U, Instruction.GET_LOCAL, 0, Instruction.I32_EQ);
			}, () -> {
				load(w, 1, Instruction.I32_LOAD8_U, words);
				w.write(Instruction.RETURN);
			});
		}

		@Override
		void emitPrinted(WasmWriter w, WasmLispCompiler.StringTable st) {
			emitTagInPlace(w, st, () -> {
				w.write(Instruction.GET_LOCAL, 0);
				constant(w, 2);
				w.write(Instruction.I32_SHL, Instruction.I32_LOAD, 0);
				w.writeUnsignedLeb128(base());
				w.write(Instruction.TEE_LOCAL, 0);
				constant(w, 8);
				w.write(Instruction.I32_SHR_U, Instruction.GET_LOCAL, 0);
				constant(w, 255);
				w.write(Instruction.I32_AND);
			});
		}

	}

	/**
	 * One list for both, in the order the names lie in: a byte a name, its length, which
	 * starts where the one before it ends. A zero byte and three more are the bytes to
	 * skip in front of the next, up or down.
	 *
	 * <p>
	 * A name's place in the list is its function's number, but for the further names of a
	 * function ({@code PKG:NAME} of {@code PKG::NAME}) and those of one that prints as
	 * none: they are the last, and two bytes each in front of the list hold how much more
	 * the function's number is than the one before. The first names are those no symbol
	 * reaches their functions by, where {@code _lookup} starts behind: of a function
	 * redefined, or a built-in a dispatcher shadows, whose name is another function's.
	 */
	private static final class Runs extends Table {

		// How many are printed alone, and how many stand at their functions' numbers.
		private final int alone;

		private final int placed;

		private final List<Name> names;

		private final boolean prints;

		// Of the names behind the ones printed alone: where the list goes on, and the
		// address the last one ends at.
		private int restAt;

		private int restFrom;

		private int size;

		private Runs(Emitted emitted, List<Name> names, int alone, int placed, boolean prints,
				WasmValueNumbers numbers) {
			super(emitted, numbers);
			this.names = names;
			this.alone = alone;
			this.placed = placed;
			this.prints = prints;
		}

		static @Nullable WasmFunctionNames of(Emitted emitted, List<Name> found, List<Name> printed,
				Set<Integer> reported, Function<List<Integer>, WasmValueNumbers> numbering) {
			Map<Integer, Name> placed = new HashMap<>();
			printed.forEach(name -> placed.put(name.funcId(), name));
			if (printed.isEmpty()) {
				found.forEach(name -> placed.putIfAbsent(name.funcId(), name));
			}
			List<Name> shared = new ArrayList<>();
			List<Name> further = new ArrayList<>();
			for (Name name : found) {
				Name own = placed.get(name.funcId());
				(own != null && own.address() == name.address() ? shared : further).add(name);
			}
			Set<Integer> reached = new HashSet<>(shared.stream().map(Name::funcId).toList());
			List<Name> names = new ArrayList<>(
					printed.stream().filter(name -> !reached.contains(name.funcId())).toList());
			int alone = names.size();
			Comparator<Name> byAddress = Comparator.comparingInt(Name::address);
			names.sort(byAddress);
			shared
				.sort(Comparator.comparing((Name name) -> !reported.contains(name.funcId())).thenComparing(byAddress));
			further.sort(byAddress);
			names.addAll(shared);
			int own = names.size();
			names.addAll(further);
			Runs runs = new Runs(emitted, names, alone, own, !printed.isEmpty(),
					numbering.apply(names.stream().map(Name::funcId).toList()));
			return runs.fit() ? runs : null;
		}

		private boolean fit() {
			ByteArrayOutputStream steps = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			ByteArrayOutputStream list = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			boolean fits = true;
			int end = 0;
			int before = this.placed - 1;
			for (int i = 0; i < this.names.size(); i++) {
				Name name = this.names.get(i);
				if (i == this.alone) {
					this.restAt = list.size();
					this.restFrom = end;
				}
				for (int gap = name.address() - end; gap != 0;) {
					int part = Math.clamp(gap, -(1 << 23), (1 << 23) - 1);
					put(list, 1, 0);
					put(list, 3, part);
					gap -= part;
				}
				put(list, 1, name.length());
				end = name.address() + name.length();
				int number = numbers().of(name.funcId());
				if (i < this.placed) {
					fits &= number == i;
				}
				else {
					fits &= number - before == (short) (number - before);
					put(steps, 2, number - before);
					before = number;
				}
				fits &= name.length() > 0 && name.length() < 1 << 8;
			}
			this.size = list.size();
			steps.writeBytes(list.toByteArray());
			// the steps are read by a name's place, the placed ones counted in
			return fits && holds(steps.toByteArray()) && base() >= this.placed * 2;
		}

		@Override
		int printedBytes() {
			return finds() ? 0 : tableBytes();
		}

		@Override
		boolean finds() {
			return this.names.size() > this.alone;
		}

		@Override
		int printed() {
			return this.prints ? this.placed : 0;
		}

		// Over the list: `sum` takes each byte skipped and each name's by `operation`,
		// `at`
		// is the place in it and `length` a name's, where `name` is emitted. What pushes
		// the place behind comes last.
		private void emitWalk(WasmWriter w, int sum, int operation, int at, int length, Runnable name) {
			int list = base() + (this.names.size() - this.placed) * 2;
			w.write(Instruction.LOOP, 0x40, Instruction.GET_LOCAL, sum);
			load(w, at, Instruction.I32_LOAD8_U, list);
			w.write(Instruction.TEE_LOCAL, length, Instruction.IF, Type.I32);
			name.run();
			w.write(Instruction.GET_LOCAL, length, Instruction.ELSE);
			load(w, at, Instruction.I32_LOAD, list);
			constant(w, 8);
			w.write(Instruction.I32_SHR_S);
			add(w, at, 3);
			w.write(Instruction.SET_LOCAL, at, Instruction.END, operation, Instruction.SET_LOCAL, sum);
			add(w, at, 1);
		}

		@Override
		void emitLookup(WasmWriter w) {
			int address = 0;
			int at = 1;
			int length = 2;
			int place = 3;
			w.write(1, 3, Type.I32);
			if (this.alone > 0) {
				add(w, address, -this.restFrom);
				w.write(Instruction.SET_LOCAL, address);
				constant(w, this.restAt);
				w.write(Instruction.SET_LOCAL, at);
				constant(w, this.alone);
				w.write(Instruction.SET_LOCAL, place);
			}
			emitWalk(w, address, Instruction.I32_SUB, at, length, () -> {
				w.write(Instruction.GET_LOCAL, address, Instruction.I32_EQZ, Instruction.IF, 0x40);
				if (this.placed < this.names.size()) {
					// the steps down to the names at their numbers, in the local that is
					// 0
					w.write(Instruction.LOOP, 0x40, Instruction.GET_LOCAL, place);
					constant(w, this.placed);
					w.write(Instruction.I32_GE_S, Instruction.IF, 0x40, Instruction.GET_LOCAL, address);
					w.write(Instruction.GET_LOCAL, place);
					constant(w, 1);
					w.write(Instruction.I32_SHL, Instruction.I32_LOAD16_S, 0);
					w.writeUnsignedLeb128(base() - this.placed * 2);
					w.write(Instruction.I32_ADD, Instruction.SET_LOCAL, address);
					add(w, place, -1);
					w.write(Instruction.SET_LOCAL, place, Instruction.BR, 1, Instruction.END, Instruction.END);
				}
				w.write(Instruction.GET_LOCAL, address, Instruction.GET_LOCAL, place, Instruction.I32_ADD);
				w.write(Instruction.RETURN, Instruction.END);
				add(w, place, 1);
				w.write(Instruction.SET_LOCAL, place);
			});
			w.write(Instruction.TEE_LOCAL, at);
			constant(w, this.size);
			w.write(Instruction.I32_LT_U, Instruction.BR_IF, 0, Instruction.END);
		}

		@Override
		void emitPrinted(WasmWriter w, WasmLispCompiler.StringTable st) {
			int number = 0;
			int at = 1;
			int length = 2;
			int address = 3;
			w.write(1, 3, Type.I32);
			emitIfPrinted(w);
			emitWalk(w, address, Instruction.I32_ADD, at, length, () -> {
				w.write(Instruction.GET_LOCAL, number, Instruction.I32_EQZ, Instruction.IF, 0x40);
				emitTag(w, st, () -> w.write(Instruction.GET_LOCAL, address, Instruction.GET_LOCAL, length));
				w.write(Instruction.END);
				add(w, number, -1);
				w.write(Instruction.SET_LOCAL, number);
			});
			w.write(Instruction.SET_LOCAL, at, Instruction.BR, 0, Instruction.END, Instruction.END);
		}

	}

}
