package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

import am.ik.rontolisp.ClosRegistry;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmKeyedCallees;
import am.ik.wasm.WasmLateConstants;
import am.ik.wasm.WasmReferences;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * The cells of the run-time function namespace {@code GLOBAL_FENV}, an alist of
 * {@code (name . value)} bindings a tombstone's nil value retires: one per name a literal
 * reference can read, null while the alist has no binding of the name and the binding
 * once it has ({@code .kb/symbol-runtime-api.md}, "A write through a computed name"). A
 * read is one instruction where it was a walk; a write that makes a binding publishes it
 * to the cell ({@code _fc_publish}), and a later write changes what the binding holds.
 * The alist holds only the names the program wrote.
 *
 * <p>
 * A function that keeps its compiled definition has a named entry, which a call by name
 * goes to in the function's place, of the function's type: the function itself while the
 * cell is null, and {@code _apply} of what the binding holds over the arguments as a call
 * passes them once it is not, through one helper per lambda list shape. A function value
 * keeps calling the function it was made of.
 *
 * <p>
 * A cell is a module global while the bodies are emitted, and stays one at the speed
 * levels: read through an array of cells it took a call a quarter longer ({@code fib 40}
 * on wasmtime 51, 2026-12-28: 1.2 s direct, 1.6 s over globals, 2.0 s over an array). At
 * the size levels the cells of the functions that are values are the elements of one
 * array instead, by the functions' numbers, where that is fewer bytes than a global and a
 * row of {@code _fc_publish} each ({@link #numbered}).
 *
 * <p>
 * The functions sit in one block in front of the program's defuns, which moves only
 * {@code WasmLispCompiler.userFuncBase()}: {@code _fc_restore}, the segments of
 * {@code _fc_publish}, the functions over a number, the shape helpers, the entries.
 */
final class WasmFunctionCells {

	/** The cells of a program with no name a reference reads the namespace for. */
	static final WasmFunctionCells NONE = new WasmFunctionCells(0, Map.of(), List.of(), 0, null);

	/** The compares of one segment of {@code _fc_publish}: a bounded function body. */
	private static final int PUBLISH_SEGMENT_ROWS = 256;

	/**
	 * A lambda list's physical shape.
	 *
	 * @param required the required parameters
	 * @param optionals the physical optionals after them
	 * @param variadic whether a rest list follows
	 */
	private record Shape(int required, int optionals, boolean variadic) {

		int params() {
			return this.required + this.optionals + (this.variadic ? 1 : 0);
		}

		/** Whether a call passes the parameters as they are written. */
		boolean plain() {
			return this.optionals == 0 && !this.variadic;
		}

	}

	/**
	 * A function's named entry.
	 *
	 * @param name the function's name
	 * @param shape its lambda list's shape
	 * @param global its cell
	 */
	private record Entry(String name, Shape shape, int global) {
	}

	/**
	 * What a module whose cells can end as elements holds for it ({@link #numbered}).
	 *
	 * @param array the global of the array, null until the first binding of a function
	 * @param funcref the index of {@code _funcref}
	 * @param dispatch the index of the dispatcher over function values of no argument,
	 * the ones of more behind it
	 * @param undefined the index of {@code _undefined_function}, or -1
	 * @param readType the type of {@code _fc_cell} and {@code _fc_value}
	 * @param callType the type of the first call by number, the others' behind it
	 */
	record Numbering(int array, int funcref, int dispatch, IntSupplier undefined, IntSupplier readType,
			IntSupplier callType) {
	}

	/**
	 * The cells that end as elements of the array.
	 *
	 * @param bodies the bodies the module takes, by function
	 * @param values the instructions that push the function such a cell names, by the
	 * global it was
	 * @param reads the ones that push what it holds
	 * @param sites the calls of an entry that name the function's number, by the entry
	 * @param callers the calls by number, each with the functions it is handed
	 */
	record Numbered(Map<Integer, byte[]> bodies, Map<Integer, byte[]> values, Map<Integer, byte[]> reads,
			Map<Integer, WasmReferences.Call> sites, List<WasmKeyedCallees.ByKey> callers) {
	}

	/**
	 * What the finished module holds of what a cell is read, called and written through.
	 *
	 * @param rows each spelling a run-time name can carry, with its offset, the name's
	 * cell its global
	 * @param targets a function's index, by name
	 * @param funcIds a function's funcId, by name
	 * @param values whether a funcId is a value's the dispatchers have an arm for
	 * @param named the funcId of the function {@code _lookup} answers for the name at an
	 * offset, or -1
	 * @param reached whether a function is reached
	 * @param references the reads and calls of the reached functions
	 * @param numbers the numbers
	 */
	record Finished(Map<Integer, Integer> rows, ToIntFunction<String> targets, ToIntFunction<String> funcIds,
			IntPredicate values, IntUnaryOperator named, IntPredicate reached, WasmReferences.Counts references,
			WasmValueNumbers numbers) {
	}

	private final int functionBase;

	private final Map<String, Integer> globals;

	private final List<Entry> entries;

	private final List<Shape> shapes;

	private final int publishSegments;

	private final @Nullable Numbering numbering;

	/** Whether a cons carries the identity-hash slot: known once bodies are written. */
	private IdentitySlots identityHash = IdentitySlots.NONE;

	private final Map<String, Integer> entryIndices = new LinkedHashMap<>();

	private WasmFunctionCells(int functionBase, Map<String, Integer> globals, List<Entry> entries, int publishSegments,
			@Nullable Numbering numbering) {
		this.functionBase = functionBase;
		this.globals = globals;
		this.entries = entries;
		this.publishSegments = publishSegments;
		this.numbering = numbering;
		this.shapes = new ArrayList<>();
		for (Entry entry : entries) {
			if (!this.shapes.contains(entry.shape())) {
				this.shapes.add(entry.shape());
			}
		}
		int next = shapeBase() + this.shapes.size();
		for (Entry entry : entries) {
			this.entryIndices.put(entry.name(), next++);
		}
	}

	/**
	 * The module's cells.
	 * @param functionBase the index of the block's first function
	 * @param globals each spelling a reference or a write names a cell by, with its
	 * global
	 * @param celled the functions with a compiled definition, in defun order: name ->
	 * {required, optionals, variadic (0 or 1)}
	 * @param numbering what the module holds for cells that are elements; null where all
	 * stay globals
	 * @return the cells
	 */
	static WasmFunctionCells of(int functionBase, Map<String, Integer> globals, Map<String, int[]> celled,
			@Nullable Numbering numbering) {
		if (globals.isEmpty()) {
			return NONE;
		}
		List<Entry> entries = new ArrayList<>();
		celled.forEach((name, shape) -> entries.add(new Entry(name, new Shape(shape[0], shape[1], shape[2] != 0),
				java.util.Objects.requireNonNull(globals.get(name)))));
		int segments = Math.max(1, (globals.size() + PUBLISH_SEGMENT_ROWS - 1) / PUBLISH_SEGMENT_ROWS);
		return new WasmFunctionCells(functionBase, globals, entries, segments, entries.isEmpty() ? null : numbering);
	}

	/**
	 * {@return the functions of the block}
	 */
	int functionCount() {
		return this.globals.isEmpty() ? 0
				: 1 + this.publishSegments + numberedCount() + this.shapes.size() + this.entries.size();
	}

	/**
	 * {@return whether cells can end as elements ({@link #numbered})}
	 */
	boolean canNumber() {
		return this.numbering != null;
	}

	// _fc_cell, _fc_value and a call by number a shape.
	private int numberedCount() {
		return this.numbering == null ? 0 : 2 + this.shapes.size();
	}

	private int readIndex() {
		return this.functionBase + 1 + this.publishSegments;
	}

	private int valueIndex() {
		return readIndex() + 1;
	}

	private int callIndex(Shape shape) {
		return readIndex() + 2 + this.shapes.indexOf(shape);
	}

	/**
	 * {@return the parameters of the functions whose calls by number take the types from
	 * {@code Numbering.callType} on, each behind an environment and in front of a number}
	 */
	List<Integer> callParams() {
		return this.numbering == null ? List.of() : this.shapes.stream().map(Shape::params).toList();
	}

	/**
	 * {@return the spellings a cell is known by, with its global}
	 */
	Map<String, Integer> globals() {
		return this.globals;
	}

	/**
	 * The index of a function's named entry.
	 * @param name the function's name
	 * @return the index, or -1 for a function with none
	 */
	int entryIndex(String name) {
		return this.entryIndices.getOrDefault(name, -1);
	}

	/**
	 * {@return the index of {@code _fc_restore}, or -1 in a module with no cell}
	 */
	int restoreIndex() {
		return this.globals.isEmpty() ? -1 : this.functionBase;
	}

	/**
	 * {@return the index of {@code _fc_publish}, or -1 in a module with no cell}
	 */
	int publishIndex() {
		return this.globals.isEmpty() ? -1 : this.functionBase + 1;
	}

	private int shapeBase() {
		return this.functionBase + 1 + this.publishSegments + numberedCount();
	}

	/**
	 * Hands the type index of each function of the block, in index order, to
	 * {@code type}.
	 * @param type what takes each
	 */
	void forEachType(IntConsumer type) {
		if (this.globals.isEmpty()) {
			return;
		}
		// _fc_restore: (from, length) -> ()
		type.accept(WasmLispCompiler.TYPE_WRITE_STR);
		// each segment of _fc_publish: (off, binding) -> nil
		for (int i = 0; i < this.publishSegments; i++) {
			type.accept(WasmLispCompiler.TYPE_ENV_LOOKUP);
		}
		if (this.numbering != null) {
			type.accept(this.numbering.readType().getAsInt());
			type.accept(this.numbering.readType().getAsInt());
			for (int i = 0; i < this.shapes.size(); i++) {
				type.accept(this.numbering.callType().getAsInt() + i);
			}
		}
		for (Shape shape : this.shapes) {
			type.accept(WasmLispCompiler.TYPE_CALLABLE_BASE + shape.params());
		}
		for (Entry entry : this.entries) {
			type.accept(WasmLispCompiler.TYPE_CALLABLE_BASE + entry.shape().params());
		}
	}

	/**
	 * Hands the body of each function of the block, in index order, to {@code body}.
	 * @param rows each spelling a run-time name can carry, with its offset, the name's
	 * cell its global
	 * @param targets a function's index, by name
	 * @param sentinelGlobal the global of the UNSUPPLIED marker
	 * @param identityHash which objects carry the identity-hash slot
	 * @param body what takes each
	 */
	void forEachBody(Map<Integer, Integer> rows, ToIntFunction<String> targets, int sentinelGlobal,
			IdentitySlots identityHash, java.util.function.Consumer<byte[]> body) {
		if (this.globals.isEmpty()) {
			return;
		}
		this.identityHash = identityHash;
		body.accept(restoreBody());
		List<Map.Entry<Integer, Integer>> pending = new ArrayList<>(rows.entrySet());
		for (int segment = 0; segment < this.publishSegments; segment++) {
			int from = Math.min(segment * PUBLISH_SEGMENT_ROWS, pending.size());
			int to = Math.min(from + PUBLISH_SEGMENT_ROWS, pending.size());
			body.accept(publishBody(pending.subList(from, to),
					segment + 1 < this.publishSegments && to < pending.size() ? publishIndex() + segment + 1 : -1));
		}
		for (int i = 0; i < numberedCount(); i++) {
			body.accept(WasmLispCompiler.UNREACHABLE_BODY);
		}
		for (Shape shape : this.shapes) {
			body.accept(shapeBody(shape, sentinelGlobal, identityHash));
		}
		for (Entry entry : this.entries) {
			body.accept(entryBody(entry, targets.applyAsInt(entry.name())));
		}
	}

	/**
	 * The cells that are fewer bytes as the elements of one array, by the functions'
	 * numbers, than as a global and a row of {@code _fc_publish} each. Such a cell is
	 * written through {@code _lookup}, which answers the number of a name, and a call by
	 * name is a call by number, {@code (env, params..., number)}, one a shape: what the
	 * binding holds over the arguments where the element is not null, else the value of
	 * the number through the dispatchers -- and in the finished module the function
	 * itself, through the table their callees are in
	 * ({@link WasmKeyedCallees#table(byte[], int[], int[], java.util.BitSet, List, int)}).
	 *
	 * <p>
	 * A function that is no value has no number to be found by: its cell stays its
	 * global, as those of a shape few functions have do.
	 * @param module what the module holds
	 * @return the cells, or null where all stay as they are
	 */
	@Nullable Numbered numbered(Finished module) {
		Numbering numbering = this.numbering;
		if (numbering == null || !module.reached().test(numbering.funcref())
				|| !module.reached().test(WasmLispCompiler.FUNC_LOOKUP)) {
			return null;
		}
		Map<Shape, List<Entry>> called = new LinkedHashMap<>();
		List<Entry> numbered = new ArrayList<>();
		int saved = -ARRAY_BYTES;
		for (Shape shape : this.shapes) {
			List<Entry> paying = new ArrayList<>();
			int saving = -callBytes(shape);
			for (Entry entry : this.entries) {
				if (!entry.shape().equals(shape) || !module.values().test(module.funcIds().applyAsInt(entry.name()))) {
					continue;
				}
				boolean reached = module.reached().test(entryIndex(entry.name()));
				int own = saving(entry, reached, module.references());
				if (own <= 0) {
					continue;
				}
				if (reached) {
					paying.add(entry);
					saving += own;
				}
				else {
					numbered.add(entry);
					saved += own;
				}
			}
			if (saving > 0) {
				called.put(shape, paying);
				numbered.addAll(paying);
				saved += saving;
			}
		}
		if (saved < MIN_SAVING) {
			return null;
		}
		Map<Integer, byte[]> bodies = new LinkedHashMap<>();
		Map<Integer, WasmReferences.Call> sites = new LinkedHashMap<>();
		List<WasmKeyedCallees.ByKey> callers = new ArrayList<>();
		called.forEach((shape, entries) -> {
			int call = callIndex(shape);
			bodies.put(call,
					callBody(shape, numbering, shape.plain() && shape.params() <= WasmLispCompiler.MAX_CALLABLE_ARITY
							&& module.reached().test(numbering.dispatch() + shape.params())));
			Map<Integer, Integer> callees = new TreeMap<>();
			for (Entry entry : entries) {
				int funcId = module.funcIds().applyAsInt(entry.name());
				int index = entryIndex(entry.name());
				int calls = module.references().calls(index);
				callees.put(module.numbers().of(funcId), module.targets().applyAsInt(entry.name()));
				bodies.put(index, callingEntryBody(shape, funcId));
				if (siteBytes(calls) < stubBytes(shape, calls)) {
					sites.put(index, new WasmReferences.Call(number(funcId, -1), call));
				}
			}
			callers.add(new WasmKeyedCallees.ByKey(call, callees));
		});
		Map<Integer, byte[]> values = new LinkedHashMap<>();
		Map<Integer, byte[]> reads = new LinkedHashMap<>();
		Map<Integer, Integer> funcIdOf = new LinkedHashMap<>();
		int length = 0;
		for (Entry entry : numbered) {
			int funcId = module.funcIds().applyAsInt(entry.name());
			funcIdOf.put(entry.global(), funcId);
			length = Math.max(length, module.numbers().of(funcId) + 1);
			reads.put(entry.global(), number(funcId, readIndex()));
			if (namesItself(entry)) {
				values.put(entry.global(), number(funcId, valueIndex()));
			}
		}
		bodies.put(readIndex(), readBody(numbering));
		if (numbering.undefined().getAsInt() >= 0) {
			bodies.put(valueIndex(), valueBody(numbering));
		}
		List<Map.Entry<Integer, Integer>> left = new ArrayList<>(module.rows().entrySet());
		left.removeIf(row -> {
			Integer funcId = funcIdOf.get(row.getValue());
			return funcId != null ? module.named().applyAsInt(row.getKey()) == funcId
					: module.references().reads(row.getValue()) == 0;
		});
		for (int segment = 0; segment < this.publishSegments; segment++) {
			int from = Math.min(segment * PUBLISH_SEGMENT_ROWS, left.size());
			int to = Math.min(from + PUBLISH_SEGMENT_ROWS, left.size());
			boolean first = segment == 0;
			bodies.put(publishIndex() + segment,
					first || from < to
							? publishBody(left.subList(from, to), funcIdOf, first, numbering, length,
									to < left.size() ? publishIndex() + segment + 1 : -1)
							: WasmLispCompiler.UNREACHABLE_BODY);
		}
		return new Numbered(bodies, values, reads, sites, callers);
	}

	/**
	 * The array's global, {@code _fc_cell}, {@code _fc_value} and what
	 * {@code _fc_publish} does for it.
	 */
	private static final int ARRAY_BYTES = 120;

	/**
	 * The bytes the array is counted to save to be there: below it the counts are within
	 * what the passes behind this one move them by.
	 */
	private static final int MIN_SAVING = 64;

	/** A cell's global and its row of {@code _fc_publish}. */
	private static final int CELL_BYTES = 20;

	/**
	 * What the references to a function's value are more than calls of {@code _fc_value},
	 * but for the bytes a call is more than one of the run they would be together.
	 */
	private static final int VALUE_BYTES = 36;

	// A shape's call by number, with its type and its read of the table.
	private static int callBytes(Shape shape) {
		return 80 + 7 * shape.params();
	}

	// The bytes a cell is more as a global: with its row, what reads it and what calls
	// its function.
	private int saving(Entry entry, boolean reached, WasmReferences.Counts references) {
		if (references.reads(entry.global()) == 0) {
			// The shake drops the global, and its row with it.
			return 0;
		}
		int values = namesItself(entry) ? references.choices(entry.global()) : 0;
		int reads = references.reads(entry.global()) - 2 * values - (reached ? 2 : 0);
		int saving = CELL_BYTES + (values > 0 ? VALUE_BYTES : 0) - 3 * (values + reads);
		if (reached) {
			int calls = references.calls(entryIndex(entry.name()));
			int params = entry.shape().params();
			saving += (calls == 1 ? 15 : 20 + 4 * params + 3 * calls)
					- Math.min(siteBytes(calls), stubBytes(entry.shape(), calls));
		}
		return saving;
	}

	// Whether an undefined-function names the function by the symbol its binding holds.
	private boolean namesItself(Entry entry) {
		return this.numbering != null && this.numbering.undefined().getAsInt() >= 0
				&& ClosRegistry.setfPlaceOfFunctionName(entry.name()) == null;
	}

	// Calls of an entry that each push the function's number, and calls of one that does.
	private static int siteBytes(int calls) {
		return 6 * calls;
	}

	private static int stubBytes(Shape shape, int calls) {
		return 11 + 2 * shape.params() + 3 * calls;
	}

	// A function's number, and the call of a function over it unless that is -1.
	private static byte[] number(int funcId, int function) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		WasmValueNumbers.write(w, funcId, true);
		if (function >= 0) {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(function);
		}
		return out.toByteArray();
	}

	/** {@code _fc_cell(number)}: the element, null where there is no array. */
	private static byte[] readBody(Numbering numbering) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(numbering.array());
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		element(w, numbering, 0);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * {@code _fc_value(number)}: what a reference to a function's value answers -- the
	 * function of the number while the element is null, else what the binding holds, an
	 * undefined-function for {@code fmakunbound}'s tombstone.
	 */
	private byte[] valueBody(Numbering numbering) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		final int NUMBER = 0, BINDING = 1, VALUE = 2;
		w.write(1);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		get(w, NUMBER);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(readIndex());
		set(w, BINDING);
		get(w, BINDING);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		get(w, NUMBER);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(numbering.funcref());
		w.write(Instruction.END);
		get(w, BINDING);
		consField(w, 1);
		set(w, VALUE);
		get(w, VALUE);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		get(w, BINDING);
		consField(w, 0);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(numbering.undefined().getAsInt());
		w.write(Instruction.END);
		get(w, VALUE);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * A shape's call by number {@code (env, params..., number)}: the shape's helper over
	 * the element's binding, else the function of the number. A call that passes its
	 * parameters as they are written is a call of the dispatcher of their count where the
	 * module has it; another is the helper's over a binding of that function.
	 */
	private byte[] callBody(Shape shape, Numbering numbering, boolean dispatched) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		int number = shape.params() + 1;
		int binding = number + 1;
		w.write(1);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(numbering.array());
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		element(w, numbering, number);
		set(w, binding);
		get(w, binding);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, binding);
		params(w, 1, shape);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(shapeBase() + this.shapes.indexOf(shape));
		w.write(Instruction.END);
		w.write(Instruction.END);
		if (!dispatched) {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		}
		get(w, number);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(numbering.funcref());
		if (!dispatched) {
			WasmEmitHelper.emitNewCons(w, this.identityHash);
		}
		params(w, 1, shape);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(
				dispatched ? numbering.dispatch() + shape.params() : shapeBase() + this.shapes.indexOf(shape));
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/** The named entry of a function with a number: its shape's call over it. */
	private byte[] callingEntryBody(Shape shape, int funcId) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		params(w, 0, shape);
		WasmValueNumbers.write(w, funcId, true);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(callIndex(shape));
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * One segment of {@code _fc_publish(off, binding)} in a module with numbered cells:
	 * the rows of the cells that stayed globals, and the element of the number
	 * {@code _lookup} answers -- of the one its row does for a name that has none there.
	 */
	private static byte[] publishBody(List<Map.Entry<Integer, Integer>> rows, Map<Integer, Integer> funcIds,
			boolean first, Numbering numbering, int length, int next) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		final int OFF = 0, BINDING = 1, NUMBER = 2;
		w.write(1);
		w.write(1);
		w.write(Type.I32);
		if (first) {
			get(w, OFF);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		}
		else {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(-1);
		}
		set(w, NUMBER);
		for (Map.Entry<Integer, Integer> row : rows) {
			Integer funcId = funcIds.get(row.getValue());
			get(w, OFF);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(row.getKey());
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			if (funcId != null) {
				WasmValueNumbers.write(w, funcId, true);
				set(w, NUMBER);
			}
			else {
				get(w, BINDING);
				w.write(Instruction.SET_GLOBAL);
				w.writeUnsignedLeb128(row.getValue());
			}
			w.write(Instruction.END);
		}
		// a function past the array is one whose cell is no element
		get(w, NUMBER);
		WasmLateConstants.writeNumber(w, length);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(numbering.array());
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		WasmLateConstants.writeNumber(w, length);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(numbering.array());
		w.write(Instruction.END);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(numbering.array());
		get(w, NUMBER);
		get(w, BINDING);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.END);
		if (next >= 0) {
			get(w, OFF);
			get(w, BINDING);
			w.write(Instruction.RETURN_CALL);
			w.writeUnsignedLeb128(next);
		}
		else {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		}
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void element(WasmWriter w, Numbering numbering, int number) {
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(numbering.array());
		get(w, number);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	private static void params(WasmWriter w, int from, Shape shape) {
		for (int i = from; i <= shape.params(); i++) {
			get(w, i);
		}
	}

	/**
	 * {@code _fc_restore(from, length)}: the bindings of the names in the {@code length}
	 * bytes of static data from {@code from} on leave the alist and their cells, so the
	 * compiled definitions answer again. Names that lie one behind another need no table
	 * this way, and nothing written ends it at once.
	 */
	private byte[] restoreBody() {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		final int FROM = 0, LENGTH = 1, OFF = 2, NODE = 3, PREVIOUS = 4, NAME = 5;
		w.write(2);
		w.write(1);
		w.write(Type.I32);
		w.write(3);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		set(w, NODE);
		w.write(Instruction.LOOP, 0x40);
		get(w, NODE);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// name = car(car(node))
		get(w, NODE);
		consField(w, 0);
		consField(w, 0);
		set(w, NAME);
		get(w, NAME);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		get(w, NAME);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(OFF);
		get(w, FROM);
		w.write(Instruction.I32_SUB);
		get(w, LENGTH);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, OFF);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(publishIndex());
		w.write(Instruction.DROP);
		// node = cdr(node), which the node before it is linked to
		get(w, NODE);
		consField(w, 1);
		set(w, NODE);
		get(w, PREVIOUS);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		get(w, NODE);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		w.write(Instruction.ELSE);
		get(w, PREVIOUS);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		get(w, NODE);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(2);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, NODE);
		set(w, PREVIOUS);
		get(w, NODE);
		consField(w, 1);
		set(w, NODE);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * One segment of {@code _fc_publish(off, binding)}: the cell of the name at
	 * {@code off}, if it has one, holds the binding. Run only when a binding is made or
	 * dropped, so the rows behind the one that matched run too: a return in each took a
	 * quarter of its bytes.
	 * @param rows the segment's offsets, each with its global
	 * @param next the next segment's index, or -1 at the last
	 */
	private static byte[] publishBody(List<Map.Entry<Integer, Integer>> rows, int next) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		final int OFF = 0, BINDING = 1;
		w.write(0);
		for (Map.Entry<Integer, Integer> row : rows) {
			get(w, OFF);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(row.getKey());
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			get(w, BINDING);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(row.getValue());
			w.write(Instruction.END);
		}
		if (next >= 0) {
			get(w, OFF);
			get(w, BINDING);
			w.write(Instruction.RETURN_CALL);
			w.writeUnsignedLeb128(next);
		}
		else {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		}
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * A shape's helper {@code (binding, params...)}: {@code _apply} of what the binding
	 * holds over the arguments as a call passes them -- the required ones, the optionals
	 * passed (an UNSUPPLIED one ends them) and the rest list. For {@code fmakunbound}'s
	 * tombstone what it applies is the name, which {@code _apply}'s probe reports.
	 */
	private static byte[] shapeBody(Shape shape, int sentinelGlobal, IdentitySlots identityHash) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		final int BINDING = 0;
		int list = shape.params() + 1;
		int function = list + 1;
		w.write(1);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		if (shape.variadic()) {
			get(w, shape.params());
			set(w, list);
		}
		for (int param = shape.required() + shape.optionals(); param >= 1; param--) {
			boolean optional = param > shape.required();
			if (optional) {
				get(w, param);
				w.write(Instruction.GET_GLOBAL);
				w.writeUnsignedLeb128(sentinelGlobal);
				w.write(Instruction.REF_EQ);
				w.write(Instruction.I32_EQZ);
				w.write(Instruction.IF, 0x40);
			}
			get(w, param);
			get(w, list);
			WasmEmitHelper.emitNewCons(w, identityHash);
			set(w, list);
			if (optional) {
				w.write(Instruction.END);
			}
		}
		get(w, BINDING);
		consField(w, 1);
		set(w, function);
		get(w, function);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		get(w, BINDING);
		consField(w, 0);
		set(w, function);
		w.write(Instruction.END);
		get(w, function);
		get(w, list);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * A named entry: the function while its cell is null, else its shape's helper over
	 * the cell's binding.
	 * @param entry the entry
	 * @param target the function's index
	 */
	private byte[] entryBody(Entry entry, int target) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		int params = entry.shape().params();
		w.write(0);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(entry.global());
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		for (int i = 0; i <= params; i++) {
			get(w, i);
		}
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(target);
		w.write(Instruction.END);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(entry.global());
		for (int i = 1; i <= params; i++) {
			get(w, i);
		}
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(shapeBase() + this.shapes.indexOf(entry.shape()));
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void get(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void set(WasmWriter w, int local) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	/** With a cons on the stack as a {@code (ref null eq)}: the field. */
	private static void consField(WasmWriter w, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(field);
	}

}
