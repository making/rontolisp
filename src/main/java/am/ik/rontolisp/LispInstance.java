package am.ik.rontolisp;

import java.util.Arrays;

/**
 * An instance of a {@code defstruct} type or of a CLOS class (a {@code define-condition}
 * condition included): a {@link LispLayout} plus the slot values, in layout order.
 *
 * <p>
 * An instance is a first-class object rather than a tagged list, so {@code consp} and
 * {@code listp} are nil on it and the printer needs no registry: the layout riding on the
 * value supplies the type name and the slot names, which is what lets
 * {@code #S(POINT :X 1 :Y 2)} and {@code #<PT :X 5>} be produced identically by the
 * interpreter, the JVM backend and the WASM backend. Slots are mutable, because
 * {@code (setf (point-x p) v)} and {@code (setf (slot-value o 'x) v)} write in place.
 *
 * <p>
 * Instances are self-evaluating (CLHS 3.1.2.1.3: an object that is neither a symbol nor a
 * cons evaluates to itself), so one read as a {@code #S(...)} literal survives
 * {@code quote} and backquote with no special casing.
 */
public final class LispInstance implements LispVal {

	/**
	 * CL's {@code *print-level*} cutoff marker (CLHS 22.1.3.12): what a slot prints when
	 * it closes a cycle back onto an instance still being rendered, or when the depth cap
	 * ({@link RenderCycleGuard#MAX_RENDER_DEPTH}) is reached.
	 */
	private static final String DEPTH_MARKER = "#";

	private LispLayout layout;

	private LispVal[] slots;

	/**
	 * Creates an instance over the given layout. The array is taken by reference: the
	 * caller must not retain it.
	 * @param layout the type layout
	 * @param slots the slot values, in layout order
	 */
	public LispInstance(LispLayout layout, LispVal[] slots) {
		this.layout = layout;
		this.slots = slots;
	}

	/**
	 * Creates an instance with every slot set to nil.
	 * @param layout the type layout
	 * @return the fresh instance
	 */
	public static LispInstance ofNilSlots(LispLayout layout) {
		LispVal[] slots = new LispVal[layout.capacity()];
		Arrays.fill(slots, LispNil.INSTANCE);
		return new LispInstance(layout, slots);
	}

	/**
	 * The layout describing this instance's type.
	 * @return the layout
	 */
	public LispLayout layout() {
		return this.layout;
	}

	/**
	 * The number of slots this instance's TYPE declares. The backing array may be longer
	 * ({@link LispLayout#capacity()} reserves room for a {@code change-class}); nothing
	 * outside {@link #becomeLayout} may look past this count.
	 * @return the slot count
	 */
	public int slotCount() {
		return this.layout.slotCount();
	}

	/**
	 * Changes this instance's type IN PLACE ({@code change-class}): the object identity,
	 * and every slot the two layouts share by position, survive. Slots the new layout
	 * adds start nil -- the {@code change-class} expansion fills them from the target's
	 * initforms right after. The backing array grows when the reserved capacity was not
	 * enough, which the interpreter can do (the LispInstance is the identity) and the JVM
	 * backend cannot -- hence {@link LispLayout#capacity()}. A grown array carries its
	 * last two cells to the new end, where {@link LispLayout#TAIL_CELL} and
	 * {@link LispLayout#FUNCALLABLE_CELL} read them: a Gray input stream's parked
	 * character and a funcallable instance's function outlive the change, as on the
	 * compile paths.
	 * @param newLayout the layout to adopt
	 */
	public void becomeLayout(LispLayout newLayout) {
		if (this.slots.length < newLayout.capacity()) {
			LispVal[] grown = Arrays.copyOf(this.slots, newLayout.capacity());
			Arrays.fill(grown, this.slots.length, grown.length, LispNil.INSTANCE);
			int tail = Math.min(-LispLayout.FUNCALLABLE_CELL, this.slots.length - this.layout.slotCount());
			for (int i = 1; i <= tail; i++) {
				grown[this.slots.length - i] = LispNil.INSTANCE;
			}
			for (int i = 1; i <= tail; i++) {
				grown[grown.length - i] = this.slots[this.slots.length - i];
			}
			this.slots = grown;
		}
		this.layout = newLayout;
	}

	/**
	 * Gives this instance a new layout with the given declared slot values -- the
	 * interpreter's update of an instance whose class was redefined (CLHS 4.3.6): the
	 * object identity survives, and the cells past the declared slots (a funcallable
	 * instance's function, a Gray stream's pushback) keep their values.
	 * @param newLayout the layout
	 * @param declared the declared slot values, in the new layout's order
	 */
	public void replaceStorage(LispLayout newLayout, LispVal[] declared) {
		LispVal[] storage = new LispVal[Math.max(newLayout.capacity(), declared.length)];
		Arrays.fill(storage, LispNil.INSTANCE);
		System.arraycopy(declared, 0, storage, 0, declared.length);
		int tail = Math.min(-LispLayout.FUNCALLABLE_CELL, this.slots.length - this.layout.slotCount());
		for (int i = 1; i <= tail && storage.length - i >= declared.length; i++) {
			storage[storage.length - i] = this.slots[this.slots.length - i];
		}
		this.slots = storage;
		this.layout = newLayout;
	}

	/**
	 * The function a funcallable instance calls ({@link LispLayout#FUNCALLABLE_CELL}), or
	 * null when this instance is not funcallable or has none installed yet.
	 * @return the installed function, or null
	 */
	public @org.jspecify.annotations.Nullable LispVal funcallableFunction() {
		if (!this.layout.funcallable()) {
			return null;
		}
		LispVal function = this.slots[this.slots.length + LispLayout.FUNCALLABLE_CELL];
		return function instanceof LispNil ? null : function;
	}

	/**
	 * The length of the backing storage: the declared slots plus the cells the layout
	 * reserved past them ({@link LispLayout#capacity()}), which a negative index counts
	 * back from ({@link LispLayout#TAIL_CELL}).
	 * @return the storage length
	 */
	public int cellCount() {
		return this.slots.length;
	}

	/**
	 * Reads a slot by 0-based index.
	 * @param index the slot index
	 * @return the slot value
	 * @throws IndexOutOfBoundsException when the index is outside the layout
	 */
	public LispVal slot(int index) {
		return this.slots[index];
	}

	/**
	 * Writes a slot by 0-based index.
	 * @param index the slot index
	 * @param value the new value
	 * @throws IndexOutOfBoundsException when the index is outside the layout
	 */
	public void setSlot(int index, LispVal value) {
		this.slots[index] = value;
	}

	/**
	 * A shallow copy sharing the layout (the {@code copy-<name>} copier).
	 * @return a fresh instance with the same layout and slot values
	 */
	public LispInstance shallowCopy() {
		return new LispInstance(this.layout, this.slots.clone());
	}

	/**
	 * Whether this instance's type is the given tag.
	 * @param tag the instance tag ({@code %struct-<name>} / {@code %class-<name>})
	 * @return true when the layout carries that tag
	 */
	public boolean hasTag(String tag) {
		return this.layout.tag().equals(tag);
	}

	@Override
	public String print() {
		return render(true);
	}

	@Override
	public String display() {
		return render(false);
	}

	// Whether this is a class of one of the standard metaclasses, holding its name: what
	// find-class answers for the name. A class of a program's own metaclass is not told
	// here, where no registry says what its class descends from.
	boolean isNamedClass() {
		String metaclass = this.layout.printName();
		return this.layout.kind() == LispLayout.Kind.CLASS && this.slots.length > 0
				&& (this.slots[0] instanceof LispSymbol || this.slots[0] instanceof LispTrue)
				&& (ClosRegistry.STANDARD_CLASS_NAME.equals(metaclass)
						|| ClosRegistry.BUILT_IN_CLASS_NAME.equals(metaclass) || "STRUCTURE-CLASS".equals(metaclass));
	}

	// A class name spelled to read as itself whatever package is current: a bare name is
	// cl's or cl-user's, and cl-user reads both.
	private static String nameReadAnywhere(LispVal name) {
		if (!(name instanceof LispSymbol symbol)) {
			return LispNames.CL_PKG + ":T";
		}
		return symbol.qualifiedName() == null && !symbol.isKeyword() && !symbol.name().startsWith("#:")
				? LispNames.CL_USER_PKG + "::" + symbol.print() : symbol.print();
	}

	/**
	 * Renders the instance in {@code #S(NAME :SLOT value ...)} or
	 * {@code #<NAME :SLOT value ...>} syntax. The {@code #S}/{@code #<} frame and the
	 * colon on each slot key are literal syntax and so are emitted under {@code princ}
	 * too (CLHS 22.1.3.12); only the slot VALUES follow the ambient escape mode. The
	 * exception is a PATHNAME (CLHS 22.1.3.11): {@code prin1} writes
	 * {@code #P"namestring"} and {@code princ} writes the bare namestring, with no slot
	 * syntax at all.
	 * @param escape true for the readable form ({@code prin1}), false for {@code princ}
	 * @return the printed text
	 */
	private String render(boolean escape) {
		// In a form printed to be read back, an instance its data reaches twice is one
		// object under a label (ReadBackLabels).
		ReadBackLabels labels = RenderCycleGuard.labels();
		String label = (labels != null) ? labels.label(this) : null;
		if (label == null) {
			return renderUnlabelled(escape);
		}
		return ReadBackLabels.isReference(label) ? label : label + renderUnlabelled(escape);
	}

	/**
	 * Whether the rendering of this instance renders its slots: not a pathname's, whose
	 * slot is its namestring, an opaque value's or, where a text is printed to be read
	 * back, a class object's, which prints as the evaluation that answers it.
	 * @return whether a slot's value is rendered inside this instance's rendering
	 */
	boolean rendersItsSlots() {
		return this.layout.kind() != LispLayout.Kind.PATHNAME && this.layout.kind() != LispLayout.Kind.OPAQUE
				&& !printsBare() && !isNamedClass();
	}

	/**
	 * Whether this prints as its type's name alone for its layout's sake
	 * ({@link LispLayout#bare()}): not where a text is printed to be read back, which has
	 * the slots.
	 */
	private boolean printsBare() {
		return this.layout.bare() && !RenderCycleGuard.readingBack();
	}

	private String renderUnlabelled(boolean escape) {
		if (this.layout.kind() == LispLayout.Kind.PATHNAME) {
			return escape ? "#P" + this.slots[0].print() : this.slots[0].display();
		}
		// An OPAQUE layout (the %STREAM value) prints its tag alone -- no slot syntax in
		// either escape mode. The HANDLE slot is backend-local (a table index here, a
		// WASI
		// fd there, a wasm linear-memory address) and must never reach the output
		// (.kb/emitted-output-determinism.md); the same text as the async stream tag and
		// both compiled backends.
		if (this.layout.kind() == LispLayout.Kind.OPAQUE || printsBare()) {
			return "#<" + this.layout.printName() + ">";
		}
		// A class object in a program printed to be read back (RenderCycleGuard.readBack)
		// is the read-time evaluation that answers it: a specializer written
		// #.(class-of 1) holds the class, and its #<BUILT-IN-CLASS ...> reads on no path.
		if (escape && RenderCycleGuard.readingBack() && isNamedClass()) {
			return "#.(CL:FIND-CLASS '" + nameReadAnywhere(this.slots[0]) + ")";
		}
		// The cycle guard (RenderCycleGuard, shared with the cons and array renderers):
		// an instance whose slots reach back to an instance still being rendered would
		// recurse without end (a scene graph's parent/children pair is the everyday
		// case), so an instance already on the current rendering path -- and the frame
		// that would exceed the depth cap -- prints as "#", the *print-level* cutoff
		// marker, instead of overflowing the stack. Identity, not equality: the same
		// instance REACHABLE twice on a finite path renders twice.
		if (!RenderCycleGuard.enter(this)) {
			return DEPTH_MARKER;
		}
		try {
			LispSymbol type = this.layout.type();
			StringBuilder sb = new StringBuilder(this.layout.openDelimiter())
				.append(escape ? type.print() : type.display());
			boolean barredKeys = escape || !this.layout.namedKeys();
			for (int i = 0; i < this.layout.slotCount(); i++) {
				String name = this.layout.slotNames().get(i);
				sb.append(" :")
					.append(barredKeys ? LispSymbol.keywordMemberPrint(name) : name)
					.append(' ')
					.append(escape ? this.slots[i].print() : this.slots[i].display());
			}
			return sb.append(this.layout.closeDelimiter()).toString();
		}
		finally {
			RenderCycleGuard.exit();
		}
	}

	// The identity arm is what makes a CYCLIC instance graph comparable at all: a slot
	// pointing back at the instance ends the recursion here instead of running out of
	// stack. Two DISTINCT cyclic graphs are still undefined (as in ANSI).
	@Override
	public boolean equals(Object o) {
		if (this == o) {
			return true;
		}
		return o instanceof LispInstance other && this.layout.tag().equals(other.layout.tag())
				&& Arrays.equals(this.slots, 0, slotCount(), other.slots, 0, other.slotCount());
	}

	@Override
	public int hashCode() {
		int hash = this.layout.tag().hashCode();
		for (int i = 0; i < slotCount(); i++) {
			hash = 31 * hash + this.slots[i].hashCode();
		}
		return hash;
	}

	@Override
	public String toString() {
		return "LispInstance[" + this.layout.tag() + ", slots="
				+ Arrays.toString(Arrays.copyOf(this.slots, slotCount())) + "]";
	}

}
