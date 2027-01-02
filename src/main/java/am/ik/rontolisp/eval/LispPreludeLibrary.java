package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispPackageException;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.Version;
import am.ik.rontolisp.compiler.PathnameDefaults;
import am.ik.rontolisp.compiler.StreamOperandChecks;
import am.ik.rontolisp.compiler.TerminalDesignators;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * A small prelude of standard functions implemented once in rontolisp source, so a single
 * recursive definition runs on every backend instead of a hand-assembled runtime helper
 * per backend. Each entry is a self-contained {@code defun} using only primitives every
 * backend compiles; it is materialised only when the program actually references the
 * function (the interpreter lazy-loads it on first resolution; the compile path prepends
 * it).
 *
 * <p>
 * Current members:
 * <ul>
 * <li>{@code ldiff} / {@code sublis} / {@code gentemp} -- the three list-and-symbol
 * functions iterate's own source needs at load time: the elements preceding a given tail
 * (the whole list, dotted tail included, when it is not a tail), a fresh tree with every
 * alist-key subtree replaced ({@code :key}/{@code :test}/{@code :test-not}; the
 * destructive {@code nsublis} is absent), and a fresh INTERNED symbol named prefix plus a
 * counter.</li>
 * <li>{@code equalp} -- like {@code equal} but strings/characters compare case
 * insensitively, numbers by value, and arrays element-wise (same dimensions, elements
 * compared with {@code equalp}); lite (hash-tables/structures fall back to {@code eql}).
 * The array walk and the cons-chain walk are ITERATIVE: the recursion they replaced cost
 * one interpreter frame per element, so comparing two 720-element rank-5 arrays
 * (array-operations' own permute test) overflowed the stack. Only the depth of a NESTED
 * structure recurses now, which is what the shape actually calls for.</li>
 * <li>{@code string<} / {@code string>} / {@code string<=} / {@code string>=} /
 * {@code string/=} and their case-insensitive counterparts {@code string-lessp} /
 * {@code string-greaterp} / {@code string-not-greaterp} / {@code string-not-lessp} /
 * {@code string-not-equal} -- lexicographic comparison returning the mismatch index or
 * nil, with {@code :start1}/{@code :end1}/{@code :start2}/{@code :end2}; all ten share
 * the {@code %string-compare} walk.</li>
 * <li>{@code char-lessp} / {@code char-greaterp} / {@code char-not-lessp} /
 * {@code char-not-greaterp} -- the case-insensitive character ordering chain, all four
 * over the shared {@code %char-fold-chain} walk; {@code char-not-equal} (pairwise
 * distinct, like {@code char/=}); and {@code graphic-char-p} / {@code standard-char-p} by
 * code point.</li>
 * <li>{@code get-setf-expansion} -- the five setf-expansion values (lite: variable and
 * accessor-cons places, environment ignored), consumed through the ordinary
 * {@code %mv-spill} channel by a {@code multiple-value-bind} caller.</li>
 * <li>{@code encode-universal-time} / {@code decode-universal-time} /
 * {@code get-decoded-time} -- the CL universal time codec (seconds since 1900-01-01
 * 00:00:00 GMT) as pure era-based Gregorian arithmetic; a nil time-zone is the local
 * zone, daylight saving time included, through the per-backend {@code %local-time-offset}
 * primitive.</li>
 * <li>The pathname family -- {@code pathname} / {@code parse-namestring} /
 * {@code namestring} / {@code merge-pathnames} / {@code make-pathname} /
 * {@code probe-file} / {@code truename}: a pathname VALUE is an instance carrying its
 * namestring ({@code LispLayout.PATHNAME}), so every public entry coerces its argument
 * with {@code namestring}, computes on strings, and wraps the answer back into a
 * pathname; {@code truename} is {@code probe-file} plus a signal on a missing file, which
 * is what makes the {@code (ignore-errors (truename x))} existence-probe idiom work.</li>
 * <li>{@code file-namestring} / {@code directory-namestring} / {@code host-namestring} --
 * the string-valued halves of a namestring, split where {@code %pathname-split} splits it
 * (so the first two concatenate back to the whole namestring) and {@code ""} for the host
 * a rontolisp namestring does not carry.</li>
 * <li>{@code nstring-upcase} / {@code nstring-downcase} / {@code nstring-capitalize} --
 * the DESTRUCTIVE case family: the fold comes from the non-destructive sibling and
 * {@code %nstring-replace} writes it back into the argument.</li>
 * <li>The environment-enquiry family ({@code lisp-implementation-type} /
 * {@code -version}, {@code software-type} / {@code -version}, {@code machine-type} /
 * {@code -version} / {@code machine-instance}, {@code short-site-name} /
 * {@code long-site-name}) -- a per-backend constant each; only {@code machine-type}
 * differs between backends, through the {@code %target-machine-type} primitive. See
 * {@code .kb/time-environment-builtins.md} for what each one answers and why.</li>
 * <li>{@code directory} -- the directory-LISTING primitive, one rendering of the pattern
 * / prefix / kind / ordering rules over the single {@code %list-directory} primitive each
 * backend implements. uiop's listing family sits on top of it in
 * {@code uiop-filesystem.lisp}.</li>
 * <li>{@code %temp-file-name} -- the uniqueness rule {@code uiop:with-temporary-file}'s
 * expansion calls (smart-buffer's disk-spill path). The uiop half of that trio is
 * {@code UiopLibrary}'s.</li>
 * <li>{@code char-name} -- the standard character names ({@code Space}, {@code Newline},
 * ...), a {@code U+XXXX} label for other non-printing code points, nil for graphic
 * characters; mirrors the interpreter's Java primitive.</li>
 * <li>{@code rontolisp:read-all} -- an {@code rontolisp:async-defun} draining an
 * asynchronous stream into one string: string chunks concatenated, octet chunks (every
 * HTTP body stream's) joined by {@code %octets-join} and UTF-8 decoded by
 * {@code %octets-to-string} -- the lenient decoder the interpreter mirrors natively.</li>
 * <li>{@code rontolisp:then} / {@code then*} / {@code catch} / {@code finally} -- the
 * future-as-value combinator quartet ({@code (rl:then future fn)} attaches a transform,
 * {@code (rl:catch future handler)} an error fallback, {@code (rl:finally future thunk)}
 * a cleanup; {@code (rl:then* future fn1 fn2 ...)} is the variadic chain sugar). Each
 * returns a fresh future composing the input's settlement; a non-future first argument
 * signals a {@code type-error}. Expands to {@code async-lambda} + {@code await} +
 * {@code handler-case}/{@code unwind-protect}, so every backend supports them
 * identically.</li>
 * <li>{@code rontolisp:plist-hash-table} / {@code rontolisp:hash-table-plist} and
 * {@code rontolisp:alist-hash-table} / {@code rontolisp:hash-table-alist} -- lightweight
 * subsets of the same-named {@code alexandria} utilities, converting a property list or
 * association list to a hash table (and back); the {@code *-hash-table} ones pair with
 * {@code rontolisp:json-stringify} for building JSON objects.</li>
 * <li>{@code rontolisp:alist-plist} / {@code rontolisp:plist-alist} -- the same pair of
 * lightweight {@code alexandria} subsets without the hash table in between, so both
 * directions preserve the input order.</li>
 * <li>{@code write} / {@code pprint} plus the pretty-printer subset
 * ({@code pprint-newline}, {@code pprint-indent}, {@code pprint-tab},
 * {@code copy-pprint-dispatch} / {@code set-pprint-dispatch} / {@code pprint-dispatch})
 * -- see {@code .kb/pretty-printer.md} for what is real (the keyword bindings, the
 * dispatch tables) and what a stream with no column cannot do.</li>
 * <li>{@code read} plus the {@code %rd-*} scanner family -- CL's {@code read}, which
 * consumes exactly the characters of ONE datum and leaves the stream positioned after
 * them. The scanner only DELIMITS the datum (over {@code read-char} /
 * {@code unread-char}, riding the same one-character pushback cell {@code unread-char}
 * uses); {@code read-from-string} parses the text it collected, so the datum syntax keeps
 * exactly one definition per backend. There is no {@code read} built-in on any backend --
 * {@code .kb/read-load-streams.md}. {@code %read-from-string-full} is
 * {@code read-from-string}'s whole lambda list over the same scanner.</li>
 * </ul>
 */
public final class LispPreludeLibrary {

	// name -> canonical-shape source (bare cl names, like json.lisp: needs no package
	// resolution). Order is preserved so prepended definitions keep a stable order.
	private static final Map<String, String> SOURCES = new LinkedHashMap<>();

	// The %pc-instance of a program whose layouts have a slot name that needs |...| bars,
	// by how their keys print: %obj-print-frame answers symbols there. Every other
	// program keeps SOURCES byte for byte.
	private static final Map<LispLayout.Keys, String> BARRED_SLOT_INSTANCE_SOURCES = new java.util.EnumMap<>(
			LispLayout.Keys.class);

	// A method a section, in the order the definitions are spliced in: the initializer of
	// a class is as little compiled as any other method past HotSpot's size limit.
	static {
		languageSources();
		pathnameSources();
		introspectionSources();
		streamSources();
		packageSources();
		fileAndHostSources();
		dataSources();
		printerSources();
		readerSources();
		setfFunctionSources();
	}

	/** Equality, bits, operators and macros as values, conditions, symbols. */
	private static void languageSources() {
		// Two eql instances are equalp before any slot is walked: on wasm-GC a --native
		// program's Objective-C wrapper is eql by address while its handle slots differ
		// (.kb/objc.md, "--native"). Any other pair ends in equal, which is eql for every
		// Lisp value reaching it but asks a host object's equals -- so two equal objects
		// stay equalp, as an equalp table (whose fold leaves a host object as it is)
		// already answers (.kb/eq-numbers.md, "Host objects"). Two hash tables answer
		// %equalp-hash-tables, the LAST entry below.
		SOURCES.put(LispNames.EQUALP, """
				(defun equalp (a b)
				  (cond ((and (numberp a) (numberp b)) (= a b))
				        ((and (stringp a) (stringp b)) (string-equal a b))
				        ((and (characterp a) (characterp b))
				         (char= (char-downcase a) (char-downcase b)))
				        ((and (consp a) (consp b))
				         (do ((%eqp-a a (cdr %eqp-a))
				              (%eqp-b b (cdr %eqp-b)))
				             ((not (and (consp %eqp-a) (consp %eqp-b)))
				              (equalp %eqp-a %eqp-b))
				           (unless (equalp (car %eqp-a) (car %eqp-b)) (return nil))))
				        ((and (%obj-p a) (%obj-p b))
				         (or (eql a b)
				             (and (equal (%obj-tag a) (%obj-tag b))
				                  (equalp (%obj-slots a) (%obj-slots b)))))
				        ((and (arrayp a) (arrayp b))
				         (and (if (and (vectorp a) (vectorp b))
				                  (= (length a) (length b))
				                  (equal (array-dimensions a) (array-dimensions b)))
				              (do ((%eqp-i 0 (+ %eqp-i 1))
				                   (%eqp-n (if (vectorp a) (length a) (array-total-size a))))
				                  ((>= %eqp-i %eqp-n) t)
				                (declare (type (signed-byte 31) %eqp-i %eqp-n))
				                (unless (equalp (row-major-aref a %eqp-i) (row-major-aref b %eqp-i))
				                  (return nil)))))
				        ((and (hash-table-p a) (hash-table-p b)) (%equalp-hash-tables a b))
				        (t (equal a b))))
				""");
		// A float's spelling is the interpreter's (LispDouble#doubleSpelled): where a
		// compile path carries coalton's reader and typechecker it answers no literal.
		SOURCES.put(LispNames.DOUBLE_SPELLED_INTERNAL, """
				(defun rontolisp::%double-spelled (float) float)
				""");
		SOURCES.put(LispNames.DOUBLE_SPELLED_P_INTERNAL, """
				(defun rontolisp::%double-spelled-p (value) (declare (ignore value)) nil)
				""");
		// A lambda list is the interpreter's (LispEvaluator.definition): a compiled
		// function keeps none, so a compile path answers trivial-arguments' :unknown.
		SOURCES.put(LispNames.FUNCTION_LAMBDA_LIST_INTERNAL, """
				(defun rontolisp::%function-lambda-list (function) (declare (ignore function)) :unknown)
				""");
		// The macro table is the interpreter's (MacroexpandAll): a compiled program keeps
		// none at run time, so it answers trivial-macroexpand-all's "not expanded" -- a
		// macro calling it as the compile runs is answered by the compile-time evaluator.
		SOURCES.put(LispNames.MACROEXPAND_ALL_INTERNAL, """
				(defun rontolisp::%macroexpand-all (form &optional env) (declare (ignore env)) (values form nil nil))
				""");
		SOURCES.put(LispNames.PRIN1_KEEPING_FLOAT_SPELLING_INTERNAL, """
				(defun rontolisp::%prin1-keeping-float-spelling (object) (prin1-to-string object))
				""");
		// ldiff / sublis / gentemp -- the three list-and-symbol functions iterate's own
		// source needs at LOAD time (expand-iterate splits a body's declarations with
		// ldiff, defmacro-clause substitutes its template parameters with sublis, and a
		// clause's dispatch function is named by gentemp). Pure walks over primitives
		// every backend has, so one definition serves all four.
		SOURCES.put(LispNames.LDIFF, """
				(defun ldiff (%ld-list %ld-object)
				  (do ((%ld-tail (%check-list %ld-list 'ldiff) (cdr %ld-tail))
				       (%ld-acc nil))
				      ((atom %ld-tail)
				       (if (eql %ld-tail %ld-object)
				           (nreverse %ld-acc)
				           (append (nreverse %ld-acc) %ld-tail)))
				    (if (eql %ld-tail %ld-object)
				        (return (nreverse %ld-acc))
				        (setq %ld-acc (cons (car %ld-tail) %ld-acc)))))
				""");
		// sublis walks the CDR direction with a loop like tree-equal below; the entry
		// test is still applied to every spine node (the recursive shape called the walk
		// on the cdr, which checked the next node there), and -- as before -- every cons
		// is copied.
		SOURCES.put(LispNames.SUBLIS, """
				(defun sublis (%sb-alist %sb-tree &key key test test-not)
				  (labels ((%sb-entry (%sb-x)
				             (let ((%sb-probe (if key (funcall key %sb-x) %sb-x)))
				               (cond (test-not
				                       (assoc %sb-probe %sb-alist :test-not test-not))
				                     (test
				                       (assoc %sb-probe %sb-alist :test test))
				                     (t (assoc %sb-probe %sb-alist)))))
				           (%sb-walk (%sb-x)
				             (if (consp %sb-x)
				                 (let* ((%sb-head (cons nil nil)) (%sb-tail %sb-head) (%sb-p %sb-x))
				                   (while (and (consp %sb-p) (not (%sb-entry %sb-p)))
				                     (let ((%sb-cell (cons (%sb-walk (car %sb-p)) nil)))
				                       (setf (cdr %sb-tail) %sb-cell)
				                       (setq %sb-tail %sb-cell))
				                     (setq %sb-p (cdr %sb-p)))
				                   (setf (cdr %sb-tail)
				                         (if (consp %sb-p)
				                             (cdr (%sb-entry %sb-p))
				                             (%sb-walk %sb-p)))
				                   (cdr %sb-head))
				                 (let ((%sb-e (%sb-entry %sb-x)))
				                   (if %sb-e (cdr %sb-e) %sb-x)))))
				    (%sb-walk %sb-tree)))
				""");
		SOURCES.put(LispNames.NSUBLIS, """
				(defun nsublis (alist tree &key key test test-not)
				  (sublis alist tree :key key :test test :test-not test-not))
				""");
		// The counter is a defvar for the same reason the %symbol-plists store is one:
		// defvar assigns only when unbound, so the spliced copy never resets a count.
		// find-symbol answers every name in the keyword package, which keeps no table
		// (.kb/symbol-runtime-api.md), so a keyword gentemp asks it nothing.
		SOURCES.put(LispNames.GENTEMP, """
				(defvar %gentemp-counter 0)
				(defun %gt-taken-p (%gt-name %gt-package)
				  (flet ((%gt-find (n)
				           (if %gt-package (find-symbol n %gt-package) (find-symbol n))))
				    ;; The compiled backends answer a built symbol for a computed name nothing
				    ;; interned, so a name is taken only when a name nothing interned is not.
				    (and (%gt-find %gt-name)
				         (not (%gt-find (concatenate 'string "%GENTEMP-" "ABSENT%"))))))
				(defun gentemp (&optional %gt-prefix %gt-package)
				  (let ((%gt-stem (if %gt-prefix (%string %gt-prefix) "T")))
				    (do ((%gt-name nil))
				        (nil)
				      (setq %gentemp-counter (+ %gentemp-counter 1))
				      (setq %gt-name
				            (concatenate 'string %gt-stem (write-to-string %gentemp-counter)))
				      (unless (and (not (and %gt-package
				                             (string= (%string %gt-package) "KEYWORD")))
				                   (%gt-taken-p %gt-name %gt-package))
				        (return (if %gt-package
				                    (intern %gt-name %gt-package)
				                    (intern %gt-name)))))))
				""");
		// alphanumericp, both-case-p, char-name and the graphic / standard predicates
		// check their argument under their own name first, so a non-character is their
		// CHARACTER type-error rather than that of the built-in they call.
		SOURCES.put(LispNames.ALPHANUMERICP, """
				(defun alphanumericp (c)
				  (or (alpha-char-p (%check-character c 'alphanumericp)) (digit-char-p c)))
				""");
		SOURCES.put(LispNames.CHARACTER, """
				(defun character (designator)
				  (let ((name (cond ((stringp designator) designator)
				                    ((symbolp designator) (%symbol-name designator))
				                    (t nil))))
				    (if (and name (= (length name) 1))
				        (char name 0)
				        (%check-character designator 'character))))
				""");
		SOURCES.put(LispNames.MAKE_LOAD_FORM_SAVING_SLOTS, """
				(defun make-load-form-saving-slots (object &key slot-names environment)
				  (declare (ignore slot-names environment))
				  (list* '%obj-new
				         (list 'quote (%obj-tag object))
				         (mapcar (lambda (%mlfss-v) (list 'quote %mlfss-v))
				                 (%obj-slots object))))
				""");
		SOURCES.put(LispNames.SXHASH, """
				(defun sxhash (obj)
				  (cond ((integerp obj) (logand obj most-positive-fixnum))
				        ((characterp obj) (char-code obj))
				        ((stringp obj)
				         (let ((h 0))
				           (dotimes (i (length obj))
				             (setq h (logand (+ (* h 31) (char-code (char obj i))) most-positive-fixnum)))
				           h))
				        ((symbolp obj) (sxhash (%symbol-name obj)))
				        ((consp obj)
				         ;; A walk of the conses in order that gives up at the hundredth: it ends over
				         ;; circular structure too (CLHS), and equal objects are walked alike.
				         (let ((h 0) (todo (list obj)))
				           (dotimes (i 200 h)
				             (if (null todo) (return h))
				             (let ((x (car todo)))
				               (setq todo (cdr todo))
				               (if (consp x)
				                   (setq todo (cons (car x) (cons (cdr x) todo)))
				                   (setq h (logand (+ (* h 31) (sxhash x)) most-positive-fixnum)))))))
				        (t 0)))
				""");
		SOURCES.put(LispNames.SBIT, """
				(defun sbit (bit-array index)
				  (aref bit-array index))
				(defun (setf sbit) (new-value bit-array index)
				  (setf (aref bit-array index) new-value))
				""");
		SOURCES.put(LispNames.BIT, """
				(defun bit (bit-array index)
				  (aref bit-array index))
				(defun (setf bit) (new-value bit-array index)
				  (setf (aref bit-array index) new-value))
				""");
		// The eleven bit-* array-logic operators, over the general boxed bit-vector
		// representation (a #* literal or a (make-array ... :element-type 'bit) of any
		// rank). Three private helpers carry the validation and the result handling so
		// the eleven defuns are one loop each: %bit-array-p recognizes a bit array of
		// any rank (bit-vector-p is rank-1 only, while the operators take any rank),
		// %bit-check-2 answers the shared dimensions or signals, %bit-result-2 answers
		// the array to write into (a fresh bit array for a nil result, the first input
		// destructively for t, or the supplied result array after checking it is a bit
		// array of the same dimensions). The loops walk row-major-aref, which is
		// rank-blind, so a rank-n bit array works the way CL requires.
		SOURCES.put("%BIT-ARRAY-P", """
				(defun %bit-array-p (x)
				  (typep x '(array bit)))
				""");
		SOURCES.put("%BIT-CHECK-2", """
				(defun %bit-check-2 (name a b)
				  (if (not (%bit-array-p a))
				      (error "~a: first argument is not a bit array: ~s" name a)
				      (if (not (%bit-array-p b))
				          (error "~a: second argument is not a bit array: ~s" name b)
				          (let ((da (array-dimensions a))
				                (db (array-dimensions b)))
				            (if (not (equal da db))
				                (error "~a: bit arrays have different dimensions: ~s and ~s" name da db)
				                da)))))
				""");
		SOURCES.put("%BIT-RESULT-2", """
				(defun %bit-result-2 (name first dims result)
				  (cond ((null result) (make-array dims :element-type 'bit))
				        ((eq result t) first)
				        ((not (%bit-array-p result))
				         (error "~a: result is not a bit array: ~s" name result))
				        ((not (equal (array-dimensions result) dims))
				         (error "~a: result has different dimensions: ~s, expected ~s"
				                name (array-dimensions result) dims))
				        (t result)))
				""");
		SOURCES.put(LispNames.BIT_AND, """
				(defun bit-and (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-and a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-and a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logand (row-major-aref a i) (row-major-aref b i))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_IOR, """
				(defun bit-ior (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-ior a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-ior a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logior (row-major-aref a i) (row-major-aref b i))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_XOR, """
				(defun bit-xor (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-xor a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-xor a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logxor (row-major-aref a i) (row-major-aref b i))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_EQV, """
				(defun bit-eqv (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-eqv a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-eqv a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (- 1 (logxor (row-major-aref a i) (row-major-aref b i)))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_NAND, """
				(defun bit-nand (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-nand a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-nand a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (- 1 (logand (row-major-aref a i) (row-major-aref b i)))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_NOR, """
				(defun bit-nor (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-nor a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-nor a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (- 1 (logior (row-major-aref a i) (row-major-aref b i)))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_ANDC1, """
				(defun bit-andc1 (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-andc1 a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-andc1 a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logand (- 1 (row-major-aref a i)) (row-major-aref b i))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_ANDC2, """
				(defun bit-andc2 (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-andc2 a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-andc2 a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logand (row-major-aref a i) (- 1 (row-major-aref b i)))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_ORC1, """
				(defun bit-orc1 (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-orc1 a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-orc1 a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logior (- 1 (row-major-aref a i)) (row-major-aref b i))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_ORC2, """
				(defun bit-orc2 (a b &optional result)
				  (let ((dims (%bit-check-2 'bit-orc2 a b))
				        (n (array-total-size a)))
				    (let ((out (%bit-result-2 'bit-orc2 a dims result)))
				      (dotimes (i n)
				        (setf (row-major-aref out i)
				              (logior (row-major-aref a i) (- 1 (row-major-aref b i)))))
				      out)))
				""");
		SOURCES.put(LispNames.BIT_NOT, """
				(defun bit-not (a &optional result)
				  (if (not (%bit-array-p a))
				      (error "bit-not: argument is not a bit array: ~s" a)
				      (let ((dims (array-dimensions a))
				            (n (array-total-size a)))
				        (let ((out (%bit-result-2 'bit-not a dims result)))
				          (dotimes (i n)
				            (setf (row-major-aref out i) (- 1 (row-major-aref a i))))
				          out))))
				""");
		// simple-vector-p/bit-vector-p/simple-bit-vector-p: exactly what the
		// matching typep answers, so the predicate and the specifier cannot
		// drift apart. A bit vector is the rank-1 general array stamped bit.
		SOURCES.put(LispNames.SIMPLE_VECTOR_P, """
				(defun simple-vector-p (x)
				  (typep x 'simple-vector))
				""");
		SOURCES.put(LispNames.BIT_VECTOR_P, """
				(defun bit-vector-p (x)
				  (typep x 'bit-vector))
				""");
		SOURCES.put(LispNames.SIMPLE_BIT_VECTOR_P, """
				(defun simple-bit-vector-p (x)
				  (typep x 'simple-bit-vector))
				""");
		// array-in-bounds-p: the bounds check without signaling. Nil for a
		// non-array, a rank/subscript-count mismatch or any out-of-range
		// subscript; t only when every subscript is a valid index. Strings
		// count (they are rank-1 character arrays), and the dimension -- not
		// the fill pointer -- is what a subscript is checked against, matching
		// array-dimensions on every backend.
		SOURCES.put(LispNames.ARRAY_IN_BOUNDS_P, """
				(defun array-in-bounds-p (array &rest subscripts)
				  (if (not (arrayp array))
				      nil
				      (let ((dims (array-dimensions array)))
				        (if (not (= (length dims) (length subscripts)))
				            nil
				            (do ((d dims (cdr d))
				                 (s subscripts (cdr s)))
				                ((null d) t)
				              (if (or (not (integerp (car s)))
				                      (< (car s) 0)
				                      (>= (car s) (car d)))
				                  (return nil)))))))
				""");
		SOURCES.put(LispNames.BOTH_CASE_P, """
				(defun both-case-p (c)
				  (or (lower-case-p (%check-character c 'both-case-p)) (upper-case-p c)))
				""");
		// special-operator-p / macro-function partition the operators with no function
		// value between them, from ONE definition each: the 25 ANSI special operators
		// answer t here, everything else rontolisp expands (a cl macro, or a CL macro it
		// implements as a special form of its own) answers a macro function below. Both
		// tables are generated from PackageRegistry so they cannot drift from the
		// expander they describe.
		SOURCES.put(LispNames.SPECIAL_OPERATOR_P, """
				(defun special-operator-p (symbol)
				  (if (symbolp symbol)
				      (%%operator-named-p symbol "%s")
				      (error 'type-error :datum symbol :expected-type 'symbol)))
				""".formatted(nameTable(PackageRegistry.ansiSpecialOperatorNames().stream().sorted().toList())));
		// A symbol is its spelling, and a printed name that holds a space is between
		// bars, so the printed name between two spaces is in a table where the table
		// lists the symbol, and nowhere else (nameTable).
		SOURCES.put(LispNames.OPERATOR_NAMED_P_INTERNAL, """
				(defun %operator-named-p (symbol names)
				  (if (symbolp symbol)
				      (not (eql -1 (%string-search (%string-concat " " (%string-concat (%prin1-to-string symbol) " "))
				                                   names 0 nil 0 nil)))
				      nil))
				""");
		// The compiled backends have no macro table left (every macro is expanded before
		// a backend sees the program), so the answer is a NAME test against the baked
		// table plus the program's own macro names -- UserMacroExpander overrides this
		// defun with one passing them in. The interpreter never reaches it: it defines
		// the real macro-function eagerly, over the expander table it still holds.
		SOURCES.put(LispNames.MACRO_FUNCTION, """
				(defun macro-function (symbol &optional environment)
				  (%macro-fn symbol nil))
				""");
		// The write of a macro function the program runs -- a (setf macro-function), a
		// defmacro below the top level or an eval'd one: an alist macro-function reads
		// first (MACRO_WRITES_SOURCES), and the compiled eval ahead of its functions.
		// Same refusals, in the same order and words, as
		// LispEvaluator.writeMacroFunction. %written-macro is the macro function a form's
		// operator names when macroexpand[-1] runs: a macro the eval'd macrolet around
		// the
		// form binds, by the environment _eval hands a macro function (its alist,
		// .kb/eval-runtime.md), else a written one. %unbind-macro is what fmakunbound and
		// (setf symbol-function) do to a name's macro: gone, one the compile consumed
		// included, so its entry stays with no function.
		SOURCES.put(LispNames.SET_MACRO_FUNCTION, """
				(defvar %macro-function-writes% nil)
				(defun %set-macro-function (symbol function)
				  (if (symbolp symbol)
				      nil
				      (error 'simple-type-error :datum symbol :expected-type 'symbol
				             :format-control "setf MACRO-FUNCTION expects a symbol, got ~S"
				             :format-arguments (list symbol)))
				  (if (functionp function)
				      nil
				      (error 'simple-type-error :datum function :expected-type 'function
				             :format-control "setf MACRO-FUNCTION expects a function, got ~S"
				             :format-arguments (list function)))
				  (if (eq (symbol-package symbol) (find-package "COMMON-LISP"))
				      (error "setf MACRO-FUNCTION cannot redefine the standard operator ~A" symbol)
				      nil)
				  (let ((written (assoc symbol %macro-function-writes%)))
				    (if written
				        (rplacd written function)
				        (setq %macro-function-writes%
				              (cons (cons symbol function) %macro-function-writes%))))
				  function)
				(defun %written-macro (name environment)
				  (let ((local (if (consp environment)
				                   (assoc name (cdr (assoc '%eval-macros environment)))
				                   nil)))
				    (if local
				        (let ((expander (cdr local)))
				          (lambda (form environment)
				            (declare (ignore environment))
				            (funcall expander form)))
				        (cdr (assoc name %macro-function-writes%)))))
				(defun %unbind-macro (name)
				  (if (symbolp name)
				      (let ((written (assoc name %macro-function-writes%)))
				        (if written
				            (rplacd written nil)
				            (setq %macro-function-writes%
				                  (cons (cons name nil) %macro-function-writes%))))
				      nil)
				  name)
				""");
		// compiler-macro-function: nil for every name in a program without a compiler
		// macro; UserMacroExpander overrides it with the program's own table, answering
		// the expander stub below. The interpreter defines the real one eagerly.
		SOURCES.put(LispNames.COMPILER_MACRO_FUNCTION, """
				(defun compiler-macro-function (name &optional environment)
				  nil)
				""");
		// What a (setf compiler-macro-function) wrote, an alist. An entry of its own: the
		// program's compiler-macro-function reads it first
		// (UserMacroExpander.emitCompilerMacroFunctionTable), and the code that would
		// have written may be pruned.
		SOURCES.put(LispNames.COMPILER_MACRO_FUNCTION_WRITES, """
				(defvar %compiler-macro-function-writes% nil)
				""");
		// The write of a (setf compiler-macro-function). Same refusals, and the same
		// names left unregistered, as LispEvaluator.writeCompilerMacroFunction.
		SOURCES.put(LispNames.SET_COMPILER_MACRO_FUNCTION, """
				(defun %set-compiler-macro-function (name function)
				  (if (or (symbolp name)
				          (and (consp name) (eq (car name) 'setf) (consp (cdr name))
				               (symbolp (car (cdr name))) (null (cdr (cdr name)))))
				      nil
				      (error 'simple-type-error :datum name :expected-type '(or symbol cons)
				             :format-control "setf COMPILER-MACRO-FUNCTION expects a function name, got ~S"
				             :format-arguments (list name)))
				  (if (or (null function) (functionp function))
				      nil
				      (error 'simple-type-error :datum function :expected-type '(or function null)
				             :format-control "setf COMPILER-MACRO-FUNCTION expects a function or nil, got ~S"
				             :format-arguments (list function)))
				  (if (and (symbolp name) (not (eq (symbol-package name) (find-package "COMMON-LISP"))))
				      (let ((written (assoc name %compiler-macro-function-writes%)))
				        (if written
				            (rplacd written function)
				            (setq %compiler-macro-function-writes%
				                  (cons (cons name function) %compiler-macro-function-writes%))))
				      nil)
				  function)
				""");
		SOURCES.put(LispNames.MACRO_FN_INTERNAL, """
				(defun %%macro-fn (symbol names)
				  (if (or (member symbol names) (%%operator-named-p symbol "%s"))
				      #'%%macro-expander-stub
				      nil))
				""".formatted(nameTable(PackageRegistry.runtimeMacroNames())));
		// What macro-function answers with on the compiled backends: non-nil (which is
		// all a caller deciding "can I apply this" reads) and a signal when CALLED,
		// because the expander it stands for is gone. A macro function takes EXACTLY
		// two arguments (CLHS 3.2.1: the form and the environment), so the lambda list
		// is NOT optional -- calling this with 0, 1 or 4 arguments must reach the
		// ordinary arity check (a program-error on every backend,
		// .kb/symbol-runtime-api.md)
		// before the body's own signal, exactly like SBCL 2.2.9's answer.
		SOURCES.put(LispNames.MACRO_EXPANDER_STUB, """
				(defun %macro-expander-stub (form environment)
				  (error "macro-function: a compiled program cannot expand a macro at run time"))
				""");
		// symbol-function / fdefinition of a special operator or a macro: one function
		// per name (a caller may key a table by it) that signals when called, as SBCL's
		// (:special if) / (:macro or) do; nil for any other name. The compile paths ask
		// it on a registry miss (compiler.OperatorFunctions), so a computed fboundp
		// answers t for the same names. The two predicates decide, so the answers agree.
		SOURCES.put(LispNames.OPERATOR_FUNCTION_INTERNAL, """
				(defvar %operator-functions% nil)
				(defun %operator-function (symbol)
				  (if (and (symbolp symbol) (or (special-operator-p symbol) (macro-function symbol)))
				      (let ((known (assoc symbol %operator-functions%)))
				        (if known
				            (cdr known)
				            (let ((function (lambda (&rest arguments)
				                              (declare (ignore arguments))
				                              (error 'undefined-function :name symbol))))
				              (setq %operator-functions% (cons (cons symbol function) %operator-functions%))
				              function)))
				      nil))
				""");
		// A compiled image has no macro table, so a form built at RUNTIME that is not a
		// macro call is already its own expansion: that identity answer is what lets a
		// portable code walker (ironclad's trivial-macroexpand-all) compile. A literal
		// quoted argument never reaches these -- UserMacroExpander folds it to the real
		// expansion at compile time -- and the interpreter defines the real functions
		// eagerly, so the prelude only ever serves the compiled backends.
		//
		// A form whose operator IS a macro signals instead of answering itself, and that
		// is the same answer macro-function's expander stub gives: the two must agree,
		// or the standard "expand until it stops expanding" loop (rove's form-steps)
		// spins forever here -- macro-function keeps saying "macro" while an identity
		// macroexpand-1 never makes progress. A signal is a wrong answer a caller can
		// see and handle; silence is one it cannot.
		SOURCES.put(LispNames.MACROEXPAND, """
				(defun macroexpand (form &optional environment)
				  (if (and (consp form) (macro-function (car form)))
				      (error "macroexpand: a compiled program cannot expand a macro at run time")
				      (values form nil)))
				""");
		SOURCES.put(LispNames.MACROEXPAND_1, """
				(defun macroexpand-1 (form &optional environment)
				  (if (and (consp form) (macro-function (car form)))
				      (error "macroexpand-1: a compiled program cannot expand a macro at run time")
				      (values form nil)))
				""");
		SOURCES.put(LispNames.COMPILED_FUNCTION_P, """
				(defun compiled-function-p (object) (functionp object))
				""");
		SOURCES.put(LispNames.FUNCTION_LAMBDA_EXPRESSION, """
				(defun function-lambda-expression (function) (values nil t nil))
				""");
		SOURCES.put(LispNames.DESCRIBE, """
				(defun describe (object &optional stream)
				  (describe-object object
				                   (cond ((null stream) *standard-output*)
				                         ((eq stream t) *terminal-io*)
				                         (t stream)))
				  (values))
				""");
		// describe-object's system method: SBCL 2.2.9's first two lines, the object and
		// its type (CLHS leaves the rest to the implementation). Fixnum is SBCL's range
		// on
		// every backend, since a fixnum type test is integerp here.
		SOURCES.put(LispNames.DESCRIBE_OBJECT_DEFAULT_INTERNAL, """
				(defun %describe-object-default (%dod-o %dod-s)
				  (format %dod-s "~&~S~%  [~A]~%" %dod-o
				          (typecase %dod-o
				            (null "null")
				            (symbol "symbol")
				            (cons "list")
				            (integer (if (typep %dod-o '(signed-byte 63)) "fixnum" "bignum"))
				            (ratio "ratio")
				            (float (string-downcase (%symbol-name (type-of %dod-o))))
				            (complex "complex")
				            (character (if (standard-char-p %dod-o) "standard-char" "character"))
				            (string (if (typep %dod-o 'simple-string) "simple-string" "string"))
				            (vector (if (simple-vector-p %dod-o) "simple-vector" "vector"))
				            (array (if (typep %dod-o 'simple-array) "simple array" "array"))
				            (hash-table "hash-table")
				            (function "compiled function")
				            (package "package")
				            (pathname "pathname")
				            (stream "stream")
				            (structure-object "structure-object")
				            (condition "condition")
				            (standard-object "standard-object")
				            (t (string-downcase (prin1-to-string (type-of %dod-o))))))
				  (values))
				""");
		// The standard condition readers over the seeded hierarchy's slots. They are
		// prelude defuns rather than Java built-ins so one definition serves all four
		// backends, exactly like the slot readers a define-condition generates.
		SOURCES.put(LispNames.TYPE_ERROR_DATUM, """
				(defun type-error-datum (condition) (slot-value condition 'datum))
				""");
		SOURCES.put(LispNames.TYPE_ERROR_EXPECTED_TYPE, """
				(defun type-error-expected-type (condition) (slot-value condition 'expected-type))
				""");
		SOURCES.put(LispNames.CELL_ERROR_NAME, """
				(defun cell-error-name (condition) (slot-value condition 'name))
				""");
		SOURCES.put(LispNames.ARITHMETIC_ERROR_OPERATION, """
				(defun arithmetic-error-operation (condition) (slot-value condition 'operation))
				""");
		SOURCES.put(LispNames.ARITHMETIC_ERROR_OPERANDS, """
				(defun arithmetic-error-operands (condition) (slot-value condition 'operands))
				""");
		SOURCES.put(LispNames.UNBOUND_SLOT_INSTANCE, """
				(defun unbound-slot-instance (condition) (slot-value condition 'instance))
				""");
		SOURCES.put(LispNames.PRINT_NOT_READABLE_OBJECT, """
				(defun print-not-readable-object (condition) (slot-value condition 'object))
				""");
		SOURCES.put(LispNames.STREAM_ERROR_STREAM, """
				(defun stream-error-stream (condition) (slot-value condition 'stream))
				""");
		SOURCES.put(LispNames.FILE_ERROR_PATHNAME, """
				(defun file-error-pathname (condition) (slot-value condition 'pathname))
				""");
		// The throwable a java:java-exception carries, read in place: the class is
		// seeded with its slot after the simple-error pair (ClosRegistry), and a
		// slot-value would splice the run-time slot dispatch. A function there builds
		// the throwable (a Clojure exception's), and keeps what it built.
		SOURCES.put(LispNames.JAVA_EXCEPTION_CAUSE, """
				(defun java:java-exception-cause (condition)
				  (if (typep condition 'java:java-exception)
				      (let ((held (%obj-ref condition 2)))
				        (if (functionp held) (funcall held condition) held))
				      (error 'type-error :datum condition :expected-type 'java:java-exception)))
				""");
		// A "package" is the upcased canonical package name as a keyword (there are no
		// package objects), so %symbol-home reads the qualifier off the symbol's stored
		// spelling: prin1-to-string keeps it, unlike symbol-name. A bare symbol is a cl
		// or a cl-user one, and symbol-package tells them apart by the table of the
		// standard names; the package walks, which look the symbol up in that home
		// anyway, take the spelling's answer and carry no table. A text a bar opens is a
		// bare spelling's, |a:b| too: a qualifier prints as it is. The interpreter
		// overrides symbol-package with the registry-backed version.
		SOURCES.put(LispNames.SYMBOL_HOME_INTERNAL, """
				(defun %symbol-home (symbol)
				  (let ((s (%prin1-to-string symbol)))
				    (cond ((char= (char s 0) #\\|) :cl-user)
				          ((char= (char s 0) #\\:) :keyword)
				          ((and (> (length s) 1) (char= (char s 0) #\\#) (char= (char s 1) #\\:)) nil)
				          (t (let ((idx (position #\\: s)))
				               (if idx
				                   (intern (subseq s 0 idx) :keyword)
				                   :cl-user))))))
				""");
		SOURCES.put(LispNames.STANDARD_NAME_P_INTERNAL,
				am.ik.rontolisp.macro.LispMacroExpander.standardNameDefinition());
		// A value that is no symbol is symbol-package's own SYMBOL type-error, here where
		// a call and the function value both arrive (compiler.OperandArgumentChecks).
		SOURCES.put(LispNames.SYMBOL_PACKAGE, """
				(defun symbol-package (symbol)
				  (let ((home (%symbol-home (%check-symbol symbol 'symbol-package))))
				    (if (and (eq home :cl-user) (%standard-name-p (%symbol-name symbol)))
				        :cl
				        home)))
				""");
		// type-of over %class-designator (NOT class-of, which answers a metaobject
		// since the migration): an instance designated by its own TAG (%struct-NAME /
		// %class-NAME) has its layout's type NAME -- so a digest object's type is usable
		// as the digest-name designator it came from. Everything else answers the
		// designator itself (a built-in type name, or T).
		//
		// An ARRAY has no designator of its own (every representation answers T), so
		// its type is BUILT here, as the COMPOUND specifier CL requires -- T carries no
		// information at all, and nothing could tell a vector from a matrix. The shapes
		// are SBCL's: a simple general rank-1 array is (simple-vector N), a
		// fill-pointered or adjustable one (vector ELEMENT-TYPE SIZE), everything else
		// (simple-array ELEMENT-TYPE DIMENSIONS) -- the rank-0 array included, whose
		// dimension list is nil. The element type is array-element-type's UPGRADED
		// answer, so a (make-array n :element-type 'fixnum) reads back as t; the same
		// specifier makeTypeTest builds a test for, which is what keeps
		// (typep a (type-of a)) true. The arm fires only where the designator is the
		// uninformative T, which is also what keeps a CHARACTER array out of it: a
		// rank-1 character array is a string value on the interpreter and a marked
		// general array on the compile paths, and both designate STRING -- so all four
		// backends answer STRING for it rather than (simple-array character (n)).
		//
		// The SIMPLICITY arm comes first: a fill-pointered, adjustable or DISPLACED
		// array is not simple whatever it holds, so (make-array 4 :element-type
		// 'double-float :fill-pointer 0) is (vector double-float 4) and not a
		// simple-array. It asks %simple-array-p, one TOTAL predicate that answers for
		// every representation -- including the displacement, which
		// array-has-fill-pointer-p / adjustable-array-p cannot see at all and which
		// used to make a displaced array read as (SIMPLE-VECTOR 2). A NON-simple array
		// is (vector ELEMENT-TYPE SIZE) at rank 1 and (array ELEMENT-TYPE DIMENSIONS)
		// above it, SBCL 2.2.9's answer for all three shapes -- and that is what keeps
		// (typep a (type-of a)) true now that typep checks simplicity.
		SOURCES.put(LispNames.TYPE_OF, """
				(defun type-of (object)
				  (let ((c (%class-designator object)))
				    (cond ((eq c (%obj-tag object)) (%obj-type object))
				          ((and (eq c t) (%arrayp object))
				           (let ((et (array-element-type object))
				                 (dims (array-dimensions object)))
				             (cond ((not (%simple-array-p object))
				                    (if (= (length dims) 1)
				                        (if (equal et 'bit)
				                            (list 'bit-vector (car dims))
				                            (list 'vector et (car dims)))
				                        (list 'array et dims)))
				                   ((and (eq et t) (= (length dims) 1)) (list 'simple-vector (car dims)))
				                   ((and (equal et 'bit) (= (length dims) 1))
				                    (list 'simple-bit-vector (car dims)))
				                   (t (list 'simple-array et dims)))))
				          (t c))))
				""");
		// What print-unreadable-object writes under :type. That macro expands inside the
		// expression compilers, so the surface form selects the entry
		// (referencedBySurfaceForm). An array's designator is T here
		// (printedTypeNameSource has the program's form).
		SOURCES.put(LispNames.PRINTED_TYPE_NAME_INTERNAL, """
				(defun %printed-type-name (object)
				  (%pc-type-name (let ((d (%class-designator object)))
				                   (if (eq d (%obj-tag object)) (%obj-type object) d))
				                 *print-escape*))
				""");
		// class-name reads the metaobject's name slot -- index 0 of the seeded
		// standard-class slot-order contract (ClosRegistry.ensureMopClassesSeeded),
		// the same read the closer-mop shim's class-name does. Anything but a class is
		// the generic function's no-applicable-method error, as SBCL's: the slot read
		// trapped wasm-GC on a non-instance and answered an instance's first slot.
		SOURCES.put(LispNames.CLASS_NAME, """
				(defun class-name (class)
				  (if (typep class 'class)
				      (%obj-ref class 0)
				      (%no-applicable-method "CLASS-NAME on " class)))
				""");
		// symbol-plist carries its own copy of the store's defvar: defvar assigns only
		// when
		// unbound, so the two entries can both be spliced and the second one is a no-op.
		SOURCES.put(LispNames.SYMBOL_PLIST, """
				(defvar %symbol-plists nil)
				(defun symbol-plist (symbol)
				  (cdr (assoc (%check-symbol symbol (%unspelled-quote symbol-plist)) %symbol-plists)))
				(defun (setf symbol-plist) (new-value symbol)
				  (let ((entry (assoc (%check-symbol symbol (%unspelled-quote symbol-plist)) %symbol-plists)))
				    (if entry
				        (rplacd entry new-value)
				        (setq %symbol-plists (cons (cons symbol new-value) %symbol-plists)))
				    new-value))
				""");
		// remprop: the plist REMOVER, over the same store -- its own copy of the
		// defvar for the same reason symbol-plist carries one (a program may drop a
		// property without ever calling get). rove's remove-test is (remprop name
		// 'test).
		SOURCES.put(LispNames.REMPROP, """
				(defvar %symbol-plists nil)
				(defun remprop (symbol indicator)
				  (let ((entry (assoc (%check-symbol symbol (%unspelled-quote remprop)) %symbol-plists)))
				    (if entry
				        (do ((prev nil tail)
				             (tail (cdr entry) (cddr tail)))
				            ((null tail) nil)
				          (when (eq (car tail) indicator)
				            (if prev
				                (rplacd (cdr prev) (cddr tail))
				                (rplacd entry (cddr tail)))
				            (return t)))
				        nil)))
				""");
		SOURCES.put(LispNames.GET, """
				(defvar %symbol-plists nil)
				(defun get (symbol indicator &optional default)
				  (let ((entry (assoc (%check-symbol symbol (%unspelled-quote get)) %symbol-plists)))
				    (if entry
				        (do ((tail (cdr entry) (cddr tail)))
				            ((null tail) default)
				          (when (eq (car tail) indicator)
				            (return (car (cdr tail)))))
				        default)))
				(defun (setf get) (new-value symbol indicator)
				  (let ((entry (assoc (%check-symbol symbol (%unspelled-quote get)) %symbol-plists)))
				    (unless entry
				      (setq entry (cons symbol nil))
				      (setq %symbol-plists (cons entry %symbol-plists)))
				    (do ((tail (cdr entry) (cddr tail)))
				        ((null tail)
				         (rplacd entry (cons indicator (cons new-value (cdr entry))))
				         new-value)
				      (when (eq (car tail) indicator)
				        (rplaca (cdr tail) new-value)
				        (return new-value)))))
				""");
		// The uiop:getenv OVERRIDE store: what (setf (uiop:getenv name) value) writes
		// and what uiop:getenv reads BEFORE the host. No backend can rewrite its own
		// process environment -- the JVM cannot at all, WASI's is read-only -- so the
		// write is a per-program overlay, one definition for all four backends
		// (.kb/uiop.md). A nil value is an UNSET (upstream's unsetenv semantics), which
		// is why the reader answers the whole ENTRY rather than its cdr: "present and
		// nil" and "absent" are different answers. Each entry carries the store's own
		// defvar, like the %symbol-plists family -- defvar assigns only when unbound, so
		// two spliced copies are still one store.
		SOURCES.put(LispNames.GETENV_OVERRIDE, """
				(defvar %getenv-overrides nil)
				(defun %getenv-override (%go-name)
				  (assoc %go-name %getenv-overrides :test #'equal))
				""");
		SOURCES.put(LispNames.GETENV_OVERRIDE_SET, """
				(defvar %getenv-overrides nil)
				(defun %getenv-override-set (%gos-name %gos-value)
				  (let ((%gos-entry (assoc %gos-name %getenv-overrides :test #'equal)))
				    (if %gos-entry
				        (rplacd %gos-entry %gos-value)
				        (setq %getenv-overrides
				              (cons (cons %gos-name %gos-value) %getenv-overrides)))
				    %gos-value))
				""");
	}

	/** Pathnames as values, and the two operators that rename and delete a file. */
	private static void pathnameSources() {
		// merge-pathnames / truename: namestring work over primitives every backend
		// has, so ONE Lisp definition serves all four. The pattern of the whole path
		// family: coerce a pathname designator through namestring, which refuses anything
		// else with one type-error, at the entry, compute on the namestring, and wrap
		// the answer in a pathname VALUE with (pathname ...) at the exit -- internals
		// like %pathname-split stay string-typed. A missing name and a missing type are
		// filled from the defaults one at a time. The merge rule is the same one
		// PathnameOps.mergePathnames implements; the two are pinned against each other
		// by LispPreludeLibraryTest.
		SOURCES.put(LispNames.MERGE_PATHNAMES,
				"""
						(defun merge-pathnames (%mp-path &optional (%mp-defaults *default-pathname-defaults*) %mp-default-version)
						  (declare (ignore %mp-default-version))
						  (let* ((%mp-p (%pathname-split %mp-path))
						         (%mp-d (%pathname-split %mp-defaults))
						         (%mp-dir (car %mp-p)))
						    (%pathname-join (if (and (> (length %mp-dir) 0) (char= (char %mp-dir 0) #\\/))
						                        %mp-dir
						                        (concatenate 'string (car %mp-d) %mp-dir))
						                    (or (cadr %mp-p) (cadr %mp-d))
						                    (or (caddr %mp-p) (caddr %mp-d)))))
						""");
		// pathname: the canonical constructor every producer funnels through. The
		// value is an instance of the fixed %PATHNAME layout carrying its namestring,
		// which is what pathnamep / (typep x 'pathname) test; the strict namestring
		// decides what designates one.
		SOURCES.put(LispNames.PATHNAME, """
				(defun pathname (%pth-x)
				  (if (%obj-is %pth-x '%PATHNAME) %pth-x (%obj-new '%PATHNAME (namestring %pth-x))))
				""");
		// parse-namestring -- lite: no host parsing (a rontolisp namestring has no
		// host), so the value is the pathname over the whole namestring and the
		// second value is its length, like CL's success case.
		SOURCES.put(LispNames.PARSE_NAMESTRING, """
				(defun parse-namestring (%psn-thing &optional %psn-host %psn-defaults
				                         &key ((:start %psn-start) 0) ((:end %psn-end)) ((:junk-allowed %psn-junk)))
				  (declare (ignore %psn-host %psn-defaults %psn-junk))
				  (let* ((%psn-s (namestring %psn-thing))
				         (%psn-e (or %psn-end (length %psn-s))))
				    (values (pathname (subseq %psn-s %psn-start %psn-e)) %psn-e)))
				""");
		// %pathname-split: the ONE rendering of CL's "the LAST dot separates the type,
		// and a dot at position 0 does not" rule -- (directory name type), with name and
		// type nil when absent. pathname-name, pathname-type, make-pathname and
		// merge-pathnames all read it, so the four cannot disagree. Its Java twin, which
		// the compile-time folder uses, is PathnameOps.components; LispPreludeLibraryTest
		// pins the two against each other.
		SOURCES.put(LispNames.PATHNAME_SPLIT, """
				(defun %pathname-split (%ps-path)
				  (let* ((%ps-p (namestring %ps-path))
				         (%ps-s (position #\\/ %ps-p :from-end t))
				         (%ps-f (if %ps-s (+ %ps-s 1) 0))
				         (%ps-dot (position #\\. %ps-p :from-end t))
				         (%ps-t (and %ps-dot (> %ps-dot %ps-f)))
				         (%ps-n (subseq %ps-p %ps-f (if %ps-t %ps-dot nil))))
				    (list (subseq %ps-p 0 %ps-f)
				          (if (equal %ps-n (if %ps-t "\0" "")) nil %ps-n)
				          (if %ps-t (subseq %ps-p (+ %ps-dot 1)) nil))))
				""");
		// %pathname-join: the inverse of %pathname-split, as a pathname. A type with no
		// name keeps the absence in the namestring, as the character no file name can
		// hold: ".x" would read back as the NAME ".x", and a merge has to see that the
		// name is still to be filled.
		SOURCES.put(LispNames.PATHNAME_JOIN, """
				(defun %pathname-join (%pj-dir %pj-name %pj-type)
				  (pathname (concatenate 'string %pj-dir
				                         (or %pj-name (and %pj-type "\0")) (and %pj-type ".") %pj-type)))
				""");
		// A component that is exactly "*" answers :wild -- the keyword make-pathname
		// builds it from, so decomposition is the inverse of construction here as it is
		// for the directory list. %pathname-split itself stays string-typed: it is what
		// directory's matcher and make-pathname's :defaults defaulting read.
		SOURCES.put(LispNames.PATHNAME_NAME, """
				(defun pathname-name (%pn-path)
				  (let ((%pn-n (second (%pathname-split %pn-path))))
				    (if (equal %pn-n "*") :wild %pn-n)))
				""");
		SOURCES.put(LispNames.PATHNAME_TYPE, """
				(defun pathname-type (%pt-path)
				  (let ((%pt-t (third (%pathname-split %pt-path))))
				    (if (equal %pt-t "*") :wild %pt-t)))
				""");
		// The three components a rontolisp namestring does not model. Every one answers
		// nil -- the answer CL prescribes for a component that is not present, and the
		// one SBCL gives on Unix for :device and :version -- after validating the
		// argument through the strict namestring, so a non-designator signals exactly
		// where the rest of the family does. rove's resolve-file is the caller: it
		// pops a directory component only for a device that is neither nil nor
		// :unspecific.
		SOURCES.put(LispNames.PATHNAME_HOST, """
				(defun pathname-host (%phost-path)
				  (progn (namestring %phost-path) nil))
				""");
		SOURCES.put(LispNames.PATHNAME_DEVICE, """
				(defun pathname-device (%pdev-path)
				  (progn (namestring %pdev-path) nil))
				""");
		SOURCES.put(LispNames.PATHNAME_VERSION, """
				(defun pathname-version (%pver-path)
				  (progn (namestring %pver-path) nil))
				""");
		// %pathname-case: a component as :case asks for it. :local is the namestring's
		// own spelling; :common swaps a string that is all of one case, reads a list by
		// its elements, and leaves a mixed string and a keyword alone. It is its own
		// inverse, so make-pathname builds from what the component readers answer.
		SOURCES.put(LispNames.PATHNAME_CASE_INTERNAL, """
				(defun %pathname-case (%pc-x %pc-case)
				  (cond ((eq %pc-case :local) %pc-x)
				        ((not (eq %pc-case :common))
				         (%operand-type-error %pc-case nil (%unspelled-quote (member :local :common))))
				        ((consp %pc-x)
				         (mapcar (lambda (%pc-e) (%pathname-case %pc-e :common)) %pc-x))
				        ((not (stringp %pc-x)) %pc-x)
				        ((string= %pc-x (string-upcase %pc-x)) (string-downcase %pc-x))
				        ((string= %pc-x (string-downcase %pc-x)) (string-upcase %pc-x))
				        (t %pc-x)))
				""");
		// %wild-component-p: the ONE "this component is wild" rule -- it holds a * or a
		// ? -- so wild-pathname-p cannot disagree with what %wild-match actually treats
		// as a wildcard.
		SOURCES.put(LispNames.WILD_COMPONENT_P, """
				(defun %wild-component-p (%wc-s)
				  (and (stringp %wc-s)
				       (or (position #\\* %wc-s) (position #\\? %wc-s))
				       t))
				""");
		SOURCES.put(LispNames.WILD_PATHNAME_P, """
				(defun wild-pathname-p (%wp-path &optional %wp-field)
				  (let* ((%wp-parts (%pathname-split (namestring %wp-path)))
				         (%wp-dir (first %wp-parts))
				         (%wp-name (second %wp-parts))
				         (%wp-type (third %wp-parts)))
				    (cond ((null %wp-field)
				           (or (%wild-component-p %wp-dir)
				               (%wild-component-p %wp-name)
				               (%wild-component-p %wp-type)))
				          ((eq %wp-field :directory) (%wild-component-p %wp-dir))
				          ((eq %wp-field :name) (%wild-component-p %wp-name))
				          ((eq %wp-field :type) (%wild-component-p %wp-type))
				          ((or (eq %wp-field :host) (eq %wp-field :device) (eq %wp-field :version)) nil)
				          (t (%operand-type-error %wp-field nil
				               (%unspelled-quote (member nil :host :device :directory :name :type :version)))))))
				""");
		// enough-namestring: the inverse of the merge above it. merge-pathnames prefixes
		// a relative namestring with the defaults' DIRECTORY, so the shortest namestring
		// that still names the same file is the path with that directory prefix removed
		// -- and when the path does not start with it, nothing can be dropped and the
		// whole namestring is the answer (which is what CL falls back to as well). The
		// value is a STRING, as CL specifies, not a pathname.
		SOURCES.put(LispNames.ENOUGH_NAMESTRING, """
				(defun enough-namestring (%en-path &optional (%en-defaults *default-pathname-defaults*))
				  (let* ((%en-p (namestring %en-path))
				         (%en-d (namestring %en-defaults))
				         (%en-s (position #\\/ %en-d :from-end t))
				         (%en-dir (if %en-s (subseq %en-d 0 (+ %en-s 1)) ""))
				         (%en-n (length %en-dir)))
				    (if (and (> %en-n 0)
				             (<= %en-n (length %en-p))
				             (string= %en-dir (subseq %en-p 0 %en-n)))
				        (subseq %en-p %en-n)
				        %en-p)))
				""");
		// file-namestring / directory-namestring: the two halves of a namestring, split
		// at the SAME place %pathname-split splits it (its first element is a literal
		// prefix of the namestring), so the pair concatenates back to the namestring for
		// every path and neither can drift from pathname-name / pathname-type. A
		// namestring that names a directory ("d/") has an empty file-namestring, and one
		// with no slash at all ("a.txt") an empty directory-namestring -- both what CL
		// answers. Values are STRINGS, as CL specifies.
		SOURCES.put(LispNames.FILE_NAMESTRING, """
				(defun file-namestring (%fns-path)
				  (let ((%fns-p (namestring %fns-path)))
				    (subseq %fns-p (length (first (%pathname-split %fns-p))))))
				""");
		SOURCES.put(LispNames.DIRECTORY_NAMESTRING, """
				(defun directory-namestring (%dns-path)
				  (first (%pathname-split (namestring %dns-path))))
				""");
		// host-namestring: the empty string, the STRING counterpart of pathname-host's
		// nil -- a rontolisp namestring has no host syntax, so there is no host name to
		// render, and CL requires a string here. SBCL answers "" on Unix as well.
		SOURCES.put(LispNames.HOST_NAMESTRING, """
				(defun host-namestring (%hns-path)
				  (progn (namestring %hns-path) ""))
				""");
		// %wild-inferiors-at: the ONE spelling of "a wild-inferiors segment starts here",
		// read by %wild-match and %wild-captures; translate-pathname's directory matcher
		// reads the SAME token component-wise (a component that is exactly "**", the
		// separator belonging to it as here). The token is THREE characters -- ** plus
		// the separator -- because it matches ZERO levels as well as many, and only
		// swallowing the separator lets "/a/**/*.lisp" match "/a/c.lisp" the way CL does.
		SOURCES.put(LispNames.WILD_INFERIORS_AT, """
				(defun %wild-inferiors-at (%wia-pat %wia-p)
				  (and (< (+ %wia-p 2) (length %wia-pat))
				       (char= (char %wia-pat %wia-p) #\\*)
				       (char= (char %wia-pat (+ %wia-p 1)) #\\*)
				       (char= (char %wia-pat (+ %wia-p 2)) #\\/)
				       t))
				""");
		// %wild-captures: the CAPTURING twin of %wild-match -- one matcher rule, two
		// answers. Each wildcard contributes the substring it consumed (one character
		// for a ?, the whole run of directory levels for a **/), left to right;
		// :no-match is the failure answer, which no capture list can collide with. * is
		// tried SHORTEST first, so (translate-pathname "a/b.c" "*/*.*" "x/*.*")
		// substitutes "b" and "c" rather than letting the first star swallow the rest,
		// and a **/ likewise tries zero levels before one. translate-pathname calls it
		// WITHIN one component at a time (the run-consuming **/ branch only fires inside
		// a pattern that still carries separators, which the component split leaves in
		// the directory matcher's hands).
		SOURCES.put(LispNames.WILD_CAPTURES, """
				(defun %wild-captures (%wcp-pat %wcp-str)
				  (let ((%wcp-pn (length %wcp-pat)) (%wcp-sn (length %wcp-str)))
				    (labels ((m (p s acc)
				               (cond ((>= p %wcp-pn) (if (>= s %wcp-sn) (reverse acc) :no-match))
				                     ((%wild-inferiors-at %wcp-pat p)
				                      (let ((%wcp-r :no-match) (%wcp-e s) (%wcp-done nil))
				                        (do () ((or (not (eq %wcp-r :no-match)) %wcp-done) %wcp-r)
				                          (setq %wcp-r
				                                (m (+ p 3) %wcp-e
				                                   (cons (subseq %wcp-str s %wcp-e) acc)))
				                          (when (eq %wcp-r :no-match)
				                            (let ((%wcp-k (position #\\/ %wcp-str :start %wcp-e)))
				                              (if %wcp-k
				                                  (setq %wcp-e (+ %wcp-k 1))
				                                  (setq %wcp-done t)))))))
				                     ((char= (char %wcp-pat p) #\\*)
				                      (let ((r :no-match) (e s))
				                        (do () ((or (not (eq r :no-match)) (> e %wcp-sn)) r)
				                          (setq r (m (+ p 1) e (cons (subseq %wcp-str s e) acc)))
				                          (setq e (+ e 1)))))
				                     ((>= s %wcp-sn) :no-match)
				                     ((char= (char %wcp-pat p) #\\?)
				                      (m (+ p 1) (+ s 1) (cons (subseq %wcp-str s (+ s 1)) acc)))
				                     ((char= (char %wcp-pat p) (char %wcp-str s))
				                      (m (+ p 1) (+ s 1) acc))
				                     (t :no-match))))
				      (m 0 0 nil))))
				""");
		// translate-pathname -- the COMPONENT-WISE translation, a port of
		// SBCL's translate-component / translate-directories rule onto the flat
		// namestring model: source, from and to are split with %pathname-split +
		// %path-dir-parts and handled DIRECTORY to DIRECTORY, NAME to NAME, TYPE to
		// TYPE, so each to component receives the captures of its OWN from component.
		// Per component (mirroring SBCL): a NIL or exactly-* TO component answers the
		// source component; a TO component holding wildcards is filled from the from
		// component's %wild-captures (an exactly-* FROM contributes the whole source
		// component); a literal FROM answers the source when it equals it and fails
		// otherwise; a literal TO answers itself when the source matches FROM. In the
		// DIRECTORY: a NIL from-or-to directory takes the source's whole directory, a
		// NIL source directory takes the TO's (minus any **), and a ** component
		// consumes a RUN of source directories as one capture -- zero levels tried
		// first, the %wild-inferiors-at token rendered component-wise. Lite where CL
		// is undefined and SBCL signals: a TO component with more wildcard SLOTS than
		// there are captures substitutes "" once the captures run out (SBCL's "not
		// enough wildcards", ":WILD-INFERIORS not paired" and "middle of a word"
		// errors are not reproduced), and consecutive wildcards consume one capture
		// each rather than one share. A failed MATCH in any slot is the error every
		// other path operator signals from.
		SOURCES.put(LispNames.TRANSLATE_PATHNAME,
				"""
						(defun translate-pathname (%tp-source %tp-from %tp-to &rest %tp-args)
						  (let* ((%tp-sp (%pathname-split (namestring %tp-source)))
						         (%tp-fp (%pathname-split (namestring %tp-from)))
						         (%tp-tp (%pathname-split (namestring %tp-to))))
						    (labels ((%tp-match-dirs (%tp-f %tp-s)
						               (cond ((null %tp-f) (if (null %tp-s) nil :no-match))
						                     ((string= (car %tp-f) "**")
						                      (let ((%tp-r :no-match) (%tp-s2 %tp-s) (%tp-run "") (%tp-done nil))
						                        (do () ((or (not (eq %tp-r :no-match)) %tp-done) %tp-r)
						                          (let ((%tp-x (%tp-match-dirs (cdr %tp-f) %tp-s2)))
						                            (if (eq %tp-x :no-match)
						                                (if (null %tp-s2)
						                                    (setq %tp-done t)
						                                    (progn
						                                      (setq %tp-run
						                                            (concatenate 'string %tp-run (car %tp-s2) "/"))
						                                      (setq %tp-s2 (cdr %tp-s2))))
						                                (setq %tp-r (cons %tp-run %tp-x)))))))
						                     ((null %tp-s) :no-match)
						                     (t (let ((%tp-c (%wild-captures (car %tp-f) (car %tp-s))))
						                          (if (eq %tp-c :no-match)
						                              :no-match
						                              (let ((%tp-r (%tp-match-dirs (cdr %tp-f) (cdr %tp-s))))
						                                (if (eq %tp-r :no-match)
						                                    :no-match
						                                    (append %tp-c %tp-r))))))))
						             (%tp-sub (%tp-pat %tp-caps)
						               (let ((%tp-n (length %tp-pat)) (%tp-i 0) (%tp-out "") (%tp-c %tp-caps))
						                 (do () ((>= %tp-i %tp-n) (cons %tp-out %tp-c))
						                   (let ((%tp-ch (char %tp-pat %tp-i)))
						                     (if (or (char= %tp-ch #\\*) (char= %tp-ch #\\?))
						                         (progn
						                           (setq %tp-out
						                                 (concatenate 'string %tp-out (if %tp-c (car %tp-c) "")))
						                           (setq %tp-c (cdr %tp-c))
						                           (setq %tp-i (+ %tp-i 1)))
						                         (progn
						                           (setq %tp-out
						                                 (concatenate 'string %tp-out
						                                              (subseq %tp-pat %tp-i (+ %tp-i 1))))
						                           (setq %tp-i (+ %tp-i 1))))))))
						             (%tp-dir (%tp-sd %tp-fd %tp-td)
						               (cond ((string= %tp-td "") %tp-sd)
						                     ((string= %tp-sd "")
						                      (let ((%tp-out (if (and (> (length %tp-td) 0)
						                                              (char= (char %tp-td 0) #\\/))
						                                         "/" "")))
						                        (dolist (%tp-p (%path-dir-parts %tp-td))
						                          (unless (string= %tp-p "**")
						                            (setq %tp-out
						                                  (concatenate 'string %tp-out %tp-p "/"))))
						                        %tp-out))
						                     ((string= %tp-fd "") %tp-sd)
						                     (t (let ((%tp-caps (%tp-match-dirs (%path-dir-parts %tp-fd)
						                                                        (%path-dir-parts %tp-sd))))
						                          (if (eq %tp-caps :no-match)
						                              :no-match
						                              (let ((%tp-out (if (or (and (> (length %tp-td) 0)
						                                                         (char= (char %tp-td 0) #\\/))
						                                                      (and (> (length %tp-sd) 0)
						                                                           (char= (char %tp-sd 0) #\\/)))
						                                                 "/" ""))
						                                    (%tp-c %tp-caps))
						                                (dolist (%tp-p (%path-dir-parts %tp-td))
						                                  (let ((%tp-r (if (string= %tp-p "**")
						                                                   (let ((%tp-run (if %tp-c (car %tp-c) "")))
						                                                     (setq %tp-c (cdr %tp-c))
						                                                     (if (and (> (length %tp-run) 0)
						                                                              (char= (char %tp-run (- (length %tp-run) 1))
						                                                                     #\\/))
						                                                         (subseq %tp-run 0 (- (length %tp-run) 1))
						                                                         %tp-run))
						                                                   (let ((%tp-e (%tp-sub %tp-p %tp-c)))
						                                                     (setq %tp-c (cdr %tp-e))
						                                                     (car %tp-e)))))
						                                    (when (> (length %tp-r) 0)
						                                      (setq %tp-out
						                                            (concatenate 'string %tp-out %tp-r "/")))))
						                                %tp-out))))))
						             (%tp-comp (%tp-src %tp-frm %tp-to2)
						               (cond ((null %tp-to2) (cons %tp-src nil))
						                     ((string= %tp-to2 "*") (cons %tp-src nil))
						                     ((%wild-component-p %tp-to2)
						                      (cond ((null %tp-frm)
						                             (if (null %tp-src) (cons nil nil) (cons nil t)))
						                            ((string= %tp-frm "*")
						                             (cons (car (%tp-sub %tp-to2
						                                                 (list (if (null %tp-src) "" %tp-src))))
						                                   nil))
						                            ((%wild-component-p %tp-frm)
						                             (if (null %tp-src)
						                                 (cons nil nil)
						                                 (let ((%tp-c (%wild-captures %tp-frm %tp-src)))
						                                   (if (eq %tp-c :no-match)
						                                       (cons nil t)
						                                       (cons (car (%tp-sub %tp-to2 %tp-c)) nil)))))
						                            (t
						                             (if (and %tp-src (string= %tp-src %tp-frm))
						                                 (cons %tp-src nil)
						                                 (cons nil t)))))
						                     (t
						                      (cond ((null %tp-frm)
						                             (if (null %tp-src) (cons %tp-to2 nil) (cons nil t)))
						                            ((string= %tp-frm "*") (cons %tp-to2 nil))
						                            ((%wild-component-p %tp-frm)
						                             (if (or (null %tp-src) (%wild-match %tp-frm %tp-src))
						                                 (cons %tp-to2 nil)
						                                 (cons nil t)))
						                            (t
						                             (if (and %tp-src (string= %tp-src %tp-frm))
						                                 (cons %tp-to2 nil)
						                                 (cons nil t))))))))
						      (let* ((%tp-d (%tp-dir (first %tp-sp) (first %tp-fp) (first %tp-tp)))
						             (%tp-n (%tp-comp (second %tp-sp) (second %tp-fp) (second %tp-tp)))
						             (%tp-y (%tp-comp (third %tp-sp) (third %tp-fp) (third %tp-tp))))
						        (if (or (eq %tp-d :no-match) (cdr %tp-n) (cdr %tp-y))
						            (error "TRANSLATE-PATHNAME: ~A does not match ~A"
						                   (namestring %tp-source) (namestring %tp-from))
						            (%pathname-join %tp-d (car %tp-n) (car %tp-y)))))))
						""");
		// pathname-match-p: the component-wise match translate-pathname applies, as a
		// predicate. A missing wildcard component matches anything and a * component
		// matches a missing one (CLHS: missing wildcard components default to :wild);
		// a ** directory component consumes a run of levels, zero first, and a source
		// with no directory matches a wildcard directory that opens with ** (SBCL's
		// directory-components-match).
		SOURCES.put(LispNames.PATHNAME_MATCH_P, """
				(defun pathname-match-p (%pmp-path %pmp-wild)
				  (let ((%pmp-s (%pathname-split (namestring %pmp-path)))
				        (%pmp-w (%pathname-split (namestring %pmp-wild))))
				    (labels ((%pmp-comp (%pmp-x %pmp-p)
				               (or (null %pmp-p)
				                   (string= %pmp-p "*")
				                   (and %pmp-x (not (eq (%wild-captures %pmp-p %pmp-x) :no-match)))))
				             (%pmp-dirs (%pmp-x %pmp-p)
				               (cond ((null %pmp-p) (null %pmp-x))
				                     ((string= (car %pmp-p) "**")
				                      (or (%pmp-dirs %pmp-x (cdr %pmp-p))
				                          (and %pmp-x (%pmp-dirs (cdr %pmp-x) %pmp-p))))
				                     ((null %pmp-x) nil)
				                     (t (and (%pmp-comp (car %pmp-x) (car %pmp-p))
				                             (%pmp-dirs (cdr %pmp-x) (cdr %pmp-p))))))
				             (%pmp-abs (%pmp-d)
				               (and (> (length %pmp-d) 0) (char= (char %pmp-d 0) #\\/))))
				      (let ((%pmp-sd (first %pmp-s)) (%pmp-wd (first %pmp-w)))
				        (and (or (string= %pmp-wd "")
				                 (and (string= %pmp-sd "") (equal (car (%path-dir-parts %pmp-wd)) "**"))
				                 (and (eq(%pmp-abs %pmp-sd) (%pmp-abs %pmp-wd))
				                      (%pmp-dirs (%path-dir-parts %pmp-sd) (%path-dir-parts %pmp-wd))))
				             (%pmp-comp (second %pmp-s) (second %pmp-w))
				             (%pmp-comp (third %pmp-s) (third %pmp-w))
				             t)))))
				""");
		// The logical-host table: one (HOST . translations) cell per defined host, HOST
		// upcased as a logical namestring is. A logical pathname is not a value of its
		// own (.kb/pathnames.md): it is a namestring whose prefix before the first colon
		// names a host defined here, and translate-logical-pathname is what reads it.
		SOURCES.put(LispNames.LOGICAL_HOST_ENTRY, """
				(defvar %logical-hosts nil)
				(defun %logical-host-entry (%lhe-host &optional %lhe-create)
				  (let* ((%lhe-name (string-upcase (%string %lhe-host)))
				         (%lhe-e (assoc %lhe-name %logical-hosts :test #'string=)))
				    (when (and (null %lhe-e) %lhe-create)
				      (setq %lhe-e (cons %lhe-name nil))
				      (setq %logical-hosts (cons %lhe-e %logical-hosts)))
				    %lhe-e))
				""");
		// The physical namestring a file operator hands the host: the namestring
		// translated through translate-logical-pathname when its host is defined, and
		// the namestring itself otherwise. Spliced (compiled backends) only where the
		// program can define a host (referencedBySurfaceForm); the interpreter resolves
		// it lazily like any prelude function.
		SOURCES.put(LispNames.PHYSICAL_NAMESTRING_INTERNAL, """
				(defun %physical-namestring (%phn-path)
				  (let* ((%phn-ns (namestring %phn-path))
				         (%phn-colon (position #\\: %phn-ns)))
				    (if (and %phn-colon (%logical-host-entry (subseq %phn-ns 0 %phn-colon)))
				        (namestring (translate-logical-pathname %phn-ns))
				        %phn-ns)))
				""");
		// %file-path-namestring: the physical namestring of ONE file, refusing a
		// component that names the wildcard * exactly (or **) with the file-error CL
		// prescribes. directory keeps %physical-namestring, which takes a wild pattern.
		SOURCES.put(LispNames.FILE_PATH_NAMESTRING_INTERNAL, """
				(defun %file-path-namestring (%fpn-path)
				  (declare (optimize (speed 0)))
				  (let ((%fpn-p (%physical-namestring %fpn-path)))
				    (labels ((%fpn-wild (%fpn-c)
				               (if (or (string= %fpn-c "*") (string= %fpn-c "**"))
				                   t
				                   (let ((%fpn-k (position #\\. %fpn-c :from-end t)))
				                     (and %fpn-k
				                          (or (string= (subseq %fpn-c 0 %fpn-k) "*")
				                              (string= (subseq %fpn-c (+ %fpn-k 1)) "*"))))))
				             (%fpn-walk (%fpn-s)
				               (let ((%fpn-k (position #\\/ %fpn-s)))
				                 (if %fpn-k
				                     (or (%fpn-wild (subseq %fpn-s 0 %fpn-k))
				                         (%fpn-walk (subseq %fpn-s (+ %fpn-k 1))))
				                     (%fpn-wild %fpn-s)))))
				      (if (%fpn-walk %fpn-p)
				          (%file-error %fpn-path (format nil "wild pathname ~A" %fpn-p))
				          %fpn-p))))
				""");
		// The path a file operator acts on: its designator merged with
		// *default-pathname-defaults* (compiler.PathnameDefaults). Once only, or a
		// relative default would name sub/sub/f: a file stream's path was merged when
		// it was opened.
		SOURCES.put(LispNames.DEFAULTED_PATH_INTERNAL, """
				(defun %defaulted-path (%dp-path)
				  (if (or (string= (namestring *default-pathname-defaults*) "") (streamp %dp-path))
				      %dp-path
				      (merge-pathnames %dp-path)))
				""");
		SOURCES.put(LispNames.LOGICAL_PATHNAME_P_INTERNAL, """
				(defun %logical-pathname-p (%lpp-x)
				  (let* ((%lpp-ns (and (%obj-is %lpp-x '%PATHNAME) (%obj-ref %lpp-x 0)))
				         (%lpp-colon (and %lpp-ns (position #\\: %lpp-ns))))
				    (and %lpp-colon (not (null (%logical-host-entry (subseq %lpp-ns 0 %lpp-colon)))))))
				""");
		SOURCES.put(LispNames.LOGICAL_PATHNAME_TRANSLATIONS, """
				(defun logical-pathname-translations (%lpt-host)
				  (let ((%lpt-e (%logical-host-entry %lpt-host)))
				    (unless %lpt-e
				      (error 'type-error :datum %lpt-host :expected-type 'logical-host))
				    (cdr %lpt-e)))
				(defun (setf logical-pathname-translations) (%lpt-new %lpt-host)
				  (rplacd (%logical-host-entry %lpt-host t) %lpt-new)
				  %lpt-new)
				""");
		SOURCES.put(LispNames.LOAD_LOGICAL_PATHNAME_TRANSLATIONS, """
				(defun load-logical-pathname-translations (%llpt-host)
				  (if (%logical-host-entry %llpt-host)
				      nil
				      (%file-error %llpt-host
				                   (format nil "LOAD-LOGICAL-PATHNAME-TRANSLATIONS: logical host ~A is not defined"
				                           %llpt-host))))
				""");
		// translate-logical-pathname: the logical part is spelled physically -- downcased
		// (SBCL's customary-case rule for a Unix target), ; as /, the version dropped --
		// and so is each rule's from-pattern, so the first rule matching under
		// pathname-match-p translates it through translate-pathname. The answer is
		// translated again, as CL allows a rule to name another logical host.
		SOURCES.put(LispNames.TRANSLATE_LOGICAL_PATHNAME,
				"""
						(defun translate-logical-pathname (%tlp-path &rest %tlp-args)
						  (let* ((%tlp-ns (namestring %tlp-path))
						         (%tlp-colon (position #\\: %tlp-ns))
						         (%tlp-e (and %tlp-colon (%logical-host-entry (subseq %tlp-ns 0 %tlp-colon)))))
						    (if (null %tlp-e)
						        (pathname %tlp-path)
						        (labels ((%tlp-phys (%tlp-s)
						                   (let* ((%tlp-d (string-downcase %tlp-s))
						                          (%tlp-r (substitute #\\/ #\\;
						                                              (if (and (> (length %tlp-d) 0)
						                                                       (char= (char %tlp-d 0) #\\;))
						                                                  (subseq %tlp-d 1)
						                                                  %tlp-d)))
						                          (%tlp-k (position #\\/ %tlp-r :from-end t))
						                          (%tlp-d1 (position #\\. %tlp-r :start (if %tlp-k (+ %tlp-k 1) 0)))
						                          (%tlp-d2 (and %tlp-d1 (position #\\. %tlp-r :start (+ %tlp-d1 1)))))
						                     (if %tlp-d2 (subseq %tlp-r 0 %tlp-d2) %tlp-r)))
						                 (%tlp-local (%tlp-p)
						                   (let* ((%tlp-n (namestring %tlp-p))
						                          (%tlp-c (position #\\: %tlp-n)))
						                     (if (and %tlp-c (string-equal (subseq %tlp-n 0 %tlp-c) (car %tlp-e)))
						                         (subseq %tlp-n (+ %tlp-c 1))
						                         %tlp-n))))
						          (let ((%tlp-src (%tlp-phys (subseq %tlp-ns (+ %tlp-colon 1)))))
						            (dolist (%tlp-rule (cdr %tlp-e)
						                     (%file-error %tlp-path
						                                  (format nil "TRANSLATE-LOGICAL-PATHNAME: no translation for ~A" %tlp-ns)))
						              (let ((%tlp-from (%tlp-phys (%tlp-local (first %tlp-rule)))))
						                (when (pathname-match-p %tlp-src %tlp-from)
						                  (return (translate-logical-pathname
						                           (translate-pathname %tlp-src %tlp-from (second %tlp-rule))))))))))))
						""");
		SOURCES.put(LispNames.LOGICAL_PATHNAME, """
				(defun logical-pathname (%lp-thing)
				  (let* ((%lp-ns (and (or (stringp %lp-thing) (pathnamep %lp-thing)) (namestring %lp-thing)))
				         (%lp-colon (and %lp-ns (position #\\: %lp-ns))))
				    (if (and %lp-colon (%logical-host-entry (subseq %lp-ns 0 %lp-colon)))
				        (pathname %lp-ns)
				        (error 'type-error :datum %lp-thing :expected-type 'logical-pathname))))
				""");
		SOURCES.put(LispNames.PATHNAME_DIRECTORY_STRING, """
				(defun %pathname-directory-string (%pds-dir)
				  (cond ((null %pds-dir) "")
				        ((eq %pds-dir :wild) "/**/")
				        ((stringp %pds-dir)
				         (if (or (string= %pds-dir "")
				                 (char= (char %pds-dir (- (length %pds-dir) 1)) #\\/))
				             %pds-dir
				             (concatenate 'string %pds-dir "/")))
				        ((consp %pds-dir)
				         (let* ((%pds-head (car %pds-dir))
				                (%pds-abs (eq %pds-head :absolute))
				                (%pds-rest (if (or %pds-abs (eq %pds-head :relative))
				                               (cdr %pds-dir)
				                               %pds-dir))
				                (%pds-acc (if %pds-abs "/" "")))
				           (dolist (%pds-c %pds-rest)
				             (setq %pds-acc
				                   (concatenate 'string %pds-acc
				                                (cond ((stringp %pds-c) %pds-c)
				                                      ((eq %pds-c :up) "..")
				                                      ((eq %pds-c :back) "..")
				                                      ((eq %pds-c :wild) "*")
				                                      ((eq %pds-c :wild-inferiors) "**")
				                                      (t (error "MAKE-PATHNAME: unsupported :directory component ~S"
				                                                %pds-c)))
				                                "/")))
				           %pds-acc))
				        (t (%operand-type-error %pds-dir nil
				             (%unspelled-quote (or string cons (member :wild nil)))))))
				""");
		// make-pathname at RUN time: the shapes cli/CompileTimePathnameFolder
		// declines -- a computed :defaults or :name -- used to compile to a call-time
		// error on all three compiled backends. One Lisp definition serves all four, and
		// it implements the SAME rule as PathnameOps.makePathname (which the folder still
		// uses, so an ASDF-located data directory stays a literal in the artifact).
		//
		// :defaults defaults COMPONENT-WISE and is NOT a merge: a supplied :directory
		// REPLACES the defaults' directory rather than being appended to it, and a
		// supplied nil means "no component". That is what CL specifies and what SBCL
		// answers. :host / :device / :version are accepted and dropped (the components
		// a namestring does not model). :case, which reads the supplied components and
		// not the defaults', is the wide form's (VALUES_SOURCES). The lambda list admits
		// any other key, so that a program whose every call is seen to pass none carries
		// no check; the rest get the form without its &allow-other-keys
		// (Variant.checksPathnameKeywords).
		SOURCES.put(LispNames.MAKE_PATHNAME, """
				(defun make-pathname (&key (directory nil %mkp-dp) (name nil %mkp-np) (type nil %mkp-tp)
				                           defaults host device version case
				                      &allow-other-keys)
				  (let ((%mkp-d (%pathname-split (or defaults ""))))
				    (%pathname-join (if %mkp-dp (%pathname-directory-string directory) (car %mkp-d))
				                    (if %mkp-np (%pathname-component-string name) (cadr %mkp-d))
				                    (if %mkp-tp (%pathname-component-string type) (caddr %mkp-d)))))
				""");
		SOURCES.put(LispNames.PATHNAME_COMPONENT_STRING, """
				(defun %pathname-component-string (%pcs-v)
				  (cond ((or (null %pcs-v) (stringp %pcs-v)) %pcs-v)
				        ((eq %pcs-v :unspecific) nil)
				        ((eq %pcs-v :wild) "*")
				        ((symbolp %pcs-v) (%string %pcs-v))
				        (t (%operand-type-error %pcs-v nil
				             (%unspelled-quote (or string (member nil :unspecific :wild)))))))
				""");
		// delete-file: the signalling ANSI surface over the %delete-file primitive (nil
		// when the file is not there), so the "a missing file is a file-error" rule has
		// one definition -- %file-error, carrying the pathname as given. mito's
		// generate-migrations deletes superseded migration files with it.
		SOURCES.put(LispNames.DELETE_FILE, """
				(defun delete-file (%dfl-path)
				  (if (%delete-file (namestring %dfl-path))
				      t
				      (%file-error %dfl-path (format nil "DELETE-FILE: cannot delete ~A" %dfl-path))))
				""");
		// rename-file: the signalling ANSI surface over the %rename-file primitive (nil
		// when the source is not there or the host refused), the delete-file shape one
		// argument wider. CL merges the new name with the old one, so
		// (rename-file "d/a.txt" "b.txt") lands on "d/b.txt"; the answer is the
		// defaulted new name as a pathname, and CL's other two values the old and new
		// truenames where the program can read them (VALUES_SOURCES).
		SOURCES.put(LispNames.RENAME_FILE, """
				(defun rename-file (%rnf-file %rnf-new-name)
				  (let ((%rnf-from (namestring %rnf-file))
				        (%rnf-to (namestring (merge-pathnames %rnf-new-name %rnf-file))))
				    (if (%rename-file %rnf-from %rnf-to)
				        (pathname %rnf-to)
				        (%file-error %rnf-file
				                     (format nil "RENAME-FILE: cannot rename ~A to ~A" %rnf-from %rnf-to)))))
				""");
	}

	/** What asks the user, the process or the program about itself. */
	private static void introspectionSources() {
		// y-or-n-p and yes-or-no-p: the prompt and a line of *query-io*, again until the
		// line answers. Lite: a line where SBCL reads characters, whose first letter is
		// y-or-n-p's answer; yes-or-no-p takes the whole word alone, which is what it is
		// for (CLHS). End of input answers nil rather than asking forever where nobody is
		// there to answer.
		SOURCES.put(LispNames.Y_OR_N_P, """
				(defun y-or-n-p (&optional %ynp-control &rest %ynp-args)
				  (let ((%ynp-done nil) (%ynp-answer nil))
				    (do () (%ynp-done %ynp-answer)
				      (fresh-line *query-io*)
				      (when %ynp-control
				        (format *query-io* "~? " %ynp-control %ynp-args))
				      (write-string "(y or n) " *query-io*)
				      (finish-output *query-io*)
				      (let ((%ynp-line (read-line *query-io* nil nil)))
				        (cond ((null %ynp-line) (setq %ynp-done t))
				              ((string= %ynp-line "") nil)
				              (t (let ((%ynp-c (char-downcase (char %ynp-line 0))))
				                   (cond ((char= %ynp-c #\\y) (setq %ynp-answer t) (setq %ynp-done t))
				                         ((char= %ynp-c #\\n) (setq %ynp-done t))
				                         (t nil)))))))))
				""");
		SOURCES.put(LispNames.YES_OR_NO_P, """
				(defun yes-or-no-p (&optional %ynp-control &rest %ynp-args)
				  (let ((%ynp-line ""))
				    (do () ((or (null %ynp-line) (string-equal %ynp-line "yes") (string-equal %ynp-line "no"))
				            (and %ynp-line (string-equal %ynp-line "yes")))
				      (fresh-line *query-io*)
				      (when %ynp-control
				        (format *query-io* "~? " %ynp-control %ynp-args))
				      (write-string "(yes or no) " *query-io*)
				      (finish-output *query-io*)
				      (setq %ynp-line (read-line *query-io* nil nil)))))
				""");
		// room: one line of memory information on *standard-output*, nil. The
		// optional argument accepts anything (CLHS leaves it implementation-defined).
		SOURCES.put(LispNames.ROOM, """
				(defun room (&optional %room-state)
				  (declare (ignore %room-state))
				  (format *standard-output* "Room: dynamic memory statistics are not available.~%")
				  nil)
				""");
		// file-author: nil is a conforming answer (CLHS: "a string, or nil"); a wild
		// pathspec names no file and signals a file-error.
		SOURCES.put(LispNames.FILE_AUTHOR, """
				(defun file-author (%fa-pathspec)
				  (if (wild-pathname-p %fa-pathspec)
				      (%file-error %fa-pathspec "FILE-AUTHOR: a wild pathname names no file")
				      nil))
				""");
		// disassemble: checks its function designator, writes a placeholder line on
		// *standard-output* and answers nil (CLHS: "returns nil").
		SOURCES.put(LispNames.DISASSEMBLE, """
				(defun disassemble (%dis-fn)
				  (cond ((or (functionp %dis-fn)
				             (symbolp %dis-fn)
				             (and (consp %dis-fn) (eq (car %dis-fn) 'lambda))
				             (and (consp %dis-fn) (eq (car %dis-fn) 'setf)
				                  (consp (cdr %dis-fn)) (null (cddr %dis-fn))
				                  (symbolp (cadr %dis-fn))))
				         (format *standard-output* "; no machine code to show for ~S~%" %dis-fn)
				         nil)
				        (t (error 'type-error :datum %dis-fn :expected-type 'function))))
				""");
		// %proclaim-check: the declaration-specifier check behind proclaim's
		// expansion -- a declaration must be a proper list (a dotted one signals).
		SOURCES.put(LispNames.PROCLAIM_CHECK_INTERNAL, """
				(defun %proclaim-check (%pc-spec)
				  (let ((%pc-tail %pc-spec))
				    (do () ((null %pc-tail) nil)
				      (if (consp %pc-tail)
				          (setq %pc-tail (cdr %pc-tail))
				          (error "PROCLAIM: malformed declaration specifier ~S" %pc-spec)))))
				""");
		// The trace runtime, behind LispMacroExpander.expandTrace and expandUntrace. An
		// entry of %traced-functions% is (key name reader wrapper . function): the symbol
		// the function namespace has the name under, the name as written, a closure
		// reading the name's function now (the expansion spells the name, so no table of
		// every function is asked), and the wrapper with what it calls. A name whose
		// function is not its entry's wrapper was written since (setf of symbol-function,
		// fmakunbound) and is called untraced; a definition form keeps the wrapper
		// (%trace-defined). A wrapper something still holds when its entry ends has nil
		// in
		// its own place and prints nothing. %trace-depth% is nil while a line is printed,
		// so what a print-object method calls adds no line to it.
		SOURCES.put(LispNames.TRACE_LIST_INTERNAL, """
				(defvar %traced-functions% nil)
				(defun %trace-list ()
				  (mapcar #'cadr %traced-functions%))
				""");
		SOURCES.put(LispNames.TRACE_REFUSE_INTERNAL, """
				(defun %trace-refuse (%tr-name %tr-operator)
				  (if %tr-operator
				      (warn "~S is a special operator, not tracing." %tr-name)
				      (warn "~S is not a valid function name, not tracing." %tr-name))
				  nil)
				""");
		SOURCES.put(LispNames.TRACE_ON_INTERNAL, """
				(defvar %traced-functions% nil)
				(defvar %trace-depth% 0)
				(defun %trace-on (%tr-name %tr-key %tr-reader)
				  (let ((%tr-entry (assoc %tr-key %traced-functions%))
				        (%tr-function (funcall %tr-reader)))
				    (cond
				      ((null %tr-function)
				       (warn "~S is undefined, not tracing." %tr-name)
				       nil)
				      (t
				       (when %tr-entry
				         (warn "~S is already TRACE'd, untracing it first." %tr-name)
				         (setq %tr-function (%trace-end %tr-entry)))
				       (let ((%tr-cell (cons nil %tr-function)))
				         (setf (car %tr-cell)
				               (lambda (&rest %tr-args)
				                 (let ((%tr-depth %trace-depth%) (%tr-values nil) (%tr-done nil))
				                   (cond
				                     ((and %tr-depth (car %tr-cell))
				                      (let ((%trace-depth% nil))
				                        (%trace-line %tr-depth (cons %tr-name %tr-args))
				                        (terpri *trace-output*)
				                        (unwind-protect
				                            (let ((%trace-depth% (+ %tr-depth 1)))
				                              (setq %tr-values
				                                    (multiple-value-list (apply (cdr %tr-cell) %tr-args)))
				                              (setq %tr-done t))
				                          (%trace-line %tr-depth %tr-name)
				                          (cond
				                            (%tr-done
				                             (write-string " returned" *trace-output*)
				                             (dolist (%tr-value %tr-values)
				                               (format *trace-output* " ~S" %tr-value)))
				                            (t (write-string " exited non-locally" *trace-output*)))
				                          (terpri *trace-output*)))
				                      (values-list %tr-values))
				                     (t (apply (cdr %tr-cell) %tr-args))))))
				         (%set-symbol-function %tr-key (car %tr-cell))
				         (setq %traced-functions%
				               (append %traced-functions% (list (list* %tr-key %tr-name %tr-reader %tr-cell))))
				         (list %tr-name))))))
				""");
		SOURCES.put(LispNames.TRACE_LINE_INTERNAL, """
				(defun %trace-line (%tr-depth %tr-datum)
				  (dotimes (%tr-column (* 2 (+ %tr-depth 1)))
				    (write-char #\\Space *trace-output*))
				  (format *trace-output* "~D: ~S" %tr-depth %tr-datum))
				""");
		SOURCES.put(LispNames.TRACE_END_INTERNAL, """
				(defvar %traced-functions% nil)
				(defun %trace-end (%tr-entry)
				  (let* ((%tr-function (funcall (caddr %tr-entry)))
				         (%tr-cell (cdddr %tr-entry))
				         (%tr-wrapper (car %tr-cell)))
				    (setq %traced-functions% (remove %tr-entry %traced-functions%))
				    (setf (car %tr-cell) nil)
				    (if (eq %tr-function %tr-wrapper)
				        (%set-symbol-function (car %tr-entry) (cdr %tr-cell))
				        %tr-function)))
				""");
		SOURCES.put(LispNames.TRACE_OFF_INTERNAL, """
				(defvar %traced-functions% nil)
				(defun %trace-off (%tr-name %tr-key %tr-defined)
				  (let ((%tr-entry (assoc %tr-key %traced-functions%)))
				    (when %tr-entry (%trace-end %tr-entry))
				    (cond
				      ((not %tr-defined) (warn "~S is undefined, not tracing." %tr-name))
				      ((not %tr-entry) (warn "Function is not TRACEd: ~S" %tr-name)))
				    t))
				""");
		SOURCES.put(LispNames.TRACE_OFF_ALL_INTERNAL, """
				(defvar %traced-functions% nil)
				(defun %trace-off-all ()
				  (dolist (%tr-entry %traced-functions% t)
				    (%trace-end %tr-entry)))
				""");
		SOURCES.put(LispNames.TRACE_DEFINED_INTERNAL, """
				(defvar %traced-functions% nil)
				(defun %trace-defined (%tr-key %tr-function)
				  (let ((%tr-entry (assoc %tr-key %traced-functions%)))
				    (if (and %tr-entry
				             (eq (funcall (caddr %tr-entry)) (cadddr %tr-entry)))
				        (setf (cdr (cdddr %tr-entry)) %tr-function)
				        (%set-symbol-function %tr-key %tr-function))))
				""");
	}

	/** Arrays and tables of a type known at run time, and streams. */
	private static void streamSources() {
		// A broadcast stream WITH components is a Gray output stream whose two write
		// generics loop the components (.kb/gray-streams.md): no runtime learns a new
		// stream kind, the dispatch that already exists carries it, and the four backends
		// therefore cannot drift -- and a component-LESS call is the same class over an
		// empty list, so the file queries answer for it (length 0, external-format
		// :default) instead of the discarding sink's. Reached only through
		// LispMacroExpander.expandMakeBroadcastStream.
		// %make-array-et: make-array whose :element-type is only known at RUN time.
		// Every backend but the interpreter decides an array's representation from the
		// literal designator at the call site, so a designator held in a variable has to
		// be turned back into a literal one -- which means spelling out the whole upgrade
		// space, all seven ArrayElementTypes codes. SEVEN: this comment said seven while
		// the cond spelled six from the day bfloat16 landed until 2026-09-05, so a
		// runtime designator naming that width degraded to a BOXED general array on
		// every backend but the interpreter -- and on wasm walked straight past the
		// refusal WasmArrayCompiler puts on the literal spelling for exactly that reason.
		// Count the arms against ArrayElementTypes, never against this
		// sentence. Doing that AT each call site costs
		// ~1.3 KB of wasm per site (measured; .kb/array-literals.md), and
		// array-operations alone has 21 of them, so the arms live here instead and every
		// site becomes one call. Each arm's literal spelling is what the backends'
		// recognizers read: it selects the packed representation where one exists and
		// carries the remembered element type and its zero fill where it degrades. The
		// unsupplied element is the arm's OWN zero, which is why %mae-given is a
		// parameter rather than a nil test at the call site.
		SOURCES.put(LispNames.MAKE_ARRAY_ET_INTERNAL,
				makeArrayElementTypeDispatch(LispNames.MAKE_ARRAY_ET_INTERNAL, "%mae", "", ""));
		// %make-array-et-fp: the same dispatch for a site that also spells :fill-pointer
		// or :adjustable. Those two are what force EVERY arm to the general
		// representation, so keeping them out of the helper above is what lets it pick a
		// packed one; here they ride along and the arms differ only in the element type
		// each general array remembers. Two sites in array-operations' similar-array,
		// one in the whole quicklisp cache besides.
		SOURCES.put(LispNames.MAKE_ARRAY_ET_FP_INTERNAL,
				makeArrayElementTypeDispatch(LispNames.MAKE_ARRAY_ET_FP_INTERNAL, "%maef", " %maef-fp %maef-adj",
						"\n                     :fill-pointer %maef-fp :adjustable %maef-adj"));
		// %sized-sequence: what a sequence operator of a computed result type builds,
		// checked against the length the type spells -- an integer after the head, or
		// after vector's element type, or in array's list of dimensions: an integer
		// there is a rank.
		SOURCES.put(LispNames.SIZED_SEQUENCE_INTERNAL, """
				(defun %sized-sequence (%ss-type %ss-seq)
				  (if (consp %ss-type)
				      (let ((%ss-size (car (cdr %ss-type))))
				        (if (integerp %ss-size)
				            nil
				            (let ((%ss-next (car (cdr (cdr %ss-type)))))
				              (setq %ss-size (if (consp %ss-next)
				                                 (car %ss-next)
				                                 (if (eq (car %ss-type) 'vector) %ss-next nil)))))
				        (if (if (integerp %ss-size) (eql %ss-size (length %ss-seq)) t)
				            nil
				            (%operand-type-error (length %ss-seq) nil (list 'eql %ss-size)))))
				  %ss-seq)
				""");
		// %make-hash-table-by-test: a compiled make-hash-table whose :test is computed
		// calls it (LispMacroExpander.lowerComputedTestMakeHashTable), and so does the
		// #'make-hash-table wrapper. A test is a symbol or one of the four function
		// objects, compared by identity; each arm's literal :test is what the backends
		// read the table's representation from, and what turns their equalp and
		// identity gates on.
		SOURCES.put(LispNames.MAKE_HASH_TABLE_BY_TEST_INTERNAL, """
				(defun %make-hash-table-by-test (%mhbt-test)
				  (cond ((or (eq %mhbt-test 'equalp) (eq %mhbt-test #'equalp)) (make-hash-table :test 'equalp))
				        ((or (eq %mhbt-test 'eql) (eq %mhbt-test #'eql)) (make-hash-table :test 'eql))
				        ((or (eq %mhbt-test 'eq) (eq %mhbt-test #'eq)) (make-hash-table :test 'eq))
				        (t (make-hash-table :test 'equal))))
				""");
		// %symbol-in-package: a compiled find-symbol / intern with a computed package
		// designator calls it (LispMacroExpander.computedPackageLookup) -- the
		// find-package guard and the package-error once, not at every site. The body IS
		// the inline lowering, printed, so the two cannot drift.
		SOURCES.put(LispNames.SYMBOL_IN_PACKAGE_INTERNAL,
				am.ik.rontolisp.macro.LispMacroExpander.symbolInPackageDefinition());
		// %function-name / %fdefinition / %fmakunbound: the compile paths' fdefinition,
		// fboundp, fmakunbound and (setf fdefinition) of a function name built at run
		// time, which may be a (setf place) list (compiler.RuntimeFunctionNames). The
		// expression compilers call them; the surface fact selects them.
		for (String helper : List.of(LispNames.FUNCTION_NAME_INTERNAL, LispNames.FDEFINITION_INTERNAL,
				LispNames.FMAKUNBOUND_INTERNAL)) {
			SOURCES.put(helper, am.ik.rontolisp.compiler.RuntimeFunctionNames.definition(helper));
		}
		// format to a string with a fill pointer (compiler.StreamOperandChecks): the
		// check of the destination, and the write after the rendering.
		SOURCES.put(LispNames.FORMAT_DESTINATION_INTERNAL, """
				(defun %format-destination (%fd-d)
				  (if (if (stringp %fd-d) (array-has-fill-pointer-p %fd-d) nil)
				      %fd-d
				      (%check-stream %fd-d (%unspelled-quote format) t)))
				""");
		SOURCES.put(LispNames.FORMAT_WRITE_INTERNAL, """
				(defun %format-write (%fw-d %fw-text %fw-fresh)
				  (cond ((null %fw-d) %fw-text)
				        ((stringp %fw-d)
				         (if (and %fw-fresh
				                  (> (length %fw-d) 0)
				                  (char/= (char %fw-d (- (length %fw-d) 1)) #\\Newline))
				             (vector-push-extend #\\Newline %fw-d))
				         (dotimes (%fw-i (length %fw-text))
				           (vector-push-extend (char %fw-text %fw-i) %fw-d)))
				        ((eq %fw-d t)
				         (if %fw-fresh (fresh-line))
				         (write-string %fw-text)
				         nil)
				        (t
				         (if %fw-fresh (fresh-line %fw-d))
				         (write-string %fw-text %fw-d)
				         nil)))
				""");
		SOURCES.put(LispNames.MAKE_BROADCAST_STREAM_INTERNAL, """
				(defclass %broadcast-stream (rontolisp:fundamental-character-output-stream)
				  ((components :initarg :components :reader %broadcast-stream-components)
				   (closed :initform nil)))
				(defmethod rontolisp:stream-write-char ((%bs-s %broadcast-stream) %bs-c)
				  (dolist (%bs-x (%broadcast-stream-components %bs-s))
				    (write-char %bs-c %bs-x))
				  %bs-c)
				(defmethod rontolisp:stream-write-string ((%bs-s %broadcast-stream) %bs-str
				                                         &optional (%bs-start 0) %bs-end)
				  (let ((%bs-part (subseq %bs-str %bs-start (or %bs-end (length %bs-str)))))
				    (dolist (%bs-x (%broadcast-stream-components %bs-s))
				      (write-string %bs-part %bs-x)))
				  %bs-str)
				(defmethod rontolisp:stream-write-byte ((%bs-s %broadcast-stream) %bs-b)
				  (dolist (%bs-x (%broadcast-stream-components %bs-s))
				    (write-byte %bs-b %bs-x))
				  %bs-b)
				(defmethod rontolisp:stream-fresh-line ((%bs-s %broadcast-stream))
				  (let ((%bs-cs (%broadcast-stream-components %bs-s)))
				    (if (if %bs-cs (fresh-line (car %bs-cs)) nil)
				        (progn
				          (dolist (%bs-x (cdr %bs-cs))
				            (terpri %bs-x))
				          t)
				        nil)))
				(defmethod rontolisp:stream-listen ((%bs-s %broadcast-stream))
				  nil)
				(defmethod rontolisp:stream-clear-input ((%bs-s %broadcast-stream))
				  nil)
				(defmethod rontolisp::%gray-element-type ((%bs-s %broadcast-stream))
				  (let ((%bs-cs (%broadcast-stream-components %bs-s)))
				    (if %bs-cs (stream-element-type (car (last %bs-cs))) t)))
				(defun %make-broadcast-stream (%mbs-components)
				  (dolist (%mbs-c %mbs-components)
				    (if (streamp %mbs-c)
				        (if (output-stream-p %mbs-c)
				            nil
				            (error 'type-error :datum %mbs-c :expected-type '(satisfies output-stream-p)))
				        (error 'type-error :datum %mbs-c :expected-type 'stream)))
				  (make-instance '%broadcast-stream :components %mbs-components))
				""");
		// make-two-way-stream: the composite-stream pattern one more time -- a Gray
		// stream subclassing BOTH character base classes, sreading from the input
		// component and writing to the output one. The methods use the BUILT-INS
		// (read-char / write-char / write-string) so a component that is a stream
		// HANDLE works, and the Gray rewrite that runs over the spliced prelude (the
		// .kb/gray-streams.md pass, which runs AFTER this one in CompileFrontend)
		// rewrites those call sites onto the dispatch helpers, so a component that is
		// itself a Gray instance dispatches too. :eof is the protocol's end-of-stream
		// answer, returned by the read built-in's eof-value.
		SOURCES.put(LispNames.MAKE_TWO_WAY_STREAM, """
				(defclass %two-way-stream
				  (rontolisp:fundamental-character-input-stream
				   rontolisp:fundamental-character-output-stream)
				  ((in :initarg :input :reader %two-way-input)
				   (out :initarg :output :reader %two-way-output)
				   (closed :initform nil)))
				(defmethod rontolisp:stream-read-char ((%tw %two-way-stream))
				  (read-char (%two-way-input %tw) nil :eof))
				(defmethod rontolisp:stream-write-char ((%tw %two-way-stream) %tw-c)
				  (write-char %tw-c (%two-way-output %tw))
				  %tw-c)
				(defmethod rontolisp:stream-write-string ((%tw %two-way-stream) %tw-str
				                                         &optional (%tw-start 0) %tw-end)
				  (write-string (subseq %tw-str %tw-start (or %tw-end (length %tw-str)))
				                (%two-way-output %tw))
				  %tw-str)
				(defmethod rontolisp:stream-fresh-line ((%tw %two-way-stream))
				  (fresh-line (%two-way-output %tw)))
				(defmethod rontolisp:stream-read-byte ((%tw %two-way-stream))
				  (read-byte (%two-way-input %tw) nil :eof))
				(defmethod rontolisp:stream-write-byte ((%tw %two-way-stream) %tw-b)
				  (write-byte %tw-b (%two-way-output %tw))
				  %tw-b)
				(defmethod rontolisp:stream-listen ((%tw %two-way-stream))
				  (if (%obj-ref %tw -1) t (listen (%two-way-input %tw))))
				(defmethod rontolisp:stream-clear-input ((%tw %two-way-stream))
				  (clear-input (%two-way-input %tw)))
				(defmethod rontolisp::%gray-element-type ((%tw %two-way-stream))
				  (stream-element-type (%two-way-input %tw)))
				(defun make-two-way-stream (input-stream output-stream)
				  (if (input-stream-p input-stream)
				      nil
				      (error 'type-error :datum input-stream :expected-type '(satisfies input-stream-p)))
				  (if (output-stream-p output-stream)
				      nil
				      (error 'type-error :datum output-stream :expected-type '(satisfies output-stream-p)))
				  (make-instance '%two-way-stream :input input-stream :output output-stream))
				""");
		// The two-way-stream accessors are their OWN prelude defuns (not part of the
		// constructor entry): each surface name must be a prelude entry key so it
		// resolves as a function value on the interpreter (every CL_FUNCTIONS name
		// must, BuiltinFunctionWrapperCatalogTest). The body references the reader
		// lazily, so it only needs the class defined at CALL time.
		SOURCES.put(LispNames.TWO_WAY_STREAM_INPUT_STREAM, """
				(defun two-way-stream-input-stream (%tw2wi-s)
				  (%two-way-input %tw2wi-s))
				""");
		SOURCES.put(LispNames.TWO_WAY_STREAM_OUTPUT_STREAM, """
				(defun two-way-stream-output-stream (%tw2wo-s)
				  (%two-way-output %tw2wo-s))
				""");
		// make-echo-stream: a two-way stream whose reads are also written to the output
		// component. Defined as its OWN Gray class (own in/out slots and readers) rather
		// than a subclass of %two-way-stream: each prelude entry loads standalone on the
		// interpreter (per-name), so an entry must not need another entry's defclass
		// already evaluated. The read method echoes.
		SOURCES.put(LispNames.MAKE_ECHO_STREAM, """
				(defclass %echo-stream
				  (rontolisp:fundamental-character-input-stream
				   rontolisp:fundamental-character-output-stream)
				  ((in :initarg :input :reader %echo-input)
				   (out :initarg :output :reader %echo-output)
				   (closed :initform nil)))
				(defmethod rontolisp:stream-read-char ((%es %echo-stream))
				  (let ((%es-c (read-char (%echo-input %es) nil :eof)))
				    (if (eq %es-c :eof)
				        :eof
				        (progn
				          (write-char %es-c (%echo-output %es))
				          %es-c))))
				(defmethod rontolisp:stream-write-char ((%es %echo-stream) %es-c)
				  (write-char %es-c (%echo-output %es))
				  %es-c)
				(defmethod rontolisp:stream-write-string ((%es %echo-stream) %es-str
				                                         &optional (%es-start 0) %es-end)
				  (write-string (subseq %es-str %es-start (or %es-end (length %es-str)))
				                (%echo-output %es))
				  %es-str)
				(defmethod rontolisp:stream-fresh-line ((%es %echo-stream))
				  (fresh-line (%echo-output %es)))
				(defmethod rontolisp:stream-read-byte ((%es %echo-stream))
				  (let ((%es-b (read-byte (%echo-input %es) nil :eof)))
				    (if (eq %es-b :eof)
				        :eof
				        (progn
				          (write-byte %es-b (%echo-output %es))
				          %es-b))))
				(defmethod rontolisp:stream-write-byte ((%es %echo-stream) %es-b)
				  (write-byte %es-b (%echo-output %es))
				  %es-b)
				(defmethod rontolisp:stream-listen ((%es %echo-stream))
				  (if (%obj-ref %es -1) t (listen (%echo-input %es))))
				(defmethod rontolisp:stream-clear-input ((%es %echo-stream))
				  (clear-input (%echo-input %es)))
				(defmethod rontolisp::%gray-element-type ((%es %echo-stream))
				  (stream-element-type (%echo-input %es)))
				(defmethod rontolisp:stream-peek-char ((%es %echo-stream))
				  ;; Only what is READ echoes: a peek looks at the input component
				  ;; without writing, so the output stream's position does not move.
				  (peek-char nil (%echo-input %es) nil :eof))
				(defun make-echo-stream (input-stream output-stream)
				  (if (input-stream-p input-stream)
				      nil
				      (error 'type-error :datum input-stream :expected-type '(satisfies input-stream-p)))
				  (if (output-stream-p output-stream)
				      nil
				      (error 'type-error :datum output-stream :expected-type '(satisfies output-stream-p)))
				  (make-instance '%echo-stream :input input-stream :output output-stream))
				""");
		SOURCES.put(LispNames.ECHO_STREAM_INPUT_STREAM, """
				(defun echo-stream-input-stream (%es2i-s)
				  (%echo-input %es2i-s))
				""");
		SOURCES.put(LispNames.ECHO_STREAM_OUTPUT_STREAM, """
				(defun echo-stream-output-stream (%es2o-s)
				  (%echo-output %es2o-s))
				""");
		// make-concatenated-stream: a character input stream over the first component not
		// at its end; a read or a listen that finds one there drops it, so
		// concatenated-stream-streams answers those left. Like make-two-way-stream and
		// make-echo-stream, the constructor refuses a component of the wrong DIRECTION
		// with a type-error -- which the direction predicates can tell only since they
		// answer the real direction (.kb/read-load-streams.md, "String streams").
		SOURCES.put(LispNames.MAKE_CONCATENATED_STREAM, """
				(defclass %concatenated-stream (rontolisp:fundamental-character-input-stream)
				  ((streams :initarg :streams :reader %concatenated-stream-streams)
				   (closed :initform nil)))
				(defmethod rontolisp:stream-read-char ((%cs %concatenated-stream))
				  (let ((%cs-st (%concatenated-stream-streams %cs)))
				    (if (null %cs-st)
				        :eof
				        (let ((%cs-x (read-char (car %cs-st) nil :eof)))
				          (if (eq %cs-x :eof)
				              (progn
				                (%obj-set %cs 0 (cdr %cs-st))
				                (rontolisp:stream-read-char %cs))
				              %cs-x)))))
				(defmethod rontolisp:stream-read-byte ((%cs %concatenated-stream))
				  (let ((%cs-st (%concatenated-stream-streams %cs)))
				    (if (null %cs-st)
				        :eof
				        (let ((%cs-x (read-byte (car %cs-st) nil :eof)))
				          (if (eq %cs-x :eof)
				              (progn
				                (%obj-set %cs 0 (cdr %cs-st))
				                (rontolisp:stream-read-byte %cs))
				              %cs-x)))))
				(defmethod rontolisp:stream-listen ((%cs %concatenated-stream))
				  (let ((%cs-st (%concatenated-stream-streams %cs)))
				    (cond ((%obj-ref %cs -1) t)
				          ((null %cs-st) nil)
				          ((listen (car %cs-st)) t)
				          ((eq (read-char-no-hang (car %cs-st) nil :eof) :eof)
				           (%obj-set %cs 0 (cdr %cs-st))
				           (rontolisp:stream-listen %cs)))))
				(defmethod rontolisp:stream-clear-input ((%cs %concatenated-stream))
				  (let ((%cs-st (%concatenated-stream-streams %cs)))
				    (if %cs-st (clear-input (car %cs-st)) nil)))
				(defmethod rontolisp::%gray-element-type ((%cs %concatenated-stream))
				  (let ((%cs-st (%concatenated-stream-streams %cs)))
				    (if %cs-st (stream-element-type (car %cs-st)) nil)))
				(defun make-concatenated-stream (&rest %mcs-streams)
				  (dolist (%mcs-s %mcs-streams)
				    (if (input-stream-p %mcs-s)
				        nil
				        (error 'type-error :datum %mcs-s :expected-type '(satisfies input-stream-p))))
				  (make-instance '%concatenated-stream :streams %mcs-streams))
				""");
		SOURCES.put(LispNames.CONCATENATED_STREAM_STREAMS, """
				(defun concatenated-stream-streams (%css-s)
				  (%concatenated-stream-streams %css-s))
				""");
		SOURCES.put(LispNames.BROADCAST_STREAM_STREAMS, """
				(defun broadcast-stream-streams (%bss-s)
				  (%broadcast-stream-components %bss-s))
				""");
		// %make-text-pull-stream: a character input stream whose text the function PULL
		// answers a piece at a time -- a string, or nil once there is no more -- asked
		// for the next piece only when a read needs a character the pieces so far do not
		// hold, so a line, a character or a datum is answered as soon as its text has
		// arrived: a reader over a fetched reply's body is one (clojure.lisp, the reply
		// reader). A Gray stream of the composite streams' kind, so every read built-in
		// reaches it on every backend. A line ends at LF, one CR before it (or before the
		// end) dropped, the read-line rule of every other stream here. It owns its
		// pushback: unread-char steps back over the character the last read answered,
		// which is still in hand. %text-pull-stream-close closes it once, running
		// RELEASE (a function, or nil); a Gray stream has no close method of its own
		// (gray.lisp: close is ownable program-wide), so a reader built on it closes it
		// through that function, and asks %text-pull-stream-closed-p, since open-stream-p
		// answers true for every Gray stream.
		SOURCES.put(LispNames.MAKE_TEXT_PULL_STREAM_INTERNAL, """
				(defclass rontolisp::%text-pull-stream (rontolisp:fundamental-character-input-stream)
				  ((rontolisp::pull :initarg :pull :reader rontolisp::%text-pull-pull)
				   (rontolisp::release :initarg :release :reader rontolisp::%text-pull-release)
				   (rontolisp::text :initform "" :accessor rontolisp::%text-pull-text)
				   (rontolisp::index :initform 0 :accessor rontolisp::%text-pull-index)
				   (rontolisp::ended :initform nil :accessor rontolisp::%text-pull-ended)
				   (rontolisp::closed :initform nil :accessor rontolisp::%text-pull-closed)))
				(defun rontolisp::%text-pull-stream-fill (s)
				  ;; Whether a character is in hand, pulling pieces until one is or PULL
				  ;; answers nil.
				  (loop
				    (if (< (rontolisp::%text-pull-index s) (length (rontolisp::%text-pull-text s)))
				        (return t))
				    (if (rontolisp::%text-pull-ended s) (return nil))
				    (let ((piece (funcall (rontolisp::%text-pull-pull s))))
				      (if (null piece)
				          (setf (rontolisp::%text-pull-ended s) t)
				          (progn
				            (setf (rontolisp::%text-pull-text s) piece)
				            (setf (rontolisp::%text-pull-index s) 0))))))
				(defmethod rontolisp:stream-read-char ((s rontolisp::%text-pull-stream))
				  (if (rontolisp::%text-pull-stream-fill s)
				      (let ((i (rontolisp::%text-pull-index s)))
				        (setf (rontolisp::%text-pull-index s) (+ i 1))
				        (char (rontolisp::%text-pull-text s) i))
				      :eof))
				(defmethod rontolisp:stream-unread-char ((s rontolisp::%text-pull-stream) c)
				  (declare (ignore c))
				  (if (> (rontolisp::%text-pull-index s) 0)
				      (setf (rontolisp::%text-pull-index s) (- (rontolisp::%text-pull-index s) 1)))
				  nil)
				(defmethod rontolisp:stream-peek-char ((s rontolisp::%text-pull-stream))
				  (if (rontolisp::%text-pull-stream-fill s)
				      (char (rontolisp::%text-pull-text s) (rontolisp::%text-pull-index s))
				      :eof))
				(defmethod rontolisp:stream-listen ((s rontolisp::%text-pull-stream))
				  (< (rontolisp::%text-pull-index s) (length (rontolisp::%text-pull-text s))))
				(defmethod rontolisp:stream-read-line ((s rontolisp::%text-pull-stream))
				  (if (rontolisp::%text-pull-stream-fill s)
				      (let ((pieces nil) (missing nil))
				        (loop
				          (let* ((text (rontolisp::%text-pull-text s))
				                 (i (rontolisp::%text-pull-index s))
				                 (nl (position #\\Newline text :start i)))
				            (if nl
				                (progn
				                  (setq pieces (cons (subseq text i nl) pieces))
				                  (setf (rontolisp::%text-pull-index s) (+ nl 1))
				                  (return nil))
				                (progn
				                  (setq pieces (cons (subseq text i) pieces))
				                  (setf (rontolisp::%text-pull-index s) (length text))
				                  (if (not (rontolisp::%text-pull-stream-fill s))
				                      (progn
				                        (setq missing t)
				                        (return nil)))))))
				        (%quiet-values (rontolisp::%text-pull-line pieces) missing))
				      :eof))
				(defun rontolisp::%text-pull-line (pieces)
				  ;; The line the pieces (newest first) spell, one CR at its end dropped.
				  (let ((line (if (null (cdr pieces))
				                  (car pieces)
				                  (let ((out (make-string-output-stream)))
				                    (dolist (p (reverse pieces)) (write-string p out))
				                    (get-output-stream-string out)))))
				    (if (and (> (length line) 0) (char= (char line (- (length line) 1)) #\\Return))
				        (subseq line 0 (- (length line) 1))
				        line)))
				(defun rontolisp::%text-pull-stream-rest (s)
				  ;; Every character left, one string: the text in hand and every piece after
				  ;; it.
				  (let ((out (make-string-output-stream)))
				    (loop
				      (if (not (rontolisp::%text-pull-stream-fill s)) (return nil))
				      (let ((text (rontolisp::%text-pull-text s)))
				        (write-string text out :start (rontolisp::%text-pull-index s))
				        (setf (rontolisp::%text-pull-index s) (length text))))
				    (get-output-stream-string out)))
				(defun rontolisp::%text-pull-stream-close (s)
				  (if (not (rontolisp::%text-pull-closed s))
				      (let ((release (rontolisp::%text-pull-release s)))
				        (setf (rontolisp::%text-pull-closed s) t)
				        (setf (rontolisp::%text-pull-ended s) t)
				        (setf (rontolisp::%text-pull-text s) "")
				        (setf (rontolisp::%text-pull-index s) 0)
				        (if release (funcall release))))
				  nil)
				(defun rontolisp::%text-pull-stream-closed-p (s)
				  (rontolisp::%text-pull-closed s))
				(defun rontolisp::%make-text-pull-stream (pull release)
				  (make-instance 'rontolisp::%text-pull-stream :pull pull :release release))
				""");
		// clear-input: the read-side twin of clear-output. Nothing on any backend
		// buffers input a program could throw away, so the operation validates its
		// stream DESIGNATOR (nil and t are the standard input stream) and answers nil. A
		// program using the Gray protocol gets gray.lisp's definition in place of this
		// one.
		SOURCES.put(LispNames.CLEAR_INPUT, """
				(defun clear-input (&optional %ci-s)
				  (%check-stream (or %ci-s *standard-input*) 'clear-input t)
				  nil)
				""");
		// interactive-stream-p: whether a process standard stream is a terminal, asked of
		// the host through %terminal-p. t is the terminal *terminal-io* names, standard
		// input and output together; a standard stream value names its descriptor (slot
		// 0 of :standard, the descriptor itself for Clojure's *out* / *in*); a synonym
		// stream answers for the stream its variable holds (slot 1 reads it). A string,
		// file or composite stream is no terminal, and a non-stream is a type-error.
		SOURCES.put(LispNames.INTERACTIVE_STREAM_P, """
				(defun interactive-stream-p (%isp-s)
				  (cond ((eq %isp-s t) (and (%terminal-p 0) (%terminal-p 1)))
				        ((%obj-is %isp-s '%STREAM)
				         (let ((%isp-k (%obj-ref %isp-s 1)))
				           (cond ((equal %isp-k :standard) (%terminal-p (%obj-ref %isp-s 0)))
				                 ((equal %isp-k :standard-output) (%terminal-p 1))
				                 ((equal %isp-k :standard-input) (%terminal-p 0)))))
				        ((%obj-is %isp-s '%SYNONYM-STREAM)
				         (interactive-stream-p (funcall (the rontolisp::%function (%obj-ref %isp-s 1)))))
				        ((streamp %isp-s) nil)
				        (t (error 'type-error :datum %isp-s :expected-type 'stream))))
				""");
		// stream-external-format: UTF-8 is the one format the reader and every writer
		// use, on every backend, so there is nothing to select and nothing to remember --
		// except a broadcast stream, which answers its last component (or :default with
		// none), the same last-component rule its file queries follow.
		SOURCES.put(LispNames.STREAM_EXTERNAL_FORMAT, """
				(defun stream-external-format (%sef-s)
				  ;; A broadcast stream answers its last component (or :default with
				  ;; none). Slot 0 directly: these defuns travel without the broadcast
				  ;; class entry, so the reader may not be defined where they run.
				  (if (%obj-is %sef-s '|%class-%BROADCAST-STREAM|)
				      (let ((%sef-cs (%obj-ref %sef-s 0)))
				        (if %sef-cs
				            (stream-external-format (car (last %sef-cs)))
				            :default))
				      (if (streamp %sef-s)
				          :utf-8
				          (error 'type-error :datum %sef-s :expected-type 'stream))))
				""");
		// %check-file-stream: file-length's check of its stream, for a program that makes
		// none but files' and the process's own (VALUES_SOURCES has the other).
		SOURCES.put(LispNames.CHECK_FILE_STREAM_INTERNAL, """
				(defun %check-file-stream (%cfs-s)
				  (if (%obj-is %cfs-s '%STREAM)
				      %cfs-s
				      (%operand-type-error %cfs-s (%unspelled-quote file-length) '%file-length-stream)))
				""");
		// file-string-length: how far writing the object would move file-position --
		// the UTF-8 byte length, since that is what every backend writes. A character
		// counts as the one-character string it is. A broadcast stream answers its last
		// component (or 1 with none).
		SOURCES.put(LispNames.FILE_STRING_LENGTH, """
				(defun file-string-length (%fsl-s %fsl-obj)
				  ;; Slot 0 directly (see stream-external-format above).
				  (if (%obj-is %fsl-s '|%class-%BROADCAST-STREAM|)
				      (let ((%fsl-cs (%obj-ref %fsl-s 0)))
				        (if %fsl-cs
				            (file-string-length (car (last %fsl-cs)) %fsl-obj)
				            1))
				      (let ((%fsl-str (if (characterp %fsl-obj) (%string %fsl-obj) %fsl-obj))
				            (%fsl-n 0))
				        (if (streamp %fsl-s)
				            nil
				            (error 'type-error :datum %fsl-s :expected-type 'stream))
				        (dotimes (%fsl-i (length %fsl-str) %fsl-n)
				          (let ((%fsl-c (char-code (char %fsl-str %fsl-i))))
				            (setq %fsl-n
				                  (+ %fsl-n
				                     (cond ((< %fsl-c 128) 1)
				                           ((< %fsl-c 2048) 2)
				                           ((< %fsl-c 65536) 3)
				                           (t 4)))))))))
				""");
		// %stream-target: the ONE resolution of a stream DESIGNATOR down to the raw
		// handle the I/O primitives act on. Two things are resolved, in this order.
		// A synonym stream is a value (LispLayout.SYNONYM_STREAM) whose reserved cell
		// holds a zero-argument closure reading the variable it names, so calling it
		// answers that variable's value AS OF NOW -- the per-operation forwarding CL
		// prescribes -- and the recursion carries a synonym over a synonym. An OPEN
		// stream is a value too (LispLayout.STREAM), and its slot 0 IS the handle.
		// Reached from both compile-path seams (Jvm/Wasm streamArg, via
		// StreamDesignators.throughStream) and from every gray.lisp dispatch helper,
		// which must resolve BEFORE its %obj-p test or a stream value -- synonym or open
		// -- would take the CLOS arm.
		SOURCES.put(LispNames.STREAM_TARGET, """
				(defun %stream-target (%st-s)
				  (if (%obj-is %st-s '%SYNONYM-STREAM)
				      (%stream-target (funcall (the rontolisp::%function (%obj-ref %st-s 1))))
				      (if (%obj-is %st-s '%STREAM)
				          (%obj-ref %st-s 0)
				          %st-s)))
				""");
		// The compile paths' element-type registry (.kb/read-load-streams.md, "Element
		// types wider and narrower than one octet"). A backend's file descriptor moves
		// octets whatever the element type, so the TYPE rides beside the stream: every
		// literal binary open leaf is wrapped in %file-stream-register, keyed by the
		// HANDLE -- the Gray byte dispatchers hand the built-ins a resolved handle,
		// not the stream value -- and every close forgets its entry
		// (%file-stream-forget), so a WASM descriptor reused after close never
		// inherits one. An entry is
		// (octets signed spec). The backends call these only
		// when the entry is spliced (ctx.functions), and selection keys on the SURFACE
		// fact (referencedBySurfaceForm), because the calls are synthesized inside the
		// expression compilers. Each helper is its own entry (the pruner roots entries
		// by name), and the two that touch the table carry their own copy of its defvar
		// -- defvar assigns only when unbound, the %symbol-plists precedent.
		SOURCES.put(LispNames.FILE_STREAM_ENTRY_INTERNAL, """
				(defvar %file-stream-types (make-hash-table :test 'equal))
				(defun %file-stream-entry (%fse-s)
				  (gethash (%stream-target %fse-s) %file-stream-types))
				""");
		SOURCES.put(LispNames.FILE_STREAM_REGISTER_INTERNAL, """
				(defvar %file-stream-types (make-hash-table :test 'equal))
				(defun %file-stream-register (%fsr-s %fsr-n %fsr-signed %fsr-spec)
				  (setf (gethash (%obj-ref %fsr-s 0) %file-stream-types) (list %fsr-n %fsr-signed %fsr-spec))
				  %fsr-s)
				""");
		// Closing a SYNONYM closes the synonym, not its target, so only an open stream
		// value (or a raw handle, which the Gray close dispatcher can pass) forgets.
		SOURCES.put(LispNames.FILE_STREAM_FORGET_INTERNAL, """
				(defvar %file-stream-types (make-hash-table :test 'equal))
				(defun %file-stream-forget (%fsf-s)
				  (if (%obj-is %fsf-s '%STREAM)
				      (remhash (%obj-ref %fsf-s 0) %file-stream-types)
				      (if (integerp %fsf-s) (remhash %fsf-s %file-stream-types) nil)))
				""");
		// Whether read-sequence / write-sequence move CHARACTERS through a buffer that is
		// not a string: the STREAM picks the element, and a string stream is a character
		// stream (.kb/read-load-streams.md, "The stream picks the element"). ONE defun
		// every site calls, rather than the kind test inline at each: inline it cost
		// ~400 B of wasm and ~1 KB of JVM bytecode per site.
		SOURCES.put(LispNames.CHARACTER_STREAM_P_INTERNAL, """
				(defun %character-stream-p (%csp-s)
				  (if (%obj-is %csp-s '%STREAM)
				      (let ((%csp-k (%obj-ref %csp-s 1)))
				        (if (equal %csp-k :string-input) t (equal %csp-k :string-output)))
				      nil))
				""");
		// The read-sequence / write-sequence argument check: a dotted-list
		// buffer, a negative, non-integer or symbolic bound, and a range outside the
		// buffer are type-errors. ONE defun every site calls, not an inline test: the
		// inline check cost ~8 KB of wasm per site, the defun call ~0.2 KB -- the
		// %character-stream-p shape, for the same per-site reason. The
		// signals carry static messages (a runtime datum in the message pulled the
		// ~s printer, +17 KB of wasm); the datum and expected type ride the instance.
		// A quantized-matrix buffer is neither stringp nor arrayp, so without its own
		// arm it would fall into list-length and spuriously fail: its transfers move
		// block BYTES (:start/:end count bytes, .kb/quantized-matrix.md) and no
		// Lisp-level reader measures them, so its length is nil -- like a circular
		// list's, the range check stays the transfer arm's while the bound types
		// still check here.
		SOURCES.put(LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL, """
				(defun %check-sequence-bounds (%csq-seq %csq-start %csq-end)
				  (let ((%csq-len (if (rontolisp:quantized-matrix-p %csq-seq)
				                      nil
				                      (if (vectorp %csq-seq)
				                          (length %csq-seq)
				                          (if (arrayp %csq-seq)
				                              (array-total-size %csq-seq)
				                              (list-length %csq-seq))))))
				    (if (or (not (integerp %csq-start)) (< %csq-start 0))
				        (error 'type-error :datum %csq-start :expected-type '(integer 0 *)
				               :format-control "Invalid sequence bound.")
				        (if (and %csq-end (or (not (integerp %csq-end)) (< %csq-end 0)))
				            (error 'type-error :datum %csq-end :expected-type '(integer 0 *)
				                   :format-control "Invalid sequence bound.")
				            (if (and %csq-len (or (> %csq-start %csq-len)
				                                  (and %csq-end (or (> %csq-end %csq-len)
				                                                     (< %csq-end %csq-start)))))
				                (error 'type-error
				                       :datum (if (and %csq-end (> %csq-end %csq-len)) %csq-end %csq-start)
				                       :expected-type '(integer 0 *)
				                       :format-control "Sequence bounds out of range.")
				                nil)))))
				""");
		// A COMPUTED element type's registry write: the octet stream an open dispatch
		// opened takes the entry %open-element-entry classified (a stream value or the
		// raw
		// handle, as %file-stream-entry reads either).
		SOURCES.put(LispNames.FILE_STREAM_RETYPE_INTERNAL, """
				(defvar %file-stream-types (make-hash-table :test 'equal))
				(defun %file-stream-retype (%fsrt-s %fsrt-e)
				  (if %fsrt-s (setf (gethash (%stream-target %fsrt-s) %file-stream-types) %fsrt-e) nil)
				  %fsrt-s)
				""");
		// The run-time twin of macro/StreamElementType.of over IntegerTypeRange.covering:
		// :character, a registry entry (octets signed spec), or nil for a type no stream
		// carries. An interval is (lo . hi), nil unbounded on that side; :bad is a
		// malformed specifier. The interpreter's open classifies with the Java rule, so
		// the two read one table (.kb/read-load-streams.md, "Element types wider and
		// narrower than one octet").
		SOURCES.put(LispNames.INTEGER_TYPE_RANGE_INTERNAL,
				"""
						(defun %integer-type-range (%itr-s %itr-or)
						  (if (symbolp %itr-s)
						      (cond ((eq %itr-s 'bit) (cons 0 1))
						            ((eq %itr-s 'fixnum) (cons (- (ash 1 62)) (- (ash 1 62) 1)))
						            ((eq %itr-s 'unsigned-byte) (cons 0 nil))
						            ((or (eq %itr-s 'signed-byte) (eq %itr-s 'integer)) (cons nil nil))
						            (t nil))
						      (if (and (consp %itr-s) (symbolp (car %itr-s)) (listp (cdr %itr-s)))
						          (let ((%itr-h (car %itr-s))
						                (%itr-a (cdr %itr-s))
						                (%itr-r nil))
						            (cond ((and %itr-or (eq %itr-h 'or))
						                   (setq %itr-r (cons 1 0))
						                   (dolist (%itr-b %itr-a %itr-r)
						                     (let ((%itr-x (%integer-type-range %itr-b t)))
						                       (if (null %itr-x)
						                           (return nil)
						                           (if (and (car %itr-x) (cdr %itr-x) (> (car %itr-x) (cdr %itr-x)))
						                               nil
						                               (if (and (car %itr-r) (cdr %itr-r) (> (car %itr-r) (cdr %itr-r)))
						                                   (setq %itr-r %itr-x)
						                                   (setq %itr-r
						                                         (cons (if (and (car %itr-r) (car %itr-x)) (min (car %itr-r) (car %itr-x)) nil)
						                                               (if (and (cdr %itr-r) (cdr %itr-x)) (max (cdr %itr-r) (cdr %itr-x)) nil)))))))))
						                  ((eq %itr-h 'and)
						                   (dolist (%itr-b %itr-a %itr-r)
						                     (let ((%itr-x (%integer-type-range %itr-b nil)))
						                       (if (null %itr-x)
						                           (return nil)
						                           (setq %itr-r
						                                 (if (null %itr-r)
						                                     %itr-x
						                                     (cons (if (null (car %itr-r)) (car %itr-x)
						                                               (if (null (car %itr-x)) (car %itr-r) (max (car %itr-r) (car %itr-x))))
						                                           (if (null (cdr %itr-r)) (cdr %itr-x)
						                                               (if (null (cdr %itr-x)) (cdr %itr-r) (min (cdr %itr-r) (cdr %itr-x)))))))))))
						                  ((or (eq %itr-h 'unsigned-byte) (eq %itr-h 'signed-byte))
						                   (if (or (null %itr-a) (and (eq (car %itr-a) '*) (null (cdr %itr-a))))
						                       (%integer-type-range %itr-h nil)
						                       (let ((%itr-n (car %itr-a)))
						                         (if (and (integerp %itr-n) (null (cdr %itr-a)) (> %itr-n 0) (< %itr-n 2147483648))
						                             (if (eq %itr-h 'unsigned-byte)
						                                 (cons 0 (- (ash 1 %itr-n) 1))
						                                 (cons (- (ash 1 (- %itr-n 1))) (- (ash 1 (- %itr-n 1)) 1)))
						                             nil))))
						                  ((eq %itr-h 'mod)
						                   (if (and (integerp (car %itr-a)) (null (cdr %itr-a)) (> (car %itr-a) 0))
						                       (cons 0 (- (car %itr-a) 1))
						                       nil))
						                  ((eq %itr-h 'integer)
						                   (let ((%itr-lo (if %itr-a (%integer-type-bound (car %itr-a) 1) nil))
						                         (%itr-hi (if (cdr %itr-a) (%integer-type-bound (car (cdr %itr-a)) -1) nil)))
						                     (if (or (cdr (cdr %itr-a)) (eq %itr-lo :bad) (eq %itr-hi :bad))
						                         nil
						                         (cons %itr-lo %itr-hi))))
						                  (t nil)))
						          nil)))
						(defun %integer-type-bound (%itb-v %itb-step)
						  (cond ((eq %itb-v '*) nil)
						        ((integerp %itb-v) %itb-v)
						        ((and (consp %itb-v) (integerp (car %itb-v)) (null (cdr %itb-v))) (+ (car %itb-v) %itb-step))
						        (t :bad)))
						""");
		SOURCES.put(LispNames.OPEN_ELEMENT_ENTRY_INTERNAL,
				"""
						(defun %open-element-entry (%oee-s)
						  (cond ((or (eq %oee-s 'character) (eq %oee-s 'base-char) (eq %oee-s :default)) :character)
						        ((or (eq %oee-s 'unsigned-byte) (equal %oee-s '(unsigned-byte)) (equal %oee-s '(unsigned-byte *)))
						         (list 1 nil '(unsigned-byte 8)))
						        ((or (eq %oee-s 'signed-byte) (equal %oee-s '(signed-byte)) (equal %oee-s '(signed-byte *)))
						         (list 1 t '(signed-byte 8)))
						        (t (let ((%oee-r (%integer-type-range %oee-s t)))
						             (if (and %oee-r (car %oee-r) (cdr %oee-r) (<= (car %oee-r) (cdr %oee-r)))
						                 (let* ((%oee-signed (< (car %oee-r) 0))
						                        (%oee-bits (if %oee-signed
						                                       (+ (max (integer-length (car %oee-r)) (integer-length (cdr %oee-r))) 1)
						                                       (max 1 (integer-length (cdr %oee-r)))))
						                        (%oee-n (cond ((<= %oee-bits 8) 1) ((<= %oee-bits 16) 2) ((<= %oee-bits 32) 4)
						                                      ((<= %oee-bits 64) 8) (t (ash (+ %oee-bits 7) -3)))))
						                   (list %oee-n %oee-signed (list (if %oee-signed 'signed-byte 'unsigned-byte) (* 8 %oee-n))))
						                 nil)))))
						""");
		SOURCES.put(LispNames.FILE_STREAM_ELEMENT_TYPE_INTERNAL, """
				(defun %file-stream-element-type (%fset-s)
				  (let ((%fset-e (%file-stream-entry %fset-s)))
				    (if %fset-e (car (cdr (cdr %fset-e))) 'character)))
				""");
		// The WIDE element: more than one octet, or a signed one. The backends lower
		// read-byte / write-byte onto these, and file-length / file-position through the
		// two scaling helpers, only when these entries are spliced -- a program that
		// opens no wide stream keeps every byte it had. An element is little-endian,
		// two's complement when signed, composed from the backend's one-octet primitive
		// (%read-octet / %write-octet, the unlowered read-byte / write-byte).
		SOURCES.put(LispNames.WIDE_WIDTH_INTERNAL, """
				(defun %wide-width (%ww-s)
				  (let ((%ww-e (%file-stream-entry %ww-s)))
				    (if %ww-e (if (or (> (car %ww-e) 1) (car (cdr %ww-e))) %ww-e nil) nil)))
				""");
		SOURCES.put(LispNames.WIDE_READ_BYTE_INTERNAL, """
				(defun %wide-read-byte (%wrb-s %wrb-errp %wrb-v)
				  (let* ((%wrb-st (if %wrb-s %wrb-s *standard-input*))
				         (%wrb-e (%wide-width %wrb-st))
				         (%wrb-n (if %wrb-e (car %wrb-e) 1))
				         (%wrb-acc 0)
				         (%wrb-i 0)
				         (%wrb-b 0))
				    (while (if %wrb-b (< %wrb-i %wrb-n) nil)
				      (setq %wrb-b (%read-octet %wrb-st nil nil))
				      (if %wrb-b
				          (progn (setq %wrb-acc (logior %wrb-acc (ash %wrb-b (* 8 %wrb-i))))
				                 (setq %wrb-i (+ %wrb-i 1)))
				          nil))
				    (if (< %wrb-i %wrb-n)
				        (if %wrb-errp (error 'end-of-file :stream %wrb-st) %wrb-v)
				        (if (if %wrb-e (if (car (cdr %wrb-e)) (logbitp (- (* 8 %wrb-n) 1) %wrb-acc) nil) nil)
				            (- %wrb-acc (ash 1 (* 8 %wrb-n)))
				            %wrb-acc))))
				""");
		SOURCES.put(LispNames.WIDE_WRITE_BYTE_INTERNAL, """
				(defun %wide-write-byte (%wwb-i %wwb-s)
				  (let ((%wwb-e (%wide-width %wwb-s)))
				    (if (null %wwb-e)
				        (%write-octet %wwb-i %wwb-s)
				        (let* ((%wwb-n (car %wwb-e))
				               (%wwb-bits (* 8 %wwb-n))
				               (%wwb-signed (car (cdr %wwb-e)))
				               (%wwb-lo (if %wwb-signed (- (ash 1 (- %wwb-bits 1))) 0))
				               (%wwb-hi (- (if %wwb-signed (ash 1 (- %wwb-bits 1)) (ash 1 %wwb-bits)) 1))
				               (%wwb-k 0))
				          (if (if (integerp %wwb-i) (if (>= %wwb-i %wwb-lo) (<= %wwb-i %wwb-hi) nil) nil)
				              (let ((%wwb-u (if (< %wwb-i 0) (+ %wwb-i (ash 1 %wwb-bits)) %wwb-i)))
				                (while (< %wwb-k %wwb-n)
				                  (%write-octet (logand (ash %wwb-u (- (* 8 %wwb-k))) 255) %wwb-s)
				                  (setq %wwb-k (+ %wwb-k 1)))
				                %wwb-i)
				              (error "WRITE-BYTE expects an integer between ~a and ~a" %wwb-lo %wwb-hi))))))
				""");
		SOURCES.put(LispNames.WIDE_ELEMENTS_INTERNAL, """
				(defun %wide-elements (%we-s %we-n)
				  (let ((%we-e (%wide-width %we-s)))
				    (if (if %we-e (integerp %we-n) nil) (values (floor %we-n (car %we-e))) %we-n)))
				""");
		SOURCES.put(LispNames.WIDE_POSITION_OCTETS_INTERNAL, """
				(defun %wide-position-octets (%wpo-s %wpo-p)
				  (let ((%wpo-e (%wide-width %wpo-s)))
				    (if (if %wpo-e (integerp %wpo-p) nil) (* %wpo-p (car %wpo-e)) %wpo-p)))
				""");
		SOURCES.put(LispNames.SYNONYM_STREAM_SYMBOL, """
				(defun synonym-stream-symbol (%sss-s)
				  (if (%obj-is %sss-s '%SYNONYM-STREAM)
				      (%obj-ref %sss-s 0)
				      (error "SYNONYM-STREAM-SYMBOL: not a synonym stream: ~S" %sss-s)))
				""");
		SOURCES.put(LispNames.CONSTANTLY, """
				(defun constantly (%ct-value)
				  (lambda (&rest %ct-args) %ct-value))
				""");
	}

	/** Packages. */
	private static void packageSources() {
		// package-name: a "package" is its canonical upcased name as a keyword
		// (.kb/symbol-runtime-api.md), so the name string is that keyword's string;
		// resolving through find-package first honors designators and nicknames, and
		// an unknown designator signals like CL's package-error. dbi's
		// connection-driver-type is the driving consumer. The standard names the two
		// standard packages COMMON-LISP and COMMON-LISP-USER (CLHS 11.1.2), whatever
		// the keyword spells.
		SOURCES.put(LispNames.PACKAGE_NAME, """
				(defun package-name (%pn-pkg)
				  (let ((%pn-s (%string (or (find-package %pn-pkg)
				                           (%no-such-package "PACKAGE-NAME" %pn-pkg)))))
				    (cond ((string= %pn-s "CL") "COMMON-LISP")
				          ((string= %pn-s "CL-USER") "COMMON-LISP-USER")
				          (t %pn-s))))
				""");
		// package-shadowing-symbols: a runtime package's shadowing members (its entry's
		// fifth cell names them), a read/compile-time package's baked shadows (the
		// defpackage :shadow / :shadowing-import-from names, spelled as the symbols
		// they resolve to). The interpreter answers from its live registry instead.
		SOURCES.put(LispNames.PACKAGE_SHADOWING_SYMBOLS, """
				(defun package-shadowing-symbols (%pss-pkg)
				  (let* ((%pss-s (%string %pss-pkg))
				         (%pss-e (%runtime-package-find %pss-s)))
				    (if %pss-e
				        (mapcar (lambda (%pss-n) (cadr (assoc %pss-n (cadddr %pss-e) :test #'string=)))
				                (sort (copy-list (nth 4 %pss-e)) #'string<))
				        (let ((%pss-row (%baked-package-find %pss-s)))
				          (if %pss-row
				              (mapcar (lambda (%pss-sp) (intern %pss-sp)) (%split-packed (seventh %pss-row)))
				              (if (find-package %pss-pkg)
				                  nil
				                  (%no-such-package "PACKAGE-SHADOWING-SYMBOLS" %pss-pkg)))))))
				""");
		// shadow / shadowing-import / unintern: the member-table mutations, over the
		// %runtime-packages% entries (a read/compile-time package is frozen there and
		// answers t without a change, nil for unintern -- a keyword is present in
		// KEYWORD). The interpreter binds natives over its live registry instead. Only
		// unintern reads what the used packages export: it is no part of
		// %runtime-package-op. A program that makes no package gets the forms of
		// FROZEN_PACKAGE_SOURCES.
		SOURCES.put(LispNames.SHADOW, """
				(defun shadow (%sh-names &optional (%sh-pkg *package*))
				  (dolist (%sh-n (if (listp %sh-names) %sh-names (list %sh-names)))
				    (%string %sh-n))
				  (%runtime-package-op "SHADOW" %sh-names %sh-pkg))
				""");
		SOURCES.put(LispNames.SHADOWING_IMPORT, """
				(defun shadowing-import (%si-syms &optional (%si-pkg *package*))
				  (%runtime-package-op "SHADOWING-IMPORT" %si-syms (%require-symbols %si-syms %si-pkg)))
				""");
		SOURCES.put(LispNames.UNINTERN,
				"""
						(defun unintern (%un-sym &optional (%un-pkg *package*))
						  (%check-symbol %un-sym nil)
						  (%require-packages "UNINTERN" (list %un-pkg))
						  (let* ((%un-s (%string (find-package %un-pkg)))
						         (%un-e (%runtime-package-find %un-s))
						         (%un-name (%symbol-name %un-sym))
						         (%un-hit (assoc %un-name (cadddr %un-e) :test #'string=)))
						    (cond ((null %un-e) (and (keywordp %un-sym) (string= %un-s "KEYWORD")))
						          ((and %un-hit (eq (cadr %un-hit) %un-sym))
						           (when (member %un-name (nth 4 %un-e) :test #'string=)
						             (let ((%un-seen nil))
						               (dolist (%un-u (cadr %un-e))
						                 (let ((%un-f (%runtime-external-find %un-u %un-name)))
						                   (when (and %un-f (not (member (cadr %un-f) %un-seen)))
						                     (push (cadr %un-f) %un-seen))))
						               (when (cdr %un-seen)
						                 (error 'package-error :package (car %un-e)
						                        :format-control (concatenate 'string "UNINTERN: uninterning " (%prin1-to-string %un-sym)
						                                                     " from package " (%string (car %un-e))
						                                                     " would leave a name conflict"))))
						             (rplaca (nthcdr 4 %un-e) (remove %un-name (nth 4 %un-e) :test #'string=)))
						           (rplaca (nthcdr 3 %un-e) (remove %un-hit (cadddr %un-e)))
						           t))))
						""");
		// The runtime-tier package API (see .kb/packages.md): make-package /
		// delete-package / rename-package / package-nicknames as prelude defuns for
		// the COMPILED backends, over the injected %baked-packages% table (the
		// read/compile-time packages) plus the mutable %runtime-packages% table. The
		// interpreter never loads these -- its natives mutate the live registry
		// instead, so a package created there is visible to later forms -- but the
		// signal shapes and messages match the natives exactly.
		//
		// Entry layout, baked and runtime alike: (name use nicknames) with the name
		// and use entries as keywords and the nicknames as upcased strings. Baked
		// entries carry packed columns after that: the accessible symbols, the
		// externals, the imported symbols and the shadowing ones, each nil where no
		// function of the program reads it. A runtime entry carries its MEMBER
		// TABLE instead: a list of (name symbol status) triples -- the symbols intern,
		// export, import, shadowing-import and shadow put there, status :internal or
		// :external -- and the list of its shadowing names; what it inherits comes
		// from its use list at lookup time (%runtime-member-find).
		SOURCES.put(LispNames.RUNTIME_PACKAGES_INTERNAL, """
				(defvar %runtime-packages% nil)
				""");
		SOURCES.put(LispNames.DELETED_PACKAGES_INTERNAL, """
				(defvar %deleted-packages% nil)
				""");
		// What a package exports under a name: the member triple of a runtime entry, or
		// the
		// (name symbol) cell of a baked row's table. A cell, not the symbol, so NIL is
		// told
		// from a name nothing exports.
		SOURCES.put(LispNames.RUNTIME_EXTERNAL_FIND_INTERNAL, """
				(defun %runtime-external-find (%ref-pkg %ref-name)
				  (let* ((%ref-s (%string %ref-pkg))
				         (%ref-e (%runtime-package-find %ref-s)))
				    (if %ref-e
				        (let ((%ref-hit (assoc %ref-name (cadddr %ref-e) :test #'string=)))
				          (if (eq (caddr %ref-hit) :external) %ref-hit nil))
				        (let ((%ref-row (%baked-package-find %ref-s)))
				          (if %ref-row (gethash %ref-name (%baked-symbols (cddddr %ref-row))) nil)))))
				""");
		SOURCES.put(LispNames.BAKED_SYMBOLS_INTERNAL, am.ik.rontolisp.macro.LispMacroExpander.bakedSymbolsDefinition());
		// The cell of the symbol a runtime entry makes accessible under a name: its own
		// member, else what the first package it uses that exports the name answers.
		SOURCES.put(LispNames.RUNTIME_MEMBER_HIT_INTERNAL, """
				(defun %runtime-member-hit (%rmh-e %rmh-name)
				  (let ((%rmh-hit (assoc %rmh-name (cadddr %rmh-e) :test #'string=)))
				    (dolist (%rmh-u (cadr %rmh-e) %rmh-hit)
				      (unless %rmh-hit
				        (setq %rmh-hit (%runtime-external-find %rmh-u %rmh-name))))))
				""");
		SOURCES.put(LispNames.RUNTIME_MEMBER_FIND_INTERNAL, """
				(defun %runtime-member-find (%rmf-e %rmf-name)
				  (cadr (%runtime-member-hit %rmf-e %rmf-name)))
				""");
		SOURCES.put(LispNames.RUNTIME_MEMBER_STATUS_INTERNAL, """
				(defun %runtime-member-status (%rms-e %rms-name)
				  (let ((%rms-hit (%runtime-member-hit %rms-e %rms-name)))
				    (if (member %rms-hit (cadddr %rms-e))
				        (caddr %rms-hit)
				        (if %rms-hit :inherited nil))))
				""");
		SOURCES.put(LispNames.RUNTIME_MEMBER_INTERN_INTERNAL, """
				(defun %runtime-member-intern (%rmi-e %rmi-name)
				  (let ((%rmi-hit (%runtime-member-hit %rmi-e %rmi-name)))
				    (if %rmi-hit
				        (cadr %rmi-hit)
				        (let ((%rmi-sym (intern (concatenate 'string (%string (car %rmi-e)) "::" %rmi-name))))
				          (rplaca (nthcdr 3 %rmi-e) (cons (list %rmi-name %rmi-sym :internal) (cadddr %rmi-e)))
				          %rmi-sym))))
				""");
		// The printer's question of a runtime package: whether reading the symbol's name
		// there answers it.
		SOURCES.put(LispNames.RUNTIME_PACKAGE_READS_P_INTERNAL, """
				(defun %runtime-package-reads-p (%rpr-pkg %rpr-x)
				  (let ((%rpr-e (%runtime-package-find %rpr-pkg)))
				    (if %rpr-e
				        (let* ((%rpr-s (if (stringp %rpr-x) (intern %rpr-x) %rpr-x))
				               (%rpr-hit (%runtime-member-hit %rpr-e (%symbol-name %rpr-s))))
				          (if %rpr-hit (eq (cadr %rpr-hit) %rpr-s) nil))
				        nil)))
				""");
		// The member-table mutations behind import / shadowing-import / shadow /
		// use-package / unuse-package on a runtime package (the lowerings and the prelude
		// defuns above route here). A designator naming a read/compile-time package
		// answers t unchanged: that registry is frozen. One naming nothing is a
		// package-error, and nothing has changed then.
		SOURCES.put(LispNames.RUNTIME_PACKAGE_OP_INTERNAL,
				"""
						(defun %runtime-package-op (%rpo-op %rpo-syms &optional (%rpo-pkg *package*))
						  (let ((%rpo-list (if (listp %rpo-syms) %rpo-syms (list %rpo-syms)))
						        (%rpo-use (string= %rpo-op "USE-PACKAGE"))
						        (%rpo-unuse (string= %rpo-op "UNUSE-PACKAGE")))
						    (if %rpo-use
						        (%use-package %rpo-list %rpo-pkg)
						        ;; The order expandRuntimeExport looks them up in.
						        (%require-packages %rpo-op (cons %rpo-pkg (if %rpo-unuse %rpo-list nil))))
						    (let ((%rpo-e (%runtime-package-find (%string (find-package %rpo-pkg)))))
						      (when %rpo-e
						        (dolist (%rpo-x %rpo-list)
						          (cond (%rpo-use
						                 (let ((%rpo-k (find-package %rpo-x)))
						                   (unless (member (%string %rpo-k) (cadr %rpo-e) :test #'string=)
						                     (rplaca (cdr %rpo-e) (append (cadr %rpo-e) (list %rpo-k))))))
						                (%rpo-unuse
						                 (rplaca (cdr %rpo-e)
						                         (remove (%string (find-package %rpo-x)) (cadr %rpo-e) :test #'string=)))
						                (t (%runtime-member-op %rpo-op %rpo-e %rpo-x))))))
						    t))
						(defun %runtime-member-op (%rmo-op %rmo-e %rmo-x)
						  (let* ((%rmo-name (%string %rmo-x))
						         (%rmo-members (cadddr %rmo-e))
						         (%rmo-hit (assoc %rmo-name %rmo-members :test #'string=)))
						    (cond ((string= %rmo-op "IMPORT")
						           (if %rmo-hit
						               (unless (eq (cadr %rmo-hit) %rmo-x)
						                 (cerror "Leave the symbol out." 'package-error :package (car %rmo-e)
						                         :format-control (concatenate 'string "IMPORT: the symbol " (%prin1-to-string %rmo-x)
						                                                      " conflicts with a symbol present in package " (%string (car %rmo-e)))))
						               (rplaca (nthcdr 3 %rmo-e) (cons (list %rmo-name %rmo-x :internal) %rmo-members))))
						          (t
						           (if (string= %rmo-op "SHADOW")
						               (unless %rmo-hit
						                 (rplaca (nthcdr 3 %rmo-e)
						                         (cons (list %rmo-name (intern (concatenate 'string (%string (car %rmo-e)) "::" %rmo-name)) :internal)
						                               %rmo-members)))
						               (rplaca (nthcdr 3 %rmo-e)
						                       (cons (list %rmo-name %rmo-x :internal)
						                             (remove %rmo-hit %rmo-members))))
						           (unless (member %rmo-name (nth 4 %rmo-e) :test #'string=)
						             (rplaca (nthcdr 4 %rmo-e) (cons %rmo-name (nth 4 %rmo-e))))))))
						""");
		// %runtime-export: an export or an unexport of one symbol of a runtime package,
		// for
		// %runtime-export-op and an evaluated defpackage. The texts here and below spell
		// a
		// symbol canonically, whatever the current package reads: the printer's renderer
		// costs a wasm module 5 KB.
		SOURCES.put(LispNames.RUNTIME_EXPORT_INTERNAL,
				"""
						(defun %runtime-export (%rex-op %rex-e %rex-x)
						  (let* ((%rex-name (if (stringp %rex-x) %rex-x (%symbol-name %rex-x)))
						         (%rex-hit (assoc %rex-name (cadddr %rex-e) :test #'string=)))
						    (when (symbolp %rex-x)
						      (%runtime-export-check %rex-op %rex-e %rex-x %rex-name %rex-hit))
						    (cond ((string= %rex-op "UNEXPORT")
						           (when %rex-hit (rplaca (cddr %rex-hit) :internal)))
						          (%rex-hit (rplaca (cddr %rex-hit) :external))
						          (t (rplaca (nthcdr 3 %rex-e)
						                     (cons (list %rex-name (or (%runtime-member-find %rex-e %rex-name) %rex-x) :external)
						                           (cadddr %rex-e)))))))
						(defun %runtime-export-check (%rec-op %rec-e %rec-x %rec-name %rec-hit)
						  (let ((%rec-acc (%runtime-member-hit %rec-e %rec-name)))
						    (unless (and %rec-acc (eq (cadr %rec-acc) %rec-x))
						      (error 'package-error :package (car %rec-e)
						             :format-control (concatenate 'string %rec-op ": the symbol " (%prin1-to-string %rec-x)
						                                          (if %rec-acc " conflicts with a symbol accessible in package "
						                                              " is not accessible in package ")
						                                          (%string (car %rec-e)))))
						    (when (string= %rec-op "EXPORT")
						      (dolist (%rec-u %runtime-packages%)
						        (when (and (not (eq (car %rec-u) (car %rec-e)))
						                   (member (%string (car %rec-e)) (cadr %rec-u) :test #'string=)
						                   (not (member %rec-name (nth 4 %rec-u) :test #'string=)))
						          (let ((%rec-p (assoc %rec-name (cadddr %rec-u) :test #'string=)))
						            (when (and %rec-p (not (eq (cadr %rec-p) (if %rec-hit (cadr %rec-hit) %rec-x))))
						              (error 'package-error :package (car %rec-e)
						                     :format-control (concatenate 'string "EXPORT: the symbol " (%prin1-to-string %rec-x)
						                                                  " conflicts with " (%prin1-to-string (cadr %rec-p))
						                                                  ", which is present in package " (%string (car %rec-u)))))))))))
						""");
		// %runtime-export-op: export / unexport the way %runtime-package-op does the
		// others,
		// apart because its check reads the accessible symbols of every read/compile-time
		// package (injectBakedPackageTable), which no other operation does.
		SOURCES.put(LispNames.RUNTIME_EXPORT_OP_INTERNAL, """
				(defun %runtime-export-op (%reo-op %reo-syms &optional (%reo-pkg *package*))
				  (%require-packages %reo-op (list %reo-pkg))
				  (let* ((%reo-s (%string (find-package %reo-pkg)))
				         (%reo-e (%runtime-package-find %reo-s))
				         (%reo-b (if %reo-e nil (%baked-package-find %reo-s))))
				    (dolist (%reo-x (if (listp %reo-syms) %reo-syms (list %reo-syms)) t)
				      (if %reo-e
				          (%runtime-export %reo-op %reo-e %reo-x)
				          (when (and %reo-b (symbolp %reo-x)) (%baked-export-check %reo-op %reo-b %reo-x))))))
				(defun %baked-export-check (%bec-op %bec-b %bec-x)
				  (let* ((%bec-name (%symbol-name %bec-x))
				         (%bec-hit (gethash %bec-name (%baked-symbols (cdddr %bec-b)))))
				    (unless (or (and (keywordp %bec-x) (string= (car %bec-b) "KEYWORD"))
				                (eq %bec-x (if (string= (car %bec-b) "CL-USER")
				                               (intern %bec-name)
				                               (intern (concatenate 'string (car %bec-b) "::" %bec-name))))
				                (and %bec-hit (eq (cadr %bec-hit) %bec-x)))
				      (error 'package-error :package (intern (car %bec-b) :keyword)
				             :format-control (concatenate 'string %bec-op ": the symbol " (%prin1-to-string %bec-x)
				                                          " is not accessible in package " (car %bec-b))))))
				""");
		// %no-such-package: one signal a program, whatever it walks or asks. The slot
		// holds the designator as given, as SBCL's does: a keyword of the upcased name
		// costs a wasm module string-upcase's tables. The interpreter binds a native.
		SOURCES.put(LispNames.NO_SUCH_PACKAGE_INTERNAL,
				"""
						(defun %no-such-package (%nsp-op %nsp-pkg)
						  (%package-error %nsp-pkg (%string-concat %nsp-op (%string-concat ": no such package: " (%string %nsp-pkg)))))
						""");
		SOURCES.put(LispNames.REQUIRE_PACKAGES_INTERNAL, """
				(defun %require-packages (%rqp-op %rqp-pkgs)
				  (dolist (%rqp-p %rqp-pkgs t)
				    (if (null (find-package %rqp-p)) (%no-such-package %rqp-op %rqp-p))))
				""");
		SOURCES.put(LispNames.REQUIRE_SYMBOLS_INTERNAL, """
				(defun %require-symbols (%rqs-syms %rqs-value)
				  (dolist (%rqs-s (if (listp %rqs-syms) %rqs-syms (list %rqs-syms)) %rqs-value)
				    (if (stringp %rqs-s) nil (%check-symbol %rqs-s nil))))
				""");
		SOURCES.put(LispNames.USE_PACKAGE_INTERNAL, """
				(defun %use-package (%upk-used %upk-pkg)
				  (let ((%upk-list (if (listp %upk-used) %upk-used (list %upk-used))))
				    (%require-packages "USE-PACKAGE" %upk-list)
				    (%require-packages "USE-PACKAGE" (list %upk-pkg))
				    (if (and %upk-list (eq (find-package %upk-pkg) :keyword))
				        (%package-error :keyword "USE-PACKAGE: KEYWORD cannot use a package")
				        t)))
				""");
		// %package-iterator-entries: the (symbol status package) triples behind
		// with-package-iterator, over the %do-symbols-list universe. A runtime entry's
		// member table carries the status; a baked row answers :external from its
		// external universe, :internal for a symbol homed in the package and
		// :inherited otherwise (cl-user's standard names are inherited, though the
		// spelling homes a bare name in cl-user; the test reads find-symbol's status,
		// since its symbol is NIL for cl's NIL). The interpreter binds a native over
		// its live registry instead.
		SOURCES.put(LispNames.PACKAGE_ITERATOR_ENTRIES_INTERNAL,
				"""
						(defun %package-iterator-entries (%pie-pkgs %pie-types)
						  (let ((%pie-acc nil))
						    (dolist (%pie-p (if (listp %pie-pkgs) %pie-pkgs (list %pie-pkgs)) (nreverse %pie-acc))
						      ;; The walk of the externals signals for a designator that names no package.
						      (let* ((%pie-ext (%do-symbols-list %pie-p t "WITH-PACKAGE-ITERATOR"))
						             (%pie-k (find-package %pie-p))
						             (%pie-e (%runtime-package-find (%string %pie-k))))
						        (dolist (%pie-s (%do-symbols-list %pie-k nil "WITH-PACKAGE-ITERATOR"))
						          (let ((%pie-st (cond (%pie-e (%runtime-member-status %pie-e (%symbol-name %pie-s)))
						                               ((member %pie-s %pie-ext) :external)
						                               ((and (string= (%string %pie-k) "CL-USER") (%standard-name-p (%symbol-name %pie-s)))
						                                :inherited)
						                               ((string= (%string (%symbol-home %pie-s)) (%string %pie-k)) :internal)
						                               (t :inherited))))
						            (when (member %pie-st %pie-types)
						              (push (list %pie-s %pie-st %pie-k) %pie-acc))))))))
						""");
		SOURCES.put(LispNames.BAKED_IMPORT_REDIRECT_INTERNAL, """
				(defun %baked-import-redirect (%bir-name %bir-home)
				  (let ((%bir-row (assoc (%string %bir-home) %baked-packages% :test #'string=)))
				    (cadr (gethash %bir-name (%baked-symbols (nthcdr 5 %bir-row))))))
				""");
		SOURCES.put(LispNames.PACKAGE_SPELLING_NORMALIZE_INTERNAL, """
				(defun %package-spelling-normalize (%psn-s)
				  (let ((%psn-home (if (symbolp %psn-s) (%symbol-home %psn-s) nil)))
				    (if (or (null %psn-home) (search "::" (prin1-to-string %psn-s)))
				        %psn-s
				        (let ((%psn-name (%symbol-name %psn-s)))
				          (or (%baked-import-redirect %psn-name %psn-home)
				              (find-symbol %psn-name %psn-home)
				              %psn-s)))))
				""");
		// The scans of the two tables are loops and removes of an entry, not a find-if or
		// a remove-if: those call their predicate through a variable, where a symbol may
		// arrive for all the backends know, and a program that holds the baked table
		// spells every function of cl (RuntimeNameProducers.packageWalkSpellings).
		SOURCES.put(LispNames.BAKED_PACKAGE_FIND_INTERNAL, """
				(defun %baked-package-find (%bpf-s)
				  (dolist (%bpf-e %baked-packages%)
				    (if (or (string= %bpf-s (%string (car %bpf-e)))
				            (member %bpf-s (caddr %bpf-e) :test #'string=))
				        (return %bpf-e))))
				""");
		SOURCES.put(LispNames.RUNTIME_PACKAGE_FIND_INTERNAL, """
				(defun %runtime-package-find (%rpf-s)
				  (dolist (%rpf-e %runtime-packages%)
				    (if (or (string= %rpf-s (%string (car %rpf-e)))
				            (member %rpf-s (caddr %rpf-e) :test #'string=))
				        (return %rpf-e))))
				""");
		SOURCES.put(LispNames.PACKAGE_SYMBOLS_WHERE_INTERNAL, """
				(defun %package-symbols-where (%psw-pat %psw-exact %psw-pkg)
				  (let ((%psw-pkgs (if (null %psw-pkg) (list-all-packages) (list %psw-pkg)))
				        (%psw-op (if %psw-exact "FIND-ALL-SYMBOLS" "APROPOS-LIST"))
				        (%psw-acc nil)
				        ;; Two tables, so neither check is a scan: the rows already
				        ;; looked at (most packages use cl, so a large program's ~16,000
				        ;; rows over ~60 packages hold ~2,400 distinct symbols, and a
				        ;; repeated row normalizes to what its first sighting did), and
				        ;; the symbols already answered.
				        (%psw-visited (make-hash-table :test 'equal))
				        (%psw-seen (make-hash-table :test 'equal)))
				    (dolist (%psw-p %psw-pkgs (nreverse %psw-acc))
				      (dolist (%psw-s (%do-symbols-list %psw-p nil %psw-op))
				        (unless (gethash %psw-s %psw-visited)
				          (setf (gethash %psw-s %psw-visited) t)
				          ;; Normalize to the spelling code uses (a re-export redirect
				          ;; resolved to its home); a symbol nothing can see keeps its
				          ;; enumerated spelling.
				          (let ((%psw-n (%package-spelling-normalize %psw-s)))
				            (when (if %psw-exact
				                      (string= %psw-pat (%symbol-name %psw-n))
				                      (search %psw-pat (string-upcase (%symbol-name %psw-n))))
				              (unless (gethash %psw-n %psw-seen)
				                (setf (gethash %psw-n %psw-seen) t)
				                (push %psw-n %psw-acc)))))))))
				""");
		// The spellings PackedSpellings packed, nil for an empty or an absent column.
		SOURCES.put(LispNames.SPLIT_PACKED_INTERNAL, """
				(defun %split-packed (%sp-s)
				  (let ((%sp-acc nil) (%sp-i 0) (%sp-p "") (%sp-n (length %sp-s)))
				    (while (< %sp-i %sp-n)
				      (let* ((%sp-j (+ %sp-i 2))
				             (%sp-e (+ %sp-j (- (char-code (char %sp-s (+ %sp-i 1))) 48))))
				        (setq %sp-p (concatenate 'string
				                                 (subseq %sp-p 0 (- (char-code (char %sp-s %sp-i)) 48))
				                                 (subseq %sp-s %sp-j %sp-e)))
				        (push %sp-p %sp-acc)
				        (setq %sp-i %sp-e)))
				    (nreverse %sp-acc)))
				""");
		SOURCES.put(LispNames.DO_SYMBOLS_LIST_INTERNAL, """
				(defun %do-symbols-list (%dsl-pkg %dsl-ext-only %dsl-op)
				  ;; %dsl-acc collects the universe NEWEST FIRST (a push per row, not
				  ;; an append per row), and the dedup at the end reads it in that
				  ;; order.
				  (let ((%dsl-p (find-package %dsl-pkg))
				        (%dsl-acc nil))
				    (if (null %dsl-p) (%no-such-package %dsl-op %dsl-pkg))
				    ;; The baked rows carry each universe as one packed string
				    ;; (quoted symbols would trip the backends' reference scans
				    ;; and grow the top-level body past the wasmtime bound);
				    ;; unpack, then materialize through intern.
				    (dolist (%dsl-e %baked-packages%)
				      (when (string= (%string %dsl-p) (car %dsl-e))
				        (dolist (%dsl-s (%split-packed (if %dsl-ext-only (fifth %dsl-e) (cadddr %dsl-e))))
				          (push (intern %dsl-s) %dsl-acc))))
				    ;; A runtime entry: its own and imported members (the external
				    ;; ones alone for do-external-symbols), plus -- for do-symbols --
				    ;; what it inherits: the externals of every package it uses, a
				    ;; runtime entry's external members or a baked row's external
				    ;; universe.
				    (dolist (%dsl-r %runtime-packages%)
				      (when (string= (%string %dsl-p) (%string (car %dsl-r)))
				        (dolist (%dsl-m (cadddr %dsl-r))
				          (when (or (not %dsl-ext-only) (eq (caddr %dsl-m) :external))
				            (push (cadr %dsl-m) %dsl-acc)))
				        (unless %dsl-ext-only
				          (dolist (%dsl-u (cadr %dsl-r))
				            (let ((%dsl-ue (%runtime-package-find (%string %dsl-u))))
				              (if %dsl-ue
				                  (dolist (%dsl-m (cadddr %dsl-ue))
				                    (when (eq (caddr %dsl-m) :external)
				                      (push (cadr %dsl-m) %dsl-acc)))
				                  (dolist (%dsl-e %baked-packages%)
				                    (when (string= (%string %dsl-u) (car %dsl-e))
				                      (dolist (%dsl-s (%split-packed (fifth %dsl-e)))
				                        (push (intern %dsl-s) %dsl-acc))))))))))
				    ;; remove-duplicates' answer -- the LAST occurrence of each
				    ;; symbol, in order -- through a table instead of a scan per
				    ;; row: walking newest first, the first sighting IS the last
				    ;; occurrence, and pushing it rebuilds the original order.
				    (let ((%dsl-seen (make-hash-table :test 'equal))
				          (%dsl-out nil))
				      (dolist (%dsl-s %dsl-acc %dsl-out)
				        (unless (gethash %dsl-s %dsl-seen)
				          (setf (gethash %dsl-s %dsl-seen) t)
				          (push %dsl-s %dsl-out))))))
				""");
		SOURCES.put(LispNames.PACKAGE_ERROR_PACKAGE, """
				(defun package-error-package (%pep-c) (slot-value %pep-c 'package))
				""");
		SOURCES.put(LispNames.PACKAGEP, """
				(defun packagep (%pp-x)
				  (if (and (or (stringp %pp-x) (symbolp %pp-x)) (find-package %pp-x)) t nil))
				""");
		SOURCES.put(LispNames.MAKE_PACKAGE,
				"""
						(defun make-package (%mp-name &key use nicknames)
						  (let ((%mp-n (string-upcase (%string %mp-name)))
						        (%mp-u (if (null use) nil (if (listp use) use (list use))))
						        (%mp-nn (if (null nicknames) nil (if (listp nicknames) nicknames (list nicknames)))))
						    (if (string= %mp-n "")
						        (error 'package-error :package nil :format-control "MAKE-PACKAGE expects a package name"))
						    ;; A package the compile image made by running this call: the
						    ;; program carries it from the start, and the call answers it the
						    ;; first time it runs (.kb/packages.md, "The compile image's
						    ;; packages").
						    (let ((%mp-b (%baked-package-find %mp-n)))
						      (if (and %mp-b (nth 7 %mp-b) (string= %mp-n (car %mp-b)))
						          (progn
						            (setq %baked-packages%
						                  (mapcar (lambda (%mp-e) (if (eq %mp-e %mp-b) (subseq %mp-e 0 7) %mp-e))
						                          %baked-packages%))
						            (return-from make-package (intern %mp-n :keyword)))))
						    (when (or (%baked-package-find %mp-n) (%runtime-package-find %mp-n))
						      (cerror "Return that package." 'package-error :package (intern %mp-n :keyword) :format-control (concatenate 'string "MAKE-PACKAGE: package already exists: " %mp-n))
						      (return-from make-package (intern %mp-n :keyword)))
						    (setq %mp-u (mapcar (lambda (%mp-e)
						                          (or (find-package %mp-e)
						                              (%no-such-package "MAKE-PACKAGE" %mp-e)))
						                        %mp-u))
						    (setq %mp-nn (sort (mapcan (lambda (%mp-e)
						                           (let ((%mp-k (string-upcase (%string %mp-e))))
						                             (if (or (%baked-package-find %mp-k) (%runtime-package-find %mp-k))
						                                 (cerror "Leave the nickname out." 'package-error :package (intern %mp-k :keyword) :format-control (concatenate 'string "MAKE-PACKAGE: package already exists: " %mp-k))
						                                 (list %mp-k))))
						                         %mp-nn) #'string<))
						    (push (list (intern %mp-n :keyword) %mp-u %mp-nn nil nil) %runtime-packages%)
						    (intern %mp-n :keyword)))
						""");
		SOURCES.put(LispNames.DELETE_PACKAGE,
				"""
						(defun delete-package (%dp-pkg)
						  (let* ((%dp-s (%string %dp-pkg))
						         (%dp-e (%runtime-package-find %dp-s)))
						    (if %dp-e
						        (progn (setq %runtime-packages% (remove %dp-e %runtime-packages%))
						               t)
						        (let ((%dp-b (%baked-package-find %dp-s)))
						          (cond ((null %dp-b)
						                 (%no-such-package "DELETE-PACKAGE" %dp-pkg))
						                ;; A package the program defines leaves the table every
						                ;; lookup reads; a run-time defpackage of its name brings
						                ;; it back (%defpackage-run).
						                ((member (car %dp-b) %program-packages% :test #'string=)
						                 (setq %baked-packages% (remove %dp-b %baked-packages%))
						                 (setq %deleted-packages% (cons %dp-b %deleted-packages%))
						                 t)
						                (t (error 'package-error :package (intern (string-upcase %dp-s) :keyword) :format-control (concatenate 'string "DELETE-PACKAGE: cannot delete read/compile-time package: " (string-upcase %dp-s)))))))))
						""");
		// %defpackage-run: a defpackage evaluated at run time on the compiled backends --
		// one eval is handed (the defpackage row of eval-macros.lisp), or one below the
		// top level of a program that can delete a package of its own (the resolver
		// defines such a package when the program compiles, so its spellings resolve;
		// .kb/packages.md, "defpackage"). The form's checks are the interpreter's, as
		// conditions. A name the program deleted gets its compile-time definition back;
		// a read/compile-time package is answered as it is; any other name becomes, or
		// grows, a runtime package, its options applied in CLHS order (shadows, uses,
		// imports and interns, exports).
		SOURCES.put(LispNames.DEFPACKAGE_RUN_INTERNAL,
				"""
						(defun %defpackage-run (%dpr-form)
						  (unless (consp %dpr-form)
						    (error 'program-error :format-control
						           (if (null %dpr-form)
						               "DEFPACKAGE expects at least 1 argument, got 0"
						               "DEFPACKAGE expects at least 1 argument, got a non-list")))
						  (let ((%dpr-name (string-upcase (%string (car %dpr-form))))
						        (%dpr-uses nil) (%dpr-nicks nil) (%dpr-shadows nil) (%dpr-shimports nil)
						        (%dpr-imports nil) (%dpr-interns nil) (%dpr-exports nil) (%dpr-once nil))
						    (flet ((%dpr-names (%dpr-c) (mapcar (lambda (%dpr-x) (%string %dpr-x)) %dpr-c))
						           (%dpr-disjoint (%dpr-a %dpr-b)
						             (let ((%dpr-common (remove-if-not (lambda (%dpr-n) (member %dpr-n (cdr %dpr-b) :test #'string=))
						                                               (cdr %dpr-a))))
						               (when %dpr-common
						                 (error 'program-error :format-control "DEFPACKAGE: parameters ~S and ~S must be disjoint but have common elements ~S"
						                        :format-arguments (list (car %dpr-a) (car %dpr-b) %dpr-common)))))
						           (%dpr-member (%dpr-from %dpr-n)
						             (unless (find-package %dpr-from) (%no-such-package "DEFPACKAGE" %dpr-from))
						             (multiple-value-bind (%dpr-s %dpr-st) (find-symbol %dpr-n %dpr-from)
						               (if %dpr-st
						                   %dpr-s
						                   ;; Correctable, as on the interpreter (SBCL's restart).
						                   (restart-case
						                       (error 'package-error :package (find-package %dpr-from)
						                              :format-control (concatenate 'string "DEFPACKAGE: no symbol named " %dpr-n " in " %dpr-from))
						                     (continue () (intern %dpr-n %dpr-from)))))))
						      (let ((%dpr-rest (cdr %dpr-form)))
						        (loop
						          (cond ((null %dpr-rest) (return))
						                ((not (consp %dpr-rest)) (error 'type-error :datum %dpr-rest :expected-type 'list)))
						          (let ((%dpr-c (car %dpr-rest)))
						            (unless (and (consp %dpr-c) (keywordp (car %dpr-c)))
						              (error 'program-error :format-control "DEFPACKAGE expects (:use ...) / (:export ...) clauses, got ~S"
						                     :format-arguments (list %dpr-c)))
						            (unless (member (car %dpr-c) '(:size :documentation))
						              (let ((%dpr-cs (cdr %dpr-c)))
						                (loop
						                  (cond ((null %dpr-cs) (return))
						                        ((not (consp %dpr-cs)) (error 'type-error :datum %dpr-cs :expected-type 'list)))
						                  (setq %dpr-cs (cdr %dpr-cs)))))
						            (case (car %dpr-c)
						              (:use (setq %dpr-uses (append %dpr-uses (%dpr-names (cdr %dpr-c)))))
						              (:nicknames (setq %dpr-nicks (append %dpr-nicks (%dpr-names (cdr %dpr-c)))))
						              (:shadow (setq %dpr-shadows (append %dpr-shadows (%dpr-names (cdr %dpr-c)))))
						              (:shadowing-import-from
						               (unless (consp (cdr %dpr-c))
						                 (error 'package-error :package nil
						                        :format-control ":shadowing-import-from expects a package name"))
						               (setq %dpr-shimports (append %dpr-shimports (list (%dpr-names (cdr %dpr-c))))))
						              (:import-from
						               (unless (consp (cdr %dpr-c))
						                 (error 'package-error :package nil
						                        :format-control ":IMPORT-FROM expects a package name"))
						               (setq %dpr-imports (append %dpr-imports (list (%dpr-names (cdr %dpr-c))))))
						              (:intern (setq %dpr-interns (append %dpr-interns (%dpr-names (cdr %dpr-c)))))
						              (:export (setq %dpr-exports (append %dpr-exports (%dpr-names (cdr %dpr-c)))))
						              ((:size :documentation)
						               (when (member (car %dpr-c) %dpr-once)
						                 (error 'program-error :format-control "DEFPACKAGE: can't specify ~S more than once"
						                        :format-arguments (list (car %dpr-c))))
						               (setq %dpr-once (cons (car %dpr-c) %dpr-once))
						               (unless (and (consp (cdr %dpr-c)) (null (cddr %dpr-c)))
						                 (error 'program-error :format-control "DEFPACKAGE: ~S expects a single argument, got ~S"
						                        :format-arguments (list (car %dpr-c) %dpr-c))))
						              (t (error 'program-error :format-control "Unsupported DEFPACKAGE clause: ~S"
						                        :format-arguments (list (car %dpr-c))))))
						          (setq %dpr-rest (cdr %dpr-rest))))
						      (let ((%dpr-sets (list (cons :shadow %dpr-shadows)
						                             (cons :shadowing-import-from (apply #'append (mapcar #'cdr %dpr-shimports)))
						                             (cons :import-from (apply #'append (mapcar #'cdr %dpr-imports)))
						                             (cons :intern %dpr-interns))))
						        (do ((%dpr-a %dpr-sets (cdr %dpr-a))) ((null %dpr-a))
						          (dolist (%dpr-b (cdr %dpr-a))
						            (%dpr-disjoint (car %dpr-a) %dpr-b)))
						        (%dpr-disjoint (cons :intern %dpr-interns) (cons :export %dpr-exports)))
						      (let ((%dpr-dead (assoc %dpr-name %deleted-packages% :test #'string=)))
						        (when %dpr-dead
						          (setq %deleted-packages% (remove %dpr-dead %deleted-packages%))
						          (setq %baked-packages% (cons %dpr-dead %baked-packages%))))
						      (let ((%dpr-k (find-package %dpr-name)))
						        (when (and %dpr-k (not (string= (%string %dpr-k) %dpr-name)))
						          (error 'package-error :package (intern %dpr-name :keyword)
						                 :format-control (concatenate 'string "DEFPACKAGE: package already exists: " %dpr-name)))
						        (if (and %dpr-k (not (%runtime-package-find %dpr-name)))
						            %dpr-k
						            (let ((%dpr-e nil))
						              (unless %dpr-k
						                (setq %dpr-k (make-package %dpr-name :use nil :nicknames %dpr-nicks)))
						              (setq %dpr-e (%runtime-package-find %dpr-name))
						              (dolist (%dpr-n %dpr-shadows) (%runtime-member-op "SHADOW" %dpr-e %dpr-n))
						              (dolist (%dpr-i %dpr-shimports)
						                (dolist (%dpr-n (cdr %dpr-i))
						                  (%runtime-member-op "SHADOWING-IMPORT" %dpr-e (%dpr-member (car %dpr-i) %dpr-n))))
						              (when %dpr-uses (%runtime-package-op "USE-PACKAGE" %dpr-uses %dpr-k))
						              (dolist (%dpr-i %dpr-imports)
						                (dolist (%dpr-n (cdr %dpr-i))
						                  (%runtime-member-op "IMPORT" %dpr-e (%dpr-member (car %dpr-i) %dpr-n))))
						              (dolist (%dpr-n %dpr-interns) (%runtime-member-intern %dpr-e %dpr-n))
						              (dolist (%dpr-n %dpr-exports)
						                (%runtime-export "EXPORT" %dpr-e (%runtime-member-intern %dpr-e %dpr-n)))
						              %dpr-k))))))
						""");
		// %in-package-run: an in-package handed to eval on the compiled backends (the
		// in-package row of eval-macros.lisp).
		SOURCES.put(LispNames.IN_PACKAGE_RUN_INTERNAL, """
				(defun %in-package-run (%ipr-name)
				  (let ((%ipr-k (find-package %ipr-name)))
				    (if %ipr-k
				        (setq *package* %ipr-k)
				        (%package-error (%string %ipr-name) (%string-concat "No such package: " (%string %ipr-name))))))
				""");
		SOURCES.put(LispNames.RENAME_PACKAGE,
				"""
						(defun rename-package (%rp-pkg %rp-new &optional %rp-new-nicknames)
						  (let ((%rp-s (%string %rp-pkg))
						        (%rp-n (string-upcase (%string %rp-new)))
						        (%rp-nn (if (null %rp-new-nicknames) nil (if (listp %rp-new-nicknames) %rp-new-nicknames (list %rp-new-nicknames)))))
						    (let ((%rp-old (%runtime-package-find %rp-s)))
						      (if (null %rp-old)
						          (if (%baked-package-find %rp-s)
						              (error 'package-error :package (intern (string-upcase %rp-s) :keyword) :format-control (concatenate 'string "RENAME-PACKAGE: cannot rename read/compile-time package: " (string-upcase %rp-s)))
						              (%no-such-package "RENAME-PACKAGE" %rp-pkg)))
						      (if (string= %rp-n "")
						          (error 'package-error :package nil :format-control "RENAME-PACKAGE expects a new package name"))
						      (if (and (not (string= %rp-n (%string (car %rp-old))))
						               (or (%baked-package-find %rp-n) (%runtime-package-find %rp-n)))
						          (error 'package-error :package (intern %rp-n :keyword) :format-control (concatenate 'string "RENAME-PACKAGE: package already exists: " %rp-n)))
						      (setq %rp-nn (sort (mapcar (lambda (%rp-e)
						                             (let ((%rp-k (string-upcase (%string %rp-e))))
						                               (if (and (not (member %rp-k (caddr %rp-old) :test #'string=))
						                                        (or (%baked-package-find %rp-k) (%runtime-package-find %rp-k)))
						                                   (error 'package-error :package (intern %rp-k :keyword) :format-control (concatenate 'string "RENAME-PACKAGE: package already exists: " %rp-k))
						                                   %rp-k)))
						                           %rp-nn) #'string<))
						      (setq %runtime-packages% (remove %rp-old %runtime-packages%))
						      (push (list (intern %rp-n :keyword) (cadr %rp-old) %rp-nn (cadddr %rp-old) (nth 4 %rp-old))
						            %runtime-packages%)
						      (intern %rp-n :keyword))))
						""");
		SOURCES.put(LispNames.PACKAGE_NICKNAMES, """
				(defun package-nicknames (%pn2-pkg)
				  (let ((%pn2-s (%string %pn2-pkg))
				        (%pn2-e nil))
				    (setq %pn2-e (or (%runtime-package-find %pn2-s) (%baked-package-find %pn2-s)))
				    (if (null %pn2-e)
				        (%no-such-package "PACKAGE-NICKNAMES" %pn2-pkg)
				        (let ((%pn2-n (%string (car %pn2-e))))
				          (if (or (string= %pn2-n "CL") (string= %pn2-n "CL-USER"))
				              (list %pn2-n)
				              (copy-list (caddr %pn2-e)))))))
				""");
		SOURCES.put(LispNames.FIND_ALL_SYMBOLS,
				"""
						(defun find-all-symbols (%fas-sym &optional %fas-pkg)
						  (%package-symbols-where (if (symbolp %fas-sym) (%symbol-name %fas-sym) (%string %fas-sym)) t %fas-pkg))
						""");
		SOURCES.put(LispNames.APROPOS_LIST, """
				(defun apropos-list (%apl-str &optional %apl-pkg)
				  (%package-symbols-where (string-upcase (%string %apl-str)) nil %apl-pkg))
				""");
		SOURCES.put(LispNames.APROPOS, """
				(defun apropos (%ap-str &optional %ap-pkg)
				  (dolist (%ap-s (apropos-list %ap-str %ap-pkg) (%quiet-values)) (print %ap-s)))
				""");
		SOURCES.put(LispNames.NAMESTRING_CL, """
				(defun namestring (%ns-path)
				  (let ((%ns-n (cond ((%obj-is %ns-path '%PATHNAME) (%obj-ref %ns-path 0))
				                     ((%obj-is %ns-path '%STREAM) (%obj-ref %ns-path 4))
				                     (t %ns-path))))
				    (if (stringp %ns-n)
				        %ns-n
				        (%operand-type-error %ns-path nil '%pathname-designator))))
				""");
	}

	/** Files, octets, futures, the clock and the host. */
	private static void fileAndHostSources() {
		// truename: probe-file plus the signal on a missing file.
		SOURCES.put(LispNames.TRUENAME, """
				(defun truename (%tn-path)
				  (or (probe-file %tn-path)
				      (%file-error %tn-path (format nil "TRUENAME: no such file ~A" %tn-path))))
				""");
		// %real-path: the realpath(3) walk over the one per-backend primitive,
		// %read-link,
		// so the four backends resolve a path alike. Components are taken left to right;
		// a link's target is spliced in front of what is left (relative to the link's
		// directory, or from the root when it is absolute), and a .. drops the component
		// before it only once that component is itself resolved, which is what makes
		// a/../b through a link to c/d mean c/b. A relative path stays relative
		// (%absolute-path is the caller's step before it). A component that
		// does not exist reads as no link and is kept as spelled (getCanonicalPath's
		// answer for a missing file); after 40 links the rest is kept as spelled too,
		// the loop limit a host's own open reports. A trailing slash is kept. With
		// %rp-lexical no link is read, so a .. drops the component before it as
		// SPELLED -- directory's reading of its pathspec, as SBCL's in both
		// :resolve-symlinks modes.
		SOURCES.put(LispNames.REAL_PATH_INTERNAL, """
				(defun %real-path (%rp-path &optional %rp-lexical)
				  (declare (optimize (speed 0)))
				  (flet ((%rp-join (%rp-a %rp-rev)
				           (let ((%rp-s nil))
				             (dolist (%rp-p %rp-rev)
				               (setq %rp-s (if %rp-s (concatenate 'string %rp-p "/" %rp-s) %rp-p)))
				             (cond (%rp-a (concatenate 'string "/" (or %rp-s "")))
				                   (%rp-s %rp-s)
				                   (t ".")))))
				    (let* ((%rp-n (length %rp-path))
				           (%rp-abs (and (> %rp-n 0) (char= (char %rp-path 0) #\\/)))
				           (%rp-dir (and (> %rp-n 0) (char= (char %rp-path (- %rp-n 1)) #\\/)))
				           (%rp-todo (%path-dir-parts (concatenate 'string %rp-path "/")))
				           (%rp-done nil)
				           (%rp-links 0))
				      (do () ((null %rp-todo))
				        (let ((%rp-c (car %rp-todo)))
				          (setq %rp-todo (cdr %rp-todo))
				          (cond ((string= %rp-c "."))
				                ((string= %rp-c "..")
				                 (cond ((and %rp-done (not (string= (car %rp-done) "..")))
				                        (setq %rp-done (cdr %rp-done)))
				                       ((not %rp-abs) (setq %rp-done (cons %rp-c %rp-done)))))
				                (t
				                 (let ((%rp-to (and (not %rp-lexical) (< %rp-links 40)
				                                    (%read-link (%rp-join %rp-abs (cons %rp-c %rp-done))))))
				                   (cond ((null %rp-to) (setq %rp-done (cons %rp-c %rp-done)))
				                         (t (setq %rp-links (+ %rp-links 1))
				                            (when (and (> (length %rp-to) 0) (char= (char %rp-to 0) #\\/))
				                              (setq %rp-abs t %rp-done nil))
				                            (setq %rp-todo
				                                  (append (%path-dir-parts (concatenate 'string %rp-to "/"))
				                                          %rp-todo)))))))))
				      (let ((%rp-s (%rp-join %rp-abs %rp-done)))
				        (cond ((not %rp-dir) %rp-s)
				              (%rp-done (concatenate 'string %rp-s "/"))
				              (%rp-abs %rp-s)
				              (t "./"))))))
				""");
		// %absolute-path: the namestring merged with *default-pathname-defaults* and,
		// when that is still relative, placed below the working directory -- the
		// absolute path SBCL's truename family answers, whose defaults start out AS the
		// working directory. %host-getcwd is nil where there is none (both WASM
		// backends: a WASI module has preopens and no current directory; an in-memory
		// interpreter loader), and there the path stays relative, resolved against
		// whatever the host resolves it against: the answer is still a path the module
		// can open, which an invented absolute one under a preopen need not be.
		SOURCES.put(LispNames.ABSOLUTE_PATH_INTERNAL, """
				(defun %absolute-path (%ap-ns)
				  (declare (optimize (speed 0)))
				  (let ((%ap-m (namestring (merge-pathnames %ap-ns))))
				    (if (and (> (length %ap-m) 0) (char= (char %ap-m 0) #\\/))
				        %ap-m
				        (let ((%ap-cwd (%host-getcwd)))
				          (if %ap-cwd
				              (concatenate 'string (%dir-namestring %ap-cwd) %ap-m)
				              %ap-m)))))
				""");
		// %probe-truename: probe-file's answer as a namestring, nil when nothing is there
		// -- the path with its symbolic links resolved (%real-path), its trailing slash
		// dropped, then asked of %probe-file, which answers a directory in directory form
		// whatever the spelling ("d", "d/" and a link to d all give "d/"; "f/" naming a
		// file gives "f"), as SBCL's truename does. The RESOLVED spelling is the one
		// probed: on WASM the walk follows only the links the module can read through
		// its preopens, so the answer is a path the module can open. A link whose target
		// is missing answers ITSELF, its directory resolved -- SBCL's fallback when
		// realpath fails, and what makes directory list a dangling link.
		SOURCES.put(LispNames.PROBE_TRUENAME_INTERNAL, """
				(defun %probe-truename (%pt-ns)
				  (declare (optimize (speed 0)))
				  (flet ((%pt-bare (%pt-s)
				           (let ((%pt-n (length %pt-s)))
				             (if (and (> %pt-n 1) (char= (char %pt-s (- %pt-n 1)) #\\/))
				                 (subseq %pt-s 0 (- %pt-n 1))
				                 %pt-s))))
				    (or (%probe-file (%pt-bare (%real-path %pt-ns)))
				        (let* ((%pt-b (%pt-bare %pt-ns))
				               (%pt-s (position #\\/ %pt-b :from-end t))
				               (%pt-name (if %pt-s (subseq %pt-b (+ %pt-s 1)) %pt-b)))
				          (unless (or (string= %pt-name "") (string= %pt-name ".") (string= %pt-name ".."))
				            (let* ((%pt-d (if %pt-s (%real-path (subseq %pt-b 0 (+ %pt-s 1))) ""))
				                   (%pt-l (concatenate 'string (if (string= %pt-d "./") "" %pt-d) %pt-name)))
				              (and (%read-link %pt-l) %pt-l)))))))
				""");
		// probe-file: the truename as a pathname VALUE (%probe-truename of the absolute
		// path), nil when the file is not there. Takes both designator spellings, like
		// every path-taking operator.
		SOURCES.put(LispNames.PROBE_FILE, """
				(defun probe-file (%pf-path)
				  (let ((%pf-t (%probe-truename (%absolute-path (namestring %pf-path)))))
				    (if %pf-t (pathname %pf-t) nil)))
				""");
		// The directory-LISTING family: one Lisp rendering of the pattern, prefix,
		// kind and ordering rules over the single per-backend primitive
		// (%list-directory), so the four backends cannot drift. %list-directory
		// answers nil for anything that is not a readable directory and (t . names)
		// otherwise -- the leading t is what tells an EMPTY directory from a missing
		// one, which a bare list cannot. Names come back in the host's order and are
		// sorted here, so the same program prints the same listing everywhere.
		// %pathname-directory-component: the INVERSE of the per-component rendering
		// %pathname-directory-string performs, so (make-pathname :directory
		// (pathname-directory p)) reproduces p's directory for every shape, wild
		// components included. Only an EXACT * / ** / .. is a keyword -- "a*" is an
		// ordinary (wild-matching) name, which is what CL calls a :wild component's
		// pattern form and what SBCL answers as a string here too.
		SOURCES.put(LispNames.PATHNAME_DIRECTORY_COMPONENT, """
				(defun %pathname-directory-component (%pdc-s)
				  (cond ((string= %pdc-s "*") :wild)
				        ((string= %pdc-s "**") :wild-inferiors)
				        ((string= %pdc-s "..") :up)
				        (t %pdc-s)))
				""");
		SOURCES.put(LispNames.PATHNAME_DIRECTORY, """
				(defun pathname-directory (%pd-path)
				  (let* ((%pd-p (namestring %pd-path))
				         (%pd-s (position #\\/ %pd-p :from-end t)))
				    (if (null %pd-s)
				        nil
				        (let ((%pd-acc nil) (%pd-start 0))
				          (dotimes (%pd-i (+ %pd-s 1))
				            (when (char= (char %pd-p %pd-i) #\\/)
				              (when (> %pd-i %pd-start)
				                (setq %pd-acc
				                      (cons (%pathname-directory-component
				                              (subseq %pd-p %pd-start %pd-i))
				                            %pd-acc)))
				              (setq %pd-start (+ %pd-i 1))))
				          (cons (if (char= (char %pd-p 0) #\\/) :absolute :relative)
				                (reverse %pd-acc))))))
				""");
		SOURCES.put(LispNames.PATHNAME_TYPED_P, """
				(defun %pathname-typed-p (%pt-name)
				  (let ((%pt-d (position #\\. %pt-name)))
				    (and %pt-d (> %pt-d 0) t)))
				""");
		SOURCES.put(LispNames.WILD_MATCH, """
				(defun %wild-match (%wm-pat %wm-str)
				  (let ((%wm-pn (length %wm-pat)) (%wm-sn (length %wm-str)))
				    (labels ((m (p s)
				               (cond ((>= p %wm-pn) (>= s %wm-sn))
				                     ((%wild-inferiors-at %wm-pat p)
				                      (let ((%wm-r nil) (%wm-e s) (%wm-done nil))
				                        (do () ((or %wm-r %wm-done) %wm-r)
				                          (if (m (+ p 3) %wm-e)
				                              (setq %wm-r t)
				                              (let ((%wm-k (position #\\/ %wm-str :start %wm-e)))
				                                (if %wm-k
				                                    (setq %wm-e (+ %wm-k 1))
				                                    (setq %wm-done t)))))))
				                     ((char= (char %wm-pat p) #\\*)
				                      (or (m (+ p 1) s)
				                          (and (< s %wm-sn) (m p (+ s 1)))))
				                     ((>= s %wm-sn) nil)
				                     ((or (char= (char %wm-pat p) #\\?)
				                          (char= (char %wm-pat p) (char %wm-str s)))
				                      (m (+ p 1) (+ s 1)))
				                     (t nil))))
				      (m 0 0))))
				""");
		SOURCES.put(LispNames.DIR_NAMESTRING, """
				(defun %dir-namestring (%dn-path)
				  (let ((%dn-p (if %dn-path (namestring %dn-path) "")))
				    (if (or (string= %dn-p "")
				            (char= (char %dn-p (- (length %dn-p) 1)) #\\/))
				        %dn-p
				        (concatenate 'string %dn-p "/"))))
				""");
		// ensure-directories-exist: the DIRECTORY component of the namestring is
		// everything
		// up to and including the last slash, so "logs/app.log" creates "logs/" and a
		// namestring that already ends in a slash IS the directory. A namestring with no
		// slash names a file in the working directory and creates nothing. Returns the
		// pathspec, and whether anything was created where the program can read it
		// (VALUES_SOURCES).
		// %make-directories answers nil rather than signalling when the host refuses --
		// the delete-file / rename-file shape (%file-error carrying the designator as
		// given), so "a directory the host refuses is a file-error" has one definition.
		SOURCES.put(LispNames.ENSURE_DIRECTORIES_EXIST, """
				(defun ensure-directories-exist (%ede-path)
				  (declare (optimize (speed 0)))
				  (let* ((%ede-p (namestring %ede-path))
				         (%ede-s (position #\\/ %ede-p :from-end t))
				         (%ede-d (if %ede-s (subseq %ede-p 0 (+ %ede-s 1)) "")))
				    (if (string= %ede-d "")
				        %ede-path
				        (if (%make-directories %ede-d)
				            %ede-path
				            (%file-error %ede-path
				                         (format nil "ENSURE-DIRECTORIES-EXIST: cannot create directory ~A"
				                                 %ede-d))))))
				""");
		// %directory-in: directory's per-directory half -- the entries of ONE directory
		// prefix that the final (name) component matches, or the pathspec itself when
		// that component is not wild. Split out of directory so the wild-DIRECTORY walk
		// below runs the identical name matching in every directory it expanded to.
		// The NAME is matched as listed (a link by its own name, as SBCL matches); the
		// answer is then, with %din-rs, the entry's truename: the directory resolved
		// once,
		// and an entry that is itself a link (one %read-link per entry) resolved through
		// %probe-truename -- a dangling one answers itself. Without %din-rs the matched
		// spelling is kept, except that a link is asked where it leads: a link to a
		// directory answers in directory form (a WASM listing reports the link, not
		// its target) and a dangling one is dropped, as SBCL's :resolve-symlinks nil
		// does.
		SOURCES.put(LispNames.DIRECTORY_IN, """
				(defun %directory-in (%din-d %din-n %din-rs)
				  (declare (optimize (speed 0)))
				  (if (or (position #\\* %din-n) (position #\\? %din-n))
				      (let* ((%din-e (%list-directory (if (string= %din-d "") "." %din-d)))
				             (%din-r (if (and %din-e %din-rs (string/= %din-d ""))
				                         (let ((%din-q (%real-path %din-d)))
				                           (if (string= %din-q "./") "" %din-q))
				                         %din-d))
				             (%din-acc nil))
				        (dolist (%din-x (cdr %din-e))
				          (let* ((%din-sl (char= (char %din-x (- (length %din-x) 1)) #\\/))
				                 (%din-b (if %din-sl (subseq %din-x 0 (- (length %din-x) 1)) %din-x)))
				            (when (or (string= %din-n "*.*")
				                      (and (%wild-match %din-n %din-b)
				                           (or (%pathname-typed-p %din-n)
				                               (not (%pathname-typed-p %din-b)))))
				              (let* ((%din-l (concatenate 'string %din-r %din-b))
				                     (%din-y (cond ((and %din-sl (not %din-rs))
				                                    (concatenate 'string %din-d %din-x))
				                                   ((not (%read-link %din-l))
				                                    (concatenate 'string %din-r %din-x))
				                                   (%din-rs (%probe-truename %din-l))
				                                   (t (%probe-file %din-l)))))
				                (when %din-y (setq %din-acc (cons %din-y %din-acc)))))))
				        %din-acc)
				      (let* ((%din-p (concatenate 'string %din-d %din-n))
				             (%din-y (if %din-rs
				                         (%probe-truename %din-p)
				                         (let ((%din-k (length %din-p)))
				                           (%probe-file
				                            (cond ((= %din-k 0) ".")
				                                  ((and (> %din-k 1) (char= (char %din-p (- %din-k 1)) #\\/))
				                                   (subseq %din-p 0 (- %din-k 1)))
				                                  (t %din-p)))))))
				        (and %din-y (list %din-y)))))
				""");
		// %directory-subdirs: the subdirectories of one prefix, a link to a directory
		// among them -- a WASM listing reports the link, not its target, so an entry
		// listed without a slash that is a link is asked where it leads.
		SOURCES.put(LispNames.DIRECTORY_SUBDIRS, """
				(defun %directory-subdirs (%dsd-base)
				  (declare (optimize (speed 0)))
				  (let ((%dsd-e (%list-directory (if (string= %dsd-base "") "." %dsd-base)))
				        (%dsd-acc nil))
				    (dolist (%dsd-x (cdr %dsd-e))
				      (if (char= (char %dsd-x (- (length %dsd-x) 1)) #\\/)
				          (setq %dsd-acc (cons %dsd-x %dsd-acc))
				          (let ((%dsd-p (concatenate 'string %dsd-base %dsd-x)))
				            (when (%read-link %dsd-p)
				              (let ((%dsd-k (%probe-file %dsd-p)))
				                (when (and %dsd-k (char= (char %dsd-k (- (length %dsd-k) 1)) #\\/))
				                  (setq %dsd-acc (cons (concatenate 'string %dsd-x "/") %dsd-acc))))))))
				    (sort %dsd-acc #'string<)))
				""");
		SOURCES.put(LispNames.PATH_DIR_PARTS, """
				(defun %path-dir-parts (%pdp-d)
				  (declare (optimize (speed 0)))
				  (let ((%pdp-acc nil) (%pdp-start 0))
				    (dotimes (%pdp-i (length %pdp-d))
				      (when (char= (char %pdp-d %pdp-i) #\\/)
				        (when (> %pdp-i %pdp-start)
				          (setq %pdp-acc (cons (subseq %pdp-d %pdp-start %pdp-i) %pdp-acc)))
				        (setq %pdp-start (+ %pdp-i 1))))
				    (reverse %pdp-acc)))
				""");
		// %wild-dirs: the directory-component half of the walk. ** contributes the base
		// ITSELF before descending, which is what makes :wild-inferiors match zero levels
		// -- (directory "a/**/*.lisp") answers the files directly in a/ as well as those
		// below it, exactly as SBCL does. Any other wild component descends exactly one
		// level, matched by the same %wild-match the name component uses. The recursion
		// terminates because %directory-subdirs only ever answers entries the host
		// reports below the base.
		SOURCES.put(LispNames.WILD_DIRS, """
				(defun %wild-dirs (%wd-base %wd-comps)
				  (declare (optimize (speed 0)))
				  (if (null %wd-comps)
				      (list %wd-base)
				      (let ((%wd-c (car %wd-comps)) (%wd-rest (cdr %wd-comps)))
				        (cond ((string= %wd-c "**")
				               (let ((%wd-acc (%wild-dirs %wd-base %wd-rest)))
				                 (dolist (%wd-s (%directory-subdirs %wd-base))
				                   (setq %wd-acc
				                         (append %wd-acc
				                                 (%wild-dirs (concatenate 'string %wd-base %wd-s)
				                                             %wd-comps))))
				                 %wd-acc))
				              ((%wild-component-p %wd-c)
				               (let ((%wd-acc nil))
				                 (dolist (%wd-s (%directory-subdirs %wd-base))
				                   (when (%wild-match %wd-c (subseq %wd-s 0 (- (length %wd-s) 1)))
				                     (setq %wd-acc
				                           (append %wd-acc
				                                   (%wild-dirs (concatenate 'string %wd-base %wd-s)
				                                               %wd-rest)))))
				                 %wd-acc))
				              (t (%wild-dirs (concatenate 'string %wd-base %wd-c "/") %wd-rest))))))
				""");
		// directory: the pathspec made absolute (%absolute-path) and its . and .. taken
		// out by SPELLING before anything is listed -- SBCL reads lk/../ as the directory
		// holding lk in both :resolve-symlinks modes, where truename would follow lk --
		// then split at its last slash into the directory walk and the name match.
		SOURCES.put(LispNames.DIRECTORY, """
				(defun directory (%dir-spec &key ((:resolve-symlinks %dir-rs) t))
				  (let* ((%dir-p (%real-path (%absolute-path (namestring %dir-spec)) t))
				         (%dir-s (position #\\/ %dir-p :from-end t))
				         (%dir-d (if %dir-s (subseq %dir-p 0 (+ %dir-s 1)) ""))
				         (%dir-n (if %dir-s (subseq %dir-p (+ %dir-s 1)) %dir-p))
				         (%dir-acc nil))
				    (dolist (%dir-e (sort (if (%wild-component-p %dir-d)
				                              (let ((%dir-m nil))
				                                (dolist (%dir-b (%wild-dirs
				                                                  (if (char= (char %dir-d 0) #\\/) "/" "")
				                                                  (%path-dir-parts %dir-d)))
				                                  (setq %dir-m
				                                        (append %dir-m (%directory-in %dir-b %dir-n %dir-rs))))
				                                %dir-m)
				                              (%directory-in %dir-d %dir-n %dir-rs))
				                          #'string<))
				      (unless (and %dir-acc (string= %dir-e (car %dir-acc)))
				        (setq %dir-acc (cons %dir-e %dir-acc))))
				    (mapcar #'pathname (nreverse %dir-acc))))
				""");
		// The dump behind uiop:dump-image (uiop-image.lisp): the interpreter compiles its
		// image through the command line (a Java built-in of the same name, ImageDump);
		// a compiled program has no compiler, so here it refuses before the protocol
		// runs.
		SOURCES.put(LispNames.DUMP_IMAGE_PRIMITIVE,
				"""
						(defun %dump-image (%dmp-file %dmp-executable %dmp-protocol)
						  (declare (ignore %dmp-file %dmp-executable %dmp-protocol))
						  (uiop/utility:not-implemented-error
						   "UIOP/IMAGE:DUMP-IMAGE"
						   "a compiled program has no compiler to dump an image with: dump it from the interpreter (rontolisp build SYSTEM, or asdf:make in a program rontolisp runs)"))
						""");
		// The uniqueness rule behind uiop:with-temporary-file: create the directory,
		// then draw random names until one names nothing. Deliberately NOT seeded from
		// the clock -- (random n) is the one entropy source every backend shares. The
		// name is PREFIX, the draw, SUFFIX and .TYPE, inside DIR (a directory's
		// namestring) unless PREFIX is an absolute path itself (upstream's
		// ensure-absolute-pathname of the prefix: cffi-toolchain names its temporary
		// beside the file it stands for).
		SOURCES.put(LispNames.TEMP_FILE_NAME, """
				(defun %temp-file-name (%tfn-dir %tfn-prefix %tfn-suffix %tfn-type)
				  (let* ((%tfn-p (or %tfn-prefix "tmp"))
				         (%tfn-b (if (and (plusp (length %tfn-p)) (char= (char %tfn-p 0) #\\/))
				                     %tfn-p
				                     (concatenate 'string %tfn-dir %tfn-p)))
				         (%tfn-e (concatenate 'string %tfn-suffix (if %tfn-type ".") %tfn-type))
				         (%tfn-n nil))
				    (ensure-directories-exist %tfn-b)
				    (do () (%tfn-n %tfn-n)
				      (let ((%tfn-c (concatenate 'string %tfn-b (write-to-string (random 1000000000)) %tfn-e)))
				        (unless (probe-file %tfn-c) (setq %tfn-n %tfn-c))))))
				""");
		// The uiop/stream designator tables (.kb/uiop.md): upstream defines
		// call-with-input and call-with-output but does NOT export them, so no
		// uiop resource may define them -- they live here, called by the
		// with-input / with-output Java expansions and by the exported designator
		// readers (input-string, output-string, eval-input) in uiop-stream.lisp.
		// A stream is used as-is, nil is the standard stream, t is the
		// terminal/console stream, a string is a string stream, a pathname is
		// opened. The string arm of the output side appends through the string's fill
		// pointer, as upstream's does.
		SOURCES.put(LispNames.CALL_WITH_INPUT_INTERNAL, """
				(defun %call-with-input (%cwi-input %cwi-function &key ((:keys %cwi-keys)))
				  (cond ((null %cwi-input) (funcall %cwi-function *standard-input*))
				        ((eql %cwi-input t) (funcall %cwi-function *terminal-io*))
				        ((streamp %cwi-input) (funcall %cwi-function %cwi-input))
				        ((stringp %cwi-input)
				         (with-input-from-string (%cwi-s %cwi-input)
				           (funcall %cwi-function %cwi-s)))
				        ((pathnamep %cwi-input)
				         (apply #'uiop/stream:call-with-input-file %cwi-input %cwi-function %cwi-keys))
				        (t (error "CALL-WITH-INPUT: invalid input designator ~S" %cwi-input))))
				""");
		SOURCES.put(LispNames.CALL_WITH_OUTPUT_INTERNAL, """
				(defun %call-with-output (%cwo-output %cwo-function &key ((:element-type %cwo-element-type) 'character))
				  (cond ((null %cwo-output)
				         (with-output-to-string (%cwo-s) (funcall %cwo-function %cwo-s)))
				        ((eql %cwo-output t) (funcall %cwo-function *standard-output*))
				        ((streamp %cwo-output) (funcall %cwo-function %cwo-output))
				        ((stringp %cwo-output)
				         (with-output-to-string (%cwo-s %cwo-output) (funcall %cwo-function %cwo-s)))
				        ((pathnamep %cwo-output)
				         (uiop/stream:call-with-output-file %cwo-output %cwo-function
				                                            :element-type %cwo-element-type))
				        (t (error "CALL-WITH-OUTPUT: invalid output designator ~S" %cwo-output))))
				""");
		SOURCES.put(LispNames.CHAR_NAME, """
				(defun char-name (c)
				  (let ((cp (char-code (%check-character c 'char-name))))
				    (cond ((= cp 32) "Space")
				          ((= cp 10) "Newline")
				          ((= cp 9) "Tab")
				          ((= cp 13) "Return")
				          ((= cp 12) "Page")
				          ((= cp 8) "Backspace")
				          ((= cp 0) "Null")
				          ((= cp 127) "Rubout")
				          ((or (< cp 32) (> cp 126))
				           (let ((digits "0123456789ABCDEF"))
				             (labels ((hex (n acc)
				                        (if (and (= n 0) (>= (length acc) 4))
				                            (concatenate 'string "U+" acc)
				                            (hex (floor n 16)
				                                 (concatenate 'string
				                                              (subseq digits (mod n 16) (+ (mod n 16) 1))
				                                              acc)))))
				               (hex cp ""))))
				          (t nil))))
				""");
		// name-char: the inverse of char-name, compared with string-equal -- the names
		// char-name answers, the reader's Linefeed and Nul, and U and hex digits with a +
		// between or without; any other string, a one-character one included, names no
		// character.
		SOURCES.put(LispNames.NAME_CHAR, """
				(defun name-char (name)
				  (let ((s (%string name)))
				    (cond ((string-equal s "Space") (code-char 32))
				          ((or (string-equal s "Newline") (string-equal s "Linefeed")) (code-char 10))
				          ((string-equal s "Tab") (code-char 9))
				          ((string-equal s "Return") (code-char 13))
				          ((string-equal s "Page") (code-char 12))
				          ((string-equal s "Backspace") (code-char 8))
				          ((or (string-equal s "Null") (string-equal s "Nul")) (code-char 0))
				          ((string-equal s "Rubout") (code-char 127))
				          ((and (> (length s) 1) (char-equal (char s 0) #\\U))
				           (let ((digits (subseq s (if (char= (char s 1) #\\+) 2 1))))
				             (if (and (> (length digits) 0)
				                      (every (lambda (c) (digit-char-p c 16)) digits))
				                 (let ((cp (parse-integer digits :radix 16)))
				                   (if (< cp char-code-limit) (code-char cp) nil))
				                 nil)))
				          (t nil))))
				""");
		// %octets-join: a list of (unsigned-byte 8) vectors -> ONE packed vector holding
		// them in order. The blit every drain of an octet-chunk stream needs (read-all
		// below, %http-drain in http-server.lisp): the chunks are collected and blitted
		// once rather than concatenated as they arrive, so a body pulled in n chunks
		// costs one copy, not n -- and a single chunk (the JVM's fetch answers its whole
		// body as one) costs none. The per-chunk copy is `replace`: native on the
		// interpreter (an interpreted per-byte loop over a document-sized body cost
		// seconds), and on wasm the destination is provably an array so the site calls
		// the narrow %replace-runtime-array arm (.kb/sequence-op-runtimes.md; measured
		// +0.5 KB on a serve component). http-server.lisp's %http-octets-join is the
		// same defun again, because that library is prelude-free by rule.
		SOURCES.put(LispNames.OCTETS_JOIN_INTERNAL, """
				(defun rontolisp::%octets-join (chunks total)
				  (if (and chunks (null (cdr chunks)))
				      (car chunks)
				      (let ((out (make-array total :element-type '(unsigned-byte 8))) (k 0))
				        (dolist (v chunks)
				          (replace out v :start1 k)
				          (setq k (+ k (length v))))
				        out)))
				""");
		// %octets-to-string: an (unsigned-byte 8) vector -> the string its UTF-8 bytes
		// spell, LENIENTLY: a byte that leads no valid sequence, and a sequence the
		// vector truncates, become their own characters, so malformed input never
		// signals -- the rule http-server.lisp's request decoder applies, so a body
		// decodes the same whichever transport carried it. The interpreter mirrors this
		// in Java arm for arm (Environment); the compile paths compile this defun.
		//
		// The per-byte loop is the FALLBACK, for a GENERAL array only.
		// %octets-to-string-packed is native on every backend and answers every packed
		// octet vector -- every HTTP body -- itself: valid UTF-8 by a platform decode (a
		// validate-then-array.copy on wasm) and malformed bytes by a native transcode of
		// these same arms. A compiled per-byte loop cost ~350-700 ns a byte, and a
		// --native output reading a 256 MiB binary body exhausted the GC heap after
		// ~65 s (.kb/fetch-http.md). The native arms are pinned against these by
		// LispPreludeLibraryTest (the interpreter's mirror) and the compiled
		// octetsDecodeNativelyWhetherOrNotTheBytesAreUtf8 tests (the JVM and wasm
		// transcodes, case for case).
		//
		// The 4-byte arm re-tests the code point it just assembled: an #xF5.. lead, and
		// an #xF4 one whose continuation carries the sequence past U+10FFFF, spell no
		// character at all, so they take the "own character" arm like any other byte
		// that leads nothing. Without that test the arm handed code-char a value outside
		// the Unicode range, and the backends disagreed about what that meant -- a hard
		// error on the JVM (which is the one thing this decoder promises never to do),
		// an out-of-range character on wasm, while the interpreter's Java mirror had the
		// range test all along (Character.isValidCodePoint).
		SOURCES.put(LispNames.OCTETS_TO_STRING_INTERNAL, """
				(defun rontolisp::%octets-to-string (v)
				  (declare (optimize (speed 0)))
				  (or
				   (rontolisp::%octets-to-string-packed v)
				   (let ((n (length v)))
				     (declare (type (signed-byte 31) n))
				     (with-output-to-string (s)
				       (let ((i 0))
				         (declare (type (signed-byte 31) i))
				         (while (< i n)
				           (let* ((b (aref v i))
				                  (high (>= b #xC0))
				                  (b1 (if (and high (< (+ i 1) n)) (aref v (+ i 1)) nil))
				                  (b2 (if (and b1 (< (+ i 2) n)) (aref v (+ i 2)) nil))
				                  (b3 (if (and b2 (< (+ i 3) n)) (aref v (+ i 3)) nil)))
				             (cond ((and b1 (< b #xE0))
				                    (write-char
				                     (code-char (logior (ash (logand b #x1F) 6) (logand b1 #x3F)))
				                     s)
				                    (setq i (+ i 2)))
				                   ((and b2 (>= b #xE0) (< b #xF0))
				                    (write-char (code-char
				                                 (logior (ash (logand b #x0F) 12)
				                                         (ash (logand b1 #x3F) 6)
				                                         (logand b2 #x3F))) s)
				                    (setq i (+ i 3)))
				                   ((and b3 (>= b #xF0) (< b #xF8))
				                    (let ((cp (logior (ash (logand b #x07) 18)
				                                      (ash (logand b1 #x3F) 12)
				                                      (ash (logand b2 #x3F) 6)
				                                      (logand b3 #x3F))))
				                      (if (<= cp #x10FFFF)
				                          (progn (write-char (code-char cp) s)
				                                 (setq i (+ i 4)))
				                          (progn (write-char (code-char b) s)
				                                 (setq i (+ i 1))))))
				                   (t
				                    (write-char (code-char b) s)
				                    (setq i (+ i 1)))))))))))
				""");
		// rontolisp:octets-to-string: the PUBLIC name for the decoder above.
		// A thin delegator, not a second definition -- the lenient policy (an
		// (unsigned-byte 8) vector, never nil, never signals; a byte that leads no
		// valid sequence, one a shorter prefix truncates, and one whose 4-byte
		// assembly falls outside the Unicode range all decode to their OWN byte value
		// as a character) is %octets-to-string's alone, so the http body / read-all /
		// fetch call sites and a user program calling this name see the identical
		// answer for the identical bytes on every backend. Overlong and
		// surrogate-encoding sequences are NOT rejected by the lenient fallback (only
		// the strict fast path -- a platform decoder -- refuses them, and refusing
		// silently falls through to the lenient arm), so they decode to the code
		// point their bits assemble rather than to their own bytes; a rontolisp
		// CHARACTER has no narrower range than any other code point
		// (.kb/characters-code-points.md), so a decoded surrogate is not itself an
		// error here. Pinned by ci-spec `octets-string-conversions`.
		SOURCES.put(LispNames.OCTETS_TO_STRING, """
				(defun rontolisp:octets-to-string (octets)
				  (rontolisp::%octets-to-string octets))
				""");
		// %octets-to-string-replacing: the octets of V from START below END decoded as
		// the JDK's new String(bytes, UTF_8) decodes them -- each malformed sequence ONE
		// U+FFFD, as many octets per replacement as that decoder is seen to take (the
		// Unicode standard's maximal subpart, an encoded surrogate whole), and a
		// sequence the range ends inside one -- the decoding the Clojure front end's
		// text of octets
		// takes (a reader over a fetched reply, slurp, String. of a byte array), where
		// %octets-to-string above keeps a malformed octet as its own character. Every
		// well-formed run -- what a strict validator accepts, which every decoder reads
		// alike -- goes to that native decoder, so a valid body costs one validating pass
		// here; only a malformed sequence is decided in Lisp. The interpreter binds the
		// name to the JDK decoder itself (Environment) and never loads this one;
		// LispPreludeLibraryTest pins the two against each other.
		SOURCES.put(LispNames.OCTETS_TO_STRING_REPLACING_INTERNAL, """
				(defun rontolisp::%octets-to-string-replacing (v start end)
				  (let ((good (rontolisp::%utf-8-well-formed-end v start end)))
				    (if (= good end)
				        (rontolisp::%octets-to-string
				         (if (and (= start 0) (= end (length v))) v (subseq v start end)))
				        (let ((out (make-string-output-stream)) (i start))
				          (loop
				            (if (> good i)
				                (write-string (rontolisp::%octets-to-string (subseq v i good)) out))
				            (if (>= good end) (return nil))
				            (write-char (code-char 65533) out)
				            (setq i (+ good (rontolisp::%utf-8-malformed-length v good end)))
				            (setq good (rontolisp::%utf-8-well-formed-end v i end)))
				          (get-output-stream-string out)))))
				(defun rontolisp::%utf-8-sequence-length (b)
				  ;; The octets of the sequence the lead octet B starts in the Unicode
				  ;; standard's table of well-formed UTF-8 (Table 3-7), 0 when none does.
				  (cond ((< b 194) 0) ((< b 224) 2) ((< b 240) 3) ((< b 245) 4) (t 0)))
				(defun rontolisp::%utf-8-second-octet-p (b b1 surrogates)
				  ;; Whether B1 may follow the lead octet B: the table's second column, which
				  ;; narrows the continuation range after E0 and F0 (no overlong form), F4
				  ;; (nothing past U+10FFFF) and ED (no surrogate, unless SURROGATES).
				  (and (>= b1 (cond ((= b 224) 160) ((= b 240) 144) (t 128)))
				       (<= b1 (cond ((and (= b 237) (not surrogates)) 159) ((= b 244) 143) (t 191)))))
				(defun rontolisp::%utf-8-well-formed-end (v start end)
				  ;; The index of the first octet from START below END at which no
				  ;; well-formed sequence starts (a malformed one, or one the range ends
				  ;; inside), END when there is none.
				  (let ((i start))
				    (loop
				      (if (>= i end) (return end))
				      (let ((b (aref v i)))
				        (if (< b 128)
				            (setq i (+ i 1))
				            (let ((n (rontolisp::%utf-8-sequence-length b)))
				              (if (or (= n 0) (> (+ i n) end)) (return i))
				              (if (or (not (rontolisp::%utf-8-second-octet-p b (aref v (+ i 1)) nil))
				                      (and (> n 2) (/= (logand (aref v (+ i 2)) 192) 128))
				                      (and (> n 3) (/= (logand (aref v (+ i 3)) 192) 128)))
				                  (return i))
				              (setq i (+ i n))))))))
				(defun rontolisp::%utf-8-malformed-length (v i end)
				  ;; How many octets ONE U+FFFD stands for at I, where no well-formed
				  ;; sequence starts: the longest run from I that begins one of the table's
				  ;; sequences, the octet at I alone when nothing does -- the "maximal
				  ;; subpart" the Unicode standard recommends replacing as a unit, the range's
				  ;; end cutting it like any other octet. One thing is not the standard's: a
				  ;; JDK's decoder was seen to take an encoded surrogate as begun, and whole,
				  ;; as one sequence (ED A0 80 is one U+FFFD, not three), so the second octet
				  ;; after ED is admitted through BF here.
				  (let ((b (aref v i)) (k 1))
				    (let ((n (rontolisp::%utf-8-sequence-length b)))
				      (if (and (> n 0) (< (+ i 1) end)
				               (rontolisp::%utf-8-second-octet-p b (aref v (+ i 1)) t))
				          (progn
				            (setq k 2)
				            (loop
				              (if (or (>= k n) (>= (+ i k) end)
				                      (/= (logand (aref v (+ i k)) 192) 128))
				                  (return nil))
				              (setq k (+ k 1))))))
				    k))
				""");
		// rontolisp:string-to-octets: the encoder half. Total over every CHARACTER
		// value -- 0 to #x10FFFF, surrogates included -- so unlike the decoder it has
		// no malformed case to pin: every code point has exactly one (shortest, i.e.
		// non-overlong) UTF-8 encoding. Round-trips through octets-to-string for
		// every well-formed input; the reverse round-trip (octets-to-string then
		// string-to-octets) only reproduces the original bytes when they were already
		// a well-formed, non-overlong encoding -- a malformed byte decodes to a
		// character whose canonical re-encoding can differ in length from the byte it
		// came from, which is exactly the signal examples/llm/llm.lisp's
		// streaming printer uses to tell a still-arriving multi-byte character from a
		// finished one.
		SOURCES.put(LispNames.STRING_TO_OCTETS, """
				(defun rontolisp:string-to-octets (string)
				  (let ((%s2o-bytes nil))
				    (dotimes (%s2o-i (length string))
				      (let ((%s2o-c (char-code (char string %s2o-i))))
				        (cond ((< %s2o-c #x80) (push %s2o-c %s2o-bytes))
				              ((< %s2o-c #x800)
				               (push (logior #xC0 (ash %s2o-c -6)) %s2o-bytes)
				               (push (logior #x80 (logand %s2o-c #x3F)) %s2o-bytes))
				              ((< %s2o-c #x10000)
				               (push (logior #xE0 (ash %s2o-c -12)) %s2o-bytes)
				               (push (logior #x80 (logand (ash %s2o-c -6) #x3F)) %s2o-bytes)
				               (push (logior #x80 (logand %s2o-c #x3F)) %s2o-bytes))
				              (t
				               (push (logior #xF0 (ash %s2o-c -18)) %s2o-bytes)
				               (push (logior #x80 (logand (ash %s2o-c -12) #x3F)) %s2o-bytes)
				               (push (logior #x80 (logand (ash %s2o-c -6) #x3F)) %s2o-bytes)
				               (push (logior #x80 (logand %s2o-c #x3F)) %s2o-bytes)))))
				    (setq %s2o-bytes (nreverse %s2o-bytes))
				    (let ((%s2o-out (make-array (length %s2o-bytes) :element-type '(unsigned-byte 8)))
				          (%s2o-k 0))
				      (dolist (%s2o-b %s2o-bytes %s2o-out)
				        (setf (aref %s2o-out %s2o-k) %s2o-b)
				        (setq %s2o-k (+ %s2o-k 1))))))
				""");
		// read-all: the stream drained into ONE string. A STRING passes through: a body
		// that has already fully arrived (the declared absent-body default, a user
		// plist) is its own drained value, so the one drain spelling works whatever
		// shape :body took. String chunks (a guest make-stream) are concatenated
		// through a string output stream rather than pairwise (that is quadratic in the
		// body size); OCTET chunks -- what every HTTP body stream answers, so a relayed
		// body crosses byte-exact -- are joined once and UTF-8 decoded, which is what
		// keeps a document-shaped consumer reading text off a byte stream. A stream
		// mixing the two kinds is an error rather than a guess. The chunk list is dropped
		// once joined, so a body's octets are held once, not twice, while the decode
		// builds the string (.kb/fetch-http.md, "--native").
		SOURCES.put(LispNames.READ_ALL, """
				(rontolisp:async-defun rontolisp:read-all (s)
				  (if (stringp s)
				      s
				      (let ((chunks nil) (octets nil) (text nil) (total 0)
				            (chunk (rontolisp:await (rontolisp:stream-read s))))
				        (while chunk
				          (if (stringp chunk) (setq text t) (setq octets t))
				          (setq total (+ total (length chunk)))
				          (setq chunks (cons chunk chunks))
				          (setq chunk (rontolisp:await (rontolisp:stream-read s))))
				        (setq chunks (nreverse chunks))
				        (cond ((and octets text)
				               (error "read-all: the stream mixes string and octet chunks"))
				              (octets
				               (let ((joined (rontolisp::%octets-join chunks total)))
				                 (setq chunks nil)
				                 (rontolisp::%octets-to-string joined)))
				              (t
				               (with-output-to-string (out)
				                 (dolist (c chunks) (write-string c out))))))))
				""");
		// The future-as-value combinator quartet (rontolisp:then / then* / catch /
		// finally): each returns a FRESH future that composes the input future's
		// settlement. Implemented in Lisp over async-lambda + await + handler-case +
		// unwind-protect, so every backend supports them identically (the WASM EH mode
		// gate flips automatically because handler-case/unwind-protect head symbols land
		// in the AST via the splice, and --no-gc rejects the surface by name).
		//
		// Non-future first argument is a type-error expecting (SATISFIES
		// RONTOLISP:FUTUREP)
		// -- no JS-style auto-coercion to a resolved promise (users write
		// (funcall (async-lambda () v)) for that).
		SOURCES.put(LispNames.THEN, """
				(defun rontolisp:then (%rl-then-fut %rl-then-fn)
				  (unless (rontolisp:futurep %rl-then-fut)
				    (%operand-type-error %rl-then-fut 'then '(satisfies rontolisp:futurep)))
				  (funcall (rontolisp:async-lambda ()
				             (funcall %rl-then-fn (rontolisp:await %rl-then-fut)))))
				""");
		// then* with no callbacks returns the input future unchanged -- degenerate
		// identity, documented as such. With callbacks it threads each function's
		// (auto-flattened via await) result to the next stage.
		SOURCES.put(LispNames.THEN_STAR, """
				(defun rontolisp:then* (%rl-thens-fut &rest %rl-thens-fns)
				  (unless (rontolisp:futurep %rl-thens-fut)
				    (%operand-type-error %rl-thens-fut 'then* '(satisfies rontolisp:futurep)))
				  (if (null %rl-thens-fns)
				      %rl-thens-fut
				      (funcall (rontolisp:async-lambda ()
				                 (let ((%rl-thens-v (rontolisp:await %rl-thens-fut)))
				                   (dolist (%rl-thens-fn %rl-thens-fns)
				                     (setq %rl-thens-v (rontolisp:await
				                                        (funcall %rl-thens-fn %rl-thens-v))))
				                   %rl-thens-v)))))
				""");
		// catch: JS-style single-handler on the error channel. The value-shaped
		// counterpart to (handler-case (await f) (some-type (c) ...)) already exists
		// lexically -- this operator is only the value combinator you attach when the
		// future crosses a boundary. A handler that itself signals produces a future
		// carrying THAT condition.
		SOURCES.put(LispNames.CATCH, """
				(defun rontolisp:catch (%rl-catch-fut %rl-catch-handler)
				  (unless (rontolisp:futurep %rl-catch-fut)
				    (%operand-type-error %rl-catch-fut 'catch '(satisfies rontolisp:futurep)))
				  (funcall (rontolisp:async-lambda ()
				             (handler-case (rontolisp:await %rl-catch-fut)
				               (error (%rl-catch-c) (funcall %rl-catch-handler %rl-catch-c))))))
				""");
		// finally: runs the thunk exactly once on either channel; the original outcome
		// carries through (a thunk-raised condition replaces it, per unwind-protect).
		SOURCES.put(LispNames.FINALLY, """
				(defun rontolisp:finally (%rl-fin-fut %rl-fin-thunk)
				  (unless (rontolisp:futurep %rl-fin-fut)
				    (%operand-type-error %rl-fin-fut 'finally '(satisfies rontolisp:futurep)))
				  (funcall (rontolisp:async-lambda ()
				             (unwind-protect (rontolisp:await %rl-fin-fut)
				               (funcall %rl-fin-thunk)))))
				""");
		SOURCES.put(LispNames.PLIST_HASH_TABLE, """
				(defun rontolisp:plist-hash-table (plist &rest hash-table-initargs)
				  (let ((table (apply #'make-hash-table hash-table-initargs)))
				    (do ((tail plist (cddr tail)))
				        ((null tail) table)
				      (setf (gethash (car tail) table) (cadr tail)))))
				""");
		putTablesOfOneTest(LispNames.PLIST_HASH_TABLE);
		SOURCES.put(LispNames.HASH_TABLE_PLIST, """
				(defun rontolisp:hash-table-plist (table)
				  (let ((%htp-acc nil))
				    (maphash (lambda (k v) (setq %htp-acc (cons k (cons v %htp-acc)))) table)
				    %htp-acc))
				""");
		SOURCES.put(LispNames.ALIST_HASH_TABLE, """
				(defun rontolisp:alist-hash-table (alist &rest hash-table-initargs)
				  (let ((table (apply #'make-hash-table hash-table-initargs)))
				    (dolist (cell alist)
				      (unless (nth-value 1 (gethash (car cell) table))
				        (setf (gethash (car cell) table) (cdr cell))))
				    table))
				""");
		putTablesOfOneTest(LispNames.ALIST_HASH_TABLE);
		SOURCES.put(LispNames.HASH_TABLE_ALIST, """
				(defun rontolisp:hash-table-alist (table)
				  (let ((%hta-acc nil))
				    (maphash (lambda (k v) (setq %hta-acc (cons (cons k v) %hta-acc))) table)
				    %hta-acc))
				""");
		// The alist <-> plist pair goes through no hash table, so unlike the four above
		// it is order-preserving in both directions, exactly like alexandria's.
		SOURCES.put(LispNames.ALIST_PLIST, """
				(defun rontolisp:alist-plist (alist)
				  (let ((%ap-acc nil))
				    (dolist (%ap-cell alist)
				      (setq %ap-acc (cons (cdr %ap-cell) (cons (car %ap-cell) %ap-acc))))
				    (nreverse %ap-acc)))
				""");
		SOURCES.put(LispNames.PLIST_ALIST, """
				(defun rontolisp:plist-alist (plist)
				  (let ((%pa-acc nil))
				    (do ((%pa-tail plist (cddr %pa-tail)))
				        ((null %pa-tail) (nreverse %pa-acc))
				      (setq %pa-acc (cons (cons (car %pa-tail) (cadr %pa-tail)) %pa-acc)))))
				""");
		SOURCES.put(LispNames.GET_SETF_EXPANSION, """
				(defun get-setf-expansion (place &optional env)
				  (if (consp place)
				      (let ((temps (mapcar (lambda (a) (gensym)) (cdr place)))
				            (store (gensym)))
				        (values temps
				                (cdr place)
				                (list store)
				                (list 'setf (cons (car place) temps) store)
				                (cons (car place) temps)))
				      (let ((store (gensym)))
				        (values nil nil (list store) (list 'setq place store) place))))
				""");
		// Universal time = seconds since 1900-01-01 00:00:00 GMT. Days go through the
		// era-based civil-date algorithm (proleptic Gregorian, exact for any year),
		// so both directions are pure integer arithmetic that every backend runs
		// identically. 25567 = days from 1900-01-01 to the 1970-01-01 pivot of the
		// civil-date algorithm.
		//
		// A missing time-zone is the LOCAL zone (CLHS 25.1.4.1), daylight saving time
		// included, asked of %local-time-offset through %local-zone -- the one
		// per-backend piece (.kb/time-environment-builtins.md). Its answer is the total
		// offset east of UTC in seconds, doubled, plus 1 under daylight saving time.
		// The time-zone a decode returns is the STANDARD zone (west-positive hours,
		// rational where the zone is), daylight-p saying whether the hour on top of it
		// is in effect -- CLHS's model, which assumes one hour of daylight saving, and
		// SBCL's answer. Encoding a local wall clock asks the zone twice, as SBCL does:
		// at the wall-clock hour read as UTC, then at the instant that first guess
		// names, so a time in a spring-forward gap or a fall-back overlap lands where
		// SBCL's does. The clamp keeps every host inside the range all of them can
		// answer (a JavaScript Date's, +-8.64e12 seconds).
		SOURCES.put(LispNames.LOCAL_ZONE_INTERNAL, """
				(defun %local-zone (universal-time)
				  (%local-time-offset (max -8640000000000
				                           (min 8640000000000 (- universal-time 2208988800)))))
				""");
		SOURCES.put(LispNames.ENCODE_UNIVERSAL_TIME, """
				(defun encode-universal-time (second minute hour date month year &optional time-zone)
				  (let* ((y (if (<= month 2) (- year 1) year))
				         (era (floor y 400))
				         (yoe (- y (* era 400)))
				         (mp (mod (+ month 9) 12))
				         (doy (+ (floor (+ (* 153 mp) 2) 5) (- date 1)))
				         (doe (+ (* yoe 365) (floor yoe 4) (- (floor yoe 100)) doy))
				         (days-1970 (+ (* era 146097) doe -719468))
				         (hour-start (+ (* (+ days-1970 25567) 86400) (* hour 3600)))
				         (local (+ hour-start (* minute 60) second)))
				    (if time-zone
				        (+ local (* time-zone 3600))
				        (- local
				           (floor (%local-zone (- local (floor (%local-zone hour-start) 2))) 2)))))
				""");
		SOURCES.put(LispNames.DECODE_UNIVERSAL_TIME, """
				(defun decode-universal-time (universal-time &optional time-zone)
				  (let* ((zone (if time-zone 0 (%local-zone universal-time)))
				         (daylight (oddp zone))
				         (east (if time-zone (- (* time-zone 3600)) (floor zone 2)))
				         (ut (+ universal-time east))
				         (days (floor ut 86400))
				         (secs (- ut (* days 86400)))
				         (z (+ (- days 25567) 719468))
				         (era (floor z 146097))
				         (doe (- z (* era 146097)))
				         (yoe (floor (- (+ doe (floor doe 36524))
				                        (+ (floor doe 1460) (floor doe 146096)))
				                     365))
				         (y (+ yoe (* era 400)))
				         (doy (- doe (+ (* 365 yoe) (floor yoe 4) (- (floor yoe 100)))))
				         (mp (floor (+ (* 5 doy) 2) 153))
				         (date (+ (- doy (floor (+ (* 153 mp) 2) 5)) 1))
				         (month (if (< mp 10) (+ mp 3) (- mp 9)))
				         (year (if (<= month 2) (+ y 1) y)))
				    (values (mod secs 60)
				            (mod (floor secs 60) 60)
				            (floor secs 3600)
				            date month year
				            (mod (+ (- days 25567) 3) 7)
				            daylight
				            (or time-zone (/ (- (if daylight 3600 0) east) 3600)))))
				""");
		SOURCES.put(LispNames.GET_DECODED_TIME, """
				(defun get-decoded-time () (decode-universal-time (get-universal-time)))
				""");
		// The environment-enquiry family (CLHS 25.1.5). Every one of them is a CONSTANT
		// per backend, so they are prelude defuns rather than per-backend built-ins, and
		// only machine-type actually differs between backends (through the
		// %target-machine-type primitive below). The choice of answers -- and why the
		// unknowable ones are nil rather than a fabricated string -- is
		// .kb/time-environment-builtins.md; a caller composing a User-Agent out of them
		// must not get a different string per backend by accident, which is why the
		// version is BAKED here from the compiling build rather than read at run time.
		SOURCES.put(LispNames.LISP_IMPLEMENTATION_TYPE, """
				(defun lisp-implementation-type () "rontolisp")
				""");
		SOURCES.put(LispNames.LISP_IMPLEMENTATION_VERSION,
				"(defun lisp-implementation-version () \"" + Version.getVersion() + "\")\n");
		// software-type: the SAME claim uiop/os makes unconditionally (os-unix-p is t,
		// operating-system is :unix -- every backend presents the POSIX-shaped file
		// model), so the CL spelling and the uiop one cannot contradict each other.
		SOURCES.put(LispNames.SOFTWARE_TYPE, """
				(defun software-type () "Unix")
				""");
		SOURCES.put(LispNames.SOFTWARE_VERSION, """
				(defun software-version () nil)
				""");
		// machine-type: the ABI the artifact targets, not the host CPU -- a class file
		// and a wasm module are both CPU-independent, which is the same reason
		// uiop:architecture answers :jvm / :wasm32 rather than the processor.
		SOURCES.put(LispNames.MACHINE_TYPE, """
				(defun machine-type () (%target-machine-type))
				""");
		SOURCES.put(LispNames.MACHINE_VERSION, """
				(defun machine-version () nil)
				""");
		SOURCES.put(LispNames.MACHINE_INSTANCE, """
				(defun machine-instance () nil)
				""");
		SOURCES.put(LispNames.SHORT_SITE_NAME, """
				(defun short-site-name () nil)
				""");
		SOURCES.put(LispNames.LONG_SITE_NAME, """
				(defun long-site-name () nil)
				""");
		// user-homedir-pathname: the HOME the process was started with, as a DIRECTORY
		// pathname (a trailing separator, per CLHS: the name and type components are
		// nil). The host argument is accepted and ignored -- there is one host. The root
		// when the variable is unset, as in a WASI module given no environment: CLHS has
		// a call without a host never answer nil.
		SOURCES.put(LispNames.USER_HOMEDIR_PATHNAME, """
				(defun user-homedir-pathname (&optional %uh-host)
				  (declare (ignore %uh-host))
				  (pathname (concatenate 'string (string-right-trim "/" (or (%host-getenv "HOME") "")) "/")))
				""");
		// copy-symbol: a fresh uninterned symbol of the same name. It inherits
		// make-symbol's identity deviation exactly -- two uninterned symbols of one name
		// are eq here, because a symbol IS its spelling and there is no intern table
		// (.kb/symbol-runtime-api.md) -- so the copy is not distinguishable from the
		// original's other copies. copy-props is accepted and ignored: there is no
		// (setf symbol-plist) to carry a plist across.
		SOURCES.put(LispNames.COPY_SYMBOL, """
				(defun copy-symbol (%cs-symbol &optional %cs-copy-props)
				  (declare (ignore %cs-copy-props))
				  (make-symbol (%symbol-name %cs-symbol)))
				""");
		// invoke-debugger: there is no debugger to enter on any backend, and CLHS says
		// invoke-debugger never returns, so the honest implementation is to signal the
		// condition unhandled -- which is what entering a debugger that the user then
		// aborts amounts to here. Handlers established OUTSIDE the caller still see it,
		// which is CL's behaviour for a condition the debugger is entered on. A hook runs
		// first, with the variable bound to nil (CLHS).
		SOURCES.put(LispNames.INVOKE_DEBUGGER, """
				(defun invoke-debugger (%id-condition)
				  (let ((%id-hook *debugger-hook*))
				    (when %id-hook
				      (let ((*debugger-hook* nil))
				        (funcall %id-hook %id-condition %id-hook))))
				  (error %id-condition))
				""");
		// make-instances-obsolete: a compiled program's class tables are whole-program,
		// so
		// no instance is ever obsolete (the interpreter, which redefines classes form by
		// form, binds its own that updates them); the class is the answer either way.
		SOURCES.put(LispNames.MAKE_INSTANCES_OBSOLETE, """
				(defun make-instances-obsolete (%mio-class)
				  %mio-class)
				""");
		// compile-file / compile-file-pathname: there is no file compiler. The compile
		// backends compile a whole PROGRAM in one pass and a loaded file is spliced into
		// it, so no fasl is ever produced and no pathname names one -- which is also why
		// *compile-file-pathname* / *compile-file-truename* are permanently nil. Both
		// signal rather than answering a fabricated pathname for a file that will never
		// exist; nothing on any path calls them.
		SOURCES.put(LispNames.COMPILE_FILE, """
				(defun compile-file (%cf-input &rest %cf-options)
				  (declare (ignore %cf-input %cf-options))
				  (error "compile-file is not supported (no file compiler: a program is compiled whole)"))
				""");
		SOURCES.put(LispNames.COMPILE_FILE_PATHNAME, """
				(defun compile-file-pathname (%cfp-input &rest %cfp-options)
				  (declare (ignore %cfp-input %cfp-options))
				  (error "compile-file-pathname is not supported (no file compiler: nothing names its output)"))
				""");
		// rontolisp:random-bytes -- the public cryptographic-entropy API, one Lisp
		// definition over the per-backend %random-byte primitive (SecureRandom on the
		// interpreter/JVM, WASI random_get on both WASM backends).
		SOURCES.put(LispNames.RANDOM_BYTES, """
				(defun rontolisp:random-bytes (n)
				  (let ((%rb-out (make-array n)))
				    (dotimes (%rb-i n)
				      (setf (aref %rb-out %rb-i) (rontolisp::%random-byte)))
				    %rb-out))
				""");
		// rontolisp:unix-time -- the wall clock below the second, as local-time's
		// %get-current-time answers it: (values unix-seconds nanoseconds), over the
		// per-backend %unix-nano-time primitive.
		SOURCES.put(LispNames.UNIX_TIME, """
				(defun rontolisp:unix-time ()
				  (let ((%ut-ns (%unix-nano-time)))
				    (values (floor %ut-ns 1000000000) (mod %ut-ns 1000000000))))
				""");
	}

	/** Trees, numbers, sequences, sets, strings and characters. */
	private static void dataSources() {
		// subst walks the CDR direction with a loop like tree-equal below -- one frame
		// per
		// element is a StackOverflowError on an ordinary flat list. The structure-sharing
		// test the recursive body made is kept exactly: the spine cells are built
		// speculatively, but the chain is closed at the CELL of the last node whose CAR
		// differed (or at the end when the tail itself differs) and shares the original
		// rest, so an unchanged subtree -- including the spine suffix below the deepest
		// change -- comes back as-is and a tree with no match is returned identically.
		SOURCES.put(LispNames.SUBST_WALK, """
				(defun %subst-walk (%sw-new %sw-match %sw-tree)
				  (if (consp %sw-tree)
				      (let* ((%sw-head (cons nil nil)) (%sw-tail %sw-head) (%sw-p %sw-tree)
				             (%sw-changed nil) (%sw-link nil) (%sw-attach nil))
				        (while (and (consp %sw-p) (not (funcall %sw-match %sw-p)))
				          (let ((%sw-a (%subst-walk %sw-new %sw-match (car %sw-p))))
				            (let ((%sw-cell (cons %sw-a nil)))
				              (setf (cdr %sw-tail) %sw-cell)
				              (setq %sw-tail %sw-cell))
				            (unless (eq %sw-a (car %sw-p))
				              (setq %sw-changed t)
				              (setq %sw-link %sw-tail)
				              (setq %sw-attach (cdr %sw-p))))
				          (setq %sw-p (cdr %sw-p)))
				        (let ((%sw-d (if (consp %sw-p) %sw-new (%subst-walk %sw-new %sw-match %sw-p))))
				          (unless (eq %sw-d %sw-p)
				            (setq %sw-changed t)
				            (setq %sw-link %sw-tail)
				            (setq %sw-attach %sw-d))
				          (if %sw-changed
				              (progn (setf (cdr %sw-link) %sw-attach) (cdr %sw-head))
				              %sw-tree)))
				      (if (funcall %sw-match %sw-tree) %sw-new %sw-tree)))
				""");
		SOURCES.put(LispNames.SUBST, """
				(defun subst (new old tree &key test test-not key)
				  (%subst-walk new
				               (if test-not
				                   (lambda (%sb2-x)
				                     (not (funcall test-not old (if key (funcall key %sb2-x) %sb2-x))))
				                   (lambda (%sb2-x)
				                     (if (funcall (or test #'eql) old
				                                  (if key (funcall key %sb2-x) %sb2-x))
				                         t
				                         nil)))
				               tree))
				""");
		// The -if / -if-not spellings differ from subst only in the MATCH function they
		// hand the shared walk: the predicate over the (optionally keyed) subtree, taken
		// straight or negated. Nothing about the copying, the structure sharing or the
		// dotted-tail handling is restated.
		SOURCES.put(LispNames.SUBST_IF, """
				(defun subst-if (new predicate tree &key key)
				  (%subst-walk new
				               (lambda (%si-x)
				                 (if (funcall predicate (if key (funcall key %si-x) %si-x)) t nil))
				               tree))
				""");
		SOURCES.put(LispNames.SUBST_IF_NOT, """
				(defun subst-if-not (new predicate tree &key key)
				  (%subst-walk new
				               (lambda (%sn-x)
				                 (if (funcall predicate (if key (funcall key %sn-x) %sn-x)) nil t))
				               tree))
				""");
		// CLHS lets every n-prefixed operator of this chapter answer the non-destructive
		// result -- the destructive promise is a licence, not an obligation -- and the
		// walks above already SHARE every unchanged subtree, so an alias is not a stub:
		// it
		// is the same answer with the same sharing, reached without a second walk to
		// maintain. ANSI agrees by construction: its own tests call these through
		// nunion-with-copy / nset-difference-with-check, which copy first precisely
		// because an implementation may or may not mutate.
		SOURCES.put(LispNames.NSUBST, """
				(defun nsubst (new old tree &key test test-not key)
				  (subst new old tree :test test :test-not test-not :key key))
				""");
		SOURCES.put(LispNames.NSUBST_IF, """
				(defun nsubst-if (new predicate tree &key key)
				  (subst-if new predicate tree :key key))
				""");
		SOURCES.put(LispNames.NSUBST_IF_NOT, """
				(defun nsubst-if-not (new predicate tree &key key)
				  (subst-if-not new predicate tree :key key))
				""");
		// mismatch: the index INTO SEQUENCE1 of the first differing element, or nil
		// when the bounded subsequences match. Lite: :from-end is accepted and the
		// scan still runs forward (the returned index is then the forward one).
		// digit-char: the inverse of digit-char-p -- the (upper-case) character
		// denoting a weight in the radix, or nil when the weight is out of range. As in
		// sbcl the weight must be an unsigned-byte and the radix an (integer 2 36), the
		// weight refused first, each as a type-error over the argument as given.
		SOURCES.put(LispNames.DIGIT_CHAR, """
				(defun digit-char (weight &optional (radix 10))
				  (unless (and (integerp weight) (>= weight 0))
				    (error 'type-error :datum weight :expected-type 'unsigned-byte))
				  (unless (and (integerp radix) (<= 2 radix 36))
				    (error 'type-error :datum radix :expected-type '(integer 2 36)))
				  (if (< weight radix)
				      (if (< weight 10)
				          (code-char (+ (char-code #\\0) weight))
				          (code-char (+ (char-code #\\A) (- weight 10))))
				      nil))
				""");
		// decode-float: significand in [1/2, 1), exponent, sign -- CL's binary
		// decomposition. Halving/doubling by two is exact in binary floating point,
		// so the scaling loop introduces no rounding error on any backend. A NaN or
		// an infinity has no decomposition (x - x is not 0.0 for exactly those) and
		// is signalled -- the loop never ended on an infinity.
		SOURCES.put(LispNames.DECODE_FLOAT, """
				(defun decode-float (f)
				  (let ((x (abs (float f)))
				        (s (if (< f 0) -1.0 1.0))
				        (e 0))
				    (if (= x 0.0)
				        (values 0.0 0 s)
				        (progn
				          (unless (= (- x x) 0.0)
				            (error "decode-float of a non-finite float is undefined"))
				          (while (>= x 1.0) (setq x (/ x 2.0)) (setq e (+ e 1)))
				          (while (< x 0.5) (setq x (* x 2.0)) (setq e (- e 1)))
				          (values x e s)))))
				""");
		// logcount: the two's-complement population count -- 1 bits for a
		// non-negative integer, 0 bits for a negative one (so (logcount x) is
		// (logcount (lognot x)) for every integer). A negative operand is
		// complemented first; the loop then runs over the magnitude only.
		SOURCES.put(LispNames.LOGCOUNT, """
				(defun logcount (x)
				  (check-type x integer)
				  (if (< x 0)
				      (logcount (lognot x))
				      (let ((c 0))
				        (while (> x 0)
				          (setq c (+ c (logand x 1)))
				          (setq x (ash x -1)))
				        c)))
				""");
		// boole: the sixteen two-operand bit operations, chosen by a boole-*
		// constant. Each is one of the log* operators (or an operand, its
		// complement, 0 or -1), so it is exact for integers of any size wherever
		// those are. The dispatch compares against the constants by name, never
		// their values, which CLHS leaves to the implementation.
		SOURCES.put(LispNames.BOOLE, """
				(defun boole (op integer-1 integer-2)
				  (check-type integer-1 integer)
				  (check-type integer-2 integer)
				  (cond ((eql op boole-and) (logand integer-1 integer-2))
				        ((eql op boole-ior) (logior integer-1 integer-2))
				        ((eql op boole-xor) (logxor integer-1 integer-2))
				        ((eql op boole-eqv) (logeqv integer-1 integer-2))
				        ((eql op boole-nand) (lognand integer-1 integer-2))
				        ((eql op boole-nor) (lognor integer-1 integer-2))
				        ((eql op boole-andc1) (logandc1 integer-1 integer-2))
				        ((eql op boole-andc2) (logandc2 integer-1 integer-2))
				        ((eql op boole-orc1) (logorc1 integer-1 integer-2))
				        ((eql op boole-orc2) (logorc2 integer-1 integer-2))
				        ((eql op boole-1) integer-1)
				        ((eql op boole-2) integer-2)
				        ((eql op boole-c1) (lognot integer-1))
				        ((eql op boole-c2) (lognot integer-2))
				        ((eql op boole-clr) 0)
				        ((eql op boole-set) -1)
				        (t (error 'type-error :datum op
				                  :expected-type (list 'member boole-1 boole-2 boole-and boole-andc1
				                                       boole-andc2 boole-c1 boole-c2 boole-clr boole-eqv
				                                       boole-ior boole-nand boole-nor boole-orc1
				                                       boole-orc2 boole-set boole-xor)))))
				""");
		// integer-decode-float: like decode-float but the significand is an
		// integer -- f = significand * 2^exponent * sign, exactly, with the sign
		// an INTEGER (CLHS: a float sign is decode-float's business only). The
		// significand is scaled to exactly (float-precision f) bits -- 53 for a
		// normal double, fewer for a subnormal, whose true precision is shorter
		// (see float-precision below) -- never stripped of trailing factors of two
		// beyond that width: a normal double's significand always fills the full
		// 53 bits, even bits included, matching the fixed-width mantissa field
		// the hardware stores (the previous body stripped every
		// factor of two it could, answering 1 0 1.0 for 1.0d0 where SBCL answers
		// 4503599627370496 -52 1). Every intermediate is scalar-small (at most a
		// 53-bit significand), exact on the interpreter, the JVM and WASM-GC.
		// Zero decodes as 0, 0 and its sign; a non-finite float has no
		// decomposition and is signalled (x - x is 0.0 for every finite float and
		// NaN for an infinity or a NaN -- a NaN used to loop forever).
		SOURCES.put(LispNames.INTEGER_DECODE_FLOAT, """
				(defun integer-decode-float (f)
				  (check-type f float)
				  (if (= f 0.0)
				      (values 0 0 (if (< f 0) -1 1))
				      (if (not (= (- f f) 0.0))
				          (error "integer-decode-float of a non-finite float is undefined")
				          (let* ((a (abs f))
				                 (e 0)
				                 (digits (float-precision a))
				                 (hi (expt 2.0 digits))
				                 (lo (expt 2.0 (1- digits))))
				            (while (>= a hi)
				              (setq a (/ a 2.0))
				              (setq e (+ e 1)))
				            (while (< a lo)
				              (setq a (* a 2.0))
				              (setq e (- e 1)))
				            (values (truncate a) e (if (< f 0) -1 1))))))
				""");
		// float-sign: the sign of the first float as a float -- 1.0 or -1.0, or
		// the second float's magnitude with the first float's sign. A comparison
		// alone cannot see the sign of a zero, so a zero is divided into 1.0:
		// -0.0 answers negative infinity, +0.0 positive infinity. NaN compares
		// false both ways and answers positive.
		SOURCES.put(LispNames.FLOAT_SIGN, """
				(defun float-sign (f &optional (m 1.0))
				  (check-type f float)
				  (check-type m float)
				  (if (or (< f 0.0) (and (= f 0.0) (< (/ 1.0 f) 0.0)))
				      (- (abs m))
				      (abs m)))
				""");
		// float-digits: the number of radix-2 digits the representation uses,
		// including the implicit leading bit -- 53 for every float, a double,
		// whatever its value (CLHS; float-precision is the digits a value holds).
		SOURCES.put(LispNames.FLOAT_DIGITS, """
				(defun float-digits (f)
				  (check-type f float)
				  53)
				""");
		// float-precision: the number of significant radix-2 digits, including the
		// implicit leading bit -- 53 for every normal double. A zero has none; a
		// non-finite float keeps the representation width. A subnormal's
		// significand is shorter: doubling it up to [2^52, 2^53) (each doubling
		// exact in binary floating point) takes one shift per missing leading bit,
		// and the shifted value is the odd-free integer k * 2^(j - 1074) with 53
		// significant bits -- so k, the true significand, has 53 - (j - 1074) =
		// 1127 - j digits. At most 1126 shifts (the least positive double), every
		// intermediate scalar-small and exact on every backend.
		SOURCES.put(LispNames.FLOAT_PRECISION, """
				(defun float-precision (f)
				  (check-type f float)
				  (let ((a (abs f)))
				    (cond ((= a 0.0) 0)
				          ((not (= a a)) 53)
				          ((= (/ 1.0 a) 0.0) 53)
				          ((< a (expt 2.0 -1022))
				           (let ((j 0))
				             (while (< a (expt 2.0 52))
				               (setq a (* a 2.0))
				               (setq j (+ j 1)))
				             (- 1127 j)))
				          (t 53))))
				""");
		// ldb-test: T when any bit of the byte specifier's field is set -- the
		// negation of ldb's zero test. Going through ldb (not a hand-rolled
		// dpb spelling) dodges the deposit-field/dpb mix-up (dpb deposits
		// newbyte's LOW size bits, deposit-field its bits AT the
		// field); the inner ldb call validates the argument shapes.
		SOURCES.put(LispNames.LDB_TEST, """
				(defun ldb-test (bytespec integer)
				  (not (zerop (ldb bytespec integer))))
				""");
		// rationalize: the simplest rational within half a ulp of a float on either
		// side (so floating the answer reproduces the input), the integer or ratio
		// itself for an exact input. The float's exact value and ulp come from
		// integer-decode-float as integers, and the simplest rational in the
		// interval is the continued-fraction mediant (one floor jump per term,
		// never a unit walk). An integer-valued float answers its exact integer
		// (already a simplest rational, and the only one that round-trips by
		// construction) -- with no fraction involved this is exact on every
		// backend, and the check runs BEFORE integer-decode-float: since
		// that function answers a full-width (float-precision ax)-bit
		// significand instead of one stripped down to its odd part, an
		// integer-valued float's exponent is no longer reliably non-negative
		// (2.0 decodes to significand 4503599627370496 and exponent -51, not
		// significand 1 and exponent 1), so branching on the exponent's sign
		// would route ordinary whole-number floats through the fractional
		// interval search below with 53-bit-wide intermediates (which WASM-GC
		// wrapped until its ratio components became exact integers,
		// 2026-10-03). The round-trip postcondition on the fractional branch is
		// checked with the same float conversion the callers use; when it fails
		// the exact value is the answer.
		SOURCES.put(LispNames.RATIONALIZE,
				"""
						(defun rationalize (x)
						  (check-type x real)
						  (if (floatp x)
						      (if (= x 0.0)
						          0
						          (let ((ax (abs x)))
						            (unless (= (- ax ax) 0.0)
						              (error "rationalize of a non-finite float is undefined"))
						            (if (= (ftruncate ax) ax)
						                (if (< x 0) (- (truncate ax)) (truncate ax))
						                (multiple-value-bind (sig exp sign) (integer-decode-float ax)
						                  (let* ((u (if (< exp -1022) (/ (expt 2 1074)) (expt 2 (+ exp -53 (integer-length sig)))))
						                         (xc (/ sig (ash 1 (- exp))))
						                         (half (/ u 2))
						                         (r (labels ((simplest (lo hi)
						                                       (let ((flo (floor lo)))
						                                         (cond ((= flo lo) lo)
						                                               ((<= (1+ flo) hi) (1+ flo))
						                                               (t (+ flo (/ (simplest (/ (- hi flo)) (/ (- lo flo))))))))))
						                              (simplest (- xc half) (+ xc half)))))
						                    (if (= (float r ax) ax)
						                        (if (< x 0) (- r) r)
						                        (if (< x 0) (- xc) xc)))))))
						      x))
						""");
		// %decimal-double: the double nearest mantissa * 10^exponent, the Scheme and
		// Clojure readers' one decimal conversion. float of the exact rational rounds
		// once on every backend (LispRatio.ratioToDouble, the JVM's _ratToDouble,
		// WASM-GC's _rat_to_f64), so the readers agree with parseDouble. The bounds
		// only keep a huge exponent from building its power of ten: log10 of the
		// mantissa lies in [(bits - 1) * 0.30103, bits * 0.30103), so a value whose
		// lower bound reaches 10^309 is past the largest double and one whose upper
		// bound stays at 10^-325 is under half the smallest subnormal.
		SOURCES.put(LispNames.DECIMAL_DOUBLE_INTERNAL, """
				(defun %decimal-double (mantissa exponent)
				  (let ((bits (integer-length mantissa)))
				    (cond ((or (= mantissa 0) (<= (+ exponent (ceiling (* 302 bits) 1000)) -325)) 0.0d0)
				          ((>= (+ exponent (floor (* 301 (- bits 1)) 1000)) 309)
				           (%ieee754-double-from-bits (ash 2047 52)))
				          (t (float (* mantissa (expt 10 exponent)) 1.0d0)))))
				""");
		// A LIST operand is read through a cons cursor rather than indexed with elt --
		// elt on a list is an nth walk from the head, so the obvious loop is quadratic
		// (the same defect the replace list SOURCE arm and count-if-not already avoid).
		// The cursor is the map-into shape with the advance folded into the read:
		// (if (consp c) (prog1 (car c) (setq c (cdr c))) (elt seq i)). A NON-list
		// operand pins a nil cursor and keeps indexing. Both ranges are checked once,
		// before anything reads them (%check-bounds, subseq's type-error for a bad one,
		// a nil start included), so a list's cursor never runs out inside its window.
		// A range with no start supplied and no end is the whole sequence, inside it by
		// construction, so only a call spelling a bound pays the check: checked always,
		// a keyword-free mismatch of two short strings ran measurably slower on the JVM.
		// Folding the advance into the read is worth the prog1: a SEPARATE
		// (if (consp c) (cdr c) c) step costs a second consp call per element, which on
		// the interpreter's declined path (a string, where the cursor never fires)
		// measured +26%/+36% against +7%/+16% for this shape.
		SOURCES.put(LispNames.MISMATCH,
				"""
						(defun mismatch (seq1 seq2 &key (test #'eql) test-not key (start1 0 s1p) end1 (start2 0 s2p) end2 from-end)
						  (let ((seq1 (%check-sequence seq1 'mismatch))
						        (seq2 (%check-sequence seq2 'mismatch)))
						    (when (or s1p end1) (%check-bounds seq1 start1 end1))
						    (when (or s2p end2) (%check-bounds seq2 start2 end2))
						    (let* ((e1 (or end1 (length seq1)))
						           (e2 (or end2 (length seq2)))
						           (i (if from-end e1 start1))
						           (j (if from-end e2 start2))
						           (step (if from-end -1 1))
						           (ahead (if from-end -1 0))
						           (c1 (if (listp seq1)
						                   (if from-end (reverse (subseq seq1 start1 e1)) (nthcdr start1 seq1))
						                   nil))
						           (c2 (if (listp seq2)
						                   (if from-end (reverse (subseq seq2 start2 e2)) (nthcdr start2 seq2))
						                   nil))
						           (result nil)
						           (done nil))
						      (while (not done)
						        (let ((out1 (if from-end (<= i start1) (>= i e1)))
						              (out2 (if from-end (<= j start2) (>= j e2))))
						          (cond ((and out1 out2) (setq done t))
						                ((or out1 out2) (setq result i) (setq done t))
						                (t (let* ((a (if (consp c1)
						                                 (prog1 (car c1) (setq c1 (cdr c1)))
						                                 (elt seq1 (+ i ahead))))
						                          (b (if (consp c2)
						                                 (prog1 (car c2) (setq c2 (cdr c2)))
						                                 (elt seq2 (+ j ahead))))
						                          (x (if key (funcall key a) a))
						                          (y (if key (funcall key b) b)))
						                     (if (if test-not (not (funcall test-not x y)) (funcall test x y))
						                         (progn (setq i (+ i step)) (setq j (+ j step)))
						                         (progn (setq result i) (setq done t))))))))
						      result)))
						""");
		// copy-tree walks the CDR direction with a loop like tree-equal below -- the
		// recursive shape put one frame per element on the stack and a flat list of ten
		// thousand conses, an ordinary size, overflowed on every backend. Only the CAR
		// direction recurses, so the depth is the tree's nesting depth; the spine is
		// built forward from a dummy head and the non-cons tail is attached as-is.
		SOURCES.put(LispNames.COPY_TREE, """
				(defun copy-tree (tree)
				  (if (consp tree)
				      (let* ((head (cons nil nil)) (tail head) (p tree))
				        (while (consp p)
				          (let ((cell (cons (copy-tree (car p)) nil)))
				            (setf (cdr tail) cell)
				            (setq tail cell))
				          (setq p (cdr p)))
				        (setf (cdr tail) p)
				        (cdr head))
				      tree))
				""");
		// tree-equal: same SHAPE, leaves matching under :test / :test-not. A cons is
		// only ever equal to a cons -- the "exactly one side is a cons" arm is what stops
		// the walk from comparing a leaf with a subtree, and it is why the atom arm can
		// compare nil with nil (the end of two equally long lists) without a special
		// case. The CDR direction is a LOOP, not a recursion: recursing there costs one
		// frame per element, and two 10,000-element flat lists then overflow the stack
		// on every backend. Only the CAR direction recurses, so the depth is the tree's
		// nesting depth.
		SOURCES.put(LispNames.TREE_EQUAL, """
				(defun tree-equal (tree-1 tree-2 &key (test #'eql) test-not)
				  (labels ((leaf= (a b)
				             (if test-not
				                 (not (funcall test-not a b))
				                 (if (funcall test a b) t nil)))
				           (cmp (a b)
				             (let ((ok t)
				                   (done nil))
				               (while (not done)
				                 (cond ((and (consp a) (consp b))
				                        (if (cmp (car a) (car b))
				                            (progn (setq a (cdr a)) (setq b (cdr b)))
				                            (progn (setq ok nil) (setq done t))))
				                       ((or (consp a) (consp b)) (setq ok nil) (setq done t))
				                       (t (setq ok (leaf= a b)) (setq done t))))
				               ok)))
				    (cmp tree-1 tree-2)))
				""");
		// search: the same cons-cursor treatment as mismatch above, one level harder
		// because the inner walk RESTARTS at every outer position. The needle window
		// never moves, so its cursor is seeded once (h1) and copied into the inner loop;
		// the haystack's cursor advances one cdr per OUTER step (h2) and is likewise
		// copied for the inner walk. Two lists are therefore O(n*m) rather than
		// O(n^2*m). A non-list operand pins a nil cursor and reads through elt. Both
		// ranges are checked first when a bound is spelled, as mismatch's are.
		// :test-not is spelled out here (not defaulted into :test) so the precedence CLHS
		// leaves to the implementation matches every other scan in this codebase: a
		// :test spelled alongside it wins, and only an ABSENT :test falls back to the
		// (complemented) :test-not, then to eql (ANSI's search.order.2 and
		// search-list.16). SequenceScanFast.search already declines any keyword it does
		// not recognize, so a :test-not call simply falls through to this body -- no
		// change needed there. %string-search answers two plain strings with no element
		// loop where the backend has that arm (.kb/string-search-runtime.md); the loop
		// boxes two characters per position on wasm.
		SOURCES.put(LispNames.SEARCH, """
				(defun search (seq1 seq2 &key (start1 0 s1p) end1 (start2 0 s2p) end2 test test-not key from-end)
				  (let ((seq1 (%check-sequence seq1 'search))
				        (seq2 (%check-sequence seq2 'search)))
				    (when (or s1p end1) (%check-bounds seq1 start1 end1))
				    (when (or s2p end2) (%check-bounds seq2 start2 end2))
				    (let ((found (if (or test test-not key from-end)
				                     nil
				                     (%string-search seq1 seq2 start1 end1 start2 end2))))
				      (if found
				          (if (eql found -1) nil found)
				          (let* ((e2 (or end2 (length seq2)))
				                 (from start1)
				                 (w (- (or end1 (length seq1)) start1))
				                 (h1 (if (listp seq1) (nthcdr start1 seq1) nil))
				                 (h2 (if (listp seq2) (nthcdr start2 seq2) nil))
				                 (result nil))
				            (declare (type (signed-byte 31) e2 from w))
				            (do ((pos start2 (+ pos 1)))
				                ((or (> (+ pos w) e2) (and result (not from-end))) result)
				              (declare (type (signed-byte 31) pos))
				              (let ((ok t) (c1 h1) (c2 h2))
				                (do ((i 0 (+ i 1)))
				                    ((or (>= i w) (not ok)))
				                  (declare (type (signed-byte 31) i))
				                  (let ((a (if (consp c1)
				                               (prog1 (car c1) (setq c1 (cdr c1)))
				                               (elt seq1 (+ from i))))
				                        (b (if (consp c2)
				                               (prog1 (car c2) (setq c2 (cdr c2)))
				                               (elt seq2 (+ pos i)))))
				                    (let ((ka (if key (funcall key a) a))
				                          (kb (if key (funcall key b) b)))
				                      (unless (if test
				                                  (funcall test ka kb)
				                                  (if test-not (not (funcall test-not ka kb)) (eql ka kb)))
				                        (setq ok nil)))))
				                (setq h2 (if (consp h2) (cdr h2) h2))
				                (when ok (setq result pos)))))))))
				""");
		// count-if-not is count-if over the complemented predicate: count-if now carries
		// the whole keyword set itself (:key and CLHS 17.2.1's bounding keywords), so the
		// only thing left to spell here is the negation. :from-end is NOT a no-op for a
		// count -- it reverses the order the predicate and :key designator are called in,
		// which a side-effecting one sees (ANSI's count-list.9) -- so it is forwarded,
		// not swallowed. A nil :key is defaulted here because the expansion inlines the
		// designator and would call nil; a nil :start is forwarded, since it is no bound
		// and count-if refuses it.
		SOURCES.put(LispNames.COUNT_IF_NOT, """
				(defun count-if-not (predicate sequence &key from-end (start 0) end key)
				  (count-if (lambda (x) (not (funcall predicate x)))
				            (%check-sequence sequence 'count-if-not)
				            :key (if key key #'identity)
				            :start start :end end :from-end from-end))
				""");
		// set-exclusive-or: the symmetric difference. Both scans call the shared matcher
		// with the list-1 element FIRST, so an asymmetric :test/:test-not sees the same
		// argument order in either direction. The result lists the list-1-only elements
		// in order, then the list-2-only ones (CL leaves the order unspecified).
		SOURCES.put(LispNames.SET_XOR_MATCH, """
				(defun %set-xor-match (a b test test-not key)
				  (let ((ka (if key (funcall key a) a))
				        (kb (if key (funcall key b) b)))
				    (if test-not
				        (not (funcall test-not ka kb))
				        (if (funcall (or test #'eql) ka kb) t nil))))
				""");
		SOURCES.put(LispNames.SET_EXCLUSIVE_OR, """
				(defun set-exclusive-or (list-1 list-2 &key test test-not key)
				  (let ((list-1 (%check-list list-1 'set-exclusive-or))
				        (list-2 (%check-list list-2 'set-exclusive-or))
				        (out nil))
				    (dolist (a list-1)
				      (let ((found nil))
				        (dolist (b list-2)
				          (when (%set-xor-match a b test test-not key) (setq found t)))
				        (unless found (setq out (cons a out)))))
				    (dolist (b list-2)
				      (let ((found nil))
				        (dolist (a list-1)
				          (when (%set-xor-match a b test test-not key) (setq found t)))
				        (unless found (setq out (cons b out)))))
				    (nreverse out)))
				""");
		// The four n-prefixed set operations, aliases for the reason %subst-walk's
		// comment gives. union / intersection / set-difference are EXPANSIONS, so the
		// forwarded keyword values ride LispMacroExpander.KeywordTail's defaulting -- a
		// nil :test binds as eql, a nil :key as identity -- and only the :test-not arm
		// needs spelling out, since a :test spelled beside it would win.
		SOURCES.put(LispNames.NUNION, """
				(defun nunion (list-1 list-2 &key test test-not key)
				  (%check-list list-1 'nunion)
				  (%check-list list-2 'nunion)
				  (if test-not
				      (union list-1 list-2 :test-not test-not :key key)
				      (union list-1 list-2 :test test :key key)))
				""");
		SOURCES.put(LispNames.NINTERSECTION, """
				(defun nintersection (list-1 list-2 &key test test-not key)
				  (%check-list list-1 'nintersection)
				  (%check-list list-2 'nintersection)
				  (if test-not
				      (intersection list-1 list-2 :test-not test-not :key key)
				      (intersection list-1 list-2 :test test :key key)))
				""");
		SOURCES.put(LispNames.NSET_DIFFERENCE, """
				(defun nset-difference (list-1 list-2 &key test test-not key)
				  (%check-list list-1 'nset-difference)
				  (%check-list list-2 'nset-difference)
				  (if test-not
				      (set-difference list-1 list-2 :test-not test-not :key key)
				      (set-difference list-1 list-2 :test test :key key)))
				""");
		SOURCES.put(LispNames.NSET_EXCLUSIVE_OR, """
				(defun nset-exclusive-or (list-1 list-2 &key test test-not key)
				  (%check-list list-1 'nset-exclusive-or)
				  (%check-list list-2 'nset-exclusive-or)
				  (set-exclusive-or list-1 list-2 :test test :test-not test-not :key key))
				""");
		// The -if-not spellings of the alist/list scans: the -if operator over the
		// negated
		// predicate, forwarding :key. Written here rather than as three more expansions
		// for the reason count-if-not is -- the negation is the whole difference, and a
		// defun spells it once for all four backends. The duplicate :key ANSI passes
		// (member-if-not.order.2) needs no rule of its own: an ordinary call evaluates
		// every argument form in order and the lambda list takes the first.
		SOURCES.put(LispNames.MEMBER_IF_NOT, """
				(defun member-if-not (predicate list &key key)
				  (member-if (lambda (%mn-x) (not (funcall predicate %mn-x))) list :key key))
				""");
		SOURCES.put(LispNames.ASSOC_IF_NOT, """
				(defun assoc-if-not (predicate alist &key key)
				  (assoc-if (lambda (%an-x) (not (funcall predicate %an-x))) alist :key key))
				""");
		SOURCES.put(LispNames.RASSOC_IF_NOT, """
				(defun rassoc-if-not (predicate alist &key key)
				  (rassoc-if (lambda (%rn-x) (not (funcall predicate %rn-x))) alist :key key))
				""");
		// nbutlast is the one n-prefixed operator here that must really mutate: ANSI's
		// nbutlast.1 asserts the answer is eq to the argument AND that the argument's own
		// cells kept their identity. Length is counted first so a count past the end (or
		// a bignum one -- nbutlast.7 passes most-positive-fixnum + 1) decides without
		// walking, and the cut is a single rplacd on the last cell that survives.
		SOURCES.put(LispNames.NBUTLAST, """
				(defun nbutlast (%nb-list &optional (%nb-n 1))
				  (let ((%nb-len 0) (%nb-p (%check-list %nb-list 'nbutlast)))
				    (%check-count %nb-n 'nbutlast)
				    (while (consp %nb-p)
				      (setq %nb-len (+ %nb-len 1))
				      (setq %nb-p (cdr %nb-p)))
				    (if (>= %nb-n %nb-len)
				        nil
				        (let ((%nb-c %nb-list) (%nb-i (- (- %nb-len %nb-n) 1)))
				          (while (> %nb-i 0)
				            (setq %nb-c (cdr %nb-c))
				            (setq %nb-i (- %nb-i 1)))
				          (rplacd %nb-c nil)
				          %nb-list))))
				""");
		// list-length is length's circular-safe sibling: the tortoise/hare walk is what
		// lets it answer nil for a circular list in bounded time instead of hanging, and
		// the two consp guards are what make a dotted or non-list argument LIST-LENGTH's
		// type-error, naming the atom the walk met, rather than a silent count.
		SOURCES.put(LispNames.LIST_LENGTH, """
				(defun list-length (%ll-list)
				  (let ((%ll-n 0) (%ll-fast %ll-list) (%ll-slow %ll-list)
				        (%ll-done nil) (%ll-result nil))
				    (while (not %ll-done)
				      (cond ((null %ll-fast)
				             (setq %ll-result %ll-n)
				             (setq %ll-done t))
				            ((not (consp %ll-fast))
				             (%check-list %ll-fast 'list-length))
				            ((null (cdr %ll-fast))
				             (setq %ll-result (+ %ll-n 1))
				             (setq %ll-done t))
				            ((not (consp (cdr %ll-fast)))
				             (%check-list (cdr %ll-fast) 'list-length))
				            (t (setq %ll-fast (cdr (cdr %ll-fast)))
				               (setq %ll-slow (cdr %ll-slow))
				               (setq %ll-n (+ %ll-n 2))
				               (when (eq %ll-fast %ll-slow)
				                 (setq %ll-result nil)
				                 (setq %ll-done t)))))
				    %ll-result))
				""");
		// tailp: eq against every cons of the spine, eql against the DOTTED terminator --
		// which is X3J13's TAILP-NIL:T reading, and what makes (tailp 'e '(a b . e)) true
		// and (tailp "abcde" (list* 'a 'b (copy-seq "abcde"))) false.
		SOURCES.put(LispNames.TAILP, """
				(defun tailp (%tp-object %tp-list)
				  (do ((%tp-p %tp-list (cdr %tp-p)))
				      ((atom %tp-p) (if (eql %tp-p %tp-object) t nil))
				    (when (eq %tp-p %tp-object) (return t))))
				""");
		// get-properties answers THREE values -- the indicator found, its value, and the
		// tail of the plist starting at it -- so a caller can tell a stored nil from an
		// absent property, which is the whole reason it exists beside getf. A dotted
		// plist walks into (cdr <atom>) and signals there, exactly as CL requires.
		SOURCES.put(LispNames.GET_PROPERTIES, """
				(defun get-properties (%gp-plist %gp-indicators)
				  (do ((%gp-p %gp-plist (cdr (cdr %gp-p))))
				      ((atom %gp-p)
				       (if (null %gp-p)
				           (values nil nil nil)
				           (error 'type-error :datum %gp-p :expected-type 'list)))
				    (when (member (car %gp-p) %gp-indicators :test #'eq)
				      (return (values (car %gp-p) (car (cdr %gp-p)) %gp-p)))))
				""");
		// merge: the classic two-cursor walk, STABLE -- a tie takes from sequence-1,
		// which is what "(funcall predicate <sequence-2 element> <sequence-1 element>)"
		// decides: only a strictly-precedes answer moves the sequence-2 cursor. Both
		// inputs are read as lists and the result is built the way a map to a computed
		// type builds its own: a type of no sequence is a type-error over it.
		// Non-destructive, which CL permits.
		SOURCES.put(LispNames.MERGE, """
				(defun merge (result-type sequence-1 sequence-2 predicate &key key)
				  (let ((a (coerce sequence-1 'list))
				        (b (coerce sequence-2 'list))
				        (out nil))
				    (while (and a b)
				      (if (funcall predicate (if key (funcall key (car b)) (car b))
				                   (if key (funcall key (car a)) (car a)))
				          (progn (setq out (cons (car b) out)) (setq b (cdr b)))
				          (progn (setq out (cons (car a) out)) (setq a (cdr a)))))
				    (while a (setq out (cons (car a) out)) (setq a (cdr a)))
				    (while b (setq out (cons (car b) out)) (setq b (cdr b)))
				    (%list-as-sequence (nreverse out) result-type 'merge)))
				""");
		// The whole string comparison family walks ONE shared lexicographic loop:
		// %string-compare returns (order . mismatch-index), where order is -1/0/1 for
		// substring1 before/equal/after substring2 and mismatch-index is the index into
		// string1 of the first differing character (end1 when the substrings are equal,
		// which is what string<=/string>= must return). Each operator is then a one-line
		// test on the order, so the case-folding and the bounding-index handling exist
		// once instead of ten times. Iterative (not recursive) so comparing long strings
		// cannot exhaust the stack on any backend. Both ranges are checked once, before
		// the walk, string1's first: a bad one is subseq's type-error (%check-bounds), a
		// nil start included -- only a nil end defaults, to the length. Two whole strings
		// compared with no fold are ordered by the backend itself (%string-order), which
		// answers the mismatch index too, unless it declines (a mutable string). Each
		// operator coerces its two designators before the walk, naming itself to %string,
		// so a value of no designator type reports that operator.
		SOURCES.put(LispNames.STRING_COMPARE, """
				(defun %string-compare (sa sb start1 end1 start2 end2 foldp)
				  (let* ((i start1) (j start2)
				         (e1 (or end1 (length sa))) (e2 (or end2 (length sb)))
				         (result nil))
				    (%check-bounds sa start1 end1)
				    (%check-bounds sb start2 end2)
				    (when (and (not foldp) (eql start1 0) (eql start2 0) (null end1) (null end2))
				      (let ((order (%string-order sa sb)))
				        (when order
				          (setq result (cond ((< order 0) (cons -1 (- -1 order)))
				                             ((> order 0) (cons 1 (- order 1)))
				                             (t (cons 0 e1)))))))
				    (while (null result)
				      (cond ((and (>= i e1) (>= j e2)) (setq result (cons 0 i)))
				            ((>= i e1) (setq result (cons -1 i)))
				            ((>= j e2) (setq result (cons 1 i)))
				            (t (let ((ca (char sa i))
				                     (cb (char sb j)))
				                 (when foldp
				                   (setq ca (char-downcase ca))
				                   (setq cb (char-downcase cb)))
				                 (cond ((char< ca cb) (setq result (cons -1 i)))
				                       ((char< cb ca) (setq result (cons 1 i)))
				                       (t (setq i (+ i 1))
				                          (setq j (+ j 1))))))))
				    result))
				""");
		SOURCES.put(LispNames.STRING_LT, """
				(defun string< (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string<))
				                            (%string string2 (%unspelled-quote string<))
				                            start1 end1 start2 end2 nil)))
				    (if (< (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_GT, """
				(defun string> (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string>))
				                            (%string string2 (%unspelled-quote string>))
				                            start1 end1 start2 end2 nil)))
				    (if (> (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_LE, """
				(defun string<= (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string<=))
				                            (%string string2 (%unspelled-quote string<=))
				                            start1 end1 start2 end2 nil)))
				    (if (<= (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_GE, """
				(defun string>= (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string>=))
				                            (%string string2 (%unspelled-quote string>=))
				                            start1 end1 start2 end2 nil)))
				    (if (>= (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_NE, """
				(defun string/= (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string/=))
				                            (%string string2 (%unspelled-quote string/=))
				                            start1 end1 start2 end2 nil)))
				    (if (= (car r) 0) nil (cdr r))))
				""");
		SOURCES.put(LispNames.STRING_LESSP, """
				(defun string-lessp (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string-lessp))
				                            (%string string2 (%unspelled-quote string-lessp))
				                            start1 end1 start2 end2 t)))
				    (if (< (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_GREATERP, """
				(defun string-greaterp (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string-greaterp))
				                            (%string string2 (%unspelled-quote string-greaterp))
				                            start1 end1 start2 end2 t)))
				    (if (> (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_NOT_GREATERP, """
				(defun string-not-greaterp (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string-not-greaterp))
				                            (%string string2 (%unspelled-quote string-not-greaterp))
				                            start1 end1 start2 end2 t)))
				    (if (<= (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_NOT_LESSP, """
				(defun string-not-lessp (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string-not-lessp))
				                            (%string string2 (%unspelled-quote string-not-lessp))
				                            start1 end1 start2 end2 t)))
				    (if (>= (car r) 0) (cdr r) nil)))
				""");
		SOURCES.put(LispNames.STRING_NOT_EQUAL, """
				(defun string-not-equal (string1 string2 &key (start1 0) end1 (start2 0) end2)
				  (let ((r (%string-compare (%string string1 (%unspelled-quote string-not-equal))
				                            (%string string2 (%unspelled-quote string-not-equal))
				                            start1 end1 start2 end2 t)))
				    (if (= (car r) 0) nil (cdr r))))
				""");
		// The DESTRUCTIVE case family. The fold itself is delegated to the
		// non-destructive sibling, so nstring-upcase and string-upcase cannot answer
		// different characters; what the n- spelling adds is the write BACK into the
		// argument, which is the whole point of the name (a caller that keeps a
		// reference to the string sees the change). %nstring-replace performs it with
		// (setf (aref s i) c) and answers what that write chain left behind: the SAME
		// object for a mutable character vector on every backend, and -- on the compile
		// paths only -- a rebuilt string for an IMMUTABLE one, the lite edge
		// .kb/string-write-runtime.md already documents for every indexed write. The
		// value is correct on all four backends either way, which is what chunga's
		// (intern (nstring-upcase s) :keyword) consumes. The :start / :end window is
		// the sibling's too, so a bad bound (a nil :start included) is its refusal; the
		// whole-string window takes the unbounded fold, so a keyword-free call does not
		// pay for the window's cuts.
		SOURCES.put(LispNames.NSTRING_REPLACE, """
				(defun %nstring-replace (%nsr-s %nsr-folded)
				  (let ((%nsr-n (length %nsr-s)) (%nsr-i 0))
				    (do () ((>= %nsr-i %nsr-n) %nsr-s)
				      (setf (aref %nsr-s %nsr-i) (char %nsr-folded %nsr-i))
				      (setq %nsr-i (+ %nsr-i 1)))))
				""");
		SOURCES.put(LispNames.NSTRING_UPCASE, """
				(defun nstring-upcase (%nsu-s &key ((:start %nsu-start) 0) ((:end %nsu-end)))
				  (%nstring-replace %nsu-s
				                    (if (and (eql %nsu-start 0) (null %nsu-end))
				                        (string-upcase %nsu-s)
				                        (string-upcase %nsu-s :start %nsu-start :end %nsu-end))))
				""");
		SOURCES.put(LispNames.NSTRING_DOWNCASE, """
				(defun nstring-downcase (%nsd-s &key ((:start %nsd-start) 0) ((:end %nsd-end)))
				  (%nstring-replace %nsd-s
				                    (if (and (eql %nsd-start 0) (null %nsd-end))
				                        (string-downcase %nsd-s)
				                        (string-downcase %nsd-s :start %nsd-start :end %nsd-end))))
				""");
		SOURCES.put(LispNames.NSTRING_CAPITALIZE, """
				(defun nstring-capitalize (%nsc-s &key ((:start %nsc-start) 0) ((:end %nsc-end)))
				  (%nstring-replace %nsc-s
				                    (if (and (eql %nsc-start 0) (null %nsc-end))
				                        (string-capitalize %nsc-s)
				                        (string-capitalize %nsc-s :start %nsc-start :end %nsc-end))))
				""");
		// The case-INSENSITIVE character ordering family, on the same "one shared walk,
		// one-line operators" plan as %string-compare above: %char-fold-chain checks each
		// ADJACENT pair's sign against [lo, hi] after downcasing both, which is exactly
		// the interpreter's Java charCompareChain with a fold added. char-not-equal is
		// the odd one out -- CL specifies it as ALL arguments pairwise distinct, not
		// adjacent ones, so it gets its own quadratic walk (mirroring char/=). Each
		// operator checks EVERY argument first, the lone one of a one-argument call
		// included, so a non-character is its own CHARACTER type-error as the
		// case-sensitive comparisons' is (.kb/error-handling.md).
		SOURCES.put(LispNames.CHAR_FOLD_CHAIN, """
				(defun %char-fold-chain (chars lo hi)
				  (let ((ok t))
				    (while (and ok (cdr chars))
				      (let* ((a (char-code (char-downcase (car chars))))
				             (b (char-code (char-downcase (car (cdr chars)))))
				             (s (cond ((< a b) -1) ((> a b) 1) (t 0))))
				        (if (and (>= s lo) (<= s hi))
				            (setq chars (cdr chars))
				            (setq ok nil))))
				    ok))
				""");
		SOURCES.put(LispNames.CHAR_LESSP, """
				(defun char-lessp (character &rest more-characters)
				  (let ((chars (cons character more-characters)))
				    (dolist (c chars) (%check-character c 'char-lessp))
				    (%char-fold-chain chars -1 -1)))
				""");
		SOURCES.put(LispNames.CHAR_GREATERP, """
				(defun char-greaterp (character &rest more-characters)
				  (let ((chars (cons character more-characters)))
				    (dolist (c chars) (%check-character c 'char-greaterp))
				    (%char-fold-chain chars 1 1)))
				""");
		SOURCES.put(LispNames.CHAR_NOT_GREATERP, """
				(defun char-not-greaterp (character &rest more-characters)
				  (let ((chars (cons character more-characters)))
				    (dolist (c chars) (%check-character c 'char-not-greaterp))
				    (%char-fold-chain chars -1 0)))
				""");
		SOURCES.put(LispNames.CHAR_NOT_LESSP, """
				(defun char-not-lessp (character &rest more-characters)
				  (let ((chars (cons character more-characters)))
				    (dolist (c chars) (%check-character c 'char-not-lessp))
				    (%char-fold-chain chars 0 1)))
				""");
		SOURCES.put(LispNames.CHAR_NOT_EQUAL, """
				(defun char-not-equal (character &rest more-characters)
				  (let ((rest (cons character more-characters))
				        (ok t))
				    (dolist (c rest) (%check-character c 'char-not-equal))
				    (while rest
				      (let ((a (char-code (char-downcase (car rest)))))
				        (dolist (b (cdr rest))
				          (when (= a (char-code (char-downcase b)))
				            (setq ok nil))))
				      (setq rest (cdr rest)))
				    ok))
				""");
		// The graphic / standard character predicates, by code point: 32..126 prints on
		// every backend, and so does everything from 160 up (128..159 is the C1 control
		// block). Newline is NOT graphic but IS standard -- the one place the two
		// predicates disagree, and the reason describe-terminal prints a character's name
		// rather than the character for it.
		SOURCES.put(LispNames.GRAPHIC_CHAR_P, """
				(defun graphic-char-p (character)
				  (let ((n (char-code (%check-character character 'graphic-char-p))))
				    (if (or (and (> n 31) (< n 127)) (> n 159)) t nil)))
				""");
		SOURCES.put(LispNames.STANDARD_CHAR_P, """
				(defun standard-char-p (character)
				  (let ((n (char-code (%check-character character 'standard-char-p))))
				    (if (or (and (> n 31) (< n 127)) (= n 10)) t nil)))
				""");
	}

	/** The printer. */
	private static void printerSources() {
		// The printer-control renderer: the ONE walk every backend prints through when
		// the program mentions *print-case* / *print-length* / *print-level* /
		// *print-gensym* / *print-base* / *print-radix* -- or calls write /
		// write-to-string with a keyword that binds one (LispMacroExpander rewrites the
		// printing operators onto it). It walks the VALUE rather than the rendered text
		// because only SYMBOL spellings are cased, only lists, vectors and instances are
		// truncated
		// and only a rational is re-based -- a string element keeps its own characters,
		// and a character prints as itself. What it does NOT walk is the containers
		// whose rendering is a runtime form of its own (a
		// hash table, an array of rank != 1, a packed float array): those delegate to
		// the raw conversion, so a symbol nested in one keeps the stored (upper-case)
		// spelling and its elements are never truncated. .kb/pretty-printer.md carries
		// the re-evaluation trigger. The vector guard is the twin of the generated
		// %print-object-str's -- a value goes through one walk or the other (a program
		// with a print-object route walks THERE and hands this one leaves), so they have
		// to be read together to stay in step. Under every default the raw
		// conversion answers directly, which is what keeps a program that merely calls
		// write byte-identical in OUTPUT to one that never mentions a variable.
		SOURCES.put(LispNames.PRINT_CASED_INTERNAL, """
				(defun %print-cased (%pc-x %pc-esc)
				  (cond ((and %pc-esc *print-readably*
				              (or *print-length* *print-level* (null *print-gensym*)))
				         (let ((*print-length* nil) (*print-level* nil) (*print-gensym* t))
				           (%print-cased %pc-x %pc-esc)))
				        ((and (eq *print-case* :upcase) (null *print-length*) (null *print-level*)
				              *print-gensym* (eql *print-base* 10) (null *print-radix*)
				              (or (null %pc-esc) (%print-package-raw-p)))
				         (if %pc-esc (%pc-raw %pc-x) (%princ-to-string %pc-x)))
				        (t (%pc-text %pc-x %pc-esc))))
				(defun %pc-text (%pc-x %pc-esc)
				  (let ((%pc-s (%pc-open)))
				    (%pc-walk %pc-x %pc-esc %pc-s nil 0 0)
				    (%pc-close %pc-s)))
				""");
		// The recursive half of %print-cased, carrying the cycle guard the raw
		// renderers carry (RenderCycleGuard, .kb/pretty-printer.md): the rendering path
		// and its depth thread through as arguments, a cons or vector already on the
		// path -- or the frame past 256 -- prints "#", and the cdr chain's cycle-start
		// cell (Floyd, %pc-chain-stop) prints as the " . #" improper tail on its second
		// arrival. The *print-level* depth (%pc-lvl) is a SEPARATE counter from the
		// guard's: the 'x / #'x abbreviation is transparent to it (SBCL prints
		// (a '(b)) as (A '#) under level 1 and ''(b) as '(B)) but still opens a guard
		// frame, exactly like the raw renderer's. *print-length* counts the elements a
		// list or vector has printed and spells the rest as "..." -- only when the rest
		// is a cons, so (1 2 . 3) under length 2 keeps its dotted tail. A gensym loses
		// its #: under a nil *print-gensym*, a rational takes %print-radixed when
		// *print-base* / *print-radix* are off their defaults, and a symbol spelling
		// goes through %print-case-fold. The guard is the twin of the
		// %print-object-str walk's (%pos-walk); a structure goes through one walk or the
		// other, and they have to stay in step. Every piece is written to the one stream
		// of the print (%pc-text), through %pc-put (a write-string to a stream value is
		// expanded where it is written): a text built by concatenation made a print
		// quadratic in its length.
		SOURCES.put(LispNames.PRINT_CASED_WALK_INTERNAL, """
				(defun %pc-put (%pc-t %pc-s)
				  (write-string %pc-t %pc-s))
				(defun %pc-walk (%pc-x %pc-esc %pc-s %pc-path %pc-depth %pc-lvl)
				  (declare (type (integer 0 1000000000) %pc-depth %pc-lvl))
				  (cond ((symbolp %pc-x)
				         (%pc-put
				           (%pc-fold
				             (let ((%pc-t (if %pc-esc (%prin1-to-string %pc-x) (%princ-to-string %pc-x))))
				               (cond ((and %pc-esc (null *print-gensym*) (> (length %pc-t) 2)
				                           (char= (char %pc-t 0) #\\#) (char= (char %pc-t 1) #\\:))
				                      (subseq %pc-t 2))
				                     (%pc-esc (%pc-unqualified %pc-x %pc-t))
				                     (t %pc-t))))
				           %pc-s))
				        ((consp %pc-x)
				         (if (or (%pc-on-path %pc-x %pc-path) (>= %pc-depth 256))
				             (%pc-put "#" %pc-s)
				             (let ((%pc-sub (cons %pc-x %pc-path)) (%pc-subd (+ %pc-depth 1))
				                   (%pc-subl (+ %pc-lvl 1)))
				               (declare (type (integer 0 1000000000) %pc-subd %pc-subl))
				               (cond ((and (symbolp (car %pc-x)) (consp (cdr %pc-x)) (null (cddr %pc-x))
				                           (or (eq (car %pc-x) 'quote) (eq (car %pc-x) 'function)))
				                      (%pc-put (if (eq (car %pc-x) 'quote) "'" "#'") %pc-s)
				                      (%pc-walk (cadr %pc-x) %pc-esc %pc-s %pc-sub %pc-subd %pc-lvl))
				                     ((and *print-level* (>= %pc-lvl *print-level*)) (%pc-put "#" %pc-s))
				                     (t
				                      (%pc-put "(" %pc-s)
				                      (let ((%pc-cur %pc-x) (%pc-sep nil) (%pc-n 0)
				                            (%pc-stop (%pc-chain-stop %pc-x)) (%pc-seen nil) (%pc-done nil))
				                        (declare (type (integer 0 1000000000) %pc-n))
				                        (while (and (consp %pc-cur) (not %pc-done))
				                          (cond ((and %pc-seen (eq %pc-cur %pc-stop))
				                                 (setq %pc-done :cycle))
				                                ((and *print-length* (>= %pc-n *print-length*))
				                                 (when %pc-sep
				                                   (%pc-put " " %pc-s))
				                                 (%pc-put "..." %pc-s)
				                                 (setq %pc-done :length))
				                                (t
				                                 (when (eq %pc-cur %pc-stop)
				                                   (setq %pc-seen t))
				                                 (when %pc-sep
				                                   (%pc-put " " %pc-s))
				                                 (%pc-walk (car %pc-cur) %pc-esc %pc-s %pc-sub %pc-subd %pc-subl)
				                                 (setq %pc-sep t)
				                                 (setq %pc-n (+ %pc-n 1))
				                                 (setq %pc-cur (cdr %pc-cur)))))
				                        (cond ((eq %pc-done :cycle)
				                               (%pc-put " . #)" %pc-s))
				                              ((eq %pc-done :length)
				                               (%pc-put ")" %pc-s))
				                              (t
				                               (unless (null %pc-cur)
				                                 (%pc-put " . " %pc-s)
				                                 (%pc-walk %pc-cur %pc-esc %pc-s %pc-sub %pc-subd %pc-subl))
				                               (%pc-put ")" %pc-s)))))))))
				        ((and (typep %pc-x 'bit-vector)
				              (let ((%pc-i 0) (%pc-ok t))
				                (declare (type (integer 0 1000000000) %pc-i))
				                (while (and %pc-ok (< %pc-i (length %pc-x)))
				                  (let ((%pc-e (aref %pc-x %pc-i)))
				                    (if (or (eql %pc-e 0) (eql %pc-e 1))
				                        (setq %pc-i (+ %pc-i 1))
				                        (setq %pc-ok nil))))
				                %pc-ok))
				         (let ((%pc-j 0))
				           (declare (type (integer 0 1000000000) %pc-j))
				           (%pc-put "#*" %pc-s)
				           (while (< %pc-j (length %pc-x))
				             (%pc-put (if (eql (aref %pc-x %pc-j) 1) "1" "0") %pc-s)
				             (setq %pc-j (+ %pc-j 1)))))
				        ((and (vectorp %pc-x) (not (stringp %pc-x))
				              (not (typep %pc-x '(array single-float)))
				              (not (typep %pc-x '(array double-float))))
				         (if (or (%pc-on-path %pc-x %pc-path) (>= %pc-depth 256)
				                 (and *print-level* (>= %pc-lvl *print-level*)))
				             (%pc-put "#" %pc-s)
				             (let ((%pc-i 0) (%pc-n (length %pc-x))
				                   (%pc-sub (cons %pc-x %pc-path)) (%pc-subd (+ %pc-depth 1))
				                   (%pc-subl (+ %pc-lvl 1)))
				               (declare (type (integer 0 1000000000) %pc-i %pc-n %pc-subd %pc-subl))
				               (when (and *print-length* (< *print-length* %pc-n))
				                 (setq %pc-n *print-length*))
				               (%pc-put "#(" %pc-s)
				               (while (< %pc-i %pc-n)
				                 (when (> %pc-i 0)
				                   (%pc-put " " %pc-s))
				                 (%pc-walk (aref %pc-x %pc-i) %pc-esc %pc-s %pc-sub %pc-subd %pc-subl)
				                 (setq %pc-i (+ %pc-i 1)))
				               (when (< %pc-n (length %pc-x))
				                 (when (> %pc-n 0)
				                   (%pc-put " " %pc-s))
				                 (%pc-put "..." %pc-s))
				               (%pc-put ")" %pc-s))))
				        ((and (rationalp %pc-x) (or (not (eql *print-base* 10)) *print-radix*))
				         (%pc-put (%pc-radixed %pc-x) %pc-s))
				        ((%obj-print-frame %pc-x) (%pc-instance %pc-x %pc-esc %pc-s %pc-path %pc-depth %pc-lvl))
				        ((and %pc-esc (%obj-p %pc-x)) (%pc-put (%pc-instance-text (%pc-leaf %pc-x)) %pc-s))
				        (%pc-esc (%pc-put (%pc-leaf %pc-x) %pc-s))
				        (t (%pc-put (%princ-to-string %pc-x) %pc-s))))
				""");
		// The twin of the %print-object-str walk's %pos-instance: a structure's or an
		// instance's type name and slot keys are symbols the variables case, and its
		// slot values are the walk's own. The keys %obj-print-frame answers are strings
		// here, symbols where a slot name needs bars (barredSlotInstanceSource).
		SOURCES.put(LispNames.PRINT_CASED_INSTANCE_INTERNAL, """
				(defun %pc-instance (%pc-x %pc-esc %pc-s %pc-path %pc-depth %pc-lvl)
				  (declare (type (integer 0 1000000000) %pc-depth %pc-lvl))
				  (if (or (%pc-on-path %pc-x %pc-path) (>= %pc-depth 256)
				          (and *print-level* (>= %pc-lvl *print-level*)))
				      (%pc-put "#" %pc-s)
				      (let* ((%pc-frame (progn (%pc-instance-check %pc-x %pc-esc) (%obj-print-frame %pc-x)))
				             (%pc-key (cddr %pc-frame)) (%pc-val (%obj-slots %pc-x)) (%pc-n 0)
				             (%pc-sub (cons %pc-x %pc-path)) (%pc-subd (+ %pc-depth 1))
				             (%pc-subl (+ %pc-lvl 1)))
				        (declare (type (integer 0 1000000000) %pc-n %pc-subd %pc-subl))
				        (%pc-put (if (car %pc-frame) "#<" "#S(") %pc-s)
				        (%pc-walk (cadr %pc-frame) %pc-esc %pc-s %pc-sub %pc-subd %pc-subl)
				        (while (consp %pc-key)
				          (if (and *print-length* (>= %pc-n *print-length*))
				              (progn
				                (%pc-put " ..." %pc-s)
				                (setq %pc-key nil))
				              (progn
				                (%pc-put " :" %pc-s)
				                (%pc-put (%pc-fold (car %pc-key)) %pc-s)
				                (%pc-put " " %pc-s)
				                (%pc-walk (car %pc-val) %pc-esc %pc-s %pc-sub %pc-subd %pc-subl)
				                (setq %pc-n (+ %pc-n 1))
				                (setq %pc-key (cdr %pc-key))
				                (setq %pc-val (cdr %pc-val)))))
				        (%pc-put (if (car %pc-frame) ">" ")") %pc-s))))
				""");
		for (LispLayout.Keys keys : LispLayout.Keys.values()) {
			if (keys != LispLayout.Keys.TEXT) {
				BARRED_SLOT_INSTANCE_SOURCES.put(keys, barredSlotInstanceSource(keys));
			}
		}
		// The printer's half of *print-readably* (CLHS 22.1.3.13, SBCL 2.2.9 measured,
		// .kb/pretty-printer.md): a value with no readable syntax signals under prin1.
		// The
		// raw text answers first, so a value holding no #< keeps the raw conversion's
		// cost;
		// a #< in it may still be a string's or a symbol's, which the walk tells apart.
		// Reached from the %pc-raw / %pc-leaf / %pc-instance-check leaves, which the
		// compile
		// paths lower here only for a program that can bind the variable.
		SOURCES.put(LispNames.PRINT_NOT_READABLE_INTERNAL, """
				(defun %pc-not-readable (%pn-x)
				  (when *print-readably*
				    (error 'print-not-readable :object %pn-x)))
				""");
		SOURCES.put(LispNames.PRINT_HOLDS_UNREADABLE_INTERNAL, """
				(defun %pc-holds-unreadable (%pn-s)
				  (let ((%pn-i 1) (%pn-n (length %pn-s)) (%pn-hit nil))
				    (while (and (< %pn-i %pn-n) (not %pn-hit))
				      (when (and (char= (char %pn-s %pn-i) #\\<) (char= (char %pn-s (- %pn-i 1)) #\\#))
				        (setq %pn-hit t))
				      (setq %pn-i (+ %pn-i 1)))
				    %pn-hit))
				""");
		SOURCES.put(LispNames.PRINT_READABLE_RAW_INTERNAL, """
				(defun %pc-readable-raw (%pn-x)
				  (let ((%pn-s (%prin1-to-string %pn-x)))
				    (if (and *print-readably* (%pc-holds-unreadable %pn-s))
				        (%pc-text %pn-x t)
				        %pn-s)))
				""");
		SOURCES.put(LispNames.PRINT_READABLE_LEAF_INTERNAL, """
				(defun %pc-readable-leaf (%pn-x)
				  (let ((%pn-s (%prin1-to-string %pn-x)))
				    (cond ((or (null *print-readably*) (stringp %pn-x) (not (%pc-holds-unreadable %pn-s)))
				           %pn-s)
				          ((or (hash-table-p %pn-x) (arrayp %pn-x)) (%pc-readable-nested %pn-x))
				          ((and (char= (char %pn-s 0) #\\#) (char= (char %pn-s 1) #\\<))
				           (%pc-not-readable %pn-x))
				          (t %pn-s))))
				""");
		SOURCES.put(LispNames.PRINT_READABLE_INSTANCE_INTERNAL, """
				(defun %pc-readable-instance (%pn-x %pn-esc)
				  (when (and %pn-esc (car (%obj-print-frame %pn-x)))
				    (%pc-not-readable %pn-x)))
				""");
		// Elements print through prin1-to-string, the route the program's printing
		// operators take, so a print-object method applies to one. A table is written the
		// way SBCL writes one, as #. of its construction, which is why it needs
		// *read-eval*.
		SOURCES.put(LispNames.PRINT_READABLE_NESTED_INTERNAL, """
				(defvar %pc-readable-path nil)
				(defun %pc-readable-nested (%pn-x)
				  (if (%pc-on-path %pn-x %pc-readable-path)
				      (%pc-not-readable %pn-x)
				      (let ((%pc-readable-path (cons %pn-x %pc-readable-path)))
				        (if (hash-table-p %pn-x)
				            (%pc-readable-table %pn-x)
				            (concatenate 'string "#" (%princ-to-string (array-rank %pn-x)) "A"
				                         (%pc-readable-rows %pn-x (array-dimensions %pn-x) 0
				                                            (array-total-size %pn-x)))))))
				""");
		SOURCES.put(LispNames.PRINT_READABLE_ROWS_INTERNAL, """
				(defun %pc-readable-rows (%pn-a %pn-dims %pn-start %pn-size)
				  (if (null %pn-dims)
				      (prin1-to-string (row-major-aref %pn-a %pn-start))
				      (let* ((%pn-n (car %pn-dims)) (%pn-sub (if (= %pn-n 0) 0 (floor %pn-size %pn-n)))
				             (%pn-acc "(") (%pn-i 0))
				        (while (< %pn-i %pn-n)
				          (setq %pn-acc (concatenate 'string %pn-acc (if (= %pn-i 0) "" " ")
				                                     (%pc-readable-rows %pn-a (cdr %pn-dims)
				                                                        (+ %pn-start (* %pn-i %pn-sub)) %pn-sub)))
				          (setq %pn-i (+ %pn-i 1)))
				        (concatenate 'string %pn-acc ")"))))
				""");
		SOURCES.put(LispNames.PRINT_READABLE_TABLE_INTERNAL, """
				(defun %pc-readable-table (%pn-h)
				  (unless *read-eval*
				    (%pc-not-readable %pn-h))
				  (let* ((%pn-test (%symbol-name (hash-table-test %pn-h)))
				         (%pn-make (if (string= %pn-test "EQL")
				                       "(MAKE-HASH-TABLE)"
				                       (concatenate 'string "(MAKE-HASH-TABLE :TEST (QUOTE " %pn-test "))")))
				         (%pn-acc (list "")))
				    (maphash (lambda (%pn-k %pn-v)
				               (rplaca %pn-acc (concatenate 'string (car %pn-acc)
				                                            " (SETF (GETHASH (QUOTE " (prin1-to-string %pn-k)
				                                            ") H) (QUOTE " (prin1-to-string %pn-v) "))")))
				             %pn-h)
				    (if (string= (car %pn-acc) "")
				        (concatenate 'string "#." %pn-make)
				        (concatenate 'string "#.(LET ((H " %pn-make "))" (car %pn-acc) " H)"))))
				""");
		SOURCES.put(LispNames.PRINT_CASED_ON_PATH_INTERNAL, """
				(defun %pc-on-path (%pc-x %pc-path)
				  (let ((%pc-c %pc-path) (%pc-hit nil))
				    (while (consp %pc-c)
				      (when (eq (car %pc-c) %pc-x)
				        (setq %pc-hit t))
				      (setq %pc-c (cdr %pc-c)))
				    %pc-hit))
				""");
		SOURCES.put(LispNames.PRINT_CASED_CHAIN_STOP_INTERNAL, """
				(defun %pc-chain-stop (%pc-x)
				  (let ((%pc-slow %pc-x) (%pc-fast %pc-x) (%pc-hit nil) (%pc-end nil))
				    (while (and (not %pc-hit) (not %pc-end))
				      (if (and (consp %pc-fast) (consp (cdr %pc-fast)))
				          (progn
				            (setq %pc-fast (cdr (cdr %pc-fast)))
				            (setq %pc-slow (cdr %pc-slow))
				            (when (eq %pc-slow %pc-fast)
				              (setq %pc-hit t)))
				          (setq %pc-end t)))
				    (if %pc-hit
				        (progn
				          (setq %pc-slow %pc-x)
				          (while (not (eq %pc-slow %pc-fast))
				            (setq %pc-slow (cdr %pc-slow))
				            (setq %pc-fast (cdr %pc-fast)))
				          %pc-slow)
				        nil)))
				""");
		// The prin1 text of a symbol with its package qualifier dropped when the symbol
		// is accessible in the current *package* (CLHS 22.1.3.3.1: no qualifier for a
		// symbol that is the package's own, inherited through :use as an external, or
		// imported). The qualifier is parsed off the RAW text -- a keyword's ":", a
		// gensym's "#:" and an escaped |...| member are left alone -- and the
		// accessibility question goes to %symbol-print-bare-p: the live registry on the
		// interpreter, the baked SymbolPrintTable on the compile paths
		// (.kb/pretty-printer.md). The qualifier's colon count says whether the symbol
		// is external, which is what the structural half of that answer reads. A symbol
		// spelled bare is a cl or a cl-user one, and the package may read its name as
		// another symbol: %symbol-print-prefix answers what it needs in front.
		SOURCES.put(LispNames.PRINT_CASED_UNQUALIFIED_INTERNAL, """
				(defun %pc-unqualified (%pu-x %pu-s)
				  (let ((%pu-n (length %pu-s)) (%pu-i 0) (%pu-colon nil))
				    (if (or (= %pu-n 0) (char= (char %pu-s 0) #\\:) (char= (char %pu-s 0) #\\#))
				        %pu-s
				        (progn
				          (unless (char= (char %pu-s 0) #\\|)
				            (while (and (< %pu-i %pu-n) (null %pu-colon))
				              (when (char= (char %pu-s %pu-i) #\\:)
				                (setq %pu-colon %pu-i))
				              (setq %pu-i (+ %pu-i 1))))
				          (if (null %pu-colon)
				              (let ((%pu-p (%symbol-print-prefix %pu-x)))
				                (if %pu-p
				                    (%pc-qualifier (concatenate 'string %pu-p %pu-s)
				                                   (if (char= (char %pu-p (- (length %pu-p) 2)) #\\:)
				                                       (- (length %pu-p) 2)
				                                       (- (length %pu-p) 1)))
				                    %pu-s))
				              (let ((%pu-ext (if (and (< (+ %pu-colon 1) %pu-n)
				                                      (char= (char %pu-s (+ %pu-colon 1)) #\\:))
				                                 nil
				                                 t)))
				                (if (%symbol-print-bare-p %pu-x (subseq %pu-s 0 %pu-colon) %pu-ext)
				                    (subseq %pu-s (if %pu-ext (+ %pu-colon 1) (+ %pu-colon 2)))
				                    (%pc-qualifier %pu-s %pu-colon))))))))
				""");
		// An instance's rendering is a runtime form of its own, but the type name it
		// leads with is a symbol under prin1: #<K> in K's package, as SBCL prints it. The
		// name is taken off the text, so it reaches %pc-unqualified as a string: the
		// accessibility answer is then the structural rule, the correction lists holding
		// only symbols.
		SOURCES.put(LispNames.PRINT_CASED_INSTANCE_TEXT_INTERNAL, """
				(defun %pc-instance-text (%pi-s)
				  (let ((%pi-from (cond ((char= (char %pi-s 1) #\\<) 2)
				                        ((char= (char %pi-s 1) #\\S) 3)
				                        (t nil))))
				    (if (null %pi-from)
				        %pi-s
				        (let ((%pi-i %pi-from) (%pi-n (length %pi-s)))
				          (while (and (< %pi-i %pi-n) (not (char= (char %pi-s %pi-i) #\\Space))
				                      (not (char= (char %pi-s %pi-i) #\\>)) (not (char= (char %pi-s %pi-i) #\\))))
				            (setq %pi-i (+ %pi-i 1)))
				          (let ((%pi-name (subseq %pi-s %pi-from %pi-i)))
				            (concatenate 'string (subseq %pi-s 0 %pi-from)
				                         (%pc-unqualified %pi-name %pi-name)
				                         (subseq %pi-s %pi-i)))))))
				""");
		// An integer or ratio under *print-base* / *print-radix*, spelled as SBCL spells
		// it: bare upper-case digits in the base, and with *print-radix* the #b / #o /
		// #x prefix for bases 2 / 8 / 16, a trailing "." for a base-10 INTEGER (a
		// base-10 ratio takes the general prefix: #10r1/2) and #<base>r otherwise.
		SOURCES.put(LispNames.PRINT_RADIXED_INTERNAL, """
				(defun %print-radixed (%pr-n)
				  (let* ((%pr-base *print-base*)
				         (%pr-int (integerp %pr-n))
				         (%pr-digits (if %pr-int
				                         (%print-in-base %pr-n %pr-base)
				                         (concatenate 'string (%print-in-base (numerator %pr-n) %pr-base) "/"
				                                      (%print-in-base (denominator %pr-n) %pr-base)))))
				    (if *print-radix*
				        (cond ((eql %pr-base 2) (concatenate 'string "#b" %pr-digits))
				              ((eql %pr-base 8) (concatenate 'string "#o" %pr-digits))
				              ((eql %pr-base 16) (concatenate 'string "#x" %pr-digits))
				              ((and %pr-int (eql %pr-base 10)) (concatenate 'string %pr-digits "."))
				              (t (concatenate 'string "#" (%print-in-base %pr-base 10) "r" %pr-digits)))
				        %pr-digits)))
				""");
		SOURCES.put(LispNames.PRINT_IN_BASE_INTERNAL, """
				(defun %print-in-base (%pib-n %pib-base)
				  (cond ((< %pib-n 0)
				         (concatenate 'string "-" (%print-in-base (- %pib-n) %pib-base)))
				        ((< %pib-n %pib-base)
				         (%string (char "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ" %pib-n)))
				        (t (concatenate 'string (%print-in-base (floor %pib-n %pib-base) %pib-base)
				                        (%string (char "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
				                                      (mod %pib-n %pib-base)))))))
				""");
		// What ~D prints (CLHS 22.3.2.2): an integer in decimal without a radix, anything
		// else as by ~A in decimal base. The %decimal-piece / %decimal-princ leaves lower
		// onto it only in a program that names a printer-control variable
		// (LispMacroExpander.expandDecimalLeaf); no other can move either variable.
		SOURCES.put(LispNames.DECIMAL_TEXT_INTERNAL, """
				(defun %decimal-text (%dt-x)
				  (let ((*print-base* 10) (*print-radix* nil))
				    (%princ-piece %dt-x)))
				""");
		// One symbol spelling under the current *print-case*. :downcase is
		// string-downcase (char-downcase leaves a lower-case character alone, which is
		// exactly CLHS's "only the UPPERCASE characters are converted"); :capitalize
		// keeps each word's first character as it stands -- never upcasing a lower-case
		// one, which is where CL's rule parts company with string-capitalize -- and
		// downcases the rest of the word. A word is a run of alphanumerics, so *FOO*
		// capitalizes to *Foo* and A1B2-C3 to A1b2-C3.
		SOURCES.put(LispNames.PRINT_CASE_FOLD_INTERNAL, """
				(defun %print-case-fold (%pcf-s)
				  (let ((%pcf-bar 0) (%pcf-end (length %pcf-s)))
				    (while (and (< %pcf-bar %pcf-end) (char/= (char %pcf-s %pcf-bar) #\\|))
				      (setq %pcf-bar (+ %pcf-bar 1)))
				    (if (< %pcf-bar %pcf-end)
				        (concatenate 'string (%print-case-fold (subseq %pcf-s 0 %pcf-bar)) (subseq %pcf-s %pcf-bar))
				        (cond ((eq *print-case* :downcase) (string-downcase %pcf-s))
				              ((eq *print-case* :capitalize)
				               (let ((%pcf-acc "") (%pcf-i 0) (%pcf-n (length %pcf-s)) (%pcf-word nil))
				                 (while (< %pcf-i %pcf-n)
				                   (let* ((%pcf-c (char %pcf-s %pcf-i))
				                          (%pcf-a (if (or (alpha-char-p %pcf-c) (digit-char-p %pcf-c)) t nil)))
				                     (setq %pcf-acc (concatenate 'string %pcf-acc
				                                                 (%string (if (and %pcf-a %pcf-word)
				                                                             (char-downcase %pcf-c)
				                                                             %pcf-c))))
				                     (setq %pcf-word %pcf-a))
				                   (setq %pcf-i (+ %pcf-i 1)))
				                 %pcf-acc))
				              (t %pcf-s)))))
				""");
		// The printer entry point: CL specifies write's keywords as BINDINGS of the
		// printer control variables around one print, so that is literally what this
		// does. :escape / :readably pick between the two conversions every backend has;
		// :case / :length / :level / :gensym / :base / :radix reach the printer through
		// %print-cased (the printing operators are rewritten onto it for a program that
		// mentions one of those variables, which -- this defun being spliced -- every
		// write user does); :pretty / :circle / :array and the three layout widths are
		// inert because the variable they bind is (.kb/pretty-printer.md).
		SOURCES.put(LispNames.WRITE, """
				(defun write (object &key (stream *standard-output*)
				                          (escape *print-escape*) (readably *print-readably*)
				                          (pretty *print-pretty*) (circle *print-circle*)
				                          (right-margin *print-right-margin*)
				                          (miser-width *print-miser-width*)
				                          (lines *print-lines*)
				                          (pprint-dispatch *print-pprint-dispatch*)
				                          (length *print-length*) (level *print-level*)
				                          (base *print-base*) (radix *print-radix*)
				                          (case *print-case*) (gensym *print-gensym*)
				                          (array *print-array*))
				  (let ((*print-escape* escape) (*print-readably* readably)
				        (*print-pretty* pretty) (*print-circle* circle)
				        (*print-right-margin* right-margin) (*print-miser-width* miser-width)
				        (*print-lines* lines) (*print-pprint-dispatch* pprint-dispatch)
				        (*print-length* length) (*print-level* level)
				        (*print-base* base) (*print-radix* radix)
				        (*print-case* case) (*print-gensym* gensym) (*print-array* array))
				    (write-string (if (or *print-escape* *print-readably*)
				                      (prin1-to-string object)
				                      (princ-to-string object))
				                  stream))
				  object)
				""");
		// #'write-to-string's keyword arm on the compile paths: the call-position
		// lowering binds the printer variables a LITERAL keyword tail names, and this is
		// the same binding over a RUNTIME tail -- with the same report for a rejected
		// one. Generated from the lowering's own keyword table.
		SOURCES.put(LispNames.WRITE_TO_STRING_KEYED_INTERNAL, writeToStringKeyed());
		SOURCES.put(LispNames.PPRINT, """
				(defun pprint (object &optional (stream *standard-output*))
				  (terpri stream)
				  (write object :stream stream :escape t :pretty t)
				  (values))
				""");
		// The three operators that steer a logical block's layout write their marker
		// onto the pretty stream of the block in progress, which the block's layout
		// reads (pretty-printer.lisp, .kb/pretty-printer.md). On any other stream, or
		// while *print-pretty* is nil, they do nothing (CLHS); a wrong kind signals a
		// type-error whatever *print-pretty* is, as SBCL's do.
		SOURCES.put(LispNames.PPRINT_NEWLINE, """
				(defun pprint-newline (kind &optional (stream *standard-output*))
				  (%check-stream stream 'pprint-newline t)
				  (let ((code (cond ((eq kind :linear) #\\l) ((eq kind :fill) #\\f)
				                    ((eq kind :miser) #\\m) ((eq kind :mandatory) #\\M)
				                    (t (%operand-type-error kind 'pprint-newline
				                                            '(member :linear :fill :miser :mandatory)))))
				        (target (%pp-target stream)))
				    (when (and *print-pretty* (%pp-stream-p target))
				      (%pp-emit target 3 code nil)))
				  nil)
				""");
		SOURCES.put(LispNames.PPRINT_INDENT, """
				(defun pprint-indent (relative-to n &optional (stream *standard-output*))
				  (%check-stream stream 'pprint-indent t)
				  (let ((code (cond ((eq relative-to :block) #\\b) ((eq relative-to :current) #\\c)
				                    (t (%operand-type-error relative-to 'pprint-indent
				                                            '(member :block :current)))))
				        (target (%pp-target stream)))
				    (unless (realp n)
				      (%operand-type-error n 'pprint-indent 'real))
				    (when (and *print-pretty* (%pp-stream-p target))
				      (%pp-emit target 4 code (list (truncate n)))))
				  nil)
				""");
		SOURCES.put(LispNames.PPRINT_TAB, """
				(defun pprint-tab (kind colnum colinc &optional (stream *standard-output*))
				  (%check-stream stream 'pprint-tab t)
				  (let ((code (cond ((eq kind :line) #\\l) ((eq kind :section) #\\s)
				                    ((eq kind :line-relative) #\\L) ((eq kind :section-relative) #\\S)
				                    (t (%operand-type-error kind 'pprint-tab
				                                            '(member :line :section :line-relative
				                                              :section-relative)))))
				        (target (%pp-target stream)))
				    (unless (and (integerp colnum) (>= colnum 0))
				      (%operand-type-error colnum 'pprint-tab '(integer 0 *)))
				    (unless (and (integerp colinc) (>= colinc 0))
				      (%operand-type-error colinc 'pprint-tab '(integer 0 *)))
				    (when (and *print-pretty* (%pp-stream-p target))
				      (%pp-emit target 5 code (list colnum colinc))))
				  nil)
				""");
		// The three list printers CLHS defines through pprint-logical-block (its Notes
		// give pprint-tabular's definition): a fill, a linear, and a fill newline after
		// a tab to the next column, after each element.
		SOURCES.put(LispNames.PPRINT_FILL, """
				(defun pprint-fill (stream object &optional (colon-p t) at-sign-p)
				  (declare (ignore at-sign-p))
				  (%check-stream stream 'pprint-fill t)
				  (pprint-logical-block (stream object :prefix (if colon-p "(" "") :suffix (if colon-p ")" ""))
				    (pprint-exit-if-list-exhausted)
				    (loop (write (pprint-pop) :stream stream)
				          (pprint-exit-if-list-exhausted)
				          (write-char #\\Space stream)
				          (pprint-newline :fill stream)))
				  nil)
				""");
		SOURCES.put(LispNames.PPRINT_LINEAR, """
				(defun pprint-linear (stream object &optional (colon-p t) at-sign-p)
				  (declare (ignore at-sign-p))
				  (%check-stream stream 'pprint-linear t)
				  (pprint-logical-block (stream object :prefix (if colon-p "(" "") :suffix (if colon-p ")" ""))
				    (pprint-exit-if-list-exhausted)
				    (loop (write (pprint-pop) :stream stream)
				          (pprint-exit-if-list-exhausted)
				          (write-char #\\Space stream)
				          (pprint-newline :linear stream)))
				  nil)
				""");
		SOURCES.put(LispNames.PPRINT_TABULAR, """
				(defun pprint-tabular (stream object &optional (colon-p t) at-sign-p (tabsize 16))
				  (declare (ignore at-sign-p))
				  (%check-stream stream 'pprint-tabular t)
				  (pprint-logical-block (stream object :prefix (if colon-p "(" "") :suffix (if colon-p ")" ""))
				    (pprint-exit-if-list-exhausted)
				    (loop (write (pprint-pop) :stream stream)
				          (pprint-exit-if-list-exhausted)
				          (write-char #\\Space stream)
				          (pprint-tab :section-relative 0 (or tabsize 16) stream)
				          (pprint-newline :fill stream)))
				  nil)
				""");
		// A pprint dispatch table is a one-element LIST holding the entry list, so
		// set-pprint-dispatch can mutate a table it was handed (rplaca) -- the whole
		// point
		// of the (copy-pprint-dispatch) + set-pprint-dispatch idiom esrap builds its
		// result
		// printer with. Each entry is (type-specifier function priority).
		SOURCES.put(LispNames.COPY_PPRINT_DISPATCH, """
				(defun copy-pprint-dispatch (&optional (table *print-pprint-dispatch*))
				  (list (if (consp table) (copy-list (car table)) nil)))
				""");
		SOURCES.put(LispNames.SET_PPRINT_DISPATCH, """
				(defun set-pprint-dispatch (type-specifier function
				                            &optional (priority 0) (table *print-pprint-dispatch*))
				  (when (consp table)
				    (let ((kept nil))
				      (dolist (entry (car table))
				        (unless (equal (car entry) type-specifier)
				          (setq kept (cons entry kept))))
				      (when function
				        (setq kept (cons (list type-specifier function priority) kept)))
				      (rplaca table (reverse kept))))
				  nil)
				""");
		SOURCES.put(LispNames.PPRINT_DISPATCH, """
				(defun pprint-dispatch (object &optional (table *print-pprint-dispatch*))
				  (let ((best nil))
				    (when (consp table)
				      (dolist (entry (car table))
				        (when (and (typep object (car entry))
				                   (or (null best) (> (third entry) (third best))))
				          (setq best entry))))
				    (if best
				        (values (second best) t)
				        (values #'%pprint-dispatch-default nil))))
				""");
		SOURCES.put(LispNames.PPRINT_DISPATCH_DEFAULT, """
				(defun %pprint-dispatch-default (stream object)
				  (write object :stream stream))
				""");
	}

	/** Readtables, random states and the reader. */
	private static void readerSources() {
		// The readtable family (.kb/readtables.md): a readtable is an instance of the
		// fixed LispLayout.READTABLE layout -- slot 0 the readtable-case keyword, slot 1
		// an eql table from a character to its syntax entry, holding ONLY the characters
		// whose syntax differs from the standard one. An entry is the list
		// (KIND FN NON-TERMINATING-P SUBS STD): KIND one of :whitespace :constituent
		// :macro :single-escape :multiple-escape, FN the macro function, SUBS a dispatch
		// character's table (sub-char -> (FN . STD-SUB)), and STD the standard character
		// whose standard function FN is -- the mark the interpreter's reader acts on
		// natively, where any other function is called. One definition on every backend:
		// the interpreter's reader consults the table for source, the readtable reader
		// below (%rtr-) for every run-time read.
		SOURCES.put(LispNames.RT_MAKE_INTERNAL, """
				(defun %rt-make ()
				  (%obj-new '%READTABLE :upcase (make-hash-table :test 'equal)))
				""");
		// A random-state is a value of the fixed LispLayout.RANDOM_STATE layout: the seed
		// of
		// its next draw, or nil before the first one, which (make-random-state t) leaves
		// it
		// at (.kb/random.md). A copy of a state nothing has drawn from draws once, and
		// with
		// the seed that gives both go on alike.
		SOURCES.put(LispNames.RANDOM_IN_INTERNAL, """
				(defun %random-in (%rn-limit %rn-state)
				  (if (%obj-is %rn-state '%RANDOM-STATE)
				      (let ((%rn-drawn (%random-from %rn-limit (%obj-ref %rn-state 0))))
				        (%obj-set %rn-state 0 (cdr %rn-drawn))
				        (car %rn-drawn))
				      (error 'type-error :datum %rn-state :expected-type 'random-state)))
				""");
		SOURCES.put(LispNames.RANDOM_STATE_P, """
				(defun random-state-p (object)
				  (%obj-is object '%RANDOM-STATE))
				""");
		SOURCES.put(LispNames.MAKE_RANDOM_STATE, """
				(defun make-random-state (&optional state)
				  (if (eq state t)
				      (%obj-new '%RANDOM-STATE nil)
				      (let ((%rn-state (or state *random-state*)))
				        (if (and (%obj-is %rn-state '%RANDOM-STATE) (%obj-ref %rn-state 0))
				            nil
				            (%random-in 1 %rn-state))
				        (%obj-new '%RANDOM-STATE (%obj-ref %rn-state 0)))))
				""");
		SOURCES.put(LispNames.READTABLEP, """
				(defun readtablep (object)
				  (%obj-is object '%READTABLE))
				""");
		SOURCES.put(LispNames.RT_STANDARD_INTERNAL, """
				(defvar %rt-standard nil)
				(defun %rt-standard ()
				  (or %rt-standard (setq %rt-standard (%rt-make))))
				""");
		SOURCES.put(LispNames.RT_DESIGNATOR_INTERNAL, """
				(defun %rt-designator (readtable)
				  (cond ((null readtable) (%rt-standard))
				        ((readtablep readtable) readtable)
				        (t (error 'type-error :datum readtable :expected-type 'readtable))))
				""");
		// The standard macro functions, made once per character so a function read
		// back with get-macro-character is EQ to the one installed (named-readtables'
		// merge compares them with EQ).
		SOURCES.put(LispNames.RT_STD_FN_INTERNAL, """
				(defvar %rt-std-fns nil)
				(defun %rt-std-fn (c)
				  (let ((hit (assoc c %rt-std-fns)))
				    (if hit
				        (cdr hit)
				        (let ((fn (lambda (stream char) (%rt-call-standard stream char c))))
				          (setq %rt-std-fns (cons (cons c fn) %rt-std-fns))
				          fn))))
				""");
		SOURCES.put(LispNames.RT_STD_OF_INTERNAL, """
				(defvar %rt-std-fns nil)
				(defun %rt-std-of (fn)
				  (dolist (e %rt-std-fns nil)
				    (when (eq (cdr e) fn) (return (car e)))))
				""");
		// What calling a standard macro function does: the comment and the stray close
		// parenthesis act here, every other one gives its character back and reads the
		// datum it starts by STD's standard syntax -- a plain read would dispatch to
		// whatever the current readtable installed under the character, a function that
		// may be the one calling this (pythonic-string-reader's `"` falls back to the
		// standard one). The read is %rt-read-as: a plain read under a plain readtable,
		// what STD does (%rtr-standard) under any other in a program that can change one
		// (READTABLE_ARMS); the source reader of the interpreter reads its own text
		// natively in front of both, that one character by STD.
		SOURCES.put(LispNames.RT_CALL_STANDARD_INTERNAL, """
				(defun %rt-call-standard (stream char std)
				  (cond ((char= std #\\;) (read-line stream nil nil) (values))
				        ((char= std #\\))
				         (error 'reader-error :format-control "unmatched close parenthesis" :stream stream))
				        (t (unread-char char stream) (%rt-read-as stream std))))
				""");
		SOURCES.put(LispNames.RT_READ_AS_INTERNAL, """
				(defun %rt-read-as (stream std)
				  (declare (ignore std))
				  (read-preserving-whitespace stream t nil t))
				""");
		// The standard dispatch table of #, made once: the CLHS 2.4.8 sub-characters plus
		// the ones this reader adds (#f( #d( #L #N@). A standard sub-function is compared
		// and copied; called, it signals here, and does what it stands for in a program
		// that reads with a readtable (READTABLE_SOURCES).
		SOURCES.put(LispNames.RT_STD_SUBS_INTERNAL, """
				(defvar %rt-std-subs nil)
				(defun %rt-std-subs ()
				  (or %rt-std-subs
				      (let ((table (make-hash-table :test 'equal)))
				        (dolist (c (append (coerce "\\\\'(*:.BOXRCASP=#+-|<)FDL@" 'list)
				                           (list #\\Space #\\Tab #\\Newline #\\Page #\\Return)))
				          (setf (gethash c table)
				                (cons (let ((sub c))
				                        (lambda (stream char arg)
				                          (declare (ignore stream char arg))
				                          (error "the standard #~A dispatch function cannot be called directly" sub)))
				                      c)))
				        (setq %rt-std-subs table))))
				""");
		SOURCES.put(LispNames.RT_STD_SUB_OF_INTERNAL, """
				(defun %rt-std-sub-of (fn)
				  (let ((found nil))
				    (maphash (lambda (k v) (when (eq (car v) fn) (setq found k))) (%rt-std-subs))
				    found))
				""");
		SOURCES.put(LispNames.RT_STD_ENTRY_INTERNAL, """
				(defun %rt-std-entry (c)
				  (cond ((member c '(#\\( #\\) #\\' #\\; #\\" #\\` #\\,))
				         (list :macro (%rt-std-fn c) nil nil c))
				        ((char= c #\\#) (list :macro (%rt-dispatcher) t (%rt-std-subs) c))
				        ((member c '(#\\Space #\\Tab #\\Newline #\\Page #\\Return))
				         (list :whitespace nil nil nil nil))
				        ((char= c #\\\\) (list :single-escape nil nil nil nil))
				        ((char= c #\\|) (list :multiple-escape nil nil nil nil))
				        (t (list :constituent nil nil nil nil))))
				""");
		SOURCES.put(LispNames.RT_ENTRY_INTERNAL, """
				(defun %rt-entry (rt c)
				  (or (gethash c (%obj-ref rt 1)) (%rt-std-entry c)))
				""");
		SOURCES.put(LispNames.RT_COPY_ENTRY_INTERNAL, """
				(defun %rt-copy-entry (e)
				  (list (first e) (second e) (third e)
				        (when (fourth e)
				          (let ((copy (make-hash-table :test 'equal)))
				            (maphash (lambda (k v) (setf (gethash k copy) v)) (fourth e))
				            copy))
				        (fifth e)))
				""");
		SOURCES.put(LispNames.RT_OWN_ENTRY_INTERNAL, """
				(defun %rt-own-entry (rt c)
				  (let ((chars (%obj-ref rt 1)))
				    (or (gethash c chars)
				        (setf (gethash c chars) (%rt-copy-entry (%rt-std-entry c))))))
				""");
		// The ONE dispatching function every dispatch macro character has, # included:
		// the optional decimal argument, the sub-character, and the function the
		// readtable holds for it. One object, so get-macro-character answers EQ functions
		// for # in every readtable -- named-readtables' merge compares them with EQ, and
		// a dispatch character made by make-dispatch-macro-character must not conflict
		// with the standard one. A sub-character the readtable holds no function for is a
		// reader-error (CLHS 2.4.8).
		SOURCES.put(LispNames.RT_DISPATCHER_INTERNAL, """
				(defvar %rt-dispatcher nil)
				(defun %rt-dispatcher ()
				  (or %rt-dispatcher
				      (setq %rt-dispatcher
				            (lambda (stream char)
				              (let ((arg nil) (sub (read-char stream t nil t)))
				                (do () ((not (digit-char-p sub)))
				                  (setq arg (+ (* (or arg 0) 10) (digit-char-p sub)))
				                  (setq sub (read-char stream t nil t)))
				                (let ((fn (get-dispatch-macro-character char sub)))
				                  (if fn
				                      (funcall (the rontolisp::%function fn) stream sub arg)
				                      (error 'reader-error
				                             :format-control (%text-control
				                                              (concatenate 'string "no dispatch function defined for "
				                                                           (%string char) (%string sub)))
				                             :stream stream))))))))
				""");
		SOURCES.put(LispNames.COPY_READTABLE, """
				(defun copy-readtable (&optional (from-readtable *readtable*) to-readtable)
				  (let ((from (%rt-designator from-readtable))
				        (to (or to-readtable (%rt-make)))
				        (chars (make-hash-table :test 'equal)))
				    (maphash (lambda (k v) (setf (gethash k chars) (%rt-copy-entry v))) (%obj-ref from 1))
				    (%obj-set to 0 (%obj-ref from 0))
				    (%obj-set to 1 chars)
				    to))
				""");
		SOURCES.put(LispNames.READTABLE_CASE, """
				(defun readtable-case (readtable)
				  (unless (readtablep readtable)
				    (error 'type-error :datum readtable :expected-type 'readtable))
				  (%obj-ref readtable 0))
				(defun (setf readtable-case) (mode readtable)
				  (unless (readtablep readtable)
				    (error 'type-error :datum readtable :expected-type 'readtable))
				  (unless (member mode '(:upcase :downcase :preserve :invert))
				    (error 'type-error :datum mode :expected-type '(member :upcase :downcase :preserve :invert)))
				  (%obj-set readtable 0 mode)
				  mode)
				""");
		SOURCES.put(LispNames.GET_MACRO_CHARACTER, """
				(defun get-macro-character (char &optional (readtable *readtable*))
				  (let ((e (%rt-entry (%rt-designator readtable) char)))
				    (if (eq (first e) :macro)
				        (values (second e) (third e))
				        (values nil nil))))
				""");
		SOURCES.put(LispNames.SET_MACRO_CHARACTER, """
				(defun set-macro-character (char new-function &optional non-terminating-p (readtable *readtable*))
				  (setf (gethash char (%obj-ref readtable 1))
				        (list :macro (the rontolisp::%function-designator new-function) (if non-terminating-p t nil)
				              nil (%rt-std-of new-function)))
				  t)
				""");
		SOURCES.put(LispNames.MAKE_DISPATCH_MACRO_CHARACTER, """
				(defun make-dispatch-macro-character (char &optional non-terminating-p (readtable *readtable*))
				  (setf (gethash char (%obj-ref readtable 1))
				        (list :macro (%rt-dispatcher) (if non-terminating-p t nil) (make-hash-table :test 'equal) nil))
				  t)
				""");
		SOURCES.put(LispNames.GET_DISPATCH_MACRO_CHARACTER, """
				(defun get-dispatch-macro-character (disp-char sub-char &optional (readtable *readtable*))
				  (let ((subs (fourth (%rt-entry (%rt-designator readtable) disp-char))))
				    (unless subs (error "~S is not a dispatching macro character" disp-char))
				    (if (digit-char-p sub-char) nil (car (gethash (char-upcase sub-char) subs)))))
				""");
		SOURCES.put(LispNames.SET_DISPATCH_MACRO_CHARACTER, """
				(defun set-dispatch-macro-character (disp-char sub-char new-function &optional (readtable *readtable*))
				  (unless (fourth (%rt-entry readtable disp-char))
				    (error "~S is not a dispatching macro character" disp-char))
				  (when (digit-char-p sub-char)
				    (error "the sub-character ~S is a decimal digit" sub-char))
				  (let ((subs (fourth (%rt-own-entry readtable disp-char))))
				    (if new-function
				        (setf (gethash (char-upcase sub-char) subs)
				              (cons (the rontolisp::%function-designator new-function) (%rt-std-sub-of new-function)))
				        (remhash (char-upcase sub-char) subs))
				    t))
				""");
		SOURCES.put(LispNames.SET_SYNTAX_FROM_CHAR, """
				(defun set-syntax-from-char (to-char from-char &optional (to-readtable *readtable*) from-readtable)
				  (setf (gethash to-char (%obj-ref to-readtable 1))
				        (%rt-copy-entry (%rt-entry (%rt-designator from-readtable) from-char)))
				  t)
				""");
		// The macro characters of a readtable, the standard ones included, as
		// named-readtables' iterator yields them: (char fn non-terminating-p dispatch-p
		// ((sub . fn) ...)). What its derived %make-readtable-iterator walks instead of
		// grovelling every code point twice.
		SOURCES.put(LispNames.READTABLE_MACRO_ENTRIES_INTERNAL, """
				(defun %readtable-macro-entries (readtable)
				  (let ((rt (%rt-designator readtable)) (seen nil) (entries nil))
				    (maphash (lambda (c e) (setq seen (cons c seen))
				               (when (eq (first e) :macro) (setq entries (cons (cons c e) entries))))
				             (%obj-ref rt 1))
				    (dolist (c (coerce "()';\\"`,#" 'list))
				      (unless (member c seen) (setq entries (cons (cons c (%rt-std-entry c)) entries))))
				    (mapcar (lambda (ce)
				              (let ((e (cdr ce)) (alist nil))
				                (when (fourth e)
				                  (maphash (lambda (k v) (setq alist (cons (cons k (car v)) alist))) (fourth e)))
				                (list (car ce) (second e) (third e) (if (fourth e) t nil) alist)))
				            entries)))
				""");
		// read-delimited-list: the datums up to CHAR, which the reader consumes. The
		// interpreter serves a string stream natively under a non-standard readtable
		// (LispEvaluator), where the delimiter is a terminating macro character.
		SOURCES.put(LispNames.READ_DELIMITED_LIST, """
				(defun read-delimited-list (char &optional stream recursive-p)
				  (declare (ignore recursive-p))
				  (let ((items nil))
				    (do ((c (peek-char t stream t nil t) (peek-char t stream t nil t)))
				        ((char= c char) (read-char stream) (nreverse items))
				      (setq items (cons (read stream t nil t) items)))))
				""");
		// read: exactly ONE datum's characters off the stream, leaving it positioned
		// after them -- CL's contract, and the reason a second datum on the same line
		// is not lost. The scanner below only DELIMITS the datum (it is the lexer's
		// raw skipDatum walk, written in rontolisp); read-from-string then parses the
		// text it collected, so the datum syntax has exactly one definition per
		// backend and this family never has to agree with it about what a value means.
		//
		// The one character a token's terminator has to give back rides the SAME
		// pushback cell unread-char uses (unread-char.lisp on the compile paths, the
		// Environment cell on the interpreter), which is what lets read and read-line
		// be mixed on one stream. See .kb/read-load-streams.md.
		//
		// The (values ...) around the parse is load-bearing: read-from-string answers
		// its stop index as a SECOND value, and CL's read answers ONE value. Left bare,
		// the index would ride out of read's tail through the spill and surface as a
		// second value of every (read s).
		SOURCES.put(LispNames.READ, """
				(defun read (&optional stream (eof-error-p t) eof-value recursive-p)
				  (%check-stream (or stream *standard-input*) 'read t)
				  (let ((%rd-out (make-string-output-stream)))
				    (if (%rd-datum stream %rd-out)
				        (let ((%rd-text (get-output-stream-string %rd-out)))
				          (let ((%rd-c (read-char stream nil nil)))
				            (when (and %rd-c (not (%rd-whitespace-p %rd-c)))
				              (unread-char %rd-c stream)))
				          (close %rd-out)
				          (values (read-from-string %rd-text)))
				        (progn
				          (close %rd-out)
				          (if eof-error-p (error 'end-of-file :stream (or stream *standard-input*)) eof-value)))))
				""");
		// read's scan, with the terminator left where it stopped: a token's already rides
		// the pushback cell, and whatever follows any other datum was never taken.
		SOURCES.put(LispNames.READ_PRESERVING_WHITESPACE, """
				(defun read-preserving-whitespace (&optional stream (eof-error-p t) eof-value recursive-p)
				  (%check-stream (or stream *standard-input*) 'read-preserving-whitespace t)
				  (let ((%rd-out (make-string-output-stream)))
				    (if (%rd-datum stream %rd-out)
				        (let ((%rd-text (get-output-stream-string %rd-out)))
				          (close %rd-out)
				          (values (read-from-string %rd-text)))
				        (progn
				          (close %rd-out)
				          (if eof-error-p (error 'end-of-file :stream (or stream *standard-input*)) eof-value)))))
				""");
		// What an array made with the element type holds: one definition of what upgrades
		// to what, make-array's.
		SOURCES.put(LispNames.UPGRADED_ARRAY_ELEMENT_TYPE, """
				(defun upgraded-array-element-type (typespec &optional environment)
				  (array-element-type (make-array 0 :element-type typespec)))
				""");
		// What a define-method-combination body refuses a method or a generic with.
		SOURCES.put(LispNames.INVALID_METHOD_ERROR, """
				(defun invalid-method-error (method format-control &rest args)
				  (error "Invalid method ~S: ~A" method (apply #'format nil format-control args)))
				""");
		SOURCES.put(LispNames.METHOD_COMBINATION_ERROR, """
				(defun method-combination-error (format-control &rest args)
				  (error "Invalid method combination: ~A" (apply #'format nil format-control args)))
				""");
		SOURCES.put(LispNames.RD_DATUM, """
				(defun %rd-datum (%rd-s %rd-out)
				  (let ((%rd-c (%rd-skip %rd-s)))
				    (if (null %rd-c) nil (%rd-dispatch %rd-c %rd-s %rd-out))))
				""");
		SOURCES.put(LispNames.RD_DISPATCH, """
				(defun %rd-dispatch (%rd-c %rd-s %rd-out)
				  (cond
				    ((char= %rd-c #\\() (write-char %rd-c %rd-out) (%rd-list %rd-s %rd-out) t)
				    ((char= %rd-c #\\") (write-char %rd-c %rd-out) (%rd-string %rd-s %rd-out) t)
				    ((char= %rd-c #\\)) (error 'reader-error :format-control "Unexpected ')'"
				                                  :stream (or %rd-s *standard-input*)))
				    ((char= %rd-c #\\#) (%rd-sharp %rd-s %rd-out))
				    ((or (char= %rd-c #\\') (char= %rd-c #\\`))
				     (write-char %rd-c %rd-out)
				     (or (%rd-datum %rd-s %rd-out)
				         (error 'end-of-file :stream (or %rd-s *standard-input*))))
				    ((char= %rd-c #\\,)
				     (write-char %rd-c %rd-out)
				     (let ((%rd-d (read-char %rd-s nil nil)))
				       (cond ((null %rd-d) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				             ((or (char= %rd-d #\\@) (char= %rd-d #\\.))
				              (write-char %rd-d %rd-out))
				             (t (unread-char %rd-d %rd-s)))
				       (or (%rd-datum %rd-s %rd-out)
				           (error 'end-of-file :stream (or %rd-s *standard-input*)))))
				    (t (write-char %rd-c %rd-out)
				       (cond ((char= %rd-c #\\|) (%rd-bars %rd-s %rd-out))
				             ((char= %rd-c #\\\\)
				              (let ((%rd-e (read-char %rd-s nil nil)))
				                (when %rd-e (write-char %rd-e %rd-out))))
				             (t nil))
				       (%rd-token-rest %rd-s %rd-out)
				       t)))
				""");
		// A dispatch: an infix decimal argument (CLHS 2.4), then the sub-character. #<,
		// #) and # followed by whitespace are reader errors (CLHS 2.4.9), and #n# names a
		// label: nothing follows it. Where %rd-marks is bound (%read-guarded, to a cons
		// of t or :read-eval and a count), a label and -- with an evaluator in it -- a #.
		// are written as marker lists the emitted reader reads and %rd-unmark resolves:
		// (%rd-label= k "n" datum), (%rd-label# k "n"), (%rd-eval k datum), k the
		// marker's ordinal in the text, which orders a structure's slots by their text.
		// The label is a string, and the ordinal a decimal integer with a trailing dot,
		// whatever *read-base* says. A list or a string directly behind the sub-character
		// is the syntax's own; behind a token (#x1f, #*101, #:g) it is the next datum,
		// but
		// for #bf16( . A local function taking arguments here would make every program
		// that
		// reads keep each built-in callable by name on the JVM.
		SOURCES.put(LispNames.RD_SHARP, """
				(defvar %rd-marks nil)
				(defun %rd-sharp (%rd-s %rd-out)
				  (let ((%rd-d (read-char %rd-s nil nil)) (%rd-arg nil))
				    (do () ((not (and %rd-d (digit-char-p %rd-d))))
				      (setq %rd-arg (cons %rd-d %rd-arg))
				      (setq %rd-d (read-char %rd-s nil nil)))
				    (flet ((%rd-head ()
				             (write-char #\\# %rd-out)
				             (dolist (%rd-a (reverse %rd-arg)) (write-char %rd-a %rd-out))
				             (write-char %rd-d %rd-out)))
				      (cond
				        ((null %rd-d) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				        ((char= %rd-d #\\|) (%rd-block-comment %rd-s) (%rd-datum %rd-s %rd-out))
				        ((or (char= %rd-d #\\<) (char= %rd-d #\\)) (%rd-whitespace-p %rd-d))
				         (error 'reader-error :format-control "Illegal sharp macro character"
				                              :stream (or %rd-s *standard-input*)))
				        ((char= %rd-d #\\\\) (%rd-head) (%rd-char-literal %rd-s %rd-out))
				        ((or (and %rd-marks %rd-arg (or (char= %rd-d #\\#) (char= %rd-d #\\=)))
				             (and (eq (car %rd-marks) :read-eval) (char= %rd-d #\\.)))
				         (write-string (cond ((char= %rd-d #\\#) "(cl-user::%rd-label# ")
				                             ((char= %rd-d #\\=) "(cl-user::%rd-label= ")
				                             (t "(cl-user::%rd-eval "))
				                       %rd-out)
				         (write-string (%princ-to-string (setf (cdr %rd-marks) (+ (cdr %rd-marks) 1))) %rd-out)
				         (write-string ". " %rd-out)
				         (unless (char= %rd-d #\\.)
				           (write-char #\\" %rd-out)
				           (dolist (%rd-a (reverse %rd-arg)) (write-char %rd-a %rd-out))
				           (write-string (if (char= %rd-d #\\#) "\\")" "\\" ") %rd-out))
				         (unless (char= %rd-d #\\#)
				           (or (%rd-datum %rd-s %rd-out)
				               (error 'end-of-file :stream (or %rd-s *standard-input*)))
				           (write-char #\\) %rd-out))
				         t)
				        ((or (char= %rd-d #\\') (char= %rd-d #\\.) (char= %rd-d #\\=)
				             (char= %rd-d #\\c) (char= %rd-d #\\C) (char= %rd-d #\\p) (char= %rd-d #\\P)
				             (and %rd-arg (or (char= %rd-d #\\a) (char= %rd-d #\\A))))
				         (%rd-head)
				         (or (%rd-datum %rd-s %rd-out)
				             (error 'end-of-file :stream (or %rd-s *standard-input*))))
				        ((char= %rd-d #\\() (%rd-head) (%rd-list %rd-s %rd-out) t)
				        ((char= %rd-d #\\#) (%rd-head) t)
				        ((or (char= %rd-d #\\+) (char= %rd-d #\\-))
				         (if (%rd-guard %rd-d %rd-s)
				             (or (%rd-datum %rd-s %rd-out)
				                 (error 'end-of-file :stream (or %rd-s *standard-input*)))
				             (%rd-datum %rd-s %rd-out)))
				        (t
				         (%rd-head)
				         (let ((%rd-e (read-char %rd-s nil nil)))
				           (cond ((null %rd-e) t)
				                 ((or (char= %rd-d #\\*) (char= %rd-d #\\:)
				                      (not (or (char= %rd-e #\\() (char= %rd-e #\\"))))
				                  (unread-char %rd-e %rd-s)
				                  (%rd-token-rest %rd-s %rd-out)
				                  (when (and (or (char= %rd-d #\\b) (char= %rd-d #\\B))
				                             (or (char= %rd-e #\\f) (char= %rd-e #\\F)))
				                    (%rd-datum %rd-s %rd-out))
				                  t)
				                 (t (%rd-dispatch %rd-e %rd-s %rd-out)))))))))
				""");
		// #+ / #- resolved by the scanner itself, against the live *features*: a guard
		// that fails skips the form behind it and the scan goes on to the next datum
		// (CLHS 2.4.8.17), so read answers what follows instead of ending at the guard.
		// The skip is the scanner's own walk, which delimits and parses nothing, so a
		// nested guard inside the skipped form is evaluated like any other (the
		// #+f #+f A B idiom skips both forms when f is absent). Answers whether the
		// guard held; the form behind a holding one is the caller's to scan.
		SOURCES.put(LispNames.RD_GUARD, """
				(defun %rd-guard (%rd-d %rd-s)
				  (let ((%rd-hold (%rd-featurep (%rd-feature %rd-s))))
				    (if (if (char= %rd-d #\\+) %rd-hold (not %rd-hold))
				        t
				        (let ((%rd-skipped (make-string-output-stream)))
				          (or (%rd-datum %rd-s %rd-skipped)
				              (error 'end-of-file :stream (or %rd-s *standard-input*)))
				          (close %rd-skipped)
				          nil))))
				""");
		// A feature expression, read as CL reads it: with *package* bound to KEYWORD
		// (CLHS 24.1.2.1.1), so an unqualified name is a keyword and only a qualified
		// one names a symbol of its package. A token without a package marker is read
		// with a colon in front, which is that binding for the one reader every backend
		// has.
		SOURCES.put(LispNames.RD_FEATURE, """
				(defun %rd-feature (%rd-s)
				  (let ((%rd-c (%rd-skip %rd-s)))
				    (cond
				      ((null %rd-c) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				      ((char= %rd-c #\\()
				       (let ((%rd-items nil))
				         (do ((%rd-d (%rd-skip %rd-s) (%rd-skip %rd-s)))
				             ((and %rd-d (char= %rd-d #\\))) (nreverse %rd-items))
				           (when (null %rd-d) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				           (unread-char %rd-d %rd-s)
				           (setq %rd-items (cons (%rd-feature %rd-s) %rd-items)))))
				      (t
				       (unread-char %rd-c %rd-s)
				       (let ((%rd-o (make-string-output-stream)))
				         (or (%rd-datum %rd-s %rd-o)
				             (error 'end-of-file :stream (or %rd-s *standard-input*)))
				         (let* ((%rd-text (get-output-stream-string %rd-o))
				                (%rd-x (read-from-string %rd-text)))
				           (close %rd-o)
				           (if (and (symbolp %rd-x) (not (position #\\: %rd-text)))
				               (read-from-string (concatenate 'string ":" %rd-text))
				               %rd-x)))))))
				""");
		// Whether a feature expression holds in the live *features* (CLHS 24.1.2.1). A
		// qualified name matches a non-keyword entry by its name: a rontolisp symbol does
		// not carry its package, so a symbol read back is not EQ to the one pushed.
		SOURCES.put(LispNames.RD_FEATUREP, """
				(defun %rd-featurep (%rd-x)
				  (cond
				    ((keywordp %rd-x) (if (member %rd-x *features*) t nil))
				    ((symbolp %rd-x)
				     (dolist (%rd-f *features* nil)
				       (when (and (symbolp %rd-f) (not (keywordp %rd-f))
				                  (string= (%symbol-name %rd-f) (%symbol-name %rd-x)))
				         (return t))))
				    ((atom %rd-x) (error "invalid feature expression: ~S" %rd-x))
				    ((eq (car %rd-x) :not)
				     (cond ((null (cdr %rd-x))
				            (error "too few subexpressions in feature expression: ~S" %rd-x))
				           ((cddr %rd-x)
				            (error "too many subexpressions in feature expression: ~S" %rd-x))
				           (t (not (%rd-featurep (cadr %rd-x))))))
				    ((eq (car %rd-x) :and)
				     (dolist (%rd-y (cdr %rd-x) t)
				       (unless (%rd-featurep %rd-y) (return nil))))
				    ((eq (car %rd-x) :or)
				     (dolist (%rd-y (cdr %rd-x) nil)
				       (when (%rd-featurep %rd-y) (return t))))
				    (t (error "unknown operator in feature expression: ~S" %rd-x))))
				""");
		SOURCES.put(LispNames.RD_LIST, """
				(defun %rd-list (%rd-s %rd-out)
				  (do ((%rd-depth 1) (%rd-at t))
				      ((= %rd-depth 0) nil)
				    (let ((%rd-c (read-char %rd-s nil nil)))
				      (setq %rd-at
				            (cond
				              ((null %rd-c) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				              ((char= %rd-c #\\()
				               (write-char %rd-c %rd-out) (setq %rd-depth (+ %rd-depth 1)) t)
				              ((char= %rd-c #\\))
				               (write-char %rd-c %rd-out) (setq %rd-depth (- %rd-depth 1)) t)
				              ((char= %rd-c #\\")
				               (write-char %rd-c %rd-out) (%rd-string %rd-s %rd-out) t)
				              ((char= %rd-c #\\;)
				               (%rd-skip-line %rd-s) (write-char #\\Newline %rd-out) t)
				              ((char= %rd-c #\\|)
				               (write-char %rd-c %rd-out) (%rd-bars %rd-s %rd-out) nil)
				              ((char= %rd-c #\\\\)
				               (write-char %rd-c %rd-out)
				               (let ((%rd-e (read-char %rd-s nil nil)))
				                 (when %rd-e (write-char %rd-e %rd-out)))
				               nil)
				              ((char= %rd-c #\\#)
				               (let ((%rd-d (read-char %rd-s nil nil)))
				                 (cond
				                   ((null %rd-d) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				                   ((char= %rd-d #\\|) (%rd-block-comment %rd-s) %rd-at)
				                   ((char= %rd-d #\\\\)
				                    (write-char %rd-c %rd-out) (write-char %rd-d %rd-out)
				                    (let ((%rd-e (read-char %rd-s nil nil)))
				                      (if (null %rd-e)
				                          (error 'end-of-file :stream (or %rd-s *standard-input*))
				                          (write-char %rd-e %rd-out)))
				                    nil)
				                   ((char= %rd-d #\\()
				                    (write-char %rd-c %rd-out) (write-char %rd-d %rd-out)
				                    (setq %rd-depth (+ %rd-depth 1))
				                    t)
				                   ((and %rd-at (or (digit-char-p %rd-d) (char= %rd-d #\\.)))
				                    (unread-char %rd-d %rd-s)
				                    (%rd-sharp %rd-s %rd-out)
				                    t)
				                   ((and %rd-at (or (char= %rd-d #\\+) (char= %rd-d #\\-)))
				                    (write-char #\\Space %rd-out)
				                    (when (%rd-guard %rd-d %rd-s)
				                      (or (%rd-datum %rd-s %rd-out)
				                          (error 'end-of-file :stream (or %rd-s *standard-input*))))
				                    t)
				                   (t (write-char %rd-c %rd-out) (write-char %rd-d %rd-out)
				                      (char= %rd-d #\\')))))
				              (t (write-char %rd-c %rd-out)
				                 (or (%rd-whitespace-p %rd-c) (%rd-terminating-p %rd-c))))))))
				""");
		SOURCES.put(LispNames.RD_STRING, """
				(defun %rd-string (%rd-s %rd-out)
				  (do ((%rd-c (read-char %rd-s nil nil) (read-char %rd-s nil nil)))
				      ((or (null %rd-c) (char= %rd-c #\\"))
				       (if (null %rd-c)
				           (error 'end-of-file :stream (or %rd-s *standard-input*))
				           (write-char %rd-c %rd-out)))
				    (write-char %rd-c %rd-out)
				    (when (char= %rd-c #\\\\)
				      (let ((%rd-e (read-char %rd-s nil nil)))
				        (if (null %rd-e)
				            (error 'end-of-file :stream (or %rd-s *standard-input*))
				            (write-char %rd-e %rd-out))))))
				""");
		SOURCES.put(LispNames.RD_BARS, """
				(defun %rd-bars (%rd-s %rd-out)
				  (do ((%rd-c (read-char %rd-s nil nil) (read-char %rd-s nil nil)))
				      ((or (null %rd-c) (char= %rd-c #\\|))
				       (if (null %rd-c)
				           (error 'end-of-file :stream (or %rd-s *standard-input*))
				           (write-char %rd-c %rd-out)))
				    (write-char %rd-c %rd-out)
				    (when (char= %rd-c #\\\\)
				      (let ((%rd-e (read-char %rd-s nil nil)))
				        (when %rd-e (write-char %rd-e %rd-out))))))
				""");
		SOURCES.put(LispNames.RD_TOKEN_REST, """
				(defun %rd-token-rest (%rd-s %rd-out)
				  (do ((%rd-c (read-char %rd-s nil nil) (read-char %rd-s nil nil)))
				      ((or (null %rd-c) (%rd-whitespace-p %rd-c) (%rd-terminating-p %rd-c))
				       (progn (when %rd-c (unread-char %rd-c %rd-s)) %rd-c))
				    (write-char %rd-c %rd-out)
				    (cond ((char= %rd-c #\\\\)
				           (let ((%rd-e (read-char %rd-s nil nil)))
				             (when %rd-e (write-char %rd-e %rd-out))))
				          ((char= %rd-c #\\|) (%rd-bars %rd-s %rd-out))
				          (t nil))))
				""");
		SOURCES.put(LispNames.RD_CHAR_LITERAL, """
				(defun %rd-char-literal (%rd-s %rd-out)
				  (let ((%rd-c (read-char %rd-s nil nil)))
				    (if (null %rd-c)
				        (error 'end-of-file :stream (or %rd-s *standard-input*))
				        (progn (write-char %rd-c %rd-out)
				               (%rd-token-rest %rd-s %rd-out)
				               t))))
				""");
		SOURCES.put(LispNames.RD_BLOCK_COMMENT, """
				(defun %rd-block-comment (%rd-s)
				  (do ((%rd-depth 1))
				      ((= %rd-depth 0) nil)
				    (let ((%rd-c (read-char %rd-s nil nil)))
				      (cond
				        ((null %rd-c) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				        ((char= %rd-c #\\|)
				         (let ((%rd-d (read-char %rd-s nil nil)))
				           (cond ((null %rd-d) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				                 ((char= %rd-d #\\#) (setq %rd-depth (- %rd-depth 1)))
				                 (t (unread-char %rd-d %rd-s)))))
				        ((char= %rd-c #\\#)
				         (let ((%rd-d (read-char %rd-s nil nil)))
				           (cond ((null %rd-d) (error 'end-of-file :stream (or %rd-s *standard-input*)))
				                 ((char= %rd-d #\\|) (setq %rd-depth (+ %rd-depth 1)))
				                 (t (unread-char %rd-d %rd-s)))))
				        (t nil)))))
				""");
		SOURCES.put(LispNames.RD_SKIP, """
				(defun %rd-skip (%rd-s)
				  (do ((%rd-c (read-char %rd-s nil nil) (read-char %rd-s nil nil)))
				      ((or (null %rd-c)
				           (and (not (%rd-whitespace-p %rd-c)) (not (char= %rd-c #\\;))))
				       %rd-c)
				    (when (char= %rd-c #\\;) (%rd-skip-line %rd-s))))
				""");
		SOURCES.put(LispNames.RD_SKIP_LINE, """
				(defun %rd-skip-line (%rd-s)
				  (do ((%rd-c (read-char %rd-s nil nil) (read-char %rd-s nil nil)))
				      ((or (null %rd-c) (char= %rd-c #\\Newline)) nil)))
				""");
		SOURCES.put(LispNames.RD_WHITESPACE_P, """
				(defun %rd-whitespace-p (%rd-c)
				  (or (char= %rd-c #\\Space) (char= %rd-c #\\Newline) (char= %rd-c #\\Tab)
				      (char= %rd-c #\\Return) (char= %rd-c #\\Page)))
				""");
		SOURCES.put(LispNames.RD_TERMINATING_P, """
				(defun %rd-terminating-p (%rd-c)
				  (or (char= %rd-c #\\() (char= %rd-c #\\)) (char= %rd-c #\\')
				      (char= %rd-c #\\") (char= %rd-c #\\;) (char= %rd-c #\\,)
				      (char= %rd-c #\\`)))
				""");
		// read-from-string with more than the string: CL's whole lambda list over the
		// read scanner above, so the window, the eof handling and the stop index are one
		// definition on every backend (the one-argument call keeps the built-in). A text
		// that is no string is read-from-string's own type-error, after every argument
		// form and before the window (compiler.OperandArgumentChecks). The
		// window is the string stream's subseq -- the bounds refusal %check-bounds also
		// answers, raised once before anything is read. The index is the start plus the
		// stream's position. The terminator the scanner leaves is taken here rather than
		// unread -- no pushed-back character outlives the stream -- and a kept one (not
		// whitespace, or any under :preserve-whitespace) is counted back.
		SOURCES.put(LispNames.READ_FROM_STRING_FULL_INTERNAL, """
				(defun %read-from-string-full (%rfs-string &optional (%rfs-eof-error-p t) %rfs-eof-value
				                               &key ((:start %rfs-start) 0) ((:end %rfs-end))
				                               ((:preserve-whitespace %rfs-preserve)))
				  (let ((%rfs-value nil) (%rfs-index 0))
				    (with-input-from-string (%rfs-s (%check-string %rfs-string 'read-from-string)
				                                    :start %rfs-start :end %rfs-end)
				      (let ((%rfs-out (make-string-output-stream)) (%rfs-kept 0))
				        (setq %rfs-value
				              (if (%rd-datum %rfs-s %rfs-out)
				                  (let ((%rfs-text (get-output-stream-string %rfs-out))
				                        (%rfs-c (read-char %rfs-s nil nil)))
				                    (when (and %rfs-c (or %rfs-preserve (not (%rd-whitespace-p %rfs-c))))
				                      (setq %rfs-kept 1))
				                    (close %rfs-out)
				                    (read-from-string %rfs-text))
				                  (progn
				                    (close %rfs-out)
				                    (if %rfs-eof-error-p (error 'end-of-file :stream %rfs-s) %rfs-eof-value))))
				        (setq %rfs-index (- (+ %rfs-start (file-position %rfs-s)) %rfs-kept))))
				    (values %rfs-value %rfs-index)))
				""");
		// What a load changes in *package* and *readtable* ends with it, and the file it
		// loads is in *load-pathname*: a stream's is the one it was opened on, if any
		// (the 4 is LispLayout.STREAM_PATH_CELL). The name of the second parameter makes
		// its load the raw call (LispMacroExpander.isRawLoadCall). That answers nil for
		// a file it cannot read, t for one it evaluated, or the text from the form on it
		// leaves to read: a syntax of read's own, a malformed datum, the whole file in a
		// program that can change a readtable.
		SOURCES.put(LispNames.LOAD_SOURCE_INTERNAL, """
				(defun %load-source (source |__load_ns|)
				  (let* ((stream (streamp source))
				         (*package* *package*)
				         (*readtable* *readtable*)
				         (*load-pathname* (cond ((not stream) |__load_ns|)
				                                ((%obj-is source '%STREAM) (%obj-ref source 4))))
				         (*load-truename* *load-pathname*)
				         (rest (if stream source (load |__load_ns|))))
				    (when (stringp rest)
				      (setq stream t)
				      (setq rest (make-string-input-stream rest)))
				    (if stream
				        (do ((form (read rest nil rest) (read rest nil rest)))
				            ((eq form rest) t)
				          (eval form))
				        rest)))
				""");
		SOURCES.put(LispNames.READ_LINE_FULL_INTERNAL, """
				(defun %read-line-full (stream eof-error-p eof-value)
				  (read-line stream eof-error-p eof-value))
				""");
		// The compiled one-argument read-from-string under a true *read-suppress* (CLHS
		// 2.2): read's scan over the string, which delimits and builds nothing, so a
		// token
		// no real read accepts passes; the stop index is its answer. The variable is
		// false
		// during the scan so that a #+/#- guard reads its feature expression.
		SOURCES.put(LispNames.READ_SUPPRESSED_INTERNAL, """
				(defun %read-suppressed (%rsu-text)
				  (with-input-from-string (%rsu-s %rsu-text)
				    (let ((%rsu-out (make-string-output-stream)) (%rsu-kept 0) (*read-suppress* nil))
				      (unless (%rd-datum %rsu-s %rsu-out)
				        (error 'end-of-file :stream %rsu-s))
				      (let ((%rsu-c (read-char %rsu-s nil nil)))
				        (when (and %rsu-c (not (%rd-whitespace-p %rsu-c)))
				          (setq %rsu-kept 1)))
				      (close %rsu-out)
				      (- (file-position %rsu-s) %rsu-kept))))
				""");
		// The compiled one-argument read-from-string of a datum holding a #+/#- guard:
		// the emitted reader records the guard (ReadFailure.FEATURE_GUARD) and the call
		// site hands the text here, where read's scanner resolves every guard and the
		// emitted reader reads what is left. Answers the datum and the stop index.
		// A label -- and a #. in the evaluating twin below -- is scanned into a marker
		// list (%rd-sharp) and resolved here once the datum is read: a label names the
		// datum it marks before that datum's own walk, so a reference inside it closes a
		// circle (CLHS 2.4.8.15-16), and a node a reference resolved to is not walked
		// again. Conses, the elements of an array that is no string or bit vector, and a
		// structure's slots are walked; the slots in the order of their text (the
		// ordinal of each one's first marker), not the layout's, so a label is defined
		// and a #. runs as the text has them. A program that holds no instance compiles
		// %obj-p to nil.
		SOURCES.put(LispNames.READ_GUARDED_INTERNAL, guardedRead("%read-guarded", false, false, false));
		// %rd-evaluate: %read-guarded's twin for a program that may read a #. -- the same
		// walk, spelled apart and with the arm that evaluates, so that no other program
		// carries eval or a funcall of a computed function (which, in a program that
		// reads, keeps every built-in callable by name). The form runs after the scan,
		// outside the binding of %rd-marks, so a read it makes is an ordinary one;
		// *read-eval* false refuses it (CLHS 2.4.8.6).
		SOURCES.put(LispNames.RD_EVALUATE_INTERNAL, guardedRead("%rd-evaluate", true, false, false));
		// The array or the pathname a #nA or a #P in front of any object stands for: the
		// object is what make-array's :initial-contents takes, or a namestring.
		SOURCES.put(LispNames.RD_BUILD,
				"""
						(defun %rd-build (%rdb-rank %rdb-x &optional %rdb-text)
						  (let ((%rdb-v nil))
						    (handler-case
						        (if %rdb-rank
						            (let ((%rdb-dims nil) (%rdb-l %rdb-x))
						              (dotimes (%rdb-i %rdb-rank)
						                (setq %rdb-dims (cons (if (listp %rdb-l) (list-length %rdb-l) (length %rdb-l)) %rdb-dims))
						                (setq %rdb-l (if (= (car %rdb-dims) 0) nil (elt %rdb-l 0))))
						              (setq %rdb-v (make-array (nreverse %rdb-dims) :initial-contents %rdb-x))
						              (dotimes (%rdb-i (array-total-size %rdb-v))
						                (let ((%rdb-e (row-major-aref %rdb-v %rdb-i)))
						                  (when (and (consp %rdb-e) (eq (car %rdb-e) '%rd-build)) (setq %rdb-v nil) (return nil)))))
						            (setq %rdb-v (pathname %rdb-x)))
						      (error () nil))
						    (or %rdb-v
						        (error 'reader-error
						               :format-control "the object behind #A or #P builds no array or pathname"
						               :stream (if %rdb-text (make-string-input-stream %rdb-text) *standard-input*)))))
						""");
		// A backquote template read when the program runs. The datum is the template's
		// with
		// each backquote and comma a list (%rd-bq ordinal character datum), ,@ and ,.
		// under
		// the character @; the answer is the code the interpreter's read makes of it
		// (LispReader.template), form for form. A template inside a template is expanded
		// first, and its code is the template of the outer one; a vector holding either
		// is
		// (apply #'vector template) (CLHS 2.4.6.1).
		SOURCES.put(LispNames.RD_TEMPLATE, """
				(defun %rd-template (%rdt-x %rdt-s)
				  (cond
				    ((atom %rdt-x)
				     (if (and %rdt-x (symbolp %rdt-x) (not (eq %rdt-x t))) (list 'quote %rdt-x) %rdt-x))
				    ((eq (car %rdt-x) '%rd-bq)
				     (let ((%rdt-c (car (cddr %rdt-x))) (%rdt-y (car (cdddr %rdt-x))))
				       (cond ((char= %rdt-c #\\,) %rdt-y)
				             ((char= %rdt-c #\\`) (%rd-template (%rd-template %rdt-y %rdt-s) %rdt-s))
				             (t (error 'reader-error
				                       :format-control ",@ is not inside a list in a backquote template"
				                       :stream (if (stringp %rdt-s) (make-string-input-stream %rdt-s) %rdt-s))))))
				    (t
				     (let ((%rdt-segments nil) (%rdt-run nil) (%rdt-tail nil))
				       (do ((%rdt-l %rdt-x (cdr %rdt-l)))
				           ((or (atom %rdt-l) (eq (car %rdt-l) '%rd-bq))
				            (when %rdt-l (setq %rdt-tail (list (%rd-template %rdt-l %rdt-s)))))
				         (let ((%rdt-e (car %rdt-l)))
				           (cond ((and (consp %rdt-e) (eq (car %rdt-e) '%rd-bq) (char= (car (cddr %rdt-e)) #\\@))
				                  (when %rdt-run
				                    (setq %rdt-segments (cons (cons 'list (nreverse %rdt-run)) %rdt-segments))
				                    (setq %rdt-run nil))
				                  (setq %rdt-segments (cons (car (cdddr %rdt-e)) %rdt-segments)))
				                 (t (setq %rdt-run (cons (%rd-template %rdt-e %rdt-s) %rdt-run))))))
				       (cond
				         (%rdt-segments
				          (when %rdt-run
				            (setq %rdt-segments (cons (cons 'list (nreverse %rdt-run)) %rdt-segments)))
				          (cons 'append
				                (nreverse (if %rdt-tail (cons (car %rdt-tail) %rdt-segments) %rdt-segments))))
				         (%rdt-tail
				          (let ((%rdt-r (car %rdt-tail)))
				            (dolist (%rdt-e %rdt-run %rdt-r) (setq %rdt-r (list 'cons %rdt-e %rdt-r)))))
				         (t (cons 'list (nreverse %rdt-run))))))))
				(defun %rd-template-vector (%rdt-v %rdt-level %rdt-s)
				  (let ((%rdt-l nil))
				    (when (and (oddp %rdt-level) (vectorp %rdt-v))
				      (do ((%rdt-i (- (length %rdt-v) 1) (- %rdt-i 1))) ((< %rdt-i 0) nil)
				        (setq %rdt-l (cons (aref %rdt-v %rdt-i) %rdt-l))))
				    (if (%rd-holds-mark %rdt-l)
				        (list '%rd-bq 0 #\\, (list 'apply '(function vector) (%rd-template %rdt-l %rdt-s)))
				        %rdt-v)))
				(defun %rd-holds-mark (%rdt-x)
				  (do ((%rdt-l %rdt-x (cdr %rdt-l))) ((atom %rdt-l) nil)
				    (when (or (eq (car %rdt-l) '%rd-bq) (%rd-holds-mark (car %rdt-l))) (return t))))
				""");
		// The readtable reader (.kb/readtables.md, "The run-time reader"): CLHS 2.2's
		// reader
		// algorithm over the readtable VALUE, in rontolisp, for every run-time read under
		// a
		// readtable that does not read as the standard one. The emitted readers and the
		// scanner above read the standard syntax only; a token, and a datum only the
		// standard syntax builds, goes back to them as text.
		//
		// %rt-plain-p: whether *readtable* reads as the standard one -- no entry, or
		// (named-readtables' refill) only the standard entries, in the :upcase case.
		SOURCES.put(LispNames.RT_PLAIN_P_INTERNAL, """
				(defun %rt-plain-p ()
				  (let ((%rr-rt *readtable*))
				    (or (not (%obj-is %rr-rt '%READTABLE))
				        (and (eq (%obj-ref %rr-rt 0) :upcase)
				             (or (= (hash-table-count (%obj-ref %rr-rt 1)) 0)
				                 (let ((%rr-plain t))
				                   (maphash (lambda (%rr-c %rr-e)
				                              (unless (%rt-standard-entry-p %rr-c %rr-e) (setq %rr-plain nil)))
				                            (%obj-ref %rr-rt 1))
				                   %rr-plain))))))
				""");
		// Whether an entry is the standard syntax of its character: the standard function
		// under its own character, # with every standard sub-function and no other.
		SOURCES.put(LispNames.RT_STANDARD_ENTRY_P_INTERNAL, """
				(defun %rt-standard-entry-p (%rr-c %rr-e)
				  (cond ((not (eq (first %rr-e) :macro)) (eq (first %rr-e) (%rtr-std-kind %rr-c)))
				        ((fourth %rr-e)
				         (and (char= %rr-c #\\#) (third %rr-e)
				              (= (hash-table-count (fourth %rr-e)) (hash-table-count (%rt-std-subs)))
				              (let ((%rr-same t))
				                (maphash (lambda (%rr-k %rr-v) (unless (eql (cdr %rr-v) %rr-k) (setq %rr-same nil)))
				                         (fourth %rr-e))
				                %rr-same)))
				        (t (and (eql (fifth %rr-e) %rr-c) (not (third %rr-e))))))
				""");
		// The standard syntax type of a character (CLHS 2.1.4). A letter or a digit is
		// asked first: most characters of a token are one.
		SOURCES.put(LispNames.RTR_STD_KIND, """
				(defun %rtr-std-kind (%rr-c)
				  (cond ((alphanumericp %rr-c) :constituent)
				        ((or (char= %rr-c #\\Space) (char= %rr-c #\\Newline) (char= %rr-c #\\Tab)
				             (char= %rr-c #\\Return) (char= %rr-c #\\Page))
				         :whitespace)
				        ((or (char= %rr-c #\\() (char= %rr-c #\\)) (char= %rr-c #\\') (char= %rr-c #\\")
				             (char= %rr-c #\\;) (char= %rr-c #\\`) (char= %rr-c #\\,) (char= %rr-c #\\#))
				         :macro)
				        ((char= %rr-c #\\\\) :single-escape)
				        ((char= %rr-c #\\|) :multiple-escape)
				        (t :constituent)))
				""");
		// What the standard syntax reads of a WHOLE text: the hand-over to the emitted
		// reader. A text it stops inside of is refused, never read in part.
		SOURCES.put(LispNames.RTR_STANDARD_TEXT, """
				(defun %rtr-standard-text (%rr-text %rr-s)
				  (let ((%rr-v (let ((*readtable* (%rt-standard)))
				                 (multiple-value-list (read-from-string %rr-text)))))
				    (if (= (cadr %rr-v) (length %rr-text))
				        (car %rr-v)
				        (error 'reader-error
				               :format-control (%text-control (concatenate 'string "the standard syntax does not read "
				                                                           %rr-text))
				               :stream %rr-s))))
				""");
		// A datum only the standard syntax builds (a structure, a complex, an array, #.,
		// a
		// backquote template) was delimited by the standard syntax, and reads as written
		// only where the readtable changes none of its characters and its case converts
		// none of its letters another way: anything else is refused, never misread. The
		// characters before START (the dispatch that was read already) are not judged,
		// and
		// of a string only what escapes inside it.
		SOURCES.put(LispNames.RTR_CHECK_STANDARD,
				"""
						(defun %rtr-check-standard (%rr-text %rr-start %rr-s)
						  (let ((%rr-table (%obj-ref *readtable* 1)) (%rr-mode (%obj-ref *readtable* 0))
						        (%rr-plain t) (%rr-string nil) (%rr-skip nil))
						    (do ((%rr-i %rr-start (+ %rr-i 1))) ((>= %rr-i (length %rr-text)) nil)
						      (let* ((%rr-c (char %rr-text %rr-i)) (%rr-e (gethash %rr-c %rr-table)))
						        (cond (%rr-skip (setq %rr-skip nil))
						              (%rr-string
						               (cond ((and %rr-e (not (%rt-standard-entry-p %rr-c %rr-e))
						                           (or (eq (first %rr-e) :single-escape) (char= %rr-c #\\\\) (char= %rr-c #\\")))
						                      (setq %rr-plain nil))
						                     ((char= %rr-c #\\\\) (setq %rr-skip t))
						                     ((char= %rr-c #\\") (setq %rr-string nil))
						                     (t nil)))
						              ((or (and %rr-e (not (%rt-standard-entry-p %rr-c %rr-e)))
						                   (and (upper-case-p %rr-c) (or (eq %rr-mode :invert) (eq %rr-mode :downcase)))
						                   (and (lower-case-p %rr-c) (or (eq %rr-mode :preserve) (eq %rr-mode :downcase))))
						               (setq %rr-plain nil))
						              ((char= %rr-c #\\\\) (setq %rr-skip t))
						              ((char= %rr-c #\\") (setq %rr-string t))
						              (t nil))))
						    (unless %rr-plain
						      (error 'reader-error
						             :format-control (%text-control (concatenate 'string "the current readtable changes the syntax of "
						                                                         %rr-text
						                                                         ", which the run-time reader reads by the standard syntax alone"))
						             :stream %rr-s))))
						""");
		// One object a reader macro reads for itself: the end of the stream is an error.
		SOURCES.put(LispNames.RTR_INNER, """
				(defun %rtr-inner (%rr-s)
				  (let ((%rr-v (%rtr-object %rr-s nil)))
				    (if %rr-v (car %rr-v) (error 'end-of-file :stream %rr-s))))
				""");
		// CLHS 2.2 steps 1 to 7: a one-element list holding the next object, nil at the
		// end
		// of the stream, :close at the character that closes the list being read (CLOSE
		// is t
		// for a standard list, which a character holding the standard right parenthesis
		// closes, or the delimiter character of read-delimited-list), :dot at a consing
		// dot.
		// A macro function answering no value is a comment: the loop goes on.
		SOURCES.put(LispNames.RTR_OBJECT,
				"""
						(defun %rtr-object (%rr-s %rr-close)
						  (do () (nil)
						    (let ((%rr-c (read-char %rr-s nil nil)))
						      (if (null %rr-c)
						          (return nil)
						          (let* ((%rr-e (gethash %rr-c (%obj-ref *readtable* 1)))
						                 (%rr-k (if %rr-e (first %rr-e) (%rtr-std-kind %rr-c))))
						            (cond ((eq %rr-k :whitespace) nil)
						                  ((and %rr-close
						                        (if (eq %rr-close t)
						                            (and (eq %rr-k :macro) (eql (if %rr-e (fifth %rr-e) %rr-c) #\\)))
						                            (char= %rr-c %rr-close)))
						                   (return :close))
						                  ((eq %rr-k :macro)
						                   (let ((%rr-v (%rtr-macro %rr-s %rr-c %rr-e)))
						                     (when %rr-v (return %rr-v))))
						                  (t (return (%rtr-token %rr-s %rr-c %rr-k (eq %rr-close t))))))))))
						(defun %rtr-macro (%rr-s %rr-c %rr-e)
						  (cond ((if %rr-e (fourth %rr-e) (char= %rr-c #\\#))
						         (%rtr-dispatch %rr-s %rr-c (if %rr-e (fourth %rr-e) (%rt-std-subs))))
						        ((if %rr-e (fifth %rr-e) t)
						         (%rtr-standard %rr-s %rr-c (if %rr-e (fifth %rr-e) %rr-c)))
						        (t (let ((%rr-v (multiple-value-list
						                         (funcall (the rontolisp::%function (second %rr-e)) %rr-s %rr-c))))
						             (if %rr-v (list (car %rr-v)) nil)))))
						(defun %rtr-dispatch (%rr-s %rr-c %rr-subs)
						  (let ((%rr-arg nil) (%rr-back 2) (%rr-d (read-char %rr-s nil nil)))
						    (do () ((not (and %rr-d (digit-char-p %rr-d))))
						      (setq %rr-arg (+ (* (or %rr-arg 0) 10) (digit-char-p %rr-d)))
						      (setq %rr-back (+ %rr-back 1))
						      (setq %rr-d (read-char %rr-s nil nil)))
						    (if (null %rr-d)
						        (error 'end-of-file :stream %rr-s)
						        (let ((%rr-f (gethash (char-upcase %rr-d) %rr-subs)))
						          (cond ((null %rr-f)
						                 (error 'reader-error
						                        :format-control (%text-control (concatenate 'string "no dispatch function defined for "
						                                                                    (%string %rr-c) (%string %rr-d)))
						                        :stream %rr-s))
						                ((cdr %rr-f) (%rtr-sharp %rr-s (cdr %rr-f) %rr-arg %rr-back))
						                (t (let ((%rr-v (multiple-value-list
						                                 (funcall (the rontolisp::%function (car %rr-f)) %rr-s %rr-d %rr-arg))))
						                     (if %rr-v (list (car %rr-v)) nil))))))))
						""");
		// What the standard macro function of STD does for the character C that holds it,
		// as a list of its values: a list, a quotation, a comment, a string closed by the
		// character that opened it. A backquote template and a comma are the standard
		// syntax's (%rtr-template).
		SOURCES.put(LispNames.RTR_STANDARD, """
				(defun %rtr-standard (%rr-s %rr-c %rr-std)
				  (cond ((char= %rr-std #\\()
				         (let ((%rr-l (%rtr-list %rr-s t))) (list (if *read-suppress* nil %rr-l))))
				        ((char= %rr-std #\\')
				         (let ((%rr-x (%rtr-inner %rr-s))) (list (if *read-suppress* nil (list 'quote %rr-x)))))
				        ((char= %rr-std #\\;) (%rd-skip-line %rr-s) nil)
				        ((char= %rr-std #\\") (list (%rtr-string %rr-s %rr-c)))
				        ((char= %rr-std #\\))
				         (error 'reader-error :format-control "Unexpected ')'" :stream %rr-s))
				        (t (unread-char %rr-c %rr-s)
				           (list (%rtr-template %rr-s %rr-std)))))
				(defun %rtr-string (%rr-s %rr-close)
				  (let ((%rr-out (make-string-output-stream)) (%rr-table (%obj-ref *readtable* 1)))
				    (do ((%rr-c (read-char %rr-s nil nil) (read-char %rr-s nil nil))) (nil)
				      (cond ((null %rr-c) (error 'end-of-file :stream %rr-s))
				            ((char= %rr-c %rr-close)
				             (return (if *read-suppress* nil (get-output-stream-string %rr-out))))
				            ((eq (let ((%rr-e (gethash %rr-c %rr-table)))
				                   (if %rr-e (first %rr-e) (%rtr-std-kind %rr-c)))
				                 :single-escape)
				             (let ((%rr-d (read-char %rr-s nil nil)))
				               (if (null %rr-d) (error 'end-of-file :stream %rr-s) (write-char %rr-d %rr-out))))
				            (t (write-char %rr-c %rr-out))))))
				""");
		// A datum the standard syntax alone reads at run time, from the character at the
		// stream on, which reads as STD: the scanner delimits it, and it must hold
		// nothing
		// the readtable changes. The interpreter reads a string stream with its own
		// reader
		// in front of this, a reader macro inside the template included.
		SOURCES.put(LispNames.RTR_TEMPLATE, """
				(defun %rtr-template (%rr-s %rr-std)
				  (read-char %rr-s)
				  (let ((%rr-out (make-string-output-stream)))
				    (%rd-dispatch %rr-std %rr-s %rr-out)
				    (let ((%rr-text (get-output-stream-string %rr-out)))
				      (cond (*read-suppress* nil)
				            (t (%rtr-check-standard %rr-text 0 %rr-s)
				               (%rtr-standard-text %rr-text %rr-s))))))
				""");
		// The backquote and the comma of a program that may read a template: the object
		// behind either is read with the readtable, a reader macro function inside the
		// template and its recursive reads included. %rtr-level is twice the number of
		// templates around the object being read, and one more where it is template
		// rather
		// than the code behind a comma: only there do the characters stay marks for the
		// template around them to expand.
		SOURCES.put(LispNames.RTR_BACKQUOTE, """
				(defvar %rtr-level 0)
				(defun %rtr-backquote (%rr-s %rr-std)
				  (let* ((%rr-n %rtr-level) (%rr-o (logand %rr-n 1)) (%rr-b (char= %rr-std #\\`)))
				    (cond (%rr-b (setq %rr-n (- (+ %rr-n 3) %rr-o)))
				          ((and (< %rr-n 2) (not *read-suppress*))
				           (error 'reader-error :format-control "Comma not inside a backquote" :stream %rr-s))
				          (t (setq %rr-n (- %rr-n 2 %rr-o))
				             (let ((%rr-d (read-char %rr-s nil nil)))
				               (cond ((null %rr-d) nil)
				                     ((or (char= %rr-d #\\@) (char= %rr-d #\\.)) (setq %rr-std #\\@))
				                     (t (unread-char %rr-d %rr-s))))))
				    (let ((%rr-x (let ((%rtr-level %rr-n)) (%rtr-inner %rr-s))))
				      (cond (*read-suppress* nil)
				            ((and %rr-b (= %rr-o 0)) (%rd-template %rr-x %rr-s))
				            (t (list '%rd-bq 0 %rr-std %rr-x))))))
				""");
		// The objects up to the closing character (%rtr-object's CLOSE), the consing dot
		// of
		// a standard list included (CLHS 2.4.1).
		SOURCES.put(LispNames.RTR_LIST,
				"""
						(defun %rtr-list (%rr-s %rr-close)
						  (let ((%rr-head nil) (%rr-tail nil))
						    (do ((%rr-v (%rtr-object %rr-s %rr-close) (%rtr-object %rr-s %rr-close))) (nil)
						      (cond ((null %rr-v) (error 'end-of-file :stream %rr-s))
						            ((eq %rr-v :close) (return %rr-head))
						            ((eq %rr-v :dot)
						             (when (null %rr-head)
						               (error 'reader-error :format-control "Nothing appears before '.' in list" :stream %rr-s))
						             (let ((%rr-w (%rtr-object %rr-s %rr-close)))
						               (cond ((null %rr-w) (error 'end-of-file :stream %rr-s))
						                     ((not (consp %rr-w))
						                      (error 'reader-error :format-control "Nothing appears after '.' in list" :stream %rr-s))
						                     (t (rplacd %rr-tail (car %rr-w)))))
						             (let ((%rr-w (%rtr-object %rr-s %rr-close)))
						               (cond ((null %rr-w) (error 'end-of-file :stream %rr-s))
						                     ((eq %rr-w :close) (return %rr-head))
						                     (t (error 'reader-error :format-control "More than one object follows '.' in list"
						                               :stream %rr-s)))))
						            (t (let ((%rr-cell (list (car %rr-v))))
						                 (if %rr-tail (rplacd %rr-tail %rr-cell) (setq %rr-head %rr-cell))
						                 (setq %rr-tail %rr-cell)))))))
						""");
		// What the standard dispatch function of the sub-character STD does (CLHS 2.4.8),
		// as a list of its values. A function quotation, a vector, a label and its
		// reference, a comment and a feature guard are built here, their objects read
		// with
		// the readtable; a character, an uninterned symbol, a rational in a radix and a
		// bit
		// vector are tokens handed to the standard syntax (%rtr-sharp-text); everything
		// else is a datum only the standard syntax builds (%rtr-sharp-datum). BACK counts
		// the characters read since the dispatch character, itself included. A label
		// names
		// its object before the object is read, so a reference inside it closes a circle:
		// the placeholder it answered is replaced once the object is whole (%rtr-patch,
		// over
		// conses and simple vectors). A circle passes through a label's object, so the
		// walk
		// enters each of those once (%rtr-entered) and needs no table keyed by identity,
		// which would give every cons of the program an identity.
		SOURCES.put(LispNames.RTR_SHARP,
				"""
						(defvar %rtr-keywords nil)
						(defvar %rtr-labels nil)
						(defun %rtr-sharp (%rr-s %rr-std %rr-arg %rr-back)
						  (cond ((char= %rr-std #\\')
						         (let ((%rr-x (%rtr-inner %rr-s))) (list (if *read-suppress* nil (list 'function %rr-x)))))
						        ((char= %rr-std #\\()
						         (let ((%rr-l (%rtr-list %rr-s t)))
						           (list (if *read-suppress* nil (%rtr-vector %rr-l %rr-arg %rr-s)))))
						        ((char= %rr-std #\\|) (%rd-block-comment %rr-s) nil)
						        ((or (char= %rr-std #\\+) (char= %rr-std #\\-))
						         (let ((%rr-hold (%rd-featurep (let ((%rtr-keywords t) (*read-suppress* nil)) (%rtr-inner %rr-s)))))
						           (if (if (char= %rr-std #\\+) %rr-hold (not %rr-hold))
						               (list (%rtr-inner %rr-s))
						               (progn (let ((*read-suppress* t)) (%rtr-inner %rr-s)) nil))))
						        ((and (or (char= %rr-std #\\=) (char= %rr-std #\\#)) %rr-arg (not *read-suppress*))
						         (list (%rtr-label %rr-s %rr-arg (char= %rr-std #\\=))))
						        ((or (char= %rr-std #\\<) (char= %rr-std #\\)) (%rd-whitespace-p %rr-std))
						         (error 'reader-error :format-control "Illegal sharp macro character" :stream %rr-s))
						        ((or (char= %rr-std #\\\\) (char= %rr-std #\\:) (char= %rr-std #\\B) (char= %rr-std #\\O)
						             (char= %rr-std #\\X) (char= %rr-std #\\R) (char= %rr-std #\\*))
						         (list (%rtr-sharp-text %rr-s %rr-std %rr-arg)))
						        (t (list (%rtr-sharp-datum %rr-s %rr-std %rr-arg %rr-back)))))
						(defun %rtr-vector (%rr-l %rr-arg %rr-s)
						  (let ((%rr-n (length %rr-l)))
						    (cond ((null %rr-arg) (make-array %rr-n :initial-contents %rr-l))
						          ((or (> %rr-n %rr-arg) (and (= %rr-n 0) (> %rr-arg 0)))
						           (error 'reader-error :format-control "the length of the vector does not fit its elements"
						                  :stream %rr-s))
						          (t (let ((%rr-v (make-array %rr-arg :initial-element (car (last %rr-l)))))
						               (do ((%rr-i 0 (+ %rr-i 1)) (%rr-x %rr-l (cdr %rr-x))) ((null %rr-x) %rr-v)
						                 (setf (aref %rr-v %rr-i) (car %rr-x))))))))
						(defun %rtr-label (%rr-s %rr-n %rr-define)
						  (let ((%rr-entry (dolist (%rr-e %rtr-labels nil) (when (= (car %rr-e) %rr-n) (return %rr-e)))))
						    (cond ((not %rr-define)
						           (when (null %rr-entry)
						             (error 'reader-error :format-control "a reader label is referenced before it is defined"
						                    :stream %rr-s))
						           (when (eq (cadr %rr-entry) (fourth %rr-entry)) (rplaca (cddr %rr-entry) t))
						           (cadr %rr-entry))
						          (%rr-entry
						           (error 'reader-error :format-control "a reader label is defined twice" :stream %rr-s))
						          (t (let* ((%rr-hole (list nil)) (%rr-new (list %rr-n %rr-hole nil %rr-hole)))
						               (setq %rtr-labels (cons %rr-new %rtr-labels))
						               (let ((%rr-x (%rtr-inner %rr-s)))
						                 (when (eq %rr-x %rr-hole)
						                   (error 'reader-error :format-control "a reader label is defined as itself" :stream %rr-s))
						                 (rplaca (cdr %rr-new) %rr-x)
						                 (when (caddr %rr-new) (%rtr-patch %rr-x %rr-hole %rr-x (list nil)))
						                 %rr-x))))))
						(defun %rtr-patch (%rr-x %rr-hole %rr-object %rr-seen)
						  (cond ((consp %rr-x)
						         (do ((%rr-c %rr-x (cdr %rr-c))) ((or (not (consp %rr-c)) (%rtr-entered %rr-c %rr-seen)) nil)
						           (if (eq (car %rr-c) %rr-hole)
						               (rplaca %rr-c %rr-object)
						               (%rtr-patch (car %rr-c) %rr-hole %rr-object %rr-seen))
						           (when (eq (cdr %rr-c) %rr-hole) (rplacd %rr-c %rr-object))))
						        ((simple-vector-p %rr-x)
						         (unless (%rtr-entered %rr-x %rr-seen)
						           (dotimes (%rr-i (length %rr-x))
						             (if (eq (svref %rr-x %rr-i) %rr-hole)
						                 (setf (svref %rr-x %rr-i) %rr-object)
						                 (%rtr-patch (svref %rr-x %rr-i) %rr-hole %rr-object %rr-seen)))))
						        (t nil)))
						(defun %rtr-entered (%rr-x %rr-seen)
						  (cond ((dolist (%rr-e (car %rr-seen) nil) (when (eq %rr-e %rr-x) (return t))) t)
						        ((dolist (%rr-e %rtr-labels nil) (when (eq (cadr %rr-e) %rr-x) (return t)))
						         (rplaca %rr-seen (cons %rr-x (car %rr-seen)))
						         nil)
						        (t nil)))
						""");
		// A # token handed to the standard syntax as text: a character (the one behind
		// the
		// backslash, then the rest of its name), an uninterned symbol (a token in the
		// readtable's case), a rational in a radix and a bit vector (a token as written).
		SOURCES.put(LispNames.RTR_SHARP_TEXT, """
				(defun %rtr-sharp-text (%rr-s %rr-std %rr-arg)
				  (let ((%rr-out (make-string-output-stream)))
				    (write-char #\\# %rr-out)
				    (when %rr-arg (%rtr-write-decimal %rr-arg %rr-out))
				    (write-char %rr-std %rr-out)
				    (cond ((char= %rr-std #\\\\)
				           (let ((%rr-c (read-char %rr-s nil nil)))
				             (if (null %rr-c) (error 'end-of-file :stream %rr-s) (write-char %rr-c %rr-out)))
				           (%rtr-raw-token %rr-s %rr-out))
				          ((char= %rr-std #\\:)
				           (write-string (%rtr-token-text (%rtr-token-items %rr-s nil nil) nil nil %rr-s) %rr-out))
				          (t (%rtr-raw-token %rr-s %rr-out)))
				    (let ((%rr-text (get-output-stream-string %rr-out)))
				      (if *read-suppress* nil (%rtr-standard-text %rr-text %rr-s)))))
				(defun %rtr-raw-token (%rr-s %rr-out)
				  (do ((%rr-c (read-char %rr-s nil nil) (read-char %rr-s nil nil))) (nil)
				    (cond ((null %rr-c) (return nil))
				          ((let* ((%rr-e (gethash %rr-c (%obj-ref *readtable* 1)))
				                  (%rr-k (if %rr-e (first %rr-e) (%rtr-std-kind %rr-c))))
				             (or (eq %rr-k :whitespace)
				                 (and (eq %rr-k :macro) (not (if %rr-e (third %rr-e) (char= %rr-c #\\#))))))
				           (unread-char %rr-c %rr-s)
				           (return nil))
				          (t (write-char %rr-c %rr-out)))))
				""");
		// The decimal digits of a dispatch argument, whatever *print-base* is.
		SOURCES.put(LispNames.RTR_WRITE_DECIMAL, """
				(defun %rtr-write-decimal (%rr-n %rr-out)
				  (when (>= %rr-n 10) (%rtr-write-decimal (floor %rr-n 10) %rr-out))
				  (write-char (digit-char (mod %rr-n 10)) %rr-out))
				""");
		// A # datum only the standard syntax builds at run time -- a structure, a
		// complex,
		// an array, a pathname, #., a packed float array -- from the stream on, BACK
		// characters behind the dispatch character: the scanner delimits it, and it must
		// hold nothing the readtable changes (%rtr-check-standard). The interpreter reads
		// a
		// string stream with its own reader in front of this, a reader macro inside the
		// datum included.
		SOURCES.put(LispNames.RTR_SHARP_DATUM, """
				(defun %rtr-sharp-datum (%rr-s %rr-std %rr-arg %rr-back)
				  (declare (ignore %rr-back))
				  (let ((%rr-out (make-string-output-stream)) (%rr-head 2))
				    (write-char #\\# %rr-out)
				    (when %rr-arg
				      (%rtr-write-decimal %rr-arg %rr-out)
				      (do ((%rr-n %rr-arg (floor %rr-n 10))) ((< %rr-n 10) (setq %rr-head (+ %rr-head 1)))
				        (setq %rr-head (+ %rr-head 1))))
				    (write-char %rr-std %rr-out)
				    (cond ((or (char= %rr-std #\\.) (char= %rr-std #\\=) (char= %rr-std #\\P)
				               (and (char= %rr-std #\\A) %rr-arg))
				           (or (%rd-datum %rr-s %rr-out) (error 'end-of-file :stream %rr-s)))
				          ((char= %rr-std #\\#) nil)
				          (t (%rd-token-rest %rr-s %rr-out)
				             (let ((%rr-e (read-char %rr-s nil nil)))
				               (cond ((null %rr-e) nil)
				                     ((char= %rr-e #\\() (write-char %rr-e %rr-out) (%rd-list %rr-s %rr-out))
				                     ((char= %rr-e #\\") (write-char %rr-e %rr-out) (%rd-string %rr-s %rr-out))
				                     (t (unread-char %rr-e %rr-s))))))
				    (let ((%rr-text (get-output-stream-string %rr-out)))
				      (cond (*read-suppress* nil)
				            (t (%rtr-check-standard %rr-text %rr-head %rr-s)
				               (%rtr-standard-text %rr-text %rr-s))))))
				""");
		// CLHS 2.2 step 10: the token the character C of syntax type K starts, as a
		// one-element list -- or :dot for a consing dot where the list being read takes
		// one.
		SOURCES.put(LispNames.RTR_TOKEN, """
				(defvar %rtr-keywords nil)
				(defun %rtr-token (%rr-s %rr-c %rr-k %rr-dot-ok)
				  (let ((%rr-items (%rtr-token-items %rr-s %rr-c %rr-k)))
				    (cond (*read-suppress* (list nil))
				          ((and %rr-dot-ok %rr-items (null (cdr %rr-items)) (eql (car %rr-items) #\\.)) :dot)
				          (t (list (%rtr-standard-text (%rtr-token-text %rr-items t %rtr-keywords %rr-s) %rr-s))))))
				""");
		// CLHS 2.2 steps 8 and 9: the characters of a token, an unescaped one as itself,
		// an
		// escaped one in a list, :bar where a multiple escape opens (so an empty || still
		// says an escape was read). C and K are the first character and its syntax type,
		// or
		// nil where the token starts at the stream. A terminating macro character and a
		// whitespace character end the token and stay in the stream.
		SOURCES.put(LispNames.RTR_TOKEN_ITEMS, """
				(defun %rtr-token-items (%rr-s %rr-c %rr-k)
				  (let ((%rr-items nil) (%rr-multi nil) (%rr-first (if %rr-c t nil)) (%rr-nonterm nil)
				        (%rr-table (%obj-ref *readtable* 1)))
				    (do () (nil)
				      (when (not %rr-first)
				        (setq %rr-c (read-char %rr-s nil nil))
				        (when %rr-c
				          (let ((%rr-e (gethash %rr-c %rr-table)))
				            (setq %rr-k (if %rr-e (first %rr-e) (%rtr-std-kind %rr-c)))
				            (setq %rr-nonterm (if %rr-e (third %rr-e) (char= %rr-c #\\#))))))
				      (setq %rr-first nil)
				      (cond ((null %rr-c)
				             (if %rr-multi (error 'end-of-file :stream %rr-s) (return nil)))
				            (%rr-multi
				             (cond ((eq %rr-k :multiple-escape) (setq %rr-multi nil))
				                   ((eq %rr-k :single-escape)
				                    (let ((%rr-d (read-char %rr-s nil nil)))
				                      (if (null %rr-d)
				                          (error 'end-of-file :stream %rr-s)
				                          (setq %rr-items (cons (list %rr-d) %rr-items)))))
				                   (t (setq %rr-items (cons (list %rr-c) %rr-items)))))
				            ((eq %rr-k :single-escape)
				             (let ((%rr-d (read-char %rr-s nil nil)))
				               (if (null %rr-d)
				                   (error 'end-of-file :stream %rr-s)
				                   (setq %rr-items (cons (list %rr-d) %rr-items)))))
				            ((eq %rr-k :multiple-escape) (setq %rr-multi t) (setq %rr-items (cons :bar %rr-items)))
				            ((or (eq %rr-k :constituent) (and (eq %rr-k :macro) %rr-nonterm))
				             (setq %rr-items (cons %rr-c %rr-items)))
				            (t (unread-char %rr-c %rr-s) (return nil))))
				    (nreverse %rr-items)))
				""");
		// A token as text the standard syntax reads to the object the readtable means: an
		// unescaped character in the readtable's case (:invert decides over the whole
		// token), and behind a backslash wherever the standard syntax would fold it or
		// take it for anything but a constituent; an escaped one behind a backslash. A
		// token
		// that is a number keeps its letters bare, as the standard syntax needs them: a
		// float with an exponent marker, or a rational of a read base past ten, which the
		// standard reader itself names by what it makes of "10". KEYWORD homes a token of
		// no package marker in the keyword package (a feature expression's). An unescaped
		// whitespace character, Backspace or Rubout has the invalid constituent trait
		// (CLHS 2.1.4.2): a reader-error, as in the plain readers.
		SOURCES.put(LispNames.RTR_TOKEN_TEXT,
				"""
						(defvar %rtr-base nil)
						(defun %rtr-token-text (%rr-items %rr-numbers %rr-keyword %rr-s)
						  (let ((%rr-mode (%obj-ref *readtable* 0))
						        (%rr-escaped nil) (%rr-colon nil) (%rr-upper nil) (%rr-lower nil) (%rr-wrote nil)
						        (%rr-out (make-string-output-stream)))
						    (dolist (%rr-i %rr-items)
						      (cond ((not (characterp %rr-i)) (setq %rr-escaped t))
						            ((char= %rr-i #\\:) (setq %rr-colon t))
						            ((upper-case-p %rr-i) (setq %rr-upper t))
						            ((lower-case-p %rr-i) (setq %rr-lower t))
						            ((or (eq (%rtr-std-kind %rr-i) :whitespace) (= (char-code %rr-i) 8) (= (char-code %rr-i) 127))
						             (error 'reader-error :format-control "an invalid constituent character in a token"
						                    :stream %rr-s))
						            (t nil)))
						    (when (eq %rr-mode :invert)
						      (setq %rr-mode (cond ((and %rr-upper %rr-lower) :preserve) (%rr-upper :downcase) (t :upcase))))
						    (when (and (not (eq %rr-mode :upcase)) %rr-numbers (not %rr-escaped) (not %rr-colon)
						               (%rtr-numeric-p %rr-items))
						      (setq %rr-mode :upcase))
						    (when (and %rr-keyword (not %rr-colon)) (write-char #\\: %rr-out))
						    (dolist (%rr-i %rr-items)
						      (cond ((eq %rr-i :bar) nil)
						            ((consp %rr-i) (setq %rr-wrote t) (write-char #\\\\ %rr-out) (write-char (car %rr-i) %rr-out))
						            (t (let ((%rr-c (cond ((eq %rr-mode :upcase) (char-upcase %rr-i))
						                                  ((eq %rr-mode :downcase) (char-downcase %rr-i))
						                                  (t %rr-i))))
						                 (setq %rr-wrote t)
						                 (when (or (lower-case-p %rr-c) (> (char-code %rr-c) 126)
						                           (not (eq (%rtr-std-kind %rr-c) :constituent)))
						                   (write-char #\\\\ %rr-out))
						                 (write-char %rr-c %rr-out)))))
						    (when (and %rr-escaped (not %rr-wrote)) (write-string "||" %rr-out))
						    (get-output-stream-string %rr-out)))
						(defun %rtr-numeric-p (%rr-items)
						  (let ((%rr-cs %rr-items) (%rr-digits 0))
						    (when (and %rr-cs (or (char= (car %rr-cs) #\\+) (char= (car %rr-cs) #\\-)))
						      (setq %rr-cs (cdr %rr-cs)))
						    (or
						     (let ((%rr-x %rr-cs))
						       (do () ((not (and %rr-x (digit-char-p (car %rr-x)))))
						         (setq %rr-digits (+ %rr-digits 1))
						         (setq %rr-x (cdr %rr-x)))
						       (when (and %rr-x (char= (car %rr-x) #\\.))
						         (setq %rr-x (cdr %rr-x))
						         (do () ((not (and %rr-x (digit-char-p (car %rr-x)))))
						           (setq %rr-digits (+ %rr-digits 1))
						           (setq %rr-x (cdr %rr-x))))
						       (and (> %rr-digits 0) %rr-x
						            (member (char-upcase (car %rr-x)) '(#\\E #\\S #\\F #\\D #\\L))
						            (progn
						              (setq %rr-x (cdr %rr-x))
						              (when (and %rr-x (or (char= (car %rr-x) #\\+) (char= (car %rr-x) #\\-)))
						                (setq %rr-x (cdr %rr-x)))
						              (and %rr-x
						                   (dolist (%rr-d %rr-x t) (unless (digit-char-p %rr-d) (return nil)))))))
						     (let ((%rr-base (or %rtr-base
						                         (setq %rtr-base
						                               (let ((%rr-b (%rtr-standard-text "10" nil))) (if (integerp %rr-b) %rr-b 10)))))
						           (%rr-slash nil) (%rr-run 0) (%rr-ok t))
						       (and (> %rr-base 10) %rr-cs
						            (progn
						              (dolist (%rr-d %rr-cs)
						                (cond ((digit-char-p %rr-d %rr-base) (setq %rr-run (+ %rr-run 1)))
						                      ((and (char= %rr-d #\\/) (not %rr-slash) (> %rr-run 0))
						                       (setq %rr-slash t) (setq %rr-run 0))
						                      (t (setq %rr-ok nil))))
						              (and %rr-ok (> %rr-run 0))))))))
						""");
		// read and read-preserving-whitespace under a readtable that is not plain: one
		// object, and behind the outermost read's the one whitespace character read takes
		// (CLHS 23.2). A recursive read leaves it, and shares the labels of the read it
		// is
		// part of. Under *read-suppress* the object is read and nil answered (CLHS 2.2).
		SOURCES.put(LispNames.RTR_READ, """
				(defvar %rtr-base nil)
				(defvar %rtr-labels nil)
				(defun %rtr-read (%rr-s %rr-eof-error-p %rr-eof-value %rr-recursive-p %rr-preserve)
				  (let ((%rr-v (if %rr-recursive-p
				                   (%rtr-object %rr-s nil)
				                   (let ((%rtr-base nil) (%rtr-labels nil)) (%rtr-object %rr-s nil)))))
				    (cond ((null %rr-v)
				           (if %rr-eof-error-p (error 'end-of-file :stream %rr-s) %rr-eof-value))
				          (t (unless (or %rr-recursive-p %rr-preserve)
				               (let ((%rr-c (read-char %rr-s nil nil)))
				                 (when (and %rr-c
				                            (not (eq (let ((%rr-e (gethash %rr-c (%obj-ref *readtable* 1))))
				                                       (if %rr-e (first %rr-e) (%rtr-std-kind %rr-c)))
				                                     :whitespace)))
				                   (unread-char %rr-c %rr-s))))
				             (if *read-suppress* nil (car %rr-v))))))
				""");
		// read-from-string under a readtable that is not plain: the datum, with the text
		// and the stop index kept for the call's second value (%rtr-end-of) -- reading
		// again
		// for it would run the reader macro functions twice.
		SOURCES.put(LispNames.RTR_READ_FROM_STRING,
				"""
						(defvar %rtr-last nil)
						(defun %rtr-read-from-string (%rr-string &optional (%rr-eof-error-p t) %rr-eof-value (%rr-start 0) %rr-end
						                              %rr-preserve)
						  (let ((%rr-value nil))
						    (with-input-from-string (%rr-s (%check-string %rr-string 'read-from-string) :start %rr-start :end %rr-end)
						      (setq %rr-value (%rtr-read %rr-s %rr-eof-error-p %rr-eof-value nil %rr-preserve))
						      (setq %rtr-last (cons %rr-string (+ %rr-start (file-position %rr-s)))))
						    %rr-value))
						""");
		// The stop index of the read of TEXT just made -- or of a read made for it, where
		// another text was read since.
		SOURCES.put(LispNames.RTR_END_OF, """
				(defvar %rtr-last nil)
				(defun %rtr-end-of (%rr-text)
				  (unless (and %rtr-last (eq (car %rtr-last) %rr-text))
				    (%rtr-read-from-string %rr-text))
				  (cdr %rtr-last))

				""");
	}

	/** The (setf name) functions, and the entry that stays the last. */
	private static void setfFunctionSources() {
		// The (setf name) functions of the standard accessors whose place a setf lowers
		// where it stands, for a program that names one (referencedBySurfaceForm). CLHS
		// 5.1.2.9 leaves it to the implementation which exist; SBCL has each of these.
		// bit, get, symbol-plist and the like have theirs beside the reader.
		setfFunction(LispNames.AREF, "%sf-array &rest %sf-subscripts", "(apply #'aref %sf-array %sf-subscripts)");
		setfFunction(LispNames.NTH, "%sf-n %sf-list", "(nth %sf-n %sf-list)");
		setfFunction(LispNames.GETHASH, "%sf-key %sf-table &optional %sf-default", "(gethash %sf-key %sf-table)");
		setfFunction(LispNames.SLOT_VALUE, "%sf-object %sf-slot", "(slot-value %sf-object %sf-slot)");
		setfFunction(LispNames.FIND_CLASS, "%sf-name &optional %sf-errorp %sf-environment", "(find-class %sf-name)");
		for (String accessor : List.of(LispNames.CHAR, LispNames.SCHAR, LispNames.ELT, LispNames.SVREF,
				LispNames.ROW_MAJOR_AREF)) {
			setfFunction(accessor, "%sf-sequence %sf-index", "(" + accessor + " %sf-sequence %sf-index)");
		}
		for (String accessor : List.of(LispNames.MACRO_FUNCTION, LispNames.COMPILER_MACRO_FUNCTION)) {
			setfFunction(accessor, "%sf-name &optional %sf-environment", "(" + accessor + " %sf-name)");
		}
		List<String> unary = new ArrayList<>(List.of(LispNames.FILL_POINTER, LispNames.SYMBOL_VALUE,
				LispNames.SYMBOL_FUNCTION, LispNames.FDEFINITION, LispNames.FIRST, LispNames.SECOND, LispNames.THIRD,
				LispNames.FOURTH, LispNames.FIFTH, LispNames.SIXTH, LispNames.SEVENTH, LispNames.EIGHTH,
				LispNames.NINTH, LispNames.TENTH, LispNames.REST));
		for (List<String> paths = List.of("A", "D"); paths.get(0).length() <= 4;) {
			paths.forEach(path -> unary.add("C" + path + "R"));
			paths = paths.stream().flatMap(path -> java.util.stream.Stream.of("A" + path, "D" + path)).toList();
		}
		for (String accessor : unary) {
			setfFunction(accessor, "%sf-object", "(" + accessor + " %sf-object)");
		}
		// A place of these two is a call of the function where the program has a method
		// on it (LispMacroExpander.isGenericPlace), so its default method spells the
		// store: no docstring is kept, and a class's name is a slot of it.
		setfFunction(LispNames.CLASS_NAME, "%sf-class", "(slot-value %sf-class 'name)");
		SOURCES.put(LispMacroExpander.setfFunctionName(LispNames.DOCUMENTATION),
				"(defun |%setf-DOCUMENTATION| (%sf-new %sf-object %sf-type) %sf-new)");
		// equalp of two hash tables (CLHS): the same count and test, and every key of one
		// found in the other by ITS test with an equalp value. The walk sets a flag
		// rather than leaving maphash: a return-from out of the lambda would put every
		// equalp program in wasm-GC's EH mode. A default marks a missing key, not
		// multiple-value-bind, whose lowering names its locals from a process-wide
		// counter, so the native binary's IR would differ from the JVM's. The last entry,
		// so that its
		// hash-table-test
		// interns its test names after every other entry's (.kb/hash-tables.md, what a
		// dead equalp still costs a module).
		SOURCES.put(LispNames.EQUALP_HASH_TABLES_INTERNAL, """
				(defun %equalp-hash-tables (a b)
				  (or (eq a b)
				      (and (= (hash-table-count a) (hash-table-count b))
				           (eq (hash-table-test a) (hash-table-test b))
				           (let ((%eqp-same t))
				             (maphash (lambda (%eqp-k %eqp-v)
				                        (when %eqp-same
				                          (let ((%eqp-w (gethash %eqp-k b '%gethash-absent)))
				                            (unless (and (not (eq %eqp-w '%gethash-absent))
				                                         (equalp %eqp-v %eqp-w))
				                              (setq %eqp-same nil)))))
				                      a)
				             %eqp-same))))
				""");
	}

	/**
	 * The entries that are the {@code (setf name)} function of a standard accessor, by
	 * the name each is stored under ({@code %setf-CAR}).
	 */
	static final List<String> SETF_FUNCTIONS = SOURCES.keySet()
		.stream()
		.filter(name -> name.startsWith(ClosRegistry.SETF_FUNCTION_PREFIX))
		.toList();

	private static final String SETF_MACRO_FUNCTION = LispMacroExpander.setfFunctionName(LispNames.MACRO_FUNCTION);

	private static final String SETF_COMPILER_MACRO_FUNCTION = LispMacroExpander
		.setfFunctionName(LispNames.COMPILER_MACRO_FUNCTION);

	/**
	 * Adds the functions a call that writes the test of its table goes to
	 * ({@link LiteralTestTables}).
	 * @param maker the function that takes the test, added before
	 */
	private static void putTablesOfOneTest(String maker) {
		SOURCES.putAll(LiteralTestTables.sources(maker, String.valueOf(SOURCES.get(maker))));
	}

	/**
	 * Adds the {@code (setf name)} function of an accessor: its place, stored in.
	 * @param accessor the accessor
	 * @param parameters its parameters, behind the new value
	 * @param place its place, over the parameters
	 */
	private static void setfFunction(String accessor, String parameters, String place) {
		String name = LispMacroExpander.setfFunctionName(accessor);
		SOURCES.put(name, "(defun |" + name + "| (%sf-new " + parameters + ") (setf " + place + " %sf-new))");
	}

	/**
	 * What a read entry does under a readtable that is not plain, per entry, in a program
	 * that can change a readtable and read ({@link #honorsReadtables}) and on the
	 * interpreter. The entry's own defun keeps its lambda list and its leading forms; its
	 * LAST body form becomes the arm of a plain readtable --
	 * {@code (if (%rt-plain-p) <that form> <this arm>)} -- so the standard read has one
	 * definition, and a program that changes no readtable is spliced {@link #SOURCES}'s
	 * form untouched ({@code .kb/readtables.md}, "The run-time reader"). The arm spells
	 * the defun's parameters.
	 */
	private static final Map<String, String> READTABLE_ARMS = new LinkedHashMap<>();

	/**
	 * The entries such a program gets whole in another form: the standard {@code #}
	 * sub-functions, which there do what they stand for when called.
	 */
	private static final Map<String, String> READTABLE_SOURCES = new LinkedHashMap<>();

	/**
	 * The entries a program that writes a macro function when it runs
	 * ({@link LispNames#SET_MACRO_FUNCTION}) gets in another form: what it wrote answers
	 * first. The function of a macro only the compile knew cannot expand, but it can be
	 * installed under another name: handed a form of that name, it answers the same form
	 * of its own.
	 */
	private static final Map<String, String> MACRO_WRITES_SOURCES = Map.of(LispNames.MACRO_FN_INTERNAL, """
			(defun %%macro-fn (symbol names)
			  (let ((written (assoc symbol %%macro-function-writes%%)))
			    (cond (written (cdr written))
			          ((or (member symbol names) (%%operator-named-p symbol "%s"))
			           (lambda (form environment)
			             (if (and (consp form) (not (eq (car form) symbol)))
			                 (cons symbol (cdr form))
			                 (%%macro-expander-stub form environment))))
			          (t nil))))
			""".formatted(nameTable(PackageRegistry.runtimeMacroNames())), LispNames.MACROEXPAND, """
			(defun macroexpand (form &optional environment)
			  (let ((written (if (consp form) (%written-macro (car form) environment) nil)))
			    (cond (written (values (macroexpand (funcall written form environment) environment) t))
			          ((and (consp form) (macro-function (car form)))
			           (error "macroexpand: a compiled program cannot expand a macro at run time"))
			          (t (values form nil)))))
			""", LispNames.MACROEXPAND_1, """
			(defun macroexpand-1 (form &optional environment)
			  (let ((written (if (consp form) (%written-macro (car form) environment) nil)))
			    (cond (written (values (funcall written form environment) t))
			          ((and (consp form) (macro-function (car form)))
			           (error "macroexpand-1: a compiled program cannot expand a macro at run time")))
			          (t (values form nil)))))
			""");

	/**
	 * {@link #MACRO_WRITES_SOURCES} of a program that carries the compiled eval's row
	 * table ({@code %eval-expansion}): a macro it carries expands at run time, another
	 * still signals.
	 */
	private static final Map<String, String> EXPANSION_WRITES_SOURCES = Map.of(LispNames.MACROEXPAND, """
			(defun macroexpand (form &optional environment)
			  (let ((written (if (consp form) (%written-macro (car form) environment) nil)))
			    (cond (written (values (macroexpand (funcall written form environment) environment) t))
			          ((and (consp form) (macro-function (car form)))
			           (let ((expansion (%eval-expansion (car form) form environment)))
			             (if (eq expansion form)
			                 (error "macroexpand: a compiled program cannot expand a macro at run time")
			                 (values (macroexpand expansion environment) t))))
			          (t (values form nil)))))
			""", LispNames.MACROEXPAND_1, """
			(defun macroexpand-1 (form &optional environment)
			  (let ((written (if (consp form) (%written-macro (car form) environment) nil)))
			    (cond (written (values (funcall written form environment) t))
			          ((and (consp form) (macro-function (car form)))
			           (let ((expansion (%eval-expansion (car form) form environment)))
			             (if (eq expansion form)
			                 (error "macroexpand-1: a compiled program cannot expand a macro at run time")
			                 (values expansion t))))
			          (t (values form nil)))))
			""");

	/**
	 * {@link #SOURCES} of {@code macroexpand} and {@code macroexpand-1} for a program
	 * that carries the compiled eval's row table ({@code %eval-expansion}): a macro it
	 * carries expands at run time, another still signals.
	 */
	private static final Map<String, String> EXPANSION_SOURCES = Map.of(LispNames.MACROEXPAND, """
			(defun macroexpand (form &optional environment)
			  (if (and (consp form) (macro-function (car form)))
			      (let ((expansion (%eval-expansion (car form) form environment)))
			        (if (eq expansion form)
			            (error "macroexpand: a compiled program cannot expand a macro at run time")
			            (values (macroexpand expansion environment) t)))
			      (values form nil)))
			""", LispNames.MACROEXPAND_1, """
			(defun macroexpand-1 (form &optional environment)
			  (if (and (consp form) (macro-function (car form)))
			      (let ((expansion (%eval-expansion (car form) form environment)))
			        (if (eq expansion form)
			            (error "macroexpand-1: a compiled program cannot expand a macro at run time")
			            (values expansion t)))
			      (values form nil)))
			""");

	/**
	 * {@code get-setf-expansion} where the compiled {@code eval} knows what its places
	 * stand for ({@link EvalMacroRows#EVAL_SETF_EXPANSION}).
	 */
	private static final String WRITTEN_EXPANSION_SOURCE = """
			(defun get-setf-expansion (place &optional env)
			  (%eval-setf-expansion place env))
			""";

	/**
	 * {@link #MACRO_WRITES_SOURCES} of a program that writes a compiler macro
	 * ({@link LispNames#SET_COMPILER_MACRO_FUNCTION}).
	 */
	private static final Map<String, String> COMPILER_MACRO_WRITES_SOURCES = Map.of(LispNames.COMPILER_MACRO_FUNCTION,
			"""
					(defun compiler-macro-function (name &optional environment)
					  (cdr (assoc name %compiler-macro-function-writes%)))
					""");

	/**
	 * The member-table operators of a program that makes no package as it runs
	 * ({@link #mutatesPackages}). Every package is one of the source, whose registry is
	 * frozen: they check their operands and answer, {@code unintern} whether the symbol
	 * is a keyword of {@code KEYWORD}.
	 */
	private static final Map<String, String> FROZEN_PACKAGE_SOURCES = Map.of(LispNames.SHADOW, """
			(defun shadow (%sh-names &optional (%sh-pkg *package*))
			  (dolist (%sh-n (if (listp %sh-names) %sh-names (list %sh-names)))
			    (%string %sh-n))
			  (%require-packages "SHADOW" (list %sh-pkg)))
			""", LispNames.SHADOWING_IMPORT, """
			(defun shadowing-import (%si-syms &optional (%si-pkg *package*))
			  (%require-packages "SHADOWING-IMPORT" (%require-symbols %si-syms (list %si-pkg))))
			""", LispNames.UNINTERN, """
			(defun unintern (%un-sym &optional (%un-pkg *package*))
			  (%check-symbol %un-sym nil)
			  (%require-packages "UNINTERN" (list %un-pkg))
			  (and (keywordp %un-sym) (eq (find-package %un-pkg) :keyword)))
			""");

	/**
	 * The entries a program that may read a backquote template ({@link #readsTemplates})
	 * gets in another form: the scanner writes each backquote and comma of a text
	 * {@code %read-guarded} rescans as a marker list, and the walk over what it reads
	 * expands the templates; the readtable reader builds the same lists.
	 */
	private static final Map<String, String> TEMPLATE_SOURCES = new LinkedHashMap<>();

	static {
		TEMPLATE_SOURCES.put(LispNames.RD_DISPATCH,
				altered(LispNames.RD_DISPATCH, "((or (char= %rd-c #\\') (char= %rd-c #\\`))", """
						((and %rd-marks (or (char= %rd-c #\\`) (char= %rd-c #\\,)))
						 (write-string "(cl-user::%rd-bq " %rd-out)
						 (write-string (%princ-to-string (setf (cdr %rd-marks) (+ (cdr %rd-marks) 1))) %rd-out)
						 (write-string ". #\\\\" %rd-out)
						 (when (char= %rd-c #\\,)
						   (let ((%rd-d (read-char %rd-s nil nil)))
						     (cond ((null %rd-d) nil)
						           ((or (char= %rd-d #\\@) (char= %rd-d #\\.)) (setq %rd-c #\\@))
						           (t (unread-char %rd-d %rd-s)))))
						 (write-char %rd-c %rd-out)
						 (write-char #\\Space %rd-out)
						 (or (%rd-datum %rd-s %rd-out)
						     (error 'end-of-file :stream (or %rd-s *standard-input*)))
						 (write-char #\\) %rd-out)
						 t)
						((or (char= %rd-c #\\') (char= %rd-c #\\`))""", "(defun %rd-dispatch (",
						"(defvar %rd-marks nil)\n(defun %rd-dispatch ("));
		// A comma between two digits groups them (read-load-streams.md): it is no mark.
		TEMPLATE_SOURCES.put(LispNames.RD_LIST, altered(LispNames.RD_LIST, "(%rd-at t))", "(%rd-at t) (%rd-q nil))",
				"(t (write-char %rd-c %rd-out)\n", """
						((and %rd-marks
						      (or (char= %rd-c #\\`)
						          (and (char= %rd-c #\\,)
						               (not (and %rd-q (digit-char-p %rd-q)
						                         (let ((%rd-d (read-char %rd-s nil nil)))
						                           (when %rd-d (unread-char %rd-d %rd-s))
						                           (and %rd-d (digit-char-p %rd-d))))))))
						 (%rd-dispatch %rd-c %rd-s %rd-out))
						(t (write-char %rd-c %rd-out)
						   (setq %rd-q %rd-c)
						""", "(defun %rd-list (", "(defvar %rd-marks nil)\n(defun %rd-list ("));
		TEMPLATE_SOURCES.put(LispNames.READ_GUARDED_INTERNAL, guardedRead("%read-guarded", false, true, false));
		TEMPLATE_SOURCES.put(LispNames.RD_EVALUATE_INTERNAL, guardedRead("%rd-evaluate", true, true, false));
		TEMPLATE_SOURCES.put(LispNames.RTR_STANDARD, altered(LispNames.RTR_STANDARD, "(unread-char %rr-c %rr-s)", "",
				"(%rtr-template %rr-s %rr-std)", "(%rtr-backquote %rr-s %rr-std)"));
		TEMPLATE_SOURCES.put(LispNames.RTR_READ,
				altered(LispNames.RTR_READ, "(%rtr-labels nil))", "(%rtr-labels nil) (%rtr-level 0))",
						"(defvar %rtr-labels nil)", "(defvar %rtr-labels nil)\n(defvar %rtr-level 0)"));
		TEMPLATE_SOURCES.put(LispNames.RTR_SHARP, altered(LispNames.RTR_SHARP, "(defvar %rtr-labels nil)",
				"(defvar %rtr-labels nil)\n(defvar %rtr-level 0)", "(%rtr-vector %rr-l %rr-arg %rr-s)",
				"(%rd-template-vector (%rtr-vector %rr-l %rr-arg %rr-s) %rtr-level %rr-s)",
				"(t (list (%rtr-sharp-datum %rr-s %rr-std %rr-arg %rr-back)))", """
						(t (let ((%rr-x (%rtr-sharp-datum %rr-s %rr-std %rr-arg %rr-back)))
						     (list (if (and (char= %rr-std #\\.) (oddp %rtr-level))
						               (list '%rd-bq 0 #\\, (list 'quote %rr-x))
						               %rr-x))))""", "(list %rr-n %rr-hole nil %rr-hole)",
				"(list %rr-n %rr-hole nil %rr-hole %rtr-level)",
				"(when (eq (cadr %rr-entry) (fourth %rr-entry)) (rplaca (cddr %rr-entry) t))",
				"""
						(when (eq (cadr %rr-entry) (fourth %rr-entry))
						  (when (oddp (fifth %rr-entry))
						    (error 'reader-error :format-control "a reader label closes a circle in a backquote template"
						           :stream %rr-s))
						  (rplaca (cddr %rr-entry) t))
						(when (and (oddp %rtr-level) (not (oddp (fifth %rr-entry))))
						  (return-from %rtr-label (list '%rd-bq 0 #\\, (list 'quote (cadr %rr-entry)))))"""));
	}

	/**
	 * {@code %rd-sharp} of a program that may read a {@code #nA} or a {@code #P} in front
	 * of any object ({@link #buildsObjects}): with {@code %rd-marks} bound both are
	 * written as {@code (%rd-build k rank datum)}, the rank {@code ()} for a pathname.
	 */
	private static final String BUILDING_SHARP_SOURCE = altered(LispNames.RD_SHARP,
			"((or (char= %rd-d #\\') (char= %rd-d #\\.) (char= %rd-d #\\=)", """
					((and %rd-marks
					      (if (or (char= %rd-d #\\a) (char= %rd-d #\\A))
					          (dolist (%rd-a %rd-arg nil) (unless (char= %rd-a #\\0) (return t)))
					          (or (char= %rd-d #\\p) (char= %rd-d #\\P))))
					 (write-string "(cl-user::%rd-build " %rd-out)
					 (write-string (%princ-to-string (setf (cdr %rd-marks) (+ (cdr %rd-marks) 1))) %rd-out)
					 (write-string ". " %rd-out)
					 (cond ((char-equal %rd-d #\\p) (write-string "() " %rd-out))
					       (t (dolist (%rd-a (reverse %rd-arg)) (write-char %rd-a %rd-out))
					          (write-string ". " %rd-out)))
					 (or (%rd-datum %rd-s %rd-out)
					     (error 'end-of-file :stream (or %rd-s *standard-input*)))
					 (write-char #\\) %rd-out)
					 t)
					((or (char= %rd-d #\\') (char= %rd-d #\\.) (char= %rd-d #\\=)""");

	/**
	 * An entry of {@link #SOURCES} with parts of it written another way.
	 * @param entry the entry
	 * @param parts each part, and what stands in its place
	 * @return the source
	 */
	private static String altered(String entry, String... parts) {
		return rewritten(entry, String.valueOf(SOURCES.get(entry)), parts);
	}

	private static String rewritten(String entry, String source, String... parts) {
		for (int i = 0; i < parts.length; i += 2) {
			if (!source.contains(parts[i])) {
				throw new IllegalStateException(entry + " lost " + parts[i]);
			}
			source = source.replace(parts[i], parts[i + 1]);
		}
		return source;
	}

	static {
		READTABLE_ARMS.put(LispNames.READ,
				"(%rtr-read (or stream *standard-input*) eof-error-p eof-value recursive-p nil)");
		READTABLE_ARMS.put(LispNames.READ_PRESERVING_WHITESPACE,
				"(%rtr-read (or stream *standard-input*) eof-error-p eof-value recursive-p t)");
		// A recursive call shares the labels of the read it is part of.
		READTABLE_ARMS.put(LispNames.READ_DELIMITED_LIST, """
				(let ((%rr-l (if recursive-p
				                 (%rtr-list (or stream *standard-input*) char)
				                 (let ((%rtr-base nil) (%rtr-labels nil))
				                   (%rtr-list (or stream *standard-input*) char)))))
				  (if *read-suppress* nil %rr-l))
				""");
		READTABLE_ARMS.put(LispNames.READ_FROM_STRING_FULL_INTERNAL, """
				(values (%rtr-read-from-string %rfs-string %rfs-eof-error-p %rfs-eof-value
				                               %rfs-start %rfs-end %rfs-preserve)
				        (%rtr-end-of %rfs-string))
				""");
		// The standard macro function a function of the readtable calls: the character
		// it gave back, read by what STD does (a plain read would call the caller again).
		READTABLE_ARMS.put(LispNames.RT_READ_AS_INTERNAL,
				"(values-list (%rtr-standard stream (read-char stream) std))");
		READTABLE_SOURCES.put(LispNames.RT_STD_SUBS_INTERNAL, """
				(defvar %rt-std-subs nil)
				(defun %rt-std-subs ()
				  (or %rt-std-subs
				      (let ((table (make-hash-table :test 'equal)))
				        (dolist (c (append (coerce "\\\\'(*:.BOXRCASP=#+-|<)FDL@" 'list)
				                           (list #\\Space #\\Tab #\\Newline #\\Page #\\Return)))
				          (setf (gethash c table)
				                (cons (let ((sub c))
				                        (lambda (stream char arg)
				                          (declare (ignore char))
				                          (values-list (%rtr-sharp stream sub arg nil))))
				                      c)))
				        (setq %rt-std-subs table))))
				""");
	}

	/**
	 * The entries a program that can tell gets whole in another form, the one the
	 * interpreter runs: the functions whose further values cost work or bytes to compute,
	 * where a program may read them or pass the keyword the standard form does not take
	 * ({@link #tellsTheWideForm}), {@code interactive-stream-p} with the one stream only
	 * a program that rebinds {@code *terminal-io*} can hand it, {@code file-length}'s
	 * check with the streams only a program that makes one can, and the pathname
	 * operators with their {@code :case}. Any other program gets the {@link #SOURCES}
	 * form, which answers the primary value alone.
	 */
	private static final Map<String, String> VALUES_SOURCES = new LinkedHashMap<>();

	/**
	 * The file-operator entries a program that can define a logical host
	 * ({@link LispNames#LOGICAL_PATHNAME_TRANSLATIONS} spelled) gets instead, the
	 * interpreter always: each hand {@link #PHYSICAL_NAMESTRING_INTERNAL} the path they
	 * open or look up, so a logical pathname names its translated physical file while
	 * every pathname they answer stays what the operator gives (a truename physical, the
	 * defaulted name of rename-file logical). Any other program keeps the standard
	 * {@link #SOURCES} form byte for byte, no host being definable.
	 */
	private static final Map<String, String> LOGICAL_SOURCES = new LinkedHashMap<>();

	static {
		// A logical namestring has no directory to append: the physical paths merge.
		LOGICAL_SOURCES.put(LispNames.DEFAULTED_PATH_INTERNAL, """
				(defun %defaulted-path (%dp-path)
				  (let ((%dp-d (%physical-namestring *default-pathname-defaults*)))
				    (if (or (string= %dp-d "") (streamp %dp-path))
				        %dp-path
				        (merge-pathnames (%physical-namestring %dp-path) %dp-d))))
				""");
		LOGICAL_SOURCES.put(LispNames.PROBE_FILE, """
				(defun probe-file (%pf-path)
				  (let ((%pf-t (%probe-truename (%absolute-path (%file-path-namestring %pf-path)))))
				    (if %pf-t (pathname %pf-t) nil)))
				""");
		LOGICAL_SOURCES.put(LispNames.DELETE_FILE, """
				(defun delete-file (%dfl-path)
				  (if (%delete-file (%physical-namestring %dfl-path))
				      t
				      (%file-error %dfl-path (format nil "DELETE-FILE: cannot delete ~A" %dfl-path))))
				""");
		LOGICAL_SOURCES.put(LispNames.RENAME_FILE, """
				(defun rename-file (%rnf-file %rnf-new-name)
				  (let* ((%rnf-from (namestring %rnf-file))
				         (%rnf-to (namestring (merge-pathnames %rnf-new-name %rnf-file)))
				         (%rnf-pto (%physical-namestring %rnf-to))
				         (%rnf-old (probe-file %rnf-from)))
				    (if (%rename-file (%physical-namestring %rnf-from) %rnf-pto)
				        (values (pathname %rnf-to) %rnf-old (probe-file %rnf-pto))
				        (%file-error %rnf-file
				                     (format nil "RENAME-FILE: cannot rename ~A to ~A" %rnf-from %rnf-to)))))
				""");
		LOGICAL_SOURCES.put(LispNames.DIRECTORY, """
				(defun directory (%dir-spec &key ((:resolve-symlinks %dir-rs) t))
				  (let* ((%dir-p (%real-path (%absolute-path (%physical-namestring %dir-spec)) t))
				         (%dir-s (position #\\/ %dir-p :from-end t))
				         (%dir-d (if %dir-s (subseq %dir-p 0 (+ %dir-s 1)) ""))
				         (%dir-n (if %dir-s (subseq %dir-p (+ %dir-s 1)) %dir-p))
				         (%dir-acc nil))
				    (dolist (%dir-e (sort (if (%wild-component-p %dir-d)
				                              (let ((%dir-m nil))
				                                (dolist (%dir-b (%wild-dirs
				                                                  (if (char= (char %dir-d 0) #\\/) "/" "")
				                                                  (%path-dir-parts %dir-d)))
				                                  (setq %dir-m
				                                        (append %dir-m (%directory-in %dir-b %dir-n %dir-rs))))
				                                %dir-m)
				                              (%directory-in %dir-d %dir-n %dir-rs))
				                          #'string<))
				      (unless (and %dir-acc (string= %dir-e (car %dir-acc)))
				        (setq %dir-acc (cons %dir-e %dir-acc))))
				    (mapcar #'pathname (nreverse %dir-acc))))
				""");
		LOGICAL_SOURCES.put(LispNames.ENSURE_DIRECTORIES_EXIST, """
				(defun ensure-directories-exist (%ede-path &key verbose)
				  (declare (optimize (speed 0)))
				  (let* ((%ede-p (%file-path-namestring %ede-path))
				         (%ede-s (or (position #\\/ %ede-p :from-end t) 0)))
				    (if (= %ede-s 0)
				        (values %ede-path nil)
				        (let ((%ede-d (subseq %ede-p 0 (+ %ede-s 1)))
				              (%ede-old (%probe-file (subseq %ede-p 0 %ede-s))))
				          (unless (%make-directories %ede-d)
				            (%file-error %ede-path
				                         (format nil "ENSURE-DIRECTORIES-EXIST: cannot create directory ~A"
				                                 %ede-d)))
				          (when (and verbose (not %ede-old))
				            (format t "~&creating directory: ~A~%" %ede-d))
				          (values %ede-path (not %ede-old))))))
				""");
		LOGICAL_SOURCES.put(LispNames.PARSE_NAMESTRING, """
				(defun parse-namestring (%psn-thing &optional %psn-host %psn-defaults
				                         &key ((:start %psn-start) 0) ((:end %psn-end)) ((:junk-allowed %psn-junk)))
				  (declare (ignore %psn-host %psn-defaults %psn-junk))
				  (let* ((%psn-s (namestring %psn-thing))
				         (%psn-e (or %psn-end (length %psn-s)))
				         (%psn-sub (subseq %psn-s %psn-start %psn-e))
				         (%psn-colon (position #\\: %psn-sub)))
				    (values (pathname (if (and %psn-colon
				                               (%logical-host-entry (subseq %psn-sub 0 %psn-colon)))
				                          (string-upcase %psn-sub)
				                          %psn-sub))
				            %psn-e)))
				""");
		LOGICAL_SOURCES.put(LispNames.LOGICAL_PATHNAME, """
				(defun logical-pathname (%lp-thing)
				  (let* ((%lp-ns (cond ((or (stringp %lp-thing) (pathnamep %lp-thing) (streamp %lp-thing))
				                        (namestring %lp-thing))
				                       (t nil)))
				         (%lp-colon (and %lp-ns (position #\\: %lp-ns))))
				    (if (and %lp-colon (%logical-host-entry (subseq %lp-ns 0 %lp-colon)))
				        (if (%obj-is %lp-thing '%PATHNAME) %lp-thing (pathname %lp-ns))
				        (error 'type-error :datum %lp-thing :expected-type 'logical-pathname))))
				""");
	}

	/** The readers of one pathname component, whose wide form takes {@code :case}. */
	private static final List<String> PATHNAME_COMPONENT_READERS = List.of(LispNames.PATHNAME_NAME,
			LispNames.PATHNAME_TYPE, LispNames.PATHNAME_DIRECTORY, LispNames.PATHNAME_HOST, LispNames.PATHNAME_DEVICE);

	/**
	 * The wide form of a component reader, {@code (defun NAME (P &key ((:case %pc-case)
	 * :local)) (%pathname-case BODY %pc-case))} of the standard
	 * {@code (defun NAME (P) BODY)}.
	 */
	private static String withCase(String name) {
		String source = String.valueOf(SOURCES.get(name));
		int parameters = source.indexOf(')');
		return source.substring(0, parameters) + " &key ((:case %pc-case) :local))\n(%pathname-case"
				+ source.substring(parameters + 1, source.lastIndexOf(')')) + " %pc-case))";
	}

	/**
	 * The operators that make a stream {@code file-length} refuses, or one it has to look
	 * through.
	 */
	private static final String[] MAKES_NO_FILE_STREAM = { LispNames.MAKE_STRING_INPUT_STREAM,
			LispNames.MAKE_STRING_INPUT_STREAM_INTERNAL, LispNames.WITH_INPUT_FROM_STRING,
			LispNames.MAKE_STRING_OUTPUT_STREAM, LispNames.MAKE_STRING_OUTPUT_STREAM_INTERNAL,
			LispNames.WITH_OUTPUT_TO_STRING, LispNames.MAKE_SYNONYM_STREAM, LispNames.MAKE_BROADCAST_STREAM,
			TerminalDesignators.HELPER };

	static {
		PATHNAME_COMPONENT_READERS.forEach(name -> VALUES_SOURCES.put(name, withCase(name)));
		// A synonym stream is what it names and a broadcast stream its last component
		// (slot 0 directly, as in stream-external-format).
		VALUES_SOURCES.put(LispNames.CHECK_FILE_STREAM_INTERNAL, """
				(defun %check-file-stream (%cfs-s)
				  (if (cond ((%obj-is %cfs-s '%STREAM)
				             (let ((%cfs-k (%obj-ref %cfs-s 1)))
				               (not (or (equal %cfs-k :string-input)
				                        (equal %cfs-k :string-output)
				                        (equal %cfs-k :terminal)))))
				            ((%obj-is %cfs-s '%SYNONYM-STREAM)
				             (%check-file-stream (funcall (the rontolisp::%function (%obj-ref %cfs-s 1)))))
				            ((%obj-is %cfs-s '|%class-%BROADCAST-STREAM|)
				             (let ((%cfs-cs (%obj-ref %cfs-s 0)))
				               (or (null %cfs-cs) (%check-file-stream (car (last %cfs-cs)))))))
				      %cfs-s
				      (%operand-type-error %cfs-s (%unspelled-quote file-length) '%file-length-stream)))
				""");
		VALUES_SOURCES.put(LispNames.MAKE_PATHNAME, """
				(defun make-pathname (&key (directory nil %mkp-dp) (name nil %mkp-np) (type nil %mkp-tp)
				                           defaults host device version ((:case %mkp-case) :local)
				                      &allow-other-keys)
				  (let ((%mkp-d (%pathname-split (or defaults ""))))
				    (%pathname-join (if %mkp-dp
				                        (%pathname-directory-string (%pathname-case directory %mkp-case))
				                        (car %mkp-d))
				                    (if %mkp-np
				                        (%pathname-component-string (%pathname-case name %mkp-case))
				                        (cadr %mkp-d))
				                    (if %mkp-tp
				                        (%pathname-component-string (%pathname-case type %mkp-case))
				                        (caddr %mkp-d)))))
				""");
		VALUES_SOURCES.put(LispNames.MAKE_LOAD_FORM_SAVING_SLOTS, """
				(defun make-load-form-saving-slots (object &key slot-names environment)
				  (declare (ignore slot-names environment))
				  (values (list* '%obj-new
				                 (list 'quote (%obj-tag object))
				                 (mapcar (lambda (%mlfss-v) (list 'quote %mlfss-v))
				                         (%obj-slots object)))
				          nil))
				""");
		// The stream value *terminal-io* starts as where a program rebinds it
		// (compiler.TerminalDesignators) is the last arm of the %STREAM ones.
		VALUES_SOURCES.put(LispNames.INTERACTIVE_STREAM_P, """
				(defun interactive-stream-p (%isp-s)
				  (cond ((eq %isp-s t) (and (%terminal-p 0) (%terminal-p 1)))
				        ((%obj-is %isp-s '%STREAM)
				         (let ((%isp-k (%obj-ref %isp-s 1)))
				           (cond ((equal %isp-k :standard) (%terminal-p (%obj-ref %isp-s 0)))
				                 ((equal %isp-k :standard-output) (%terminal-p 1))
				                 ((equal %isp-k :standard-input) (%terminal-p 0))
				                 ((equal %isp-k :terminal) (interactive-stream-p t)))))
				        ((%obj-is %isp-s '%SYNONYM-STREAM)
				         (interactive-stream-p (funcall (the rontolisp::%function (%obj-ref %isp-s 1)))))
				        ((streamp %isp-s) nil)
				        (t (error 'type-error :datum %isp-s :expected-type 'stream))))
				""");
		// The truenames are probe-file's answers, one on each side of the rename.
		VALUES_SOURCES.put(LispNames.RENAME_FILE, """
				(defun rename-file (%rnf-file %rnf-new-name)
				  (let* ((%rnf-from (namestring %rnf-file))
				         (%rnf-to (namestring (merge-pathnames %rnf-new-name %rnf-file)))
				         (%rnf-old (probe-file %rnf-from)))
				    (if (%rename-file %rnf-from %rnf-to)
				        (values (pathname %rnf-to) %rnf-old (probe-file %rnf-to))
				        (%file-error %rnf-file
				                     (format nil "RENAME-FILE: cannot rename ~A to ~A" %rnf-from %rnf-to)))))
				""");
		// %make-directories answers true for a directory that was already there, so what
		// is new is asked first, of the name without its closing slash: a host may
		// refuse to look up a missing name that ends in one.
		VALUES_SOURCES.put(LispNames.ENSURE_DIRECTORIES_EXIST, """
				(defun ensure-directories-exist (%ede-path &key verbose)
				  (declare (optimize (speed 0)))
				  (let* ((%ede-p (namestring %ede-path))
				         (%ede-s (or (position #\\/ %ede-p :from-end t) 0)))
				    (if (= %ede-s 0)
				        (values %ede-path nil)
				        (let ((%ede-d (subseq %ede-p 0 (+ %ede-s 1)))
				              (%ede-old (%probe-file (subseq %ede-p 0 %ede-s))))
				          (unless (%make-directories %ede-d)
				            (%file-error %ede-path
				                         (format nil "ENSURE-DIRECTORIES-EXIST: cannot create directory ~A"
				                                 %ede-d)))
				          (when (and verbose (not %ede-old))
				            (format t "~&creating directory: ~A~%" %ede-d))
				          (values %ede-path (not %ede-old))))))
				""");
	}

	/** The helpers of {@link #guardedRead} as its evaluating twin names them. */
	private static final String RD_MARK_P_EVALUATING = "%RD-MARK-P-E";

	private static final String RD_UNMARK_EVALUATING = "%RD-UNMARK-E";

	private static final String RD_RESOLVE_EVALUATING = "%RD-RESOLVE-E";

	private static final String RD_LABEL_ENTRY_EVALUATING = "%RD-LABEL-ENTRY-E";

	private static final String RD_FIRST_EVALUATING = "%RD-FIRST-E";

	private static final String RD_ORDERED_EVALUATING = "%RD-ORDERED-E";

	/**
	 * The source of a read that hands a text to {@code read}'s scanner with
	 * {@code %rd-marks} bound and resolves the marker lists the scanner wrote.
	 * {@code %read-guarded} and its evaluating twin {@code %rd-evaluate} share it, each
	 * with helpers of its own names, so neither entry needs the other.
	 * @param name the defun the call site calls
	 * @param evaluates whether a {@code #.} is a mark too, evaluated here
	 * @param templates whether a backquote and a comma are, in a program that may read
	 * one ({@link #readsTemplates}): the table then ends in the level of the walk, as
	 * {@code %rtr-level} counts it
	 * @param builds whether a {@code #nA} or a {@code #P} is, in a program that may read
	 * one in front of any object ({@link #buildsObjects})
	 * @return the entry's source
	 */
	private static String guardedRead(String name, boolean evaluates, boolean templates, boolean builds) {
		String source = """
				VARDECL(defvar %rd-marks nil)
				(defun NAME (%rgu-text)
				  (let ((%rgu-read (let ((%rd-marks (cons MARKS 0)))
				                     (multiple-value-list (%read-from-string-full %rgu-text)))))
				    RECORD(values (%rd-unmark (car %rgu-read) TABLE) (cadr %rgu-read))))
				(defun %rd-mark-p (%rdm-x)
				  (and (consp %rdm-x)
				       (or (eq (car %rdm-x) '%rd-label=) (eq (car %rdm-x) '%rd-label#) (eq (car %rdm-x) '%rd-eval)TEMPLATE-MARKBUILD-MARK)))
				(defun %rd-label-entry (%rdl-name %rdl-alist)
				  (dolist (%rdl-e %rdl-alist nil)
				    (when (string= (car %rdl-e) %rdl-name) (return %rdl-e))))
				(defun %rd-unmark (%rdu-x %rdu-tbl)
				  LEVEL-OPEN(cond
				    ((%rd-mark-p %rdu-x) (%rd-resolve %rdu-x %rdu-tbl))
				    ((consp %rdu-x)
				     (do ((%rdu-c %rdu-x (cdr %rdu-c))) ((not (consp %rdu-c)) %rdu-x)
				       (rplaca %rdu-c (%rd-unmark (car %rdu-c) %rdu-tbl))
				       (when (%rd-mark-p (cdr %rdu-c))
				         (rplacd %rdu-c (%rd-resolve (cdr %rdu-c) %rdu-tbl))
				         (return %rdu-x))))
				    ((and (arrayp %rdu-x) (not (stringp %rdu-x)) (not (bit-vector-p %rdu-x)))
				     (dotimes (%rdu-i (array-total-size %rdu-x) ARRAY)
				       (setf (row-major-aref %rdu-x %rdu-i)
				             (%rd-unmark (row-major-aref %rdu-x %rdu-i) %rdu-tbl))))
				    ((%obj-p %rdu-x)
				     (let ((%rdu-o nil) (%rdu-i 0))
				       (dolist (%rdu-v (%obj-slots %rdu-x))
				         (let ((%rdu-p (%rd-first %rdu-v)))
				           (when %rdu-p
				             (setq %rdu-o (%rd-ordered (list %rdu-p %rdu-i %rdu-v) %rdu-o))))
				         (setq %rdu-i (+ %rdu-i 1)))
				       (dolist (%rdu-e %rdu-o %rdu-x)
				         (%obj-set %rdu-x (cadr %rdu-e) (%rd-unmark (car (cddr %rdu-e)) %rdu-tbl)))))
				    (t %rdu-x))LEVEL-CLOSE)
				(defun %rd-first (%rdf-x)
				  (cond
				    ((%rd-mark-p %rdf-x) (cadr %rdf-x))
				    ((consp %rdf-x)
				     (do ((%rdf-c %rdf-x (cdr %rdf-c))) ((not (consp %rdf-c)) nil)
				       (when (%rd-mark-p %rdf-c) (return (cadr %rdf-c)))
				       (let ((%rdf-p (%rd-first (car %rdf-c)))) (when %rdf-p (return %rdf-p)))))
				    ((and (arrayp %rdf-x) (not (stringp %rdf-x)) (not (bit-vector-p %rdf-x)))
				     (dotimes (%rdf-i (array-total-size %rdf-x) nil)
				       (let ((%rdf-p (%rd-first (row-major-aref %rdf-x %rdf-i)))) (when %rdf-p (return %rdf-p)))))
				    (t
				     (let ((%rdf-m nil))
				       (dolist (%rdf-v (%obj-slots %rdf-x) %rdf-m)
				         (let ((%rdf-p (%rd-first %rdf-v)))
				           (when (and %rdf-p (or (null %rdf-m) (< %rdf-p %rdf-m))) (setq %rdf-m %rdf-p))))))))
				(defun %rd-ordered (%rdo-e %rdo-l)
				  (if (or (null %rdo-l) (< (car %rdo-e) (car (car %rdo-l))))
				      (cons %rdo-e %rdo-l)
				      (cons (car %rdo-l) (%rd-ordered %rdo-e (cdr %rdo-l)))))
				(defun %rd-resolve (%rdr-m %rdr-tbl)
				  (cond
				    ((eq (car %rdr-m) '%rd-label#)
				     (let ((%rdr-e (%rd-label-entry (car (cddr %rdr-m)) (car %rdr-tbl))))
				       (if %rdr-e
				           REFERENCE
				           (error 'reader-error
				                  :format-control (%text-control
				                                   (concatenate 'string "#" (car (cddr %rdr-m))
				                                                "# references an undefined reader label"))
				                  :stream (make-string-input-stream (cadr %rdr-tbl))))))
				EVAL-ARMTEMPLATE-ARMBUILD-ARM    (t
				     (let ((%rdr-names nil) (%rdr-d %rdr-m))
				       (do () ((not (and (consp %rdr-d) (eq (car %rdr-d) '%rd-label=))))
				         (when (or (dolist (%rdr-n %rdr-names nil) (when (string= %rdr-n (car (cddr %rdr-d))) (return t)))
				                   (%rd-label-entry (car (cddr %rdr-d)) (car %rdr-tbl)))
				           (error 'reader-error
				                  :format-control (%text-control
				                                   (concatenate 'string "Multiply defined label: #" (car (cddr %rdr-d)) "="))
				                  :stream (make-string-input-stream (cadr %rdr-tbl))))
				         (setq %rdr-names (cons (car (cddr %rdr-d)) %rdr-names))
				         (setq %rdr-d (car (cdddr %rdr-d))))
				       DEFINITION))))
				"""
			.replace("NAME", name)
			.replace("VARDECL", evaluates ? "(defvar %rd-eval-stop nil)\n" : "")
			.replace("RECORD", evaluates ? "(setq %rd-eval-stop (cons %rgu-text (cadr %rgu-read))) " : "")
			.replace("MARKS", evaluates ? ":read-eval" : "t")
			.replace("TABLE", templates ? "(cons nil (cons %rgu-text 0))" : "(list nil %rgu-text)")
			.replace("TEMPLATE-MARK", templates ? " (eq (car %rdm-x) '%rd-bq)" : "")
			.replace("BUILD-MARK", builds ? " (eq (car %rdm-x) '%rd-build)" : "")
			.replace("BUILD-ARM",
					!builds ? ""
							: """
									    ((eq (car %rdr-m) '%rd-build)
									     LEVEL(%rd-build (car (cddr %rdr-m)) (%rd-unmark (car (cdddr %rdr-m)) %rdr-tbl) (cadr %rdr-tbl)))
									"""
								.replace("LEVEL", templates ? "(rplacd (cdr %rdr-tbl) 0)\n     " : ""))
			.replace("LEVEL-OPEN", !templates ? "" : """
					(let ((%rdu-n (cddr %rdu-tbl)))
					  (unless (or (consp %rdu-x) (vectorp %rdu-x)) (rplacd (cdr %rdu-tbl) 0))
					  (prog1 """)
			.replace("LEVEL-CLOSE", templates ? " (rplacd (cdr %rdu-tbl) %rdu-n)))" : "")
			.replace("ARRAY)", templates ? "(%rd-template-vector %rdu-x %rdu-n (cadr %rdu-tbl)))" : "%rdu-x)")
			.replace("REFERENCE", !templates ? "(cdr %rdr-e)" : """
					(if (and (oddp (cddr %rdr-tbl)) (not (oddp (cadr %rdr-e))))
					    (list '%rd-bq 0 #\\, (list 'quote (cddr %rdr-e)))
					    (cddr %rdr-e))""")
			.replace("EVAL-ARM", !evaluates ? "" : """
					    ((eq (car %rdr-m) '%rd-eval)
					     (let (LEVEL(%rdr-form (%rd-unmark (car (cddr %rdr-m)) %rdr-tbl)))
					       (if *read-eval*
					           VALUE
					           (error 'reader-error
					                  :format-control (%text-control "can't read #. while *READ-EVAL* is NIL")
					                  :stream (make-string-input-stream (cadr %rdr-tbl))))))
					"""
				.replace("let (LEVEL",
						templates ? "let* ((%rdr-n (prog1 (cddr %rdr-tbl) (rplacd (cdr %rdr-tbl) 0)))\n            "
								: "let (")
				.replace("VALUE", !templates ? "(eval %rdr-form)" : """
						(if (oddp %rdr-n)
						    (list '%rd-bq 0 #\\, (list 'quote (eval %rdr-form)))
						    (eval %rdr-form))"""))
			.replace("TEMPLATE-ARM", !templates ? "" : """
					    ((eq (car %rdr-m) '%rd-bq)
					     (let* ((%rdr-n (cddr %rdr-tbl)) (%rdr-o (logand %rdr-n 1))
					            (%rdr-b (char= (car (cddr %rdr-m)) #\\`)))
					       (rplacd (cdr %rdr-tbl)
					               (cond (%rdr-b (- (+ %rdr-n 3) %rdr-o))
					                     ((< %rdr-n 2)
					                      (error 'reader-error :format-control "Comma not inside a backquote"
					                             :stream (make-string-input-stream (cadr %rdr-tbl))))
					                     (t (- %rdr-n 2 %rdr-o))))
					       (rplaca (cdddr %rdr-m) (%rd-unmark (car (cdddr %rdr-m)) %rdr-tbl))
					       (if (and %rdr-b (= %rdr-o 0))
					           (%rd-template (car (cdddr %rdr-m)) (cadr %rdr-tbl))
					           %rdr-m)))
					""")
			// A label names the datum it marks before that datum's own walk -- in a
			// template behind it, where a circle has no expansion.
			.replace("DEFINITION", templates ? """
					(let* ((%rdr-n (cddr %rdr-tbl))
					       (%rdr-v (if (%rd-mark-p %rdr-d) (%rd-resolve %rdr-d %rdr-tbl) %rdr-d)))
					  (rplacd (cdr %rdr-tbl) %rdr-n)
					  (when (oddp %rdr-n) (setq %rdr-v (%rd-unmark %rdr-v %rdr-tbl)))
					  (dolist (%rdr-l %rdr-names)
					    (rplaca %rdr-tbl (cons (cons %rdr-l (cons %rdr-n %rdr-v)) (car %rdr-tbl))))
					  (if (or (oddp %rdr-n) (%rd-mark-p %rdr-d)) %rdr-v (%rd-unmark %rdr-v %rdr-tbl)))""" : """
					(let ((%rdr-v (if (%rd-mark-p %rdr-d) (%rd-resolve %rdr-d %rdr-tbl) %rdr-d)))
					  (dolist (%rdr-n %rdr-names)
					    (rplaca %rdr-tbl (cons (cons %rdr-n %rdr-v) (car %rdr-tbl))))
					  (if (%rd-mark-p %rdr-d) %rdr-v (%rd-unmark %rdr-v %rdr-tbl)))""");
		if (!evaluates) {
			return source;
		}
		source = source.replace("%rd-mark-p", RD_MARK_P_EVALUATING)
			.replace("%rd-unmark", RD_UNMARK_EVALUATING)
			.replace("%rd-resolve", RD_RESOLVE_EVALUATING)
			.replace("%rd-label-entry", RD_LABEL_ENTRY_EVALUATING)
			.replace("%rd-first", RD_FIRST_EVALUATING)
			.replace("%rd-ordered", RD_ORDERED_EVALUATING);
		// The second value read-from-string answers (the stop index) comes from the
		// stop the last evaluation recorded, by text identity, so a #. in the text
		// evaluates once (lowerMvProducer asks for it after the datum read).
		return source + "(defun %rd-evaluate-end (%rgu-end-text)\n"
				+ "  (if (and %rd-eval-stop (eq (car %rd-eval-stop) %rgu-end-text))\n"
				+ "      (let ((%rgu-s (cdr %rd-eval-stop)))\n" + "        (setq %rd-eval-stop nil) %rgu-s)\n"
				+ "      (let ((%rgu-r (nth-value 1 (%rd-evaluate %rgu-end-text))))\n"
				+ "        (setq %rd-eval-stop nil) %rgu-r)))\n";
	}

	private static final Map<String, List<LispVal>> CACHE = new ConcurrentHashMap<>();

	// Entry key (member name) -> the name its own defun defines, in the spelling the
	// program's resolved copy uses for the same symbol: RONTOLISP:ALIST-HASH-TABLE for a
	// rontolisp: entry, bare EQUALP for a cl one (a bundled library source is a resolver
	// fixed point, so its raw spelling IS the canonical one).
	private static final Map<String, String> DEFINED_NAMES = new ConcurrentHashMap<>();

	/**
	 * Operator names as the text {@code %operator-named-p} asks, each between two spaces.
	 * Text, not symbols: a quoted symbol is a mention of the operator to every scan that
	 * asks whether the program uses it ({@code SymbolCensus}), and a program asking
	 * {@code fboundp} of a computed name carried the walks of the packages, the pretty
	 * printer and the landing pads of {@code catch} for the names in these lists.
	 */
	private static String nameTable(List<String> names) {
		return " " + String.join(" ", names) + " ";
	}

	private LispPreludeLibrary() {
	}

	// Package-private: LibraryDefunPruner keys the prelude defuns as prunable too.
	static java.util.Set<String> names() {
		return SOURCES.keySet();
	}

	/**
	 * The functions of the standard this library defines for a program that names them.
	 * @return their names
	 */
	public static java.util.Set<String> standardFunctions() {
		return SOURCES.keySet()
			.stream()
			.filter(PackageRegistry::isClFunctionName)
			.collect(java.util.stream.Collectors.toUnmodifiableSet());
	}

	/**
	 * The standard accessors whose {@code (setf name)} function this library defines for
	 * a program that spells the list.
	 * @return their names
	 */
	public static java.util.Set<String> setfFunctionAccessors() {
		return SETF_FUNCTIONS.stream()
			.map(name -> name.substring(ClosRegistry.SETF_FUNCTION_PREFIX.length()))
			.collect(java.util.stream.Collectors.toUnmodifiableSet());
	}

	/**
	 * The functions of this library the interpreter answers itself, with a Java function
	 * bound to the name before any program runs: the package operators and walks over its
	 * live registry, and what it has no reason to run as Lisp. An entry's spliced
	 * definition of one is the compiled backends' alone ({@link #compiledBackendsOwn}).
	 * <p>
	 * Among them the macro reflection ({@code macro-function},
	 * {@code compiler-macro-function} and its writer, {@code macroexpand},
	 * {@code macroexpand-1}, {@code %macroexpand-all}): the spliced definitions answer
	 * from the names and rows a compile bakes of the program's macros, the interpreter's
	 * from the macros it holds, which a program printed to be read back defines for it
	 * where they stood ({@link ConsumedDefinitions}).
	 */
	static final java.util.Set<String> INTERPRETER_NATIVE = java.util.Set.of(LispNames.EQUALP, LispNames.CHAR_NAME,
			LispNames.MACRO_FUNCTION, LispNames.COMPILER_MACRO_FUNCTION, LispNames.SET_COMPILER_MACRO_FUNCTION,
			LispNames.MACROEXPAND, LispNames.MACROEXPAND_1, LispNames.MACROEXPAND_ALL_INTERNAL_QUALIFIED,
			LispNames.SYMBOL_PACKAGE, LispNames.PACKAGE_SHADOWING_SYMBOLS, LispNames.SHADOW, LispNames.SHADOWING_IMPORT,
			LispNames.UNINTERN, LispNames.MAKE_PACKAGE, LispNames.DELETE_PACKAGE, LispNames.RENAME_PACKAGE,
			LispNames.PACKAGE_NICKNAMES, LispNames.PACKAGE_ITERATOR_ENTRIES_INTERNAL,
			LispNames.PACKAGE_SPELLING_NORMALIZE_INTERNAL, LispNames.DO_SYMBOLS_LIST_INTERNAL,
			LispNames.NO_SUCH_PACKAGE_INTERNAL, LispNames.DUMP_IMAGE_PRIMITIVE, LispNames.MAKE_INSTANCES_OBSOLETE,
			LispNames.DOUBLE_SPELLED_INTERNAL_QUALIFIED, LispNames.DOUBLE_SPELLED_P_INTERNAL_QUALIFIED,
			LispNames.RONTOLISP_PKG + "::" + LispNames.FUNCTION_LAMBDA_LIST_INTERNAL,
			LispNames.RONTOLISP_PKG + "::" + LispNames.PRIN1_KEEPING_FLOAT_SPELLING_INTERNAL,
			LispNames.RONTOLISP_PKG + "::" + LispNames.OCTETS_TO_STRING_INTERNAL,
			LispNames.OCTETS_TO_STRING_REPLACING_INTERNAL_QUALIFIED);

	/**
	 * The two entries a compile's front end writes calls of where the source had an
	 * operation the interpreter carries out itself: {@code %set-macro-function} for a
	 * {@code (setf macro-function)} the program runs, {@code %operator-function} for the
	 * {@code symbol-function} of an operator. The spliced definitions keep a list of
	 * written macros and a function per operator of their own, which the interpreter's
	 * {@code macro-function} and {@code symbol-function} do not read. So the interpreter
	 * defines each, the first time a program read back names it, as the operation it
	 * stands for -- no Java function is bound, and nothing a compile reads knows the
	 * names as built-ins -- and the spliced definition is the compiled backends' alone
	 * ({@link #compiledBackendsOwn}).
	 */
	private static final String INTERPRETERS_OWN = """
			(defun %set-macro-function (symbol function)
			  (setf (macro-function symbol) function))
			(defun %operator-function (symbol)
			  (if (and (symbolp symbol) (or (special-operator-p symbol) (macro-function symbol)))
			      (symbol-function symbol)
			      nil))
			""";

	private static final java.util.Set<String> INTERPRETERS_OWN_NAMES = java.util.Set.of(LispNames.SET_MACRO_FUNCTION,
			LispNames.OPERATOR_FUNCTION_INTERNAL);

	/**
	 * Whether the interpreter defines the function itself the first time a program names
	 * it ({@link #interpreterForms}).
	 * @param name a function's canonical name
	 * @return whether it is one of the two
	 */
	static boolean isInterpretersOwn(String name) {
		return INTERPRETERS_OWN_NAMES.contains(name);
	}

	/**
	 * The definitions of {@link #isInterpretersOwn} as the interpreter makes them.
	 * @return the definitions
	 */
	static List<LispVal> interpreterForms() {
		return LispReader.readAllFromString(INTERPRETERS_OWN, Features.INTERPRETER);
	}

	/**
	 * Says, of each top-level form of a spliced program in turn, whether it is the
	 * compiled backends' alone: this library's definition of a function the interpreter
	 * answers itself -- one of {@link #INTERPRETER_NATIVE}, one it defines on first use
	 * ({@link #isInterpretersOwn}), or the function a
	 * {@link LispMacroExpander#PRELUDE_DEFUN_MARKER} names, which the interpreter loads
	 * from this library where a method is defined on it -- or that marker, which only a
	 * compile reads. A program printed to be read back ({@code --dump-ir}) prints such a
	 * form behind a {@code #-rontolisp-interpreter} guard: run by the interpreter, the
	 * definition would replace its own, and the package operators' reads a table only a
	 * compile injects.
	 * <p>
	 * The splice defines no function the program defines, and its definitions stand ahead
	 * of the program's forms, so the first top-level definition of a spliced name is the
	 * splice's: the program's own definition of {@code make-package} is never one.
	 * @param spliced the names the splice defined
	 * ({@link #process(List, Features, java.util.Set)})
	 * @return the test, to be asked once of every top-level form, in program order
	 */
	public static java.util.function.Predicate<LispVal> compiledBackendsOwn(java.util.Set<String> spliced) {
		java.util.Set<String> pending = new java.util.HashSet<>(spliced);
		pending.removeIf(name -> !INTERPRETER_NATIVE.contains(name) && !isInterpretersOwn(name));
		return form -> {
			if (!(form instanceof LispCons cons && cons.car() instanceof LispSymbol op)) {
				return false;
			}
			if (LispMacroExpander.PRELUDE_DEFUN_MARKER.equals(op.name())) {
				if (cons.cdr() instanceof LispCons rest && rest.car() instanceof LispCons quoted
						&& quoted.cdr() instanceof LispCons datum && datum.car() instanceof LispSymbol name) {
					pending.add(name.name());
				}
				return true;
			}
			String defined = defunName(form);
			return defined != null && pending.remove(defined);
		};
	}

	/**
	 * Returns the parsed definition for a prelude function. Parsed once and cached.
	 * @param name a prelude function name (bare)
	 * @return the library forms (a single {@code defun})
	 */
	public static List<LispVal> formsFor(String name) {
		return CACHE.computeIfAbsent(member(name), n -> {
			String source = SOURCES.get(n);
			if (source == null) {
				throw new IllegalArgumentException(n + " is not a prelude function");
			}
			return List.copyOf(LispReader.readAllFromString(source, Features.INTERPRETER));
		});
	}

	/**
	 * The definition the interpreter loads for a prelude function: the form that honors
	 * the readtable and answers every value.
	 * @param name a prelude function name (bare)
	 * @return the library forms
	 */
	public static List<LispVal> interpreterFormsFor(String name) {
		return Variant.INTERPRETER.formsFor(name);
	}

	private static final Map<String, List<LispVal>> READTABLE_CACHE = new ConcurrentHashMap<>();

	/**
	 * {@link #formsFor(String)} for a program that reads with the readtable current when
	 * it reads: an entry {@link #READTABLE_ARMS} or {@link #READTABLE_SOURCES} names in
	 * that form, any other as it is.
	 * @param name a prelude function name (bare)
	 * @param readtables whether the forms are such a program's, or the interpreter's
	 * @return the library forms
	 */
	private static List<LispVal> formsFor(String name, boolean readtables) {
		String key = member(name);
		String whole = READTABLE_SOURCES.get(key);
		String armSource = READTABLE_ARMS.get(key);
		if (!readtables || whole == null && armSource == null) {
			return formsFor(name);
		}
		return READTABLE_CACHE.computeIfAbsent(key, n -> {
			if (whole != null) {
				return List.copyOf(LispReader.readAllFromString(whole, Features.INTERPRETER));
			}
			LispVal arm = LispReader.readAllFromString(String.valueOf(armSource), Features.INTERPRETER).get(0);
			List<LispVal> forms = new ArrayList<>();
			for (LispVal form : formsFor(n)) {
				forms.add(n.equals(member(String.valueOf(defunName(form)))) ? underAPlainReadtable(form, arm) : form);
			}
			return List.copyOf(forms);
		});
	}

	/**
	 * The forms a program gets the entries in, by what it does when it runs.
	 *
	 * @param readtables whether it reads with a readtable it can change
	 * ({@link #honorsReadtables})
	 * @param templates whether it may read a backquote template ({@link #readsTemplates})
	 * @param writesMacros whether it writes a macro function
	 * @param writesCompilerMacros whether it writes a compiler macro
	 * @param wide the {@link #VALUES_SOURCES} entries it can tell from their standard
	 * form
	 * @param checksPathnameKeywords whether it can hand {@code make-pathname} a keyword
	 * tail the operator refuses ({@link #mayMisspellPathnameKeywords})
	 * @param makesPackages whether it can make a package ({@link #mutatesPackages})
	 * @param typeName the source of {@code %printed-type-name}
	 * ({@link #printedTypeNameSource})
	 * @param slotKeys how the slot keys of its layouts print
	 * @param namesSavedSlots whether it can name the slots
	 * {@code make-load-form-saving-slots} saves
	 * @param runsSavingForms whether its {@code eval} is to run the form that answers
	 * @param expandsPlaces whether a form its {@code eval} runs can name a place a setf
	 * expander defines
	 * @param copiesRandomStates whether it can make a random-state of another
	 * @param mergesPaths whether its file operators merge their path with
	 * {@code *default-pathname-defaults*} ({@link PathnameDefaults})
	 * @param expandsAtRunTime whether the program carries the compiled eval's row table
	 * ({@code %eval-expansion}), which {@code macroexpand} and {@code macroexpand-1}
	 * answer from at run time
	 */
	private record Variant(boolean readtables, boolean templates, boolean builds, boolean writesMacros,
			boolean writesCompilerMacros, java.util.Set<String> wide, boolean logicalPathnames, boolean wildPathnames,
			boolean checksPathnameKeywords, boolean makesPackages, String typeName, LispLayout.Keys slotKeys,
			boolean namesSavedSlots, boolean runsSavingForms, boolean expandsPlaces, boolean copiesRandomStates,
			boolean mergesPaths, boolean expandsAtRunTime) {

		static final Variant INTERPRETER = new Variant(true, false, false, false, false, VALUES_SOURCES.keySet(), true,
				true, true, true, ANY_TYPE_NAME_SOURCE, LispLayout.Keys.BOTH, true, false, false, true, true, false);

		/** The forms of a source {@link #ownSource} answers, by the source. */
		private static final Map<String, List<LispVal>> FORMS = new ConcurrentHashMap<>();

		private static final Map<String, java.util.Set<String>> MEMBER_NAMES = new ConcurrentHashMap<>();

		static Variant of(Spellings spelled) {
			boolean logicalPathnames = spelled.spells(LispNames.LOGICAL_PATHNAME_TRANSLATIONS);
			return new Variant(honorsReadtables(spelled), readsTemplates(spelled), buildsObjects(spelled),
					selectedBy(LispNames.SET_MACRO_FUNCTION, spelled),
					selectedBy(LispNames.SET_COMPILER_MACRO_FUNCTION, spelled),
					VALUES_SOURCES.keySet()
						.stream()
						.filter(name -> tellsTheWideForm(name, spelled))
						.collect(java.util.stream.Collectors.toUnmodifiableSet()),
					logicalPathnames, mayHaveWildPathname(spelled), mayMisspellPathnameKeywords(spelled),
					mutatesPackages(spelled), printedTypeNameSource(spelled), spelled.slotKeys(),
					spelled.spells(":SLOT-NAMES"), spelled.spells(EvalMacroRows.EVAL_SAVED_LAYOUT),
					spelled.spells(EvalMacroRows.EVAL_SETF_EXPANSION), makesCopiesOfRandomStates(spelled),
					spelled.rebindsPathnameDefaults(), spelled.spells(LispNames.EVAL_EXPANSION));
		}

		private static boolean selectedBy(String entry, Spellings spelled) {
			return spelled.spells(entry) || referencedBySurfaceForm(entry, spelled);
		}

		/** The source of an entry this program gets in a form of its own, or null. */
		private @Nullable String ownSource(String key) {
			if (LispNames.PRINTED_TYPE_NAME_INTERNAL.equals(key)) {
				return this.typeName;
			}
			if (LispNames.PRINT_CASED_INSTANCE_INTERNAL.equals(key) && this.slotKeys != LispLayout.Keys.TEXT) {
				return BARRED_SLOT_INSTANCE_SOURCES.get(this.slotKeys);
			}
			if (this.expandsPlaces && LispNames.GET_SETF_EXPANSION.equals(key)) {
				return WRITTEN_EXPANSION_SOURCE;
			}
			if (!this.copiesRandomStates && LispNames.MAKE_RANDOM_STATE.equals(key)) {
				return FRESH_RANDOM_STATE_SOURCE;
			}
			if (this.builds && LispNames.RD_SHARP.equals(key)) {
				return BUILDING_SHARP_SOURCE;
			}
			if (this.builds && LispNames.RD_LIST.equals(key)) {
				return rewritten(key, String.valueOf((this.templates ? TEMPLATE_SOURCES : SOURCES).get(key)),
						"(or (digit-char-p %rd-d) (char= %rd-d #\\.))",
						"(or (digit-char-p %rd-d) (char= %rd-d #\\.) (char-equal %rd-d #\\p))");
			}
			if (this.builds && LispNames.READ_GUARDED_INTERNAL.equals(key)) {
				return guardedRead("%read-guarded", false, this.templates, true);
			}
			if (this.builds && LispNames.RD_EVALUATE_INTERNAL.equals(key)) {
				return guardedRead("%rd-evaluate", true, this.templates, true);
			}
			if (this.templates && TEMPLATE_SOURCES.containsKey(key)) {
				return TEMPLATE_SOURCES.get(key);
			}
			String source = this.writesMacros
					? (this.expandsAtRunTime ? EXPANSION_WRITES_SOURCES.getOrDefault(key, MACRO_WRITES_SOURCES.get(key))
							: MACRO_WRITES_SOURCES.get(key))
					: null;
			if (source == null && this.expandsAtRunTime) {
				source = EXPANSION_SOURCES.get(key);
			}
			if (source == null && this.writesCompilerMacros) {
				source = COMPILER_MACRO_WRITES_SOURCES.get(key);
			}
			if (source == null && LOGICAL_SOURCES.containsKey(key) && (this.logicalPathnames || this.wildPathnames
					&& (LispNames.PROBE_FILE.equals(key) || LispNames.ENSURE_DIRECTORIES_EXIST.equals(key)))) {
				source = LOGICAL_SOURCES.get(key);
			}
			if (source == null && this.wide.contains(key)) {
				source = VALUES_SOURCES.get(key);
			}
			if (source == null && !this.makesPackages) {
				source = FROZEN_PACKAGE_SOURCES.get(key);
			}
			if (this.checksPathnameKeywords && LispNames.MAKE_PATHNAME.equals(key)) {
				source = String.valueOf(source == null ? SOURCES.get(key) : source)
					.replace(LispNames.LAMBDA_ALLOW_OTHER_KEYS.toLowerCase(java.util.Locale.ROOT), "");
			}
			if ((this.namesSavedSlots || this.runsSavingForms) && LispNames.MAKE_LOAD_FORM_SAVING_SLOTS.equals(key)) {
				source = savingSlotsSource(String.valueOf(source == null ? SOURCES.get(key) : source),
						this.namesSavedSlots, this.runsSavingForms);
			}
			if (this.mergesPaths && MERGING_FILE_OPERATORS.contains(key)) {
				source = mergingSource(key, String.valueOf(source == null ? SOURCES.get(key) : source));
			}
			return source;
		}

		List<LispVal> formsFor(String name) {
			String source = ownSource(member(name));
			return source == null ? LispPreludeLibrary.formsFor(name, this.readtables) : FORMS.computeIfAbsent(source,
					text -> List.copyOf(LispReader.readAllFromString(text, Features.INTERPRETER)));
		}

		java.util.Set<String> memberNames(String name) {
			String source = ownSource(member(name));
			return source == null ? entryMemberNames(name, this.readtables)
					: MEMBER_NAMES.computeIfAbsent(source, text -> symbolNames(formsFor(name), false));
		}

	}

	/** The file operators defined here, {@code directory}'s merge being its own. */
	private static final java.util.Set<String> MERGING_FILE_OPERATORS = java.util.Set.of(LispNames.PROBE_FILE,
			LispNames.TRUENAME, LispNames.DELETE_FILE, LispNames.RENAME_FILE, LispNames.ENSURE_DIRECTORIES_EXIST);

	/**
	 * A file operator that acts on its first argument merged with
	 * {@code *default-pathname-defaults*} ({@link LispNames#DEFAULTED_PATH_INTERNAL}):
	 * {@code (defun NAME (P ...) (let ((P (%defaulted-path P))
	 * (*default-pathname-defaults* #P"")) BODY))}, so that what BODY calls merges nothing
	 * a second time and an error carries the merged path, as SBCL's does.
	 * {@code ensure-directories-exist} answers the path as given and reports it so.
	 */
	private static String mergingSource(String key, String source) {
		int open = source.indexOf('(', source.indexOf('(') + 1);
		int close = source.indexOf(')', open);
		String path = source.substring(open + 1, close).split(" ")[0];
		if (LispNames.ENSURE_DIRECTORIES_EXIST.equals(key)) {
			String read = "namestring " + path + ")";
			if (!source.contains(read)) {
				throw new IllegalStateException(key + " lost the path it reads: " + read);
			}
			return source.replace(read, "namestring (%defaulted-path " + path + "))");
		}
		return source.substring(0, close + 1) + "\n  (let ((" + path + " (%defaulted-path " + path
				+ ")) (*default-pathname-defaults* #P\"\"))" + source.substring(close + 1, source.lastIndexOf(')'))
				+ "))";
	}

	/**
	 * {@code make-random-state} for a program whose every mention of it is a
	 * {@code (make-random-state t)}: no {@code *random-state*} to copy, which a
	 * {@code random} without a state would then draw from.
	 */
	private static final String FRESH_RANDOM_STATE_SOURCE = """
			(defun make-random-state (&optional state)
			  (declare (ignore state))
			  (%obj-new '%RANDOM-STATE nil))
			""";

	private static boolean makesCopiesOfRandomStates(Spellings spelled) {
		// A form or a name made at run time calls it as it likes.
		return spelled.spells(LispNames.MAKE_RANDOM_STATE) && (spelled.spellsAny(READS)
				|| spelled.spellsAny(LispNames.EVAL, LispNames.COMPILE, LispNames.LOAD, LispNames.INTERN,
						LispNames.FIND_SYMBOL)
				|| spelled.walkedAny("random-state-copies",
						forms -> anyCall(forms,
								(call, head) -> matches(head.name(), LispNames.MAKE_RANDOM_STATE, spelled.canonical)
										? !(call.cdr() instanceof LispCons state && state.car() instanceof LispTrue
												&& state.cdr() instanceof LispNil)
										: namesFunction(call, head, LispNames.MAKE_RANDOM_STATE, spelled.canonical)),
						LispNames.MAKE_RANDOM_STATE));
	}

	/**
	 * {@code make-load-form-saving-slots} for a program that names the slots to save,
	 * every other of which stays unbound (a structure's too, as in SBCL), and for one
	 * whose {@code eval} is to run the answer: it copies the object ({@code
	 * eval-macros.lisp}).
	 */
	private static String savingSlotsSource(String source, boolean named, boolean evaluated) {
		String parameter = "&key slot-names environment)";
		String ignored = "(declare (ignore slot-names environment))";
		String values = "(%obj-slots object)";
		if (!source.contains(parameter) || !source.contains(ignored) || !source.contains(values)) {
			throw new IllegalStateException("make-load-form-saving-slots lost what its variants change");
		}
		String declared = named ? "(declare (ignore environment))" : ignored;
		String out = source.replace(ignored, evaluated ? declared + " (%eval-saved-layout object)" : declared);
		return !named ? out
				: out.replace(parameter, "&key (slot-names nil %mlfss-named) environment)").replace(values, """
						(if %mlfss-named
						    (let ((%mlfss-kept (mapcar (lambda (%mlfss-n) (%obj-slot-index object %mlfss-n))
						                               slot-names))
						          (%mlfss-i -1))
						      (mapcar (lambda (%mlfss-s)
						                (setq %mlfss-i (+ %mlfss-i 1))
						                (if (member %mlfss-i %mlfss-kept) %mlfss-s (%obj-new '|%class-%UNBOUND%|)))
						              (%obj-slots object)))
						    (%obj-slots object))
						""");
	}

	/**
	 * The {@code %pc-instance} that prints the symbol keys {@code %obj-print-frame}
	 * answers a program with barred slot names: a keyword as {@code prin1} does, colon
	 * and all, a name behind a colon as the walk writes the type's.
	 */
	private static String barredSlotInstanceSource(LispLayout.Keys keys) {
		String source = String.valueOf(SOURCES.get(LispNames.PRINT_CASED_INSTANCE_INTERNAL));
		String colon = "(%pc-put \" :\" %pc-s)";
		String text = "(%pc-put (%pc-fold (car %pc-key)) %pc-s)";
		if (!source.contains(colon) || !source.contains(text)) {
			throw new IllegalStateException("%pc-instance lost its slot key: " + colon + " " + text);
		}
		String keyword = "(%pc-put \" \" %pc-s) (%pc-put (%pc-fold (%prin1-to-string (car %pc-key))) %pc-s)";
		String name = colon + " (%pc-walk (car %pc-key) %pc-esc %pc-s %pc-sub %pc-subd %pc-subl)";
		return source.replace(colon, "").replace(text, switch (keys) {
			case TEXT -> colon + " " + text;
			case KEYWORD -> keyword;
			case NAME -> name;
			case BOTH -> "(if (keywordp (car %pc-key)) (progn " + keyword + ") (progn " + name + "))";
		});
	}

	/**
	 * {@code (defun name lambda-list form... last)} as {@code (defun name lambda-list
	 * form... (if (%rt-plain-p) last arm))}, without the declarations: the arm names
	 * parameters the standard body ignores.
	 */
	private static LispVal underAPlainReadtable(LispVal defun, LispVal arm) {
		List<LispVal> parts = new ArrayList<>(((LispCons) defun).toList());
		parts.removeIf(part -> part instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DECLARE.equals(head.name()));
		LispVal last = parts.remove(parts.size() - 1);
		parts.add(
				listOf(new LispSymbol(LispNames.IF), listOf(new LispSymbol(LispNames.RT_PLAIN_P_INTERNAL)), last, arm));
		return listOf(parts.toArray(LispVal[]::new));
	}

	private static LispVal listOf(LispVal... items) {
		LispVal list = LispNil.INSTANCE;
		for (int i = items.length - 1; i >= 0; i--) {
			list = new LispCons(items[i], list);
		}
		return list;
	}

	/** The operators that read a datum of any type. */
	private static final String[] READS = { LispNames.READ_FROM_STRING, LispNames.READ,
			LispNames.READ_PRESERVING_WHITESPACE, LispNames.READ_DELIMITED_LIST };

	/**
	 * Whether a program can change a readtable and read at run time: it names an operator
	 * that changes one -- {@code readtable-case} only as a place a {@code setf} stores
	 * into, since a program that merely asks the case changes nothing -- and one that
	 * reads. Only there can a read meet a readtable that is not plain, so only there are
	 * the reads spliced in the form that tests it ({@link #formsFor(String, boolean)})
	 * and the readtable reader with them.
	 * @param spelled the names the program's symbols spell
	 * @return whether its reads honor the readtable
	 */
	static boolean honorsReadtables(Spellings spelled) {
		if (!reads(spelled)) {
			return false;
		}
		if (spelled.spellsAny(LispNames.SET_MACRO_CHARACTER, LispNames.MAKE_DISPATCH_MACRO_CHARACTER,
				LispNames.SET_DISPATCH_MACRO_CHARACTER, LispNames.SET_SYNTAX_FROM_CHAR)) {
			return true;
		}
		if (spelled.spells(LispNames.READTABLE_CASE)) {
			for (LispVal form : spelled.program()) {
				if (storesTheReadtableCase(form, spelled.canonical)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Whether a program may read a backquote template when it runs: it evaluates the text
	 * it reads, or it reads and a string literal of it spells the start of one.
	 * @param spelled the names the program's symbols spell
	 * @return whether its reader expands templates
	 */
	static boolean readsTemplates(Spellings spelled) {
		return evaluatesWhatItReads(spelled) || reads(spelled) && spelled.walkedAny("read-from-string-template",
				forms -> forms.stream().anyMatch(form -> anyString(form, LispPreludeLibrary::holdsTemplate)));
	}

	/**
	 * Whether a program may read a {@code #nA} in front of an object that is no list of
	 * lists, or a {@code #P} in front of one that is no string, when it runs: it reads,
	 * and a string literal of it spells one.
	 * @param spelled the names the program's symbols spell
	 * @return whether its reader builds them of any object
	 */
	private static boolean buildsObjects(Spellings spelled) {
		return reads(spelled) && spelled.walkedAny("read-from-string-built",
				forms -> forms.stream().anyMatch(form -> anyString(form, LispPreludeLibrary::holdsBuiltObject)));
	}

	// The rank is one digit: a longer run is a color's (#12a).
	private static boolean holdsBuiltObject(String text) {
		for (int i = text.indexOf('#'); i >= 0 && i + 2 < text.length(); i = text.indexOf('#', i + 1)) {
			char digit = text.charAt(i + 1);
			if (Character.toUpperCase(digit) == 'P' && text.charAt(i + 2) == '#' || digit >= '1' && digit <= '9'
					&& Character.toUpperCase(text.charAt(i + 2)) == 'A' && holdsNoLists(text, i + 3, digit - '0')) {
				return true;
			}
		}
		return false;
	}

	// Whether something but a list stands where a list of lists of the given depth has
	// one: another object, nil among them.
	private static boolean holdsNoLists(String text, int from, int levels) {
		int depth = 0;
		for (int i = from; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '(') {
				depth++;
			}
			else if (c == ')') {
				if (--depth <= 0) {
					return false;
				}
			}
			else if (depth < levels && (depth == 0 || !Character.isWhitespace(c))) {
				return depth > 0 || "\"#' ".indexOf(c) >= 0 || text.regionMatches(true, i, "nil", 0, 3);
			}
		}
		return false;
	}

	/** Whether a program reads when it runs. */
	private static boolean reads(Spellings spelled) {
		return spelled.spellsAny(READS) || loads(spelled);
	}

	/** Whether a {@code load} is left for the program to make when it runs. */
	private static boolean loads(Spellings spelled) {
		return spelled.walkedAny("load",
				forms -> forms.stream().anyMatch(form -> callsOrTakesLoad(form, spelled.canonical)), LispNames.LOAD);
	}

	/**
	 * Whether a program takes Lisp source when it runs, which may hold any syntax though
	 * the program spells none of it: it loads, or it evaluates and reads a stream or a
	 * text it computes.
	 */
	private static boolean evaluatesWhatItReads(Spellings spelled) {
		return loads(spelled) || spelled.walkedAny("eval",
				forms -> forms.stream()
					.anyMatch(form -> !readsADesignator(form) && spells(form, LispNames.EVAL, spelled.canonical)),
				LispNames.EVAL)
				&& (spelled.spellsAny(LispNames.READ, LispNames.READ_PRESERVING_WHITESPACE) || spelled.walkedAny(
						"read-from-string-computed",
						forms -> anyCall(forms.stream().filter(form -> !readsADesignator(form)).toList(),
								(call, head) -> matches(head.name(), LispNames.READ_FROM_STRING, spelled.canonical)
										? !(call.cdr() instanceof LispCons text && text.car() instanceof LispString)
										: namesFunction(call, head, LispNames.READ_FROM_STRING, spelled.canonical)),
						LispNames.READ_FROM_STRING));
	}

	/**
	 * Whether a form defines the UIOP function that takes a function by the text of its
	 * name: the pathname operators reach it, and the text is a designator, no source.
	 */
	private static boolean readsADesignator(LispVal form) {
		return form instanceof LispCons call && call.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name && "UIOP/UTILITY:ENSURE-FUNCTION".equals(name.name());
	}

	// A backquote in front of what a template starts with -- prose quotes `a word' with
	// one -- or at the end of a piece of text.
	private static boolean holdsTemplate(String text) {
		for (int i = text.indexOf('`'); i >= 0; i = text.indexOf('`', i + 1)) {
			if (i + 1 == text.length() || "(#,'`".indexOf(text.charAt(i + 1)) >= 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a {@code setf} or {@code psetf} form anywhere in {@code form} holds
	 * {@code readtable-case} as a place's head, or the form spells the function name
	 * {@code (setf readtable-case)}.
	 */
	private static boolean storesTheReadtableCase(LispVal form, boolean canonical) {
		LispVal cur = form;
		boolean stores = cur instanceof LispCons head && head.car() instanceof LispSymbol op
				&& (matches(op.name(), LispNames.SETF, canonical) || matches(op.name(), LispNames.PSETF, canonical));
		while (cur instanceof LispCons cons) {
			LispVal item = cons.car();
			if (stores && (item instanceof LispSymbol sym && matches(sym.name(), LispNames.READTABLE_CASE, canonical)
					|| item instanceof LispCons place && place.car() instanceof LispSymbol accessor
							&& matches(accessor.name(), LispNames.READTABLE_CASE, canonical))) {
				return true;
			}
			if (storesTheReadtableCase(item, canonical)) {
				return true;
			}
			cur = cons.cdr();
		}
		return false;
	}

	/**
	 * Returns whether {@code name} is the function a prelude entry defines: the entry's
	 * own symbol ({@link #definedName}), not merely one of its member name. A package's
	 * own symbol of that name -- a shadowed {@code cl} name, cl-environments'
	 * {@code macroexpand-1} -- is another function, and loading the entry for it replaced
	 * {@code cl}'s.
	 * @param name a resolved function name
	 * @return true if it is a prelude function
	 */
	public static boolean isPreludeFunction(String name) {
		String key = member(name);
		return SOURCES.containsKey(key) && name.equals(definedName(key));
	}

	/**
	 * The prelude function whose entry defines a class: what the interpreter loads for a
	 * lookup of the class made before a call of the function was resolved.
	 * @param className the class name as spelled
	 * @return the function's name, or null when no entry defines the class
	 */
	static @Nullable String functionDefinedWithClass(String className) {
		// Such a class is internal: a name without the % reads no entry.
		return LispSymbol.memberName(className).startsWith("%")
				? Classes.FUNCTIONS.get(ClosRegistry.normalize(className)) : null;
	}

	/** The classes the entries define, read with the first name asked. */
	private static final class Classes {

		/** Per class, by its normalized name, the function of the entry defining it. */
		private static final Map<String, String> FUNCTIONS = functions();

		private static Map<String, String> functions() {
			Map<String, String> functions = new LinkedHashMap<>();
			SOURCES.forEach((entry, source) -> {
				if (source.contains("(defclass ")) {
					for (LispVal form : formsFor(entry)) {
						if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
								&& LispNames.DEFCLASS.equals(op.name()) && cons.cdr() instanceof LispCons rest
								&& rest.car() instanceof LispSymbol name) {
							functions.put(ClosRegistry.normalize(name.name()), definedName(entry));
						}
					}
				}
			});
			return Map.copyOf(functions);
		}

	}

	/**
	 * The compile-path pre-pass: for each prelude function the program references but
	 * does not define itself, prepends its {@code defun}. A program that uses none is
	 * returned unchanged.
	 *
	 * <p>
	 * Selection runs on a {@link PackageResolver#resolveProgram(List) resolved} copy of
	 * the program, so a reference and a definition are matched as the SYMBOLS they are,
	 * not by member name: {@code alexandria:alist-hash-table} (a real defun in the
	 * alexandria every second quicklisp system pulls in) is a different function from
	 * {@code rontolisp:alist-hash-table}, and neither one shadows the other. Matching by
	 * member name made the alexandria defun suppress the splice, and the program's
	 * {@code rl:alist-hash-table} call then compiled to a call-time "undefined function"
	 * error. When the program does not resolve (a package error is not this pass's to
	 * report -- the backends run the identical resolution first thing) selection falls
	 * back to the member-name matching.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @return the program with the referenced prelude definitions spliced in
	 */
	public static List<LispVal> process(List<LispVal> program) {
		return process(program, Features.INTERPRETER);
	}

	/** A program's forms resolved, or {@code null} where the program does not resolve. */
	private static @Nullable List<LispVal> resolution(List<LispVal> program) {
		try {
			return new PackageResolver().resolveProgram(program);
		}
		catch (LispPackageException ex) {
			return null;
		}
	}

	/**
	 * {@link #process(List)} for a target backend: the feature set is handed to the uiop
	 * splice this pass drives, whose {@code uiop:featurep} answers against the
	 * {@code *features*} of the backend being compiled ({@code UiopLibrary.process}).
	 * Nothing else in the prelude branches on features.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @param features the target backend's feature set
	 * @return the program with the referenced prelude definitions spliced in
	 */
	public static List<LispVal> process(List<LispVal> program, Features features) {
		return process(program, features, null);
	}

	/**
	 * {@link #process(List, Features)}, saying which functions it defined.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @param features the target backend's feature set
	 * @param definedNames takes the name each spliced entry defines, or {@code null}
	 * @return the program with the referenced prelude definitions spliced in
	 */
	public static List<LispVal> process(List<LispVal> program, Features features,
			java.util.@Nullable Set<String> definedNames) {
		// uiop rides this pass. The two libraries are mutually dependent -- a uiop body
		// calls namestring / pathname / directory here, and %call-with-input below calls
		// uiop back -- so they are ONE pass with a fixed order, and every pipeline that
		// splices the prelude needs both. Splicing uiop first is what lets the selection
		// below see the prelude names its bodies reach. The program's resolution is the
		// uiop pass's too, and this pass's where that splices nothing.
		List<LispVal> resolved = resolution(program);
		List<LispVal> spliced = UiopLibrary.process(program, features, resolved);
		if (spliced != program) {
			program = spliced;
			resolved = resolution(program);
		}
		boolean canonical = resolved != null;
		if (resolved == null) {
			resolved = program;
		}
		// A prelude definition may itself call another one (string< and its nine
		// siblings all go through %string-compare), so the selection runs to a fixpoint:
		// a name pulled in for its own sake drags in whatever IT references. The
		// interpreter gets this for free -- it resolves prelude names lazily at call
		// time, one at a time.
		//
		// The program does not change while the fixpoint runs, so what it names, what it
		// defines and what it answers for each entry are computed ONCE: asking each entry
		// as a walk of the whole program, every round, was measured (2026-09-24) at 64%
		// of
		// the front end of a program that loads an ASDF system: hundreds of entries,
		// almost all of them absent, times a program of tens of thousands of conses.
		SymbolCensus census = SymbolCensus.of(resolved);
		List<LispVal> settled = PathnameDefaults.settle(resolved, census, canonical);
		if (settled != resolved) {
			program = canonical ? PathnameDefaults.settle(program, census, true) : settled;
			resolved = settled;
			census = SymbolCensus.of(resolved);
		}
		LiteralTestTables.Sent sent = canonical ? LiteralTestTables.send(program, resolved, census) : null;
		if (sent != null) {
			program = sent.program();
			resolved = sent.resolved();
			census = sent.census();
		}
		java.util.Set<String> programDefines = new java.util.HashSet<>();
		for (LispVal form : resolved) {
			String definedHere = defunName(form);
			if (definedHere != null) {
				programDefines.add(canonical ? definedHere : member(definedHere));
			}
		}
		Map<String, Boolean> usedByProgram = new java.util.HashMap<>();
		Spellings spelled = new Spellings(census, canonical);
		// A program that can change a readtable and read gets its reads in the form
		// that tests the readtable, one that writes macro functions the readers of
		// them that ask what it wrote, and one that can read a function's further
		// values the form that answers them; every other one the forms it always had.
		Variant variant = Variant.of(spelled);
		Map<String, Spellings> pulledSpellings = new java.util.HashMap<>();
		java.util.Set<String> referenced = new java.util.LinkedHashSet<>();
		boolean grew = true;
		while (grew) {
			grew = false;
			for (String name : SOURCES.keySet()) {
				String defined = definedName(name);
				if (referenced.contains(name) || programDefines.contains(canonical ? defined : member(defined))) {
					continue;
				}
				Boolean known = usedByProgram.get(name);
				boolean used;
				if (known != null) {
					used = known;
				}
				else {
					used = spelled.spells(defined) && (!COMMON_WORDS.contains(name) || usedAsFunction(name, spelled))
							|| referencedBySurfaceForm(name, spelled);
					usedByProgram.put(name, used);
				}
				for (String pulled : referenced) {
					// Prelude sources spell each other exactly as they define
					// themselves, so the entry-to-entry edges stay member-matched:
					// they carry no package ambiguity to resolve. An entry that is a
					// Gray stream (the composite streams) brings gray.lisp, spliced
					// after this pass, whose every dispatch helper resolves through
					// %stream-target and whose bounded write-string checks through
					// %check-sequence-bounds: those edges are the protocol, not a
					// spelling.
					used = used || variant.memberNames(pulled).contains(member(name))
							|| (PULLED_SURFACE_ENTRIES.contains(name) && referencedBySurfaceForm(name,
									pulledSpellings.computeIfAbsent(pulled,
											key -> new Spellings(variant.formsFor(key), false))))
							|| ((LispNames.STREAM_TARGET.equals(name)
									|| LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL.equals(name))
									&& GrayStreamsLibrary.usesProtocol(formsFor(pulled)));
				}
				if (used) {
					referenced.add(name);
					grew = true;
				}
			}
		}
		if (referenced.isEmpty()) {
			return program;
		}
		List<LispVal> out = new ArrayList<>();
		java.util.Set<String> methoded = methodedNames(
				census.formsHolding(0, LispNames.DEFMETHOD, LispNames.DEFGENERIC, ":READER", ":ACCESSOR"), canonical);
		// Emit in SOURCES order, not discovery order, so the spliced prefix stays stable.
		for (String name : SOURCES.keySet()) {
			if (referenced.contains(name)) {
				String defined = definedName(name);
				if (methoded.contains(canonical ? defined : member(defined))) {
					out.add(defaultMethodMarker(defined));
				}
				if (definedNames != null) {
					definedNames.add(defined);
				}
				out.addAll(variant.formsFor(name));
			}
		}
		out.addAll(program);
		return out;
	}

	/**
	 * The names the program may define a method on: a {@code defmethod} or
	 * {@code defgeneric} of the name anywhere, or a slot's {@code :reader} or
	 * {@code :accessor} of it, a {@code (setf name)} function's as it is stored. A
	 * prelude function so named is spliced behind a
	 * {@link LispMacroExpander#PRELUDE_DEFUN_MARKER}; a name no method is defined on in
	 * the end loses only the marker.
	 */
	static java.util.Set<String> methodedNames(List<LispVal> program, boolean canonical) {
		java.util.Set<String> names = new java.util.HashSet<>();
		for (LispVal form : program) {
			collectMethodedNames(form, canonical, names);
		}
		return names;
	}

	/**
	 * The {@link LispMacroExpander#PRELUDE_DEFUN_MARKER} of a function spliced behind it.
	 * @param name the function's name
	 * @return the marker
	 */
	static LispVal defaultMethodMarker(String name) {
		return listOf(new LispSymbol(LispMacroExpander.PRELUDE_DEFUN_MARKER),
				listOf(ReaderSymbols.QUOTE, new LispSymbol(name)));
	}

	private static void collectMethodedNames(LispVal form, boolean canonical, java.util.Set<String> names) {
		if (form instanceof LispCons head && head.car() instanceof LispSymbol op
				&& (LispNames.DEFMETHOD.equals(op.unqualifiedName())
						|| LispNames.DEFGENERIC.equals(op.unqualifiedName()))
				&& head.cdr() instanceof LispCons rest) {
			if (rest.car() instanceof LispSymbol name) {
				names.add(canonical ? name.name() : name.unqualifiedName());
			}
			else if (LambdaLists.setfFunctionPlaceName(rest.car()) instanceof LispSymbol place) {
				names.add(LispMacroExpander.setfFunctionName(canonical ? place.name() : place.unqualifiedName()));
			}
		}
		LispVal cur = form;
		while (cur instanceof LispCons cons) {
			boolean accessor = ":ACCESSOR".equals(symbolName(cons.car()));
			if ((accessor || ":READER".equals(symbolName(cons.car()))) && cons.cdr() instanceof LispCons next
					&& next.car() instanceof LispSymbol slot) {
				String name = canonical ? slot.name() : slot.unqualifiedName();
				names.add(name);
				if (accessor) {
					names.add(LispMacroExpander.setfFunctionName(name));
				}
			}
			collectMethodedNames(cons.car(), canonical, names);
			cur = cons.cdr();
		}
	}

	private static @Nullable String symbolName(LispVal value) {
		return value instanceof LispSymbol symbol ? symbol.name() : null;
	}

	/**
	 * The entries whose selection also asks {@link #referencedBySurfaceForm} over each
	 * PULLED entry's forms: the prelude {@code write} binds every printer-control
	 * variable, so a {@code write} user carries the renderer and its leaves; and
	 * {@code rontolisp:plist-hash-table} and its siblings hand their initargs to
	 * {@code #'make-hash-table}, whose wrapper calls {@code %make-hash-table-by-test}.
	 */
	private static final java.util.Set<String> PULLED_SURFACE_ENTRIES = java.util.Set.of(LispNames.PRINT_CASED_INTERNAL,
			LispNames.PRINT_CASE_FOLD_INTERNAL, LispNames.PRINT_RADIXED_INTERNAL, LispNames.DECIMAL_TEXT_INTERNAL,
			LispNames.MAKE_HASH_TABLE_BY_TEST_INTERNAL);

	/** The heads of the sequence types a length can be spelled in. */
	private static final String[] SIZED_TYPE_NAMES = { "VECTOR", "SIMPLE-VECTOR", "ARRAY", "SIMPLE-ARRAY", "STRING",
			"SIMPLE-STRING", "BASE-STRING", "SIMPLE-BASE-STRING", "BIT-VECTOR", "SIMPLE-BIT-VECTOR" };

	/** The names a packed element type is spelled with ({@link ArrayElementTypes}). */
	private static final String[] PACKED_ELEMENT_TYPE_NAMES = packedElementTypeNames();

	private static String[] packedElementTypeNames() {
		java.util.Set<String> names = new java.util.TreeSet<>(ArrayElementTypes.CHARACTER_SPELLINGS);
		for (int code : ArrayElementTypes.specializedCodes()) {
			LispVal type = ArrayElementTypes.valueOf(code);
			LispVal name = type instanceof LispCons compound ? compound.car() : type;
			if (code != ArrayElementTypes.BIT && name instanceof LispSymbol sym) {
				names.add(sym.name());
			}
		}
		return names.toArray(String[]::new);
	}

	/** The heads of the vector types that name an element type. */
	private static final String[] ELEMENT_TYPED_NAMES = { "VECTOR", "ARRAY", "SIMPLE-ARRAY" };

	/**
	 * Whether a type known only at run time can name a packed vector: the program spells
	 * a packed element type, and its data the head of a vector type -- or it asks
	 * {@code type-of} or the reader for one. A program that spells a float type to
	 * convert a number to carries no packed arrays for it.
	 */
	private static boolean namesPackedVectorType(Spellings spelled) {
		return spelled.spellsMember(PACKED_ELEMENT_TYPE_NAMES) && (spelled.walkedAny("vector-type",
				forms -> am.ik.rontolisp.macro.LispMacroExpander.namesInData(forms,
						java.util.Set.of(ELEMENT_TYPED_NAMES)),
				ELEMENT_TYPED_NAMES)
				|| spelled.spellsAny(LispNames.TYPE_OF, LispNames.READ, LispNames.READ_FROM_STRING));
	}

	/** Whether the program can build a vector of a type known only at run time. */
	private static boolean buildsVectorOfComputedType(Spellings spelled) {
		return spelled.walkedAny("vector-of-computed-type",
				am.ik.rontolisp.macro.LispMacroExpander::buildsVectorOfComputedType, LispNames.MAKE_SEQUENCE,
				LispNames.MAP, LispNames.MERGE, LispNames.CONCATENATE, LispNames.COERCE);
	}

	/**
	 * Whether an entry the program never NAMES is nonetheless reached from it.
	 *
	 * <p>
	 * {@code %make-broadcast-stream} is the first such entry:
	 * {@code LispMacroExpander.expandMakeBroadcastStream} produces the call, and that
	 * runs inside the expression compilers -- long after this pass -- and so does the
	 * {@code #'make-broadcast-stream} wrapper, injected by the compilers after it too.
	 * Selection therefore keys on the SURFACE name either answers to, in any position:
	 * every broadcast stream, with components or without and called or taken as a value,
	 * is the Gray stream defined here, and the wrapper calls the entry exactly where it
	 * was spliced ({@code BuiltinFunctionWrappers}).
	 *
	 * <p>
	 * {@code LibraryDefunPruner} consults the same predicate, for the same reason: the
	 * reference the tree-shaker would look for does not exist yet either.
	 * @param entry the prelude entry key
	 * @param spelled the resolved program, whether it resolved (see {@link #matches}) and
	 * the names its symbols spell
	 * @return whether the entry must be spliced
	 */
	static boolean referencedBySurfaceForm(String entry, Spellings spelled) {
		boolean canonical = spelled.canonical;
		// The (setf name) function of a standard accessor: named by that list. Where the
		// program builds such lists, FunctionDesignators.referenceForSplices has written
		// those of the names it holds.
		if (entry.startsWith(ClosRegistry.SETF_FUNCTION_PREFIX)) {
			String accessor = entry.substring(ClosRegistry.SETF_FUNCTION_PREFIX.length());
			// A slot's :accessor is a method on it too, and then the place calls it.
			return spelled.namesSetfFunction(accessor) || LispMacroExpander.isGenericPlace(accessor) && spelled
				.walkedAny("accessor-" + accessor, forms -> methodedNames(forms, canonical).contains(entry), accessor);
		}
		// %trace-on and its siblings: the expansions of trace and untrace call them
		// inside
		// the expression compilers, after this pass, and the definition of a traced name
		// %trace-defined. A call alone: java.lisp has a parameter named trace, and every
		// Java program with it.
		switch (entry) {
			case LispNames.TRACE_ON_INTERNAL, LispNames.TRACE_DEFINED_INTERNAL -> {
				return tracing(spelled, LispNames.TRACE, true);
			}
			case LispNames.TRACE_OFF_INTERNAL -> {
				return tracing(spelled, LispNames.UNTRACE, true);
			}
			case LispNames.TRACE_LIST_INTERNAL -> {
				return tracing(spelled, LispNames.TRACE, false);
			}
			case LispNames.TRACE_OFF_ALL_INTERNAL -> {
				return tracing(spelled, LispNames.UNTRACE, false);
			}
			case LispNames.TRACE_REFUSE_INTERNAL -> {
				return spelled.walkedAny("trace-refuse",
						forms -> anyCall(forms,
								(call, head) -> (matches(head.name(), LispNames.TRACE, canonical)
										|| matches(head.name(), LispNames.UNTRACE, canonical))
										&& LispMacroExpander.tracesNoFunction(call)),
						LispNames.TRACE, LispNames.UNTRACE);
			}
			default -> {
			}
		}
		// %random-in: a call of random with a state is one of it, and where the program
		// can
		// name or copy *random-state*, one without is too. The expression compilers write
		// the call, after this pass.
		if (LispNames.RANDOM_IN_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.RANDOM)
					&& (spelled.spells(LispNames.RANDOM_STATE_VAR) || spelled.spells(LispNames.MAKE_RANDOM_STATE)
							|| spelled.walkedAny("random-in",
									forms -> anyCall(forms,
											(call, head) -> call.properLength() == 3
													&& matches(head.name(), LispNames.RANDOM, canonical)),
									LispNames.RANDOM));
		}
		// %proclaim-check: LispMacroExpander.expandProclaim emits the call, inside the
		// expression compilers, after this pass, for a specifier it cannot read; the
		// wrapper of proclaim as a function value hands it one.
		if (LispNames.PROCLAIM_CHECK_INTERNAL.equals(entry)) {
			return spelled.walkedAny("proclaim-check",
					forms -> anyCall(forms,
							(call, head) -> matches(head.name(), LispNames.PROCLAIM, canonical)
									? !(LispMacroExpander.expandProclaim(call) instanceof LispNil)
									: namesFunction(call, head, LispNames.PROCLAIM, canonical)),
					LispNames.PROCLAIM);
		}
		// macro-function: compile-runtime.lisp, injected after this pass, asks it of the
		// name (compile 'name) hands it.
		if (LispNames.MACRO_FUNCTION.equals(entry)) {
			return spelled.spells(LispNames.COMPILE);
		}
		// %operator-function: the fboundp / symbol-function lowerings call it from inside
		// the expression compilers, after this pass.
		if (LispNames.OPERATOR_FUNCTION_INTERNAL.equals(entry)) {
			return spelled.walkedAny("operator-function", am.ik.rontolisp.compiler.OperatorFunctions::reached,
					LispNames.OPERATOR_FUNCTION_INTERNAL, LispNames.COMPILE, LispNames.FBOUNDP,
					LispNames.SYMBOL_FUNCTION, LispNames.FDEFINITION);
		}
		// %set-macro-function: LispMacroExpander.expandSetf produces the call, inside the
		// expression compilers, in the (setf name) function above too.
		if (LispNames.SET_MACRO_FUNCTION.equals(entry)) {
			return spelled.walkedAny("setf-macro-function",
					am.ik.rontolisp.macro.LispMacroExpander::usesRuntimeSetfMacroFunction, LispNames.MACRO_FUNCTION)
					|| referencedBySurfaceForm(SETF_MACRO_FUNCTION, spelled);
		}
		// %printed-type-name: print-unreadable-object's expansion calls it where :type
		// can be true, inside the expression compilers; the generic-function runtime's
		// print-object methods do too, and that runtime is prepended there.
		if (LispNames.PRINTED_TYPE_NAME_INTERNAL.equals(entry)) {
			return spelled.walkedAny("print-unreadable-object-type",
					am.ik.rontolisp.macro.LispMacroExpander::mayWriteTypeName, LispNames.PRINT_UNREADABLE_OBJECT)
					|| spelled.usesGenericFunctionProtocol();
		}
		// %unbind-macro: the backends hand it the name fmakunbound and
		// %set-symbol-function are given, in a program that can write a macro function.
		if (LispNames.UNBIND_MACRO_INTERNAL.equals(entry)) {
			return spelled.spellsAny(LispNames.FMAKUNBOUND, LispNames.SYMBOL_FUNCTION, LispNames.FDEFINITION,
					LispNames.SET_SYMBOL_FUNCTION_INTERNAL, LispNames.COMPILE)
					&& (spelled.spells(LispNames.SET_MACRO_FUNCTION)
							|| referencedBySurfaceForm(LispNames.SET_MACRO_FUNCTION, spelled));
		}
		if (LispNames.SET_COMPILER_MACRO_FUNCTION.equals(entry)) {
			return spelled.walkedAny("setf-compiler-macro-function",
					am.ik.rontolisp.macro.LispMacroExpander::usesRuntimeSetfCompilerMacroFunction,
					LispNames.COMPILER_MACRO_FUNCTION)
					|| referencedBySurfaceForm(SETF_COMPILER_MACRO_FUNCTION, spelled);
		}
		// write: LispMacroExpander.expandPprintLogicalBlock's atom arm calls it, inside
		// the expression compilers. The arm exists unless the object is spelled as a
		// list. A pprint-pop prints a dotted tail with it and reads *print-length*, whose
		// defvar comes with it.
		if (LispNames.WRITE.equals(entry)) {
			return spelled.walkedAny("pprint-logical-block",
					am.ik.rontolisp.macro.LispMacroExpander::mayPprintLogicalBlockOfAnAtom,
					LispNames.PPRINT_LOGICAL_BLOCK) || spelled.spells(LispNames.PPRINT_POP);
		}
		// format to a string with a fill pointer: compiler.StreamOperandChecks and the
		// #'format wrapper call these where they are in the program, both after this
		// pass. Such a string exists only in a program spelling the keyword that makes
		// one, and only a computed destination or the function value can receive it.
		if (LispNames.FORMAT_DESTINATION_INTERNAL.equals(entry) || LispNames.FORMAT_WRITE_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.FILL_POINTER_KEYWORD) && spelled.walkedAny("format-destination",
					forms -> mayFormatToAComputedDestination(forms, canonical), LispNames.FORMAT);
		}
		// %check-file-stream: compiler.StreamOperandChecks calls it, after this pass.
		if (LispNames.CHECK_FILE_STREAM_INTERNAL.equals(entry)) {
			return spelled.walkedAny("file-length-check", StreamOperandChecks::mayCheckFileLength,
					LispNames.FILE_LENGTH, GrayStreamsLibrary.BROADCAST_FILE_LENGTH_DISPATCH);
		}
		if (LispNames.MAKE_BROADCAST_STREAM_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.MAKE_BROADCAST_STREAM)
					|| spelled.spells(LispNames.BROADCAST_STREAM_STREAMS);
		}
		// %physical-namestring / %logical-pathname-p: the logical-pathname forms
		// (LOGICAL_SOURCES) and the compiled open/load/typep lowerings call them, and a
		// program that spells logical-pathname-translations is the only one that can
		// define a host.
		if (LispNames.PHYSICAL_NAMESTRING_INTERNAL.equals(entry)
				|| LispNames.LOGICAL_PATHNAME_P_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.LOGICAL_PATHNAME_TRANSLATIONS);
		}
		if (LispNames.FILE_PATH_NAMESTRING_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.LOGICAL_PATHNAME_TRANSLATIONS) || mayHaveWildPathname(spelled);
		}
		// %defaulted-path: the compiled open, load and file-write-date hand it their
		// path, inside the expression compilers, where it is in the program.
		if (LispNames.DEFAULTED_PATH_INTERNAL.equals(entry)) {
			return spelled.spellsAny(LispNames.OPEN, LispNames.WITH_OPEN_FILE, LispNames.LOAD,
					LispNames.FILE_WRITE_DATE) && spelled.rebindsPathnameDefaults();
		}
		// %write-to-string-keyed: called only from the #'write-to-string wrapper the
		// compilers inject after this pass, and needed only where that value can be
		// handed a keyword -- which the surface shows as a designator spelling outside
		// the exactly-one-argument positions (mayPassMoreThanOneArgument).
		// %read-from-string-full: the read-from-string call carrying more than the
		// string is rewritten onto it inside the expression compilers
		// (LispMacroExpander.expandReadFromString), and #'read-from-string calls it
		// where its value can be handed more than one argument.
		if (LispNames.READ_FROM_STRING_FULL_INTERNAL.equals(entry)) {
			return spelled.walkedAny("read-from-string-arguments", forms -> {
				for (LispVal form : forms) {
					if (callsWithSeveralArguments(form, LispNames.READ_FROM_STRING, canonical)
							|| mayPassMoreThanOneArgument(form, LispNames.READ_FROM_STRING, canonical)) {
						return true;
					}
				}
				return false;
			}, LispNames.READ_FROM_STRING);
		}
		// %read-line-full: called only from the #'read-line wrapper, and needed only
		// where that value can be handed a true eof-error-p.
		if (LispNames.READ_LINE_FULL_INTERNAL.equals(entry)) {
			return spelled.walkedAny("read-line-eof-error-p", forms -> {
				for (LispVal form : forms) {
					if (mayPassEofErrorP(form, LispNames.READ_LINE, canonical)) {
						return true;
					}
				}
				return false;
			}, LispNames.READ_LINE);
		}
		// %load-source: the load lowering calls it (LispMacroExpander
		// .expandLoadFileErrorSignal), inside the expression compilers.
		if (LispNames.LOAD_SOURCE_INTERNAL.equals(entry)) {
			return loads(spelled);
		}
		// The readtable reader's entries the one-argument read-from-string lowering
		// calls from inside the expression compilers
		// (LispMacroExpander.expandReadFromStringFailure, expandReadFromStringEnd): in a
		// program that can change a readtable and makes such a read.
		if (LispNames.RT_PLAIN_P_INTERNAL.equals(entry) || LispNames.RTR_READ_FROM_STRING.equals(entry)
				|| LispNames.RTR_END_OF.equals(entry)) {
			return spelled.spells(LispNames.READ_FROM_STRING) && honorsReadtables(spelled);
		}
		// %read-suppressed: the compilers test *read-suppress* around a one-argument
		// read-from-string, and call it, where the program names the variable
		// (LispMacroExpander.expandReadFromStringFailure); read and its relatives reach
		// the
		// one-argument call from inside the prelude.
		if (LispNames.READ_SUPPRESSED_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.READ_SUPPRESS_VAR) && spelled.spellsAny(LispNames.READ_FROM_STRING,
					LispNames.READ, LispNames.READ_PRESERVING_WHITESPACE, LispNames.READ_DELIMITED_LIST);
		}
		// %read-guarded: the compilers hand it a one-argument read-from-string's text
		// that holds a feature guard; a program that names *features* or spells a guard
		// in a string literal can read one. read makes that call too, past the guards,
		// which its own scanner resolves.
		// A label is read the same way in a program that spells one in a string literal
		// or names *print-circle* (it can print one to read back), and a #. in one that
		// spells it in a string literal, which %rd-evaluate is selected by. A template is
		// one more (readsTemplates).
		if (LispNames.READ_GUARDED_INTERNAL.equals(entry)) {
			if (!reads(spelled)) {
				return false;
			}
			if (spelled.spells(LispNames.PRINT_CIRCLE_VAR) || readsTemplates(spelled) || buildsObjects(spelled)
					|| spelled.walkedAny("read-from-string-label",
							forms -> forms.stream().anyMatch(form -> spellsLabel(form) || spellsSharpDot(form)))) {
				return true;
			}
			return spelled.spells(LispNames.READ_FROM_STRING)
					&& (spelled.spells(LispNames.FEATURES_VAR) || spelled.walkedAny("read-from-string-guard",
							forms -> forms.stream().anyMatch(LispPreludeLibrary::spellsFeatureGuard)));
		}
		// %rd-evaluate: the evaluator a one-argument read-from-string hands %read-guarded
		// in a program that spells #. in a string literal, to which it brings eval, or
		// that evaluates what it reads.
		if (LispNames.RD_EVALUATE_INTERNAL.equals(entry) || LispNames.RD_EVALUATE_END_INTERNAL.equals(entry)) {
			return reads(spelled) && (evaluatesWhatItReads(spelled) || spelled.walkedAny("read-from-string-sharp-dot",
					forms -> forms.stream().anyMatch(LispPreludeLibrary::spellsSharpDot)));
		}
		if (LispNames.WRITE_TO_STRING_KEYED_INTERNAL.equals(entry)) {
			return spelled.walkedAny("write-to-string-arguments", forms -> {
				for (LispVal form : forms) {
					if (mayPassMoreThanOneArgument(form, LispNames.WRITE_TO_STRING, canonical)) {
						return true;
					}
				}
				return false;
			}, LispNames.WRITE_TO_STRING);
		}
		// The composite-stream entries define a whole cluster -- the constructor, the
		// accessors and the Gray class/methods. A program that names only an ACCESSOR
		// (the stream arrives from elsewhere, a library hands it over) must still splice
		// the cluster, which the constructor-name-based selection would miss -- so key on
		// ANY of the surface names. Same for the interpreter's per-name loading.
		if (LispNames.MAKE_TWO_WAY_STREAM.equals(entry)) {
			return spelled.spellsAny(LispNames.MAKE_TWO_WAY_STREAM, LispNames.TWO_WAY_STREAM_INPUT_STREAM,
					LispNames.TWO_WAY_STREAM_OUTPUT_STREAM);
		}
		if (LispNames.MAKE_ECHO_STREAM.equals(entry)) {
			return spelled.spellsAny(LispNames.MAKE_ECHO_STREAM, LispNames.ECHO_STREAM_INPUT_STREAM,
					LispNames.ECHO_STREAM_OUTPUT_STREAM);
		}
		if (LispNames.MAKE_CONCATENATED_STREAM.equals(entry)) {
			return spelled.spellsAny(LispNames.MAKE_CONCATENATED_STREAM, LispNames.CONCATENATED_STREAM_STREAMS);
		}
		// %make-array-et: the call is produced by
		// LispMacroExpander.lowerRuntimeElementTypeMakeArray inside the expression
		// compilers, after this pass, so selection keys on the SURFACE fact -- a
		// make-array whose :element-type is a runtime designator. A site the helper
		// cannot serve (a fill pointer, adjustability, :initial-contents) is not counted:
		// that one keeps the inline expansion, and a program with only such sites must
		// splice nothing.
		// A sequence operator of a computed result type calls it too -- the
		// #'make-sequence wrapper, %list-as-sequence, a computed coerce -- where that
		// type can name a packed vector.
		if (LispNames.MAKE_ARRAY_ET_INTERNAL.equals(entry)) {
			return spelled.walkedAny("make-array-runtime-element-type",
					forms -> am.ik.rontolisp.macro.LispMacroExpander.callsMakeArrayWithRuntimeElementType(forms, false),
					LispNames.MAKE_ARRAY)
					|| spelled.walkedAny("make-array-keywords", forms -> mayPassKeywordsToMakeArray(forms, canonical),
							LispNames.MAKE_ARRAY)
					|| buildsVectorOfComputedType(spelled) && namesPackedVectorType(spelled);
		}
		// character: a coerce to a type known only at run time calls it, inside the
		// expression compilers. A program that spells the type has it by that name; any
		// other meets the type where a value, the reader or a symbol builder answers one.
		if (LispNames.CHARACTER.equals(entry)) {
			return spelled.walkedAny("computed-coerce", am.ik.rontolisp.macro.LispMacroExpander::coercesToComputedType,
					LispNames.COERCE)
					&& spelled.spellsAny(LispNames.TYPE_OF, LispNames.ARRAY_ELEMENT_TYPE, LispNames.STREAM_ELEMENT_TYPE,
							LispNames.READ, LispNames.READ_FROM_STRING, LispNames.INTERN, LispNames.FIND_SYMBOL);
		}
		// %sized-sequence: the same operators call it, where the program's data can spell
		// a length for that type to have.
		if (LispNames.SIZED_SEQUENCE_INTERNAL.equals(entry)) {
			return buildsVectorOfComputedType(spelled) && spelled.walkedAny("sequence-length",
					am.ik.rontolisp.macro.LispMacroExpander::spellsSequenceLength, SIZED_TYPE_NAMES);
		}
		// %make-hash-table-by-test: the same timing, for a make-hash-table whose :test is
		// computed, or make-hash-table taken as a value (its wrapper passes the :test of
		// its initargs through, injected after this pass too).
		if (LispNames.MAKE_HASH_TABLE_BY_TEST_INTERNAL.equals(entry)) {
			return spelled.walkedAny("hash-table-computed-test",
					am.ik.rontolisp.macro.LispMacroExpander::mayMakeHashTableWithComputedTest,
					LispNames.MAKE_HASH_TABLE);
		}
		if (LispNames.MAKE_ARRAY_ET_FP_INTERNAL.equals(entry)) {
			return spelled.walkedAny("make-array-runtime-element-type-fp",
					forms -> am.ik.rontolisp.macro.LispMacroExpander.callsMakeArrayWithRuntimeElementType(forms, true),
					LispNames.MAKE_ARRAY)
					|| spelled.walkedAny("make-array-keywords", forms -> mayPassKeywordsToMakeArray(forms, canonical),
							LispNames.MAKE_ARRAY);
		}
		// %symbol-in-package: the find-symbol / intern lowerings call it from inside the
		// expression compilers, after this pass; the surface fact is a call spelling a
		// computed package designator. A site synthesized later keeps the inline form.
		if (LispNames.SYMBOL_IN_PACKAGE_INTERNAL.equals(entry)) {
			return spelled.walkedAny("computed-package-designator",
					am.ik.rontolisp.macro.LispMacroExpander::callsWithComputedPackageDesignator, LispNames.FIND_SYMBOL,
					LispNames.INTERN);
		}
		// The run-time function-name helpers: the fdefinition / fboundp / fmakunbound
		// lowerings call them from inside the expression compilers, after this pass,
		// where the surface shows a (setf place) list built at run time can reach the
		// operator.
		if (LispNames.FUNCTION_NAME_INTERNAL.equals(entry)) {
			return functionNameSites(spelled).any();
		}
		if (LispNames.FDEFINITION_INTERNAL.equals(entry)) {
			return functionNameSites(spelled).fdefinition();
		}
		if (LispNames.FMAKUNBOUND_INTERNAL.equals(entry)) {
			return functionNameSites(spelled).fmakunbound();
		}
		// The entry uiop:with-temporary-file's EXPANSION calls. Same timing problem as
		// %make-broadcast-stream: the expansion runs inside the expression compilers,
		// long after this pass, so the reference this selection would look for does not
		// exist yet -- without the rule smart-buffer's disk spill compiled to
		// "%TEMP-FILE-NAME is undefined". UiopLibrary.reachedBySurfaceForm makes the
		// mirror-image decision for the uiop half of the same expansion.
		if (LispNames.TEMP_FILE_NAME.equals(entry)) {
			return spelled.spells(LispNames.UIOP_WITH_TEMPORARY_FILE_QUALIFIED);
		}
		// The entry describe-object's system method calls: the generic and its default
		// are synthesized after this pass, for a program naming the generic or describe.
		if (LispNames.DESCRIBE_OBJECT_DEFAULT_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.DESCRIBE_OBJECT) || spelled.spells(LispNames.DESCRIBE);
		}
		// The entries uiop:with-input's and uiop:with-output's EXPANSIONS call
		// (.kb/uiop.md). Same timing problem: the expansions run inside the
		// expression compilers, long after this pass, so the reference this
		// selection would look for does not exist yet. The uiop halves of the
		// same expansions -- the pathname arms opening through
		// call-with-input-file / call-with-output-file -- are covered by
		// UiopLibrary's mirror-image table.
		if (LispNames.CALL_WITH_INPUT_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.UIOP_WITH_INPUT_QUALIFIED);
		}
		if (LispNames.CALL_WITH_OUTPUT_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.UIOP_WITH_OUTPUT_QUALIFIED);
		}
		// The uiop lowerings expandUiopStubCall performs inside the expression
		// compilers, after this pass: uiop:namestring / uiop:native-namestring become
		// (namestring x), so a program
		// spelling only the uiop name must still splice the CL definition.
		// %stream-target has the same timing problem three times over: the compile-path
		// seams insert the call inside the expression compilers, and gray.lisp's
		// dispatch helpers -- which call it unconditionally -- are spliced by
		// GrayStreamsLibrary AFTER this pass. So the selection keys on the SURFACE
		// facts instead: the program can build an OPEN stream value (every stream
		// consumer then resolves through it), it builds a synonym stream, or it uses
		// the Gray protocol (which is exactly when a dispatch helper can be spliced).
		//
		// This is a best effort, not a guarantee: a stream value can also arrive from a
		// form injected AFTER this pass (the generated condition renderer and the
		// print-object seam both open a string output stream), which nothing here can
		// see. That is why the compile-path seams fall back to the INLINE unwrap when
		// the defun is absent -- see StreamDesignators.throughStreamInline.
		// The element-type registry and the wide-element helpers: every call to them is
		// synthesized by the expression compilers (the open leaf's registration, the
		// read-byte / write-byte / file-length / file-position / stream-element-type
		// lowerings), long after this pass. The wide half keys on a literal wide
		// element type being opened at all; the registry also serves a program that
		// asks stream-element-type and can open a file.
		// A COMPUTED element type takes the same helpers through the run-time classifier
		// where it can be wide (opensComputedWideStream).
		if (LispNames.OPEN_ELEMENT_ENTRY_INTERNAL.equals(entry)
				|| LispNames.FILE_STREAM_RETYPE_INTERNAL.equals(entry)) {
			return spelled.opensComputedWideStream();
		}
		if (LispNames.WIDE_READ_BYTE_INTERNAL.equals(entry) || LispNames.WIDE_WRITE_BYTE_INTERNAL.equals(entry)
				|| LispNames.WIDE_ELEMENTS_INTERNAL.equals(entry)
				|| LispNames.WIDE_POSITION_OCTETS_INTERNAL.equals(entry)) {
			return spelled.opensWideStream() || spelled.opensComputedWideStream();
		}
		if (LispNames.FILE_STREAM_REGISTER_INTERNAL.equals(entry)
				|| LispNames.FILE_STREAM_ELEMENT_TYPE_INTERNAL.equals(entry)
				|| LispNames.FILE_STREAM_FORGET_INTERNAL.equals(entry)) {
			return spelled.opensWideStream() || spelled.opensComputedWideStream()
					|| (spelled.spells(LispNames.STREAM_ELEMENT_TYPE)
							&& (spelled.spells(LispNames.OPEN) || spelled.spells(LispNames.WITH_OPEN_FILE)));
		}
		// %character-stream-p: called from the read-sequence / write-sequence expansions
		// the expression compilers build, and only needed where a string stream VALUE can
		// exist at all -- without one every stream is a bivalent standard stream and the
		// buffer alone decides.
		if (LispNames.CHARACTER_STREAM_P_INTERNAL.equals(entry)) {
			return (spelled.spells(LispNames.READ_SEQUENCE) || spelled.spells(LispNames.WRITE_SEQUENCE)
					|| spelled.spells(LispNames.READ_SEQUENCE_RAW_INTERNAL)
					|| spelled.spells(LispNames.WRITE_SEQUENCE_RAW_INTERNAL))
					&& spelled.walkedAny("stream-values",
							am.ik.rontolisp.macro.LispMacroExpander::mayCreateStreamValues);
		}
		// %check-sequence-bounds: called from every read-sequence / write-sequence
		// expansion the expression compilers build, so it is needed wherever such a
		// call can reach -- a direct call, a raw-alias call, or a first-class
		// reference (whose injected wrapper body re-enters the expansion after this
		// selection; the walk of the names sees the (function name) spelling's symbol).
		// The Gray sequence dispatchers call it too, so a program using the Gray
		// protocol carries it like %stream-target below.
		if (LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.READ_SEQUENCE) || spelled.spells(LispNames.WRITE_SEQUENCE)
					|| spelled.spells(LispNames.READ_SEQUENCE_RAW_INTERNAL)
					|| spelled.spells(LispNames.WRITE_SEQUENCE_RAW_INTERNAL)
					|| spelled.walkedAny("gray-protocol", GrayStreamsLibrary::usesProtocol);
		}
		if (LispNames.STREAM_TARGET.equals(entry)) {
			return spelled.walkedAny("stream-values", am.ik.rontolisp.macro.LispMacroExpander::mayCreateStreamValues)
					|| spelled.spells(LispNames.MAKE_SYNONYM_STREAM)
					|| spelled.walkedAny("gray-protocol", GrayStreamsLibrary::usesProtocol);
		}
		// %print-cased: the printing operators are rewritten onto it inside the
		// expression compilers, after this pass, so the reference this selection would
		// look for does not exist yet either. The surface fact is the program MENTIONING
		// a printer-control variable (or binding one through a write-to-string keyword)
		// -- the same scan that gives the variable its defvar
		// (LispMacroExpander.injectMvSpillGlobal) and flips the compilers' route, so the
		// renderer and the variable it reads are spliced together or not at all. A
		// spliced prelude entry counts as surface too (the fixpoint above asks this for
		// each pulled entry): `write` binds the whole variable set, and the compilers'
		// scan runs over the spliced program, so a write user must carry the renderer.
		if (LispNames.PRINT_CASED_INTERNAL.equals(entry)) {
			// The package gate (.kb/pretty-printer.md) pulls the renderer only when a
			// prin1-style conversion is in reach from the surface: princ never spells
			// a qualifier, so a program that only ever princs has nothing to route.
			return spelled.mentionsPrintControlVariable()
					|| (spelled.printsUnderAPackage() && spelled.walkedAny("reaches-prin1",
							am.ik.rontolisp.macro.LispMacroExpander::reachesPrin1FromTheSurface))
					|| spelled.printsReadably();
		}
		// The readable half of the renderer: the leaves lowered onto it run inside the
		// expression compilers too, and only a program that can bind *print-readably*
		// carries the condition class they signal.
		if (LispNames.PRINT_NOT_READABLE_INTERNAL.equals(entry) || LispNames.PRINT_READABLE_RAW_INTERNAL.equals(entry)
				|| LispNames.PRINT_READABLE_LEAF_INTERNAL.equals(entry)
				|| LispNames.PRINT_READABLE_INSTANCE_INTERNAL.equals(entry)) {
			return spelled.printsReadably();
		}
		// The walk's two heavy leaves (the Unicode case fold; the re-basing) are
		// reached through the %pc-fold / %pc-radixed primitives, which the compile
		// paths lower to the leaf only when the program names a printer-control
		// variable (LispMacroExpander.expandPrintCasedLeaf) -- a program routed for its
		// *package* alone never binds one, and must not pay for them.
		// %decimal-text likewise, from the %decimal-piece / %decimal-princ leaves.
		if (LispNames.PRINT_CASE_FOLD_INTERNAL.equals(entry) || LispNames.PRINT_RADIXED_INTERNAL.equals(entry)
				|| LispNames.DECIMAL_TEXT_INTERNAL.equals(entry)) {
			return spelled.mentionsPrintControlVariable();
		}
		if (LispNames.NAMESTRING_CL.equals(entry)) {
			return spelled.spells(PackageRegistry.qualify(LispNames.UIOP_PKG, LispNames.NAMESTRING))
					|| spellsUiopMember(spelled, LispNames.NATIVE_NAMESTRING);
		}
		// The mutable runtime-package table: the backends' find-package / query /
		// find-symbol / intern / do-symbols lowerings read it whenever the program
		// can create packages at run time, but those lowerings run inside the
		// expression compilers -- long after this pass -- so the reference this
		// selection would look for does not exist yet. The surface fact is the
		// program naming a package-mutating operator.
		if (LispNames.RUNTIME_PACKAGES_INTERNAL.equals(entry) || LispNames.RUNTIME_MEMBER_FIND_INTERNAL.equals(entry)
				|| LispNames.RUNTIME_MEMBER_STATUS_INTERNAL.equals(entry)
				|| LispNames.RUNTIME_MEMBER_INTERN_INTERNAL.equals(entry)) {
			return mutatesPackages(spelled);
		}
		// The printer's question of such a package, from the %symbol-print-prefix /
		// %symbol-print-bare-p lowerings.
		if (LispNames.RUNTIME_PACKAGE_READS_P_INTERNAL.equals(entry)) {
			return mutatesPackages(spelled) && referencedBySurfaceForm(LispNames.PRINT_CASED_INTERNAL, spelled);
		}
		// string<: the list-all-packages / package-used-by-list lowerings sort the
		// runtime tier's names into the baked ones with #'string< whenever the program
		// can create packages at run time -- and the #'list-all-packages wrapper every
		// compiled program carries takes that lowering too. Both run inside the
		// expression compilers, after this pass; make-package and rename-package spell
		// string< themselves, delete-package does not.
		if (LispNames.STRING_LT.equals(entry)) {
			return mutatesPackages(spelled);
		}
		// %runtime-package-op / %runtime-export-op: the export / unexport / import /
		// use-package / unuse-package lowerings route to them when the program can create
		// packages (the shadow / shadowing-import defuns reference the first directly).
		if (LispNames.RUNTIME_PACKAGE_OP_INTERNAL.equals(entry)) {
			return mutatesPackages(spelled)
					&& spelled.spellsAny(LispNames.IMPORT, LispNames.USE_PACKAGE, LispNames.UNUSE_PACKAGE);
		}
		if (LispNames.RUNTIME_EXPORT_OP_INTERNAL.equals(entry)) {
			return mutatesPackages(spelled) && spelled.spellsAny(LispNames.EXPORT, LispNames.UNEXPORT);
		}
		// %require-packages: the same lowerings' check in any other program.
		if (LispNames.REQUIRE_PACKAGES_INTERNAL.equals(entry)) {
			return spelled.spellsAny(RUNTIME_PACKAGE_OPERATORS) && spelled.walkedAny("packages-looked-up",
					am.ik.rontolisp.macro.LispMacroExpander::looksPackagesUp, RUNTIME_PACKAGE_OPERATORS);
		}
		// %require-symbols: the check of what export, unexport and import take.
		if (LispNames.REQUIRE_SYMBOLS_INTERNAL.equals(entry)) {
			return spelled.spellsAny(SYMBOL_TAKING_OPERATORS) && spelled.walkedAny("symbols-checked",
					am.ik.rontolisp.macro.LispMacroExpander::checksSymbols, SYMBOL_TAKING_OPERATORS);
		}
		// %use-package: the use-package lowering of such a program, for a package that
		// may be missing or KEYWORD.
		if (LispNames.USE_PACKAGE_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.USE_PACKAGE) && spelled.walkedAny("using-package-asked",
					am.ik.rontolisp.macro.LispMacroExpander::asksUsingPackage, LispNames.USE_PACKAGE);
		}
		// %no-such-package: the package queries' lowering calls it, from inside the
		// expression compilers.
		if (LispNames.NO_SUCH_PACKAGE_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.PACKAGE_USE_LIST) || spelled.spells(LispNames.PACKAGE_USED_BY_LIST);
		}
		// %package-iterator-entries: the with-package-iterator expansion calls it, and
		// the expansion happens inside the expression compilers, after this pass.
		if (LispNames.PACKAGE_ITERATOR_ENTRIES_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.WITH_PACKAGE_ITERATOR) || spelled.walkedAny("loop-package-symbols-present",
					forms -> am.ik.rontolisp.macro.LispMacroExpander.loopIteratesPackageSymbols(forms, true),
					LispNames.LOOP);
		}
		// %package-symbols-where: the do-all-symbols lowering calls it, from the
		// expression compilers, after this pass. The entries that call it from their
		// bodies pull it by the reference.
		if (LispNames.PACKAGE_SYMBOLS_WHERE_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.DO_ALL_SYMBOLS);
		}
		// The %do-symbols-list universe helper: the do-symbols lowerings call it, from
		// the expression compilers, after this pass -- and so do the find-all-symbols
		// / apropos-list entries below, whose selection runs here but whose bodies
		// the compilers have not expanded yet. Keyed on every surface name that can
		// reach it.
		if (LispNames.DO_SYMBOLS_LIST_INTERNAL.equals(entry)) {
			return spelled.spells(LispNames.DO_SYMBOLS) || spelled.spells(LispNames.DO_EXTERNAL_SYMBOLS)
					|| spelled.spells(LispNames.DO_ALL_SYMBOLS) || spelled.spells(LispNames.FIND_ALL_SYMBOLS)
					|| spelled.spells(LispNames.APROPOS) || spelled.spells(LispNames.APROPOS_LIST)
					|| spelled.spells(LispNames.WITH_PACKAGE_ITERATOR)
					|| spelled.walkedAny("loop-package-symbols",
							forms -> am.ik.rontolisp.macro.LispMacroExpander.loopIteratesPackageSymbols(forms, false),
							LispNames.LOOP);
		}
		return false;
	}

	private static final String[] RUNTIME_PACKAGE_OPERATORS = am.ik.rontolisp.macro.LispMacroExpander.RUNTIME_PACKAGE_OPERATORS
		.toArray(String[]::new);

	private static final String[] SYMBOL_TAKING_OPERATORS = am.ik.rontolisp.macro.LispMacroExpander.SYMBOL_TAKING_OPERATORS
		.toArray(String[]::new);

	/**
	 * The run-time function-name helpers' sites ({@code RuntimeFunctionNames.sites}): a
	 * fact across forms, so made over the whole program.
	 * @param spelled the program and the names its symbols spell
	 * @return the sites
	 */
	private static am.ik.rontolisp.compiler.RuntimeFunctionNames.Sites functionNameSites(Spellings spelled) {
		return spelled.spellsAny(LispNames.FDEFINITION, LispNames.FBOUNDP, LispNames.FMAKUNBOUND, LispNames.COMPILE)
				? spelled.walkedWhole("function-name-sites",
						census -> am.ik.rontolisp.compiler.RuntimeFunctionNames.sites(census.forms()))
				: am.ik.rontolisp.compiler.RuntimeFunctionNames.Sites.NONE;
	}

	/**
	 * Whether the program can ask for a symbol it only read, or whether a package has a
	 * symbol at all: it walks more than a package's externals, spells {@code find-symbol}
	 * (uiop's {@code find-symbol*} is a call of it), or reads the status of an
	 * {@code intern}. Asked of the program as read, before any splice
	 * ({@code UserMacroExpander}).
	 * @param program the top-level forms
	 * @return whether the names the program read must reach the compilers
	 */
	static boolean asksWhatWasRead(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		return census.holdsMember(LispNames.DO_SYMBOLS, LispNames.DO_ALL_SYMBOLS, LispNames.FIND_ALL_SYMBOLS,
				LispNames.APROPOS, LispNames.APROPOS_LIST, LispNames.WITH_PACKAGE_ITERATOR, "PACKAGE-DEFINITION-FORM",
				LispNames.FIND_SYMBOL, "FIND-SYMBOL*")
				|| am.ik.rontolisp.macro.LispMacroExpander
					.loopIteratesPackageSymbols(census.formsHolding(0, LispNames.LOOP), false)
				|| census.formsHolding(0, LispNames.INTERN)
					.stream()
					.anyMatch(am.ik.rontolisp.macro.LispMacroExpander::readsInternStatus);
	}

	/**
	 * Whether the program names a runtime package-mutating operator ({@code make-package}
	 * / {@code delete-package} / {@code rename-package}) -- the surface fact behind the
	 * {@code %runtime-packages%} table and the member-table helpers the backends'
	 * lowerings call when the program can create packages at run time.
	 */
	private static boolean mutatesPackages(Spellings spelled) {
		return spelled.spellsAny(LispNames.MAKE_PACKAGE, LispNames.DELETE_PACKAGE, LispNames.RENAME_PACKAGE,
				LispNames.DEFPACKAGE_RUN_INTERNAL);
	}

	/**
	 * Whether the program names a uiop member, in either the {@code uiop:} spelling or
	 * the home sub-package's ({@code UiopExports}) -- this pass runs on a resolved copy,
	 * where the home spelling is the one that survives, but falls back to the written
	 * spelling when resolution failed.
	 */
	private static boolean spellsUiopMember(Spellings spelled, String member) {
		return spelled.spells(PackageRegistry.qualify(LispNames.UIOP_PKG, member))
				|| spelled.spells(UiopExports.qualified(member));
	}

	private static boolean callsWithArguments(List<LispVal> program, String name, boolean canonical) {
		for (LispVal form : program) {
			if (callsWithArguments(form, name, canonical)) {
				return true;
			}
		}
		return false;
	}

	private static boolean callsWithArguments(LispVal form, String name, boolean canonical) {
		while (form instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head && matches(head.name(), name, canonical)
					&& cons.cdr() instanceof LispCons) {
				return true;
			}
			if (callsWithArguments(cons.car(), name, canonical)) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	/** Whether a string literal anywhere in the form holds {@code #+} or {@code #-}. */
	private static boolean spellsFeatureGuard(LispVal form) {
		if (form instanceof LispString text) {
			return text.value().contains("#+") || text.value().contains("#-");
		}
		while (form instanceof LispCons cons) {
			if (spellsFeatureGuard(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return form instanceof LispString && spellsFeatureGuard(form);
	}

	/**
	 * Whether a string literal in the form spells a reader label, {@code #n=} or
	 * {@code #n#}.
	 */
	private static boolean spellsLabel(LispVal form) {
		return anyString(form, LispPreludeLibrary::holdsLabel);
	}

	/** Whether a string literal in the form spells {@code #.}. */
	private static boolean spellsSharpDot(LispVal form) {
		return anyString(form, text -> text.contains("#."));
	}

	private static boolean holdsLabel(String text) {
		for (int i = text.indexOf('#'); i >= 0; i = text.indexOf('#', i + 1)) {
			int j = i + 1;
			while (j < text.length() && Character.isDigit(text.charAt(j))) {
				j++;
			}
			if (j > i + 1 && j < text.length() && (text.charAt(j) == '=' || text.charAt(j) == '#')) {
				return true;
			}
		}
		return false;
	}

	private static boolean anyString(LispVal form, java.util.function.Predicate<String> test) {
		while (form instanceof LispCons cons) {
			if (anyString(cons.car(), test)) {
				return true;
			}
			form = cons.cdr();
		}
		return form instanceof LispString text && test.test(text.value());
	}

	/** {@code %printed-type-name} of a value that is an instance. */
	private static final String INSTANCE_TYPE_NAME_SOURCE = """
			(defun %printed-type-name (object)
			  (%pc-type-name (%obj-type object) *print-escape*))
			""";

	/** {@code %printed-type-name} of any value, an array included. */
	private static final String ANY_TYPE_NAME_SOURCE = """
			(defun %printed-type-name (object)
			  (%pc-type-name (type-of object) *print-escape*))
			""";

	/**
	 * The source of {@code %printed-type-name} for a program, by the values whose type it
	 * may write: instances alone, any value, or any value where it may come to hold an
	 * array ({@link #mayHoldAnArray}). {@code type-of} builds an array's type, and its
	 * arms are 1.4 KB of a {@code --optimize=size} module, 8 KB of one that evaluates
	 * quoted forms.
	 */
	private static String printedTypeNameSource(Spellings spelled) {
		if (!spelled.spells("%EVAL-PRINT-UNREADABLE") && !spelled.walkedAny("print-unreadable-object-any-type",
				am.ik.rontolisp.macro.LispMacroExpander::mayWriteTypeNameOfAnyObject,
				LispNames.PRINT_UNREADABLE_OBJECT)) {
			return INSTANCE_TYPE_NAME_SOURCE;
		}
		return mayHoldAnArray(spelled) ? ANY_TYPE_NAME_SOURCE
				: SOURCES.getOrDefault(LispNames.PRINTED_TYPE_NAME_INTERNAL, "");
	}

	/** The array types but the strings', which a sequence function builds a result of. */
	private static final String[] ARRAY_TYPE_NAMES = { "SIMPLE-VECTOR", "ARRAY", "SIMPLE-ARRAY", "BIT-VECTOR",
			"SIMPLE-BIT-VECTOR" };

	/**
	 * Whether a program reads, or names an array type, an array operator, or a function
	 * outside {@code cl} that answers an array: one whose definition here names an array
	 * operator, or {@code rontolisp:stream-read}, whose chunks are octets. An array a
	 * host hands to any other program is not seen.
	 */
	private static boolean mayHoldAnArray(Spellings spelled) {
		return spelled.spellsAny(READS) || spelled.spellsAny(ARRAY_TYPE_NAMES)
				|| spelled.spellsMember(LispNames.STREAM_READ)
				|| am.ik.rontolisp.macro.LispMacroExpander.programUsesGeneralArrayOp(spelled.program())
				|| SOURCES.keySet()
					.stream()
					.anyMatch(name -> definedName(name).indexOf(':') > 0 && spelled.spells(definedName(name))
							&& am.ik.rontolisp.macro.LispMacroExpander.programUsesGeneralArrayOp(formsFor(name)));
	}

	/**
	 * Whether a program can hand a file operator a wild pathname: a program that calls an
	 * operator refusing wild names, spells the {@code :wild} / {@code :wild-inferiors}
	 * component or names wild-pathname-p, or holds a string or pathname literal carrying
	 * {@code *} or {@code ?}. Only such programs get the refusing forms of probe-file and
	 * ensure-directories-exist; every other keeps its bytes.
	 */
	private static boolean mayHaveWildPathname(Spellings spelled) {
		if (!spelled.spellsAny(LispNames.PROBE_FILE, LispNames.ENSURE_DIRECTORIES_EXIST, LispNames.FILE_WRITE_DATE)) {
			return false;
		}
		if (spelled.spells(":WILD") || spelled.spells(":WILD-INFERIORS") || spelled.spells(LispNames.WILD_PATHNAME_P)) {
			return true;
		}
		return spelled.walkedAny("wild-literal-path", forms -> {
			for (LispVal form : forms) {
				if (callsFileOpWithWildLiteral(form)) {
					return true;
				}
			}
			return false;
		}, LispNames.PROBE_FILE, LispNames.ENSURE_DIRECTORIES_EXIST, LispNames.FILE_WRITE_DATE);
	}

	private static boolean callsFileOpWithWildLiteral(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (cons.car() instanceof LispSymbol head && cons.cdr() instanceof LispCons args) {
			String name = head.unqualifiedName();
			if ((LispNames.PROBE_FILE.equals(name) || LispNames.ENSURE_DIRECTORIES_EXIST.equals(name)
					|| LispNames.FILE_WRITE_DATE.equals(name)) && holdsWildLiteral(args.car())) {
				return true;
			}
		}
		for (LispVal e = cons; e instanceof LispCons cell; e = cell.cdr()) {
			if (callsFileOpWithWildLiteral(cell.car())) {
				return true;
			}
		}
		return false;
	}

	private static boolean holdsWildLiteral(LispVal form) {
		if (form instanceof LispString text) {
			return text.value().indexOf('*') >= 0 || text.value().indexOf('?') >= 0;
		}
		if (form instanceof LispInstance inst && inst.layout().kind() == LispLayout.Kind.PATHNAME
				&& inst.slot(0) instanceof LispString ns) {
			return ns.value().indexOf('*') >= 0 || ns.value().indexOf('?') >= 0;
		}
		if (form instanceof LispCons cons) {
			for (LispVal e = cons; e instanceof LispCons cell; e = cell.cdr()) {
				if (holdsWildLiteral(cell.car())) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean tellsTheWideForm(String name, Spellings spelled) {
		if (LispNames.CHECK_FILE_STREAM_INTERNAL.equals(name)) {
			return spelled.spells(LispNames.FILE_LENGTH) && spelled.spellsAny(MAKES_NO_FILE_STREAM);
		}
		if (!spelled.spells(name)) {
			return false;
		}
		if (LispNames.INTERACTIVE_STREAM_P.equals(name)) {
			return spelled.spells(TerminalDesignators.HELPER);
		}
		if (LispNames.MAKE_PATHNAME.equals(name)) {
			return spelled.spells(":CASE");
		}
		boolean component = PATHNAME_COMPONENT_READERS.contains(name);
		boolean read = !component && spelled.spellsAny(LispNames.MULTIPLE_VALUE_BIND, LispNames.MULTIPLE_VALUE_LIST,
				LispNames.MULTIPLE_VALUE_CALL, LispNames.MULTIPLE_VALUE_SETQ, LispNames.NTH_VALUE, LispNames.VALUES,
				":NO-ERROR");
		boolean keyword = component || LispNames.ENSURE_DIRECTORIES_EXIST.equals(name);
		return spelled.walkedAny("wide-" + name, forms -> {
			for (LispVal form : forms) {
				if (read && standsForSeveralValues(form, name, spelled.canonical, false)
						|| keyword && (callsWithSeveralArguments(form, name, spelled.canonical)
								|| mayPassMoreThanOneArgument(form, name, spelled.canonical))) {
					return true;
				}
			}
			return false;
		}, name);
	}

	/** The keywords of {@code make-pathname} (CLHS). */
	private static final java.util.Set<String> PATHNAME_KEYWORDS = java.util.Set.of(":HOST", ":DEVICE", ":DIRECTORY",
			":NAME", ":TYPE", ":VERSION", ":DEFAULTS", ":CASE");

	/**
	 * Whether a compiled program may hand {@code make-pathname} a keyword tail that has
	 * to be judged when the call runs: the name stands anywhere but at the head of a call
	 * that spells every keyword, each one of the operator's and with a value.
	 */
	private static boolean mayMisspellPathnameKeywords(Spellings spelled) {
		return spelled.walkedAny("make-pathname-keywords", forms -> {
			for (LispVal form : forms) {
				if (mayMisspellPathnameKeywords(form, spelled.canonical)) {
					return true;
				}
			}
			return false;
		}, LispNames.MAKE_PATHNAME);
	}

	private static boolean mayMisspellPathnameKeywords(LispVal form, boolean canonical) {
		LispVal rest = form;
		if (form instanceof LispCons call && call.car() instanceof LispSymbol head
				&& matches(head.name(), LispNames.MAKE_PATHNAME, canonical)) {
			rest = call.cdr();
			for (LispVal tail = rest; !(tail instanceof LispNil);) {
				if (!(tail instanceof LispCons pair && pair.car() instanceof LispSymbol keyword
						&& PATHNAME_KEYWORDS.contains(keyword.name()) && pair.cdr() instanceof LispCons value)) {
					return true;
				}
				tail = value.cdr();
			}
		}
		for (; rest instanceof LispCons cell; rest = cell.cdr()) {
			if (mayMisspellPathnameKeywords(cell.car(), canonical)) {
				return true;
			}
		}
		return rest instanceof LispSymbol symbol && matches(symbol.name(), LispNames.MAKE_PATHNAME, canonical);
	}

	/**
	 * Whether a call of {@code name} in the form stands where its further values can be
	 * read, or the name is passed as a designator to anything but a mapping function:
	 * read off the operators around it, and yes under an operator not known here.
	 * @param form the form
	 * @param name the function
	 * @param canonical whether the program resolved
	 * @param read whether the values of {@code form} itself can be read
	 */
	private static boolean standsForSeveralValues(LispVal form, String name, boolean canonical, boolean read) {
		if (form instanceof LispSymbol symbol) {
			return matches(symbol.name(), name, canonical);
		}
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		// Data, or the call of a lambda form.
		if (!cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return elementStandsForSeveralValues(cons, name, canonical, true, true);
		}
		List<LispVal> parts = cons.toList();
		String op = head.name();
		boolean itself = matches(op, name, canonical);
		if (itself && read) {
			return true;
		}
		int mapped = LispNames.FUNCALL.equals(op) ? -1 : oneArgumentDesignatorIndex(op, parts.size(), canonical);
		for (int i = 1; i < parts.size(); i++) {
			LispVal part = parts.get(i);
			boolean last = i == parts.size() - 1;
			boolean stands = switch (op) {
				// The last form answers for these, the others for nobody.
				case LispNames.PROGN, LispNames.LOCALLY, LispNames.EVAL_WHEN, LispNames.BLOCK, LispNames.WHEN,
						LispNames.UNLESS, LispNames.AND, LispNames.OR, LispNames.IGNORE_ERRORS, LispNames.WITH_SLOTS,
						LispNames.WITH_ACCESSORS ->
					standsForSeveralValues(part, name, canonical, last && read);
				case LispNames.WITH_OPEN_FILE ->
					i == 1 ? elementStandsForSeveralValues(part, name, canonical, false, false)
							: standsForSeveralValues(part, name, canonical, last && read);
				case LispNames.LET, LispNames.LET_STAR, LispNames.FLET, LispNames.LABELS ->
					i == 1 ? bindingStandsForSeveralValues(op, part, name, canonical)
							: standsForSeveralValues(part, name, canonical, last && read);
				// The last form answers whoever calls the function.
				case LispNames.DEFUN, LispNames.DEFMETHOD, LispNames.LAMBDA ->
					standsForSeveralValues(part, name, canonical, last);
				case LispNames.IF -> standsForSeveralValues(part, name, canonical, i > 1 && read);
				case LispNames.UNWIND_PROTECT -> standsForSeveralValues(part, name, canonical, i == 1 && read);
				case LispNames.COND -> elementStandsForSeveralValues(part, name, canonical, false, read);
				case LispNames.CASE, LispNames.ECASE, LispNames.CCASE, LispNames.TYPECASE, LispNames.ETYPECASE,
						LispNames.CTYPECASE ->
					i == 1 ? standsForSeveralValues(part, name, canonical, false)
							: elementStandsForSeveralValues(part, name, canonical, false, read);
				// A :no-error clause reads the values of the form.
				case LispNames.HANDLER_CASE -> i == 1
						? standsForSeveralValues(part, name, canonical, read || parts.stream()
							.anyMatch(clause -> clause instanceof LispCons entry
									&& entry.car() instanceof LispSymbol type && ":NO-ERROR".equals(type.name())))
						: elementStandsForSeveralValues(part, name, canonical, false, read);
				case LispNames.MULTIPLE_VALUE_BIND, LispNames.DESTRUCTURING_BIND ->
					standsForSeveralValues(part, name, canonical, i == 2 || last && read);
				// The body answers nobody; the result form stands in the list ahead of
				// it.
				case LispNames.DOLIST, LispNames.DOTIMES ->
					i == 1 ? elementStandsForSeveralValues(part, name, canonical, false, read)
							: standsForSeveralValues(part, name, canonical, false);
				case LispNames.LOOP -> standsForSeveralValues(part, name, canonical,
						parts.get(i - 1) instanceof LispSymbol keyword && "RETURN".equals(keyword.unqualifiedName()));
				// One value is stored, or handed on.
				case LispNames.SETQ, LispNames.DEFVAR, LispNames.DEFPARAMETER, LispNames.DEFCONSTANT, LispNames.PROG1 ->
					standsForSeveralValues(part, name, canonical, false);
				default ->
					!(i == mapped && part instanceof LispCons function && isDesignatorOf(function, name, canonical))
							&& standsForSeveralValues(part, name, canonical,
									!itself && !PackageRegistry.isClFunctionName(op));
			};
			if (stands) {
				return true;
			}
		}
		return false;
	}

	/**
	 * {@link #standsForSeveralValues} of the elements of a list that is no call: a clause
	 * of a conditional, what a {@code dolist} or {@code with-open-file} names ahead of
	 * its body, data.
	 * @param others whether the values of the elements but the last can be read
	 * @param last whether those of the last can
	 */
	private static boolean elementStandsForSeveralValues(LispVal list, String name, boolean canonical, boolean others,
			boolean last) {
		LispVal rest = list;
		for (; rest instanceof LispCons cell; rest = cell.cdr()) {
			if (standsForSeveralValues(cell.car(), name, canonical, cell.cdr() instanceof LispCons ? others : last)) {
				return true;
			}
		}
		return standsForSeveralValues(rest, name, canonical, last);
	}

	/**
	 * {@link #standsForSeveralValues} of the binding list of a {@code let}, whose initial
	 * values are single, or of the definitions of a {@code flet} or {@code labels}.
	 */
	private static boolean bindingStandsForSeveralValues(String op, LispVal bindings, String name, boolean canonical) {
		boolean functions = LispNames.FLET.equals(op) || LispNames.LABELS.equals(op);
		for (LispVal cur = bindings; cur instanceof LispCons cell; cur = cell.cdr()) {
			if (cell.car() instanceof LispCons binding && binding.cdr() instanceof LispCons rest
					&& standsForSeveralValues(
							functions ? new LispCons(new LispSymbol(LispNames.LAMBDA), rest) : rest.car(), name,
							canonical, false)) {
				return true;
			}
		}
		return false;
	}

	/** Whether the form calls {@code name} with more than one argument anywhere. */
	private static boolean callsWithSeveralArguments(LispVal form, String name, boolean canonical) {
		while (form instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head && matches(head.name(), name, canonical)
					&& cons.cdr() instanceof LispCons first && first.cdr() instanceof LispCons) {
				return true;
			}
			if (callsWithSeveralArguments(cons.car(), name, canonical)) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	/**
	 * The name an entry's own {@code defun} defines, cached per entry.
	 */
	/**
	 * The name an entry's own {@code defun} defines, in the program's canonical spelling
	 * ({@code UIOP:DELETE-FILE-IF-EXISTS} for the {@code DELETE-FILE-IF-EXISTS} key).
	 * {@link LibraryDefunPruner} roots the synthesized-call entries by it.
	 * @param key the entry key
	 * @return the defined name
	 */
	static String definedName(String key) {
		return DEFINED_NAMES.computeIfAbsent(key, k -> {
			for (LispVal form : SOURCES.containsKey(k) ? formsFor(k) : List.<LispVal>of()) {
				String name = defunName(form);
				if (name != null && k.equals(member(name))) {
					return name;
				}
			}
			// A definition another entry holds beside its own (%unbind-macro).
			return k;
		});
	}

	@Nullable static String defunName(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& (LispNames.DEFUN.equals(op.unqualifiedName()) || LispNames.ASYNC_DEFUN.equals(op.unqualifiedName()))
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol defName) {
			return defName.name();
		}
		return null;
	}

	/** Per entry, the member names of every symbol its forms spell. */
	private static final Map<String, java.util.Set<String>> ENTRY_MEMBER_NAMES = new ConcurrentHashMap<>();

	private static java.util.Set<String> entryMemberNames(String entry) {
		return ENTRY_MEMBER_NAMES.computeIfAbsent(member(entry), n -> symbolNames(formsFor(n), false));
	}

	/** {@link #entryMemberNames(String)} of the form a program gets the entry in. */
	private static java.util.Set<String> entryMemberNames(String entry, boolean readtables) {
		String key = member(entry);
		if (!readtables || !(READTABLE_ARMS.containsKey(key) || READTABLE_SOURCES.containsKey(key))) {
			return entryMemberNames(entry);
		}
		return READTABLE_MEMBER_NAMES.computeIfAbsent(key, n -> symbolNames(formsFor(n, true), false));
	}

	private static final Map<String, java.util.Set<String>> READTABLE_MEMBER_NAMES = new ConcurrentHashMap<>();

	/**
	 * Whether the program defines a slot whose name needs {@code |...|} bars
	 * ({@link Spellings#slotKeysOf}).
	 * @param census the program's census
	 * @return whether one does
	 */
	static boolean definesBarredSlot(SymbolCensus census) {
		return Spellings.slotKeysOf(census) != LispLayout.Keys.TEXT;
	}

	/**
	 * What a program's symbols spell, as {@link #matches} compares names, by the
	 * {@link SymbolCensus} of its forms: a surface fact asking whether the program names
	 * an operator ({@link #referencedBySurfaceForm}) is a look-up, and one asking how it
	 * calls an operator reads the forms that hold the operator, not a walk of the program
	 * a fact -- 4.7 % of a compile of {@code examples/java/spring-di} when each was one.
	 */
	static final class Spellings {

		final boolean canonical;

		private final SymbolCensus census;

		/** A walk's answer and how many leading forms of the program it covers. */
		private record Walked(Object answer, int covered) {
		}

		/** The answers of the walks, by walk. */
		private final Map<String, Walked> walks = new java.util.HashMap<>();

		/** {@link #slotKeys()}'s answer, computed once. */
		private LispLayout.@Nullable Keys slotKeys;

		/**
		 * How the slot keys of the layouts the program defines print. Only a program with
		 * a slot name that needs {@code |...|} bars gets a printing walk of symbol keys;
		 * every other keeps the bytes it always had.
		 * @return the rule covering every layout
		 */
		LispLayout.Keys slotKeys() {
			if (this.slotKeys == null) {
				this.slotKeys = slotKeysOf(this.census);
			}
			return this.slotKeys;
		}

		/**
		 * How the slot keys of the layouts a program defines print, off its
		 * {@code defstruct}, {@code defclass} and {@code define-condition} forms at any
		 * depth: what {@code ClosRegistry.slotKeys} answers once they are registered,
		 * which decides what {@code %obj-print-frame} hands the walk.
		 * @param census the program's census
		 * @return the rule covering every layout
		 */
		static LispLayout.Keys slotKeysOf(SymbolCensus census) {
			LispLayout.Keys keys = LispLayout.Keys.TEXT;
			for (LispVal form : census.formsHolding(0, LispNames.DEFSTRUCT, LispNames.DEFCLASS,
					LispNames.DEFINE_CONDITION)) {
				keys = keys.and(definedSlotKeys(form));
			}
			return keys;
		}

		private static LispLayout.Keys definedSlotKeys(LispVal form) {
			if (!(form instanceof LispCons cell)) {
				return LispLayout.Keys.TEXT;
			}
			if (cell.car() instanceof LispSymbol head) {
				if (LispNames.isQuote(head.name())) {
					return LispLayout.Keys.TEXT;
				}
				String name = LispSymbol.memberName(head.name());
				if (LispNames.DEFSTRUCT.equals(name)) {
					return defstructSlotKeys(cell.cdr());
				}
				if (LispNames.DEFCLASS.equals(name) || LispNames.DEFINE_CONDITION.equals(name)) {
					return defclassHasBarredSlot(cell.cdr()) ? LispLayout.Keys.KEYWORD : LispLayout.Keys.TEXT;
				}
			}
			LispLayout.Keys keys = LispLayout.Keys.TEXT;
			for (LispVal e = cell; e instanceof LispCons c; e = c.cdr()) {
				keys = keys.and(definedSlotKeys(c.car()));
			}
			return keys;
		}

		// (defstruct [name [options]] slot...) - an option is a cons whose car is a
		// keyword; every other cons or symbol after the header is a slot description.
		private static LispLayout.Keys defstructSlotKeys(LispVal args) {
			if (!(args instanceof LispCons cdr) || !anySlotSpecHasBarredSlot(cdr.cdr())) {
				return LispLayout.Keys.TEXT;
			}
			if (cdr.car() instanceof LispCons header) {
				for (LispVal e = header.cdr(); e instanceof LispCons c; e = c.cdr()) {
					if (c.car() instanceof LispCons option && option.car() instanceof LispSymbol key) {
						if (LispNames.DEFSTRUCT_NAMED_KEYS.equals(key.name())) {
							return LispLayout.Keys.NAME;
						}
						if (LispNames.DEFSTRUCT_BARE.equals(key.name())) {
							return LispLayout.Keys.TEXT;
						}
					}
				}
			}
			return LispLayout.Keys.KEYWORD;
		}

		// (defclass name (supers...) (slot-spec*) option*) - define-condition the same.
		private static boolean defclassHasBarredSlot(LispVal args) {
			if (!(args instanceof LispCons cdr) || !(cdr.cdr() instanceof LispCons afterSupers)
					|| !(afterSupers.cdr() instanceof LispCons slotsCell)) {
				return false;
			}
			return anySlotSpecHasBarredSlot(slotsCell.car());
		}

		private static boolean anySlotSpecHasBarredSlot(LispVal specs) {
			for (LispVal e = specs; e instanceof LispCons cell; e = cell.cdr()) {
				LispVal spec = cell.car();
				if (spec instanceof LispSymbol slot) {
					if (!slot.isKeyword() && slotNeedsBars(slot.name())) {
						return true;
					}
				}
				else if (spec instanceof LispCons desc && desc.car() instanceof LispSymbol slot && !slot.isKeyword()
						&& slotNeedsBars(slot.name())) {
					return true;
				}
			}
			return false;
		}

		private static boolean slotNeedsBars(String spelled) {
			return LispSymbol.requiresEscape(LispSymbol.memberName(spelled));
		}

		/** Of a program of its own. */
		Spellings(List<LispVal> program, boolean canonical) {
			this(new SymbolCensus(), canonical);
			add(program);
		}

		Spellings(SymbolCensus census, boolean canonical) {
			this.census = census;
			this.canonical = canonical;
		}

		/**
		 * The spellings of no form yet, for {@link #add} to grow by forms of a program.
		 * @param program the census of that program, whose forms are not read again
		 */
		static Spellings among(SymbolCensus program, boolean canonical) {
			return new Spellings(new SymbolCensus(program), canonical);
		}

		/**
		 * Appends the forms a round has gone live since the last: the next ask of a walk
		 * folds in only those forms, as every walk here reads each form for an "any form"
		 * fact.
		 * @param more the forms gone live since the last round
		 */
		void add(List<LispVal> more) {
			this.census.add(more);
		}

		/** The program's forms. */
		List<LispVal> program() {
			return this.census.forms();
		}

		/**
		 * Whether a symbol of the program, anywhere in it, names {@code name}
		 * ({@link #matches}).
		 */
		boolean spells(String name) {
			return this.canonical ? this.census.holds(name) : this.census.holdsMember(member(name));
		}

		/**
		 * Whether a symbol of the program, in whatever package, has one of the
		 * unqualified names.
		 */
		boolean spellsMember(String... names) {
			return this.census.holdsMember(names);
		}

		/** Whether the program names any of the names. */
		boolean spellsAny(String... names) {
			for (String name : names) {
				if (spells(name)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Whether the program spells the list {@code (setf place)}, a function's name:
		 * each form holding a {@code setf} is walked once, however often the program
		 * grows.
		 */
		@SuppressWarnings("unchecked")
		boolean namesSetfFunction(String place) {
			Walked known = this.walks.get("setf-function-names");
			java.util.Set<String> names = known == null ? new java.util.HashSet<>()
					: (java.util.Set<String>) known.answer();
			int covered = known == null ? 0 : known.covered();
			int size = program().size();
			if (covered < size) {
				this.census.formsHolding(covered, LispNames.SETF)
					.forEach(form -> collectSetfFunctionNames(form, names));
				this.walks.put("setf-function-names", new Walked(names, size));
			}
			return names.contains(place);
		}

		private void collectSetfFunctionNames(LispVal form, java.util.Set<String> names) {
			for (LispVal node = form; node instanceof LispCons cons; node = cons.cdr()) {
				if (cons.car() instanceof LispCons inner) {
					if (LambdaLists.setfFunctionPlaceName(inner) instanceof LispSymbol place) {
						names.add(this.canonical ? place.name() : member(place.name()));
					}
					else {
						collectSetfFunctionNames(inner, names);
					}
				}
			}
		}

		/** {@link PathnameDefaults#rebinds}. */
		boolean rebindsPathnameDefaults() {
			return walkedAny("pathname-defaults", forms -> PathnameDefaults.rebinds(forms, this.canonical),
					PathnameDefaults.names());
		}

		/** Whether the program opens a stream of a literal wide element type. */
		boolean opensWideStream() {
			return walkedAny("wide-element-stream", am.ik.rontolisp.macro.LispMacroExpander::opensWideElementStream,
					LispNames.OPEN, LispNames.WITH_OPEN_FILE);
		}

		/**
		 * {@code LispMacroExpander.opensComputedWideElementStream}: only a program naming
		 * {@code open} or {@code with-open-file} can. A fact across forms, so made again
		 * over the whole program once it has grown.
		 */
		boolean opensComputedWideStream() {
			return spellsAny(LispNames.OPEN, LispNames.WITH_OPEN_FILE) && walkedWhole("computed-wide-element-stream",
					am.ik.rontolisp.macro.LispMacroExpander::opensComputedWideElementStream);
		}

		/**
		 * {@code LispMacroExpander.mentionsPrintControlVariable}: a variable is named, or
		 * a {@code write-to-string} keyword binds it.
		 */
		boolean mentionsPrintControlVariable() {
			return walkedAny("print-control-variable",
					am.ik.rontolisp.macro.LispMacroExpander::mentionsPrintControlVariable, PRINT_CONTROL_SPELLINGS);
		}

		/**
		 * {@code LispMacroExpander.usesGenericFunctionProtocol}: an operator of the
		 * protocol is named, or a {@code defgeneric} names its metaobject classes.
		 */
		boolean usesGenericFunctionProtocol() {
			return walkedAny("generic-function-protocol",
					am.ik.rontolisp.macro.LispMacroExpander::usesGenericFunctionProtocol,
					GENERIC_FUNCTION_PROTOCOL_SPELLINGS);
		}

		private static final String[] GENERIC_FUNCTION_PROTOCOL_SPELLINGS = java.util.stream.Stream
			.concat(am.ik.rontolisp.macro.GenericFunctions.ENTRY_NAMES.stream().map(LispPreludeLibrary::member),
					java.util.stream.Stream.of(LispNames.DEFGENERIC))
			.toArray(String[]::new);

		/** {@code LispMacroExpander.printsUnderAPackage}. */
		boolean printsUnderAPackage() {
			return am.ik.rontolisp.macro.LispMacroExpander.printsUnderAPackage(this.census);
		}

		private static final String[] PRINT_CONTROL_SPELLINGS = java.util.stream.Stream
			.concat(am.ik.rontolisp.macro.LispMacroExpander.PRINT_CONTROL_VARS.stream(),
					java.util.stream.Stream.of(LispNames.WRITE_TO_STRING))
			.toArray(String[]::new);

		/**
		 * Whether some form says yes to an "any form" fact: the fact is asked of the
		 * forms not yet walked, runs of them on several threads where they are many
		 * ({@code ParallelScans.any}), and a yes stays shown.
		 * @param walk the walk's name, one per walk
		 * @param fact whether some of the forms says yes, each by itself
		 * @param operators where any are given, only the forms that hold a symbol of one
		 * of these unqualified names are asked: no other form may say yes
		 * @return whether any form walked says yes
		 */
		boolean walkedAny(String walk, java.util.function.Predicate<List<LispVal>> fact, String... operators) {
			Walked known = this.walks.get(walk);
			boolean answer = known != null && (Boolean) known.answer();
			int covered = known == null ? 0 : known.covered();
			List<LispVal> program = program();
			int size = program.size();
			if (covered < size) {
				if (!answer) {
					List<LispVal> asked = operators.length == 0 ? program.subList(covered, size)
							: this.census.formsHolding(covered, operators);
					answer = !asked.isEmpty() && am.ik.rontolisp.compiler.ParallelScans.any(asked, fact);
				}
				this.walks.put(walk, new Walked(answer, size));
			}
			return answer;
		}

		/**
		 * A question of the whole program, asked again once the program has grown.
		 * @param walk the question's name, one per question
		 * @param question the question
		 * @param <T> the answer's type
		 * @return its answer
		 */
		@SuppressWarnings("unchecked")
		<T> T walkedWhole(String walk, java.util.function.Function<SymbolCensus, T> question) {
			int size = program().size();
			Walked known = this.walks.get(walk);
			if (known != null && known.covered() == size) {
				return (T) known.answer();
			}
			T answer = question.apply(this.census);
			this.walks.put(walk, new Walked(answer, size));
			return answer;
		}

		/**
		 * Whether the program can print readably, by its two facts
		 * ({@link am.ik.rontolisp.macro.LispMacroExpander#printReadability}).
		 * @return whether the printer can be asked for a readable print
		 */
		boolean printsReadably() {
			return walkedAny("readable-print-variable",
					forms -> am.ik.rontolisp.macro.LispMacroExpander.printReadability(forms).variable(),
					LispNames.PRINT_READABLY_VAR, LispNames.WITH_STANDARD_IO_SYNTAX, ":READABLY")
					&& walkedAny("readable-printer",
							forms -> am.ik.rontolisp.macro.LispMacroExpander.printReadability(forms).surface(),
							am.ik.rontolisp.macro.LispMacroExpander.READABLE_SURFACE_OPERATORS.toArray(String[]::new));
		}

	}

	private static java.util.Set<String> symbolNames(List<LispVal> program, boolean canonical) {
		java.util.Set<String> names = new java.util.HashSet<>();
		for (LispVal form : program) {
			collectSymbolNames(form, canonical, names);
		}
		return java.util.Set.copyOf(names);
	}

	private static void collectSymbolNames(LispVal form, boolean canonical, java.util.Set<String> names) {
		LispVal cur = form;
		while (cur instanceof LispCons cons) {
			collectSymbolNames(cons.car(), canonical, names);
			cur = cons.cdr();
		}
		if (cur instanceof LispSymbol sym) {
			names.add(canonical ? sym.name() : sym.unqualifiedName());
		}
	}

	/**
	 * Whether the form spells {@code name} as a function designator ({@code #'name} or
	 * {@code 'name}) anywhere but a position that calls it with exactly ONE argument:
	 * {@code (funcall D x)}, {@code (mapcar D l)} and its five siblings over one list,
	 * {@code (map type D s)} over one sequence. Every other spelling -- a value stored,
	 * passed, applied, a {@code 'name} inside quoted data -- counts, so the answer errs
	 * toward true; a false answer is a program whose every call of the value passes one
	 * argument, where a one-argument wrapper behaves identically.
	 * @param form the form to scan
	 * @param name the operator name
	 * @param canonical whether the program resolved (see {@link #matches})
	 * @return whether some spelling may be called with more than one argument
	 */
	static boolean mayPassMoreThanOneArgument(LispVal form, String name, boolean canonical) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (isDesignatorOf(cons, name, canonical)) {
			return true;
		}
		int oneArgument = cons.car() instanceof LispSymbol head && cons.isProperList()
				? oneArgumentDesignatorIndex(head.name(), cons.toList().size(), canonical) : -1;
		int index = 0;
		LispVal rest = cons;
		while (rest instanceof LispCons cell) {
			if (!(index == oneArgument && cell.car() instanceof LispCons designator
					&& isDesignatorOf(designator, name, canonical))
					&& mayPassMoreThanOneArgument(cell.car(), name, canonical)) {
				return true;
			}
			rest = cell.cdr();
			index++;
		}
		return false;
	}

	/** Whether the form calls {@code load} anywhere, or takes it as a value. */
	private static boolean callsOrTakesLoad(LispVal form, boolean canonical) {
		if (form instanceof LispCons cons
				&& (cons.car() instanceof LispSymbol head && matches(head.name(), LispNames.LOAD, canonical)
						&& cons.cdr() instanceof LispCons || isDesignatorOf(cons, LispNames.LOAD, canonical))) {
			return true;
		}
		LispVal rest = form;
		while (rest instanceof LispCons cell) {
			if (callsOrTakesLoad(cell.car(), canonical)) {
				return true;
			}
			rest = cell.cdr();
		}
		return false;
	}

	/**
	 * Whether the function value of {@code name}, a reader of a stream, may be handed an
	 * {@code eof-error-p} that is not nil: {@link #mayPassMoreThanOneArgument}, but for a
	 * {@code (funcall #'name stream nil ...)}.
	 */
	private static boolean mayPassEofErrorP(LispVal form, String name, boolean canonical) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (cons.car() instanceof LispSymbol head && matches(head.name(), LispNames.FUNCALL, canonical)
				&& cons.cdr() instanceof LispCons callee && callee.car() instanceof LispCons designator
				&& isDesignatorOf(designator, name, canonical) && callee.cdr() instanceof LispCons stream
				&& stream.cdr() instanceof LispCons eofErrorP && eofErrorP.car() instanceof LispNil
				&& stream.isProperList()) {
			for (LispVal argument : stream.toList()) {
				if (mayPassEofErrorP(argument, name, canonical)) {
					return true;
				}
			}
			return false;
		}
		if (isDesignatorOf(cons, name, canonical)) {
			return true;
		}
		int oneArgument = cons.car() instanceof LispSymbol head && cons.isProperList()
				? oneArgumentDesignatorIndex(head.name(), cons.toList().size(), canonical) : -1;
		int index = 0;
		LispVal rest = cons;
		while (rest instanceof LispCons cell) {
			if (!(index == oneArgument && cell.car() instanceof LispCons designator
					&& isDesignatorOf(designator, name, canonical)) && mayPassEofErrorP(cell.car(), name, canonical)) {
				return true;
			}
			rest = cell.cdr();
			index++;
		}
		return false;
	}

	// #'make-array's wrapper dispatches on the element type through both %make-array-et
	// entries where its value can be handed a keyword tail.
	private static boolean mayPassKeywordsToMakeArray(List<LispVal> program, boolean canonical) {
		for (LispVal form : program) {
			if (mayPassMoreThanOneArgument(form, LispNames.MAKE_ARRAY, canonical)) {
				return true;
			}
		}
		return false;
	}

	private static boolean mayFormatToAComputedDestination(List<LispVal> program, boolean canonical) {
		for (LispVal form : program) {
			if (mayFormatToAComputedDestination(form, canonical)) {
				return true;
			}
		}
		return false;
	}

	// Errs toward true, as a list headed by the name need not be a call.
	private static boolean mayFormatToAComputedDestination(LispVal form, boolean canonical) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (isDesignatorOf(cons, LispNames.FORMAT, canonical) || (cons.car() instanceof LispSymbol head
				&& matches(head.name(), LispNames.FORMAT, canonical) && cons.cdr() instanceof LispCons args
				&& StreamOperandChecks.formatDestinationIsComputed(args.car()))) {
			return true;
		}
		LispVal rest = cons;
		while (rest instanceof LispCons cell) {
			if (mayFormatToAComputedDestination(cell.car(), canonical)) {
				return true;
			}
			rest = cell.cdr();
		}
		return false;
	}

	/** Whether the cons is {@code (function name)} or {@code (quote name)}. */
	private static boolean isDesignatorOf(LispCons cons, String name, boolean canonical) {
		return cons.car() instanceof LispSymbol op
				&& (LispNames.FUNCTION.equals(op.name()) || LispNames.QUOTE.equals(op.name()))
				&& cons.cdr() instanceof LispCons arg && arg.car() instanceof LispSymbol sym
				&& arg.cdr() instanceof LispNil && matches(sym.name(), name, canonical);
	}

	/**
	 * The element index of the function argument a call of {@code head} with {@code size}
	 * elements invokes with exactly one argument, or -1.
	 */
	private static int oneArgumentDesignatorIndex(String head, int size, boolean canonical) {
		if (size == 3 && (matches(head, LispNames.FUNCALL, canonical) || matches(head, LispNames.MAPCAR, canonical)
				|| matches(head, LispNames.MAPC, canonical) || matches(head, LispNames.MAPCAN, canonical)
				|| matches(head, LispNames.MAPLIST, canonical) || matches(head, LispNames.MAPL, canonical)
				|| matches(head, LispNames.MAPCON, canonical))) {
			return 1;
		}
		return size == 4 && matches(head, LispNames.MAP, canonical) ? 2 : -1;
	}

	/**
	 * The entries whose name a program likely gives a variable or a slot: one that only
	 * does so carries no definition for it.
	 */
	private static final java.util.Set<String> COMMON_WORDS = java.util.Set.of(LispNames.ROOM);

	/** Whether the program calls the function, or names it as a value or in data. */
	private static boolean usedAsFunction(String name, Spellings spelled) {
		return spelled.walkedAny("function-" + name,
				forms -> anyCall(forms, (call, head) -> matches(head.name(), name, spelled.canonical)
						|| namesFunction(call, head, name, spelled.canonical)),
				name);
	}

	/** Whether a {@code function} or {@code quote} form names the function. */
	private static boolean namesFunction(LispCons form, LispSymbol head, String name, boolean canonical) {
		return (LispNames.isQuote(head) || LispNames.FUNCTION.equals(head.unqualifiedName()))
				&& spells(form.cdr(), name, canonical);
	}

	private static boolean spells(LispVal datum, String name, boolean canonical) {
		while (datum instanceof LispCons cons) {
			if (spells(cons.car(), name, canonical)) {
				return true;
			}
			datum = cons.cdr();
		}
		return datum instanceof LispSymbol symbol && matches(symbol.name(), name, canonical);
	}

	/**
	 * Whether the program calls {@code trace} or {@code untrace}, with names or without.
	 */
	private static boolean tracing(Spellings spelled, String operator, boolean names) {
		return spelled.walkedAny(operator + (names ? "-names" : "-all"),
				forms -> anyCall(forms, (call, head) -> matches(head.name(), operator, spelled.canonical)
						&& (call.cdr() instanceof LispCons) == names),
				operator);
	}

	/** Whether a form in a code position of the program passes the test. */
	private static boolean anyCall(List<LispVal> program, java.util.function.BiPredicate<LispCons, LispSymbol> test) {
		for (LispVal form : program) {
			if (CallSiteWalk.anyCall(form, test)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a symbol occurrence names the prelude entry: the symbols themselves when
	 * the program resolved (so a same-member symbol of another package is a different
	 * function), member names otherwise.
	 */
	private static boolean matches(String symbolName, String definedName, boolean canonical) {
		return canonical ? symbolName.equals(definedName) : member(symbolName).equals(member(definedName));
	}

	private static String member(String name) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		return qn == null ? name : qn.member();
	}

	/**
	 * The source of {@code (%write-to-string-keyed object keys)}: {@code write-to-string}
	 * with the keyword tail {@code keys} arriving at run time, as it does through
	 * {@code #'write-to-string} ({@code BuiltinFunctionWrappers}). It judges the tail by
	 * the rule and the text of the call-position check ({@code BuiltinKeywords.problem}:
	 * the leftmost {@code :allow-other-keys} pair decides, an unknown indicator is
	 * reported before a missing value), binds every printer variable -- to the supplied
	 * value or to its own -- and prints as the call-position lowering
	 * ({@code LispMacroExpander.expandWriteToStringKeywords}) does: a tail naming
	 * {@code :escape} or {@code :readably} picks the conversion from the two variables,
	 * any other the one-argument primitive. Built from
	 * {@code LispMacroExpander.writeToStringKeywordVariables()}, so a keyword added there
	 * reaches the function value too.
	 * @return the defun source
	 */
	private static String writeToStringKeyed() {
		java.util.Map<String, String> keywords = am.ik.rontolisp.macro.LispMacroExpander
			.writeToStringKeywordVariables();
		String known = String.join(" ", keywords.keySet());
		String allowed = String.join("/", keywords.keySet());
		StringBuilder bindings = new StringBuilder();
		for (Map.Entry<String, String> entry : keywords.entrySet()) {
			bindings.append("\n\t\t\t(")
				.append(entry.getValue())
				.append(" (getf %wtk-keys ")
				.append(entry.getKey())
				.append(' ')
				.append(entry.getValue())
				.append("))");
		}
		return """
				(defun %write-to-string-keyed (%wtk-object %wtk-keys)
				  (let ((%wtk-allow nil) (%wtk-picks nil))
				    (do ((%wtk-c %wtk-keys (cddr %wtk-c)))
				        ((or (atom %wtk-c) (atom (cdr %wtk-c))))
				      (when (eq (car %wtk-c) :allow-other-keys)
				        (setq %wtk-allow (if (cadr %wtk-c) t nil))
				        (return nil)))
				    (do ((%wtk-c %wtk-keys (cddr %wtk-c)))
				        ((atom %wtk-c))
				      (let ((%wtk-bad (cond ((not (or %wtk-allow
				                                      (member (car %wtk-c) '(:allow-other-keys @KNOWN@))))
				                             "@NAME@ expects keyword arguments @ALLOWED@, got: ")
				                            ((atom (cdr %wtk-c)) "@NAME@ expects a value after ")
				                            (t nil))))
				        (when %wtk-bad
				          (%program-error
				           (concatenate 'string %wtk-bad
				                        (let ((*print-case* :upcase) (*print-length* nil)
				                              (*print-level* nil) (*print-gensym* t)
				                              (*print-base* 10) (*print-radix* nil))
				                          (prin1-to-string (car %wtk-c)))))))
				      (when (member (car %wtk-c) '(:escape :readably))
				        (setq %wtk-picks t)))
				    (let (@BINDINGS@)
				      (if %wtk-picks
				          (if (or *print-escape* *print-readably*)
				              (prin1-to-string %wtk-object)
				              (princ-to-string %wtk-object))
				          (write-to-string %wtk-object)))))
				""".replace("@KNOWN@", known)
			.replace("@ALLOWED@", allowed)
			.replace("@NAME@", LispNames.WRITE_TO_STRING)
			.replace("@BINDINGS@", bindings.toString().strip());
	}

	/**
	 * The source of one {@code %make-array-et*} prelude defun, GENERATED from
	 * {@link ArrayElementTypes#specializedCodes()} rather than transcribed.
	 *
	 * <p>
	 * A {@code make-array} whose {@code :element-type} is only known at RUN time has to
	 * be turned back into literal spellings -- every backend but the interpreter decides
	 * an array's representation from the literal designator at the call site -- so the
	 * dispatch must name every specialized code. Doing that AT each call site costs ~1.3
	 * KB of wasm per site (measured 2026-08-31; {@code .kb/array-literals.md}) and
	 * array-operations alone has 21 of them, so the arms live in this helper and every
	 * site becomes one call. Each arm's literal spelling is what the backends'
	 * recognizers read: it selects the packed representation where one exists and carries
	 * the remembered element type and its zero fill where it degrades. The unsupplied
	 * element is the arm's OWN zero, which is why the {@code given} parameter exists
	 * rather than a nil test at the call site.
	 *
	 * <p>
	 * <b>Why it is generated.</b> This list was written out by hand here, in the
	 * {@code -fp} twin, in the inline lowering and in the program-scan mask -- four
	 * copies, each documented as covering seven codes and each spelling six.
	 * {@code bfloat16} was missing from all four from the day the width landed until
	 * 2026-09-05, so a runtime designator naming it degraded to a BOXED general array on
	 * every backend but the interpreter, and on wasm walked past the refusal
	 * {@code WasmArrayCompiler} puts on the literal spelling for exactly that reason. The
	 * set is a fact about {@link ArrayElementTypes}; an eighth width is one entry there
	 * and all four sites follow.
	 * @param name the defun's name
	 * @param prefix the defun's parameter-name prefix ({@code %mae} / {@code %maef})
	 * @param extraParams the extra parameters, each preceded by a space, or empty
	 * @param extraKeywords the extra keyword arguments every arm passes on, or empty
	 * @return the defun source
	 */
	private static String makeArrayElementTypeDispatch(String name, String prefix, String extraParams,
			String extraKeywords) {
		String dims = prefix + "-dims";
		String et = prefix + "-et";
		String init = prefix + "-init";
		String given = prefix + "-given";
		StringBuilder sb = new StringBuilder();
		sb.append("(defun ")
			.append(name)
			.append(" (")
			.append(dims)
			.append(' ')
			.append(et)
			.append(' ')
			.append(init)
			.append(' ')
			.append(given)
			.append(extraParams)
			.append(")\n  (cond ");
		boolean first = true;
		for (int code : ArrayElementTypes.specializedCodes()) {
			if (!first) {
				sb.append("\n        ");
			}
			first = false;
			sb.append('(')
				.append(elementTypeTestSource(et, code))
				.append("\n         (make-array ")
				.append(dims)
				.append(" :element-type ")
				.append(quotedDesignatorSource(code))
				.append("\n                     :initial-element (if ")
				.append(given)
				.append(' ')
				.append(init)
				.append(' ')
				.append(zeroSource(code))
				.append(')')
				.append(extraKeywords)
				.append("))");
		}
		sb.append("\n        (t (make-array ")
			.append(dims)
			.append(" :initial-element (if ")
			.append(given)
			.append(' ')
			.append(init)
			.append(" nil)")
			.append(extraKeywords)
			.append("))))\n");
		return sb.toString();
	}

	// (member et '(character base-char standard-char)) for the one code with several
	// spellings, (equal et '(unsigned-byte n)) for a compound designator, (eq et 'name)
	// for a plain type-name symbol -- decided by the SHAPE of ArrayElementTypes.valueOf,
	// so a new code needs no case here.
	private static String elementTypeTestSource(String et, int code) {
		if (code == ArrayElementTypes.CHARACTER) {
			return "(member " + et + " '(" + String.join(" ", ArrayElementTypes.CHARACTER_SPELLINGS).toLowerCase()
					+ "))";
		}
		LispVal spec = ArrayElementTypes.valueOf(code);
		return "(" + (spec instanceof LispCons ? "equal " : "eq ") + et + " " + quotedDesignatorSource(code) + ")";
	}

	private static String quotedDesignatorSource(int code) {
		return "'" + ArrayElementTypes.valueOf(code).print().toLowerCase();
	}

	// The arm's own zero, as source: the character type's space, the float widths' 0.0,
	// the integer widths' 0.
	private static String zeroSource(int code) {
		LispVal zero = ArrayElementTypes.defaultElement(code);
		if (code == ArrayElementTypes.CHARACTER) {
			return "#\\Space";
		}
		return zero instanceof LispDouble ? "0.0" : "0";
	}

}
