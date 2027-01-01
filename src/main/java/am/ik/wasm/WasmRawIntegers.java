package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmLocalFlow.Ints;
import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.GlobalEntry;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * An integer handed on as the {@code i64} it is. A body has its integers in {@code i64}
 * locals and hands one to another function, to a frame's end or to a local of references
 * in an {@code eqref}: an {@code i31}, or an object of one {@code i64} the {@code boxer}
 * makes of a number past that. What takes it mostly reads the number of it first thing.
 * Here the places between the two -- the parameters, what a function answers, the locals
 * and what a frame leaves -- are {@code i64} where the module is smaller for it: a box no
 * place takes goes, and so does a read of one.
 *
 * <p>
 * A place is one only where it holds an integer whatever runs. Every value it takes is
 * one the code shows to be: boxed where it stands, an {@code i31}, or read of a place
 * that holds integers. Or the value is read as an integer before anything else can
 * happen, with a trap where it is none ({@link WasmBoxedReads}): a local's in the next
 * instruction, a parameter's by what its function does first on every path, with no call,
 * return or throw in front of it, a function's answer by each of its callers. There the
 * read stands in front of the place instead of behind it. So a function something but a
 * call names, and a local some path reads before it writes it, keep their types.
 *
 * <p>
 * Which places change is a minimum cut. A place that takes boxed numbers, or that
 * integers are read of, pays for these while it holds a reference; one that takes
 * references, or that something else reads, would pay for the others holding a number;
 * two of which one's value goes to the other pay where they differ. A number read with a
 * trap past a signed field is checked against it where the place does not show it to be
 * within.
 *
 * <p>
 * No body takes another path for it and no value is another: two boxes of one number are
 * one to a program, which the caller vouches for. What goes is a box and its read, and
 * what is added is one of the two where the cut puts it. A pass over a shaken module, in
 * front of {@link WasmBoxedReads}, whose sites it takes and leaves; it renumbers no
 * function.
 */
public final class WasmRawIntegers {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int GC = Instruction.GC_PREFIX;

	private static final int I64_NE = 0x52;

	private static final int I64_EXTEND_I32_S = 0xAC;

	/** The bits of an {@code i31}. */
	private static final int I31_BITS = 31;

	/** What a shift by this much out and back keeps of an {@code i64}: an {@code i31}. */
	private static final int I31_SHIFT = Long.SIZE - I31_BITS;

	/** The bytes of a read of an integer, behind the instruction that has its box. */
	private static final int READ = 18;

	/**
	 * The bytes of a read of an {@code i31}: the cast, its number, and the number wide.
	 */
	private static final int READ_I31 = 6;

	/** The bytes of a box, behind the instruction that has the number. */
	private static final int BOX = 22;

	/** The bytes of a box made by a call, and of one of a number an {@code i31} holds. */
	private static final int BOX_SHORT = 3;

	/** The bytes the test of a number for an {@code i31} has more than a reference's. */
	private static final int TEST = 11;

	/** The bytes of a trap on a number past a signed field, and past an {@code i31}. */
	private static final int TRAP = 10;

	private static final int TRAP_I31 = 17;

	/** The bytes of a store or a load of a local. */
	private static final int SPILL = 2;

	/** The fewest bytes a second body of a function is to save. */
	private static final int MIN_SPLIT = 32;

	/** The fewest bytes a change of a function's type is to save. */
	private static final int MIN_SAVING = 8;

	/** More than any module has. */
	private static final long NEVER = 1L << 40;

	/** What is known of a value on the operand stack. */
	private enum Kind {

		/** A reference to anything. */
		REFERENCE,

		/** Such a one with others above it where it is made. */
		BURIED,

		/**
		 * What a place holds that was just read, written or left by a call or a frame.
		 */
		PLACE,

		/** An integer boxed where it stands. */
		BOXED,

		/** An {@code i31} of a constant. */
		CONSTANT,

		/** An {@code i31} of an {@code i32}. */
		SMALL,

		/** A number. */
		NUMBER

	}

	/**
	 * A value on the operand stack.
	 *
	 * @param kind what is known of it
	 * @param from the first of the instructions that box it
	 * @param at the instruction that leaves it on the stack
	 * @param place the place it is read of, for a number the local of {@code i64}; -1 for
	 * none
	 * @param width the bits of a signed field that holds its number, where no place tells
	 * @param number a constant's number
	 */
	private record Value(Kind kind, int from, int at, int place, int width, long number) {

		static Value of(Kind kind, int at) {
			return new Value(kind, at, at, -1, Long.SIZE, 0);
		}

		static Value of(int place, int at) {
			return new Value(Kind.PLACE, at, at, place, Long.SIZE, 0);
		}

		static Value number(int at, int width) {
			return new Value(Kind.NUMBER, at, at, -1, width, 0);
		}

	}

	/**
	 * A value a place takes.
	 *
	 * @param at the instruction that hands it over, -1 for none of its own
	 * @param asked the bits of the integer the next instruction reads of the place, 0
	 * where it reads none
	 * @param calm whether an integer is read of the value where the place asks for one,
	 * and nothing but a trap can keep a path from there, or be seen of one, since the
	 * value was made
	 * @param above how many values are above it where it is taken and can be read as an
	 * integer right there: by a call, by the end of the function, by a local the next
	 * instruction reads. -1 where it cannot
	 */
	private record Taken(int at, int place, Value value, int asked, boolean calm, int above) {
	}

	/**
	 * An integer read of a place.
	 *
	 * @param width the bits of the signed field it traps past
	 * @param leaves whether it goes elsewhere for what is no integer, and traps on
	 * nothing
	 * @param calm whether nothing but a trap can keep a path from it, or be seen of one,
	 * since the value was made
	 */
	private record Read(int place, int width, boolean leaves, boolean calm) {
	}

	/** What one body does with the places. */
	private static final class Facts {

		final List<Taken> taken = new ArrayList<>();

		final List<Read> reads = new ArrayList<>();

		/** The places a value of which goes where only a reference can. */
		final List<Integer> references = new ArrayList<>();

		/** The places a value of which is asked whether an {@code i31} holds it. */
		final List<Integer> tested = new ArrayList<>();

		/** The places a value of which nothing reads. */
		final List<Integer> dropped = new ArrayList<>();

		/** The places that stay as they are. */
		final List<Integer> pinned = new ArrayList<>();

		/** The functions whose answer a tail call makes the body's own. */
		final List<Integer> tails = new ArrayList<>();

		/** Those of them called where a handler of the body would catch a throw. */
		final List<Integer> handled = new ArrayList<>();

		/** The parameters each call passes on as they came, by the instruction. */
		final Map<Integer, int[]> passes = new HashMap<>();

		/** The instructions that load a parameter to read it as an integer. */
		final BitSet asks = new BitSet();

		/** The instructions but direct calls that do what is seen past a trap. */
		final BitSet acts = new BitSet();

	}

	private final List<Section> sections;

	private final TypeSection types;

	private final int[] functionTypes;

	private final List<byte[]> entries;

	private final List<GlobalType> globals;

	private final int imported;

	private final int boxer;

	/** The type of the object the boxer makes. */
	private final int box;

	private final @Nullable Body[] bodies;

	/** The number an immutable global's {@code i31} holds. */
	private final Map<Integer, Long> constants = new HashMap<>();

	/**
	 * A function's first place: its parameters and locals, then what it answers, then
	 * what each of its frames leaves. The count of all last.
	 */
	private final int[] base;

	/** The place of what each function answers. */
	private final int[] answers;

	/** The functions something but a call names, or that no walk reads. */
	private final BitSet named = new BitSet();

	/** The places that hold an {@code i64} already. */
	private final BitSet numbers = new BitSet();

	/** The places that stay as they are. */
	private final BitSet pinned = new BitSet();

	/** Those of them that take what no walk tells. */
	private final BitSet unknown = new BitSet();

	/** The places that are to hold an {@code i64}. */
	private final BitSet raw = new BitSet();

	/** The bits of a signed field each place's numbers are within. */
	private int[] widths = {};

	/** The bits asked of what a place that nothing shows to hold integers takes. */
	private int[] asked = {};

	/** The places that hold integers whatever runs. */
	private final BitSet integers = new BitSet();

	/** What each body does with the places, {@code null} until it is asked. */
	private final @Nullable Facts[] facts;

	/**
	 * What of a body the places are numbered and named by.
	 *
	 * @param locals how many locals it has, its parameters excluded
	 * @param openers the instructions that open its frames
	 * @param called the functions it calls, each as often as it does
	 * @param named the functions it names otherwise
	 */
	private record Shape(int locals, int[] openers, int[] called, int[] named) {

		static Shape of(Body body) {
			Ints openers = new Ints();
			Ints called = new Ints();
			Ints named = new Ints();
			for (int i = 0; i < body.code().size(); i++) {
				Instr in = body.code().get(i);
				if (in.isOpener()) {
					openers.add(i);
				}
				else if (isCall(in)) {
					called.add((int) in.a);
				}
				else if (in.op == Instruction.REF_FUNC) {
					named.add((int) in.a);
				}
			}
			return new Shape(body.locals().size(), openers.toArray(), called.toArray(), named.toArray());
		}

	}

	/** The bodies' shapes, {@code null} for one the decoder refuses. */
	private final @Nullable Shape[] shapes;

	/** What {@link Walk#trapReads} counted in each body, {@code null} until it does. */
	private final int[] @Nullable [] trapReads;

	private WasmRawIntegers(List<Section> sections, TypeSection types, List<byte[]> entries, int boxer, int box,
			@Nullable WasmRawIntegers from, BitSet changed) {
		this.sections = sections;
		this.types = types;
		this.functionTypes = WasmSections.functionTypes(sections);
		this.entries = entries;
		this.globals = WasmCodeModel.globalTypes(sections);
		this.imported = this.functionTypes.length - entries.size();
		this.boxer = boxer;
		this.box = box;
		this.bodies = new Body[entries.size()];
		this.facts = new Facts[entries.size()];
		this.shapes = new Shape[entries.size()];
		this.trapReads = new int[entries.size()][];
		WasmParallel.forEach(entries.size(), WasmParallel.threads(), d -> {
			if (from != null && d < from.bodies.length && !changed.get(d)) {
				this.bodies[d] = from.bodies[d];
				this.shapes[d] = from.shapes[d];
				this.facts[d] = from.facts[d];
				this.trapReads[d] = from.trapReads[d];
				return;
			}
			@Nullable Body body = WasmCodeModel.tryDecode(entries.get(d), types);
			this.bodies[d] = body;
			this.shapes[d] = body == null ? null : Shape.of(body);
		});
		this.base = new int[this.functionTypes.length + 1];
		this.answers = new int[this.functionTypes.length];
		for (int f = 0; f < this.functionTypes.length; f++) {
			@Nullable Shape shape = f < this.imported ? null : this.shapes[f - this.imported];
			this.answers[f] = this.base[f] + type(f).params().size() + (shape == null ? 0 : shape.locals());
			this.base[f + 1] = this.answers[f] + 1 + (shape == null ? 0 : shape.openers().length);
		}
	}

	/**
	 * Hands integers on as numbers where the module is smaller for it.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param boxer the function {@code (i64) -> eqref} that boxes a number, an
	 * {@code i31} where it fits one and an object of one field, the number, where not;
	 * the caller vouches that the program tells no two such objects of one number apart.
	 * With one of another body, or -1, nothing changes
	 * @return the module; the input itself when no place changes
	 */
	public static byte[] rewrite(byte[] module, int boxer) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null || WasmSections.find(sections, SEC_FUNCTION) == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int imported = WasmSections.importedFunctionCount(module);
		int box = boxer < imported ? -1 : WasmValuesOnce.box(entries.get(boxer - imported), types);
		if (box < 0) {
			return module;
		}
		WasmRawIntegers pass = new WasmRawIntegers(sections, types, entries, boxer, box, null, new BitSet());
		if (!pass.pin()) {
			return module;
		}
		pass.choose();
		byte[] written = pass.raw.isEmpty() ? module : pass.write();
		@Nullable WasmRawIntegers split = pass.split();
		if (split != null && split.pin()) {
			split.choose();
			byte[] shorter = split.write();
			return shorter.length < written.length ? shorter : written;
		}
		return written;
	}

	private FuncType type(int function) {
		return this.types.func(this.functionTypes[function]);
	}

	private static boolean isReference(ValType type) {
		return type.isRef() && type.nullable() && type.heap() == WasmCodeModel.HEAP_EQ;
	}

	private static boolean isNumber(ValType type) {
		return type.code() == ValType.I64.code();
	}

	// Pins the places that are no references and the types of the functions something but
	// a call names, and reads the constants the globals hold. False for a module with a
	// table, which the passes in front of this one make none of.
	private boolean pin() {
		BitSet named = this.named;
		named.set(0, this.imported);
		named.set(this.boxer);
		for (int f : WasmSections.exportedFunctions(WasmSections.find(this.sections, SEC_EXPORT))) {
			named.set(f);
		}
		@Nullable Section start = WasmSections.find(this.sections, SEC_START);
		if (start != null) {
			named.set(WasmSections.readU(start.payload(), new int[] { 0 }));
		}
		if (WasmSections.find(this.sections, SEC_TABLE) != null) {
			return false;
		}
		@Nullable Section elements = WasmSections.find(this.sections, SEC_ELEMENT);
		if (elements != null) {
			@Nullable List<ElementSegment> segments = WasmSections.parseElements(elements.payload());
			if (segments == null) {
				return false;
			}
			segments.forEach(segment -> Arrays.stream(segment.funcs()).forEach(named::set));
		}
		@Nullable Section globalSec = WasmSections.find(this.sections, SEC_GLOBAL);
		if (globalSec != null) {
			byte[] payload = globalSec.payload();
			for (Ref ref : WasmSections.scanGlobalSection(payload)) {
				if (ref.kind() == RefKind.FUNC) {
					named.set(ref.index());
				}
			}
			List<GlobalEntry> defined = WasmSections.scanGlobalEntries(payload);
			int first = this.globals.size() - defined.size();
			for (int g = 0; g < defined.size(); g++) {
				if (this.globals.get(first + g).mutable()) {
					continue;
				}
				List<Instr> value = WasmCodeModel.decodeConstExpr(payload,
						new int[] { WasmSections.initializer(payload, defined.get(g)) }, this.types);
				if (value.size() == 3 && value.get(0).op == Instruction.I32_CONST
						&& gc(value.get(1), Instruction.I31_REF_NEW)) {
					this.constants.put(first + g, small(value.get(0).a));
				}
			}
		}
		for (int d = 0; d < this.entries.size(); d++) {
			@Nullable Shape shape = this.bodies[d] == null ? null : this.shapes[d];
			if (shape != null) {
				for (int f : shape.named()) {
					named.set(f);
				}
				continue;
			}
			// one that is not read: the functions it calls too
			for (Ref ref : WasmSections.scanFinishedBody(this.entries.get(d))) {
				if (ref.kind() == RefKind.FUNC) {
					named.set(ref.index());
				}
			}
			named.set(this.imported + d);
		}
		for (int f = 0; f < this.functionTypes.length; f++) {
			pin(f);
		}
		return true;
	}

	private void pin(int function) {
		int first = this.base[function];
		int answer = this.answers[function];
		List<ValType> locals = locals(function);
		for (int x = 0; x < locals.size(); x++) {
			type(first + x, locals.get(x));
		}
		List<ValType> results = type(function).results();
		if (results.size() == 1) {
			type(answer, results.get(0));
		}
		else {
			this.pinned.set(answer);
		}
		if (this.named.get(function)) {
			// its own locals and frames are nobody else's
			this.pinned.set(first, first + type(function).params().size());
			this.pinned.set(answer);
		}
		@Nullable Body body = function < this.imported ? null : this.bodies[function - this.imported];
		if (body == null) {
			return;
		}
		int frame = answer;
		for (int opener : Objects.requireNonNull(this.shapes[function - this.imported]).openers()) {
			frame++;
			BlockType leaves = Objects.requireNonNull(body.code().get(opener).blockType);
			if (leaves.results().size() == 1) {
				type(frame, leaves.results().get(0));
			}
			if (leaves.results().size() != 1 || !leaves.params().isEmpty()) {
				this.pinned.set(frame);
			}
		}
	}

	private void type(int place, ValType type) {
		if (isNumber(type)) {
			this.numbers.set(place);
			this.pinned.set(place);
		}
		else if (!isReference(type)) {
			this.pinned.set(place);
		}
	}

	private List<ValType> locals(int function) {
		List<ValType> locals = new ArrayList<>(type(function).params());
		if (function >= this.imported) {
			@Nullable Body body = this.bodies[function - this.imported];
			if (body != null) {
				locals.addAll(body.locals());
			}
		}
		return locals;
	}

	private static boolean gc(Instr in, int sub) {
		return in.op == GC && in.sub == sub;
	}

	private static boolean gc(Instr in, int sub, int heap) {
		return in.op == GC && in.sub == sub && in.a == heap;
	}

	private static boolean isCall(Instr in) {
		return in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL;
	}

	private static boolean loads(Instr in, long local) {
		return in.op == Instruction.GET_LOCAL && in.a == local;
	}

	private static int bits(long number) {
		return Long.SIZE + 1 - Long.numberOfLeadingZeros(number < 0 ? ~number : number);
	}

	// What an i31 of an i32 holds.
	private static long small(long number) {
		return (int) number << 1 >> 1;
	}

	/**
	 * The bits of a read: an integer that fits an {@code i31} is one, and its read checks
	 * no narrower field.
	 */
	private static int width(WasmBoxedReads.Site read) {
		return Math.max(I31_BITS, read.key().width());
	}

	/**
	 * One walk over a body with the values on its operand stack. Code no path reaches is
	 * walked past: what it names stays as it is.
	 */
	private abstract class Walk {

		final int function;

		final List<Instr> code;

		final byte[] entry;

		final List<ValType> locals;

		final int parameters;

		private final int first;

		private Value[] stack = new Value[64];

		/** Which of the values a path may have left, or something was seen, above. */
		private boolean[] disturbed = new boolean[64];

		private int size;

		/** {@link Read#calm} of the value taken off the stack last. */
		private boolean calm;

		private final List<int[]> frames = new ArrayList<>();

		private int frame;

		private boolean dead;

		/** The instruction the walk is at. */
		int now;

		Walk(int function) {
			this.function = function;
			this.code = Objects.requireNonNull(WasmRawIntegers.this.bodies[function - WasmRawIntegers.this.imported])
				.code();
			this.entry = WasmRawIntegers.this.entries.get(function - WasmRawIntegers.this.imported);
			this.locals = locals(function);
			this.parameters = type(function).params().size();
			this.first = WasmRawIntegers.this.base[function];
			this.frame = WasmRawIntegers.this.answers[function];
		}

		/** A place takes a value. */
		abstract void takes(int place, Value value, int asked, boolean calm, int above);

		/** Something else takes a value. */
		abstract void reference(Value value);

		/** A value is asked whether it is an {@code i31}. */
		abstract void tests(Value value);

		/** Nothing takes a value. */
		void drops(Value value) {
		}

		/**
		 * An integer is read of a value.
		 * @param from the instruction behind the one that leaves the value
		 * @param to the last that reads
		 * @param narrow whether it leaves an {@code i32}
		 * @param calm {@link Read#calm}
		 */
		abstract void reads(Value value, int width, boolean leaves, int from, int to, boolean narrow, boolean calm);

		/**
		 * A call has taken its arguments.
		 * @param passed the parameter of the body each is as it came, -1 another value
		 */
		void called(int at, int callee, int[] passed) {
		}

		/**
		 * The body's answer is that of a function it tail-calls.
		 * @param handled whether a handler of the body stands around the call
		 */
		void answers(int at, int callee, boolean handled) {
		}

		/** An instruction that is no direct call does what is seen past a trap. */
		void acts(int at) {
		}

		/** What takes or leaves a place's value stays as it is. */
		void stays(int place) {
		}

		/** A frame leaves a place's value. */
		void leaves(int opener, int place) {
		}

		private void push(Value value) {
			if (this.size == this.stack.length) {
				this.stack = Arrays.copyOf(this.stack, this.size * 2);
				this.disturbed = Arrays.copyOf(this.disturbed, this.size * 2);
			}
			this.disturbed[this.size] = false;
			this.stack[this.size++] = value;
		}

		private Value pop() {
			this.calm = !this.disturbed[--this.size];
			return this.stack[this.size];
		}

		// Something is seen of a path, or it may leave what it has on the stack above a
		// height.
		private void disturb(int height) {
			Arrays.fill(this.disturbed, height, this.size, true);
		}

		// The path ends here, or goes on behind a frame that began at a height, with so
		// many of the values.
		private void gone(int height, int along) {
			for (int k = height; k < this.size - along; k++) {
				drops(this.stack[k]);
			}
			disturb(height);
			this.dead = true;
		}

		int place(long local) {
			return this.first + (int) local;
		}

		private boolean isNumber(long local) {
			return WasmRawIntegers.this.numbers.get(place(local));
		}

		final void walk() {
			for (int i = 0; i < this.code.size(); i++) {
				Instr in = this.code.get(i);
				this.now = i;
				if (this.dead && in.op != Instruction.ELSE && in.op != Instruction.END) {
					// it may leave the frame it stands in a value of any type
					stays(target(0));
				}
				if (in.isOpener()) {
					open(i, in);
				}
				else if (in.op == Instruction.ELSE || in.op == Instruction.END) {
					close(i, in);
				}
				else if (this.dead) {
					pins(in);
				}
				else {
					// the frames of a box or a read have places too, which nothing names
					for (int last = step(i, in); i < last; i++) {
						this.frame += this.code.get(i + 1).isOpener() ? 1 : 0;
					}
				}
			}
		}

		private void open(int i, Instr in) {
			BlockType type = Objects.requireNonNull(in.blockType);
			int place = ++this.frame;
			int height = 0;
			if (this.dead) {
				stays(place);
			}
			else {
				if (in.op == Instruction.IF) {
					pop();
				}
				for (int k = 0; k < type.params().size(); k++) {
					reference(pop());
				}
				if (in.op == Instruction.LOOP) {
					disturb(0);
				}
				height = this.size;
				enter(i, type);
				leaves(i, place);
			}
			if (in.catches != null) {
				for (Catch clause : in.catches) {
					stays(target(clause.label()));
				}
			}
			this.frames.add(new int[] { i, place, height, this.dead ? 1 : 0 });
		}

		private void enter(int i, BlockType type) {
			for (ValType param : type.params()) {
				push(Value.of(WasmRawIntegers.isNumber(param) ? Kind.NUMBER : Kind.BURIED, i));
			}
		}

		// The place of what the frame a label names leaves, the function's own past the
		// outermost.
		private int target(int label) {
			int at = this.frames.size() - 1 - label;
			return at < 0 ? WasmRawIntegers.this.answers[this.function] : this.frames.get(at)[1];
		}

		// The height of the stack where the frame a label names begins.
		private int height(int label) {
			int at = this.frames.size() - 1 - label;
			return at < 0 ? 0 : this.frames.get(at)[2];
		}

		private boolean isLoop(int label) {
			int at = this.frames.size() - 1 - label;
			return at >= 0 && this.code.get(this.frames.get(at)[0]).op == Instruction.LOOP;
		}

		private void close(int i, Instr in) {
			if (this.frames.isEmpty()) {
				if (!this.dead) {
					leave(WasmRawIntegers.this.answers[this.function], type(this.function).results(), 0);
				}
				return;
			}
			int[] open = this.frames.get(this.frames.size() - 1);
			BlockType type = Objects.requireNonNull(this.code.get(open[0]).blockType);
			if (!this.dead) {
				leave(open[1], type.results(), -1);
			}
			if (in.op == Instruction.END) {
				this.frames.remove(this.frames.size() - 1);
			}
			this.dead = open[3] != 0;
			if (this.dead) {
				return;
			}
			this.size = open[2];
			if (in.op == Instruction.ELSE) {
				enter(i, type);
				return;
			}
			push(i, open[1], type.results());
		}

		private void push(int i, int place, List<ValType> results) {
			for (ValType result : results) {
				if (results.size() > 1) {
					push(Value.of(WasmRawIntegers.isNumber(result) ? Kind.NUMBER : Kind.BURIED, i));
				}
				else if (WasmRawIntegers.isNumber(result)) {
					push(new Value(Kind.NUMBER, i, i, place, Long.SIZE, 0));
				}
				else {
					push(isReference(result) ? Value.of(place, i) : Value.of(Kind.REFERENCE, i));
				}
			}
		}

		// The values on top of the stack are what a frame or the function leaves.
		private void leave(int place, List<ValType> results, int above) {
			if (results.size() == 1) {
				takes(place, this.stack[this.size - 1], 0, !this.disturbed[this.size - 1], above);
			}
			else {
				for (int k = 1; k <= results.size(); k++) {
					reference(this.stack[this.size - k]);
				}
			}
		}

		// Code no path reaches: what it names stays as it is.
		void pins(Instr in) {
			switch (in.op) {
				case Instruction.CALL, Instruction.RETURN_CALL -> {
					int callee = (int) in.a;
					for (int k = 0; k < type(callee).params().size(); k++) {
						stays(WasmRawIntegers.this.base[callee] + k);
					}
					stays(WasmRawIntegers.this.answers[callee]);
					stays(WasmRawIntegers.this.answers[this.function]);
				}
				case Instruction.GET_LOCAL, Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> stays(place(in.a));
				case Instruction.RETURN -> stays(WasmRawIntegers.this.answers[this.function]);
				default -> {
					for (int label : in.named()) {
						stays(target(label));
					}
				}
			}
		}

		// An instruction a path reaches, or a box or a read from its first on; answers
		// the last of them.
		private int step(int i, Instr in) {
			if (in.op == Instruction.GET_LOCAL || in.op == Instruction.TEE_LOCAL) {
				int end = idiom(i, in);
				if (end >= 0) {
					return end;
				}
			}
			if (gc(in, Instruction.REF_CAST, WasmCodeModel.HEAP_I31)
					&& gc(this.code.get(i + 1), Instruction.I31_GET_S)) {
				boolean wide = this.code.get(i + 2).op == I64_EXTEND_I32_S;
				int end = wide ? i + 2 : i + 1;
				reads(pop(), I31_BITS, false, i, end, !wide, this.calm);
				push(Value.number(end, I31_BITS));
				return end;
			}
			if (gc(in, Instruction.REF_TEST, WasmCodeModel.HEAP_I31)) {
				tests(pop());
				push(Value.number(i, 1));
				return i;
			}
			switch (in.op) {
				case Instruction.GET_LOCAL -> push(local(i, in.a));
				case Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> {
					int next = 0;
					if (in.op == Instruction.SET_LOCAL && loads(this.code.get(i + 1), in.a)) {
						WasmBoxedReads.@Nullable Site read = WasmBoxedReads.site(this.code, i + 1);
						next = read == null || read.key().leaves() || read.key().struct() != WasmRawIntegers.this.box
								? 0 : width(read);
					}
					stores(in.a, next);
					if (in.op == Instruction.TEE_LOCAL) {
						push(local(i, in.a));
					}
				}
				case Instruction.DROP -> drops(pop());
				case Instruction.I64_CONST -> push(Value.number(i, bits(number(in))));
				case Instruction.I32_CONST -> push(Value.number(i, bits(in.a)));
				case Instruction.GET_GLOBAL -> {
					@Nullable Long constant = WasmRawIntegers.this.constants.get((int) in.a);
					push(constant == null ? pushed(i, this.globals().get((int) in.a).type())
							: new Value(Kind.CONSTANT, i, i, -1, bits(constant), constant));
				}
				case Instruction.BR -> {
					int label = (int) in.a;
					int along = carried(label).size();
					if (isLoop(label)) {
						for (int k = 1; k <= along; k++) {
							reference(this.stack[this.size - k]);
						}
					}
					else {
						leave(target(label), carried(label), 0);
					}
					gone(height(label), along);
				}
				case Instruction.RETURN -> returns();
				case Instruction.BR_IF, Instruction.BR_TABLE, Instruction.BR_ON_NULL, Instruction.BR_ON_NON_NULL ->
					branch(i, in);
				case Instruction.CALL, Instruction.RETURN_CALL -> call(i, in);
				default -> {
					if (in.isCastBranch()) {
						branch(i, in);
					}
					else if (gc(in, Instruction.I31_REF_NEW)) {
						Value of = pop();
						Instr made = this.code.get(i - 1);
						// an array is shorter than an i31 counts
						int width = gc(made, Instruction.ARRAY_LEN) ? I31_BITS : of.width();
						push(made.op == Instruction.I32_CONST && of.at() == i - 1
								? new Value(Kind.CONSTANT, i - 1, i, -1, bits(small(made.a)), small(made.a))
								: new Value(Kind.SMALL, i, i, -1, Math.min(width, I31_BITS), width));
					}
					else {
						other(i, in);
					}
				}
			}
			return i;
		}

		private void returns() {
			List<ValType> results = type(this.function).results();
			leave(WasmRawIntegers.this.answers[this.function], results, 0);
			gone(0, results.size());
		}

		// A local takes the value on the stack. What its function asks of a parameter it
		// asks of what the calls pass, not of what is stored there later.
		private void stores(long local, int asked) {
			Value value = pop();
			takes(place(local), value, asked, asked > 0 && this.calm, asked > 0 ? 0 : -1);
		}

		private List<GlobalType> globals() {
			return WasmRawIntegers.this.globals;
		}

		private Value local(int i, long local) {
			ValType type = this.locals.get((int) local);
			if (WasmRawIntegers.isNumber(type)) {
				return new Value(Kind.NUMBER, i, i, place(local), Long.SIZE, 0);
			}
			return isReference(type) ? Value.of(place(local), i) : Value.of(Kind.REFERENCE, i);
		}

		private static Value pushed(int i, ValType type) {
			return Value.of(type.isRef() ? Kind.REFERENCE : Kind.NUMBER, i);
		}

		private long number(Instr in) {
			return WasmSections.readS64(this.entry, in.start + 1);
		}

		// A box or a read that begins with the load or the store of a local; -1 for none.
		private int idiom(int i, Instr in) {
			if (isNumber(in.a)) {
				int end = boxEnd(i, in.a);
				if (end < 0) {
					return -1;
				}
				if (in.op == Instruction.TEE_LOCAL) {
					stores(in.a, 0);
				}
				push(new Value(Kind.BOXED, i, end, place(in.a), Long.SIZE, 0));
				return end;
			}
			WasmBoxedReads.@Nullable Site read = WasmBoxedReads.site(this.code, i);
			if (read == null || read.key().struct() != WasmRawIntegers.this.box || !keepsTrap(read)) {
				return -1;
			}
			int width = width(read);
			boolean leaves = read.key().leaves();
			if (in.op == Instruction.TEE_LOCAL) {
				stores(in.a, leaves ? 0 : width);
			}
			if (leaves) {
				disturb(height(read.leave() - 1));
			}
			reads(Value.of(place(in.a), i), width, leaves, i + 1, read.last(), false, true);
			push(Value.number(read.last(), width));
			return read.last();
		}

		// Whether the local a read's trap writes is read by such traps alone.
		private boolean keepsTrap(WasmBoxedReads.Site read) {
			return read.trapLocal() < 0 || trapReads()[read.trapLocal()] == 0;
		}

		// How often each local is loaded outside the traps of the reads that write it.
		private int[] trapReads() {
			int d = this.function - WasmRawIntegers.this.imported;
			int @Nullable [] reads = WasmRawIntegers.this.trapReads[d];
			if (reads == null) {
				reads = new int[this.locals.size()];
				for (int i = 0; i < this.code.size(); i++) {
					Instr in = this.code.get(i);
					if (in.op == Instruction.GET_LOCAL) {
						reads[(int) in.a]++;
					}
					WasmBoxedReads.@Nullable Site read = in.op == Instruction.GET_LOCAL
							|| in.op == Instruction.TEE_LOCAL ? WasmBoxedReads.site(this.code, i) : null;
					if (read != null && read.trapLocal() >= 0) {
						reads[read.trapLocal()] -= 2;
					}
				}
				WasmRawIntegers.this.trapReads[d] = reads;
			}
			return reads;
		}

		// local.get L (or .tee); i64.const 33; i64.shl; i64.const 33; i64.shr_s;
		// local.get L; i64.eq; if (result eqref) local.get L; i32.wrap_i64; ref.i31 else
		// local.get L; call boxer end
		private int boxEnd(int i, long local) {
			if (i + 14 >= this.code.size()) {
				return -1;
			}
			Instr branch = this.code.get(i + 7);
			Instr call = this.code.get(i + 13);
			return op(i + 1, Instruction.I64_CONST) && number(this.code.get(i + 1)) == I31_SHIFT
					&& op(i + 2, Instruction.I64_SHL) && op(i + 3, Instruction.I64_CONST)
					&& number(this.code.get(i + 3)) == I31_SHIFT && op(i + 4, Instruction.I64_SHR_S)
					&& loads(this.code.get(i + 5), local) && op(i + 6, Instruction.I64_EQ)
					&& branch.op == Instruction.IF && branch.elseIndex == i + 11 && branch.match == i + 14
					&& loads(this.code.get(i + 8), local) && op(i + 9, Instruction.I32_WRAP_I64)
					&& gc(this.code.get(i + 10), Instruction.I31_REF_NEW) && loads(this.code.get(i + 12), local)
					&& call.op == Instruction.CALL && call.a == WasmRawIntegers.this.boxer ? i + 14 : -1;
		}

		private boolean op(int i, int op) {
			return this.code.get(i).op == op;
		}

		// The types a branch takes along.
		private List<ValType> carried(int label) {
			int at = this.frames.size() - 1 - label;
			if (at < 0) {
				return type(this.function).results();
			}
			Instr opener = this.code.get(this.frames.get(at)[0]);
			BlockType type = Objects.requireNonNull(opener.blockType);
			return opener.op == Instruction.LOOP ? type.params() : type.results();
		}

		// A branch that may fall through, or go to one of several frames. The value a
		// br_if takes is the frame's where it stays on the stack too; what another such
		// branch takes stays a reference.
		private void branch(int i, Instr in) {
			if (in.op == Instruction.BR_IF || in.op == Instruction.BR_TABLE) {
				pop();
			}
			else {
				reference(pop());
			}
			int under = in.isCastBranch() || in.op == Instruction.BR_ON_NON_NULL ? 1 : 0;
			for (int label : in.named()) {
				int values = carried(label).size();
				if (in.op == Instruction.BR_IF && values == 1 && !isLoop(label)) {
					leave(target(label), carried(label), -1);
					this.size--;
					push(i, target(label), carried(label));
					disturb(height(label));
					continue;
				}
				disturb(height(label));
				if (values > 0) {
					stays(target(label));
				}
				for (int k = 1; k <= values - under; k++) {
					Value value = this.stack[this.size - k];
					reference(value);
					this.stack[this.size - k] = Value.of(value.kind() == Kind.NUMBER ? Kind.NUMBER : Kind.BURIED, i);
				}
			}
			if (in.isCastBranch() || in.op == Instruction.BR_ON_NULL) {
				push(Value.of(Kind.REFERENCE, i));
			}
			if (in.op == Instruction.BR_TABLE) {
				gone(0, 0);
			}
		}

		private void call(int i, Instr in) {
			int callee = (int) in.a;
			int count = type(callee).params().size();
			if (callee == WasmRawIntegers.this.boxer) {
				Value number = pop();
				push(new Value(Kind.BOXED, i, i, number.place(), number.width(), 0));
				if (in.op == Instruction.RETURN_CALL) {
					returns();
				}
				return;
			}
			int[] passed = new int[count];
			for (int k = count - 1; k >= 0; k--) {
				Value value = pop();
				passed[k] = value.kind() == Kind.PLACE && this.calm
						&& loads(this.code.get(value.at()), value.place() - this.first)
						&& value.place() < this.first + this.parameters ? value.place() - this.first : -1;
				takes(WasmRawIntegers.this.base[callee] + k, value, 0, this.calm, count - 1 - k);
			}
			called(i, callee, passed);
			disturb(0);
			if (in.op == Instruction.RETURN_CALL) {
				answers(i, callee, handled());
				gone(0, 0);
				return;
			}
			push(i, WasmRawIntegers.this.answers[callee], type(callee).results());
		}

		private boolean handled() {
			for (int[] open : this.frames) {
				if (this.code.get(open[0]).catches != null) {
					return true;
				}
			}
			return false;
		}

		private void other(int i, Instr in) {
			int @Nullable [] effect = WasmStackHeights.effect(in, WasmRawIntegers.this.types,
					WasmRawIntegers.this.functionTypes);
			if (effect == null) {
				throw new WasmBodyRefusal("no telling what opcode " + in.op + " takes");
			}
			int width = this.size > 0 ? this.stack[this.size - 1].width() : Long.SIZE;
			for (int k = 0; k < effect[0]; k++) {
				reference(pop());
			}
			if (in.op == Instruction.CALL_REF || in.op == Instruction.CALL_INDIRECT || effect[1] == 0) {
				// what leaves nothing is there for what it does: a write
				disturb(0);
				acts(i);
			}
			for (int k = 0; k < effect[1]; k++) {
				push(effect[1] > 1 ? Value.of(Kind.BURIED, i) : made(i, in, width));
			}
			if (in.op == Instruction.UNREACHABLE) {
				// a trap in front of this one is the same to a program
				this.dead = true;
			}
			else if (in.transfers()) {
				// The count above does not tell what it takes, which the frame it stands
				// in has: what is under that is still there for the other paths.
				for (int k = height(0); k < this.size; k++) {
					reference(this.stack[k]);
				}
				if (in.op == Instruction.RETURN_CALL_REF || in.op == Instruction.RETURN_CALL_INDIRECT) {
					stays(WasmRawIntegers.this.answers[this.function]);
				}
				gone(0, 0);
			}
		}

		// What an instruction of one result leaves, of an operand of the width.
		private Value made(int i, Instr in, int width) {
			if (in.op >= 0x45 && in.op <= 0xC4) {
				return Value.number(i, switch (in.op) {
					case Instruction.I64_EXTEND8_S -> Byte.SIZE;
					case Instruction.I64_EXTEND16_S -> Short.SIZE;
					case Instruction.I64_EXTEND32_S -> Integer.SIZE;
					case I64_EXTEND_I32_S -> Math.min(width, Integer.SIZE);
					default -> WasmStackTypes.numericResult(in.op).isI32() ? Integer.SIZE : Long.SIZE;
				});
			}
			return gc(in, Instruction.I31_GET_S) ? Value.number(i, I31_BITS) : Value.of(Kind.REFERENCE, i);
		}

	}

	/** The walk that gathers what a body does with the places. */
	private final class Gathering extends Walk {

		final Facts facts = new Facts();

		Gathering(int function) {
			super(function);
		}

		@Override
		void takes(int place, Value value, int asked, boolean calm, int above) {
			this.facts.taken.add(new Taken(this.now, place, value, asked, calm, above));
			if (value.kind() == Kind.BURIED) {
				this.facts.pinned.add(place);
			}
		}

		@Override
		void tests(Value value) {
			if (value.kind() == Kind.PLACE) {
				this.facts.tested.add(value.place());
			}
		}

		@Override
		void drops(Value value) {
			if (value.kind() == Kind.PLACE) {
				this.facts.dropped.add(value.place());
			}
		}

		@Override
		void reference(Value value) {
			if (value.kind() == Kind.PLACE) {
				this.facts.references.add(value.place());
			}
		}

		@Override
		void reads(Value value, int width, boolean leaves, int from, int to, boolean narrow, boolean calm) {
			if (value.kind() != Kind.PLACE) {
				return;
			}
			this.facts.reads.add(new Read(value.place(), width, leaves, calm));
			Instr load = this.code.get(value.at());
			if (!leaves && load.op == Instruction.GET_LOCAL && load.a < Math.min(this.parameters, Long.SIZE)) {
				this.facts.asks.set(value.at());
			}
		}

		@Override
		void called(int at, int callee, int[] passed) {
			if (Arrays.stream(passed).anyMatch(p -> p >= 0)) {
				this.facts.passes.put(at, passed);
			}
		}

		@Override
		void answers(int at, int callee, boolean handled) {
			(handled ? this.facts.handled : this.facts.tails).add(callee);
		}

		@Override
		void acts(int at) {
			this.facts.acts.set(at);
		}

		@Override
		void stays(int place) {
			this.facts.pinned.add(place);
		}

	}

	// Decides which places hold numbers.
	private void choose() {
		int count = this.bodies.length;
		@Nullable Facts[] facts = this.facts;
		WasmParallel.forEach(count, WasmParallel.threads(), d -> facts[d] = facts[d] != null ? facts[d] : gather(d));
		List<Taken> taken = new ArrayList<>();
		List<Read> reads = new ArrayList<>();
		List<Integer> references = new ArrayList<>();
		List<Integer> tested = new ArrayList<>();
		List<Integer> dropped = new ArrayList<>();
		List<int[]> tails = new ArrayList<>();
		List<int[]> ties = new ArrayList<>();
		for (int d = 0; d < count; d++) {
			Facts of = Objects.requireNonNull(facts[d]);
			taken.addAll(of.taken);
			reads.addAll(of.reads);
			references.addAll(of.references);
			tested.addAll(of.tested);
			dropped.addAll(of.dropped);
			dropped.addAll(of.tested);
			of.pinned.forEach(this.pinned::set);
			of.pinned.forEach(this.unknown::set);
			for (int callee : of.tails) {
				tails.add(new int[] { this.answers[this.imported + d], this.answers[callee] });
			}
			for (int callee : of.handled) {
				ties.add(new int[] { this.answers[this.imported + d], this.answers[callee] });
			}
		}
		BitSet rounds = rounds(tails);
		for (int[] tail : tails) {
			if (rounds.get(tail[0]) && rounds.get(tail[1])) {
				ties.add(tail);
			}
			else {
				taken.add(new Taken(-1, tail[0], Value.of(tail[1], -1), 0, true, 0));
			}
		}
		this.asked = new int[this.base[this.functionTypes.length]];
		Ways ways = new Ways(taken, this.asked.length);
		ask(asks(facts), ways, reads, references, dropped, ties);
		prove(ways, ties);
		measure(ways, ties);
		cut(taken, reads, references, tested, ties);
	}

	/**
	 * The values places take, by the place each is of and by the one that takes it.
	 */
	private static final class Ways {

		final List<Taken> taken;

		/** For each place the last value that is of it, for each value the one before. */
		private final int[] of;

		private final int[] beforeOf;

		/** And the last it takes of another place. */
		private final int[] by;

		private final int[] beforeBy;

		Ways(List<Taken> taken, int places) {
			this.taken = taken;
			this.of = new int[places];
			this.by = new int[places];
			this.beforeOf = new int[taken.size()];
			this.beforeBy = new int[taken.size()];
			Arrays.fill(this.of, -1);
			Arrays.fill(this.by, -1);
			for (int i = 0; i < taken.size(); i++) {
				int place = taken.get(i).value().place();
				if (place >= 0) {
					this.beforeOf[i] = this.of[place];
					this.of[place] = i;
					int to = taken.get(i).place();
					this.beforeBy[i] = this.by[to];
					this.by[to] = i;
				}
			}
		}

		/** Hands on every value a place takes that is of another. */
		void by(int place, Consumer<Taken> each) {
			for (int i = this.by[place]; i >= 0; i = this.beforeBy[i]) {
				each.accept(this.taken.get(i));
			}
		}

		/** Hands on every value of a place that another takes. */
		void of(int place, Consumer<Taken> each) {
			for (int i = this.of[place]; i >= 0; i = this.beforeOf[i]) {
				each.accept(this.taken.get(i));
			}
		}

	}

	// The functions tail calls may come back to, by what they answer, and those on a way
	// from one such to another: a call in place of a tail call between any other two
	// leaves one frame more on the stack however long the program runs.
	private static BitSet rounds(List<int[]> tails) {
		BitSet left = new BitSet();
		tails.forEach(tail -> left.set(tail[0]));
		while (true) {
			BitSet calling = new BitSet();
			BitSet called = new BitSet();
			for (int[] tail : tails) {
				if (left.get(tail[0]) && left.get(tail[1])) {
					calling.set(tail[0]);
					called.set(tail[1]);
				}
			}
			calling.and(called);
			if (calling.equals(left)) {
				return left;
			}
			left.and(calling);
		}
	}

	private Facts gather(int d) {
		if (this.bodies[d] == null) {
			return new Facts();
		}
		Gathering walk = new Gathering(this.imported + d);
		try {
			walk.walk();
		}
		catch (WasmBodyRefusal refused) {
			// the body and the functions it calls stay as they are
			Gathering unread = new Gathering(this.imported + d);
			for (int place = this.base[this.imported + d]; place < this.base[this.imported + d + 1]; place++) {
				unread.stays(place);
			}
			unread.code.forEach(unread::pins);
			this.bodies[d] = null;
			return unread.facts;
		}
		int first = this.base[this.imported + d];
		boolean references = false;
		for (int x = walk.parameters; x < walk.locals.size() && !references; x++) {
			references = !this.pinned.get(first + x);
		}
		if (references) {
			// A local read before it is written holds null there.
			WasmLocalFlow.unset(walk.code, walk.parameters, walk.locals.size())
				.stream()
				.forEach(x -> walk.facts.pinned.add(first + x));
		}
		return walk.facts;
	}

	/**
	 * The parameters each function reads as integers on every path before anything but a
	 * trap can come of it, as bits: with a read that traps, or by passing it to a
	 * function that does.
	 */
	private long[] asks(@Nullable Facts[] facts) {
		long[] asks = new long[this.functionTypes.length];
		// The bodies that hand their parameters to each function, and those still to be
		// asked: all once, then again where a function they call asks for more.
		Map<Integer, BitSet> callers = new HashMap<>();
		BitSet left = new BitSet();
		for (int d = 0; d < facts.length; d++) {
			Facts of = Objects.requireNonNull(facts[d]);
			@Nullable Body body = this.bodies[d];
			if (body == null || of.asks.isEmpty() && of.passes.isEmpty()) {
				continue;
			}
			left.set(d);
			for (int at : of.passes.keySet()) {
				callers.computeIfAbsent((int) body.code().get(at).a, f -> new BitSet()).set(d);
			}
		}
		while (!left.isEmpty()) {
			for (int d = left.nextSetBit(0); d >= 0; d = left.nextSetBit(d + 1)) {
				left.clear(d);
				long found = asks(Objects.requireNonNull(this.bodies[d]).code(), Objects.requireNonNull(facts[d]),
						asks);
				if (found != asks[this.imported + d]) {
					asks[this.imported + d] = found;
					left.or(callers.getOrDefault(this.imported + d, new BitSet()));
				}
			}
		}
		return asks;
	}

	private static long asks(List<Instr> code, Facts facts, long[] asks) {
		// Nothing behind the first call, end or act that stands in no frame can ask.
		int end = 0;
		int depth = 0;
		int most = 0;
		for (boolean on = true; on; end++) {
			Instr in = code.get(end);
			depth += in.isOpener() ? 1 : in.op == Instruction.END ? -1 : 0;
			most = Math.max(most, depth);
			on = depth > 0 || depth == 0 && !isCall(in) && !in.transfers() && !facts.acts.get(end);
		}
		// The frames around the instruction the walk from there to the start is at, and
		// what is asked behind each and behind its first arm.
		int[] frames = new int[most];
		long[] behind = new long[most];
		long[] other = new long[most];
		depth = 0;
		long now = 0;
		for (int i = end - 1; i >= 0; i--) {
			Instr in = code.get(i);
			switch (in.op) {
				case Instruction.END -> {
					if (in.match >= 0) {
						frames[depth] = in.match;
						behind[depth++] = now;
					}
				}
				case Instruction.ELSE -> {
					other[depth - 1] = now;
					now = behind[depth - 1];
				}
				case Instruction.IF -> {
					depth--;
					now &= in.elseIndex >= 0 ? other[depth] : behind[depth];
				}
				case Instruction.BLOCK, Instruction.LOOP, Instruction.TRY_TABLE -> depth--;
				// a path that ends in a trap asks for anything
				case Instruction.UNREACHABLE -> now = -1;
				case Instruction.CALL, Instruction.RETURN_CALL -> {
					now = 0;
					int @Nullable [] passed = facts.passes.get(i);
					for (int k = 0; passed != null && k < Math.min(passed.length, Long.SIZE); k++) {
						if (passed[k] >= 0 && passed[k] < Long.SIZE && (asks[(int) in.a] >>> k & 1) != 0) {
							now |= 1L << passed[k];
						}
					}
				}
				case Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> {
					if (in.a < Long.SIZE) {
						now &= ~(1L << in.a);
					}
				}
				case Instruction.BR, Instruction.BR_TABLE -> {
					now = -1;
					for (int label : in.named()) {
						now &= behind(code, frames, behind, depth - 1 - label);
					}
				}
				default -> {
					if (in.isConditionalBranch()) {
						now &= behind(code, frames, behind, depth - 1 - (int) in.a);
					}
					else if (in.transfers() || facts.acts.get(i)) {
						now = 0;
					}
				}
			}
			if (facts.asks.get(i)) {
				now |= 1L << in.a;
			}
		}
		return now;
	}

	private static long behind(List<Instr> code, int[] frames, long[] behind, int frame) {
		return frame < 0 || code.get(frames[frame]).op == Instruction.LOOP ? 0 : behind[frame];
	}

	// The places a value of anything may be read as an integer in front of: a parameter
	// its function asks for, and a function's answer nothing but such reads take. With
	// the bits they ask.
	private void ask(long[] asks, Ways ways, List<Read> reads, List<Integer> references, List<Integer> dropped,
			List<int[]> ties) {
		BitSet answers = new BitSet();
		for (int f = this.imported; f < this.functionTypes.length; f++) {
			if (!this.pinned.get(this.answers[f])) {
				answers.set(this.answers[f]);
			}
		}
		BitSet parameters = new BitSet();
		for (int f = this.imported; f < asks.length; f++) {
			for (long left = asks[f] & ~(type(f).params().size() >= Long.SIZE ? 0
					: -1L << type(f).params().size()); left != 0; left &= left - 1) {
				parameters.set(this.base[f] + Long.numberOfTrailingZeros(left));
			}
		}
		references.forEach(answers::clear);
		dropped.forEach(answers::clear);
		for (Read read : reads) {
			if (read.leaves() || !read.calm()) {
				answers.clear(read.place());
			}
		}
		Ints left = new Ints();
		Consumer<Taken> clears = t -> {
			int of = t.value().place();
			if (t.value().kind() == Kind.PLACE && answers.get(of)
					&& !(t.calm() && (t.asked() > 0 || answers.get(t.place()) || parameters.get(t.place())))) {
				answers.clear(of);
				left.add(of);
			}
		};
		ways.taken.forEach(clears);
		for (boolean more = true; more;) {
			while (left.size() > 0) {
				ways.by(left.pop(), clears);
			}
			for (int[] tie : ties) {
				if (answers.get(tie[1]) && !answers.get(tie[0])) {
					answers.clear(tie[1]);
					left.add(tie[1]);
				}
			}
			more = left.size() > 0;
		}
		for (Read read : reads) {
			if (!read.leaves() && (answers.get(read.place()) || parameters.get(read.place()))) {
				asks(read.place(), read.width());
			}
		}
		Consumer<Taken> widens = t -> {
			int of = t.value().place();
			if (t.value().kind() == Kind.PLACE && (answers.get(of) || parameters.get(of))
					&& asks(of, Math.max(t.asked(), this.asked[t.place()]))) {
				left.add(of);
			}
		};
		ways.taken.forEach(widens);
		for (boolean more = true; more;) {
			while (left.size() > 0) {
				ways.by(left.pop(), widens);
			}
			for (int[] tie : ties) {
				if (answers.get(tie[1]) && asks(tie[1], this.asked[tie[0]])) {
					left.add(tie[1]);
				}
			}
			more = left.size() > 0;
		}
		// one nobody reads, or only ever by way of each other
		answers.stream().filter(place -> this.asked[place] == 0).forEach(place -> this.asked[place] = Long.SIZE);
		parameters.stream().filter(place -> this.asked[place] == 0).forEach(place -> this.asked[place] = Long.SIZE);
	}

	private boolean asks(int place, int width) {
		if (width <= this.asked[place]) {
			return false;
		}
		this.asked[place] = width;
		return true;
	}

	// The places that take nothing but integers, or what is read as one in front of them.
	private void prove(Ways ways, List<int[]> ties) {
		this.integers.set(0, this.base[this.functionTypes.length]);
		this.integers.andNot(this.pinned);
		Ints left = new Ints();
		Consumer<Taken> clears = t -> {
			if (this.integers.get(t.place()) && !isInteger(t)) {
				this.integers.clear(t.place());
				left.add(t.place());
			}
		};
		ways.taken.forEach(clears);
		for (boolean more = true; more;) {
			while (left.size() > 0) {
				ways.of(left.pop(), clears);
			}
			for (int[] tie : ties) {
				if (this.integers.get(tie[0]) != this.integers.get(tie[1])) {
					left.add(this.integers.get(tie[0]) ? tie[0] : tie[1]);
					this.integers.clear(tie[0]);
					this.integers.clear(tie[1]);
				}
			}
			more = left.size() > 0;
		}
	}

	private boolean isInteger(Taken t) {
		boolean asked = (t.calm() || t.above() >= 0) && (t.asked() > 0 || this.asked[t.place()] > 0);
		return switch (t.value().kind()) {
			case BOXED, CONSTANT, SMALL, NUMBER -> true;
			case PLACE -> asked || this.integers.get(t.value().place());
			case REFERENCE -> asked;
			case BURIED -> false;
		};
	}

	// The widths of the numbers: the widest a place takes.
	private void measure(Ways ways, List<int[]> ties) {
		this.widths = new int[this.base[this.functionTypes.length]];
		for (int f = this.named.nextSetBit(0); f >= 0; f = this.named.nextSetBit(f + 1)) {
			Arrays.fill(this.widths, this.base[f], this.base[f] + type(f).params().size(), Long.SIZE);
			this.widths[this.answers[f]] = Long.SIZE;
		}
		this.unknown.stream().forEach(place -> this.widths[place] = Long.SIZE);
		Ints left = new Ints();
		Consumer<Taken> widens = t -> {
			if ((this.integers.get(t.place()) || this.numbers.get(t.place()))
					&& widens(t.place(), width(t.place(), t.value(), t.asked()))) {
				left.add(t.place());
			}
		};
		ways.taken.forEach(widens);
		for (boolean more = true; more;) {
			while (left.size() > 0) {
				ways.of(left.pop(), widens);
			}
			for (int[] tie : ties) {
				if (widens(tie[0], this.widths[tie[1]])) {
					left.add(tie[0]);
				}
				if (widens(tie[1], this.widths[tie[0]])) {
					left.add(tie[1]);
				}
			}
			more = left.size() > 0;
		}
	}

	private boolean widens(int place, int width) {
		if (width <= this.widths[place]) {
			return false;
		}
		this.widths[place] = width;
		return true;
	}

	/**
	 * The bits of a signed field that holds the number a place takes: what a read in
	 * front of it checks where nothing shows the value to be an integer.
	 */
	private int width(int place, Value value, int asked) {
		return switch (value.kind()) {
			case PLACE -> this.integers.get(value.place()) ? this.widths[value.place()] : checked(place, asked);
			case BOXED, NUMBER -> value.place() >= 0 ? this.widths[value.place()] : value.width();
			case CONSTANT, SMALL -> value.width();
			case REFERENCE, BURIED -> checked(place, asked);
		};
	}

	private int checked(int place, int asked) {
		int width = asked > 0 ? asked : this.asked[place];
		return width > 0 ? width : Long.SIZE;
	}

	private static int read(int width) {
		return width <= I31_BITS ? READ_I31 : READ;
	}

	// The bytes of a read in front of a place, with those of the values above in locals
	// where it waits for these.
	private static int read(Taken t, int width) {
		return read(width) + (t.calm() ? 0 : 2 * SPILL * (t.above() + 1));
	}

	private static int box(int width) {
		return width <= I31_BITS ? BOX_SHORT : BOX;
	}

	private void cut(List<Taken> taken, List<Read> reads, List<Integer> references, List<Integer> tested,
			List<int[]> ties) {
		int places = this.integers.length();
		int[] node = new int[places];
		Arrays.fill(node, -1);
		int nodes = 0;
		for (int p = this.integers.nextSetBit(0); p >= 0; p = this.integers.nextSetBit(p + 1)) {
			node[p] = nodes++;
		}
		// What each pays holding a reference, and holding a number.
		long[] boxed = new long[nodes];
		long[] number = new long[nodes];
		WasmMinimumCut cut = new WasmMinimumCut(nodes);
		for (Taken t : taken) {
			int to = this.integers.get(t.place()) ? node[t.place()] : -1;
			Value value = t.value();
			int width = to < 0 ? 0 : width(t.place(), value, t.asked());
			switch (value.kind()) {
				case BOXED -> {
					if (to >= 0) {
						boxed[to] += value.from() == value.at() ? BOX_SHORT - 1 : BOX;
					}
				}
				case REFERENCE -> {
					if (to >= 0) {
						number[to] += read(t, width);
					}
				}
				case SMALL -> {
					if (to >= 0) {
						number[to] += value.number() > I31_BITS ? BOX_SHORT : 0;
					}
				}
				case PLACE -> {
					int from = this.integers.get(value.place()) ? node[value.place()] : -1;
					if (from >= 0 && to >= 0) {
						cut.tie(from, to, read(width), box(this.widths[value.place()]));
					}
					else if (to >= 0) {
						number[to] += read(t, width);
					}
					else if (from >= 0) {
						number[from] += box(this.widths[value.place()]);
					}
				}
				default -> {
				}
			}
		}
		for (int place : references) {
			if (this.integers.get(place)) {
				number[node[place]] += box(this.widths[place]);
			}
		}
		for (int place : tested) {
			if (this.integers.get(place) && this.widths[place] > I31_BITS) {
				number[node[place]] += TEST;
			}
		}
		for (Read read : reads) {
			if (this.integers.get(read.place())) {
				boxed[node[read.place()]] += read(read.width());
				if (!read.leaves() && this.widths[read.place()] > read.width()) {
					number[node[read.place()]] += read.width() == I31_BITS ? TRAP_I31 : TRAP;
				}
			}
		}
		for (int[] tie : ties) {
			if (this.integers.get(tie[0])) {
				cut.tie(node[tie[0]], node[tie[1]], NEVER, NEVER);
			}
		}
		for (int p = this.integers.nextSetBit(0); p >= 0; p = this.integers.nextSetBit(p + 1)) {
			cut.costs(node[p], boxed[node[p]], number[node[p]]);
		}
		BitSet second = cut.solve();
		for (int p = this.integers.nextSetBit(0); p >= 0; p = this.integers.nextSetBit(p + 1)) {
			if (second.get(node[p])) {
				this.raw.set(p);
			}
		}
		keep(taken, ties, node, boxed, number);
	}

	// Takes back the numbers of the places that together save less than the types of
	// their functions may cost.
	private void keep(List<Taken> taken, List<int[]> ties, int[] node, long[] boxed, long[] number) {
		int[] group = new int[node.length];
		Arrays.setAll(group, p -> p);
		for (Taken t : taken) {
			if (t.value().kind() == Kind.PLACE && this.raw.get(t.place()) && this.raw.get(t.value().place())) {
				join(group, t.place(), t.value().place());
			}
		}
		for (int[] tie : ties) {
			if (this.raw.get(tie[0]) && this.raw.get(tie[1])) {
				join(group, tie[0], tie[1]);
			}
		}
		long[] saved = new long[node.length];
		for (int p = this.raw.nextSetBit(0); p >= 0; p = this.raw.nextSetBit(p + 1)) {
			saved[find(group, p)] += boxed[node[p]] - number[node[p]];
		}
		for (Taken t : taken) {
			if (t.value().kind() == Kind.PLACE) {
				int from = t.value().place();
				boolean to = this.raw.get(t.place());
				if (this.integers.get(from) && this.integers.get(t.place()) && to != this.raw.get(from)) {
					saved[find(group, to ? t.place() : from)] -= to ? read(width(t.place(), t.value(), t.asked()))
							: box(this.widths[from]);
				}
			}
		}
		BitSet signature = new BitSet();
		for (int f = this.imported; f < this.functionTypes.length; f++) {
			for (int p = this.base[f]; p <= this.answers[f]; p++) {
				if ((p < this.base[f] + type(f).params().size() || p == this.answers[f]) && this.raw.get(p)) {
					signature.set(find(group, p));
				}
			}
		}
		for (int p = this.raw.nextSetBit(0); p >= 0; p = this.raw.nextSetBit(p + 1)) {
			int of = find(group, p);
			if (saved[of] < (signature.get(of) ? MIN_SAVING : 1)) {
				this.raw.clear(p);
			}
		}
	}

	/**
	 * A call of a function some calls hand no integer.
	 *
	 * @param worth what a parameter that took the number of the argument would save at
	 * the call, -1 for one nothing shows to be an integer
	 */
	private record Call(int body, int at, long[] worth) {
	}

	/**
	 * The module with a second body of each function that a parameter of would hold
	 * numbers but for some of its calls, for the others, where these save more than it
	 * has: a runtime's function the program's calls hand their numbers, and one of it a
	 * value out of a field.
	 * @return the pass over that module, or {@code null} where no function earns one
	 */
	private @Nullable WasmRawIntegers split() {
		Map<Integer, List<Call>> calls = new TreeMap<>();
		BitSet stored = new BitSet();
		long[] inside = new long[this.base[this.functionTypes.length]];
		for (int d = 0; d < this.facts.length; d++) {
			calls(d, calls, stored);
			Facts facts = Objects.requireNonNull(this.facts[d]);
			facts.references.forEach(place -> inside[place] += BOX);
			facts.tested.forEach(place -> inside[place] += TEST);
			facts.reads.forEach(read -> inside[read.place()] -= read(read.width()));
		}
		List<byte[]> bodies = new ArrayList<>(this.entries);
		List<Integer> types = new ArrayList<>();
		for (int f = this.imported; f < this.functionTypes.length; f++) {
			types.add(this.functionTypes[f]);
		}
		Map<Integer, Map<Integer, Integer>> moved = new HashMap<>();
		calls.forEach((callee, sites) -> {
			BitSet numbers = numbers(callee, sites, stored, inside);
			if (!numbers.isEmpty()) {
				for (Call site : sites) {
					if (shown(site, numbers) >= 0) {
						moved.computeIfAbsent(site.body(), d -> new HashMap<>())
							.put(site.at(), this.imported + bodies.size());
					}
				}
				bodies.add(this.entries.get(callee - this.imported));
				types.add(this.functionTypes[callee]);
			}
		});
		if (moved.isEmpty()) {
			return null;
		}
		BitSet changed = new BitSet();
		moved.forEach((d, sites) -> {
			bodies.set(d, renamed(d, sites));
			changed.set(d);
		});
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, types.size());
		types.forEach(type -> WasmSections.writeU(functions, type));
		List<Section> sections = new ArrayList<>(this.sections);
		sections.replaceAll(s -> s.id() == SEC_FUNCTION ? new Section(SEC_FUNCTION, functions.toByteArray()) : s);
		return new WasmRawIntegers(sections, this.types, bodies, this.boxer, this.box, this, changed);
	}

	// A body's calls that hand a parameter no integer, and the parameters it stores one
	// into.
	private void calls(int d, Map<Integer, List<Call>> calls, BitSet stored) {
		@Nullable Call call = null;
		for (Taken t : Objects.requireNonNull(this.facts[d]).taken) {
			int place = t.place();
			if (this.integers.get(place) || this.pinned.get(place)) {
				continue;
			}
			int callee = owner(place);
			int k = place - this.base[callee];
			int count = type(callee).params().size();
			if (k >= count) {
				continue;
			}
			long worth = worth(t.value());
			if (!isCall(Objects.requireNonNull(this.bodies[d]).code().get(t.at()))) {
				stored.set(place, stored.get(place) || worth < 0 && t.above() < 0);
				continue;
			}
			if (call == null || call.at() != t.at()) {
				call = new Call(d, t.at(), new long[count]);
				Arrays.fill(call.worth(), -1);
				calls.computeIfAbsent(callee, f -> new ArrayList<>()).add(call);
			}
			call.worth()[k] = worth;
		}
	}

	// The parameters a second body of a function takes numbers for, none where it saves
	// too little: the one worth most, then each that is worth more with it than it loses
	// of the calls.
	private BitSet numbers(int callee, List<Call> sites, BitSet stored, long[] inside) {
		BitSet numbers = new BitSet();
		int first = this.base[callee];
		int count = type(callee).params().size();
		int least = this.entries.get(callee - this.imported).length + MIN_SPLIT;
		// Most functions are worth less whatever they take.
		long all = 0;
		for (int k = 0; k < count; k++) {
			if (!stored.get(first + k)) {
				all += Math.max(0, -inside[first + k]);
				for (Call site : sites) {
					all += Math.max(0, site.worth()[k]);
				}
			}
		}
		if (all < least) {
			return numbers;
		}
		long most = 0;
		for (int next = 0; next >= 0;) {
			next = -1;
			for (int k = 0; k < count; k++) {
				if (numbers.get(k) || stored.get(first + k)) {
					continue;
				}
				numbers.set(k);
				long saved = 0;
				for (int p = numbers.nextSetBit(0); p >= 0; p = numbers.nextSetBit(p + 1)) {
					saved -= inside[first + p];
				}
				for (Call site : sites) {
					saved += Math.max(0, shown(site, numbers));
				}
				numbers.clear(k);
				if (saved > most) {
					most = saved;
					next = k;
				}
			}
			if (next >= 0) {
				numbers.set(next);
			}
		}
		if (most < least) {
			numbers.clear();
		}
		return numbers;
	}

	// What a call saves where parameters take numbers, -1 where nothing shows one of its
	// arguments to be an integer.
	private static long shown(Call site, BitSet numbers) {
		long shown = 0;
		for (int k = numbers.nextSetBit(0); k >= 0; k = numbers.nextSetBit(k + 1)) {
			if (site.worth()[k] < 0) {
				return -1;
			}
			shown += site.worth()[k];
		}
		return shown;
	}

	private long worth(Value value) {
		return switch (value.kind()) {
			case BOXED -> value.from() == value.at() ? BOX_SHORT - 1 : BOX;
			case CONSTANT, SMALL -> 0;
			case PLACE -> !this.integers.get(value.place()) ? -1
					: this.raw.get(value.place()) ? box(this.widths[value.place()]) : 0;
			case REFERENCE, BURIED, NUMBER -> -1;
		};
	}

	// The function a place is of.
	private int owner(int place) {
		int at = Arrays.binarySearch(this.base, place);
		at = at < 0 ? -at - 2 : at;
		while (this.base[at + 1] == place) {
			at++;
		}
		return at;
	}

	// A body with some of its calls naming other functions.
	private byte[] renamed(int d, Map<Integer, Integer> calls) {
		byte[] entry = this.entries.get(d);
		List<Instr> code = Objects.requireNonNull(this.bodies[d]).code();
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (Map.Entry<Integer, Integer> call : new TreeMap<>(calls).entrySet()) {
			Instr in = code.get(call.getKey());
			out.write(entry, copied, in.start + 1 - copied);
			WasmSections.writeU(out, call.getValue());
			copied = in.end;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	private static int find(int[] group, int p) {
		while (group[p] != p) {
			group[p] = group[group[p]];
			p = group[p];
		}
		return p;
	}

	private static void join(int[] group, int a, int b) {
		group[find(group, a)] = find(group, b);
	}

	/** The walk that writes a body with the places as they are to be. */
	private final class Writing extends Walk {

		/** What stands in front of an instruction, instead of it, and behind it. */
		final byte[] @Nullable [] front;

		final byte[] @Nullable [] instead;

		final byte[] @Nullable [] behind;

		private boolean changed;

		/** The locals a box, a read and its trap keep their value in, -1 for none yet. */
		private int number = -1;

		private int reference = -1;

		private final List<ValType> added = new ArrayList<>();

		/** The arguments of a call read as integers in front of it, and their widths. */
		private final Map<Integer, Integer> late = new HashMap<>();

		/** The locals the arguments of a call wait in, by their type. */
		private final Map<ValType, List<Integer>> waiting = new HashMap<>();

		Writing(int function) {
			super(function);
			this.front = new byte[this.code.size()][];
			this.instead = new byte[this.code.size()][];
			this.behind = new byte[this.code.size()][];
		}

		private boolean raw(int place) {
			return WasmRawIntegers.this.raw.get(place);
		}

		private int local(ValType type) {
			this.added.add(type);
			return this.locals.size() + this.added.size() - 1;
		}

		private int number() {
			if (this.number < 0) {
				this.number = local(ValType.I64);
			}
			return this.number;
		}

		private void behind(int at, byte[] bytes) {
			if (this.behind[at] != null) {
				throw new IllegalStateException("two values of one instruction");
			}
			this.behind[at] = bytes;
			this.changed = true;
		}

		private void instead(int from, int to, byte[] bytes) {
			Arrays.fill(this.instead, from, to + 1, new byte[0]);
			this.instead[from] = bytes;
			this.changed = true;
		}

		@Override
		void takes(int place, Value value, int asked, boolean calm, int above) {
			if (!raw(place)) {
				reference(value);
				return;
			}
			boolean shown = calm || value.kind() == Kind.PLACE && WasmRawIntegers.this.integers.get(value.place());
			switch (value.kind()) {
				case PLACE, REFERENCE -> {
					if (value.kind() == Kind.PLACE && raw(value.place())) {
						return;
					}
					int width = width(place, value, asked);
					if (shown) {
						behind(value.at(), unbox(width, value.kind() == Kind.PLACE ? local(value) : -1));
					}
					else if (isCall(this.code.get(this.now))) {
						this.late.put(above, width);
					}
					else {
						this.front[this.now] = unbox(width, -1);
						this.changed = true;
					}
				}
				// the number, in the local it is boxed of or on the stack
				case BOXED -> {
					if (value.from() == value.at()) {
						instead(value.at(), value.at(), this.code.get(value.at()).op == Instruction.RETURN_CALL
								? bytes(Instruction.RETURN) : new byte[0]);
					}
					else {
						instead(value.from() + 1, value.at(), new byte[0]);
					}
				}
				case CONSTANT -> {
					ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
					new WasmWriter(out).write(Instruction.I64_CONST).writeSignedLeb128(value.number());
					instead(value.from(), value.at(), out.toByteArray());
				}
				case SMALL -> {
					if (value.number() > I31_BITS) {
						behind(value.at(), bytes(GC, Instruction.I31_GET_S, I64_EXTEND_I32_S));
					}
					else {
						instead(value.at(), value.at(), bytes(I64_EXTEND_I32_S));
					}
				}
				case NUMBER, BURIED -> throw new IllegalStateException("no reference to take a number of");
			}
		}

		@Override
		void reference(Value value) {
			if (value.kind() == Kind.PLACE && raw(value.place())) {
				behind(value.at(), box(WasmRawIntegers.this.widths[value.place()], local(value)));
			}
		}

		@Override
		void tests(Value value) {
			if (value.kind() == Kind.PLACE && raw(value.place())) {
				ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
				WasmWriter writer = new WasmWriter(out);
				if (WasmRawIntegers.this.widths[value.place()] <= I31_BITS) {
					writer.write(Instruction.DROP, Instruction.I32_CONST, 1);
				}
				else {
					writer.write(Instruction.I64_CONST).writeSignedLeb128(1L << I31_BITS - 1);
					writer.write(Instruction.I64_ADD, Instruction.I64_CONST).writeSignedLeb128(1L << I31_BITS);
					writer.write(Instruction.I64_LT_U);
				}
				instead(this.now, this.now, out.toByteArray());
			}
		}

		// The local that has a place's value too, -1 for none.
		private int local(Value value) {
			Instr load = this.code.get(value.at());
			return load.op == Instruction.GET_LOCAL || load.op == Instruction.TEE_LOCAL ? (int) load.a : -1;
		}

		@Override
		void reads(Value value, int width, boolean leaves, int from, int to, boolean narrow, boolean calm) {
			if (value.kind() != Kind.PLACE || !raw(value.place())) {
				return;
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			if (!leaves && WasmRawIntegers.this.widths[value.place()] > width) {
				int kept = local(value);
				if (kept < 0) {
					kept = number();
					out.write(Instruction.TEE_LOCAL);
					WasmSections.writeU(out, kept);
				}
				trap(out, width, kept);
			}
			if (narrow) {
				out.write(Instruction.I32_WRAP_I64);
			}
			instead(from, to, out.toByteArray());
		}

		// The arguments something was seen behind are read in front of the call, where
		// the ones above them wait in locals.
		@Override
		void called(int at, int callee, int[] passed) {
			if (this.late.isEmpty()) {
				return;
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			WasmWriter writer = new WasmWriter(out);
			List<ValType> params = type(callee).params();
			int count = params.size();
			int deepest = this.late.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
			int[] held = new int[deepest + 1];
			Map<ValType, Integer> taken = new HashMap<>();
			for (int above = 0; above <= deepest; above++) {
				int k = count - 1 - above;
				boolean number = !this.late.containsKey(above) && raw(WasmRawIntegers.this.base[callee] + k);
				ValType type = number ? ValType.I64 : params.get(k);
				int nth = taken.merge(type, 1, Integer::sum) - 1;
				List<Integer> locals = this.waiting.computeIfAbsent(type, t -> new ArrayList<>());
				if (locals.size() == nth) {
					locals.add(local(type));
				}
				held[above] = locals.get(nth);
				writer.write(Instruction.SET_LOCAL).writeUnsignedLeb128(held[above]);
			}
			for (int above = deepest; above >= 0; above--) {
				writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(held[above]);
				@Nullable Integer width = this.late.get(above);
				if (width != null) {
					WasmSections.writeRaw(out, unbox(width, held[above]));
				}
			}
			this.front[at] = out.toByteArray();
			this.changed = true;
			this.late.clear();
		}

		@Override
		void answers(int at, int callee, boolean handled) {
			int place = WasmRawIntegers.this.answers[this.function];
			Value value = Value.of(WasmRawIntegers.this.answers[callee], at);
			if (raw(place) != raw(value.place())) {
				ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
				out.write(Instruction.CALL);
				WasmSections.writeU(out, callee);
				WasmSections.writeRaw(out, raw(place) ? unbox(width(place, value, 0), -1)
						: box(WasmRawIntegers.this.widths[value.place()], -1));
				out.write(Instruction.RETURN);
				instead(at, at, out.toByteArray());
			}
		}

		@Override
		void leaves(int opener, int place) {
			if (raw(place)) {
				Instr in = this.code.get(opener);
				BlockType type = Objects.requireNonNull(in.blockType);
				ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
				out.write(this.entry, in.start, type.rawStart() - in.start);
				out.write(ValType.I64.code());
				out.write(this.entry, type.rawEnd(), in.end - type.rawEnd());
				instead(opener, opener, out.toByteArray());
			}
		}

		// Behind a number in a local too: it, or a trap where it is past the field.
		private void trap(ByteArrayOutputStream out, int width, int local) {
			WasmWriter writer = new WasmWriter(out);
			if (width == I31_BITS) {
				writer.write(Instruction.I64_CONST).writeSignedLeb128(I31_SHIFT).write(Instruction.I64_SHL);
				writer.write(Instruction.I64_CONST).writeSignedLeb128(I31_SHIFT).write(Instruction.I64_SHR_S);
			}
			else {
				writer.write(Instruction.I64_EXTEND32_S);
			}
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(local);
			writer.write(I64_NE, Instruction.IF, 0x40, Instruction.UNREACHABLE, Instruction.END);
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(local);
		}

		// Behind a reference, in the local too where there is one: its number, a trap for
		// what is no integer and for one past the field (WasmBoxedReads).
		private byte[] unbox(int width, int local) {
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			WasmWriter writer = new WasmWriter(out);
			if (width <= I31_BITS) {
				writer.write(GC, Instruction.REF_CAST).writeHeapType(Type.I31);
				writer.write(GC, Instruction.I31_GET_S, I64_EXTEND_I32_S);
				return out.toByteArray();
			}
			int held = local;
			if (held < 0) {
				if (this.reference < 0) {
					this.reference = local(ValType.abstractRef(0x6D));
				}
				held = this.reference;
				writer.write(Instruction.TEE_LOCAL).writeUnsignedLeb128(held);
			}
			writer.write(GC, Instruction.REF_TEST).writeHeapType(Type.I31);
			writer.write(Instruction.IF, ValType.I64.code());
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(held);
			writer.write(GC, Instruction.REF_CAST).writeHeapType(Type.I31);
			writer.write(GC, Instruction.I31_GET_S, I64_EXTEND_I32_S, Instruction.ELSE);
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(held);
			writer.write(GC, Instruction.REF_CAST).writeHeapType(WasmRawIntegers.this.box);
			writer.write(GC, Instruction.STRUCT_GET)
				.writeUnsignedLeb128(WasmRawIntegers.this.box)
				.writeUnsignedLeb128(0);
			if (width <= Integer.SIZE) {
				int kept = number();
				writer.write(Instruction.TEE_LOCAL).writeUnsignedLeb128(kept);
				trap(out, Integer.SIZE, kept);
			}
			writer.write(Instruction.END);
			return out.toByteArray();
		}

		// Behind a number, in the local too where there is one: its box.
		private byte[] box(int width, int local) {
			if (width <= I31_BITS) {
				return bytes(Instruction.I32_WRAP_I64, GC, Instruction.I31_REF_NEW);
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			WasmWriter writer = new WasmWriter(out);
			int kept = local >= 0 ? local : number();
			if (local < 0) {
				writer.write(Instruction.TEE_LOCAL).writeUnsignedLeb128(kept);
			}
			writer.write(Instruction.I64_CONST).writeSignedLeb128(I31_SHIFT).write(Instruction.I64_SHL);
			writer.write(Instruction.I64_CONST).writeSignedLeb128(I31_SHIFT).write(Instruction.I64_SHR_S);
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(kept);
			writer.write(Instruction.I64_EQ, Instruction.IF, Type.EQ);
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(kept);
			writer.write(Instruction.I32_WRAP_I64, GC, Instruction.I31_REF_NEW, Instruction.ELSE);
			writer.write(Instruction.GET_LOCAL).writeUnsignedLeb128(kept);
			writer.write(Instruction.CALL).writeUnsignedLeb128(WasmRawIntegers.this.boxer);
			writer.write(Instruction.END);
			return out.toByteArray();
		}

		private static byte[] bytes(int... bytes) {
			byte[] out = new byte[bytes.length];
			for (int i = 0; i < bytes.length; i++) {
				out[i] = (byte) bytes[i];
			}
			return out;
		}

		// The entry, its locals and its instructions as they are to be.
		byte[] write() {
			walk();
			List<ValType> declared = new ArrayList<>();
			for (int x = this.parameters; x < this.locals.size(); x++) {
				boolean number = raw(place(x));
				this.changed |= number;
				declared.add(number ? ValType.I64 : this.locals.get(x));
			}
			if (!this.changed) {
				return this.entry;
			}
			declared.addAll(this.added);
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(this.entry.length);
			WasmCodeModel.writeLocals(out, declared);
			for (int i = 0; i < this.code.size(); i++) {
				Instr in = this.code.get(i);
				byte @Nullable [] first = this.front[i];
				if (first != null) {
					WasmSections.writeRaw(out, first);
				}
				byte @Nullable [] other = this.instead[i];
				if (other == null) {
					out.write(this.entry, in.start, in.end - in.start);
				}
				else {
					WasmSections.writeRaw(out, other);
				}
				byte @Nullable [] more = this.behind[i];
				if (more != null) {
					WasmSections.writeRaw(out, more);
				}
			}
			return out.toByteArray();
		}

	}

	// Whether a body has a place that is to hold a number, or calls a function that takes
	// or answers one.
	private boolean changes(int d, BitSet handing) {
		int own = this.raw.nextSetBit(this.base[this.imported + d]);
		if (own >= 0 && own < this.base[this.imported + d + 1]) {
			return true;
		}
		for (int f : Objects.requireNonNull(this.shapes[d]).called()) {
			if (handing.get(f)) {
				return true;
			}
		}
		return false;
	}

	private byte[] write() {
		int count = this.entries.size();
		BitSet handing = new BitSet();
		for (int f = this.imported; f < this.functionTypes.length; f++) {
			int first = this.raw.nextSetBit(this.base[f]);
			handing.set(f,
					first >= 0 && first < this.base[f] + type(f).params().size() || this.raw.get(this.answers[f]));
		}
		byte[][] written = new byte[count][];
		WasmParallel.forEach(count, WasmParallel.threads(),
				d -> written[d] = this.bodies[d] == null || !changes(d, handing) ? this.entries.get(d)
						: new Writing(this.imported + d).write());
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, count);
		for (byte[] entry : written) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		Map<FuncType, Integer> indices = new LinkedHashMap<>();
		for (int t = this.types.count() - 1; t >= 0; t--) {
			if (this.types.types().get(t) instanceof FuncType type
					&& this.types.groupSize()[this.types.groupOf()[t]] == 1) {
				indices.put(type, t);
			}
		}
		List<byte[]> added = new ArrayList<>();
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, count);
		for (int f = this.imported; f < this.functionTypes.length; f++) {
			FuncType now = type(f);
			List<ValType> params = new ArrayList<>(now.params());
			for (int k = 0; k < params.size(); k++) {
				if (this.raw.get(this.base[f] + k)) {
					params.set(k, ValType.I64);
				}
			}
			FuncType to = new FuncType(List.copyOf(params),
					this.raw.get(this.answers[f]) ? List.of(ValType.I64) : now.results());
			int index = this.functionTypes[f];
			if (!to.equals(now)) {
				@Nullable Integer known = indices.get(to);
				index = known != null ? known : this.types.count() + added.size();
				if (known == null) {
					indices.put(to, index);
					added.add(WasmCodeModel.encodeFuncType(to));
				}
			}
			WasmSections.writeU(functions, index);
		}
		List<Section> rebuilt = new ArrayList<>(this.sections.size());
		for (Section s : this.sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), added));
				case SEC_FUNCTION -> new Section(SEC_FUNCTION, functions.toByteArray());
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

}
