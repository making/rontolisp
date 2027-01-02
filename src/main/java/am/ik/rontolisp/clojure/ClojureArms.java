package am.ik.rontolisp.clojure;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The arms of a lowered program and of the run-time library ({@code clojure.lisp}) for a
 * kind of value only some programs can make, and their strip. Every verb that must
 * understand such a value carries an arm for it: a {@code cond} clause, an {@code if} or
 * a disjunct of an {@code or} whose test is one of the family's {@link Family#tests}, or
 * a view from its {@link Family#views} wrapping a form the verb already had, answering
 * that form's value for anything that is no such value. A program that cannot make one --
 * it names none of the family's {@link Family#producers}, the only way one comes to exist
 * -- gets every arm of the family stripped before the library splice: a test folds to
 * false (its clause, its {@code if} branch or its disjunct goes), a view to its first
 * argument, and an {@link Family#aliases} helper to the plain one it stands for. What is
 * left is exactly the form the verb lowered to before the kind existed, so such a program
 * compiles to the same bytes, and the kind's runtime is pruned with nothing left to reach
 * it. A binding-depth counter ({@link Family#depths}) is the fourth shape: the
 * {@code let} pair each binding site adds to rebind it, and the program's definition of
 * it, go from a program that never reads it. A special a load switches
 * ({@link Family#switches}) is the fifth: its switching statements, rebinding pairs and
 * definition go the same way. A refusal carrier ({@link Family#refusals}) is the sixth:
 * its call folds to the plain {@code error} with its message, and the condition class
 * only the carriers signal ({@link Family#conditions}) goes with them. A setter
 * ({@link Family#setters}) is the seventh: its call folds to the {@code setf} of the
 * place it stores into. The library definitions only the family's arms and producers
 * reach ({@link Family#owned}) are the eighth: they go with the arms, so what they name
 * never reaches a pass that runs ahead of the pruner and reads names. A var-root store
 * ({@link Family#stores}) is the ninth: its call, over a getter and a setter closure,
 * folds to the {@code setq} (or {@code defparameter}) of the cell with the init, so an
 * init with an effect is written once and still stored once. A statement
 * ({@link Family#statements}) is the tenth: a top-level, {@code progn}-member or
 * lambda-body call of one goes with the arms. A family whose value is made only beside
 * another's ({@link Family#requires}) is made when the program names one of its producers
 * and makes that family's value too.
 *
 * <p>
 * The shape every arm keeps, which {@link #strip} checks: a test's arguments, and a
 * view's arguments past the first, are variables or {@code car}/{@code cdr} reads of one
 * (they are dropped, so they must have no effect), and a test stands only where it folds
 * -- a {@code cond} clause's test, an {@code if}'s test, an {@code or}'s disjunct. The
 * interpreter strips a whole program the same way; a session keeps the arms: what a later
 * input builds is unknown there.
 */
public final class ClojureArms {

	/**
	 * The host-exception family's test of a host {@code Throwable}: what {@code throw},
	 * {@code ex-cause} and a cause argument take as the host's own exception.
	 */
	static final String HOST_THROWABLE_P = "RONTOLISP::%CLOJURE-HOST-THROWABLE-P";

	/**
	 * The host-exception family's test of a condition standing for a host exception alone
	 * (a {@code java:java-exception}: a {@code java:} member that threw, a host
	 * {@code Throwable} thrown), which a catch takes by that exception's class.
	 */
	static final String HOST_FAILURE_P = "RONTOLISP::%CLOJURE-HOST-FAILURE-P";

	/**
	 * The host-exception family's test of an instance (a condition above all), which the
	 * host arms count as a Lisp value: a {@code java:} call handed one would take the
	 * host exception it may stand for.
	 */
	static final String LISP_INSTANCE_P = "RONTOLISP::%CLOJURE-LISP-INSTANCE-P";

	/**
	 * The host-exception family's test of a twin: the host exception built for an
	 * exception of the program where it crossed into Java, which Java hands back, throws
	 * or answers as that exception.
	 */
	static final String HOST_TWIN_P = "RONTOLISP::%CLOJURE-TWIN-P";

	/**
	 * The fetch family's timed {@code deref} of a rontolisp future
	 * ({@code clojure.lisp}), which polls the future between sleeps.
	 */
	static final String FUTURE_GET_WITHIN = "RONTOLISP::%CLOJURE-FUTURE-GET-WITHIN";

	/**
	 * The statement noting the class rows of the values of one family, which its first
	 * argument names by its label ({@code clojure.lisp}, "Class chains"): every family
	 * whose values have classes of their own has one, a statement of that family alone
	 * ({@link Family#statements}).
	 */
	static final String NOTE_VALUE_CLASSES = "RONTOLISP::%CLOJURE-NOTE-VALUE-CLASSES";

	/**
	 * Whether the lowered program waits on a rontolisp future with a timeout: it can make
	 * one ({@link Family#FETCH}'s producer) and a timed {@code deref} keeps its fetch
	 * arm, whose library function sleeps between polls. The library splices after the
	 * {@code --component}'s {@code sleep} (wait.lisp) would have, so that splice asks.
	 * @param program the top-level forms
	 * @return {@code true} when the program will call {@code sleep} through the arm
	 */
	public static boolean sleepsOnAFuture(List<LispVal> program) {
		Scan fetch = scan(program, Family.FETCH);
		if (!fetch.builds()) {
			return false;
		}
		for (LispVal form : program) {
			if (mentions(form, FUTURE_GET_WITHIN)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the lowered program may send a {@code rontolisp.http-client} request with a
	 * {@code :timeout}: it calls the request kernel and spells the keyword
	 * {@code :timeout} somewhere. Such a program names the fetch timeout option, so the
	 * transports carry their timeout arms (the gate before the library is spliced, which
	 * spells it), and splices the client's timed request; any other keeps the untimed
	 * one, which refuses {@code :timeout} by name. A program that builds the keyword at
	 * run time without spelling it is one of the others.
	 * @param program the top-level forms
	 * @return {@code true} when the client's timeout is to be carried
	 */
	public static boolean timesARequest(List<LispVal> program) {
		boolean request = false;
		boolean keyword = false;
		for (LispVal form : program) {
			request = request || mentions(form, ClojureKernelLowering.HTTP_REQUEST);
			keyword = keyword || spellsKeyword(form, TIMEOUT);
			if (request && keyword) {
				return true;
			}
		}
		return false;
	}

	private static final String TIMEOUT = "timeout";

	// Whether FORM holds the lowered keyword NAME, a (:c%keyword "name") cell run --
	// the tail of a (list :c%keyword "name") call or a quoted keyword alike.
	private static boolean spellsKeyword(LispVal form, String name) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol tag && tag.name().equals(":C%KEYWORD")
					&& cons.cdr() instanceof LispCons tail && tail.car() instanceof LispString string
					&& string.value().equals(name)) {
				return true;
			}
			if (spellsKeyword(cons.car(), name)) {
				return true;
			}
			rest = cons.cdr();
		}
		return false;
	}

	private static boolean mentions(LispVal form, String name) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (mentions(cons.car(), name)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && symbol.name().equals(name);
	}

	/**
	 * Whether a family's arms fold where the host is not (wasm), whatever the program
	 * names: only the host makes a value of it.
	 * @param family the family
	 * @return {@code true} when only the host can make one
	 */
	public static boolean needsHost(Family family) {
		return family == Family.HOST || family == Family.HOST_EXCEPTION;
	}

	/**
	 * Whether a program naming one of a family's producers makes a value of it, given the
	 * families it makes a value of: only beside a value of the family it requires
	 * ({@link Family#requires}), which the enum puts ahead of it.
	 * @param family the family
	 * @param made the families made so far, in the enum's order
	 * @return {@code true} when nothing the family requires is missing
	 */
	public static boolean madeBeside(Family family, Set<Family> made) {
		return family.requires == null || made.contains(family.requires);
	}

	private ClojureArms() {
	}

	/**
	 * What hands a stream value to a program: a read of {@code *out*}, {@code *in*} or
	 * {@code *err*}, a {@code java.io.StringWriter}, a reader over a
	 * {@code java.io.StringReader}, and the {@code clojure.java.io} kernels and
	 * {@code java.io} constructions opening a file or wrapping a byte stream.
	 */
	/**
	 * What hands a {@code clojure.java.io} value to a program: the namespace's kernels
	 * and the lowering's {@code java.io} constructions, the HTTP client's kernel, whose
	 * {@code :as :stream} body is a byte stream, and the Ring adapter's application,
	 * whose request {@code :body} is one.
	 */
	private static Set<String> ioProducers() {
		Set<String> out = new HashSet<>(ClojureIoLowering.PRODUCERS);
		out.add(ClojureKernelLowering.HTTP_REQUEST);
		out.add(ClojureRingLowering.APP);
		return Set.copyOf(out);
	}

	/**
	 * What may set a print flag away from its root: a read of {@code *print-length*},
	 * {@code *print-level*} or {@code *print-readably*}, and the store of a
	 * {@code print-method}, whose method runs with {@code *print-readably*} bound
	 * ({@link Family#PRINT_METHOD}).
	 */
	private static Set<String> printFlagProducers() {
		Set<String> out = new HashSet<>(ClojureCoreSpecials.PRINT_FLAGS);
		out.add(ClojureDispatchLowering.PRINT_METHOD_ROW);
		out.add(ClojureDispatchLowering.PRINT_METHOD_STORE);
		return Set.copyOf(out);
	}

	/**
	 * What makes a class designator: a construction spelling its tag, {@code class}'s
	 * run-time answer, a class value of a name, a protocol interface's, a fn's class,
	 * {@code supers} and {@code bases}, the notes of a method's row {@code methods} reads
	 * ({@link Family#METHOD_CLASS_ROW}), {@code extenders}, and {@code descendants} where
	 * a class was derived ({@link Family#DERIVED_CLASS}).
	 */
	private static Set<String> classValueProducers() {
		Set<String> out = new HashSet<>(extendersReads());
		out.addAll(List.of(":C%CLASS", ClojureDispatchLowering.CLASS_OF, ClojureInteropLowering.CLASS_VALUE,
				ClojureProtocolLowering.INTERFACE_CLASS, ClojureValueMethodLowering.FN_CLASS,
				ClojureCoreLowering.SUPERS, ClojureCoreLowering.SUPERS_V, ClojureCoreLowering.BASES,
				ClojureCoreLowering.BASES_V, ClojureDispatchLowering.NOTE_CLASS_ROW,
				ClojureDispatchLowering.NOTE_VECTOR_ROW, ClojureHierarchyLowering.DERIVED_VALUES));
		return Set.copyOf(out);
	}

	/** {@code extenders} of a protocol's name, of a value and as one. */
	private static Set<String> extendersReads() {
		return Set.of("RONTOLISP::%CLOJURE-EXTENDERS", "RONTOLISP::%CLOJURE-EXTENDERS-OF",
				"RONTOLISP::%CLOJURE-EXTENDERS-V");
	}

	private static Set<String> streamProducers() {
		Set<String> out = new HashSet<>(Set.of("RONTOLISP::%CLOJURE-OUT", "RONTOLISP::%CLOJURE-IN",
				"RONTOLISP::%CLOJURE-ERR", "RONTOLISP::%CLOJURE-STRING-WRITER", "RONTOLISP::%CLOJURE-STRING-READER",
				"RONTOLISP::%CLOJURE-STRING-BUILDER-1", "RONTOLISP::%CLOJURE-STRING-WRITER-1",
				"RONTOLISP::%CLOJURE-READER"));
		out.addAll(ClojureIoLowering.STREAM_PRODUCERS);
		return Set.copyOf(out);
	}

	/**
	 * The run-time reads a program names -- {@code read-string}, {@code read} and
	 * {@code clojure.edn}'s, each of which may make an instant or a UUID through its
	 * default {@code #inst} and {@code #uuid} readers -- held apart from {@link Family}
	 * so its constants can name them.
	 */
	private static final class Reads {

		private static final Set<String> ENTRIES = Set.of("RONTOLISP::%CLOJURE-READ", "RONTOLISP::%CLOJURE-READ-V",
				"RONTOLISP::%CLOJURE-READ-OPTS", "RONTOLISP::%CLOJURE-READ-FROM", "RONTOLISP::%CLOJURE-READ-STRING",
				"RONTOLISP::%CLOJURE-READ-STRING-V", "RONTOLISP::%CLOJURE-READ-STRING-OPTS",
				"RONTOLISP::%CLOJURE-EDN-FROM", "RONTOLISP::%CLOJURE-EDN-READ-STRING-1",
				"RONTOLISP::%CLOJURE-EDN-READ-STRING", "RONTOLISP::%CLOJURE-EDN-READ",
				"RONTOLISP::%CLOJURE-EDN-READ-STRING-V", "RONTOLISP::%CLOJURE-EDN-READ-V");

		private Reads() {
		}

		/** The reads and the other producers. */
		static Set<String> with(String... producers) {
			Set<String> all = new HashSet<>(ENTRIES);
			all.addAll(List.of(producers));
			return Set.copyOf(all);
		}

	}

	/**
	 * A kind of value with arms: its tests, views and aliases, and what makes one.
	 */
	public enum Family {

		/**
		 * The namespace {@code ns} and {@code in-ns} switch {@code *ns*} to, and the
		 * rebinding of it around a required namespace's load: only a read of {@code *ns*}
		 * sees either ({@link Family#switches}). Ahead of {@link #NAMESPACE}, whose
		 * producer a switch names.
		 */
		NS_SWITCH("ns-switch", Set.of(ClojureCoreSpecials.NS.name())),

		/** The rebinding of {@code *file*} around a required namespace's load. */
		FILE_SWITCH("file-switch", Set.of(ClojureCoreSpecials.FILE.name())),

		/** The rebinding of {@code *source-path*} around a required namespace's load. */
		SOURCE_PATH_SWITCH("source-path-switch", Set.of(ClojureCoreSpecials.SOURCE_PATH.name())),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.IPersistentCollection}, which {@code conj} (and
		 * {@code into} and {@code merge} through it) reaches through its {@code cons},
		 * {@code empty} through its {@code empty}, {@code =} through its {@code equiv} on
		 * either side, and {@code count} -- when it is no {@code Counted} -- by walking
		 * its seq, like the oracle's; {@code coll?} answers true. Only the store of such
		 * a row makes one.
		 */
		COLLECTION("collection-interface", Set.of("RONTOLISP::%CLOJURE-ICOLLECTION-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-COLL-TYPE", "RONTOLISP::%CLOJURE-IS-COLL"),
				Set.of(ClojureInterfaces.COLLECTION_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.Associative}, which {@code assoc} (and {@code update},
		 * {@code assoc-in} through it), {@code contains?} and {@code find} reach through
		 * its {@code assoc}, {@code containsKey} and {@code entryAt};
		 * {@code associative?} answers true.
		 */
		ASSOCIATIVE("associative-interface", Set.of("RONTOLISP::%CLOJURE-IASSOCIATIVE-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-ASSOCIATIVE-TYPE", "RONTOLISP::%CLOJURE-IS-ASSOCIATIVE"),
				Set.of(ClojureInterfaces.ASSOCIATIVE_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.IPersistentMap} (or names {@code MapEquivalence}), which
		 * {@code dissoc} reaches through its {@code without}, {@code map?} answers true
		 * of, the printer writes as a map over its seq of entries, {@code keys} and
		 * {@code vals} read through that seq, and a map's {@code =} on the other side
		 * reads as a {@code java.util.Map} only with {@code MapEquivalence}.
		 */
		PERSISTENT_MAP("map-interface", Set.of("RONTOLISP::%CLOJURE-IMAP-P", "RONTOLISP::%CLOJURE-MAP-EQUIVALENCE-P"),
				Set.of(), Map.of("RONTOLISP::%CLOJURE-IS-MAP-TYPE", "RONTOLISP::%CLOJURE-IS-MAP"),
				Set.of(ClojureInterfaces.PERSISTENT_MAP_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.IPersistentSet}, which {@code disj}, {@code contains?} and
		 * {@code get} (a keyword's call too) reach through its {@code disjoin},
		 * {@code contains} and {@code get}, {@code set?} answers true of and the printer
		 * writes as a set over its seq.
		 */
		PERSISTENT_SET("set-interface", Set.of("RONTOLISP::%CLOJURE-ISET-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-SET-TYPE", "RONTOLISP::%CLOJURE-IS-SET"),
				Set.of(ClojureInterfaces.PERSISTENT_SET_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.IPersistentStack}, which {@code peek} and {@code pop} reach
		 * through its methods of the name.
		 */
		STACK("stack-interface", Set.of("RONTOLISP::%CLOJURE-ISTACK-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.STACK_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.IPersistentVector}, which {@code vector?} answers true of,
		 * the printer writes as a vector over its seq, and a vector's {@code =} on the
		 * other side reads through its {@code count} and {@code nth}.
		 */
		PERSISTENT_VECTOR("vector-interface", Set.of("RONTOLISP::%CLOJURE-IVECTOR-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.PERSISTENT_VECTOR_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.ISeq},
		 * which {@code first}, {@code next} and {@code rest} reach through its
		 * {@code first}, {@code next} and {@code more}, {@code seq?} answers true of, the
		 * printer writes as a seq, and the seq view walks where a {@code seq} answers
		 * one.
		 */
		ISEQ("seq-interface", Set.of("RONTOLISP::%CLOJURE-ISEQ-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-SEQ-TYPE", "RONTOLISP::%CLOJURE-IS-SEQ"),
				Set.of(ClojureInterfaces.ISEQ_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body names {@code clojure.lang.Sequential} or
		 * {@code IPersistentList} (an {@code IPersistentVector} too), which
		 * {@code sequential?} and {@code list?} answer true of, a sequential's {@code =}
		 * on the other side walks as a seq, and {@code nth} steps through its seq.
		 */
		SEQUENTIAL("sequential-interface", Set.of("RONTOLISP::%CLOJURE-ISEQUENTIAL-P", "RONTOLISP::%CLOJURE-ILIST-P"),
				Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-LIST-TYPE", "RONTOLISP::%CLOJURE-IS-LIST",
						"RONTOLISP::%CLOJURE-IS-SEQUENTIAL-TYPE", "RONTOLISP::%CLOJURE-IS-SEQUENTIAL"),
				Set.of(ClojureInterfaces.SEQUENTIAL_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.Reversible}, which {@code rseq} reaches through its
		 * {@code rseq}; {@code reversible?} answers true.
		 */
		REVERSIBLE("reversible-interface", Set.of("RONTOLISP::%CLOJURE-IREVERSIBLE-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-REVERSIBLE-TYPE", "RONTOLISP::%CLOJURE-IS-REVERSIBLE"),
				Set.of(ClojureInterfaces.REVERSIBLE_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.IPending},
		 * which {@code realized?} reaches through its {@code isRealized}.
		 */
		PENDING("pending-interface", Set.of("RONTOLISP::%CLOJURE-IPENDING-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.PENDING_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.Sorted},
		 * which {@code subseq} and {@code rsubseq} reach through its {@code seqFrom},
		 * {@code seq}, {@code comparator} and {@code entryKey}; {@code sorted?} answers
		 * true.
		 */
		SORTED_INTERFACE("sorted-interface", Set.of("RONTOLISP::%CLOJURE-ISORTED-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.SORTED_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code java.lang.Comparable},
		 * which {@code compare} (and the default comparator of {@code sort} and the
		 * sorted collections) reaches through its {@code compareTo}, or
		 * {@code java.util.Comparator}, which {@code sort}, {@code sort-by} and the
		 * sorted collections' {@code -by} constructors reach through its {@code compare}.
		 */
		COMPARABLE("comparable-interface",
				Set.of("RONTOLISP::%CLOJURE-ICOMPARABLE-P", "RONTOLISP::%CLOJURE-ICOMPARATOR-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.COMPARABLE_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code java.lang.CharSequence}, which {@code count}, {@code nth} and the seq
		 * view read through its {@code length} and {@code charAt}, {@code seqable?} and
		 * {@code instance?} answer true of, {@code re-matcher} and {@code re-find} read
		 * only as far as a match needs (a lazy matcher, the second test), and the other
		 * regex verbs and {@code clojure.string} read as the string of its characters
		 * (the view). The alias is {@code instance?}'s test, the host one without the
		 * type; it stands ahead of {@link #HOST}, whose alias renames that one in turn.
		 */
		CHAR_SEQUENCE("char-sequence-interface",
				Set.of("RONTOLISP::%CLOJURE-CHAR-SEQUENCE-P", "RONTOLISP::%CLOJURE-RE-LAZY-P"),
				Set.of(ClojureInterfaces.CHAR_SEQUENCE_TEXT),
				Map.of(ClojureInterfaces.CHAR_SEQUENCE_INSTANCE_P, "RONTOLISP::%CLOJURE-HOST-CHAR-SEQUENCE-P"),
				Set.of(ClojureInterfaces.CHAR_SEQUENCE_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code java.lang.Iterable}
		 * ({@code IPersistentMap} and the {@code java.util} collections extend it), which
		 * the seq view steps through its {@code iterator} when it is no {@code Seqable},
		 * {@code reduce} (and the verbs the oracle builds on it) steps through it ahead
		 * of the seq, and {@code seqable?} answers true of.
		 */
		ITERABLE("iterable-interface", Set.of("RONTOLISP::%CLOJURE-ITERABLE-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.ITERABLE_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code java.util.Iterator},
		 * which {@code iterator-seq} and the seq view of an {@code Iterable} step through
		 * its {@code hasNext} and {@code next}.
		 */
		ITERATOR("iterator-interface", Set.of("RONTOLISP::%CLOJURE-ITERATOR-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.ITERATOR_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code java.util.Collection},
		 * {@code SequencedCollection}, {@code List}, {@code Set} or {@code RandomAccess},
		 * which {@code count} reaches through its {@code size} when it is no
		 * {@code Counted} and no {@code IPersistentCollection}, {@code nth} through a
		 * {@code RandomAccess} list's {@code get}, {@code contains?} through a set's
		 * {@code contains}, a collection's {@code =} on the other side through its
		 * {@code size} and iterator, and the printer as a list, a vector or a set.
		 */
		JAVA_COLLECTION("java-collection",
				Set.of("RONTOLISP::%CLOJURE-JCOLLECTION-P", "RONTOLISP::%CLOJURE-SEQUENCED-P",
						"RONTOLISP::%CLOJURE-JLIST-P", "RONTOLISP::%CLOJURE-JSET-P",
						"RONTOLISP::%CLOJURE-RANDOM-ACCESS-P"),
				Set.of(), Map.of(), Set.of(ClojureInterfaces.JAVA_COLLECTION_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code java.util.Map}, which
		 * {@code get}, {@code contains?}, {@code find} and {@code count} reach through
		 * its {@code get}, {@code containsKey} and {@code size} where it is no
		 * {@code clojure.lang} map, the seq view through its {@code entrySet}, a map's
		 * {@code =} on the other side through its {@code size}, {@code containsKey} and
		 * {@code get}, and the printer as a map.
		 */
		JAVA_MAP("java-map", Set.of("RONTOLISP::%CLOJURE-JMAP-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.JAVA_MAP_ROW), Set.of()),

		/**
		 * A deftype or reify whose body implements {@code clojure.lang.IHashEq}, which
		 * {@code hash} (and the collection hash verbs over a member) reads through its
		 * {@code hasheq} ahead of its {@code hashCode} override; {@code instance?}
		 * answers true of it and an instance call reaches the method. Only the store of
		 * such a row makes one.
		 */
		HASHEQ("hasheq-interface", Set.of("RONTOLISP::%CLOJURE-HASHEQ-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.HASHEQ_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code Serializable},
		 * {@code IEditableCollection}, a transient interface, {@code IType},
		 * {@code IRecord} or the keyword lookup interfaces, which {@code instance?}
		 * answers true of and an instance call reaches the methods of; {@code transient}
		 * reaches an {@code IEditableCollection}'s {@code asTransient}, and
		 * {@code persistent!} and the bang verbs a transient interface's methods. A type
		 * implementing {@code IRecord} (a {@code deftype*} of a record's expansion) is
		 * {@code record?} -- the alias, to the native record's test -- and prints as a
		 * record.
		 */
		MARKER("marker-interface",
				Set.of("RONTOLISP::%CLOJURE-EDITABLE-P", "RONTOLISP::%CLOJURE-ITRANSIENT-COLLECTION-P",
						"RONTOLISP::%CLOJURE-ITRANSIENT-ASSOCIATIVE-P", "RONTOLISP::%CLOJURE-ITRANSIENT-ASSOCIATIVE2-P",
						"RONTOLISP::%CLOJURE-ITRANSIENT-MAP-P", "RONTOLISP::%CLOJURE-ITRANSIENT-VECTOR-P",
						"RONTOLISP::%CLOJURE-ITRANSIENT-SET-P", "RONTOLISP::%CLOJURE-SERIALIZABLE-P",
						"RONTOLISP::%CLOJURE-ITYPE-P", ClojureInterfaces.IRECORD_P,
						"RONTOLISP::%CLOJURE-IKEYWORD-LOOKUP-P", "RONTOLISP::%CLOJURE-ILOOKUP-THUNK-P"),
				Set.of(), Map.of("RONTOLISP::%CLOJURE-IS-RECORD-TYPE", ClojureProtocolLowering.RECORD_P),
				Set.of(ClojureInterfaces.MARKER_ROW), Set.of()),

		/**
		 * A deftype or reify whose body implements {@code IReference}, {@code IRef},
		 * {@code IAtom} or {@code IAtom2} (extend-clj's {@code deftype-atom}), which
		 * {@code swap!}, {@code reset!}, {@code compare-and-set!}, {@code swap-vals!},
		 * {@code reset-vals!}, the watch and validator verbs, {@code alter-meta!} and
		 * {@code reset-meta!} reach through its methods; {@code instance?} answers true
		 * of it. Only the store of such a row makes one.
		 */
		REFERENCE_INTERFACE("reference-interface",
				Set.of(ClojureInterfaces.IREFERENCE_P, ClojureInterfaces.IREF_P, ClojureInterfaces.IATOM_P,
						ClojureInterfaces.IATOM2_P),
				Set.of(), Map.of(), Set.of(ClojureInterfaces.REFERENCE_ROW), Set.of()),

		/**
		 * An interface a {@code definterface} defines, which a {@code deftype} or
		 * {@code reify} body implements: {@code instance?} tests the type's row for the
		 * interface's binary name and an instance call dispatches on the row's method, so
		 * no core verb grows an arm for one. Only the store of such a row makes one.
		 */
		DEFINED_INTERFACE("defined-interface", Set.of(), Set.of(), Map.of(), Set.of(ClojureInterfaces.DEFINED_ROW),
				Set.of()),

		/**
		 * A host interface no core verb reads ({@code ThreadFactory}, {@code Lock},
		 * {@code Closeable} ...), which a {@code deftype}, {@code reify} or
		 * {@code defrecord} body implements: {@code instance?} tests the type's row for
		 * the interface's binary name, and an instance call of a method no core verb
		 * answers calls the row's method of that name and count ahead of the refusal,
		 * whatever file defined the type. Only the store of such a row makes one.
		 */
		HOST_INTERFACE("host-interface", Set.of(ClojureInterfaces.HOST_METHOD_P, ClojureInterfaces.HOST_ROW_P),
				Set.of(), Map.of(), Set.of(ClojureInterfaces.HOST_ROW), Set.of()),

		/**
		 * A transient, which {@code persistent!} and the bang verbs edit and
		 * {@code count}, {@code empty?}, {@code get}, {@code nth}, {@code contains?},
		 * {@code find}, a call, a keyword's call, {@code counted?}, {@code ifn?},
		 * {@code indexed?}, {@code class}, {@code instance?}, the printer and {@code str}
		 * read, and the seq view refuses in the oracle's words: only {@code transient}
		 * and {@code conj!}'s value make one
		 * ({@link ClojureTransientLowering#PRODUCERS}). The alias is {@code indexed?}'s
		 * helper, to the one it called before transients. Ahead of {@link #INDEXED},
		 * whose alias renames that one in turn.
		 */
		TRANSIENT("transient",
				Set.of(ClojureTransientLowering.TRANSIENT_P, ClojureTransientLowering.VECTOR_P,
						ClojureTransientLowering.MAP_P, ClojureTransientLowering.SET_P),
				Set.of(), ClojureTransientLowering.ALIASES, ClojureTransientLowering.PRODUCERS, Set.of()),

		/**
		 * A delay, which {@code force}, {@code deref}, {@code realized?}, {@code delay?},
		 * {@code class}, {@code instance?}, the printer and {@code str} read: only
		 * {@code delay} makes one ({@link ClojureLazyLowering#MAKE_DELAY}). The aliases
		 * are {@code force} and {@code delay?}'s test, each to {@code progn}: the value
		 * itself and the {@code (progn value false)} every value answers without delays.
		 */
		DELAY("delay", Set.of(ClojureLazyLowering.DELAY_P), Set.of(),
				Map.of(ClojureLazyLowering.FORCE, "PROGN", ClojureLazyLowering.IS_DELAY, "PROGN"),
				Set.of(ClojureLazyLowering.MAKE_DELAY), Set.of()),

		/**
		 * A volatile, the atom cell carrying a second slot, whose own class {@code class}
		 * answers: only {@code volatile!} makes one, spelling the slot's mark
		 * ({@link ClojureStateLowering#VOLATILE_MARK}).
		 */
		VOLATILE("volatile", Set.of(ClojureStateLowering.VOLATILE_P), Set.of(), Map.of(),
				Set.of(ClojureStateLowering.VOLATILE_MARK.name()), Set.of()),

		/**
		 * A reference with a validator or a watch: an atom, a ref or an agent whose cell
		 * carries them, or a var whose tables do. Only {@code add-watch},
		 * {@code set-validator!} and an atom's options give one
		 * ({@link ClojureStateLowering#WATCH_PRODUCERS}); a ref or agent made with a
		 * {@code :validator} checks it through code of its own. The aliases are the atom
		 * cell's constructor, to {@code vector} (a one-long cell, with no room for
		 * either), and the atom verbs' aware helpers, each to its plain one; the views
		 * call the watches after an agent's action, a transaction's commit and an
		 * {@code alter-var-root}, and run a var's validator ahead of the last. A
		 * {@code def}, {@code defn} or {@code with-redefs} replacing a var's root goes
		 * through the same validator and watches: the test asks whether the var is
		 * guarded, the stores validate and notify around the cell's {@code setq}, and the
		 * statements validate and notify behind a definition keeping its shape. A
		 * {@code defmacro} site notes its present expander under its var key, so a
		 * computed {@code set-validator!} of its var checks the expander without touching
		 * the var's signaling site.
		 */
		WATCH("watched-reference", Set.of("RONTOLISP::%CLOJURE-VAR-GUARDED-P"), ClojureStateLowering.WATCH_VIEWS,
				ClojureStateLowering.WATCH_ALIASES, ClojureStateLowering.WATCH_PRODUCERS, Set.of(), false, Set.of(),
				Set.of(), Set.of(), Map.of(), Map.of("RONTOLISP::%CLOJURE-VAR-STORE", "SETQ"),
				Set.of("RONTOLISP::%CLOJURE-VAR-NOTIFY-STORED", "RONTOLISP::%CLOJURE-VAR-DEFN-NOTIFY",
						"RONTOLISP::%CLOJURE-NOTE-MACRO-EXPANDER"),
				null, null, Set.of()),

		/**
		 * A ref tracked for its history: only a {@code ref} made where the program names
		 * a history verb ({@code ref-history-count}, {@code ref-min-history},
		 * {@code ref-max-history}, called or as values) or names a history option
		 * registers ({@link ClojureStateLowering#REF_HISTORY_PRODUCERS}). The views
		 * register the ref beside its construction and bump the counts once its
		 * transaction committed; anything else folds them to the value they wrap, so a
		 * program naming no history verb lowers and splices as before. The owned
		 * definitions are the table and the history functions.
		 */
		REF_HISTORY("ref-history", Set.of(), ClojureStateLowering.REF_HISTORY_VIEWS, Map.of(),
				ClojureStateLowering.REF_HISTORY_PRODUCERS, Set.of(), false, Set.of(), Set.of(), Set.of(), Map.of(),
				Map.of(), Set.of(), "RONTOLISP::%CLOJURE-REF-HISTORY", null, Set.of()),

		/**
		 * Sorted maps and sets: no literal makes one, only the constructor and the
		 * constructors' values. The family stands behind the collection interfaces' (from
		 * {@link #COLLECTION} on), whose aliases rename a helper to one of its own
		 * ({@code %clojure-is-set-type} to {@code %clojure-is-set}): the strip goes
		 * family by family in this order, so a program making neither renames both steps.
		 */
		SORTED("sorted-collection",
				Set.of("RONTOLISP::%CLOJURE-SORTED-P", "RONTOLISP::%CLOJURE-SORTED-MAP-P",
						"RONTOLISP::%CLOJURE-SORTED-SET-P"),
				Set.of("RONTOLISP::%CLOJURE-SORTED-KEY", "RONTOLISP::%CLOJURE-SORTED-ITEMS",
						"RONTOLISP::%CLOJURE-SORTED-HASHED", "RONTOLISP::%CLOJURE-SORTED-SHRUNK",
						"RONTOLISP::%CLOJURE-SORTED-REWRAP"),
				Map.of("RONTOLISP::%CLOJURE-IS-SET", "RONTOLISP::%CLOJURE-SET-P", "RONTOLISP::%CLOJURE-IS-REVERSIBLE",
						"RONTOLISP::%CLOJURE-IS-VECTOR"),
				Set.of("RONTOLISP::%CLOJURE-SORTED-MAKE", "RONTOLISP::%CLOJURE-SORTED-MAP-V",
						"RONTOLISP::%CLOJURE-SORTED-MAP-BY-V", "RONTOLISP::%CLOJURE-SORTED-SET-V",
						"RONTOLISP::%CLOJURE-SORTED-SET-BY-V"),
				Set.of()),

		/**
		 * A decimal, the oracle's {@code java.math.BigDecimal}, and the math context
		 * {@code with-precision} binds, which arithmetic, the comparisons, the numeric
		 * predicates and casts, {@code range}, the printer, {@code str}, {@code format},
		 * {@code =}, {@code compare}, the hashes, the structural keys, {@code class}, a
		 * protocol's dispatch and {@code instance?} read: only an {@code M} literal
		 * (whose quoted wrapper names the tag {@link ClojureDecimalLowering#TAG}),
		 * {@code bigdec}, {@code with-precision}, a read, whose reader takes an {@code M}
		 * literal, the {@code java.math} constructions, statics and constants, and a
		 * {@code java:} member declaring a {@code BigDecimal} make one
		 * ({@link ClojureDecimalLowering#PRODUCERS}); the view is the answer of a member
		 * that may answer one ({@link ClojureDecimalLowering#HOST_VIEW}). The aliases are
		 * the decimal-aware helpers the lowering names in place of the plain numeric
		 * operators, each to its operator ({@link ClojureDecimalLowering#ALIASES}), and
		 * every definition named {@code %clojure-bd-} is the family's own. Ahead of
		 * {@link #HOST}: {@code instance?} of {@code Number}'s helper is an alias of the
		 * host test, which that family folds in turn.
		 */
		DECIMAL("decimal",
				Set.of(ClojureDecimalLowering.DECIMAL_P, ClojureDecimalLowering.DECIMAL_IN_P,
						ClojureDecimalLowering.VALUE_P),
				Set.of(ClojureDecimalLowering.HOST_VIEW), ClojureDecimalLowering.ALIASES,
				Reads.with(ClojureDecimalLowering.PRODUCERS.toArray(String[]::new)), Set.of(), false, Set.of(),
				Set.of(), Set.of(), Map.of(), ClojureDecimalLowering.PREFIX, null),

		/**
		 * The unbound root of a declared-never-defined name or a value-less {@code def}:
		 * only the store a file starts with (or a session's declare) makes one.
		 */
		UNBOUND("unbound-root", Set.of("RONTOLISP::%CLOJURE-UNBOUND-P"), Set.of(), Map.of(),
				Set.of("RONTOLISP::%CLOJURE-UNBOUND"), Set.of()),

		/**
		 * A stream value, which the printer and {@code str} spell as the oracle's
		 * {@code #object} of the host class its kind is: only a read of {@code *out*},
		 * {@code *in*} or {@code *err*} as a value, a {@code java.io.StringWriter}, a
		 * one-argument {@code StringBuilder}/{@code StringBuffer} or
		 * {@code java.io.StringWriter} construction, a reader over a
		 * {@code java.io.StringReader} and the {@code clojure.java.io} kernels and
		 * {@code java.io} constructions opening a file
		 * ({@link ClojureIoLowering#STREAM_PRODUCERS}) hand one to the program. The
		 * Common Lisp constructors the library and the binding forms call are no
		 * producer: naming one would splice the library into a Common Lisp program.
		 */
		STREAM("stream", Set.of("RONTOLISP::%CLOJURE-STREAM-P"), Set.of(), Map.of(), streamProducers(), Set.of()),

		/**
		 * The binding depth of the {@code clojure.core} specials {@code clojure.main}
		 * does not bind ({@code *out*}, {@code *in*}, {@code *err*}, {@code *agent*} and
		 * a few flags, {@link ClojureCoreSpecials#COUNTERS}), which {@code thread-bound?}
		 * reads through a var site of one and {@code set!} tests: every binding of the
		 * special rebinds its counter one deeper, and only those two read it.
		 */
		STREAM_DEPTH("stream-binding-depth", Set.of(), Set.of(), Map.of(), Set.of(), ClojureCoreSpecials.COUNTERS),

		/**
		 * The printer's reading of {@code *print-length*}, {@code *print-level*} and
		 * {@code *print-readably*}: the cut of a collection past the length, the
		 * {@code #} of one past the level, the depth each nested member is written one
		 * deeper at, and the readable switch. Only a program naming one of the three can
		 * set it away from its root, under which the printer writes what it wrote without
		 * them.
		 */
		PRINT_FLAGS("print-flags", Set.of("RONTOLISP::%CLOJURE-PRINT-CUT-P", "RONTOLISP::%CLOJURE-PRINT-DEEP-P"),
				Set.of("RONTOLISP::%CLOJURE-PRINT-READABLE"),
				Map.of("RONTOLISP::%CLOJURE-WRITE-NESTED", "RONTOLISP::%CLOJURE-WRITE"), printFlagProducers(),
				Set.of()),

		/**
		 * The printer's reading of {@code *print-meta*}: the {@code ^m} it writes ahead
		 * of a value carrying metadata. Its root is false, so only a program naming it
		 * can print one.
		 */
		PRINT_META("print-meta", Set.of("RONTOLISP::%CLOJURE-PRINT-META-P"), Set.of(), Map.of(),
				ClojureCoreSpecials.PRINT_META, Set.of()),

		/**
		 * A record or deftype a program defined a {@code print-method} for, which the
		 * printer writes through it: only the store of such a method
		 * ({@link ClojureDispatchLowering#PRINT_METHOD_ROW}, or
		 * {@link ClojureDispatchLowering#PRINT_METHOD_STORE} for a dispatch value read at
		 * run time) makes one. The store is a producer of {@link #PRINT_FLAGS} too: the
		 * method runs with {@code *print-readably*} bound to the printer's side, which a
		 * {@code pr} inside it reads through that family's view, as the oracle's
		 * {@code print} binds it.
		 */
		PRINT_METHOD("print-method", Set.of(ClojureDispatchLowering.PRINT_METHOD_P), Set.of(), Map.of(),
				Set.of(ClojureDispatchLowering.PRINT_METHOD_ROW, ClojureDispatchLowering.PRINT_METHOD_STORE), Set.of()),

		/**
		 * {@code print-method} as a value, which a multimethod verb's value arm is handed
		 * where it reads the registry: only a reference to the value makes one, so the
		 * {@code prefer-method} arm storing the printer's preference
		 * ({@link ClojureDispatchLowering#PRINT_METHOD_MULTI_P}) goes from a program
		 * naming none.
		 */
		PRINT_METHOD_VALUE("print-method-value", Set.of(ClojureDispatchLowering.PRINT_METHOD_MULTI_P), Set.of(),
				Map.of(), Set.of("RONTOLISP::%CLOJURE-PRINT-METHOD-V"), Set.of()),

		/**
		 * A protocol interface's class value ({@code schema.core.Schema}), the designator
		 * of its name: only its construction
		 * ({@link ClojureProtocolLowering#INTERFACE_CLASS}) makes one. {@code instance?}
		 * of the value, {@code isa?} and a multimethod's dispatch of a record's or
		 * deftype's class on it, the run-time dispatch value's canon, and the printer's
		 * walk to a {@code print-method} stored under it read the types implementing it;
		 * a program making none sheds those arms.
		 */
		PROTOCOL_INTERFACE("protocol-interface",
				Set.of("RONTOLISP::%CLOJURE-PROTOCOL-INTERFACE-P", "RONTOLISP::%CLOJURE-PROTOCOL-INTERFACE-INSTANCE-P",
						ClojureHierarchyLowering.INTERFACE_ISA, "RONTOLISP::%CLOJURE-PRINT-METHOD-WALK"),
				Set.of(), Map.of(), Set.of(ClojureProtocolLowering.INTERFACE_CLASS), Set.of()),

		/**
		 * A map the printer writes as {@code #:ns{...}} under
		 * {@code *print-namespace-maps*} (true at the root): one whose every key is a
		 * keyword or symbol of one namespace. Only a qualified keyword or symbol makes
		 * one -- a literal of either ({@link Family#qualifiedIdents}), or one of the
		 * library functions that build a keyword or symbol from a computed spelling, or
		 * call one that does (the constructors, {@code find-keyword}, {@code intern} and
		 * {@code loaded-libs} over the symbol constructor, and the reader), or one of the
		 * multimethod and protocol canon helpers that wrap a computed class spelling as a
		 * keyword ({@code %clojure-dispatch-value} and its key fold, the
		 * {@code %clojure-extends-*} key spellers and their {@code extends?} and
		 * {@code extend} callers).
		 */
		NAMESPACE_MAP("namespace-map", Set.of("RONTOLISP::%CLOJURE-PRINT-NS-MAP-P"), Set.of(), Map.of(), Set.of(
				"RONTOLISP::%CLOJURE-KEYWORD-1", "RONTOLISP::%CLOJURE-KEYWORD-2", "RONTOLISP::%CLOJURE-SYMBOL-1",
				"RONTOLISP::%CLOJURE-SYMBOL-2", "RONTOLISP::%CLOJURE-FIND-KEYWORD",
				"RONTOLISP::%CLOJURE-FIND-KEYWORD-2", "RONTOLISP::%CLOJURE-FIND-KEYWORD-V",
				"RONTOLISP::%CLOJURE-INTERN", "RONTOLISP::%CLOJURE-INTERN-V", "RONTOLISP::%CLOJURE-LOADED-LIBS",
				"RONTOLISP::%CLOJURE-READ", "RONTOLISP::%CLOJURE-READ-V", "RONTOLISP::%CLOJURE-READ-OPTS",
				"RONTOLISP::%CLOJURE-READ-FROM", "RONTOLISP::%CLOJURE-READ-STRING", "RONTOLISP::%CLOJURE-READ-STRING-V",
				"RONTOLISP::%CLOJURE-READ-STRING-OPTS", "RONTOLISP::%CLOJURE-RD-ANON-FN", "RONTOLISP::%CLOJURE-RD-ARG",
				"RONTOLISP::%CLOJURE-RD-ARG-PARAM", "RONTOLISP::%CLOJURE-RD-ATOM",
				"RONTOLISP::%CLOJURE-RD-BUILD-RECORD", "RONTOLISP::%CLOJURE-RD-CONDITIONAL",
				"RONTOLISP::%CLOJURE-RD-PRESERVED", "RONTOLISP::%CLOJURE-RD-DISPATCH", "RONTOLISP::%CLOJURE-RD-FORM",
				"RONTOLISP::%CLOJURE-RD-FORM-AT", "RONTOLISP::%CLOJURE-RD-ITEM", "RONTOLISP::%CLOJURE-RD-KEYWORD",
				"RONTOLISP::%CLOJURE-RD-MAP", "RONTOLISP::%CLOJURE-RD-META", "RONTOLISP::%CLOJURE-RD-RECORD",
				"RONTOLISP::%CLOJURE-RD-RECORD-OF", "RONTOLISP::%CLOJURE-RD-REQUIRED", "RONTOLISP::%CLOJURE-RD-SEQ",
				"RONTOLISP::%CLOJURE-RD-SET", "RONTOLISP::%CLOJURE-RD-SUPPRESSED", "RONTOLISP::%CLOJURE-RD-SYMBOL",
				"RONTOLISP::%CLOJURE-RD-SYMBOLIC", "RONTOLISP::%CLOJURE-RD-WRAP", "RONTOLISP::%CLOJURE-RD-ATOM-OF",
				"RONTOLISP::%CLOJURE-RD-NS-MAP", "RONTOLISP::%CLOJURE-RD-NS-MAP-OF", "RONTOLISP::%CLOJURE-RD-NS-KEY",
				"RONTOLISP::%CLOJURE-RD-IDENT", "RONTOLISP::%CLOJURE-RD-DATA-READ",
				"RONTOLISP::%CLOJURE-RD-EDN-FORM-AT", "RONTOLISP::%CLOJURE-RD-EDN-ATOM",
				"RONTOLISP::%CLOJURE-RD-EDN-DISPATCH", "RONTOLISP::%CLOJURE-RD-EDN-TAGGED",
				"RONTOLISP::%CLOJURE-EDN-FROM", "RONTOLISP::%CLOJURE-EDN-READ-STRING-1",
				"RONTOLISP::%CLOJURE-EDN-READ-STRING", "RONTOLISP::%CLOJURE-EDN-READ",
				"RONTOLISP::%CLOJURE-EDN-READ-STRING-V", "RONTOLISP::%CLOJURE-EDN-READ-V",
				"RONTOLISP::%CLOJURE-DISPATCH-VALUE", "RONTOLISP::%CLOJURE-DISPATCH-KEY",
				"RONTOLISP::%CLOJURE-EXTENDS-SPELLING", "RONTOLISP::%CLOJURE-EXTENDS-NAMED",
				"RONTOLISP::%CLOJURE-EXTENDS-KEY", "RONTOLISP::%CLOJURE-EXTENDS-P", "RONTOLISP::%CLOJURE-EXTEND"),
				Set.of(), true),

		/**
		 * An exception or a runtime error, which {@code class} reads the class of: only a
		 * program defining the exception reader {@code C%E-PARTS} -- the exception
		 * runtime of one that builds an exception, the catch runtime's of one that
		 * catches -- can hold one.
		 */
		EXCEPTION("exception", Set.of("RONTOLISP::%CLOJURE-EXCEPTION-P"), Set.of(), Map.of(), Set.of("C%E-PARTS"),
				Set.of()),

		/**
		 * A refusal carrying the class the oracle throws where the run-time library or
		 * the lowering refuses ({@link Family#refusals}): only a program reading a
		 * condition's class -- a catch by class, {@code class} or {@code instance?} of
		 * one, the exception a failed future's {@code deref} throws, whose message names
		 * it -- can tell it from the plain error reporting its message, so those readers
		 * are the family's producers. {@code vec}'s argument check, which refuses a
		 * non-collection as the oracle's {@code RuntimeException}, is its one view. Ahead
		 * of it {@link #EXCEPTION} folds the {@code class} arm of a program that can hold
		 * no condition.
		 */
		REFUSAL("refusal-class", Set.of("RONTOLISP::%CLOJURE-REFUSAL-P"), Set.of(ClojureRefusals.VEC_ARG),
				Map.of(ClojureRefusals.SUBS, "SUBSEQ", ClojureRefusals.CHAR_AT, "CHAR",
						ClojureRefusals.SUBS_BY_REFLECTION, "SUBSEQ", ClojureRefusals.CHAR_AT_BY_REFLECTION, "CHAR"),
				Set.of("RONTOLISP::%CLOJURE-CATCHES", ClojureDispatchLowering.EXCEPTION_CLASS,
						ClojureDispatchLowering.INSTANCE_OF, ClojureFutureLowering.FUTURE_START),
				Set.of(), false, Set.of(), ClojureRefusals.CARRIERS, Set.of(ClojureRefusals.CONDITION)),

		/**
		 * A regular-expression matcher, which {@code nth} reads the groups of and an
		 * instance call reaches {@code java.util.regex.Matcher}'s methods of
		 * ({@code .find}, {@code .lookingAt}, {@code .group} ...): only
		 * {@code re-matcher} (and its value) makes one.
		 */
		MATCHER("matcher", Set.of(ClojureStringLowering.MATCHER_VALUE_P), Set.of(), Map.of(),
				Set.of("RONTOLISP::%CLOJURE-RE-MATCHER"), Set.of()),

		/**
		 * A record, deftype or reify whose type has its own row of
		 * {@code clojure.core.protocols}' {@code CollReduce} or {@code IKVReduce}, which
		 * {@code reduce}, {@code reduce-kv} and the verbs the oracle builds on them hand
		 * to that row: only the store of such a row makes one
		 * ({@link ClojureLowering.ProtocolDef#reducerRow}), or of an interface row of
		 * {@link #REDUCE_INTERFACE}, {@code iteration}'s too, or of a
		 * {@code java.lang.Iterable} row, whose iterator {@code reduce} steps through the
		 * same arms ({@link #ITERABLE}). The view is the members such a reduction steps,
		 * which {@code group-by} and {@code frequencies} walk.
		 */
		REDUCIBLE("reducible", Set.of("RONTOLISP::%CLOJURE-COLL-REDUCIBLE-P", "RONTOLISP::%CLOJURE-KV-REDUCIBLE-P"),
				Set.of(ClojureSeqLowering.REDUCIBLE_ITEMS), Map.of(),
				Set.of("RONTOLISP::%CLOJURE-COLL-REDUCER-ROW", "RONTOLISP::%CLOJURE-KV-REDUCER-ROW",
						ClojureInterfaces.REDUCE_ROW, ClojureInterfaces.ITERATION, ClojureInterfaces.ITERATION_V,
						ClojureInterfaces.ITERABLE_ROW),
				Set.of()),

		/**
		 * A record, deftype or reify whose body implements
		 * {@code clojure.lang.IReduceInit}, {@code IReduce} or {@code IKVReduce}, which
		 * {@code reduce} and {@code reduce-kv} call ahead of the reducing protocols, like
		 * the oracle, and {@code vec} and {@code set} reduce: only the store of such a
		 * row makes one ({@link ClojureInterfaces}), {@code iteration}'s included, which
		 * makes a value of {@link #REDUCIBLE} too, whose functions hold these arms. The
		 * view is the members such a reduction steps, which {@code vec} and {@code set}
		 * walk.
		 */
		REDUCE_INTERFACE("reduce-interface",
				Set.of("RONTOLISP::%CLOJURE-REDUCE-INIT-P", "RONTOLISP::%CLOJURE-IREDUCE-P",
						"RONTOLISP::%CLOJURE-KVREDUCE-P", "RONTOLISP::%CLOJURE-KV-INTERFACE-P"),
				Set.of(ClojureInterfaces.REDUCE_INIT_ITEMS), Map.of(),
				Set.of(ClojureInterfaces.REDUCE_ROW, ClojureInterfaces.ITERATION, ClojureInterfaces.ITERATION_V),
				Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.Seqable},
		 * which the seq view ({@code seq}, {@code first}, {@code map}, {@code into} ...)
		 * and {@code seqable?} read through its {@code seq}: only the store of such a row
		 * makes one, {@code iteration}'s included, or of a {@code java.lang.Iterable} or
		 * {@code java.util.Map} row, whose seq the same clause steps ({@link #ITERABLE},
		 * {@link #JAVA_MAP}). The alias is the lazy-or-strict verbs' test of a lazy
		 * input, which takes such a value as one, and a lazy seq alone without it.
		 */
		SEQABLE("seqable", Set.of("RONTOLISP::%CLOJURE-SEQABLE-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-LAZY-INPUT-P", "RONTOLISP::%CLOJURE-LAZY-SEQ-P"),
				Set.of(ClojureInterfaces.SEQABLE_ROW, ClojureInterfaces.ITERATION, ClojureInterfaces.ITERATION_V,
						ClojureInterfaces.ITERABLE_ROW, ClojureInterfaces.JAVA_MAP_ROW),
				Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.Counted}
		 * (an {@code Indexed} one too), which {@code count}, {@code empty?} and
		 * {@code counted?} read through its {@code count}: only the store of such a row
		 * makes one.
		 */
		COUNTED("counted", Set.of("RONTOLISP::%CLOJURE-COUNTED-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.COUNTED_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.Indexed},
		 * which {@code nth}, vector destructuring and {@code indexed?} read through its
		 * {@code nth}: only the store of such a row makes one. The aliases are
		 * {@code indexed?}'s test, a vector's alone without the kind, and {@code nth} of
		 * two arguments, {@code %clojure-nth} with a nil default without it.
		 */
		INDEXED("indexed", Set.of("RONTOLISP::%CLOJURE-INDEXED-P"), Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-INDEXED", "RONTOLISP::%CLOJURE-IS-VECTOR", "RONTOLISP::%CLOJURE-NTH-2",
						"RONTOLISP::%CLOJURE-NTH"),
				Set.of(ClojureInterfaces.INDEXED_ROW), Set.of()),

		/**
		 * A deftype or reify whose body implements {@code clojure.lang.ILookup}, which
		 * {@code get}, a keyword's or symbol's call, map destructuring and {@code get-in}
		 * read through its {@code valAt}: only the store of such a row makes one.
		 */
		LOOKUP("lookup", Set.of("RONTOLISP::%CLOJURE-LOOKUP-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.LOOKUP_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.IFn} (or
		 * its supers {@code Callable} and {@code Runnable}), which a call, a function
		 * argument of any verb and {@code ifn?} reach through its {@code invoke}, and
		 * {@code apply} through its {@code applyTo}: only the store of such a row makes
		 * one. The view is {@code apply}'s function.
		 */
		INVOKABLE("invokable",
				Set.of("RONTOLISP::%CLOJURE-INVOKABLE-P", "RONTOLISP::%CLOJURE-CALLABLE-P",
						"RONTOLISP::%CLOJURE-RUNNABLE-P"),
				Set.of(ClojureInterfaces.APPLIED_FN), Map.of(), Set.of(ClojureInterfaces.INVOKABLE_ROW), Set.of()),

		/**
		 * A record, deftype or reify whose body implements {@code clojure.lang.IDeref},
		 * which {@code deref} and {@code @} read through its {@code deref}, or
		 * {@code IBlockingDeref}, whose {@code deref} of a timeout and a timeout value
		 * the three-argument {@code deref} reads: only the store of such a row makes one.
		 */
		DEREFABLE("derefable", Set.of("RONTOLISP::%CLOJURE-DEREFABLE-P", ClojureInterfaces.BLOCKING_DEREFABLE_P),
				Set.of(), Map.of(), Set.of(ClojureInterfaces.DEREFABLE_ROW), Set.of()),

		/**
		 * A deftype whose body implements {@code clojure.lang.IMeta} or {@code IObj},
		 * which {@code meta}, {@code with-meta} and {@code vary-meta} reach through its
		 * {@code meta} and {@code withMeta}: only the store of such a row makes one.
		 */
		META_INTERFACE("meta-interface", Set.of("RONTOLISP::%CLOJURE-IMETA-P", "RONTOLISP::%CLOJURE-IOBJ-P"), Set.of(),
				Map.of(), Set.of(ClojureInterfaces.META_ROW), Set.of()),

		/**
		 * A symbol carrying metadata -- {@code (:C%SYMBOL sym meta)} over the interned
		 * symbol, which no metadata can sit on -- which {@code meta}, {@code with-meta},
		 * {@code symbol?} and the ident predicates, {@code name}, {@code namespace},
		 * {@code symbol}, {@code keyword}, the printer, {@code str}, {@code =},
		 * {@code compare}, the hashes, a call, {@code ifn?}, {@code class},
		 * {@code instance?}, a protocol's dispatch and a {@code java:} member's argument
		 * read as its bare symbol. It keys a map or a set as itself, which a lookup or a
		 * store by its bare symbol or by another such symbol finds: a bare symbol key's
		 * view, a literal one's too ({@link ClojureCollectionLowering#SYMBOL_KEY}),
		 * answers the key its table holds for it. The other view is {@code case}'s
		 * dispatch value. Only a quote, a syntax-quote template or a macro argument of
		 * {@code ^m sym} ({@link ClojureCoreLowering#SYMBOL_WITH_META}),
		 * {@code with-meta} and {@code vary-meta} of a symbol, and a read of
		 * {@code ^m sym} make one.
		 */
		SYMBOL_META("symbol-meta", Set.of(ClojureCoreLowering.META_SYMBOL_P),
				Set.of(ClojureCoreLowering.SYMBOL_BARE, ClojureCollectionLowering.SYMBOL_KEY), Map.of(),
				Reads.with(ClojureCoreLowering.SYMBOL_WITH_META, "RONTOLISP::%CLOJURE-WITH-META",
						"RONTOLISP::%CLOJURE-WITH-META-V", "RONTOLISP::%CLOJURE-VARY-META",
						"RONTOLISP::%CLOJURE-VARY-META-V"),
				Set.of()),

		/**
		 * A var -- {@code (:C%VAR name cell)} --, whose class {@code class} and a class
		 * dispatch read through the class tag's arm
		 * ({@link ClojureDispatchLowering#VAR_VALUE_P}): {@code clojure.lang.Var}, where
		 * the wrapper would read as a list. Only {@code #'x}, a dynamic var's site, a
		 * {@code with-local-vars} cell and {@code intern} make one.
		 */
		VAR("var", Set.of(ClojureDispatchLowering.VAR_VALUE_P), Set.of(), Map.of(),
				Set.of("RONTOLISP::%CLOJURE-VAR", "RONTOLISP::%CLOJURE-VAR-DYNAMIC", "RONTOLISP::%CLOJURE-LOCAL-VAR",
						"RONTOLISP::%CLOJURE-INTERN", "RONTOLISP::%CLOJURE-INTERN-V",
						"RONTOLISP::%CLOJURE-INTERN-BARE"),
				Set.of()),

		/**
		 * A record, deftype or reify whose body overrides {@code Object}'s
		 * {@code toString}, {@code equals} or {@code hashCode}, which {@code str}, the
		 * printer, {@code =} and the instance calls read: only the store of such a row
		 * makes one.
		 */
		OBJECT_METHODS("object-methods",
				Set.of("RONTOLISP::%CLOJURE-TO-STRING-P", "RONTOLISP::%CLOJURE-EQUALS-P",
						"RONTOLISP::%CLOJURE-HASH-CODE-P"),
				Set.of(), Map.of(), Set.of(ClojureInterfaces.OBJECT_ROW), Set.of()),

		/**
		 * A deftype or reify whose type has a hash of its own ({@code IHashEq}'s
		 * {@code hasheq} or an {@code Object} {@code hashCode}) and an equality other
		 * than identity, which keys a map or a set by value, as the oracle's hash map
		 * holds it: the structural keys take it, bucketed with every value {@code =} to
		 * it. Only the store of an {@code IHashEq} row or of an {@code Object} row makes
		 * one.
		 */
		TYPED_KEY("typed-key", Set.of("RONTOLISP::%CLOJURE-TYPED-KEY-P"), Set.of(), Map.of(),
				Set.of(ClojureInterfaces.HASHEQ_ROW, ClojureInterfaces.OBJECT_ROW), Set.of()),

		/**
		 * A deftype or reify with a face -- an implementation of the Java interfaces its
		 * body implements, overriding the {@code Object} methods it overrides, standing
		 * for the value -- which {@code %clojure-host-member} hands Java for it
		 * ({@link ClojureJavaFaces}): only the registration of a type's maker makes one,
		 * which the lowering emits only in a program naming a {@code java:} operator.
		 */
		JAVA_FACE("java-face", Set.of(ClojureJavaFaces.FACE_P), Set.of(), Map.of(), Set.of(ClojureJavaFaces.FACE_TAG),
				Set.of()),

		/**
		 * A read in clojure.edn's grammar, which the run-time reader's EDN clauses take:
		 * only the {@code clojure.edn} entries ({@link ClojureEdnLowering}) start one.
		 */
		EDN("edn-read", Set.of("RONTOLISP::%CLOJURE-RD-EDN-P"), Set.of(), Map.of(),
				Set.of("RONTOLISP::%CLOJURE-EDN-READ-STRING-1", "RONTOLISP::%CLOJURE-EDN-READ-STRING",
						"RONTOLISP::%CLOJURE-EDN-READ", "RONTOLISP::%CLOJURE-EDN-READ-STRING-V",
						"RONTOLISP::%CLOJURE-EDN-READ-V"),
				Set.of()),

		/**
		 * A data reader, which the run-time reader asks for a tagged literal ahead of the
		 * default {@code #inst} and {@code #uuid}, and {@code *default-data-reader-fn*}
		 * after them: only a program naming {@code *data-readers*} or
		 * {@code *default-data-reader-fn*} can install one -- the lowering names the
		 * first for a program whose {@code data_readers.clj} files map a tag and that
		 * reads at run time ({@link ClojureDataReaders#noteRuntimeReads}).
		 */
		DATA_READERS("data-readers", Set.of("RONTOLISP::%CLOJURE-RD-DATA-READERS-P"), Set.of(), Map.of(),
				Set.of("RONTOLISP::%CLOJURE-DATA-READERS", "RONTOLISP::%CLOJURE-DEFAULT-DATA-READER-FN"), Set.of()),

		/**
		 * A reader conditional or a tagged literal, which the printer, {@code str},
		 * {@code =}, the structural keys and their hash, {@code get}, {@code class} and
		 * {@code instance?} read, and the run-time reader's {@code :preserve} clauses
		 * build: only a read that may take an options map ({@code read-string} or
		 * {@code read} with one, or as a value) and the two constructors make one. The
		 * aliases are the two predicates' calls {@code (p value false)}, which stand for
		 * {@code (progn value false)}.
		 */
		READER_VALUE("reader-value",
				Set.of(ClojurePredicateLowering.READER_VALUE_P, ClojurePredicateLowering.READER_COND_P,
						ClojurePredicateLowering.TAGGED_LITERAL_P, "RONTOLISP::%CLOJURE-RD-PRESERVE-P",
						"RONTOLISP::%CLOJURE-RD-PRESERVING-P"),
				Set.of(),
				Map.of("RONTOLISP::%CLOJURE-IS-READER-CONDITIONAL", "PROGN", "RONTOLISP::%CLOJURE-IS-TAGGED-LITERAL",
						"PROGN"),
				Set.of("RONTOLISP::%CLOJURE-READ-STRING-OPTS", "RONTOLISP::%CLOJURE-READ-OPTS",
						"RONTOLISP::%CLOJURE-READ-STRING-V", "RONTOLISP::%CLOJURE-READ-V",
						"RONTOLISP::%CLOJURE-READER-CONDITIONAL", "RONTOLISP::%CLOJURE-READER-CONDITIONAL-V",
						"RONTOLISP::%CLOJURE-TAGGED-LITERAL", "RONTOLISP::%CLOJURE-TAGGED-LITERAL-V"),
				Set.of()),

		/**
		 * An instant -- a Date, a Timestamp or a Calendar -- which the printer,
		 * {@code str}, {@code =}, {@code compare} (and the sorted collections' default
		 * comparator), the structural keys' hash, {@code class} and its class name,
		 * {@code instance?}, {@code inst?}, the instance calls and a {@code java:}
		 * member's argument read: only an {@code #inst} literal, a read
		 * ({@code read-string}, {@code read}, {@code clojure.edn}), whose default
		 * {@code #inst} reader makes one, the {@code clojure.instant} kernels,
		 * {@code rontolisp.internal.ring/date} (the literal's constructor) and a
		 * construction of {@code java.util.Date} or {@code java.sql.Timestamp}
		 * ({@link ClojureTimeValueLowering}) make one.
		 */
		INSTANT("instant",
				Set.of(ClojurePredicateLowering.INSTANT_P, ClojurePredicateLowering.INST_P,
						ClojurePredicateLowering.DATE_P, ClojurePredicateLowering.TIMESTAMP_P,
						ClojurePredicateLowering.CALENDAR_P),
				Set.of(), Map.of(),
				Reads.with(ClojureDefaultReaders.MAKE_INST, "RONTOLISP::%CLOJURE-INSTANT-READ-DATE",
						"RONTOLISP::%CLOJURE-INSTANT-READ-TIMESTAMP", "RONTOLISP::%CLOJURE-INSTANT-READ-CALENDAR",
						"RONTOLISP::%CLOJURE-INSTANT-READ", "RONTOLISP::%CLOJURE-INSTANT-OF",
						ClojureTimeValueLowering.NEW_DATE, ClojureTimeValueLowering.NEW_TIMESTAMP,
						ClojurePortableCalendarLowering.NEW, ClojurePortableCalendarLowering.NOW),
				Set.of()),

		/**
		 * A UUID, which the printer, {@code str}, {@code compare} (and the sorted
		 * collections' default comparator), the structural keys' hash, {@code class} and
		 * its class name, {@code instance?}, {@code uuid?}, the instance calls and a
		 * {@code java:} member's argument read: only a {@code #uuid} literal, a read,
		 * whose default {@code #uuid} reader makes one, {@code random-uuid},
		 * {@code parse-uuid} and a {@code java.util.UUID} construction or static make
		 * one. The alias is {@code uuid?}'s call
		 * {@code (is-uuid value "java.util.UUID")}, which stands for the host test it
		 * made before.
		 */
		UUID("uuid", Set.of(ClojurePredicateLowering.UUID_P), Set.of(),
				Map.of(ClojurePredicateLowering.IS_UUID, "RONTOLISP::%CLOJURE-HOST-INSTANCE-P"),
				Reads.with(ClojureDefaultReaders.MAKE_UUID, "RONTOLISP::%CLOJURE-RANDOM-UUID",
						"RONTOLISP::%CLOJURE-RANDOM-UUID-V", "RONTOLISP::%CLOJURE-PARSE-UUID",
						"RONTOLISP::%CLOJURE-PARSE-UUID-V", "RONTOLISP::%CLOJURE-READ-UUID",
						"RONTOLISP::%CLOJURE-UUID-OF", ClojureTimeValueLowering.UUID_FROM_STRING),
				Set.of()),

		/**
		 * What a method table's key stands for where its dispatch value holds a class,
		 * noted beside a {@code defmethod}'s row
		 * ({@link ClojureDispatchLowering#NOTE_CLASS_ROW}): only {@code methods} reads
		 * it, keying such a row by the class value; a program calling no {@code methods}
		 * sheds the notes. Ahead of {@link #CLASS_DESIGNATOR}, whose values the notes
		 * that stay make.
		 */
		METHOD_CLASS_ROW("method-class-row", Set.of(), Set.of(), Map.of(),
				Set.of(ClojureDispatchLowering.MULTI_METHODS), Set.of(), false, Set.of(), Set.of(), Set.of(), Map.of(),
				Map.of(),
				Set.of(ClojureDispatchLowering.NOTE_CLASS_ROW, ClojureDispatchLowering.NOTE_VECTOR_ROW,
						ClojureDispatchLowering.NOTE_VALUE_ROW),
				null, null, Set.of()),

		/**
		 * The class a protocol is extended to, noted beside the rows
		 * ({@link ClojureProtocolLowering#NOTE_EXTENDER}): only {@code extenders} reads
		 * it. Ahead of {@link #CLASS_DESIGNATOR}, as the next is.
		 */
		EXTENDER("extender", Set.of(), Set.of(), Map.of(), extendersReads(), Set.of(), false, Set.of(), Set.of(),
				Set.of(), Map.of(), Map.of(), Set.of(ClojureProtocolLowering.NOTE_EXTENDER), null, null, Set.of()),

		/**
		 * The class a {@code derive} takes as its child, whose tag the hierarchy holds:
		 * the view notes the two ({@link ClojureHierarchyLowering#DERIVED_KEY}), and only
		 * {@code descendants} reads them.
		 */
		DERIVED_CLASS("derived-class", Set.of(), Set.of(ClojureHierarchyLowering.DERIVED_KEY), Map.of(),
				Set.of(ClojureHierarchyLowering.DERIVED_VALUES), Set.of()),

		/**
		 * A class designator {@code (:C%CLASS name)}: a record's or deftype's class (its
		 * dispatch tag, which its name evaluates to and {@code class} answers), what
		 * {@code class} answers where the program does not reach the host, and a class
		 * literal where no host is. The printer, {@code str}, {@code class},
		 * {@code instance?} of {@code Class}, the hashes, {@code identical?},
		 * {@code cast}, {@code class?}, the class chains, the
		 * {@code .getName}/{@code .getSimpleName} arms and a {@code java:} member's
		 * argument read one, and the dispatcher reads a dispatch value that is one as its
		 * kind ({@link ClojureDispatchLowering#DISPATCH_KIND}, a view): only a
		 * construction spelling the {@code :C%CLASS} tag, {@code class}'s run-time
		 * answer, a class value of a name ({@link ClojureInteropLowering#CLASS_VALUE}), a
		 * protocol interface's class value
		 * ({@link ClojureProtocolLowering#INTERFACE_CLASS}) and a row's note
		 * {@code methods} reads make one. The alias is {@code class?}'s call
		 * {@code (is-class value "java.lang.Class")}, which stands for the host test it
		 * made before designators answered it.
		 */
		CLASS_DESIGNATOR("class-designator", Set.of(ClojurePredicateLowering.CLASS_DESIGNATOR_P),
				Set.of(ClojureDispatchLowering.DISPATCH_KIND),
				Map.of(ClojurePredicateLowering.IS_CLASS, "RONTOLISP::%CLOJURE-HOST-INSTANCE-P"), classValueProducers(),
				Set.of()),

		/**
		 * A class value where a method table or a hierarchy holds the class's tag: the
		 * views read the key of a computed dispatch value's row as the key a class
		 * spelling stores ({@link ClojureDispatchLowering#CLASS_TAGS} and the two beside
		 * it). A designator's producers make one, and where the host is any {@code java:}
		 * operator, whose class objects the designator's views leave to the host's walk.
		 */
		CLASS_KEY("class-key", Set.of(),
				Set.of(ClojureDispatchLowering.CLASS_TAGS, ClojureDispatchLowering.ROW_KEY,
						ClojureDispatchLowering.SPELLED_CLASS),
				Map.of(), classValueProducers(), Set.of(), false, Set.of(), Set.of(), Set.of(), Map.of(), Map.of(),
				Set.of(), null, null, Set.copyOf(LispNames.JAVA_OPERATORS_QUALIFIED)),

		/**
		 * A note of a dispatch vector holding a class or of a computed dispatch value,
		 * which {@code methods} reads beside the class-spelled rows' (the arm its test
		 * guards): only the store of such a row makes one.
		 */
		METHOD_VALUE_ROW("method-value-row", Set.of("RONTOLISP::%CLOJURE-VALUE-NOTE-P"),
				Set.of(ClojureDispatchLowering.ROW_KEY, ClojureDispatchLowering.NOTE_VECTOR_ROW), null,
				METHOD_CLASS_ROW),

		/**
		 * A namespace, which the printer, {@code str} and {@code class} spell: only a
		 * read of {@code *ns*} (whose root and switches build one), {@code the-ns},
		 * {@code find-ns} and a var's {@code .ns} hand one to the program.
		 */
		NAMESPACE("namespace", Set.of("RONTOLISP::%CLOJURE-NS-OBJECT-P"), Set.of(), Map.of(),
				Set.of(ClojureCoreSpecials.NS_OBJECT, "RONTOLISP::%CLOJURE-THE-NS", "RONTOLISP::%CLOJURE-FIND-NS",
						"RONTOLISP::%CLOJURE-ALL-NS", "RONTOLISP::%CLOJURE-CREATE-NS", "RONTOLISP::%CLOJURE-REMOVE-NS",
						"RONTOLISP::%CLOJURE-LOADED-LIBS", "RONTOLISP::%CLOJURE-INTERN", "RONTOLISP::%CLOJURE-VAR-SET",
						"RONTOLISP::%CLOJURE-WITH-REDEFS-FN", "RONTOLISP::%CLOJURE-VAR-NS"),
				Set.of()),

		/**
		 * A local binding, what a macro's {@code &env} holds for a local
		 * ({@code Compiler$LocalBinding}'s members, the instance calls): only an
		 * expansion's {@code &env}, built in the macro-time image, and
		 * {@code riddley.compiler}'s registrations make one.
		 */
		LOCAL_BINDING("local-binding", Set.of(ClojureMacroLowering.LOCAL_BINDING_P), Set.of(), Map.of(),
				Set.of(ClojureMacroLowering.LOCAL_BINDING, "RONTOLISP::%CLOJURE-LOCALS-BINDING"), Set.of()),

		/**
		 * A fn's class name, the oracle's {@code ns$name} for a var's function: only
		 * {@code class} of a fn reads it ({@link ClojureDispatchLowering#CLASS_OF},
		 * {@link ClojureValueMethodLowering#FN_CLASS_NAME},
		 * {@link ClojureValueMethodLowering#FN_CLASS}), {@code .getClass} through
		 * {@code class}. The statements register a {@code defn}'s function, and a
		 * {@code def}'s whose value is a fn literal, beside the definition; a program
		 * reading no fn's class sheds them.
		 */
		FN_CLASS("fn-class", Set.of(), Set.of(), Map.of(),
				Set.of(ClojureValueMethodLowering.FN_CLASS_NAME, ClojureValueMethodLowering.FN_CLASS,
						ClojureDispatchLowering.CLASS_OF),
				Set.of(), false, Set.of(), Set.of(), Set.of(), Map.of(), Map.of(),
				Set.of(ClojureValueMethodLowering.NOTE_FN_CLASS), null, null, Set.of()),

		/**
		 * The bases of a record's or deftype's class: only {@code supers} and
		 * {@code bases} read them ({@link ClojureCoreLowering#SUPERS},
		 * {@link ClojureCoreLowering#BASES}). The statement notes them beside the type's
		 * definition ({@link ClojureProtocolLowering#NOTE_TYPE_BASES}); a program reading
		 * neither sheds it.
		 */
		TYPE_BASES("type-bases", Set.of(), Set.of(), Map.of(),
				Set.of(ClojureCoreLowering.SUPERS, ClojureCoreLowering.SUPERS_V, ClojureCoreLowering.BASES,
						ClojureCoreLowering.BASES_V),
				Set.of(), false, Set.of(), Set.of(), Set.of(), Map.of(), Map.of(),
				Set.of(ClojureProtocolLowering.NOTE_TYPE_BASES), null, null, Set.of()),

		/**
		 * A byte array, which the printer, {@code str}, {@code class}, the seq view,
		 * {@code count}, {@code empty?}, {@code nth}, {@code get}, {@code contains?},
		 * {@code aget}, {@code aset}, {@code alength}, a {@code java:} member's argument,
		 * {@code String.} and the byte consumers of clojure.java.io, the Ring adapter and
		 * the HTTP client read: only {@code byte-array}, {@code .getBytes} and the
		 * readers answering one ({@link ClojureBytesLowering#PRODUCERS}) make one -- and,
		 * where the host is, any {@code java:} operator, since a {@code byte[]} Java
		 * answers, or a host collection holds, is one ({@link #hostProducers}). The
		 * aliases are {@code aget}, {@code alength}, {@code bytes?} and a {@code String}
		 * construction, each to the form it lowered to before byte arrays, and the setter
		 * {@code aset}'s. Ahead of {@link #HOST}: the construction's alias is
		 * {@code java:new}, which that family reads as a producer.
		 */
		BYTES("byte-array",
				Set.of(ClojureBytesLowering.BYTES_P, ClojureBytesLowering.ARRAY_STREAM_P,
						ClojureBytesLowering.BUFFERED_OUTPUT_P),
				Set.of(), ClojureBytesLowering.ALIASES, ClojureBytesLowering.PRODUCERS, Set.of(), false, Set.of(),
				Set.of(), Set.of(), ClojureBytesLowering.SETTERS, null, null,
				Set.copyOf(LispNames.JAVA_OPERATORS_QUALIFIED)),

		/**
		 * A {@code clojure.java.io} value -- a {@code java.io.File}, a URL, a URI, a byte
		 * stream, a character stream the namespace made over one -- which the printer,
		 * {@code str}, {@code =}, the hash, {@code class}, {@code instance?}, a
		 * protocol's dispatch, {@code slurp}, {@code spit}, {@code line-seq} and an
		 * instance call read, and any value {@code slurp} and {@code spit} open through
		 * the loaded namespace: only the namespace's kernels and the lowering's
		 * {@code java.io} constructions make one ({@link ClojureIoLowering#PRODUCERS}),
		 * {@code rontolisp.http-client}'s kernel, whose {@code :as :stream} body is a
		 * byte stream over the reply, and {@code ring.adapter.rontolisp}'s application,
		 * whose request {@code :body} is a byte stream over the request's octets.
		 */
		IO("io-value", Set.of(ClojureIoLowering.IO_P, ClojureIoLowering.IO_INSTANCE_P, ClojureIoLowering.OPENABLE_P),
				Set.of(ClojureIoLowering.HOST_VIEW), Map.of(), ioProducers(), Set.of()),

		/**
		 * A rontolisp future or stream -- what {@code rontolisp.http-client} answers
		 * under {@code :async true}, and the reply body it answers under
		 * {@code :as :stream} or a read of an {@code http:} or {@code https:} URL opens
		 * -- which {@code deref} and {@code future?} read through the await runtime and
		 * {@code slurp}, {@code clojure.java.io/reader}, {@code .close} and a Ring
		 * response body take, and the reads of {@code clojure.java.io} that open such a
		 * URL ({@link ClojureIoLowering#REMOTE_P}): only the client's kernel and the
		 * install of the transport those reads go through
		 * ({@link ClojureIoLowering#INSTALL_FETCH}) make one, so a program that fetches
		 * nothing folds every arm. Ahead of {@link #HOST}: {@code future?}'s call
		 * {@code (future-or-host-p value false)} stands for
		 * {@code (host-future-p value false)}, which that family folds in turn.
		 */
		FETCH("fetch",
				Set.of(ClojureStateLowering.FUTURE_P, ClojureStateLowering.ASYNC_STREAM_P, ClojureIoLowering.REMOTE_P,
						ClojureIoLowering.RESPONSE_P),
				Set.of(), Map.of(ClojurePredicateLowering.FUTURE_OR_HOST_P, ClojurePredicateLowering.HOST_FUTURE_P),
				Set.of(ClojureKernelLowering.HTTP_REQUEST, ClojureIoLowering.INSTALL_FETCH), Set.of()),

		/**
		 * A portable {@code java.util.IdentityHashMap}, whose members an instance call
		 * reads: only its construction makes one
		 * ({@link ClojurePortableIdentityMapLowering}), so a program making none folds
		 * the arm every {@code .get}, {@code .put} and the rest carry.
		 */
		IDENTITY_MAP("identity-map", Set.of(ClojurePortableIdentityMapLowering.IDENTITY_MAP_P),
				Set.of(ClojurePortableIdentityMapLowering.IDENTITY_MAP_NEW,
						ClojurePortableIdentityMapLowering.IDENTITY_MAP_NEW_EQUAL),
				ClojurePortableIdentityMapLowering.OWNED),

		/**
		 * A Clojure future -- what {@code future}, {@code future-call} and {@code pmap}
		 * spawn on a thread of its own -- which the future verbs, {@code realized?} and
		 * {@code deref} (with or without a timeout) read through the host task: only
		 * those three make one (on the interpreter and the JVM; the WASM backends refuse
		 * the call), so a program making none folds every arm.
		 */
		FUTURE("future", Set.of(ClojureFutureLowering.WRAPPER_P), Set.of(), Map.of(),
				Set.of(ClojureFutureLowering.FUTURE_START), Set.of()),

		/**
		 * A Clojure promise, which {@code realized?}, {@code deliver} and {@code deref}
		 * (with or without a timeout) read: only {@code promise} makes one, where a
		 * thread can wait on it, so a program making none folds every arm.
		 */
		PROMISE("promise", Set.of(ClojureFutureLowering.PROMISE_P), Set.of(), Map.of(),
				Set.of(ClojureFutureLowering.PROMISE_MAKE), Set.of()),

		/**
		 * A reader over a fetched reply's body that decodes it as it arrives -- the
		 * prelude's text pull stream, a Gray character stream, over the body's chunks --
		 * which the io kernels open over a byte stream reading a reply
		 * ({@link ClojureIoLowering#REPLY_INPUT_P}) and which {@code line-seq} reads
		 * lazily, a close closes and the rest of whose text a {@code slurp} takes at once
		 * ({@link ClojureIoLowering#REPLY_READER_P}): only a kernel opening a reader over
		 * a byte stream makes one -- {@code clojure.java.io}'s reader, an
		 * {@code InputStreamReader} construction, {@code line-seq} of a byte stream --
		 * and only in a program that fetches ({@link Family#requires}). The reader's
		 * definitions are the family's own ({@link ClojureIoLowering#REPLY_PREFIX}): they
		 * name the prelude's Gray class, whose splice brings the Gray streams' protocol
		 * and call-site rewrite in, so a program that fetches and opens no reader, or
		 * opens readers and fetches nothing, compiles as before it existed, its readers
		 * decoding a byte stream at once.
		 */
		REPLY_READER("reply-reader", Set.of(ClojureIoLowering.REPLY_READER_P, ClojureIoLowering.REPLY_INPUT_P),
				Set.of(ClojureIoLowering.OPEN_READER, ClojureIoLowering.DECODING_READER, ClojureIoLowering.LINE_SEQ),
				ClojureIoLowering.REPLY_PREFIX, FETCH),

		/**
		 * A {@code clojure.lang.LineNumberingPushbackReader}, whose line and column a
		 * method call reads, whose {@code unread} and {@code close} are its own and whose
		 * closed reads are the oracle's {@code IOException}
		 * ({@link ClojureIoLowering#LINE_READER_P}): only its construction makes one
		 * ({@link ClojureIoLowering#LINE_READER_NEW}). It is the prelude's text pull
		 * stream, a Gray class, so its definitions are the family's own
		 * ({@link ClojureIoLowering#LINE_READER_PREFIX}) and a program building none
		 * compiles as before it existed.
		 */
		LINE_READER("line-reader", Set.of(ClojureIoLowering.LINE_READER_P), Set.of(ClojureIoLowering.LINE_READER_NEW),
				ClojureIoLowering.LINE_READER_PREFIX),

		/**
		 * A {@code jar:} URL whose entry is read from its jar when the program runs,
		 * which {@code clojure.java.io}'s reads ({@code slurp}, the readers and byte
		 * streams, {@code .openStream}) and {@code ring.util.response}'s directory test
		 * take ({@link ClojureIoLowering#JAR_P}): only a resource lookup of a name
		 * computed at run time over a source path holding a jar makes one
		 * ({@link ClojureIoLowering#JAR_RESOURCE}). The jar reader -- a zip file's
		 * central directory, an entry inflated -- is the family's own
		 * ({@link ClojureIoLowering#JAR_PREFIX}): it names {@code read-sequence} and a
		 * two-argument {@code file-position}, which the Gray streams' rewrite and the
		 * prelude's selection read by name before the pruner runs, so it goes with the
		 * arms and a program reading no jar compiles as before it existed.
		 */
		JAR("jar-entry", Set.of(ClojureIoLowering.JAR_P), Set.of(ClojureIoLowering.JAR_RESOURCE),
				ClojureIoLowering.JAR_PREFIX),

		/**
		 * A byte stream over a file whose {@code mark} is the position the file had and
		 * whose {@code reset} seeks back to it ({@link ClojureIoLowering#SEEK_P}): only a
		 * program calling {@code reset} ({@link ClojureIoLowering#M_RESET}) uses one. The
		 * seek is the family's own ({@link ClojureIoLowering#SEEK_PREFIX}): a
		 * two-argument {@code file-position}, which the Gray streams' rewrite reads by
		 * name before the pruner runs, so it goes with the arms and a program calling no
		 * {@code reset} compiles as before it existed.
		 */
		SEEK("file-seek", Set.of(ClojureIoLowering.SEEK_P), Set.of(ClojureIoLowering.M_RESET),
				ClojureIoLowering.SEEK_PREFIX),

		/**
		 * A host object, which {@code instance?} asks the host the class of, {@code =}
		 * compares as a collection with a Clojure one, {@code seq}, {@code count},
		 * {@code empty?}, {@code get} and {@code contains?} read as one, the map verbs
		 * read as a map (the views are {@code select-keys}' key list, the map
		 * {@code merge-with} walks and the Java component stamp of a {@code make-array}
		 * or {@code .split} array, {@link ClojureInteropLowering#HOST_ARRAY_COMPONENT}),
		 * {@code compare} orders by its {@code compareTo} and the printer writes readably
		 * as its Clojure kind: only a {@code java:} operator hands one to the program.
		 * The aliases are {@code instance?} of a class a core kind's value is and a host
		 * object may be ({@code Number}, {@code CharSequence}), each to the kind's own
		 * test, and {@code future?}'s call {@code (host-future-p value false)}, which
		 * stands for {@code (progn value false)}.
		 */
		HOST("host-object",
				Set.of(ClojureDispatchLowering.HOST_OBJECT_P, "RONTOLISP::%CLOJURE-HOST-EQUAL-P",
						ClojureCollectionLowering.HOST_SEQABLE_P),
				Set.of(ClojureUpdateLowering.HOST_SELECT_KEYS, ClojureUpdateLowering.HOST_TABLE,
						ClojureIoLowering.HOST_FILE_PATH, ClojureInteropLowering.HOST_ARRAY_COMPONENT),
				Map.of("RONTOLISP::%CLOJURE-HOST-NUMBER-P", "NUMBERP", "RONTOLISP::%CLOJURE-HOST-CHAR-SEQUENCE-P",
						"STRINGP", ClojurePredicateLowering.HOST_FUTURE_P, "PROGN"),
				Set.copyOf(LispNames.JAVA_OPERATORS_QUALIFIED), Set.of()),

		/**
		 * A host exception: a host {@code Throwable} ({@link #HOST_THROWABLE_P}) -- which
		 * {@code throw} signals as itself, {@code ex-cause} answers the cause of and a
		 * cause argument keeps -- and the {@code java:java-exception} standing for one
		 * ({@link #HOST_FAILURE_P}: a {@code java:} member that threw, a host
		 * {@code Throwable} thrown), which a catch takes by that exception's class and
		 * binds as the exception. Only a {@code java:} operator makes one, and only where
		 * the host is: a program compiled for wasm, where {@code java:} is a call-time
		 * error, has the family's arms folded like a program naming no {@code java:}
		 * operator ({@code eval/ClojureLibrary}), so it compiles to the bytes it did
		 * before host exceptions crossed the boundary. {@link #LISP_INSTANCE_P} keeps a
		 * condition off the host arms' {@code java:} calls, which would hand it over as
		 * the host exception it stands for; {@link #HOST_TWIN_P} is the host exception
		 * such a call built, which reads as the program's exception again.
		 */
		HOST_EXCEPTION("host-exception", Set.of(HOST_THROWABLE_P, HOST_FAILURE_P, LISP_INSTANCE_P, HOST_TWIN_P),
				Set.of(), Map.of(), Set.copyOf(LispNames.JAVA_OPERATORS_QUALIFIED), Set.of());

		private final String label;

		/** The arm tests. */
		final Set<String> tests;

		/** The views, each answering its first argument for a value of no such kind. */
		final Set<String> views;

		/** The kind-aware helpers, to the plain one each stands for without the kind. */
		final Map<String, String> aliases;

		/** What makes a value of the kind. */
		final Set<String> producers;

		/**
		 * The binding-depth counters: a {@code let}/{@code let*} pair rebinding one a
		 * level deeper ({@code (counter (+ counter 1))}) and the program's top-level
		 * {@code (defvar counter 0)} are arms, and any other mention of the counter reads
		 * it, which is what keeps them.
		 */
		final Set<String> depths;

		/**
		 * Whether a qualified keyword or symbol literal is a producer too: a
		 * {@code :C%KEYWORD} wrapper over a spelling with a namespace, built or quoted,
		 * or a quoted symbol whose demangled name has one.
		 */
		final boolean qualifiedIdents;

		/**
		 * The specials a load switches: the program's top-level
		 * {@code (defvar special value)}, a statement {@code (setq special value)} and a
		 * {@code let}/{@code let*} pair {@code (special value)} -- each over a value with
		 * no effect, a string or an interned namespace, or the special itself -- are
		 * arms, and any other mention of the special reads it, which is what keeps them.
		 * A {@code let} left without a pair is its body.
		 */
		final Set<String> switches;

		/**
		 * The refusal carriers: a call {@code (carrier message [value])} signals the
		 * message as the class the carrier names (an {@code -of} carrier picks it by the
		 * value the oracle was handed), and folds to the plain {@code error} reporting
		 * the same message ({@code Stripper.refusalAsError}).
		 */
		final Set<String> refusals;

		/**
		 * The condition classes only the family's arms signal: the top-level
		 * {@code define-condition} of one goes with the arms.
		 */
		final Set<String> conditions;

		/**
		 * The kind-aware setters, each to the place it stores into without the kind: a
		 * call {@code (setter args... value)} folds to
		 * {@code (setf (place args...) value)}, the store the verb lowered to before.
		 */
		final Map<String, String> setters;

		/**
		 * The var-root stores, each to the plain head it stands for: a call
		 * {@code (store getter setter init extra...)} over a zero-argument getter closure
		 * reading the value cell and a one-argument setter closure storing it folds to
		 * {@code (head cell init)}, the store the definition lowered to before. The
		 * closures and the extras must be pure (a variable, a constant or a
		 * {@code car}/{@code cdr} read of one); the init is walked as code.
		 */
		final Map<String, String> stores;

		/**
		 * The statements (validate-and-notify, registrations): a top-level,
		 * {@code progn}-member or lambda-body call of one goes with the arms. A statement
		 * anywhere else signals, since leaving it would run the kind's code after all.
		 */
		final Set<String> statements;

		/**
		 * The prefix of the library definitions only the family's arms and producers
		 * reach, or {@code null}: a top-level {@code defun}, {@code defvar} or
		 * {@code defparameter} of a name it starts goes with the arms.
		 */
		final @Nullable String owned;

		/**
		 * The family a value of this one is made only beside, or {@code null}: a program
		 * naming one of this family's producers makes a value of it only when it makes
		 * one of that family too, which comes ahead of it in the enum.
		 */
		final @Nullable Family requires;

		/**
		 * What makes a value of the kind where the host is (the interpreter, the JVM) and
		 * nowhere else: a scan for such a target ({@link #scan(List, Family, boolean)})
		 * counts these producers too.
		 */
		final Set<String> hostProducers;

		Family(String label, Set<String> switches) {
			this(label, Set.of(), Set.of(), Map.of(), Set.of(), Set.of(), false, switches);
		}

		Family(String label, Set<String> tests, Set<String> producers, String owned) {
			this(label, tests, producers, owned, null);
		}

		Family(String label, Set<String> tests, Set<String> producers, @Nullable String owned,
				@Nullable Family requires) {
			this(label, tests, Set.of(), Map.of(), producers, Set.of(), false, Set.of(), Set.of(), Set.of(), Map.of(),
					owned, requires);
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths) {
			this(label, tests, views, aliases, producers, depths, false);
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents) {
			this(label, tests, views, aliases, producers, depths, qualifiedIdents, Set.of());
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents, Set<String> switches) {
			this(label, tests, views, aliases, producers, depths, qualifiedIdents, switches, Set.of(), Set.of());
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents, Set<String> switches, Set<String> refusals,
				Set<String> conditions) {
			this(label, tests, views, aliases, producers, depths, qualifiedIdents, switches, refusals, conditions,
					Map.of());
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents, Set<String> switches, Set<String> refusals,
				Set<String> conditions, Map<String, String> setters) {
			this(label, tests, views, aliases, producers, depths, qualifiedIdents, switches, refusals, conditions,
					setters, null, null);
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents, Set<String> switches, Set<String> refusals,
				Set<String> conditions, Map<String, String> setters, @Nullable String owned,
				@Nullable Family requires) {
			this(label, tests, views, aliases, producers, depths, qualifiedIdents, switches, refusals, conditions,
					setters, owned, requires, Set.of());
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents, Set<String> switches, Set<String> refusals,
				Set<String> conditions, Map<String, String> setters, @Nullable String owned, @Nullable Family requires,
				Set<String> hostProducers) {
			this(label, tests, views, aliases, producers, depths, qualifiedIdents, switches, refusals, conditions,
					setters, Map.of(), Set.of(), owned, requires, hostProducers);
		}

		Family(String label, Set<String> tests, Set<String> views, Map<String, String> aliases, Set<String> producers,
				Set<String> depths, boolean qualifiedIdents, Set<String> switches, Set<String> refusals,
				Set<String> conditions, Map<String, String> setters, Map<String, String> stores, Set<String> statements,
				@Nullable String owned, @Nullable Family requires, Set<String> hostProducers) {
			this.hostProducers = hostProducers;
			this.label = label;
			this.tests = tests;
			this.views = views;
			this.aliases = aliases;
			this.producers = producers;
			this.depths = depths;
			this.qualifiedIdents = qualifiedIdents;
			this.switches = switches;
			this.refusals = refusals;
			this.conditions = conditions;
			this.setters = setters;
			this.stores = stores;
			this.statements = statements;
			this.owned = owned;
			this.requires = requires;
		}

		/** The family's name in the forms that name one ({@link #NOTE_VALUE_CLASSES}). */
		String label() {
			return this.label;
		}

		/**
		 * Whether a name is one of the family's producers.
		 * @param symbolName the symbol name, in its canonical spelling
		 * @return {@code true} when naming it may make a value of the kind
		 */
		public boolean isProducer(String symbolName) {
			return this.producers.contains(symbolName);
		}

	}

	/** A folded test while the walk runs: never a form of its own. */
	private static final LispVal FALSE = new LispSymbol("%ARM-FOLDED%");

	/**
	 * What a program says about one family.
	 *
	 * @param builds whether it names a producer, so a value of the kind may exist
	 * @param arms whether it carries an arm the strip would fold
	 */
	public record Scan(boolean builds, boolean arms) {

		/**
		 * Whether the program's arms go: it carries one and builds no sorted collection.
		 * @return {@code true} when {@link #strip} applies
		 */
		public boolean strips() {
			return this.arms && !this.builds;
		}

	}

	/**
	 * Scans the forms for a producer and for an arm of the family, in one walk.
	 * @param forms the top-level forms
	 * @param family the kind
	 * @return what they say
	 */
	public static Scan scan(List<LispVal> forms, Family family) {
		return scan(forms, family, false);
	}

	/**
	 * {@link #scan(List, Family)} for a target: where the host is, a family's
	 * {@link Family#hostProducers} are producers too.
	 * @param forms the top-level forms
	 * @param family the kind
	 * @param hostTarget whether the target is one where the host is
	 * @return what they say
	 */
	public static Scan scan(List<LispVal> forms, Family family, boolean hostTarget) {
		boolean[] found = new boolean[2];
		Set<String> hostProducers = hostTarget ? family.hostProducers : Set.of();
		for (LispVal form : forms) {
			if (isBoundaryDirective(form)) {
				continue;
			}
			scanInto(form, family, hostProducers, found, false);
			if (found[0] && found[1]) {
				break;
			}
		}
		return new Scan(found[0], found[1]);
	}

	/**
	 * The top-level directives naming a function for a host boundary: their quoted name
	 * ({@code '|c%ns/f|}, a namespaced var's symbol) is a compile-time name, never a
	 * value the program builds, so it makes no qualified symbol a printer could meet.
	 */
	private static final Set<String> BOUNDARY_DIRECTIVES = Set.of("RONTOLISP:WASM-EXPORT", "RONTOLISP:WASM-IMPORT",
			"RONTOLISP:JVM-EXPORT");

	private static boolean isBoundaryDirective(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& BOUNDARY_DIRECTIVES.contains(head.name());
	}

	private static void scanInto(LispVal form, Family family, Set<String> hostProducers, boolean[] found,
			boolean quoted) {
		if (isDepthDefinition(form, family) || isSwitchDefinition(form, family) || isSwitchSetq(form, family)
				|| isConditionDefinition(form, family) || isOwnedDefinition(form, family)) {
			found[1] = true;
			return;
		}
		if (isStatementArm(form, family)) {
			// an arm, whose arguments are still scanned below: a producer they name
			// makes the value after all
			found[1] = true;
		}
		LispVal rest = form;
		if ((!family.depths.isEmpty() || !family.switches.isEmpty()) && isLet(form)
				&& ((LispCons) form).cdr() instanceof LispCons bindings) {
			LispVal pairs = bindings.car();
			while (pairs instanceof LispCons cell) {
				if (isDepthPair(cell.car(), family) || isSwitchPair(cell.car(), family)) {
					found[1] = true;
				}
				else {
					scanInto(cell.car(), family, hostProducers, found, quoted);
				}
				pairs = cell.cdr();
			}
			rest = bindings.cdr();
		}
		boolean quotedArgs = quoted || form instanceof LispCons head && head.car() instanceof LispSymbol quote
				&& LispNames.isQuote(quote.name());
		while (rest instanceof LispCons cons) {
			if (family.qualifiedIdents && isQualifiedKeyword(cons)) {
				found[0] = true;
			}
			scanInto(cons.car(), family, hostProducers, found, quotedArgs);
			rest = cons.cdr();
		}
		if (rest instanceof LispSymbol symbol) {
			String name = symbol.name();
			if (family.producers.contains(name) || hostProducers.contains(name) || family.depths.contains(name)
					|| family.switches.contains(name)) {
				found[0] = true;
			}
			else if (family.tests.contains(name) || family.views.contains(name) || family.aliases.containsKey(name)
					|| family.refusals.contains(name) || family.setters.containsKey(name)
					|| family.stores.containsKey(name) || family.statements.contains(name)) {
				found[1] = true;
			}
			else if (quoted && family.qualifiedIdents && name.startsWith("c%") && hasNamespace(name.substring(2))) {
				found[0] = true;
			}
		}
	}

	/**
	 * Whether the cell starts a keyword wrapper over a spelling with a namespace:
	 * {@code (:C%KEYWORD "ns/name")}, quoted or the tail of its {@code LIST}
	 * construction.
	 */
	private static boolean isQualifiedKeyword(LispCons cell) {
		return cell.car() instanceof LispSymbol tag && tag.name().equals(":C%KEYWORD")
				&& cell.cdr() instanceof LispCons next && next.car() instanceof LispString spelling
				&& hasNamespace(spelling.value());
	}

	/**
	 * Whether a keyword or symbol spelling has a namespace: a slash, except the lone
	 * slash (the symbol {@code /}), split at the first like the oracle.
	 */
	private static boolean hasNamespace(String spelling) {
		return spelling.indexOf('/') >= 0 && !spelling.equals("/");
	}

	/**
	 * The forms with every arm of the family folded away: what they lower to when no
	 * value of the kind can exist. A form with no arm is answered itself (cons identity
	 * kept, the source-position rule); an arm in a shape the fold cannot take signals,
	 * since leaving it would splice the kind's runtime after all.
	 * @param forms the top-level forms
	 * @param family the kind
	 * @return the forms without their arms
	 */
	public static List<LispVal> strip(List<LispVal> forms, Family family) {
		Stripper stripper = new Stripper(family);
		List<LispVal> out = new ArrayList<>(forms.size());
		boolean changed = false;
		for (LispVal form : forms) {
			if (isDepthDefinition(form, family) || isSwitchDefinition(form, family) || isSwitchSetq(form, family)
					|| isConditionDefinition(form, family) || isOwnedDefinition(form, family)
					|| isStatementArm(form, family)) {
				changed = true;
				continue;
			}
			LispVal walked = stripper.walkCode(form);
			changed |= walked != form;
			out.add(walked);
		}
		return changed ? out : forms;
	}

	/** One family's fold over code. */
	private record Stripper(Family family) {

		private LispVal walkCode(LispVal form) {
			LispVal walked = walk(form);
			if (walked == FALSE) {
				throw new IllegalStateException(
						"a " + this.family.label + " test where it cannot fold: " + form.print());
			}
			return walked;
		}

		private LispVal walk(LispVal form) {
			if (!(form instanceof LispCons cons)) {
				return form;
			}
			if (cons.car() instanceof LispSymbol head) {
				String name = head.name();
				if (LispNames.isQuote(name)) {
					return form;
				}
				if (this.family.tests.contains(name)) {
					requirePure(cons.cdr(), form);
					return FALSE;
				}
				if (this.family.views.contains(name)) {
					if (!(cons.cdr() instanceof LispCons args)) {
						throw new IllegalStateException(
								"a " + this.family.label + " view without an argument: " + form.print());
					}
					requirePure(args.cdr(), form);
					return walkCode(args.car());
				}
				if (this.family.refusals.contains(name)) {
					return refusalAsError(cons);
				}
				String alias = this.family.aliases.get(name);
				if (alias != null) {
					return LispCons.rebuilt(cons, new LispSymbol(alias), walkElements(cons.cdr()));
				}
				String place = this.family.setters.get(name);
				if (place != null) {
					return setterAsSetf(cons, place);
				}
				String storeHead = this.family.stores.get(name);
				if (storeHead != null) {
					return storeAsPlain(cons, storeHead);
				}
				if (isStatementArm(cons, this.family)) {
					throw new IllegalStateException(
							"a " + this.family.label + " statement where it cannot go: " + form.print());
				}
				if (name.equals("FUNCTION") && cons.cdr() instanceof LispCons fn
						&& fn.car() instanceof LispSymbol target && this.family.aliases.containsKey(target.name())) {
					return LispCons.rebuilt(cons, head,
							LispCons.rebuilt(fn, new LispSymbol(this.family.aliases.get(target.name())), fn.cdr()));
				}
				if (isSwitchSetq(form, this.family)) {
					throw new IllegalStateException(
							"a " + this.family.label + " switch where it cannot go: " + form.print());
				}
				switch (name) {
					case "LET", "LET*":
						return walkLet(cons);
					case "PROGN":
						return walkProgn(cons);
					case "LAMBDA":
						return walkLambda(cons);
					case "OR":
						return walkOr(cons);
					case "COND":
						return walkCond(cons);
					case "IF":
						return walkIf(cons);
					default:
						break;
				}
			}
			return LispCons.rebuilt(cons, walkCode(cons.car()), walkElements(cons.cdr()));
		}

		/**
		 * The rest of a list, every element walked as code, down the cdr in a loop so a
		 * long list costs no stack; a dotted tail is kept as it is.
		 */
		private LispVal walkElements(LispVal rest) {
			List<LispCons> cells = new ArrayList<>();
			LispVal run = rest;
			while (run instanceof LispCons cell) {
				cells.add(cell);
				run = cell.cdr();
			}
			LispVal tail = run;
			for (int i = cells.size() - 1; i >= 0; i--) {
				LispCons cell = cells.get(i);
				tail = LispCons.rebuilt(cell, walkCode(cell.car()), tail);
			}
			return tail;
		}

		/**
		 * {@code (let (pairs...) body...)}: a pair rebinding one of the family's
		 * binding-depth counters or switching one of its specials goes; the rest is
		 * walked as code. A {@code let} the fold of a switch leaves with no pair and one
		 * body form is that form.
		 */
		private LispVal walkLet(LispCons form) {
			LispCons walked = form;
			if ((!this.family.depths.isEmpty() || !this.family.switches.isEmpty())
					&& form.cdr() instanceof LispCons bindings && bindings.car() instanceof LispCons pairs) {
				List<LispVal> kept = new ArrayList<>();
				LispVal run = pairs;
				while (run instanceof LispCons cell) {
					if (!isDepthPair(cell.car(), this.family) && !isSwitchPair(cell.car(), this.family)) {
						kept.add(cell.car());
					}
					run = cell.cdr();
				}
				// pairs is a non-empty list, so an empty kept means the fold dropped them
				// all; a load's switches leave the body alone (a binding always keeps
				// its own pair beside a counter's)
				if (kept.isEmpty() && !this.family.switches.isEmpty() && bindings.cdr() instanceof LispCons body
						&& body.cdr() instanceof LispNil) {
					return walkCode(body.car());
				}
				walked = LispCons.rebuilt(form, form.car(),
						LispCons.rebuilt(bindings, LispCons.rebuiltList(pairs, kept), bindings.cdr()));
			}
			return LispCons.rebuilt(walked, walkCode(walked.car()), walkElements(walked.cdr()));
		}

		/**
		 * {@code (progn statement...)}: a switch among the statements before the last
		 * goes, as does a statement arm in any position; a {@code progn} left with one
		 * form is that form, one left with none is nil.
		 */
		private LispVal walkProgn(LispCons form) {
			LispVal statements = withoutSwitches(form.cdr(), true);
			statements = withoutStatementArms(statements);
			if (statements == form.cdr()) {
				return LispCons.rebuilt(form, form.car(), walkElements(form.cdr()));
			}
			if (statements instanceof LispNil) {
				return LispNil.INSTANCE;
			}
			if (statements instanceof LispCons only && only.cdr() instanceof LispNil) {
				return walkCode(only.car());
			}
			return LispCons.rebuilt(form, form.car(), walkElements(statements));
		}

		/** The statements without the family's statement arms. */
		private LispVal withoutStatementArms(LispVal statements) {
			if (this.family.statements.isEmpty()) {
				return statements;
			}
			List<LispVal> kept = new ArrayList<>();
			boolean dropped = false;
			LispVal run = statements;
			while (run instanceof LispCons cell) {
				if (isStatementArm(cell.car(), this.family)) {
					dropped = true;
				}
				else {
					kept.add(cell.car());
				}
				run = cell.cdr();
			}
			return dropped ? LispCons.rebuiltList((LispCons) statements, kept) : statements;
		}

		/**
		 * {@code (lambda params statement...)}: a switch or a statement arm among the
		 * body's statements goes, a last one too (only a namespace's init, whose value
		 * nobody reads, ends in one) unless it is the whole body.
		 */
		private LispVal walkLambda(LispCons form) {
			if (!(form.cdr() instanceof LispCons params)) {
				return form;
			}
			LispVal body = withoutSwitches(params.cdr(), false);
			LispVal withoutArms = withoutStatementArms(body);
			if (!(withoutArms instanceof LispNil)) {
				body = withoutArms;
			}
			if (body == params.cdr()) {
				return LispCons.rebuilt(form, form.car(), walkElements(form.cdr()));
			}
			return LispCons.rebuilt(form, form.car(),
					LispCons.rebuilt(params, walkCode(params.car()), walkElements(body)));
		}

		/**
		 * The statements without the family's switches (the last statement kept when
		 * asked, and always when nothing else is left), or the statements themselves when
		 * there is none to drop.
		 */
		private LispVal withoutSwitches(LispVal statements, boolean keepLast) {
			if (this.family.switches.isEmpty()) {
				return statements;
			}
			List<LispVal> kept = new ArrayList<>();
			boolean dropped = false;
			LispVal run = statements;
			while (run instanceof LispCons cell) {
				boolean last = !(cell.cdr() instanceof LispCons);
				if (isSwitchSetq(cell.car(), this.family) && !(last && (keepLast || kept.isEmpty()))) {
					dropped = true;
				}
				else {
					kept.add(cell.car());
				}
				run = cell.cdr();
			}
			return dropped ? LispCons.rebuiltList((LispCons) statements, kept) : statements;
		}

		/**
		 * {@code (or ...)}: a folded disjunct goes; one left stands alone, none is false.
		 */
		private LispVal walkOr(LispCons form) {
			List<LispVal> elements = new ArrayList<>();
			elements.add(form.car());
			boolean folded = false;
			LispVal run = form.cdr();
			while (run instanceof LispCons cell) {
				LispVal walked = walk(cell.car());
				if (walked == FALSE) {
					folded = true;
				}
				else {
					elements.add(walked);
				}
				run = cell.cdr();
			}
			if (folded && elements.size() == 1) {
				return FALSE;
			}
			if (folded && elements.size() == 2) {
				return elements.get(1);
			}
			return LispCons.rebuiltList(form, elements);
		}

		/** {@code (cond ...)}: a clause whose test folds goes. */
		private LispVal walkCond(LispCons form) {
			List<LispVal> clauses = new ArrayList<>();
			clauses.add(form.car());
			LispVal run = form.cdr();
			while (run instanceof LispCons cell) {
				LispVal clause = cell.car();
				if (clause instanceof LispCons parts) {
					LispVal test = walk(parts.car());
					if (test != FALSE) {
						clauses.add(LispCons.rebuilt(parts, test, walkElements(parts.cdr())));
					}
				}
				else {
					clauses.add(clause);
				}
				run = cell.cdr();
			}
			return LispCons.rebuiltList(form, clauses);
		}

		/** {@code (if test then else)}: a folded test leaves the else form, or nil. */
		private LispVal walkIf(LispCons form) {
			if (!(form.cdr() instanceof LispCons testCell)) {
				return form;
			}
			LispVal test = walk(testCell.car());
			if (test != FALSE) {
				return LispCons.rebuilt(form, form.car(),
						LispCons.rebuilt(testCell, test, walkElements(testCell.cdr())));
			}
			if (testCell.cdr() instanceof LispCons thenCell && thenCell.cdr() instanceof LispCons elseCell) {
				return walkCode(elseCell.car());
			}
			return LispNil.INSTANCE;
		}

		/**
		 * {@code (carrier message [value])}: the plain {@code error} reporting the same
		 * message -- a literal as its text control (each {@code ~} doubled, so a message
		 * without one is the literal itself), {@code (format nil control args...)} as
		 * {@code (error control args...)}, anything else through {@code "~A"}. The
		 * message's own forms are kept, so what a refusal computes is unchanged; the
		 * value, which only picks the class, must be a variable or a read of one.
		 */
		private LispVal refusalAsError(LispCons call) {
			if (!(call.cdr() instanceof LispCons arg) || !(arg.cdr() instanceof LispNil
					|| arg.cdr() instanceof LispCons culprit && culprit.cdr() instanceof LispNil)) {
				throw new IllegalStateException("a refusal takes a message and an optional value: " + call.print());
			}
			// the value only picks the class, so it goes like a test's argument
			requirePure(arg.cdr(), call);
			LispSymbol error = new LispSymbol("ERROR");
			LispVal message = walkCode(arg.car());
			if (message instanceof LispString text) {
				String control = text.value().replace("~", "~~");
				LispVal literal = control.equals(text.value()) ? text : LispString.literal(control);
				return LispCons.rebuilt(call, error, LispCons.rebuilt(arg, literal, LispNil.INSTANCE));
			}
			if (message instanceof LispCons format && format.car() instanceof LispSymbol head
					&& head.name().equals("FORMAT") && format.cdr() instanceof LispCons destination
					&& destination.car() instanceof LispNil && destination.cdr() instanceof LispCons control
					&& control.car() instanceof LispString) {
				return LispCons.rebuilt(call, error, control);
			}
			return LispCons.rebuilt(call, error,
					new LispCons(LispString.literal("~A"), LispCons.rebuilt(arg, message, LispNil.INSTANCE)));
		}

		/**
		 * {@code (store getter setter init extra...)}: the plain {@code (head cell init)}
		 * the store stands for -- the {@code setq} (or {@code defparameter}) of the
		 * getter's cell with the init. The getter must be a nullary closure answering the
		 * cell where bound and the unbound root of the store's var otherwise, and the
		 * setter a one-argument closure storing the cell, so the init is written once;
		 * the var name and any further extras, dropped like a test's arguments, must be
		 * pure. The init is walked as code.
		 */
		private LispVal storeAsPlain(LispCons call, String head) {
			List<LispVal> args = new ArrayList<>();
			LispVal tail = call.cdr();
			while (tail instanceof LispCons cell) {
				args.add(cell.car());
				tail = cell.cdr();
			}
			if (!(tail instanceof LispNil) || args.size() < 4 || !(args.get(3) instanceof LispString name)) {
				throw new IllegalStateException("a " + this.family.label
						+ " store takes a getter, a setter, an init and its var: " + call.print());
			}
			LispSymbol cell = storeCell(args.get(0), args.get(1), call, name.value());
			for (LispVal extra : args.subList(3, args.size())) {
				if (!isPure(extra)) {
					throw new IllegalStateException(
							"a " + this.family.label + " store over an argument with an effect: " + call.print());
				}
			}
			return new LispCons(new LispSymbol(head),
					new LispCons(cell, new LispCons(walkCode(args.get(2)), LispNil.INSTANCE)));
		}

		/**
		 * The value cell a store reads and writes: the symbol its getter closure answers
		 * -- bound, else the unbound root of the store's var -- and its setter closure
		 * stores into, or a refusal when either is any other shape.
		 */
		private LispSymbol storeCell(LispVal getter, LispVal setter, LispVal form, String name) {
			LispSymbol cell = null;
			if (getter instanceof LispCons get && get.car() instanceof LispSymbol getHead
					&& getHead.name().equals("LAMBDA") && get.cdr() instanceof LispCons getParams
					&& getParams.car() instanceof LispNil && getParams.cdr() instanceof LispCons getBody
					&& getBody.car() instanceof LispCons guarded && getBody.cdr() instanceof LispNil
					&& guarded.car() instanceof LispSymbol ifHead && ifHead.name().equals("IF")
					&& guarded.cdr() instanceof LispCons testCell && testCell.car() instanceof LispCons boundp
					&& boundp.car() instanceof LispSymbol boundpHead && boundpHead.name().equals("BOUNDP")
					&& boundp.cdr() instanceof LispCons quotedCell && quotedCell.car() instanceof LispCons quoted
					&& quoted.car() instanceof LispSymbol quoteHead && LispNames.isQuote(quoteHead.name())
					&& quoted.cdr() instanceof LispCons quotedName && quotedName.car() instanceof LispSymbol probed
					&& quotedName.cdr() instanceof LispNil && quotedCell.cdr() instanceof LispNil
					&& testCell.cdr() instanceof LispCons thenCell && thenCell.car() instanceof LispSymbol read
					&& read.name().equals(probed.name()) && thenCell.cdr() instanceof LispCons elseCell
					&& elseCell.car() instanceof LispCons unboundForm && elseCell.cdr() instanceof LispNil
					&& unboundForm.car() instanceof LispSymbol unboundHead
					&& unboundHead.name().equals("RONTOLISP::%CLOJURE-UNBOUND")
					&& unboundForm.cdr() instanceof LispCons unboundName
					&& unboundName.car() instanceof LispString named && name.equals(named.value())
					&& unboundName.cdr() instanceof LispNil) {
				cell = probed;
			}
			if (cell == null || !(setter instanceof LispCons set) || !(set.car() instanceof LispSymbol setHead)
					|| !setHead.name().equals("LAMBDA") || !(set.cdr() instanceof LispCons setParams)
					|| !(setParams.car() instanceof LispCons paramCell)
					|| !(paramCell.car() instanceof LispSymbol param) || !(paramCell.cdr() instanceof LispNil)
					|| !(setParams.cdr() instanceof LispCons setBody) || !(setBody.car() instanceof LispCons store)
					|| !(setBody.cdr() instanceof LispNil) || !(store.car() instanceof LispSymbol setq)
					|| !setq.name().equals("SETQ") || !(store.cdr() instanceof LispCons placeCell)
					|| !(placeCell.car() instanceof LispSymbol place) || !place.name().equals(cell.name())
					|| !(placeCell.cdr() instanceof LispCons valueCell)
					|| !(valueCell.car() instanceof LispSymbol value) || !value.name().equals(param.name())
					|| !(valueCell.cdr() instanceof LispNil)) {
				throw new IllegalStateException(
						"a " + this.family.label + " store takes closures over one value cell: " + form.print());
			}
			return cell;
		}

		/**
		 * {@code (setter args... value)}: the store into {@code (place args...)} the
		 * setter stands for, {@code (setf (place args...) value)}, every argument walked
		 * as code and kept in its order.
		 */
		private LispVal setterAsSetf(LispCons call, String place) {
			List<LispVal> args = new ArrayList<>();
			for (LispVal run = call.cdr(); run instanceof LispCons cell; run = cell.cdr()) {
				args.add(walkCode(cell.car()));
			}
			if (args.size() < 2) {
				throw new IllegalStateException("a setter takes a place's arguments and a value: " + call.print());
			}
			LispVal placeForm = LispNil.INSTANCE;
			for (int i = args.size() - 2; i >= 0; i--) {
				placeForm = new LispCons(args.get(i), placeForm);
			}
			placeForm = new LispCons(new LispSymbol(place), placeForm);
			return LispCons.rebuilt(call, new LispSymbol("SETF"),
					new LispCons(placeForm, new LispCons(args.get(args.size() - 1), LispNil.INSTANCE)));
		}

		/**
		 * Refuses an argument a fold would drop with an effect: anything but a variable,
		 * a constant or a {@code car}/{@code cdr} read of one.
		 */
		private void requirePure(LispVal args, LispVal form) {
			LispVal run = args;
			while (run instanceof LispCons cell) {
				if (!isPure(cell.car())) {
					throw new IllegalStateException(
							"a " + this.family.label + " arm over an argument with an effect: " + form.print());
				}
				run = cell.cdr();
			}
		}

	}

	/**
	 * Whether the statement switches a special some family switches
	 * ({@link Family#switches}): what a program reading none of them sheds.
	 * @param statement a lowered statement
	 * @return {@code true} for a switch
	 */
	static boolean isSwitch(LispVal statement) {
		for (Family family : Family.values()) {
			if (isSwitchSetq(statement, family)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the statement weighs nothing in a namespace's init: a switch
	 * ({@link #isSwitch}), a fn-class registration ({@link Family#FN_CLASS}) or a type's
	 * bases ({@link Family#TYPE_BASES}), each of which a program may shed.
	 * @param statement a lowered statement
	 * @return {@code true} for a statement that joins the chunk at hand
	 */
	static boolean weighsNothing(LispVal statement) {
		return isSwitch(statement) || isStatementArm(statement, Family.FN_CLASS)
				|| isStatementArm(statement, Family.TYPE_BASES);
	}

	/**
	 * A statement as a program reading none of the switched specials, no fn's class and
	 * no type's bases compiles it: every switch ({@link Family#switches}), fn-class
	 * registration ({@link Family#FN_CLASS}) and type's bases ({@link Family#TYPE_BASES})
	 * in it folded away, what it weighs in a namespace's init.
	 * @param statement a lowered statement, itself no switch
	 * @return the statement without its switches and registrations
	 */
	static LispVal withoutSwitches(LispVal statement) {
		LispVal out = statement;
		for (Family family : Family.values()) {
			if (!family.switches.isEmpty() || family == Family.FN_CLASS || family == Family.TYPE_BASES) {
				out = new Stripper(family).walkCode(out);
			}
		}
		return out;
	}

	/**
	 * Whether the form is a call of one of the family's statements: what a program
	 * reading none of the kind sheds where statements sit.
	 * @param form a lowered form
	 * @param family the kind
	 * @return {@code true} for a statement arm
	 */
	private static boolean isStatementArm(LispVal form, Family family) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		return !family.statements.isEmpty() && family.statements.contains(head.name())
				|| head.name().equals(NOTE_VALUE_CLASSES) && cons.cdr() instanceof LispCons args
						&& args.car() instanceof LispString label && label.value().equals(family.label);
	}

	/**
	 * Whether a name is one the arms of some family spell (a test, a view, an alias, a
	 * producer, a store, a statement or a binding-depth counter): a program naming one
	 * goes through the strip.
	 * @param symbolName the symbol name, in its canonical spelling
	 * @return {@code true} for a family's name
	 */
	public static boolean isFamilyName(String symbolName) {
		return FamilyNames.ALL.contains(symbolName);
	}

	/**
	 * Every family's names in one set: the compile path asks of every symbol of a program
	 * whether it is one, which ten sets a family asked one by one made 0.8 % of
	 * {@code examples/java/spring-di}'s compile.
	 */
	private static final class FamilyNames {

		static final Set<String> ALL = all();

		private static Set<String> all() {
			Set<String> names = new HashSet<>(Set.of(NOTE_VALUE_CLASSES));
			for (Family family : Family.values()) {
				names.addAll(family.tests);
				names.addAll(family.views);
				names.addAll(family.aliases.keySet());
				names.addAll(family.producers);
				names.addAll(family.depths);
				names.addAll(family.switches);
				names.addAll(family.refusals);
				names.addAll(family.setters.keySet());
				names.addAll(family.stores.keySet());
				names.addAll(family.statements);
			}
			return Set.copyOf(names);
		}

	}

	/**
	 * Whether the top-level form defines one of the condition classes only the family's
	 * arms signal, {@code (define-condition name ...)}: it goes with them.
	 */
	private static boolean isConditionDefinition(LispVal form, Family family) {
		return !family.conditions.isEmpty() && form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& head.name().equals("DEFINE-CONDITION") && cons.cdr() instanceof LispCons name
				&& name.car() instanceof LispSymbol condition && family.conditions.contains(condition.name());
	}

	/**
	 * Whether the top-level form defines a function or a variable of the family's own
	 * ({@link Family#owned}): {@code (defun name ...)}, {@code (defvar name ...)} or
	 * {@code (defparameter name ...)} of a name its prefix starts. It goes with the arms.
	 */
	private static boolean isOwnedDefinition(LispVal form, Family family) {
		String owned = family.owned;
		return owned != null && form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& OWNED_DEFINERS.contains(head.name()) && cons.cdr() instanceof LispCons name
				&& name.car() instanceof LispSymbol defined && defined.name().startsWith(owned);
	}

	/** The definitions a family may own. */
	private static final Set<String> OWNED_DEFINERS = Set.of("DEFUN", "DEFVAR", "DEFPARAMETER");

	/**
	 * Whether the top-level form is the program's definition of one of the family's
	 * counters, {@code (defvar counter 0)}: it goes with the pairs.
	 */
	private static boolean isDepthDefinition(LispVal form, Family family) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && head.name().equals("DEFVAR")
				&& cons.cdr() instanceof LispCons name && name.car() instanceof LispSymbol counter
				&& family.depths.contains(counter.name()) && name.cdr() instanceof LispCons init
				&& init.car() instanceof LispInteger zero && zero.value() == 0 && init.cdr() instanceof LispNil;
	}

	/**
	 * Whether the top-level form is the program's definition of one of the family's
	 * switched specials, {@code (defvar special value)} over a switch value: it goes with
	 * the switches.
	 */
	private static boolean isSwitchDefinition(LispVal form, Family family) {
		LispVal value = switchedValue(form, "DEFVAR", family);
		return value instanceof LispString || isInternedNamespace(value);
	}

	/**
	 * Whether the form is a statement switching one of the family's specials to an
	 * interned namespace, {@code (setq special (%clojure-ns-object "name"))}: the shape
	 * only {@code ns} and {@code in-ns} write, never a {@code set!}.
	 */
	private static boolean isSwitchSetq(LispVal form, Family family) {
		return isInternedNamespace(switchedValue(form, "SETQ", family));
	}

	/**
	 * The value a {@code (head special value)} form of one of the family's specials
	 * assigns, or null for any other form.
	 */
	private static @Nullable LispVal switchedValue(LispVal form, String head, Family family) {
		if (family.switches.isEmpty() || !(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
				|| !op.name().equals(head) || !(cons.cdr() instanceof LispCons pair)
				|| !(pair.car() instanceof LispSymbol special) || !family.switches.contains(special.name())
				|| !(pair.cdr() instanceof LispCons valueCell) || !(valueCell.cdr() instanceof LispNil)) {
			return null;
		}
		return valueCell.car();
	}

	/**
	 * Whether the binding pair rebinds one of the family's specials to a value with no
	 * effect: {@code (special value)} over the special itself, a string or an interned
	 * namespace. Nothing reads the special where the strip applies, so even a
	 * {@code binding} of the program's own of that shape goes unobserved.
	 */
	private static boolean isSwitchPair(LispVal pair, Family family) {
		if (family.switches.isEmpty() || !(pair instanceof LispCons cell) || !(cell.car() instanceof LispSymbol special)
				|| !family.switches.contains(special.name()) || !(cell.cdr() instanceof LispCons valueCell)
				|| !(valueCell.cdr() instanceof LispNil)) {
			return false;
		}
		LispVal value = valueCell.car();
		return value instanceof LispString || value instanceof LispSymbol self && self.name().equals(special.name())
				|| isInternedNamespace(value);
	}

	/**
	 * Whether the form interns a namespace by a literal name:
	 * {@code (%clojure-ns-object "name")}.
	 */
	private static boolean isInternedNamespace(@Nullable LispVal value) {
		return value instanceof LispCons call && call.car() instanceof LispSymbol fn
				&& fn.name().equals(ClojureCoreSpecials.NS_OBJECT) && call.cdr() instanceof LispCons arg
				&& arg.car() instanceof LispString && arg.cdr() instanceof LispNil;
	}

	private static boolean isLet(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& (head.name().equals("LET") || head.name().equals("LET*"));
	}

	/**
	 * Whether the binding pair rebinds one of the family's counters a level deeper:
	 * {@code (counter (+ counter 1))}, the one shape a binding site writes.
	 */
	private static boolean isDepthPair(LispVal pair, Family family) {
		if (!(pair instanceof LispCons cell) || !(cell.car() instanceof LispSymbol counter)
				|| !family.depths.contains(counter.name()) || !(cell.cdr() instanceof LispCons initCell)
				|| !(initCell.cdr() instanceof LispNil) || !(initCell.car() instanceof LispCons init)) {
			return false;
		}
		return init.car() instanceof LispSymbol plus && plus.name().equals("+") && init.cdr() instanceof LispCons a
				&& a.car() instanceof LispSymbol read && read.name().equals(counter.name())
				&& a.cdr() instanceof LispCons b && b.car() instanceof LispInteger one && one.value() == 1
				&& b.cdr() instanceof LispNil;
	}

	private static boolean isPure(LispVal arg) {
		if (arg instanceof LispSymbol || arg instanceof LispString || arg instanceof LispInteger
				|| arg instanceof LispChar || arg instanceof LispNil || arg instanceof LispTrue) {
			return true;
		}
		if (arg instanceof LispCons cons && cons.car() instanceof LispSymbol head && cons.cdr() instanceof LispCons only
				&& only.cdr() instanceof LispNil) {
			String name = head.name();
			boolean read = name.equals("CAR") || name.equals("CDR") || name.equals("CADR") || name.equals("CDDR")
					|| name.equals("CADDR") || name.equals("CADDDR");
			return read && isPure(only.car());
		}
		return false;
	}

}
