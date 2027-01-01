package am.ik.rontolisp;

import java.util.List;

/**
 * The immutable shape descriptor of a {@code defstruct} or {@code defclass} type: the
 * instance tag, the name as printed, the kind, the ordered slot base names and the slot
 * initforms.
 *
 * <p>
 * A layout is what makes an instance <em>self-describing</em>. Every instance value
 * carries a reference to its layout, so rendering an instance never needs a registry
 * lookup: the interpreter reads {@link #slotNames()} straight off the value, the JVM
 * backend bakes the layout as a {@code String[]} constant that sits in slot 0 of the
 * instance array, and the WASM backend bakes it as a linear-memory record whose address
 * sits in field 0 of the instance struct. That is why {@code #S(POINT :X 1 :Y 2)} and
 * {@code #<PT :X 5>} can be produced by one fixed-size loop per backend instead of three
 * hand-written tag-to-slot-name lookup tables that would have to agree byte for byte.
 *
 * <p>
 * Layouts are registered in {@link ClosRegistry} (one per evaluator, one per compilation)
 * and are interned there, so instance-of tests compare layout identity rather than tag
 * text.
 *
 * @param tag the instance tag symbol name, {@code %struct-<name>} or
 * {@code %class-<name>}
 * @param printName the type's name in its symbol's canonical spelling, i.e. the tag
 * without its prefix ({@code GEO::PT}); {@link #type()} is the symbol, which prints
 * @param kind whether instances print in {@code #S(...)} or {@code #<...>} syntax
 * @param slotNames the package-stripped slot names, in layout order (for a class:
 * inherited slots first)
 * @param initforms the per-slot default expressions, in the same order as
 * {@code slotNames}
 * @param capacity how many cells an instance RESERVES room for -- normally
 * {@code slotNames.size()}, but wider when {@code change-class} can turn an instance of
 * this type into one of a descendant (see {@link #withCapacity}), or when the type keeps
 * MACHINERY beside its declared slots ({@link #SYNONYM_STREAM}'s reader closure, a Gray
 * input stream's pushback at {@link #TAIL_CELL}). The cells past {@code slotNames.size()}
 * are addressable by {@code %obj-new}/{@code %obj-ref} / {@code %obj-set} and invisible
 * to printing, {@code equal} and slot introspection
 * @param funcallable whether an instance is a FUNCALLABLE instance (its class descends
 * from {@code closer-mop:funcallable-standard-object}): {@code functionp} answers t for
 * it, and calling it calls the function in its {@link #FUNCALLABLE_CELL}
 * @param namedKeys whether a slot key prints as the type's name does ({@link Keys#NAME})
 * and not as the keyword Common Lisp's is
 * @param bare whether an instance prints as its type's name alone, as one of
 * {@link Kind#OPAQUE} does, and no {@code #S} a running program reads names the type: its
 * slots are another language's fields ({@link LispNames#DEFSTRUCT_BARE}). A
 * {@link Kind#STRUCT} in all else
 */
public record LispLayout(String tag, String printName, Kind kind, List<String> slotNames, List<LispVal> initforms,
		int capacity, boolean funcallable, boolean namedKeys, boolean bare) {

	/**
	 * How slot keys print, of one layout or of every layout of a program: what the
	 * printers, and the frames {@code %obj-print-frame} hands the printing walks, tell
	 * apart. A program whose slot names need no bars takes none of it.
	 */
	public enum Keys {

		/** No slot's name needs {@code |...|} bars: a key is the name's text. */
		TEXT,
		/**
		 * A key is a keyword, which has its bars under {@code princ} too:
		 * {@code #S(KS :|k l| 1)}.
		 */
		KEYWORD,
		/**
		 * A key is written as the type's name is, with bars under {@code prin1} alone:
		 * {@code #S(point :point-x 1)} under {@code princ}. A front end whose symbols are
		 * lowercase asks for it ({@link LispNames#DEFSTRUCT_NAMED_KEYS}).
		 */
		NAME,
		/** {@link #KEYWORD} for some layouts and {@link #NAME} for others. */
		BOTH;

		/**
		 * What prints the keys of both.
		 * @param other the other rule
		 * @return the rule covering this one and the other
		 */
		public Keys and(Keys other) {
			return this == other || other == TEXT ? this : this == TEXT ? other : BOTH;
		}

		/**
		 * What prints the keys of every layout.
		 * @param layouts the layouts
		 * @return the rule covering each one's
		 */
		public static Keys of(Iterable<LispLayout> layouts) {
			Keys keys = TEXT;
			for (LispLayout layout : layouts) {
				keys = keys.and(layout.keys());
			}
			return keys;
		}

	}

	/** Whether a layout describes a {@code defstruct} type or a CLOS class. */
	public enum Kind {

		/**
		 * A {@code defstruct} type; instances print as {@code #S(NAME :SLOT value ...)}.
		 */
		STRUCT,
		/**
		 * A {@code defclass} / {@code define-condition} type; instances print as
		 * {@code #<NAME :SLOT value ...>}.
		 */
		CLASS,
		/**
		 * The built-in pathname type ({@link #PATHNAME}, the one layout of this kind): an
		 * instance carries its namestring in slot 0 and prints as {@code #P"namestring"}
		 * under {@code prin1} and as the bare namestring under {@code princ} (CLHS
		 * 22.1.3.11), never in the slot-name syntax of the other two kinds.
		 */
		PATHNAME,
		/**
		 * The built-in opaque type ({@link #STREAM}, the one layout of this kind): the
		 * declared slots are machinery the printed form must not carry -- the {@code
		 * %STREAM} handle is backend-local (a table index here, a WASI fd there, a linear
		 * memory address on wasm), and printing one breaks
		 * {@code .kb/emitted-output-determinism.md}. An OPAQUE instance prints as
		 * {@code #<NAME>} with NO slot syntax in either escape mode, while the slots stay
		 * fully visible to {@code %obj-ref} and {@code equal}.
		 */
		OPAQUE

	}

	/** The instance-tag prefix of a {@code defstruct} type. */
	public static final String STRUCT_TAG_PREFIX = "%struct-";

	/** The instance-tag prefix of a CLOS class. */
	public static final String CLASS_TAG_PREFIX = "%class-";

	/**
	 * The instance tag of the built-in pathname type. Spelled in upper case so prelude
	 * Lisp can quote it literally ({@code (%obj-is x '%PATHNAME)}) -- the reader upcases
	 * source symbols, so a mixed-case tag would be unspellable there.
	 */
	public static final String PATHNAME_TAG = "%PATHNAME";

	/**
	 * The layout of every pathname value: one slot holding the namestring. A FIXED layout
	 * rather than a registered type -- like the slot-unbound marker it is seeded into
	 * {@code ClosRegistry.layoutsByTag} as a LAYOUT ONLY (never a class, never a struct),
	 * so it joins no {@code typep} tag table and no {@code structure-object} /
	 * {@code standard-object} enumeration, while {@code %obj-new}/{@code %obj-is} resolve
	 * the tag on every backend. Being a constant is what lets {@code LispReader} build a
	 * {@code #P"..."} literal with no registry in scope.
	 */
	public static final LispLayout PATHNAME = new LispLayout(PATHNAME_TAG, "PATHNAME", Kind.PATHNAME,
			List.of("NAMESTRING"), List.of(LispNil.INSTANCE), 1);

	/**
	 * The instance tag of the built-in synonym-stream type, spelled in upper case for the
	 * same reason as {@link #PATHNAME_TAG}: prelude Lisp quotes it literally
	 * ({@code (%obj-is s '%SYNONYM-STREAM)}) and the reader upcases source symbols.
	 */
	public static final String SYNONYM_STREAM_TAG = "%SYNONYM-STREAM";

	/**
	 * The layout of every synonym-stream value: ONE declared slot holding the symbol
	 * {@code make-synonym-stream} was given, plus ONE reserved cell (hence capacity 2)
	 * holding the per-operation READER -- a zero-argument closure over a read of that
	 * variable, which is how "the symbol's current value, dynamic binding included"
	 * becomes a first-class value on all four backends. The reader is machinery, not a
	 * slot: it is outside {@link #slotNames()}, so it never reaches the printers (a
	 * synonym stream prints as {@code #<SYNONYM-STREAM :SYMBOL *STANDARD-OUTPUT*>} on
	 * every backend, where the closure itself prints differently) nor {@code equal}.
	 *
	 * <p>
	 * A FIXED layout, seeded into {@code ClosRegistry.layoutsByTag} as a LAYOUT ONLY like
	 * {@link #PATHNAME}, so {@code %obj-new}/{@code %obj-is} resolve the tag on every
	 * backend while the type joins no {@code typep} tag table and no
	 * {@code structure-object} / {@code standard-object} enumeration.
	 */
	public static final LispLayout SYNONYM_STREAM = new LispLayout(SYNONYM_STREAM_TAG, "SYNONYM-STREAM", Kind.CLASS,
			List.of("SYMBOL"), List.of(LispNil.INSTANCE), 2);

	/**
	 * The instance tag of the built-in OPEN-STREAM type, spelled in upper case for the
	 * same reason as {@link #PATHNAME_TAG}: prelude Lisp quotes it literally
	 * ({@code (%obj-is s '%STREAM)}) and the reader upcases source symbols.
	 */
	public static final String STREAM_TAG = "%STREAM";

	/**
	 * The layout of every OPEN stream value -- what {@code open},
	 * {@code make-string-input-stream}, {@code make-string-output-stream} and the socket
	 * constructors answer. Slot 0 is the BACKEND HANDLE the I/O primitives act on (a
	 * stream table index on the interpreter and the JVM, a WASI file descriptor or a
	 * string stream's GC record on the wasm backends); slot 1 is the {@link Kinds}
	 * keyword saying which kind of stream it is, which is what lets
	 * {@code (typep s 'file-stream)} and {@code (typep s 'string-stream)} be told apart
	 * identically on all four backends.
	 *
	 * <p>
	 * The handle is a DECLARED slot rather than machinery so {@code equal} keeps CL's
	 * "two streams are the same only when they are the same stream" -- a kind-only layout
	 * would make any two file streams {@code equal}. The handle is nevertheless
	 * backend-local (a WASI fd is not a table index, and a wasm string stream has no
	 * number at all), so the layout is {@link Kind#OPAQUE}: the printers answer the plain
	 * {@code #<STREAM>} tag with no slots on every backend, the same text the async
	 * stream values already carried, and the handle never reaches the output
	 * ({@code .kb/emitted-output-determinism.md}).
	 *
	 * <p>
	 * A FIXED layout, seeded into {@code ClosRegistry.layoutsByTag} as a LAYOUT ONLY like
	 * {@link #PATHNAME} and {@link #SYNONYM_STREAM}, so {@code %obj-new}/{@code %obj-is}
	 * resolve the tag on every backend while the type joins no {@code typep} tag table
	 * and no {@code structure-object} / {@code standard-object} enumeration.
	 *
	 * <p>
	 * FOUR reserved cells past the declared slots, hence capacity 6:
	 * {@link #STREAM_CLOSED_CELL}, the wasm backends' CLOSED mark (a WASI descriptor has
	 * no stream table behind it and is reused by the next {@code open}, so whether a
	 * stream is still open is a fact about the VALUE there, not the handle),
	 * {@link #STREAM_PUSHBACK_CELL}, the character {@code unread-char} parked,
	 * {@link #STREAM_PATH_CELL}, the namestring a file stream was opened with, and
	 * {@link #STREAM_ABILITY_CELL}, what the stream can do.
	 */
	public static final LispLayout STREAM = new LispLayout(STREAM_TAG, "STREAM", Kind.OPAQUE, List.of("HANDLE", "KIND"),
			List.of(LispNil.INSTANCE, LispNil.INSTANCE), 6);

	/**
	 * The instance tag of the built-in readtable type, spelled in upper case for the same
	 * reason as {@link #PATHNAME_TAG}: prelude Lisp quotes it literally
	 * ({@code (%obj-is x '%READTABLE)}) and the reader upcases source symbols.
	 */
	public static final String READTABLE_TAG = "%READTABLE";

	/**
	 * The layout of every readtable value ({@code .kb/readtables.md}): slot 0 the
	 * {@code readtable-case} keyword, slot 1 an {@code eql} hash table from a character
	 * to its syntax entry, holding ONLY the characters whose syntax differs from the
	 * standard one -- so the standard readtable is an empty table and a copy of it costs
	 * nothing. The entries are prelude Lisp's to read and write on every backend; the
	 * interpreter's reader reads them through {@code eval/ReadtableSyntax}.
	 *
	 * <p>
	 * {@link Kind#OPAQUE}: a readtable prints as {@code #<READTABLE>} on every backend,
	 * the table's contents never reach the output. A FIXED layout, seeded into
	 * {@code ClosRegistry.layoutsByTag} as a LAYOUT ONLY like {@link #PATHNAME}.
	 */
	public static final LispLayout READTABLE = new LispLayout(READTABLE_TAG, "READTABLE", Kind.OPAQUE,
			List.of("CASE", "CHARS"), List.of(LispNil.INSTANCE, LispNil.INSTANCE), 2);

	/**
	 * The instance tag of the built-in random-state type, spelled in upper case for the
	 * same reason as {@link #PATHNAME_TAG}.
	 */
	public static final String RANDOM_STATE_TAG = "%RANDOM-STATE";

	/**
	 * The layout of every random-state value ({@code .kb/random.md}): cell 0 is the seed
	 * its next draw starts from, an integer, or nil before the first one. A cell and no
	 * slot, whose name every module that reads would hold. {@link Kind#OPAQUE} and a
	 * LAYOUT ONLY like {@link #READTABLE}.
	 */
	public static final LispLayout RANDOM_STATE = new LispLayout(RANDOM_STATE_TAG, "RANDOM-STATE", Kind.OPAQUE,
			List.of(), List.of(), 1);

	/**
	 * The names of the {@link Kind#OPAQUE} layouts: what their values print, whether the
	 * program spells it or not.
	 */
	public static final java.util.Set<String> OPAQUE_NAMES = java.util.Set.of(STREAM.printName(), READTABLE.printName(),
			RANDOM_STATE.printName());

	/**
	 * The reserved {@link #STREAM} cell the wasm backends' {@code close} sets to t, and
	 * that their {@code open-stream-p} and a second {@code close} read
	 * ({@code .kb/read-load-streams.md}, "A stream is a VALUE, not a handle"). The
	 * interpreter and the JVM answer from their stream table and never touch it.
	 */
	public static final int STREAM_CLOSED_CELL = 2;

	/**
	 * The reserved {@link #STREAM} cell holding the character {@code unread-char} pushed
	 * back onto this stream, nil when none is: the pushback lives on the stream it
	 * belongs to, as in CL, so it dies with the value and never blocks another stream.
	 * Shared verbatim by the interpreter ({@code Environment}) and the compile paths'
	 * {@code unread-char.lisp}, which writes the index as a literal.
	 */
	public static final int STREAM_PUSHBACK_CELL = 3;

	/**
	 * The reserved {@link #STREAM} cell holding the namestring a FILE stream was opened
	 * with, nil on every other stream: a file stream is a pathname designator, and
	 * {@code pathname} answers it even after the close, so it lives on the value rather
	 * than in a table keyed by a handle the next {@code open} may reuse
	 * ({@code .kb/pathnames.md}, "A file stream is a pathname designator"). The
	 * interpreter's {@code open} always fills it; the compile paths fill it only where
	 * the program can read it ({@code LispMacroExpander.recordingStreamPath}). Read by
	 * the prelude's {@code namestring}, which writes the index as a literal.
	 */
	public static final int STREAM_PATH_CELL = 4;

	/**
	 * The reserved {@link #STREAM} cell holding what the stream can do, as
	 * {@link Abilities} bits, nil where a producer states nothing (a socket, a request
	 * body): a stream operator refuses a stream without the abilities it needs
	 * ({@code compiler.StreamOperandChecks}). On the value because a wasm stream has no
	 * table entry to ask, and a descriptor is reused by the next {@code open}.
	 */
	public static final int STREAM_ABILITY_CELL = 5;

	/**
	 * The bits of {@link #STREAM_ABILITY_CELL}: a direction and an element, each stream
	 * having at least one of each.
	 */
	public static final class Abilities {

		private Abilities() {
		}

		/** Reads. */
		public static final int INPUT = 1;

		/** Writes. */
		public static final int OUTPUT = 2;

		/** Moves characters. */
		public static final int CHARACTER = 4;

		/** Moves bytes. */
		public static final int BINARY = 8;

		/**
		 * What a stream of this kind can do whatever opened it.
		 * @param kind one of {@link Kinds}
		 * @return the bits, 0 when the kind alone does not say
		 */
		public static int ofKind(String kind) {
			return switch (kind) {
				case Kinds.STRING_INPUT -> INPUT | CHARACTER;
				case Kinds.STRING_OUTPUT -> OUTPUT | CHARACTER;
				case Kinds.STANDARD, Kinds.STANDARD_OUTPUT -> OUTPUT | CHARACTER | BINARY;
				case Kinds.STANDARD_INPUT -> INPUT | CHARACTER | BINARY;
				case Kinds.TERMINAL -> INPUT | OUTPUT | CHARACTER | BINARY;
				default -> 0;
			};
		}

	}

	/**
	 * The literal {@code %obj-ref} / {@code %obj-set} index of an instance's LAST storage
	 * cell: a negative index counts from the end of the storage, not from the declared
	 * slots. Every class descending from {@code rontolisp:fundamental-input-stream}
	 * reserves one cell past its declared slots ({@code ClosRegistry.registerClass}), and
	 * {@code gray.lisp}'s default {@code stream-unread-char} parks the character there,
	 * so the pushback lives on the instance it was unread onto. Counting from the end
	 * keeps the index one literal across classes of different widths, and keeps it past
	 * every declared slot of a {@code change-class} target, whose reservation widens the
	 * storage to the target's capacity.
	 */
	public static final int TAIL_CELL = -1;

	/**
	 * The literal {@code %obj-ref} / {@code %obj-set} index of the cell holding a
	 * funcallable instance's function
	 * ({@code closer-mop:set-funcallable-instance-function} stores it, every backend's
	 * call path reads it): the cell before the {@link #TAIL_CELL}. A funcallable layout
	 * reserves both cells ({@link #asFuncallable}), so a class that is also a Gray input
	 * stream keeps its pushback at the tail beside the function, and counting from the
	 * end keeps the index one literal across classes and past a {@code change-class}
	 * target's slots.
	 */
	public static final int FUNCALLABLE_CELL = -2;

	/**
	 * The {@code KIND} slot values of {@link #STREAM}, one keyword per stream kind. They
	 * are compared with {@code equal} (the keyword is a plain interned name on every
	 * backend), and the two type tests that read them are
	 * {@code LispMacroExpander.makeTypeTest}'s {@code FILE-STREAM} and
	 * {@code STRING-STREAM} arms.
	 */
	public static final class Kinds {

		private Kinds() {
		}

		/** A stream {@code open} answers: {@code file-stream}. */
		public static final String FILE = ":FILE";

		/** A {@code make-string-input-stream} stream: {@code string-stream}. */
		public static final String STRING_INPUT = ":STRING-INPUT";

		/** A {@code make-string-output-stream} stream: {@code string-stream}. */
		public static final String STRING_OUTPUT = ":STRING-OUTPUT";

		/** A connected TCP/TLS socket stream. */
		public static final String SOCKET = ":SOCKET";

		/** A listening TCP/TLS server socket. */
		public static final String SOCKET_SERVER = ":SOCKET-SERVER";

		/** A buffered HTTP request body stream. */
		public static final String BODY = ":BODY";

		/**
		 * A process standard stream named by a reserved handle -- the value
		 * {@code *error-output*} holds. The {@code t} designator is NOT one of these: it
		 * stays a designator rather than a value.
		 */
		public static final String STANDARD = ":STANDARD";

		/**
		 * The process standard OUTPUT as a value over the {@code t} designator, which is
		 * its handle: what {@code *standard-output*} holds at the root, and a Clojure
		 * program's {@code *out*} where the variable still holds {@code t} -- Clojure's
		 * {@code true}. Every operation resolves it to {@code t}, so no backend writes
		 * through a handle of its own.
		 */
		public static final String STANDARD_OUTPUT = ":STANDARD-OUTPUT";

		/**
		 * The process standard INPUT as a value over the {@code t} designator:
		 * {@code *standard-input*}'s root value and a Clojure program's {@code *in*}
		 * ({@link #STANDARD_OUTPUT}'s input twin).
		 */
		public static final String STANDARD_INPUT = ":STANDARD-INPUT";

		/**
		 * The process standard input and output together as a value over the {@code t}
		 * designator: {@code *terminal-io*}'s first value in a program that gives it
		 * another ({@code compiler.TerminalDesignators}).
		 */
		public static final String TERMINAL = ":TERMINAL";

	}

	/**
	 * Canonicalizes the collections so a layout is deeply immutable.
	 * @param tag the instance tag symbol name
	 * @param printName the type name as printed
	 * @param kind the printing kind
	 * @param slotNames the slot base names in layout order
	 * @param initforms the slot initforms in layout order
	 * @param capacity the reserved slot count (at least {@code slotNames.size()})
	 * @param funcallable whether instances are funcallable
	 * @param namedKeys whether a slot key prints as the type's name does
	 * ({@link Keys#NAME})
	 * @param bare whether an instance prints as its type's name alone
	 */
	public LispLayout {
		slotNames = List.copyOf(slotNames);
		initforms = List.copyOf(initforms);
		capacity = Math.max(capacity, slotNames.size());
	}

	/**
	 * A layout whose instances are not funcallable.
	 * @param tag the instance tag symbol name
	 * @param printName the type name as printed
	 * @param kind the printing kind
	 * @param slotNames the slot base names in layout order
	 * @param initforms the slot initforms in layout order
	 * @param capacity the reserved slot count (at least {@code slotNames.size()})
	 */
	public LispLayout(String tag, String printName, Kind kind, List<String> slotNames, List<LispVal> initforms,
			int capacity) {
		this(tag, printName, kind, slotNames, initforms, capacity, false, false, false);
	}

	/**
	 * Builds the layout of a {@code defstruct} type.
	 * @param structName the canonical struct name (as spelled in the defstruct)
	 * @param slotNames the package-stripped slot names in declaration order
	 * @param initforms the slot initforms in declaration order
	 * @return the struct layout
	 */
	public static LispLayout ofStruct(String structName, List<String> slotNames, List<LispVal> initforms) {
		return new LispLayout(STRUCT_TAG_PREFIX + structName, structName, Kind.STRUCT, slotNames, initforms,
				slotNames.size());
	}

	/**
	 * Builds the layout of a CLOS class.
	 * @param className the canonical class name
	 * @param slotNames the package-stripped slot names, inherited slots first
	 * @param initforms the slot initforms in the same order
	 * @return the class layout
	 */
	public static LispLayout ofClass(String className, List<String> slotNames, List<LispVal> initforms) {
		return new LispLayout(CLASS_TAG_PREFIX + className, className, Kind.CLASS, slotNames, initforms,
				slotNames.size());
	}

	/**
	 * The same layout with a wider reserved slot count. {@code change-class} turns an
	 * instance into one of a DESCENDANT class in place, and on the JVM the instance IS
	 * its {@code Object[]}, which cannot grow without losing object identity -- so every
	 * class a {@code change-class} target descends from reserves the target's slot count
	 * up front. The reservation is per program: only classes actually named by a
	 * {@code change-class} in the source widen anything.
	 * @param reserved the new reserved slot count (ignored when narrower than the
	 * current)
	 * @return the widened layout
	 */
	public LispLayout withCapacity(int reserved) {
		return reserved <= this.capacity ? this : new LispLayout(this.tag, this.printName, this.kind, this.slotNames,
				this.initforms, reserved, this.funcallable, this.namedKeys, this.bare);
	}

	/**
	 * The same layout printed under another type name: an earlier definition of a class
	 * prints as the class.
	 * @param name the type name as printed
	 * @return the layout with that name
	 */
	public LispLayout printedAs(String name) {
		return new LispLayout(this.tag, name, this.kind, this.slotNames, this.initforms, this.capacity,
				this.funcallable, this.namedKeys, this.bare);
	}

	/**
	 * The same layout marked funcallable, reserving the {@link #FUNCALLABLE_CELL} and the
	 * {@link #TAIL_CELL} past its declared slots.
	 * @return the funcallable layout
	 */
	public LispLayout asFuncallable() {
		return new LispLayout(this.tag, this.printName, this.kind, this.slotNames, this.initforms,
				Math.max(this.capacity, slotCount() - FUNCALLABLE_CELL), true, this.namedKeys, this.bare);
	}

	/**
	 * The same layout printing a slot key as the type's name prints ({@link Keys#NAME}).
	 * @return the layout with named keys
	 */
	public LispLayout withNamedKeys() {
		return new LispLayout(this.tag, this.printName, this.kind, this.slotNames, this.initforms, this.capacity,
				this.funcallable, true, this.bare);
	}

	/**
	 * The same layout printing as its type's name alone ({@link #bare()}).
	 * @return the bare layout
	 */
	public LispLayout asBare() {
		return new LispLayout(this.tag, this.printName, this.kind, this.slotNames, this.initforms, this.capacity,
				this.funcallable, this.namedKeys, true);
	}

	/**
	 * The type's name, a symbol: what an instance leads with where it prints, and what
	 * {@code type-of} answers.
	 * @return the symbol
	 */
	public LispSymbol type() {
		return new LispSymbol(this.printName);
	}

	/**
	 * The number of slots an instance of this layout holds.
	 * @return the slot count
	 */
	public int slotCount() {
		return this.slotNames.size();
	}

	/**
	 * The 0-based index of a slot by its package-stripped base name.
	 * @param baseName the slot base name
	 * @return the index, or {@code -1} when this layout has no such slot
	 */
	public int slotIndex(String baseName) {
		return this.slotNames.indexOf(baseName);
	}

	/**
	 * How this layout's slot keys print: {@link Keys#TEXT} where no slot's name needs
	 * {@code |...|} bars, whatever the layout asks for.
	 * @return the rule, never {@link Keys#BOTH}
	 */
	public Keys keys() {
		if (this.bare) {
			return Keys.TEXT;
		}
		for (String name : this.slotNames) {
			if (LispSymbol.requiresEscape(name)) {
				return this.namedKeys ? Keys.NAME : Keys.KEYWORD;
			}
		}
		return Keys.TEXT;
	}

	/**
	 * The text opening an instance of this layout: {@code "#S("}, {@code "#<"} or
	 * {@code "#P"} (the pathname renderer never appends slot names after it).
	 * @return the opening delimiter
	 */
	public String openDelimiter() {
		return switch (this.kind) {
			case STRUCT -> "#S(";
			case CLASS -> "#<";
			case PATHNAME -> "#P";
			case OPAQUE -> "#<";
		};
	}

	/**
	 * The text closing an instance of this layout: {@code ")"}, {@code ">"} or nothing (a
	 * pathname's namestring closes itself).
	 * @return the closing delimiter
	 */
	public String closeDelimiter() {
		return switch (this.kind) {
			case STRUCT -> ")";
			case CLASS -> ">";
			case PATHNAME -> "";
			case OPAQUE -> ">";
		};
	}

	/**
	 * The type name carried by an instance tag, i.e. the tag without its
	 * {@code %struct-}/{@code %class-} prefix.
	 * @param tag the instance tag symbol name
	 * @return the type name, or null when the name is not an instance tag
	 */
	@org.jspecify.annotations.Nullable
	public static String printNameOfTag(String tag) {
		if (tag.startsWith(STRUCT_TAG_PREFIX)) {
			return tag.substring(STRUCT_TAG_PREFIX.length());
		}
		if (tag.startsWith(CLASS_TAG_PREFIX)) {
			return tag.substring(CLASS_TAG_PREFIX.length());
		}
		return null;
	}

}
