# Deviations

Conformance is partial by design. Where behavior departs from the Clojure oracle
(Clojure CLI 1.12), it does so here, on every backend alike:

- `false` is a distinct object from `nil`. Both are falsey, so `if`/`when`/`cond`/`and`/
  `or`/`not` treat them alike, while `=` and `nil?` tell them apart; `false?`/`true?`/
  `boolean?` answer accordingly.
- `println`/`print` join their parts with a single space and spell the three values
  `true`/`false`/`nil`; `str` concatenates bare and spells them `true`/`false`/`""` (a
  collection inside it spells readably, strings quoted, like the oracle's `toString`);
  `pr`/`prn`/`pr-str` are the readable arms (strings print quoted, `pr-str` joining its
  parts with a space like `pr`); `print-str`/`prn-str`/`println-str` are the same arms answered as a
  string. The print family answers `nil`, like the oracle.
- Collections print in Clojure notation (`[1 :a s]`, `{:a 1}`, `#{1}`,
  `(true false nil :k)`); a quoted symbol demangles from behind `c%`. `nil` stays `nil`
  (never `()`). A map or set prints its entries, and `seq`, `keys` and `vals` walk them, in
  insertion order on every backend -- the oracle's order for a map of at most eight entries
  (its array map), not past eight (its hash map) nor for a set (its hash set). A value that closes a
  cycle prints with a datum label (`#0=(1 . #0#)`), like Scheme's `write`; sharing
  without a cycle prints twice. An atom prints unreadably (`#<Atom value>`), a function
  as `#<procedure>`, an exception as its `toString` (`clojure.lang.ExceptionInfo: m {}`;
  the oracle prints `#error {...}`), an unbound var's root as `#<Unbound: #'user/x>` (the
  oracle's `#object` carries a hash). A stream prints as the oracle's `#object` of the
  host class its kind is without the identity hash (`#object[java.io.StringWriter "ab"]`,
  `#object[java.io.OutputStreamWriter "java.io.OutputStreamWriter"]`), and `str` answers
  its `toString` the same way: a string input stream is a
  `clojure.lang.LineNumberingPushbackReader` (`with-in-str`'s), also where the oracle's is
  a `java.io.PushbackReader` over a `StringReader`; a `(java.io.StringReader. s)`
  construction is one too, so it prints and answers `class` as that rather than as a
  `java.io.StringReader`.
- `*print-meta*` writes a value's metadata ahead of it like the oracle, but no quoted
  list carries the oracle reader's `:line`/`:column` metadata; `*print-dup*` is a plain
  value the printer does not read. `assert` reads `*assert*` where it expands, so a
  top-level `set!` of it to a literal switches off the asserts after it; a `set!` inside
  a function, or to a computed value, does not (the oracle's takes effect once it runs).
  A Common Lisp `format`'s `~S`/`~A` on Clojure values stay Common Lisp notation (it is
  a CL surface; `clojure.pprint/cl-format` writes them as Clojure).
  [print-method](reference/print-method.md) takes a program's own records, deftypes,
  protocol interfaces and `:type` keywords, and a host class no core value belongs to but
  an instant or a UUID, whose method writes host objects only (an instant or a UUID made
  here keeps its `#inst`/`#uuid`): any other class is refused by name (a computed one when
  the `defmethod` runs), `methods` of it is too, and `get-method` of a type without one
  answers `print-method` itself where the oracle's answers its default method. A deftype or
  `reify` matches no printer's own method beside a protocol interface's, and preferences
  that settle only some of the rows are read in a fixed order where the oracle's follows
  its method table's hash order.
- A wrong argument count is the oracle's `Wrong number of args (N) passed to: name`, but a
  local `fn`'s name is the oracle's class name without its generated parts: the enclosing
  function's name (a `defn`'s `my.app/f`, the namespace outside any), then the `fn`'s own
  name or `fn` (`my.app/f/fn`; the oracle's `my.app/f/fn--177`, and at the top level
  `my.app/eval176/fn--177/named--178`, with the `evalN` and the function a `try` is
  wrapped in). A var's function -- a `defn`, a `fn` that is a `def`'s value -- names the
  var as the oracle's does.
- A map, set or memo key finds an `=` key like the oracle's, vectors, lists, maps and
  sets included, but a stored collection key is the first `=` key of its kind (vector,
  list, lazy seq) the program stored, so its metadata and the spelling of a nested
  member follow that earlier object; those keys stay alive for the whole run, one
  per distinct value and kind. An earlier deftype key is stored for a later `=` one only
  when both are of one type holding the same field values (never for a `reify` or a type
  with mutable fields), so a field `=` does not read stays the stored object's own.
  `=` compares vectors, lists and lazy seqs element-wise like the oracle, and since `nil`
  is the empty list, `(= [] nil)` and `(= (java.util.ArrayList.) nil)` are `true` where the
  oracle answers `false`. As keys `[]` and `nil` stay apart like the oracle's, so an empty
  list or seq misses an empty vector key: `(get {[] 1} ())` is `nil` (the oracle: `1`).
  `=` asks a Java object on the left its `equals` like the oracle, but hands it only a
  number, string, character, `true`, `nil` or Java object: `false`, a keyword, a symbol
  or a collection is `=` to no Java object but a Java `List`, `Map` or `Set` of its kind.
  A map or set finds a Java collection key by its own `equals`, like the oracle's hash maps
  and sets, never by `=`, which the oracle's small array maps use:
  `(get {[1 2] :v} (java.util.ArrayList. [1 2]))` is `nil` here, `:v` there.
- `hash`, `hash-ordered-coll`, `hash-unordered-coll`, `mix-collection-hash`, `hash-combine`
  and `.hashCode` answer the oracle's numbers but for a value hashed by its identity -- a
  function, an atom, a var, an exception, a deftype or reify implementing neither `hasheq`
  nor `hashCode` --, whose number differs (between backends and runs too, as between the
  oracle's runs); `()` and an empty `rest`, `nil` here, which hash to `0` (the oracle's are
  an empty seq's); and a `Calendar`, hashed as the `Date` of its milliseconds.
  `hash-ordered-coll` walks a map's, set's or record's members in this
  implementation's order (the unordered hashes agree). A refusal's `ClassCastException`
  message leaves out the oracle's module and loader text.
- `seq` and the verbs over it, `count`, `empty?`, `get`, `contains?`, `keys` and `vals` read a
  Java `Iterable`, `Map` or `CharSequence`, and `find`, `select-keys`, `reduce-kv`,
  `update-vals`, `update-keys`, `conj`, `merge` and `merge-with` a Java `Map`, like the
  oracle, but the seq is read whole when it is taken (the oracle's walks the iterator
  lazily) and a `Map`'s entries are `[k v]` vectors (the oracle's are the Java entries,
  printed `#object[...]`).
- `clojure.set/union` whose largest input is a map signals, where the oracle conjoins
  the other inputs' `[k v]` members into it; a `clojure.set` answer carries no metadata.
- A map entry is a plain two-member vector, so `map-entry?` is `true` of every `[k v]`
  (the oracle: `false` for one the program built) and `key`/`val` read any such vector. For the same reason `(conj {} #{[1 2]})`,
  `(conj {} (seq [[1 2]]))` and `(merge {} (seq [[1 2]]))` answer `{1 2}` (the oracle: `ClassCastException`, the members must be real entries). Keywords
  are not interned, so `find-keyword` answers the keyword for a spelling no keyword ever used
  (the oracle: `nil`).
- The type predicates follow the representation. `nil` is the empty list, so `seq?`,
  `list?`, `coll?`, `sequential?` and `counted?` answer `false` for `()`; a seq a verb answers
  over a strict input is a list, so `list?`, `counted?` and `realized?` answer `true` for it
  (the oracle's lazy or chunked seq: `false`), unless the verb's function names the
  definition it stands in, whose seq is lazy like the oracle's; no seq is chunked
  (`chunked-seq?` is always `false`), and an `iterate`/`cycle` seq is `realized?` only once
  forced. `identical?` compares numbers, characters and symbols by value
  (`(identical? 1000 1000)` is `true`) and two keywords of one spelling as one object.
- An integer inside the long range is a plain integer whatever made it: an `N` literal
  (`2N`), `bigint`, `biginteger`, a `BigInt` sum or product (`(+ 1N 2)`) and an integral
  ratio answer (`(* 1/2 2)`, `(rationalize 1.0)`) print without the oracle's `N` (`3`, not
  `3N`), `int?` answers `true` and `class` `java.lang.Long` for them, and a bit operation
  takes them where the oracle refuses its `BigInt`. An integer past the long range is the
  oracle's `BigInt` and prints its `N` under `pr` and `print` (`str` leaves it out, like the
  oracle's toString); a `biginteger` past it prints the `N` too, where the oracle's
  `BigInteger` prints none. An integer answers `BigInteger`'s `.negate` and `.bitLength`, a
  `Long` too (the oracle's refuses them).
- A decimal (`1.50M`, `bigdec`, a read of one, `(BigDecimal. "1.5")`, `BigDecimal/valueOf`)
  is the oracle's `BigDecimal` in its scale, spelling, arithmetic, comparisons, hash,
  `with-precision` rounding and Java methods, and Java takes it as a `java.math.BigDecimal`.
  A `BigDecimal` method beyond the common ones (`.sqrt`, `.divideAndRemainder`) runs only
  where a host is. A `BigDecimal` Java answers is a decimal where the member declares
  `BigDecimal`; where it declares `Object` or `Number` (JDBC's `getObject`) it is one only in
  a program that makes a decimal itself, and stays a host object otherwise. A wrong argument
  to a method on a literal receiver (`(.add 1.5M 2)`) is the reflector's refusal, where the
  oracle's compiler casts it. A `MathContext` or `RoundingMode` prints without its identity
  hash. Where an index or a count is read (`nth`, `take`, `drop`, `repeat`, `subvec`,
  `char`, `dotimes`) a decimal refuses, where the oracle casts it to an int; `subs` and
  `range` take it.
- A program's own top-level definition of a core name (`(defn peek ...)`) shadows the
  core verb in the whole file, calls above the definition included (the oracle's calls
  above it still reach the core verb); a local binding shadows it in its scope, like the
  oracle.
- The seq family's empty `rest` of a strict collection is `nil`, where the oracle prints `()`; `nth` past
  the end answers the default instead of throwing; strings seq to characters printing in Common Lisp notation. Lazy seqs realize
  one element at a time (no chunking); `next`, `nthnext` and a `&` rest realize the
  element they reach, so over an `iterate` seq they call its function where the oracle's
  waits for the element to be read, and `mapcat` over a lazy input realizes only what is
  read, where the oracle's realizes up to four mapped elements ahead; `str` of a lazy seq spells its members, where the
  oracle answers `clojure.lang.LazySeq@<hash>`; `map` takes any number of collections.
- A `for` over strict collections answers a strict list, realized when the `for` runs
  (the oracle's waits to be consumed); with no elements it is `nil`, where the oracle
  prints `()` (the same empty-as-`nil` position as `rest`/`take` over a strict collection). From its first
  lazy collection on, it is lazy like the oracle's, and so is a whole `for` whose bindings
  or body name the definition it stands in.
- `cond` keeps the lenient reading: an odd trailing arm is the default, where Clojure
  signals. A threading step over a collection literal signals (collections are not
  functions here).
- A function that calls itself by name in tail position (a `defn`, a named `fn`, a
  `letfn` entry) runs in constant stack on every backend, as `recur` does, and so do
  functions that call each other in tail position (`letfn` entries, `defn`s). The oracle
  keeps a frame per such call, so a deep one overflows there and runs to completion here: a
  test asserting that overflow (`(is (thrown? StackOverflowError (count-down 1000000)))` over
  `(defn count-down [n] (if (zero? n) :done (count-down (dec n))))`)
  fails.
- `clojure.test` runs the tests in definition order (the oracle's order is its
  namespace map's); an error report prints the exception's `toString` (a runtime error
  its report) with no stack trace, at the `is` form's line where the oracle names the
  frame that threw; a failed `thrown-with-msg?` shows the condition's message where the
  oracle prints `#error {...}`; a host stack overflow (`catch StackOverflowError`,
  `(is (thrown? StackOverflowError ...))`) runs the catch on the interpreter and the JVM
  backend, like the oracle (the condition carries no throwable, so a catch of any class but
  `clojure.lang.ExceptionInfo` takes it, an `Exception` catch included), and is a trap on
  WASM. Naming `use-fixtures` compiles, and only the call signals. `report`
  stays silent for every type but `:pass`/`:fail`/`:error`/`:summary` (the oracle prints
  the map and runs custom `:type` methods); a `:fail`/`:error` map's `:file`/`:line` win,
  but conditions carry no portable stack trace, so test.check's file-and-line reads host
  frames where the oracle names the test file.
- A `catch` (and `thrown?`) takes a runtime error by the class the oracle throws where the
  runtime signals its Common Lisp condition, and a refusal of the Clojure runtime by the class
  the oracle throws for the same call (`(first 5)` an `IllegalArgumentException`, a failed
  `assert` an `AssertionError`, which an `Exception` catch does not take). An error naming no
  class -- a refusal of a construct the oracle accepts (a regex `\X`,
  `(partition 0 coll)`), a Java call on WASM, where no host is -- is the
  `java.lang.RuntimeException` that `class` answers for it: a catch of `RuntimeException`,
  `Exception` or `Throwable` takes it, a catch of a subclass (`NumberFormatException`) or of an
  `Error` does not. A misuse a lower verb refuses first carries that verb's class:
  `(shuffle 5)` is the `IllegalArgumentException` of `seq`, where the oracle casts to
  `java.util.Collection`. An index past its bound is an
  `IndexOutOfBoundsException` that a catch of any of its subclasses takes too (the oracle's
  `aget` throws `ArrayIndexOutOfBoundsException`); `subs`, `.substring` and `.charAt` past a
  string's bounds throw its `StringIndexOutOfBoundsException` (a double bound past the int range
  too, where the oracle's `subs` throws an `ArithmeticException` or an `IllegalArgumentException`). A catch must name a class that resolves on this host
  (`java.*`, `clojure.lang`'s throwables, a class of the program's Java class path:
  `--java-classpath`, `--java-dep`); one the oracle finds on its class path only is
  refused.
- An exception is a condition carrying its class, a message, data and a cause. A runtime
  error is the Common Lisp condition the runtime signals, whose message is the Common Lisp
  report (`(.getMessage e)` of a failed `(inc nil)` is `+: The value NIL is not of type
  NUMBER`, the oracle's a `NullPointerException` text; a division by zero's is the
  oracle's `Divide by zero`) and whose `str` is that report without the oracle's class
  prefix. A throwable construction is an exception only
  for a class that carries nothing but a message and a cause; one with members of its own
  (`java.net.URISyntaxException`) stays a host object. On the interpreter and the JVM, an
  exception a Java member throws, and a host object thrown, is the host's own, like the
  oracle's: a catch takes it by its class and binds that very object. `class` of an
  exception the program built answers its class (`java.lang.RuntimeException` for an error
  naming no class); `.printStackTrace` writes the `toString` line to `*err*` (the oracle writes it
  and a line per frame to the process's stderr, whatever `*err*` is bound to) and
  `.getStackTrace` answers an empty vector (so `Throwable->map` answers `:trace []` and no
  `:at` in its `:via` maps); `.getClass` answers what `class` does. On the
  interpreter and the JVM, any other method is called on, and a Java member is passed, a
  host exception of the exception's class built once from its message and cause (an
  `ex-info`'s is a `RuntimeException`). Java handing that host exception back answers the
  exception: out of a member that answers an `Object` or a `Throwable` (a collection's
  `get`, an atomic reference, `.getCause`, `.getSuppressed`), into a function Java calls,
  and thrown; one only Java still held comes back an exception of the same class, message,
  data and cause. A runtime error and a refusal of the runtime have
  no such host exception: one crosses as an object, which a member answering an `Object`
  hands back, and a Java member taking a `Throwable` finds no match for one. `throw` of a
  value that is
  no exception is a `ClassCastException` whose message is the value's rendering, where the
  oracle's message names the two classes.
- Six deprecated or internal `clojure.core` names resolve per name rather than as the
  oracle spells them. `EMPTY-NODE` is the empty vector ([EMPTY-NODE](reference/empty-node.md)):
  `(= EMPTY-NODE [])` and `(identical? EMPTY-NODE EMPTY-NODE)` are `true`, and a call
  reads like one of `[]` (a key and an optional default, any other count refused) --
  where the oracle's persistent-vector node is `=` to no vector, `count`/`nth` of it
  throw, and calling it is a `ClassCastException`. `StackTraceElement->vec` answers
  the oracle's `[class method file line]` vector of a host stack-trace element
  ([StackTraceElement->vec](reference/stack-trace-element-vec.md)): the class and the
  method as symbols, `nil` the oracle's `NullPointerException`, anything else its
  `ClassCastException`. Elements exist only on the interpreter and the JVM
  (`.getStackTrace` answers `[]`). `add-classpath`, `Inst`, `PrintWriter-on` and
  `primitives-classnames` stay refused: no class loader exists here (dependencies come
  from `deps.edn`, `--java-dep` and `--java-classpath`; the oracle deprecated
  `add-classpath` in 1.1), `Inst` is the host protocol object `inst-ms*` extends, which
  exists on no backend (`inst?` and `inst-ms` cover the predicate and the reading),
  `PrintWriter-on` builds a host `PrintWriter` over a proxied writer (print into a
  string with `with-out-str`, or rebind `*out*`, instead), and `primitives-classnames`
  is the print-dup helper map for primitive `Class` objects (a class prints by its
  name here). `clojure.lang.RT/baseLoader` and `RT/makeClassLoader` answer the thread's
  context class loader on the interpreter and the JVM, or inside a binding of
  `clojure.lang.Compiler/LOADER` the loader it holds; the oracle's is a
  `DynamicClassLoader`, and its `makeClassLoader` makes a new one. Classes resolve through
  the loader, a file of the source path is no resource of it, and a wasm module refuses the
  call. `Compiler/LOADER` is a var of `clojure.lang` holding `nil` outside a binding (the
  oracle's is interned nowhere and holds its REPL's loader).
- Multimethod dispatch values compare like map keys (by `=`, vectors included);
  dispatch through a hierarchy prefers the strictly most specific method, then
  `prefer-method` choices. A class in a `defmethod`'s dispatch value, spelled or computed, is
  stored as a tag (a core class's kind keyword), and `class` answers that tag where its
  answer is the dispatch value or an element of it; anywhere else in a dispatch function (a
  test, a map's or a set's element, `str`, a method call) it is the class value, as outside
  one, and a dispatch value holding a class value finds the same method. A true nil maps
  onto the `(:C%NIL)` marker, so no table ever keys on nil, while a dispatch value that
  literally is `:nil` keeps its keyword row, like the oracle;
  an `Object` method catches past the search but ahead of the default. A throwable,
  stream or number class stores under its name as a keyword (`:java.lang.Long`,
  `:java.lang.Double`, `:clojure.lang.Ratio`, `:clojure.lang.BigInt`,
  `:java.math.BigDecimal`, `:java.lang.Number`), and the search
  follows its Java supers like the oracle's inheritance, interfaces (`java.io.Serializable`,
  `java.io.Closeable`) and `Object` included; `isa?`, `derive`, `underive`, `parents`,
  `ancestors` and `descendants` read a class spelling as the same keyword, so
  `(isa? (class "a") String)` is `true` and `parents`/`ancestors` of a class add its Java
  supers like the oracle. In a program spelling a class value (a class literal or
  `Class/forName`), `parents` and `ancestors` answer each such super as the value its name reads as,
  so `(contains? (ancestors Long) Number)` is `true` and the set prints `java.lang.Number`;
  elsewhere it is the keyword (`:java.lang.Number`). `descendants` answers a class a
  `derive` took as its class value in any program; of two classes of one kind
  (`PersistentArrayMap`, `PersistentHashMap`) derived anywhere in the program, both. A core kind (`:string`, `:map`, ...) adds the supers of the
  values it stands for: a function `isa?` `clojure.lang.IFn` and its `ancestors` hold it,
  interfaces and `Object` included, like the oracle's inheritance. The class of any other
  value here (`clojure.lang.Var`, `clojure.lang.Delay`, `java.util.Date`) follows the
  oracle's supers too, so `(isa? clojure.lang.Var clojure.lang.IDeref)` is `true`. A `defmethod` on a
  `clojure.lang` class no value here has (`clojure.lang.PersistentVector$ChunkedSeq`) never
  matches.
  A record's or deftype's class `isa?` the oracle's bases: `Object`, the interfaces its
  body names (a protocol's `user.P`, so a method on the interface takes it), then
  `IRecord`'s six, `java.util.Map` and `java.io.Serializable` for a record, `IType` for a
  deftype. Since a class's tag is a keyword here, a keyword spelled `:string` or
  `:java.lang.Exception` dispatches as that class too.
  A class spelling in a dispatch value, a hierarchy argument or a dispatch vector lowers to
  the kind keyword only for a class `class` answers for a kind's values, by full name
  (`String`, `PersistentVector`, `PersistentArrayMap` ...); any other class, an interface
  included (`IFn`, `Fn`, `Sequential`, `Map`, `IPersistentList` ...), keeps a keyword of its
  full name and is read off the class rows, the oracle's bases, so `(isa? (class [1])
  clojure.lang.Sequential)` is `true` and a method on `IFn` takes a keyword, a function
  and a vector. A class value (`class` of a value, a class literal) of a kind's class still
  reads as the kind's keyword, so it matches every other class of the same kind where the
  oracle's does not: a vector against `clojure.lang.Map$Entry`, a list against
  `clojure.lang.LazySeq`, a map or set against its sorted or hash class.
  A host class object (`class` of a host object, interpreter and JVM) stands under its class
  keyword and its kind keyword, like the oracle, so `(isa? (class (java.util.ArrayList.))
  java.util.List)` is `true`. Any other class (`java.util.AbstractList`) is its class
  object, in a dispatch value too, like the oracle.
  Protocol dispatch reads no hierarchy (`derive`): past the exact tag it tries only the
  classes the protocol was extended to, then the `Object` default. Two
  `clojure.lang` interfaces one value implements are ordered by the kinds of value each
  holds (`IRef` ahead of `IDeref`), since `clojure.lang` is not on this class path.
- `(methods mt)` and `get-method`, `remove-method`, `prefer-method` read a multimethod's
  name (a `defmulti` var, through an alias or a referred one) where the program lowers, so
  a name no `defmulti` made is refused there; any other argument (a local, a var's deref)
  reads the run-time registry below, like the values. The map `methods` answers keys a row by
  the dispatch value its `defmethod` spelled or computed, a class by the class value, like
  the oracle's. A miss and a multiple-methods refusal name a class in the dispatch value by
  its tag (`:java.lang.Long`, `:vector`) where the oracle's miss spells `class
  java.lang.Long` (a map, set or list tag names no single class; the kinds' class names
  would ride in every multimethod program, measured +1,122 B raw / +643 `gzip -9` alone,
  `.kb/clojure-frontend.md`), and the latter lists no matching method. A class spelling's
  row is keyed by its kind's keyword (`:string`) or its name's (`:java.lang.Long`), and
  `class` answers that tag in a dispatch value, so a program's own keyword equals the
  class row: a `:string` method and a `String` method share one row (the later wins) and a
  dispatch function answering `:string` reaches it, where the oracle keeps them apart
  (parting them needs a class value or a distinct key in the dispatch value, measured
  +2,792 to +3,459 B raw / +1,055 to +1,265 `gzip -9` for the six one-method programs,
  `.kb/clojure-frontend.md`).
  `prefers` answers each dispatch value with the set preferred over it, and
  `remove-all-methods` clears the methods and the preferences, answering the
  multimethod; both take the name the same way. As values (`methods`,
  `get-method`, `remove-method`, `prefer-method`, `prefers`,
  `remove-all-methods`) they check the argument count in the call's words, then
  read the run-time registry the `defmulti` populates beside the dispatch
  function, running what the call runs: `get-method`/`remove-method` read under
  the same key the call's shape reads, `remove-method` of the `Object` class
  and `remove-all-methods` clear the slot, answering the multimethod like the
  calls. A function holding no registered multimethod still refuses there.
  `get-method`, and a multimethod's `.getMethod` and `.dispatchFn`, answer what the
  oracle's `MultiFn` does, but a multimethod's `Object` method also answers a keyword
  dispatch value (a class's tag is a keyword here).
- `satisfies?` takes the protocol's name and a value, `extend` the type's name and then
  a protocol and a method map any number of times: a local bound to a protocol or a type
  is refused at lowering. `extends?` of two names reads the tables at lowering; of a
  computed protocol or type (a form such as `(class x)`, or a local) it reads the
  registry below, as its value does. As
  values they check the argument count in the oracle's words, then read the run-time
  registry the `defprotocol` populates beside the methods table, running what the calls
  run: `satisfies?` the tag's row, the inline table's first, the walk behind the
  registry's flag or guard, else the `Object` default; `extends?` the key's row, the
  inline table's too, else the default; `extend` each protocol and method-map pair in
  order (a trailing odd entry dropped), answering nil. A value the registry holds no
  protocol for is the oracle's `NullPointerException`, a type that is no class its
  `ClassCastException` (without the JVM's module tail), a pair whose protocol is none
  its `IllegalArgumentException`. `nil` never consults the `Object` default, like
  the oracle (an explicit `nil` row still satisfies); an `extend` replaces the
  type's whole row like the oracle's `assoc-in` (an empty map replaces with an
  empty row, `nil` removes it); a non-map method map stores as-is, satisfying and
  extending but dispatching nothing, like the oracle (a computed map, and a value
  arm's, still skips an entry naming no method of the protocol, where the oracle
  stores it; a literal map refuses a non-method key at lowering). Extending a
  record or deftype to a protocol its own body already implements refuses like the
  oracle's (`class X already directly implements interface I for protocol:#'ns/P`),
  at lowering for the head forms and when it runs for a value's. An
  interface-walk second row needs a literal `extend`.
- A protocol defined again (`defprotocol` run a second time) keeps its method table, its
  extension rows and the `Object` row, and drops its record, deftype and reify body
  implementations, like the oracle. A method the new definition drops keeps its var and
  rows; the oracle's compiler refuses a direct call written after the redefinition, while
  here the earlier dispatcher stays callable (code compiled before and the var value
  answer it like the oracle's).
- A record prints as its literal (`#user.R{:a 7}`, like the oracle), but `str` of one
  spells that literal too, where the oracle answers `user.R@<hash>`. A deftype prints
  as its wrapper list (`(:C%TYPE ...)`), a reify as `(:C%REIFY ...)`; only the entry
  maps print deterministically. One whose body overrides `toString` prints as the oracle's
  `#object[user.T "text"]` without the identity hash, a reify's class spelled
  `user$reify<N>` (the oracle's `user$evalN$reify__M`).
- A deftype's `^:volatile-mutable` field is the same plain slot as an
  `^:unsynchronized-mutable` one (no cross-thread ordering).
- `split`/`replace` leave a plain string literal (only
  pattern values match by pattern); `index-of` answers `-1` when missing, like the
  oracle (where `clojure.string/index-of` answers `nil`).
- `def` inside a body sets the global when the body runs; `defn` inside a body works only
  in statement position. `definline` is `defn`: its inline body is a documented no-op
  (nothing here inlines call sites), so the definition is the function itself.
- Verbs assume the right collection kind; misuse may signal the Common Lisp type error
  instead of the oracle's.
- Macros expand while lowering, so every backend runs expanded code; the interpreter's
  `eval` of a macro call expands the same way. A macro body runs at compile time,
  apart from the program: it sees the top-level definitions above the call site
  (functions, multimethods and the methods and preferences added to or removed from
  them, protocol extensions, and a `def`'s value, built when the body first reads it),
  whether they stand alone, in a wrapper (`let`, `when`, `doseq`) or in what a program
  macro expands to. No other top-level statement runs there, and what the body
  changes (a `swap!` of a program atom) the program never sees -- the oracle compiles
  and runs in one process. A var the body interns while it expands (`intern`, as
  specter's inline caches do) is the program's from there on, but holds no root when the
  program starts, as the oracle's AOT compile (`compile`) leaves it: `bound?` of it is
  false, so code that fills an unbound var (specter's caches do) fills it. On the wasm
  backends the body runs the code the program compiles to -- the values of this front
  end's own where the program has them -- but the compile runs on a host, so a Java
  object the body makes of a class with no such value answers its methods there. A call
  above a macro's definition is refused, and a program macro's bare name has no value,
  like the oracle's. A `defmacro` of a special
  form (`if`, `do`, `let*`, `new`, ...), of a head the reader spells (`deref`,
  `syntax-quote`, `ns`, `in-ns`) is refused by name, where the oracle
  accepts it (and ignores it at call sites, for a special form). A core macro's bare
  name answers its var's root as a value (`(def x when)`), where the oracle refuses a
  bare macro name in value position at compile time; `bound-fn*` answers its function,
  capturing the bindings where the value is called.
- `macroexpand-1`, `macroexpand`, `clojure.walk/macroexpand-all` and a core macro's
  function expand `let`, `loop`, `fn`, `letfn`, `when`, `when-not`, `if-not`, `cond`,
  `condp`, `and`, `or`, `case`, `if-let`, `when-let`, `if-some`, `when-some`,
  `when-first`, `->`, `->>`, `as->`, `cond->`, `cond->>`, `some->`, `some->>`, `doto`,
  `..`, `dotimes`, `doseq`, `for`, `while`, `comment`, `declare`, `defn`, `defn-`,
  `binding`, `assert`, `locking`, `with-open`, `future`, `reify`, `deftype` and
  `defrecord` to the oracle's forms, but for the gensym numbers; any other core macro (`lazy-seq`, `delay`, `defmacro`, `ns`,
  ...) answers the call itself, where the oracle answers its expansion. A malformed
  call's refusal propagates as the expander throws it, where the oracle wraps it in a
  `Compiler$CompilerException` (`Syntax error macroexpanding ...`), and a `case` whose
  tests collide in two or more hash buckets lists the skipped hashes in ascending order,
  and a type body's interfaces keep the body's order where the oracle's set may swap two
  (the set-order deviation). A `defrecord`'s expansion has the oracle's shape -- the
  `deftype*` over the fields and the record's `__meta`, `__extmap`, `__hash` and
  `__hasheq`, the oracle's interfaces, one method per method of them under its
  `clojure.core/` name, ahead of the body's -- but each of those methods' bodies is
  written here: it answers what the oracle's answers, spelled differently, as does the
  `->Name` of a type of more than twenty fields. A program calling one of these as it runs carries the
  expanders; a program expanding only in its macro bodies carries none.
- `deftype*` and `reify*`, the special forms `deftype`, `defrecord` and `reify` expand
  to, lower over the same machinery. A type `deftype*` defines is a deftype to every
  function: a record's expansion through it is `record?` and prints as a record, but
  reads through its own methods, slower than a `defrecord`; its name resolves without the
  oracle's `import`. An expansion of one of these macros where the program runs keeps a
  protocol group's symbol as written, where the oracle names its interface (`user.P`; one a
  macro body makes while the program lowers names it). A deftype a `deftype` form defines
  is no `instance?` of
  `clojure.lang.IType`. A method of a reference interface (`IAtom`, `IRef` ...) answering
  another type than the interface declares is not cast, where the oracle throws its
  `ClassCastException`.
- `eval`, `resolve`, `find-var`, `ns-resolve` and `requiring-resolve` of a computed
  symbol, `require`, `use`, `refer`, `alias`, `in-ns`, `load`, `load-file` and
  `load-string` of computed arguments, and `load-reader` lower as the program runs on the
  interpreter, which keeps the program's lowering for its run (the REPL its session's), and
  in a JVM class, which carries its program and the compiler: the first such call lowers the
  program again, and each call compiles what it lowers to into a class linked against the
  running one, so every call loads a class (the output carries the compiler: beside a
  `.class`, inside a `.jar`). A wasm module carries no lowering, so on both wasm backends
  they throw an `UnsupportedOperationException` at run time, where the oracle evaluates and
  resolves. A name the program only declares and such a call defines answers the program's
  own forms from then on, as the oracle's. Such a call lowers like one REPL input, in
  the namespace `*ns*` holds:
  what it defines joins the program for the later calls and inputs, and a redefined `defn`
  reaches every caller, as in the REPL, on the interpreter and in a JVM class alike. A name
  only such a call defines is unknown to the program's own forms (an `intern` of a quoted
  name is not: it defines the var where it stands). A program that may make such a call as
  it runs -- the call itself, or
  the verb taken as a value or as a var -- lowers open, like a session, so its protocols
  dispatch through the class walk and a name it only declares stays open. On the interpreter
  such a program also calls its functions as a session does: a redefinition in its own text,
  an `alter-var-root` and a `with-redefs` reach every caller ([defn](reference/defn.md)).
  There it lowers a `go` block a dependency's jar holds (`clojure.core.async`'s own
  functions, say) when a form first names the function around it: a form this front end does
  not take is refused there, and not at all in a function nothing names. A call in a macro
  body, or in a function only macro bodies call, runs while the program lowers and opens it
  only where the program also expands macros as it runs or takes that macro's var; a verb
  taken out of a namespace's mapping (`@(get (ns-map 'user) 'eval)`) never opens it, so
  called over computed arguments in a program nothing else opens, it throws the
  `UnsupportedOperationException`. Nor does a mapping prepare the program's vars for
  `alter-var-root`, `with-redefs-fn`, `with-bindings*` or `bound-fn*`: one of them reached
  only through a mapping, in a program spelling it nowhere else, finds no var prepared --
  `alter-var-root` and `with-redefs-fn` throw the `UnsupportedOperationException` of a var
  with no root to replace (an open program on the interpreter needs none prepared),
  `with-bindings*` of a `^:dynamic` var an
  `IllegalStateException`, and `bound-fn*` captures the dynamic vars declared above the
  mapping. A value no literal spells (a function, an atom) stands in
  an `eval`'d form as itself, where the oracle embeds a function but refuses an
  atom (`Can't embed object in code`); a form that does not lower throws a
  `Compiler$CompilerException` with the lowering's words. In a macro body `eval` and
  `resolve` of a computed symbol run while the program lowers on every backend, and a
  definition such an `eval`'d form makes runs only there: the program's var starts unbound,
  as the oracle's AOT compile leaves it. `resolve`
  answers `nil` for a `clojure.core` var this front end lacks (the oracle's var) and for a
  var of a namespace built into the lowering (`clojure.string`); a quoted symbol resolves in
  the namespace the call lowers in, where the oracle reads `*ns*` when the call runs, and to
  a definition below the call too.
- `#(...)` reads as the oracle's `(fn* [p1__N# ...] (body))` in source, under a quote and
  in `read-string`/`read`, but N restarts at each top-level form (each datum read), where
  the oracle's counter runs across the process: the parameter names differ, and two reads
  of one text answer `=` forms here. A regex literal passed to a macro reaches the
  expansion as a fresh pattern compiled from the same source, where the oracle's
  expansion holds the one `Pattern` object.
- `#=` evaluates while the program lowers, so every backend carries the answer as a
  literal. Like the oracle's read, the head applies as a function to the unevaluated
  rest, `*read-eval*` gates it, and a quote never shields one -- but the answer must
  have a literal spelling here, so a class (`#=java.lang.String`), a constructor or a
  static call, and any other value with none (an atom, a function, a host object other
  than a UUID or Date) is refused (`Can't resolve` for an unknown name,
  `Can't embed object in code` where the oracle embeds the object). A macro head is
  the oracle's arity refusal whatever the count; of two or more arguments the oracle
  runs the macro body on the shifted arguments instead. A discarded `#_` drops its
  form without evaluating it, where the oracle evaluates an `#=` inside first. A map
  or set literal refuses duplicate keys on the read forms, so two `#=` answers only
  equal once evaluated stay two members here, where the oracle refuses the second. An
  unqualified `#=(var x)` resolves in the current namespace, where the oracle throws.
- Syntax-quote qualifies every symbol but a special form, like the oracle: a core name
  spells `clojure.core/name` (one a `(:refer-clojure ...)` filter hides spells its own
  namespace instead), any other unresolved spelling the defining namespace, an alias
  head its namespace, a class head its fully qualified name. Each `x#` binds one gensym per expansion -- the oracle resolves one per
  compilation, so two expansions share its suffixes where ours differ (fresher, never
  captured). `macroexpand-1`/`macroexpand` answer the mangled data itself, so `=`
  against a quoted form holds and printing spells the oracle's lowercase. Nested syntax-quote
  evaluates its levels in the one expansion.
- A var's metadata comes from the definitions lowered above the `#'` site: a body
  lowered above a redefinition sees the older docstring until a `#'` site lowered below
  the redefinition has run, where the oracle's var shows the newest at once. `:ns` is the namespace's symbol (the oracle's
  is a Namespace object), `:file` of the entry file is the path as given (the oracle
  absolutizes it), and a var defined by anything but `def`/`defn`/`defn-`/`defmacro`
  (`defmulti`, `deftest`, a record's factory, ...) carries only `:name` and `:ns`.
  Deref of a macro's var answers its function of the call, the environment and the
  call's arguments, like the oracle's. A `clojure.core` var's metadata is only `:name`, `:ns` and a macro's
  `:macro` (the oracle's also carries `:arglists`, `:doc`, `:added` and the position),
  and a core var with no value here (`#'add-classpath`) is refused.
- A namespace prints as the oracle's `#object[clojure.lang.Namespace "user"]` without the
  identity hash, and `class` of one answers `clojure.lang.Namespace`. `the-ns` and
  `find-ns` know the namespaces the program created above the call, the libraries it
  required and the four `clj -M` loads first (`clojure.core`, `clojure.edn`,
  `clojure.java.io`, `clojure.string`); `in-ns` answers `nil` (the oracle's answers the
  namespace). `set!` and `binding` of `*ns*` change what `*ns*` reads, not the namespace the
  forms below resolve in, which `ns` and `in-ns` with a literal name decide. A compiled
  program's `*file*` is the entry file's path when it was compiled. The namespace mappings
  (`ns-publics`, `ns-map`, ...) answer what the lowering knows when the call lowers: a
  `clojure.core` var the subset lacks stays out,
  and anything computed answers when the call runs on the interpreter and in a JVM class
  and refuses in a wasm module. In a macro body, on every target, they answer what the
  lowering knows when the macro expands, and `all-ns`, `find-ns` and `the-ns` know the
  namespaces that exist then; a definition below the call in the same file is mapped
  already (the oracle maps it once its form has run), but not one of a core name. A
  `*ns*` given to them in a body is the namespace the body stands in, as it is known
  there (the oracle reads `*ns*` when the body runs). `alias`, `refer`, `ns-unmap` and `ns-unalias` wire while
  the program lowers, so inside a body they still reach the whole file (the oracle's run
  when the body runs); a `load-string` of a literal declares ahead like a file, so the
  same form may already name what it defines (the oracle's needs a later form). The
  standalone `(refer-clojure ...)` wires the same `(:refer-clojure ...)` filter that
  way (`:only`, `:exclude`, `:rename`, answering `nil`). As values (`(apply require
  nses)`), `require`, `use` and `in-ns` load and switch when the call runs on the
  interpreter and in a JVM class; a wasm module refuses every application at run time with
  an `UnsupportedOperationException`, since its libraries load and namespaces switch while
  it lowers, where the oracle loads and switches (of no spec, `require` and `use` throw its
  `Nothing specified to load` everywhere).
  `bounded-count` of a seq a lazy-or-strict verb realized strictly counts whole, where the
  oracle's stays lazy and stops at the bound; `print-dup` of a record or a queue prints as
  `pr` prints it, where the oracle prints its `toString`.
- `class` answers the oracle's class but where a value here stands for several of the
  oracle's ([class](reference/class.md)): a function's is the class the oracle compiles it
  to, but an anonymous fn's is one class, `clojure.lang.AFunction$fn`, and a variadic fn's
  extends `AFunction` (the oracle's `RestFn`), every seq that is no lazy seq a `clojure.lang.PersistentList`, a two-member vector a
  `PersistentVector`, a typed array a `PersistentVector`, `1N` a `Long` (it reads as a
  plain integer). The class is a `java.lang.Class` on the interpreter and in a JVM program
  using Java interop, a `clojure.lang` class there one defined with the oracle's name,
  modifiers and supertypes whose members are the statics this front end answers (so
  `.getMethods` lists those alone); elsewhere a class value that prints, compares and
  hashes the same way, whose Java methods are host calls (refused on the wasm backends).
- A [byte array](reference/byte-array.md) prints as the oracle's `#object["[B" ...]` without
  the identity hash, and `str` answers `[B` (the oracle's `[B@1b6d3586`). `aset` stores any
  integer from -128 to 127 in one, where the oracle's reflection takes only a `Byte`
  (`(aset bs 0 5)` is refused there, `(aset bs 0 (byte 5))` is not). A seq over a byte array
  holds the elements the array had when the seq was taken, where the oracle's reads the
  array as it walks.
- A narrowing cast (`byte`, `short`, `int`) answers a plain integer (g02, measured clj
  1.12.6 2026-10-13); the oracle answers `Byte`/`Short`/`Integer`. Printing, `=`,
  hashing, `compare`, `sort`, `case`, map and set keys, arithmetic (which answers plain
  integers there too), conversions and truthiness all read the oracle's values, and a byte
  array reads plain integers where the oracle reads `Byte`s. What needs the box diverges:
  a member taking `byte` takes only a `Byte` there, so `(.put bb (byte 7))` is refused
  like `(.put bb 7)` -- write a single byte through a one-element byte array instead
  (`(.put bb (byte-array [7]))` puts `[7 0]` on both); a lone `short`, `int` or `long`
  member converts its fixnum argument as the oracle converts its number (one candidate
  of the arity takes its arguments however they convert, on both).
  `instance?` of `Byte`/`Short`/`Integer` is false for a cast (and of `Long` true),
  `class` answers `java.lang.Long`, and `.compareTo` reads the cast as its `Long` (the oracle
  throws handing a `Long` to `Byte.compareTo`). Boxing the casts would move the whole
  value model (`+`, `=`, printing, every `unmarshal`) on every backend for that one
  overload family, so the casts stay plain integers.
- A [typed array](reference/int-array.md) (`object-array`, `to-array`, `to-array-2d`,
  `into-array`, `int-array`, `long-array`, `double-array`, `float-array`, `short-array`,
  `char-array`, `boolean-array`) is a vector, as one `make-array` makes: `class` answers
  `PersistentVector`, `str` and `pr` print the vector, `=` compares elements, `coll?`, `vector?`,
  `sequential?` and `counted?` are true, `aset` stores any value, and `alength` and
  `aclone` take a vector -- where the oracle answers its array classes, prints `#object`
  with the identity hash, compares by identity, takes no collection predicate, refuses a
  mistyped `aset`, and refuses a vector to `alength`/`aclone`. A typed array crosses
  into a `java:` member as the Java array it stands for (`object-array` as `Object[]`,
  `int-array` as `int[]`), a varargs member's arguments included, and a Java array a member
  answers is a vector stamped with its component the same way; what a member writes into an
  array argument is copied back when it returns. `to-array-2d` answers a
  vector of vectors, read through nested [aget](reference/aget.md) (several indexes over
  one is a rank error, as over any nested vector). An `aset-int`, `aset-long`,
  `aset-double`, `aset-float`, `aset-short`, `aset-boolean` or `aset-char` stores the
  value its primitive casts into any vector, answering the value itself, where the
  oracle checks the component; several indexes store through nested vectors, where the
  oracle's rows are `Object` arrays its reflection refuses. An `ints`, `longs`,
  `doubles`, `floats`, `shorts`, `chars` or `booleans` narrows any vector, where the
  oracle refuses what is no primitive array. A `float` holds a double,
  like `float`, so `(first (float-array [1/3]))` prints long where the oracle's prints
  `0.33333334`. A `short` two-argument init fills for any integer in the short range,
  where the oracle fills only for a `Short` (a `Short` is an integer here). A small `N`
  literal is a `Long`, so it takes a `Long` component in `into-array` where the oracle's
  `BigInt` refuses, and a computed `Class` object is refused as no `Class`. A `make-array`
  of a reference class and a string's `.split` make such arrays too, stamping their
  component where the program names a `java:` operator. What differs there: a
  multi-dimensional `make-array` is one rank-n array here, not an array of row arrays --
  one subscript on a 2-D array is an error where the oracle answers the row, and it
  records no component; `make-array` as a value reads no primitive class (only
  `Byte/TYPE` of one dimension is a byte array, another class fills `nil`), and its class
  must be a name, never an expression; `aset` on a `String[]`-stamped array stores any
  value where the oracle's `ArrayStoreException` refuses.
- A `java.nio.charset.StandardCharsets` field or `Charset/forName` of a string literal (a
  [charset](reference/byte-array.md)) prints as the oracle's `#object` without the identity
  hash. Only UTF-8, ISO-8859-1 and US-ASCII encode
  and decode: `.getBytes` or `String.` with another (UTF-16, say) is the oracle's
  `java.io.UnsupportedEncodingException` of its name. `Charset/forName` of anything but a
  literal, and a `Charset` a Java member answers, stay host objects (interpreter and JVM),
  `=` to a charset named in the program only by being the same object.
- A [transient](reference/transient.md) prints as the oracle's `#object` without the
  identity hash, and `str` answers its class name. A bang verb answers the transient it
  was handed, where the oracle's may answer another object (an array map's `assoc!` past
  eight entries), so a program that ignores the answer keeps every edit here and loses
  some there. `nth` past the end of a transient vector answers `nil`, as of a vector.
- A [persistent queue](reference/persistent-queue.md) prints as the oracle's `#object` without
  the identity hash.
- A `clojure.lang.LispReader$StringReader` or `$RegexReader` ([read](reference/read.md)) is a
  function: `fn?` of one is true, where the oracle's is false.
- A [delay](reference/delay.md) prints as the oracle's `#object` without the identity hash, a
  failed one's `:val` the exception's report where the oracle prints its `#error` map, and `str`
  answers `clojure.lang.Delay` (the oracle's `clojure.lang.Delay@hash`).
- An instance call on a collection, keyword, symbol, ratio, atom or fn answers through the core
  functions and shares their deviations (`.getClass` answers what `class` does; a fn's class
  is the class the oracle compiles it to, whose `.getName` is a core function's
  `clojure.core$name`, a `defn`'s or a `def`'d fn literal's `ns$name`, and any other fn's that
  of an anonymous fn, `clojure.lang.AFunction$fn`, where the oracle spells the enclosing
  function and a named `fn`'s name in it; a `defn` inside another form is `ns$name` too, the
  oracle's `ns$eval123$name__124`). A method of a
  JDK interface the oracle's class implements (`.toArray`) is refused on the wasm backends as
  `Method m taking N args is not supported for class C`, and so is, on every backend, a method
  the oracle's class may have that nothing here answers (`.reduce`, `.meta`, an atom's
  `.compareAndSet`); a method one value class has is refused that way on every receiver, where
  the oracle names it missing from another class. Such a call on the interpreter and the JVM
  reaches the read-only Java object the value crosses to Java as, whose mutators throw only
  when they would change something (`.remove` of an absent key, `.clear` of an empty
  collection answer), where the oracle's always throw. The class named for a map is an array
  map up to eight entries and a hash map past them, by size alone. `nil` is the empty list here, so a
  collection method answers on it (`(.count nil)` is `0`) where the oracle throws a
  `NullPointerException`; any other method on `nil` is one. On a record, deftype or reify,
  a name that is no protocol method and no field of a record or deftype the program defined
  is treated as on a collection; a site lowered
  before a later REPL input defines a protocol, record or deftype does not see that
  protocol's methods or the type's fields (a later type's methods of a protocol the site saw
  it does).
- A zero-argument `(StringBuilder.)` (or `(new StringBuilder)`, `(StringBuffer.)`) is a
  string output stream on every backend, the same object as `(new java.io.StringWriter)`:
  `class` answers `java.io.StringWriter` and it prints as one's `#object`, `(.length w)`
  answers on a `StringWriter` too (the oracle has no such method there), and `.append` of
  one value appends its `str` (nil appends `"null"`), where the oracle resolves overloads
  and refuses an ambiguous argument (`(.append sb nil)`). A one-argument construction
  pre-fills the stream with the text, an integer argument being a capacity (ignored); any
  other argument is refused as `No matching ctor found for class ...`, nil among them,
  where the oracle throws a `NullPointerException`. A one-argument `java.io.StringWriter`
  is an empty such stream instead: a number is a capacity (ignored), any other argument
  the oracle's `ClassCastException` to `Number` (nil its `NullPointerException`), whose
  message carries no module tail. `class` and `instance?` see the
  builder as the `StringWriter` it is (`(instance? CharSequence (StringBuilder. "a"))` is
  `false`). `.intern` of a string is the
  string, so only `identical?` could tell the interning apart. `java.util.Locale/US` (and
  `ROOT`, `ENGLISH`) is its `toString` text (`"en_US"`, `""`, `"en"`): `str` and `.toString`
  match the oracle, while `pr`, `class` (`java.lang.String`) and `string?` read the string.
  `.toUpperCase`/`.toLowerCase` of one argument map as the bare call whatever the argument
  is, where the oracle casts it to a `Locale`.
- A zero-argument `(java.util.HashMap.)` (or `(new java.util.HashMap)`) is the empty map
  and a one-argument construction of a map the map itself on the wasm backends, where no
  mutable map exists; `.get` and the other lookups read it, `.put` throws the oracle's
  message-less `UnsupportedOperationException` (as the read-only map Java is handed the
  value as throws it on the interpreter and the JVM), and nil builds to the oracle's
  `NullPointerException`. A two-argument construction of two numbers
  (`(java.util.HashMap. 1024 0.25)`) is the empty map too, and `.putAll` of a map stores
  its entries into the map and answers nil; on a record or a sorted map it throws the
  same `UnsupportedOperationException`. `.putAll` into a non-empty map literal stores
  into the literal's own table there, where the oracle throws; the canonical empty map
  (every empty literal) throws the oracle's exception, since its table is shared. `str` and `class` read the Clojure map (`{:a 1}`, an array- or
  hash-map keyword), where the oracle spells the `HashMap`; a capacity argument answers
  itself, where the oracle builds an empty mutable map. Where the host is (the
  interpreter and the JVM) the construction stays that mutable object.
- A zero-argument `(java.util.LinkedList.)` is a mutable list of this front end's own on
  the wasm backends, where no host object exists: `class`, `instance?` of
  `java.util.LinkedList` and `print` read it as that list (`print` writes its members
  like `pr`, where the oracle writes the host object), and `.remove` of an integer is
  always the removal at that index (the overload the oracle's reflector picks for a
  long). Where the host is (the interpreter and the JVM) the construction stays the
  host's `LinkedList`.
- A zero-argument `(java.util.IdentityHashMap.)` is an identity-keyed map of this front
  end's own on every backend, so a Clojure key never crosses into Java (where each
  crossing would make a new Java object of it, missing every lookup). A number or a
  character keys by its value, where the oracle compares the boxed objects; `class`,
  `instance?` and `print` do not read it as the host's map (it prints as
  `(:C%IDENTITY-MAP {...})`).
- A `(java.util.StringJoiner. delimiter [prefix suffix])` construction is a joiner of this
  front end's own on the wasm backends: `class`, `instance?` of `java.util.StringJoiner`
  and `print` read it as that joiner, and `.merge` is not offered. Where the host is it
  stays the host's `StringJoiner`.
- On the wasm backends a zero-argument `(java.util.WeakHashMap.)` is a map of this front
  end's own keyed by `=`, as the host's `equals`-keyed map is: `.put`, `.get`,
  `.containsKey`, `.remove`, `.size`, `.isEmpty` and `.clear` answer like the host's, and
  no key is ever dropped (nothing collects one). A `java.util.Collections` synchronized
  wrapper (`synchronizedMap`, `synchronizedList` ...) is its argument there, no other
  thread existing. A zero-argument `(java.util.ArrayList.)` is the mutable list a
  `LinkedList` is, `RandomAccess` too, so `nth` reads it (and refuses a `LinkedList`, as
  the oracle does). An `(java.util.concurrent.atomic.AtomicReference.)` or
  `(AtomicReference. x)` construction is a cell of this front end's own: `.get`, `.set`,
  `.lazySet`, `.getAndSet`, `.compareAndSet` (by identity), `.updateAndGet`,
  `.getAndUpdate`, `.accumulateAndGet`, `.getAndAccumulate` and `str` answer like the
  host's. `class`, `instance?` and `print` read each as the value of this front end's own.
  Where the host is all stay the host's objects; there a value crossing into a host
  `AtomicReference` is a new Java object each time, so `.compareAndSet` of a keyword or a
  collection never finds the one stored (nil, a boolean or a small integer does).
- A zero-argument `(Object.)` is a fresh uninterned symbol on the wasm backends, so a
  load-time lock builds; two constructions are never `=` or `identical?`, like two host
  objects, but one prints as a gensym where the oracle prints the object's identity.
  Where the host is it stays the host object.
- A `(java.util.Random. seed)` (or `(new java.util.Random seed)`) construction is the
  JDK's 48-bit linear congruential generator on the wasm backends, answering the
  oracle's draws bit for bit (`.nextInt`, `.nextLong`, `.nextFloat`, `.nextDouble`,
  `.nextBoolean`, `.nextGaussian`, `.setSeed`); a zero-argument construction seeds from
  host entropy. The seed and bound casts refuse as the oracle's do. Where the host is
  (the interpreter and the JVM) the construction stays the host object. `(Math/floor x)`,
  `(Math/ceil x)` and `(Math/log x)` of one argument answer the oracle's double on the
  wasm backends too, refusing as the oracle's casts do. `(Math/abs x)` of one argument
  answers the magnitude of an integer in the long range or of a double (`Long/MIN_VALUE`
  its own, `-0.0` answering `0.0`) on the wasm backends too, refusing as the oracle's
  no-matching-method does; `(Long/bitCount x)` and `(Long/numberOfLeadingZeros x)` of
  one argument answer the population count and the leading zero count of the `longCast`
  of a number, refusing as the oracle's casts do. `Double/MAX_VALUE` (and `MIN_VALUE`,
  the infinities, `NaN`) is itself on the wasm backends. A `(proxy [ThreadLocal] []
  (initialValue [] ...))` is a single-threaded cell on the wasm backends (one thread
  runs there): `.get` answers the stored value, computing and storing the initial once
  when none is stored, `.set` stores and `.remove` clears. Where the host is the proxy
  stays the host's subclass.
- `(System/getProperty k)` of a literal key is nil and `(System/getProperty k dflt)`
  its default on the wasm backends, where no properties exist (like a host without the
  property, which is what a library load reads); nil is the oracle's
  `NullPointerException`. A computed key answers the same as it runs (the empty key the
  oracle's `IllegalArgumentException`), and `(System/getenv name)` reads the WASI
  environment there.
- `Long/MAX_VALUE` (and `MIN_VALUE`, the `Integer`/`Short`/`Byte` pairs) is itself on
  the wasm backends, so a load-time constant reads; any other member stays the host
  field.
- A bare class name is its `(:C%CLASS name)` designator on the wasm backends and in a JVM
  program that uses no Java interop, so a class-keyed map builds at load; two literals of one
  class are equal, like two `forName` answers. A designator prints as the class's name and
  answers `class?`, `.getName` and `.getSimpleName` like the oracle's class object, but `str`
  of one spells `class` ahead of the name for an interface too (the oracle: `interface`). A
  record's, deftype's, `reify` site's or `definterface`'s class value is a `java.lang.Class`
  where the host is (the interpreter, a JVM program using Java interop) and a designator
  elsewhere, so there `(= (type "a") String)` is `true` and here `false`; on the interpreter
  and the JVM `(.isAssignableFrom clojure.lang.IRecord (class r))`, `(bases (class (reify)))`
  and `(class? I)` of a `definterface` answer the oracle's.
- A `DateTimeFormatterBuilder` chain evaluates on the wasm backends (each builder call
  threads a marker, `toFormatter` the formatter, `ofPattern` and `ZoneId/of` their
  own), so a load-time formatter builds; parsing or formatting with one is rejected in
  the oracle's words.
- `instance?` answers a class by the oracle classes of each kind of value: a list or strict
  seq is a `clojure.lang.PersistentList`, so `IPersistentList` and `Counted` are `true` of
  `(map inc [1])` and `LazySeq` is not (the oracle's is a `LazySeq`); every two-member vector
  is a `java.util.Map$Entry` (`map-entry?`); an integer is a `Long`, `(int 1)` too, never an
  `Integer`. A `clojure.lang` class of the oracle's jar no kind is an instance of answers
  `false`; `(cons 1 '(2))` and `(seq (object-array [1]))` are lists here, so `Cons` and
  `ArraySeq` are `false` of them too, where the oracle answers `true`. A
  protocol's own name (`P`, a var) is an unknown name, where the oracle throws a
  `ClassCastException`; its interface (`user.P`) answers like the oracle's.
  A class value `class` answered for a kind's values takes every value of the kind:
  `(instance? (class {}) (sorted-map))` is `true`. Where no host is (the wasm backends) a
  subclass is walked only for an exception or a runtime error, so
  `(instance? (class #inst "2020") ts)` of a `java.sql.Timestamp` is `false` there. A keyword is taken for the class tag it names,
  so `(instance? :a x)` through a var answers `false`, where the oracle throws a
  `ClassCastException`; that exception's message has no module tail.
- `clojure.core$long` (any `clojure.core$` munged name of a core function) is the class
  `class` answers for every function here, so it equals `(class inc)` too. A
  `(clojure.lang.PersistentArrayMap. array)` holding a key twice keeps one entry, the
  later value; the oracle's map holds both. A `clojure.lang.LineNumberingPushbackReader`'s
  `.unread` hands back the character its last read answered, whatever it is given, and
  `.readLine` ends a line at a line feed only (a lone carriage return still counts as a
  line end for `.getLineNumber`).
- `reduce` and `reduce-kv` (and the verbs built on them) consult
  `clojure.core.protocols/CollReduce` and `IKVReduce` for a record, deftype or `reify`
  only: an extension of either to `nil`, `Object` or a core kind is reached through
  `coll-reduce` or `kv-reduce` themselves, where the oracle's `reduce` also takes one for
  a collection that does not reduce itself (a string, a map). A call of a protocol method
  with a count an inline body leaves out signals an `ArityException` (the oracle: an
  `AbstractMethodError`).
- A `reify`, `deftype` or `defrecord` body implements the `clojure.lang` interfaces the core
  functions consult -- `IReduceInit`, `IReduce`, `IKVReduce`, `Seqable`, `Counted`,
  `Indexed`, `ILookup`, `IFn` (with `Callable` and `Runnable`), `IDeref`, `IMeta`, `IObj` --,
  `CharSequence`, the collection interfaces (`IPersistentMap`, `ISeq`, `Sequential`,
  `Iterable`, `java.util.List` ...) and overrides `Object`'s methods
  ([reify](reference/reify.md#host-interfaces)); any other `clojure.lang` interface
  (`IChunkedSeq` ...) is refused by name, and any other host interface (`Closeable`, `Lock` ...)
  answers `instance?` and its methods' calls, a default method the body leaves out refused when
  called from Clojure (the oracle runs the interface's). `first`, `next` and `rest` of an `ISeq` type read
  it through its `seq`, a verb may call a method another number of times than the oracle, and
  `str` of a collection type spells its contents, `re-matcher` and `re-find` read a
  `CharSequence` type in prefixes of 16, 32, 64 ... characters (past where the oracle's
  matcher stops), and the other regex functions and `clojure.string` read it whole through its
  `length` and `charAt` once per call
  ([collection interfaces](reference/reify.md#collection-interfaces)). A type with a hash and
  an equality of its own keys a map or a set by value, every map comparing its keys as the
  oracle's hash map does, where the oracle's array map (up to eight entries) compares them
  without hashing; a map, set or sequential type is bucketed by its contents rather than its
  `hasheq` ([map keys](reference/reify.md#map-keys-and-set-members)). `sort` and `distinct`
  take a type implementing `Seqable` alone through its seq, where the oracle refuses both.
- A program-defined interface (`definterface`) joins the same rows under its own
  binary name, which `instance?` tests and a `.method` call dispatches on
  ([reify](reference/reify.md#host-interfaces)). Deviations: where the host makes class
  values the name's value is its interface stub (the oracle's class object), and on the wasm
  backends the binary-name string, so `str` spells the name bare; redefining the interface
  replaces it, and instances made before the redefinition still satisfy it, where the oracle's
  are instances of the old class only; a wrong-count call on a `reify` names
  `java.lang.Object` on the wasm backends (a designator is no host class there), and the
  abstract refusal of a method the body leaves out names the method and the interface but no
  receiver class.
- `clojure.core.reducers` folds on the calling thread, its parts one after the other, and
  `cat` of two non-empty collections answers one accumulator (a vector) holding both, where
  the oracle answers a `Cat` tree whose fold combines its halves' folds.
- The `unchecked-` arithmetic verbs wrap integers at 64 bits (`-int` verbs at 32) and the casts
  `short`, `byte`, `char` and `float` match the oracle, with one deviation: an integer past 64
  bits is a plain integer here, so the oracle's unwrapped bigint operand
  (`(unchecked-add 9223372036854775807N 1)`) wraps too. `int` and `long` are the oracle's casts,
  range checks and messages included. A literal argument takes the cast of its own type, any
  other the object cast: a double the oracle's compiler types as a primitive (a `let` local
  bound to a double literal, `(* 2.0 x)`) refuses with `Value out of range for int: 2.0E10`
  there and `integer overflow` here. `double` of a ratio is its nearest double (`(double 2/3)` is `0.6666666666666666`), where the
  oracle rounds it to 16 significant digits first (`0.6666666666666667`). `inc'`, `dec'`,
  `+'`, `-'` and `*'` are `inc`, `dec`, `+`, `-` and `*`: integers are bignums, so nothing
  overflows, and anything but a number is refused with the oracle's class. `cast` answers
  the value when it is an instance of the class (its `instance?` test for a named class,
  the protocol tag for a computed one), `nil` of `nil`, else the oracle's refusal; a host
  class no value here has always refuses (host classes exist on no wasm backend).
- `+`, `-`, `*`, `inc` and `dec` compiled under a truthy `*unchecked-math*` (`true` or
  `:warn-on-boxed`) wrap a 64-bit-integer sum, difference or product mod 2^64; anything
  else -- a double, ratio or out-of-range-integer operand -- is the plain verb. The flag
  is read where the call compiles, like the oracle's: below a top-level `set!` of it in
  the file, a file starting with the flag of the code requiring it and handing it back at
  its end. Only a call below a `set!` of a computed value, and a form lowered as the
  program runs (`eval`), reads the flag when it runs. No boxed-math warning is ever
  emitted, so `:warn-on-boxed` wraps exactly like `true`. As values (`+`, `apply +`,
  `map inc`, ...) the verbs keep the default promoting behavior on every flag, where the
  oracle's function values throw on overflow.
- `format` renders and refuses as `java.util.Formatter` does (a computed format string parses
  when the call runs), except: `%h`, `%a` and `%t` are refused (when the call runs); an integer past the long range
  renders as a `BigInteger` (the oracle refuses its `BigInt` under `%d`/`%x`/`%o` and renders a
  `biginteger`);
  `int` answers a long, so `(format "%x" (int -1))` is 64 bits of `f` (the oracle's 32), and `%c`
  refuses an integer (the oracle takes an `Integer` code point).
- `upper-case`, `lower-case`, `capitalize`, `.toUpperCase`, `.toLowerCase`, the uppercase `format`
  conversions and `cl-format`'s case clauses map as the oracle's `String` methods do in a locale
  other than Turkish, Azerbaijani and Lithuanian (`ß` to `SS`, a capital sigma ending a word to
  `ς`), except in a word holding a character past the BMP, where the JDK can see a word end that
  is not there: `(lower-case "Α𝐀Σ")` is `"α𝐀ς"` here and `"α𝐀σ"` in the oracle.
- `line-seq` takes an open reader (such as a `clojure.java.io/reader`, which
  `with-open` closes), or a path, a File, a URL or a byte stream it opens, and answers
  strictly either way but over an HTTP reply, which it reads lazily (the oracle takes a
  reader only and answers lazily);
  `spit`/`slurp`/`line-seq`/`reader` run on every backend, on wasm with a `--dir` preopen
  covering the file.
- The Ring adapter (`ring.adapter.rontolisp/run-server`) puts `:content-type` and
  `:content-length` in the request map but not `:character-encoding` or
  `:ssl-client-cert`. An asynchronous handler and a second concurrent server are
  refused or replaced, and a `java.io.File` body naming no file signals (500) where Jetty
  answers an empty 200 (see [the adapter](reference/ring.md)).
- The built-in [Ring utilities](reference/ring-util.md) name a charset by a string (UTF-8,
  ISO-8859-1, US-ASCII and the JDK's aliases for them; any other is refused), have
  `ring.util.request/body-string` as a function rather than an extensible multimethod,
  and read only ASCII digits in `content-length`.
- A sorted map or set orders, prints and finds keys like the oracle's, but every verb
  copies it (an association costs the collection's size, like a hash map's); a `subseq` or
  `rsubseq` walking from the first member that finds nothing answers `nil` (the oracle
  `()`); a test passed to `subseq` as a value is recognized by how it answers `(1 0)`,
  `(0 0)` and `(-1 0)`, where the oracle compares it with the core functions. `compare`
  orders strings by code point (the oracle by UTF-16 unit, which differs past U+FFFF).
- String indexes and lengths count Unicode code points on every backend, past the BMP
  included: `count`, `subs`, `.substring`/`.subSequence`, `.charAt`, `nth`/`get`,
  `clojure.string/index-of`/`last-index-of`, `.indexOf`/`.lastIndexOf` and `compare`
  all read that space (`.indexOf` of an `int` searches its character). The oracle counts
  UTF-16 units instead, so every astral answer differs there (`(count "a🌍b")` is 3 here
  and 4 there). A UTF-16 offset from Java, JavaScript, the LSP or another editor crosses
  the boundary converted: index arithmetic composed from one of these calls to another keeps
  working, but a foreign offset must be translated first. `lower-case` (and `.toLowerCase`)
  folds the same code-point word scan, so the astral word edge stays divergent too
  (`(lower-case "Α𝐀Σ")` is `"α𝐀ς"` here and `"α𝐀σ"` in the oracle).
- `float` answers a double, so `(float 1/3)` is `0.3333333333333333` (the oracle's Float prints
  `0.33333334`); a value past the float range still signals.
- `mod` and `rem` of a NaN or infinite dividend throw an `ArithmeticException` (the oracle: a
  `NumberFormatException`).
- `vector-of` answers an ordinary vector: a later `conj` or `assoc` stores its value as
  given, where the oracle's keeps casting, and `:float` holds doubles.
- `empty` of a list, a lazy seq or a seq answers `nil` (the oracle `()`, the empty-as-`nil` position
  of `rest`), so it carries no metadata, and of a map entry `[]` (the oracle `nil`).
- `partition-all` with a non-positive size or step signals,
  where the oracle answers an endless seq of `()`. `pmap` runs one future per element
  on the interpreter and the JVM, dereferenced in order with the oracle's lookahead,
  so the printed seq is the sequential one's (sequential `map` on the single-threaded
  WASM legs). `pvalues` runs one future per expression, dereferenced in order (`nil`
  when empty, where the oracle's empty lazy seq prints `()`; sequential in order on
  the WASM legs); a failure in either surfaces at the `deref` in order, wrapped in
  the oracle's `ExecutionException` (the sequential legs throw the raw condition).
  `take-nth` with a zero step signals, and its seq arity steps by the
  magnitude of a negative one, where the oracle's repeats the first member forever.
- In the browser playground the interpreter has one thread: a `future`'s body (each of
  `pmap`'s and `pvalues`' too) runs to its end where it is made, and a `deref` with no
  timeout of a promise nothing delivered, which could never end there, signals with a
  message instead of waiting.
- Transducers are the oracle's functions over reducing functions, but an `eduction` is
  the `sequence` of its input through them, computed once (strictly over a strict input,
  lazily over a lazy one), where the oracle re-runs the transformation every time it is
  reduced; `println` prints it as that seq where the oracle prints the object. An input
  reducing through its own `CollReduce` row is reduced at the `eduction`, so its `seq`
  answers where the oracle's refuses. A `reduced` value prints as its wrapper list.
- Transactions detect conflicts by version: `dosync` runs its body without holding
  any lock, tracking every deref, `alter` read and `ensure` in a read set, and at
  the commit point retries the body when another transaction committed a write to
  a read ref -- so a body may run more than once and its side effects may repeat,
  like the oracle's. Writes only log until commit, so a concurrent body never
  reads an uncommitted write. `commute` applies at commit, running its function
  twice uncontended, like the oracle's; an `alter` or a `ref-set` after a
  `commute` of the same ref in the same transaction is the oracle's "Can't set
  after commute" refusal. `sync` is the same run with its flags dropped
  unevaluated (a nested `sync` joins the running transaction like a nested
  `dosync`); `io!` refuses inside one with the
  oracle's `IllegalStateException` (`I/O in transaction`); `with-loading-context`
  is its body as-is. A body that
  waits for another thread's transaction never finishes, and a read outside a
  transaction may see a running one's write, where the oracle's sees only
  committed values.
- Agents run their actions on a shared pool of up to four worker threads on the
  interpreter and the JVM, a worker ending once no agent waits: a send only queues the action and answers the agent at
  once, and one agent's actions run one at a time in send order. `send-off` shares
  the pool (the oracle gives it an unbounded pool of its own), and no creation-time
  bindings reach the new thread (only `bound-fn*` conveys any). On the WASM legs, by
  contrast -- single-threaded modules -- a send to an idle agent still runs its
  action on the sender's thread before `send` returns, and one to an agent another
  thread is running joins that thread's queue; likewise `restart-agent` runs the
  queue kept behind a failure on its own thread there, and an error handler runs on
  the thread running the failing action. An agent prints unreadably,
  `#<Atom ...>`, not the oracle's object; `shutdown-agents` answers `nil`, and
  `*agent*` is bound only while an action runs (`nil` outside one, where the
  oracle leaves it unbound). `(await-for 0 a)` races the pool and may answer
  `false`, like the oracle's; on WASM the actions run first, so it answers `true`
  there.
- `tap>` on the interpreter and the JVM queues its value for a tap thread, like the
  oracle's (1024 values; a full queue answers `false`), so a value tapped just before the
  program ends may never reach its taps. On the WASM legs -- single-threaded modules --
  `tap>` calls every tap before it returns and always answers `true`. Taps are called in
  the order they were added, and `remove-tap` finds a tap by `identical?` (the oracle's
  set: by `=`).
- A `defn` with no value cell validates its new function only once its definition is
  bound: where the validator refuses it, the call still reports the oracle's
  `Invalid reference state`, but later calls reach the refused definition (the oracle
  keeps the old one). A refused `defmacro` redefinition still serves its new expander
  (the call sites below it expanded with it while lowering and the table holds it),
  where the oracle keeps the old root and drops the macro.
- `swap!`, `reset!`, `compare-and-set!`, `swap-vals!` and `reset-vals!` also take a
  ref or a volatile, whose cell an atom shares (the oracle's refuse anything but an
  atom).
- `binding` rebinds only `^:dynamic` vars (anything else is refused, like the
  oracle's non-dynamic error); a `^:dynamic` `defn` is rebindable too (its calls
  go through the var while the definition stays direct); reader metadata on names
  and locals otherwise parses and drops, never affecting dispatch. `with-precision`
  binds `*math-context*` to the math context of the evaluated precision and rounding mode
  around its body, which the decimal arithmetic rounds under like the oracle's; it prints
  as the oracle's `#object` without the identity hash.
  `bound-fn` is `bound-fn*` over `fn`: the captured creation-time bindings are
  pushed over the caller's own, so a call on another thread sees them; a var
  bound nowhere at creation stays out of the map, and a `bound-fn*` created
  under a dynamically entered `with-local-vars` extent does not see that cell.
  `clojure.lang.Var/getThreadBindingFrame` and `cloneThreadBindingFrame` answer the same
  capture, a map, as the frame. A `Var/resetThreadBindingFrame` statement binds its frame
  for the rest of the body it stands in, around the whole `try` when it is the first form
  of one, over the thread's own bindings, and the bindings before it are back when the body
  ends; the oracle's replaces the thread's bindings until the next reset. A frame taken to
  another thread accepts `set!` there, which the oracle's refuses.
  `with-local-vars` binds each name to a fresh var cell, unbound at the root and
  restored by leaving (an `unwind-protect` restores every cell, so a throw still
  restores); the cells print `#'ns/name` (the oracle's are unnamed), and a `recur`
  across the body is refused like the oracle's `try` boundary.
- Inside a `binding` of a `^:dynamic` var, `with-redefs` and `alter-var-root` of it change
  that binding (the oracle changes the root and the binding stays). A `clojure.core` var is
  refused by name, and so is a multimethod, record constructor or test that
  `alter-var-root` or `with-redefs-fn` reaches; in a form a JVM class evaluates as it runs,
  so is a protocol method or a `defn` without `^:redef` defined before that form, which the
  class calls directly. A protocol method's replaced root reaches every call, where the oracle's
  call site with a target implementing the protocol in its body calls the type's method
  directly (schema's `s/defprotocol` adds `:inline` to defeat that).
- A fn has no protocol method cache: `(.__methodImplCache f)` is `nil` and a `set!` of
  it stores nothing. A `set!` of a record's declared field is
  `No matching field found` (an `IllegalArgumentException`), the oracle's an
  `IllegalAccessException` (`Can not set final ... field`).
- `locking` holds a mutex kept per value, and the lock table keeps every value it was
  handed for the program's lifetime. The `NullPointerException` of a `nil` lock names
  the local `locklocal` (the oracle names a generated one).
- `with-meta` answers a copy carrying the metadata; `assoc` (and `update` and
  `assoc-in` through it) keeps the source's metadata, like the oracle, while any
  other value derived from it (`conj`, `dissoc`, ...) starts without metadata,
  where the oracle keeps it; a
  definition's `:arglists` leave out its parameters' type hints, which the oracle keeps on
  each parameter symbol. A `:tag` from reader metadata on a collection
  literal stays the symbol as written (`String`), where the oracle resolves the class
  (`java.lang.String`); a `{:tag Type}` on a `def` naming a record or deftype keeps the
  quoted symbol for the same reason (a type is no class here), where the oracle stores
  the class.
- `with-open` closes through the `close` method, so only closeables the backend
  reaches work (a `clojure.java.io` byte stream on every backend, a Java closeable on the
  interpreter and the JVM); `time` answers its value but its
  millisecond count never pins, and it counts whole milliseconds (`42.0`) where the
  oracle's carries nanosecond digits.
- `read-string`/`read` answer what a quote answers: `@x` reads `(deref x)` and a
  syntax-quote stays unexpanded, where the oracle reads `(clojure.core/deref x)` and
  expands it. A record literal reads
  for any class the program defines, also one a later `require` loads (the oracle needs
  the class loaded first); a deftype literal is refused. `read` takes a stream -- a
  plain `clojure.java.io/reader` too, where the oracle requires a `PushbackReader` -- and
  refuses a host reader.
- `#inst` and `#uuid` read as the oracle's `java.util.Date` and `java.util.UUID` on every
  backend, and so do the `java.util.Date`, `java.sql.Timestamp` and `java.util.UUID`
  constructions and statics; [Instants and UUIDs](reference/instants.md) lists the few
  differences (`str` of an instant answers in UTC, a host Date or UUID a Java member answers
  is `=` to one made here but prints as the host object and is another map key).
- `clojure.java.io`'s `java.io.File`, `java.net.URL`, `java.net.URI` and byte streams are
  values of this front end's own on every backend; [clojure.java.io](reference/clojure-java-io.md)
  lists the differences (three charsets, an `http:` URL read only by a program that uses
  `rontolisp:fetch` for it, a resource found on the source path rather than the class path,
  WASM's directories, a byte-array stream `input-stream` answers unwrapped).
- A data reader runs as the program compiles, so its answer in source loses its metadata
  and needs a spelling here: a function, a deftype instance and a host object other than a
  UUID or Date are `Can't embed object in code`, where the oracle compiles one its
  `print-dup` prints; `()` is `nil` here, so an empty list answer is `No dispatch macro`. A
  `set!` of `*data-readers*` or `*default-data-reader-fn*` changes what `read-string` and
  `read` read, never the program's source, where the oracle's load reads the file's later
  forms (and the REPL its later inputs) with it. The `data_readers` files of the entry
  file's own root count too, where the oracle reads only its classpath's.
- `*out*`/`*in*`/`*err*` are `*standard-output*`/`*standard-input*`/`*error-output*`
  (rebinding rebinds the standard streams); read at the root, `*out*` and `*in*` are
  stream values over the process standard streams;
  `defonce` keeps the root on reload where `def` resets it.
- A fn passed where a Java interface is expected implements every abstract method of
  any interface, each called with the method's arguments; the oracle converts a fn only
  to an interface annotated `@FunctionalInterface` (a `PropertyChangeListener` is a
  `ClassCastException` there). As in the oracle, a fn Java takes as a `Runnable`,
  `Callable`, `Comparator` or `Object`, inside a collection too, is the fn Java hands back
  (`(.comparator (java.util.TreeSet. f))` is `f`, `(.invokeAll pool [f g])` runs both), and
  where the method answers an object the fn's answer is the value's own object; the fn's Java
  object spells itself `clojure.lang.AFunction@1b6d3586`, where the oracle's names the fn's own
  class. Where the method answers a primitive the answer is cast as the oracle's adapter
  casts it, a boolean by its compiler's `(Boolean)` cast where the call resolves before it
  runs and by its reflector's truthiness where it does not: a call the oracle resolves only
  through a type hint (dropped here) or a collection literal's class
  (`(.filter (.stream [1 2]) pred)`) reads a predicate's `nil` as `false` here where the
  oracle throws. A `proxy` body's primitive answer is unboxed as the oracle's proxy class
  unboxes it.
- A value passed to Java is an object of this front end's classes that Java reads as the
  oracle's own: a vector, list, lazy seq, set, map, record or sorted collection a read-only
  `java.util` `List`, `Set` or `Map` (a vector also `RandomAccess` and `Comparable`) printing
  as Clojure prints it, a keyword, symbol or ratio an object hashing, comparing and printing
  as the oracle's (a ratio a `Number`), a deftype or reify whose body implements a Java
  interface or overrides an `Object` method, or a record whose body implements a Java
  interface, an object implementing those interfaces (a record's also its `Map`) and calling
  the type's methods, a fn the object the fn is (above), and an atom, other deftype or reify
  or other value an object equal only to itself, spelled as the oracle's `Object.toString`
  (`clojure.lang.Atom@1b6d3586`). Java hands each back as the value itself. What differs: the
  class Java sees (`getClass`, and the JDK's `ClassCastException` messages naming it; the
  front end's own cast failures name the oracle's class but lack the module tail; a reify's
  class is its namespace's `ns$reify<N>`, where the oracle spells `ns$evalN$reify__M`); the members are
  converted once, when the value crosses, a lazy seq realized to its end; the `toString` is
  what `str` answers here (a lazy seq and a record spell their contents); a value whose
  oracle class is no `Comparable` is one here whose `compareTo` throws the oracle's
  `ClassCastException`; Java sees no field of a deftype. A vector converts to an
  array where one is expected and nothing takes the vector whole -- so
  `(java.util.Arrays/asList [1 2])` is a list holding the vector, where the oracle throws. A
  `make-array` array or a string's `.split` result knows its component where the program
  names a `java:` operator (its class's, or `String`) and crosses as that Java array
  (`String[]` spreads a varargs member); a program naming no `java:` operator keeps a
  plain vector. A byte array crosses as the
  `byte[]` of its bytes, its own on the interpreter and the JVM alike, so an array a Java
  object keeps (`ByteBuffer/wrap`'s, a `ByteBuffer`'s `.array`) is the byte array itself. A
  `byte[]` coming back is a new byte array over the same bytes, never `identical?` to one that
  went out; so is one Java hands a `proxy`, a deftype or reify method or a fn.
- `System/arraycopy` copies between two arrays here itself, on every backend, and does
  not check that the two hold the same component type (it refuses a byte array and any
  other array). Where no host is (wasm), `java.util.Arrays`' `copyOf`, `copyOfRange`,
  `sort`, `parallelSort` and `fill` run here too; no array records its component there,
  so a copy of an `int-array` pads `nil` where the oracle pads `0`.
- An integer receiver is called as an `Integer` when it fits one, else as a `Long`
  (the oracle's is always a `Long`): `(.getClass 1)` answers `java.lang.Integer`. Where no
  host is (wasm), a number's, a string's or a character's `.getClass` is what `class` answers
  and its `.compareTo` (a number's or a string's) is `compare`'s.
- A `_` param tag leaves that parameter to the cost rule of the `java:` surface, so
  `(^[_] Math/abs -2)` answers `2` where the oracle refuses tags that leave more than one
  overload.
- An argument's `:tag` -- its own, or a hinted `let` local's or parameter's -- picks the
  overload where the call's class is known before it runs, as the oracle's compiler does; a
  receiver's hint is dropped, so `(defn f [^ExecutorService e ^Runnable r] (.submit e r))`
  calls by reflection, which reads no hint. Only its refusal follows the hint: where the
  hinted class is a host class with one method of that name and count, a value that has no
  such method (an unbound var's root, a keyword) is the oracle's `ClassCastException`, not
  the reflector's `IllegalArgumentException`; a string or number is still called by
  reflection. A fn passed where `Callable` and another
  interface both take it is a `Callable`: `(.submit e (fn [] 1))` answers a future of `1`
  where the oracle refuses an unhinted call on a typed receiver (`More than one matching
  method found: submit`), and reflectively on a `ScheduledThreadPoolExecutor` picks
  `submit(Runnable)` (its `getMethods()` order; a future of `nil`).
- `(.thenComparing c (fn [a b] ...))` takes the fn argument as a `Comparator` and compares by
  it, where the oracle refuses a fn literal or local there at compile time (`More than one
  matching method found: thenComparing`: the `Function` overload takes it too).
- A dependency's Java class compiled against `clojure.lang` (a Clojure library's own
  class over it, such as `reitit.Trie`) cannot link here, and every call on it refuses
  with `Cannot link class C: missing class M`, naming the missing class -- catchable
  by `(catch Exception e ...)` on the interpreter and the JVM alike (on wasm every
  `java:` call is a call-time error). A class whose static initializer needs the
  missing class (a static field of its type, as in `sci.impl.FISupport`) refuses the
  same way: its `ExceptionInInitializerError` carries the missing class, so
  construction, calls and static-field reads answer the same refusal, while a
  genuinely broken initializer propagates as it did. There is no `clojure.lang` bridge, and none is
  planned: no value here is an `IPersistentMap`, so dependency code taking one could
  not read it anyway. Libraries that need one also ship a portable path (reitit's
  `clojure-trie-compiler` answers the oracle's lines), and the reader takes a
  library's `:rontolisp` branch where one names it first.
- A namespace whose `.clj` (or `.cljc`) imports such a class in its `ns` -- one whose
  superclass or interface is missing -- is read from the `.cljs` beside it in the same
  jar, the library's ClojureScript port: the jar's `.clj` is not what runs.
  persistent-sorted-set's `me.tonsky.persistent-sorted-set` (and so datascript's indexes)
  and datascript's `datascript.storage` are read so, on every backend, wasm included. A
  var the `.clj` defines and the port does not (`store`, `restore-by`, datascript's file
  storage) refuses when it is called, naming the port. The port is read as ClojureScript
  reads it: its `cljs.core` names are referred, a `cljs.core` protocol in a `deftype` is the
  `clojure.lang` interface standing for it (`ISeqable` is `Seqable`, `ICounted` `Counted`
  ...), `^:mutable` marks a mutable field, `:require-macros` requires the namespace,
  `js/Math` and `Math` answer an integer where the result is whole (ClojureScript prints
  `(js/Math.pow 2 5)` as `32`), `js/Error.` makes a `RuntimeException`, and `.slice` of an
  array is JavaScript's. Other differences: `seq` of a port's collection is a list like
  every seq here, not the port's own seq object, so a port function taking that object
  (persistent-sorted-set's `(seek (seq set) k)`) does not take it -- `slice`'s answer is
  the object; `/` of two integers is a ratio, as in Clojure; another `js/` name refuses
  where it is reached.
- On the wasm backends a plain Java class a dependency ships beside its sources --
  specter's `com.rpl.specter.MutableCell` and `Util` -- is read from its class file as the
  Clojure it amounts to: its constructors, methods, static methods and static fields run
  where no host object exists, and `class`, `instance?` and `print` read it as the class
  it names. The class must extend `Object`, implement no interface, have no public
  instance field and keep to its own fields and methods: locals, constants, arrays,
  `int`, `long` and `double` arithmetic, branches and switches, but no `float`, no
  exception handler and no other class's member (a string concatenation calls one). A
  cast inside it checks nothing. Any other class stays the host's and refuses when called
  there, as every `java:` call does. Where the host is (the interpreter and the JVM) the
  class is always the host's.
- Only `.clj` and `.cljc` files below the source roots are read, and a `.cljs` only as
  such a port. A dependency's jar holding
  classes also joins the Java class path; a directory's classes do not (give a prepped
  library's `target/classes` with `--java-classpath`). The project's `deps.edn` is the
  nearest one at or above the entry file, where the oracle reads the working directory's.
  Without the command line (an embedder, the browser playground) a Maven or git coordinate
  is not fetched: a namespace only it could hold is refused, naming it, and the rest of the
  program runs. A built-in library fetches nothing, its own dependencies included; the
  built-in Ring namespaces load without a `ring/ring-core` coordinate (the oracle needs one)
  and stand in for an older ring-core than the one shipped. Without the command line a
  `pom.xml` project is not read either. A library not fetched gives no data readers either: a tag only
  its `data_readers.clj` maps has no reader function, naming it.
  `settings.xml` credentials answer Basic authentication only (the oracle also answers Digest
  and NTLM), and a download, `maven-metadata.xml` included, is always checked against its `.sha1` (the
  oracle's default only warns). A file no repository had is not asked for again until the
  repository's update policy says so, `:daily` unless its `:update` names another (the
  oracle asks on every run). A git tag is checked against the
  local clone, which is fetched only when the tag is missing or names another commit (the
  oracle fetches on every resolution); checkouts live in `~/.rontolisp/gitlibs`, not
  `~/.gitlibs`. Two commits of one library neither of which descends from the other are
  refused naming both, where the oracle throws without a message. A dependency's
  `:deps/prep-lib` is checked, never run. Top-level dependencies are
  expanded in the file's order, where the oracle takes a map of more than eight in its hash
  order: the two differ only where the selection rests on which was seen first (one
  version spelled two ways, `1.0` and `1.0.0`).
- `-M -m` and `-X` name a namespace or function that is missing the way any program
  does (`Could not locate my/app.clj ...`, `No such var: my.app/-main`), where the oracle
  says `Namespace could not be found on classpath`, `loaded but function not found`, or
  throws a `NullPointerException` for a missing `-main`. `clojure.main`'s `-e`, `-i` and
  `--report`, `-X` arguments read from standard input (`-`) and `-T` tools are refused.
  `:jvm-opts` is ignored, and a selected alias whose value is no map adds nothing. A run
  without a file (`-M -m`, `-X`, `-e`, the REPL) searches the working directory first, which
  the oracle's classpath does not hold. `rontolisp test` is no `clj` command: it follows
  the cognitect test-runner's defaults (namespaces ending in `-test` under `test`).
- A reader conditional takes `:rontolisp` too, ahead of `:clj` where a form names it
  first. `(reader-conditional nil false)` prints `#?()`, as one read from `#?()`
  does. In a branch not
  taken, `::alias/kw` of an unknown alias reads (the oracle refuses it); the runtime
  reader splices `#?@(:clj nil)` as nothing (the oracle refuses it) and takes `:features`
  as a hash set only.
- A bare class name no import names resolves to the one record or deftype of that name
  another namespace defines (the oracle needs the import); a name the namespace imports
  is the imported class.
- A name referred from two namespaces keeps the later refer (the oracle refuses it), and
  a definition replaces a refer of its name without the oracle's warning.
- `clojure.spec.alpha` loads from its own jar, but `explain` names a bare predicate that is
  a named `fn` (`(fn pos [x] ...)`) or a `def` whose value is a macro call expanding to a fn
  `:clojure.spec.alpha/unknown`, where the oracle names it (a `defn`, a `def` of a fn
  literal, a core function and every predicate a spec macro takes keep their names).
  `clojure.spec.test.alpha`'s `instrument` reaches a function its `fdef` (or any quote)
  names: a function named only by a symbol the program builds keeps direct calls, so its
  `alter-var-root` is refused. What resolves a symbol or requires a namespace computed as
  the program runs -- `instrument`, `check`, `explain` of a regex spec over a value that is
  no sequence, `form` of `nilable`, the generators (`gen`, `exercise`, over test.check from
  the `deps.edn`) -- runs on the interpreter and in a JVM class and is refused in a wasm
  module.
  `clojure.lang.RT/checkSpecAsserts`, which `check-asserts` sets, starts false: the
  `clojure.spec.check-asserts` system property is not read.
