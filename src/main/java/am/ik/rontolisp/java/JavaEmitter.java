package am.ik.rontolisp.java;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * What a call of an intrinsic member of the library lowers to: the member's own form over
 * the forms of its receiver and arguments.
 */
@FunctionalInterface
interface JavaEmitter {

	/**
	 * A lowered expression.
	 *
	 * @param form its form
	 * @param type its static type
	 * @param constant its value when it is a constant expression: an {@code Integer}, a
	 * {@code Long}, a {@code Double}, a {@code Boolean}, a {@code Character} or a
	 * {@code String}
	 */
	record Typed(LispVal form, JavaType type, @Nullable Object constant) {

		Typed(LispVal form, JavaType type) {
			this(form, type, null);
		}

	}

	/**
	 * A call of an intrinsic member.
	 *
	 * @param receiver what it is called on, or {@code null} for a static member or a
	 * constructor
	 * @param arguments the arguments: each form converted to its parameter's type, each
	 * type the argument's own
	 * @param discard whether the call's value is not used
	 * @param pos the call's position
	 */
	record Invocation(@Nullable Typed receiver, List<Typed> arguments, boolean discard, int pos) {

		LispVal self() {
			return java.util.Objects.requireNonNull(this.receiver).form();
		}

		LispVal argument(int index) {
			return this.arguments.get(index).form();
		}

	}

	/**
	 * What a text an intrinsic member is given names to the lowering: a formatter's
	 * pattern its letters, a zone's id its region; {@code null} for a text computed where
	 * the program runs.
	 */
	@FunctionalInterface
	interface Naming {

		void name(Context lowering, @Nullable String text);

		/**
		 * What each text one is joined of names, or {@code null} where a concatenation
		 * names what a text computed where the program runs does.
		 */
		default @Nullable Naming ofOperands() {
			return null;
		}

	}

	/**
	 * The texts a value of {@code String} can be.
	 *
	 * @param each them, in the order they were found: none where the program gives the
	 * value none, so that what reads it reads {@code null} or never runs
	 * @param absent whether it can be {@code null} instead
	 */
	record Texts(List<String> each, boolean absent) {
	}

	/** A kind of argument a format the run time walks can be given. */
	enum Formatted {

		/** Any argument. */
		ANY,
		/** A {@code long} or a {@code Date}, which {@code %t} reads as milliseconds. */
		MILLIS,
		/** A {@code double} or a {@code float}. */
		DOUBLE,
		/** An object that is neither a {@code String} nor a box. */
		OBJECT

	}

	/**
	 * What a format reads of an array of its arguments.
	 *
	 * @param type the type of its elements
	 * @param kinds the kinds of argument they can be
	 */
	record Elements(JavaType type, Set<Formatted> kinds) {
	}

	/** What a member asks of the lowering it is called from. */
	interface Context {

		/** A value as text, as string concatenation makes it: no {@code null}. */
		LispVal stringOf(Typed value, int pos);

		/**
		 * A value as text, as {@code String.valueOf} makes it: {@code null} where the
		 * {@code toString()} of an object answers it.
		 */
		LispVal textOf(Typed value, int pos);

		/**
		 * The hash code of an argument as {@code Objects.hashCode} takes it: 0 for a
		 * {@code null}, the value's own for a primitive, a box or a text, the
		 * {@code hashCode()} of the classes a static type tells where the program holds
		 * no hash code of any object; {@code null} where the type tells none or the
		 * program holds one. The value is the argument as its parameter took it: a
		 * primitive's is its box.
		 */
		@Nullable LispVal hashCodeOf(Typed value, int pos);

		/**
		 * The hash code of an element as {@code Objects.hash} takes it, as
		 * {@link #hashCodeOf}, the value the argument as written (a primitive's its own).
		 */
		@Nullable LispVal hashOf(Typed value, int pos);

		/**
		 * The arguments a call's variable arity took, by the array made of them: each as
		 * it is written, before the array's element type boxed it, and {@code null} for
		 * an array the program made elsewhere.
		 */
		@Nullable List<Typed> spread(Typed array);

		/**
		 * The elements of an array of a format's arguments that is no {@link #spread}
		 * one, for the format to read them where it runs: {@code null} where it is what
		 * the method being lowered is given and every call calls a copy told them.
		 */
		@Nullable Elements elementsRead(Typed array);

		/**
		 * Whether what is lowered is given to an exception's constructor: a text there is
		 * made where something failed already, so its bytes count and its speed does not.
		 */
		boolean isExceptional();

		/** {@link #walksFormats(List)} of arguments of some kinds. */
		boolean walksFormats(Set<Formatted> kinds);

		/**
		 * Whether so many parts of a format more, of a control or an array only the run
		 * tells, are still fewer than the walk they spare the program: where they are
		 * not, the program holds the walk.
		 */
		boolean sparesWalk(int parts);

		/**
		 * The text of an argument of a format that is not {@code null} by the function
		 * writing those of some kinds, or {@code null} where it is the one writing any
		 * object's.
		 */
		@Nullable LispVal formattedText(LispVal argument, Set<Formatted> kinds);

		/** The hash code of an argument, by the same rule. */
		@Nullable LispVal formattedHash(LispVal argument, Set<Formatted> kinds);

		/** Whether a form is a variable that only the method being lowered assigns. */
		boolean isLocal(LispVal form);

		/**
		 * Whether the run time walks a control of the program's anyway -- one that is no
		 * constant, or names a conversion only the walk writes -- over arguments of every
		 * kind these are of.
		 */
		boolean walksFormats(List<Typed> arguments);

		/**
		 * {@link #walksFormats} where the walk writes every conversion: a control of the
		 * program's is one only the run knows.
		 */
		boolean walksEvery(List<Typed> arguments);

		/**
		 * Whether the program can have a thread beside the one it starts on, which can
		 * write between two writes of the other's.
		 */
		boolean threaded();

		/**
		 * A reference a member refuses where it is {@code null}: tested, unless it surely
		 * is none (a constant, a concatenation, what the run time's own members answer).
		 */
		LispVal present(LispVal form);

		/**
		 * A call of one of {@code Object}'s methods no class of the receiver declares.
		 */
		LispVal objectMethod(String signature, Typed receiver, Invocation call);

		/**
		 * A call of an instance method with no parameter, by its name, of the class of
		 * the library's Java source a receiver's type names.
		 * @param receiver the receiver, no {@code null}
		 */
		Typed asks(Typed receiver, String name);

		/**
		 * {@code Object.clone()} of a receiver of a class around the call or under one,
		 * whose class does not override it.
		 */
		LispVal objectClone(Typed receiver);

		LispReadException unsupported(int pos, String what);

		/** A variable of its own, for a value a member reads twice. */
		LispSymbol temporary();

		/**
		 * The function answering the text of each element of an array of
		 * {@code CharSequence}s, {@code "null"} for a null, as the types of the elements
		 * tell it.
		 * @param array the array a member is given of its elements
		 */
		LispVal stringFunction(Typed array);

		/**
		 * The function answering the conversions of a format its walk leaves out: those
		 * the run time leaves to the library ({@code java.util.Conversions.more}) and a
		 * double's, {@code %f} and {@code %e}; {@code nil} in a program whose controls
		 * name none of them and that makes no class the library's read.
		 */
		LispVal formatFunction();

		/**
		 * The function answering those conversions for a format given a locale that may
		 * write otherwise than English ({@code java.util.Conversions.moreIn}): the locale
		 * is the value of {@code locale}, a variable.
		 */
		LispVal formatFunction(LispVal locale);

		/**
		 * Whether a value is a read of a locale whose formats write English:
		 * {@code Locale.US} or {@code Locale.ENGLISH}.
		 */
		boolean readsEnglish(LispVal value);

		/**
		 * A call of a static method of the library's Java source: a member written in
		 * Java, found by its class, its name and how many arguments it takes.
		 */
		LispVal library(String className, String name, List<LispVal> arguments);

		/**
		 * Whether the program is a run of tests: only a throwable of one has the mark of
		 * where it was made ({@code rontolisp.internal.Where}).
		 */
		boolean testRun();

		/**
		 * Whether the program makes soft assertions of its own AssertJ, whose throwables
		 * keep the frames {@code setStackTrace} set.
		 */
		boolean softProxies();

		/**
		 * The functions of the program's assertion classes that are running, in a run of
		 * tests: the variable holding them, {@code NIL} outside a run.
		 */
		LispVal testChecks();

		/**
		 * Where the code calling a mock stands, as a mark of a run of tests: 0 for the
		 * run's own files, and in a program without mocks.
		 */
		LispVal mockMark();

		/**
		 * Records that the program sets or clears a system property, by a constant key or
		 * ({@code null}) a computed one: what read a property before is lowered again.
		 */
		void setsProperty(@Nullable String key);

		/**
		 * Whether a read of a system property is of what the program set: by a computed
		 * key ({@code null}) where it sets any, by a constant one where it sets that key
		 * by a constant or any by a key it computes.
		 */
		boolean propertySet(@Nullable String key);

		/**
		 * Whether the program sets or clears the native image's property
		 * ({@link JavaIntrinsics#IMAGE_CODE}): by a constant key, or by a key a file of
		 * the program computes; what that property decides is then read where the program
		 * runs, not decided where it is compiled.
		 */
		boolean setsImageCode();

		/**
		 * The class object of the class declaring the {@code main} the program was
		 * launched by, where that {@code main} is running on the thread asking;
		 * {@code NIL} anywhere else: the one frame a walk of the stack knows.
		 */
		LispVal launchedMain();

		/**
		 * A value Common Lisp hands the program where it takes a value of a type: a Lisp
		 * list or hash table as a view of it where the type takes one, the value as it is
		 * elsewhere.
		 */
		LispVal fromLisp(LispVal value, JavaType type);

		/**
		 * A value of a type the program hands Common Lisp: a collection a list, a map a
		 * hash table, a view the Lisp value it shows, where the value can be one.
		 */
		LispVal toLisp(LispVal value, JavaType type);

		/**
		 * Whether a class under a class of the library's Java source declares an instance
		 * method of one of these names: what a member of that class asks before it pays
		 * for calling them. The program is closed, so the answer is the program's.
		 */
		boolean declaresBelow(String className, Set<String> names);

		/**
		 * Whether a class below one of the library's that is none of its own -- the
		 * program's, or a library's on its source path -- declares an instance method of
		 * a name.
		 */
		boolean givenOutside(String className, String name);

		/**
		 * A call of an instance member with no parameter of a class whose values are Lisp
		 * values, found by its signature: the body the receiver's class has for it where
		 * a class of Java source can be under that class, else the member's own form.
		 */
		LispVal member(String className, String signature, @Nullable Typed receiver);

		/**
		 * A read ({@code get}), a write ({@code set}) or a swap ({@code swap}) of the
		 * field a field updater holds the name of: a call of the program's function
		 * choosing the field by that name, the first of the arguments.
		 */
		LispVal updated(String operation, List<LispVal> arguments);

		/**
		 * An array made of another's class, as {@code Arrays.copyOf} makes one: in a
		 * program that records the class of an array, with the original's.
		 */
		LispVal arrayLike(LispVal made, LispVal original);

		/**
		 * A {@code funcall} of a function the lowering made for the run time -- a class
		 * object's test, its constants --, told so: it reaches none of the program's
		 * lambdas.
		 */
		LispVal madeCall(LispVal funcall);

		/**
		 * A {@code funcall} of a member's function the lowering wrote (an invoker, a
		 * reader, a maker): told so, it reaches the member functions handed to it where
		 * one is resumable.
		 */
		LispVal memberCall(LispVal funcall);

		/**
		 * A member's form run holding its receiver's monitor, the receiver and the
		 * arguments evaluated ahead of it; the member's own form in a program that cannot
		 * tell a monitor held from one that is not.
		 */
		LispVal holding(Invocation call, JavaEmitter member);

		/**
		 * A form asking whether the thread holds the monitor of a call's receiver
		 * ({@code wait}, {@code notify}, {@code notifyAll}), told so.
		 */
		LispVal owning(Invocation call, LispVal asking);

		/**
		 * Notes that the program names a zone where this is called: a region of the tz
		 * database named by a constant is one the program holds, and a name it computes
		 * where it runs ({@code null} here) makes it hold them all. A call written in the
		 * front end's own library names no zone of the program's.
		 */
		void namesZone(@Nullable String name);

		/**
		 * Notes that the program asks for the host's zone where this is called, in the
		 * front end's own library too: the host names its zone where the program runs, so
		 * the program holds every region. The library's call is lowered only where the
		 * program reaches it.
		 */
		void namesHostZone();

		/**
		 * Notes that the program reads a zoned text where this is called: the regions a
		 * constant text names are ones it holds, and a text it computes where it runs
		 * ({@code null} here) makes it hold them all. Only a file of the program reads a
		 * zone so: a library of its source path may reach a parse it never makes.
		 */
		void readsZones(@Nullable String text);

		/**
		 * Whether the target's host can name its zone where the program runs
		 * ({@link JavaBoundary#hostNamesZone}).
		 */
		boolean hostNamesZone();

		/** Whether the program holds a region of the tz database. */
		boolean holdsRegions();

		/** The table of the regions the program holds, as its library reads it. */
		LispVal regions();

		/**
		 * The names in words the program writes for the regions it holds, as its library
		 * reads them ({@code JavaZoneNames}).
		 */
		LispVal zonesWritten();

		/** The names in words it reads as them, those in full or the short ones. */
		LispVal zonesRead(boolean full);

		/**
		 * Whether the program can hold a {@code TemporalAccessor} of a class outside
		 * {@code java.time} itself: a formatter's result, a class of its own.
		 */
		boolean foreignTemporals();

		/**
		 * Whether the build hands the program's log records to its host's log
		 * ({@link JavaBoundary#hostLogs}).
		 */
		boolean hostLogs();

		/**
		 * Whether the target runs the program on one thread
		 * ({@link JavaBoundary#oneThread}), where a pool's idle worker rests instead of
		 * waiting.
		 */
		boolean oneThread();

		/**
		 * Whether the interpreter evaluates the program
		 * ({@link JavaBoundary#interpreter}).
		 */
		boolean interpreter();

		/**
		 * The form reading an instance field of a library class, as the lowering reads a
		 * field of {@code this} ({@code .kb/interpreter-stack.md}).
		 * @param className the library class
		 * @param field the field's name
		 * @param object the instance as the lowering has it
		 * @return the form reading the field
		 */
		LispVal libraryField(String className, String field, LispVal object);

		/**
		 * Whether the program's threads run at once: a program that can have another
		 * thread ({@link JavaClasses#monitors}), on a target whose threads are the
		 * host's. What the library keeps for the call being made is then each thread's
		 * own.
		 */
		boolean threadsAtOnce();

		/**
		 * Whether a thread waits for a reply of its host's on its own stack, the instance
		 * held meanwhile: one thread of a component ({@link JavaBoundary#oneThread},
		 * {@link JavaBoundary#component}), where what a request starts joins the
		 * waitable-set the waits there wait on.
		 */
		boolean repliesOnTheStack();

		/**
		 * Whether a server the program makes answers the program's own client, over the
		 * library's {@code Loopback}: a run of tests on a target whose commands take no
		 * request ({@link JavaBoundary#commandServes}).
		 */
		boolean servesItself();

		/**
		 * Whether servers can be bound beside each other: in a run of tests, but for a
		 * wasm module whose requests its host's one server hands it ({@code --native}).
		 */
		boolean servesSeveral();

		/**
		 * Whether the program's client asks such a server first: where the program makes
		 * one.
		 */
		boolean asksItself();

		/**
		 * Whether the target has a transport for a request the program sends its host.
		 */
		boolean fetches();

		/**
		 * Whether the program reads the static field whose initializer is being lowered.
		 */
		boolean wantedField();

		/**
		 * Whether the program can ask a date or a time for its calendar: it reaches
		 * {@code TemporalQueries.chronology()}, the one way to the question.
		 */
		boolean asksCalendars();

		/**
		 * Notes the pattern of a formatter the program makes where this is called: the
		 * letters of a constant one are ones its patterns can name, and one computed
		 * where it runs ({@code null} here) can name them all.
		 */
		void namesPattern(@Nullable String pattern);

		/**
		 * The text of a static field of the library's Java source whose initializer is
		 * string literals joined by {@code +}: data the library holds that the lowering
		 * reads to note what a constant given to a member of the library names.
		 */
		String libraryText(String className, String field);

		/**
		 * The texts an expression can have whatever the program does: a constant's alone,
		 * those a conditional or a switch of constants chooses among, those a local
		 * variable or a field is declared with and assigned where every one of them is
		 * known so; {@code null} for any other expression. A field's can be {@code null}
		 * too, ahead of its first ({@link #holdsNull}).
		 */
		@Nullable List<String> knownTexts(Typed text);

		/**
		 * What a text only the run knows is joined of, in order, where that is texts
		 * known here, each a {@code String}, and whole numbers no wider than an
		 * {@code int}, each a {@code Typed}: a concatenation, or a local declared with
		 * one nothing assigns, of which {@link #readsJoined} is told; {@code null} for
		 * any other expression. In a program that does not hold the walk of a format a
		 * concatenation can have other values among them, whose texts hold no {@code %}.
		 */
		@Nullable List<Object> joinedTexts(Typed text);

		/**
		 * Tells that a text is read as its {@link #joinedTexts}: the numbers a local is
		 * declared with are read where it is, not where it is declared.
		 */
		void readsJoined(Typed text);

		/**
		 * Which of its {@link #knownTexts} a conditional or a switch of constants
		 * chooses, asked without making the text: a form answering the text's place among
		 * them, or, of two, whether it is the first; {@code null} for an expression of
		 * any other form.
		 */
		@Nullable LispVal choice(Typed text, List<String> texts);

		/**
		 * Whether an expression of {@link #knownTexts} can be {@code null} instead: a
		 * field's read.
		 */
		boolean holdsNull(Typed text);

		/**
		 * The few texts an expression can be by what the whole program gives it, in a
		 * program that holds no walk of a format: a parameter by its calls, a field by
		 * its assignments, a call by what the methods it runs return, what is made of
		 * these by them. {@code null} where one is computed where the program runs, as
		 * far as the pass knows: a text found later lowers the program again.
		 */
		@Nullable Texts givenTexts(Typed text);

		/**
		 * Notes what a text given where this is called names: a known one's by itself;
		 * where it is a parameter that no body assigns, or a field, what every call and
		 * every assignment gives it; where it is joined, what each text it is joined of
		 * names ({@link Naming#ofOperands}); otherwise a computed one's.
		 */
		void names(Typed text, Naming naming);

		/** Whether a pattern of the program can name one of these letters. */
		boolean namesLetter(String letters);

		/**
		 * Notes the pattern of a {@code SimpleDateFormat} the program gives where this is
		 * called: the letters of a constant one are ones its date patterns can name, and
		 * one computed where it runs ({@code null} here) can name them all.
		 */
		void namesDatePattern(@Nullable String pattern);

		/** Whether a date pattern of the program can name one of these letters. */
		boolean namesDateLetter(String letters);

		/**
		 * Whether a date pattern the program's own source gives names the letter z or is
		 * computed where it runs, for which the program holds the names of its regions.
		 */
		boolean datesNameZones();

		/**
		 * Notes that the program can set an offset field of a calendar where this is
		 * called.
		 */
		void setsOffset();

		/** Whether the program can set an offset field of a calendar. */
		boolean offsetsSet();

		/**
		 * Notes the pattern of a {@code MessageFormat} the program gives where this is
		 * called: a constant one names the format types it holds, and a date's or a
		 * time's style its letters; one computed where it runs ({@code null} here) can
		 * name them all.
		 */
		void namesMessage(@Nullable String pattern);

		/**
		 * Whether a constant pattern of the program's {@code MessageFormat}s names one of
		 * two format types.
		 */
		boolean namesMessageType(String type, String other);

		/** Whether the program gives a message a pattern computed where it runs. */
		boolean messageComputed();

		/**
		 * Whether the program hands a {@code java.util.Date} on as something that does
		 * not say it is one, so that a message may be given it.
		 */
		boolean handsDates();

		/**
		 * Notes the control of a format the program writes where this is called: the
		 * conversions a constant one holds are ones its controls can name, and one
		 * computed where it runs ({@code null} here) can name them all.
		 */
		void namesFormat(@Nullable String control);

		/**
		 * Notes a format the run time walks where this is called: what its control names,
		 * and its arguments -- an array its variable arity made, whose elements' types
		 * tell the kinds of them, an array the method around is given, which its calls
		 * tell, or another, which can hold any.
		 */
		void walksFormat(Typed control, Typed arguments);

		/**
		 * Whether the library writes a conversion of the program's formats: a control can
		 * name it, and an argument be one it reads, or an object whose class its refusal
		 * names.
		 */
		boolean convertsIn(char conversion);

		/**
		 * Whether a format the run time walks can be given an argument of a kind.
		 */
		boolean formats(Formatted kind);

		/**
		 * Whether a format the run time walks can be given a {@code Calendar} the program
		 * makes: of a type that tells so, or by the program's own source.
		 */
		boolean formatsCalendars();

		/**
		 * Whether a value of a type can be a text or a box, of whatever class: one of
		 * {@code Object}, {@code Number}, {@code Comparable}, of a type variable.
		 */
		boolean holdsBoxes(JavaType type);

		/**
		 * The function a format the run time walks makes {@code %s} of an argument by:
		 * {@link #stringFunction}, or one that knows a text and the boxes alone where the
		 * program's formats are given nothing else.
		 */
		LispVal formattedString();

		/** Notes that a text is taken apart into UTF-16 units where this is called. */
		void takesUnits();

		/**
		 * Whether a text of the program can hold half a surrogate pair alone: it takes a
		 * text apart into UTF-16 units and makes a text or an object of one, or a
		 * constant of it holds a half. A text only appended back together holds none. One
		 * a number is cast to is not told.
		 */
		boolean halvesPairs();

		/**
		 * Whether the program can tell which pairs a comparator of its own source is
		 * asked about, and in what order.
		 */
		boolean comparisonsTold();

		/**
		 * Whether a control of the program can name a conversion: {@code h}, {@code g},
		 * {@code a}, {@code t}, {@code f}, {@code e} or {@code c} of either case,
		 * {@code Z} for a {@code %t} writing a zone's name ({@code %tZ}, {@code %tc}), or
		 * {@code #} for {@code %#s}.
		 */
		boolean namesConversion(char conversion);

		/**
		 * Notes that a format written in pieces can raise a refusal of this class where
		 * this is called: a {@code catch} above it makes the class.
		 */
		void raisesRefusal(String exception);

		/**
		 * Whether a format of the program checks its control where it runs: one of its
		 * controls is computed there, or one the library formats no call of the program
		 * wrote, or a constant one is refused ({@code JavaFormatControls}).
		 */
		boolean checksFormats();

		/**
		 * Whether the program makes an instance of a class under the library's class of
		 * this name, asked by name: a program that has not read that class makes none.
		 */
		boolean makesUnder(String name);

		/** Whether the program makes an instance of the library's class of this name. */
		boolean makesClass(String name);

		/**
		 * Whether the program makes an instance of a class under the library's
		 * {@code supertype} other than its {@code except}: a {@code TemporalField} that
		 * is no {@code ChronoField} (one of {@code IsoFields}, {@code JulianFields},
		 * {@code WeekFields} or its own), a {@code Chronology} that is not ISO's.
		 */
		boolean makesOther(String supertype, String except);

		/**
		 * Whether the program written outside the library makes an instance of a class
		 * under the library's {@code supertype}, a lambda or a method reference of it
		 * among them: a {@code TemporalAdjuster} of its own.
		 */
		boolean makesOwn(String supertype);

		/**
		 * Whether the program makes an instance of a class under the library's
		 * {@code supertype} that a class of the program's own source, none of a library
		 * it uses, gives an instance method of this name.
		 */
		boolean sourceGives(String supertype, String method);

		/** Whether what is being lowered is the library's own Java source. */
		boolean inLibrary();

		/**
		 * Whether the program reaches a method of the library's Java source, by its class
		 * and name ({@code java.time.format.DateTimeFormatter.withDecimalStyle}): one the
		 * library watches ({@code JavaIntrinsics}), the first reach lowering the program
		 * again.
		 */
		boolean reaches(String member);

		/**
		 * Whether code outside the library -- the program's, or a library's from its
		 * source path -- reaches a method of the library's Java source, by its class and
		 * name: one the library watches, the first reach lowering the program again.
		 */
		boolean reachesOutside(String member);

		/**
		 * What {@code getResourceAsStream} or {@code getResource} of a class object
		 * answers: the stream or the URL of the resource found beside the class it stands
		 * for at run time, or {@code null}.
		 * @param url whether the URL is asked for
		 */
		LispVal classResource(Invocation call, boolean url);

		/**
		 * What {@code getResourceAsStream}, {@code getResource} or {@code getResources}
		 * of a class loader, or the system's {@code getSystemResource..}, answers.
		 * @param kind 0 the stream, 1 the URL, 2 every place's URL
		 */
		LispVal loaderResource(Invocation call, int kind);

		/**
		 * What {@code getClassLoader} of a class object answers: the loader of the class
		 * it stands for at run time, or {@code null}.
		 */
		LispVal classLoader(Invocation call);

		/**
		 * The files a resource name computed where the program runs may find, as the
		 * library reads them ({@link JavaResourceTable}): none in a program that computes
		 * no name.
		 */
		LispVal resourceTable();

		/**
		 * What {@code ResourceBundle.getBundle} answers: the bundle the loader of the
		 * class calling it finds, or the one given, among the files carried.
		 */
		LispVal bundle(Invocation call);

		/**
		 * What {@code ServiceLoader.load} or {@code loadInstalled} answers: a loader of
		 * the providers the service's files name, found while the program is lowered.
		 * @param kind 0 {@code load(Class)}, 1 {@code load(Class, ClassLoader)}, 2
		 * {@code loadInstalled(Class)}
		 */
		LispVal services(Invocation call, int kind);

		/**
		 * The bundle {@code ResourceBundle.getBundle} makes of a class it finds by its
		 * name, or {@code null}.
		 */
		LispVal classBundle(Invocation call);

		/**
		 * What a class object answers of its class by reflection: a call of the function
		 * the lowering makes over the class objects of the program.
		 * @param kind 0 the class of a binary name, 1 the static initialization of a
		 * class found so, 2 an annotation of a type, 3 the constructor of no parameter, 4
		 * an instance made by a constructor, for the class calling
		 */
		LispVal classReflection(Invocation call, int kind);

		LispVal classUnregistered(Invocation call);

		LispVal classUnregisteredName(Invocation call);

		/**
		 * A native of {@code java.lang.reflect.Array} or of {@code Class} over the arrays
		 * made of a class object, by its kind: 0 an array's kind, which the class the run
		 * time records tells; 1 what the run time records of an array of a class object's
		 * class; 2 the class objects of the arrays of one, levels deep, where the program
		 * asks an array its class object; 3 a class object's array type's.
		 */
		LispVal arrays(Invocation call, int kind);

		/**
		 * A native of {@code java.lang.invoke}, by its kind: 0 a lookup of the class
		 * calling, 1 a method handle's call of a method, 2 of a constructor.
		 */
		LispVal handles(Invocation call, int kind);

	}

	LispVal emit(Context context, Invocation invocation);

}
