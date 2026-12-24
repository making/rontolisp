# The EXPERIMENTAL front end for a subset of the Java language (`am.ik.rontolisp.java`)

**Invariant: a Java file is read, typed and LOWERED to the Common Lisp core forms the pipeline
already consumes; no backend learns a Java name; a construct the subset does not have is
refused BY NAME at its position, never lowered as something else.** Status is experimental -- "an
experimental subset of the Java language", no compatibility claim -- and every user surface says
so (`--source-language` help, `doc/*/java/`, `examples/java/*/README.md`). Provenance and naming
rules: [java-frontend-provenance.md](java-frontend-provenance.md). `--no-gc` compiles a reactor of
scalar values ("A reactor on `--no-gc`" below). A section's heading names the item that made it.

## Where it sits

- `java` depends on the AST types and `reader` (`LispReadException`) only (`PackageCycleTest`),
  its lexer and parser its own, and is reached ONLY through the seam `eval/SourceLanguage.JAVA`
  (`.java`, `--source-language java`; [source-language.md](source-language.md); "A program of
  several files", "A session" below).
- The run-time half is `eval/java.lisp`, spliced by `eval/JavaLibrary` the `StarlarkLibrary` way
  (the interpreter loads it at the first `rontolisp::%java-` FUNCTION it resolves; compiled,
  `LibraryDefunPruner` drops the unreachable). Name gate: a member starting `%JAVA-`.
- **Library classes are of two kinds** ("The library" below): INTRINSIC (`JavaIntrinsics`: a Lisp
  value or no value, its members emitters of forms under the program's overload resolution) or
  JAVA SOURCE in the jar (`src/main/resources/am/ik/rontolisp/java/library/`), lowered as far as
  the program reaches it; `resource-config.json` carries both for the native image.

## The decisions (2026-11-17)

- **Static types pick the form.** Every expression lowers to `(form, type, constant)` (`Typed`); a
  conversion (widening, boxing, a number's text) is made where the types say, never tested at run
  time.
- **`null` is `NIL`; `boolean` is `T`/`NIL`; no box is `null`.** A boxed number is the number, a
  boxed `char` a CHARACTER (`Object o = 'c'` prints `c`), a boxed `true` `T`, a boxed `false`
  `:false`, so `Map<String, Boolean>.get` tells a stored false from a missing key ("Boxes" below).
  Rejected: `null` as `:null` (every reference test and slot default would pay, not only a
  `Boolean` box).
- **`int` is an integer kept in range** by `(%mask-signed-field 32 x)` (`short`, `byte`, `long` at
  16, 8, 64 bits), `char` an integer its static type prints, `float` the double of its value
  ("Numbers" below).
- **A class is a `defstruct` named by its BINARY name** (`Outer$Inner`; `JavaNames.structure`),
  the one class name the run time reads (`Object.toString()`); cost: the made `java.lang` classes'
  longer names (109,069 -> 109,253 B of wasm for a counter under four threads), nothing where none
  is made. **It is read off the instance's tag** (`%java-structure-name`: `%obj-tag`, the text
  past `%struct-`), never through `type-of`, which brought `intern`, the class designator's
  dispatch and the array types' arms into every module printing an object: 10-47 KB of wasm and
  5-24 KB of a jar for each of the 12 such programs of `examples/java` (2026-12-10; `shop` at
  Preview 1 +4.9 KB raw, -3.6 KB gzip: its data fell under `WasmDataPack.MIN_SAVING`). Pinned by
  java-spec `a-nested-class-is-static-or-holds-the-instance-around-it`. `extends` is
  `:include`; a field named as one above it is the slot `name%n`
  (`JavaClass.Field.slot`), the static type it is read through picking the accessor (`super.x` is
  `this` typed as the class above). A constructor doing nothing is never called.
- **A structure's header ends `(:%unnamed-miss)`** ([defstruct.md](defstruct.md), "Accessors
  check their object"; 2026-12-10): a field read or written through null is the table's
  `NullPointerException` whatever the field, so no accessor's failure names it or its class. What
  is no object and not null (a value an unchecked cast let through, a Lisp caller's) is
  `RuntimeException: slot: The value X is not of type STRUCTURE-OBJECT`. Measured
  (`--optimize=closed`, raw / gzip -9): the rest-controller Worker 5,384,146 / 1,580,883 ->
  4,870,494 / 1,451,827 (functions 20,214 -> 17,137, globals 14,781 -> 10,272, data 1,824,564 ->
  1,537,650 B), its `WebMvcApplication` 6,375,603 / 1,837,417 -> 5,743,856 / 1,690,612,
  hello-mvcfn-spring 5,201,103 / 1,538,607 -> 4,706,777 / 1,412,318, lite 531,955 / 175,271 ->
  499,171 / 166,615, spring-di (default level) 4,170,427 / 1,470,936 -> 3,942,156 / 1,378,363.
  The 31 Java examples at the default level: -877,929 B raw together, none larger with gzip;
  `java/shop` (+10,227 raw, -1,857 gzip) and `wit/sockets/Echo.java` (+12,263, -616) are larger
  raw because their data fell under `WasmDataPack.MIN_SAVING` and is no longer packed. The
  Worker's first request under node 24 (seven fresh processes, medians, a loaded machine): 462 ->
  448 ms wall, 1,106 -> 1,049 ms process CPU.
- **Names** (`JavaNames`): verbatim when holding an ASCII lowercase letter, else `j%` + the name,
  so `T`, `NIL`, `LIST`, a class `A` never meet the pipeline's. A class's Lisp name is its
  qualified name, a `java.lang` class's its simple one; a program's class named as a `java.lang`
  class it uses is refused.
- **The program is closed, so a call is direct when it can be**: one body under the receiver's
  static type is a plain call, several a `cond` over the structure predicates, deepest owner
  first, ending in `%java-no-receiver`; a receiver that can be a lambda is tested by `functionp`
  first ("Lambdas" below). `super.m()` and a `private` method are direct.
- **Overloads** go by the arguments fitting with no boxing, else with it, else as variable arity
  elements, then the one whose parameters convert to every other's, else
  `reference to .. is ambiguous`; a lambda and a method reference wait for the chosen parameter's
  type ("Inference" below).
- **Constants** are folded as the language computes them: a constant variable is its value at
  every read, whatever the order of the classes; `char c = 'a' + 1` is a `char`.
- **Static initialization: at first use where it shows, before `main` where it cannot**
  ("Static initialization" below).
- **An exception is one condition type holding the object** (`%java-throwable`), its `:report` the
  program's `Throwable.toString()`, `finally` `unwind-protect`; what the run time raises is
  converted AT THE CATCH ("Exceptions" below).
- **The program runs inside
  `(%reporting-uncaught #'%java-uncaught-line (%host-exit 1) (%initialization) (main))`**: what
  nothing caught is a JDK's line, the pipeline's location lines under it and status 1 on four
  backends, no handler holding the condition; `%initialization` only where a class is initialized
  before `main`.
- **`instanceof` / a cast**: a class is its predicate, an interface the generated `Iface%is` (its
  topmost classes', library values' and lambdas' predicates). A cast to a type variable tests its
  bound, to a parameterized type its class, none where only type arguments tell it from no cast;
  `instanceof` a type the erased program cannot answer is javac's `X cannot be safely cast to Y`;
  a failing cast throws `ClassCastException()`. To `int[]`, `byte[]`, `float[]`, `double[]`,
  `boolean[]` from a non-array type it is `typep` of the element type, to another array type or
  from one `%java-array-is` over the class a widening recorded, with no store check ("The class of
  an array" below, measured there).
- **`Object`'s methods** through a type none of whose classes declares one are the program-wide
  `%string` / `%equals` / `%hash` (the declaring classes deepest first, then `%java-to-string` /
  `-equals` / `-hash-code`; a structure's identity is a number an `eq` table keeps from the first
  ask). `super.toString()` / `.equals(o)` / `.hashCode()` with no class above declaring it is the
  run-time function on `this`, `super.getClass()` (`Name.super.getClass()` too) `getClass()` of
  the object (`askedForItsClass`), a class read like any other. **A
  class compared with a class, or asked its name, is its name**: compared (`==`, `!=`, `.equals`:
  `equal` binary names, `JavaLowering.sameClass`) or before `.getName()` / `.getSimpleName()`,
  `getClass()` and a class literal make no object, elsewhere the class object ("A class as a value"
  below) -- the `equals` an IDE writes (`getClass() != o.getClass()`), the one use a probe of
  everyday code met. `==`'s `incomparable types: Class<..> and Class<..>` is javac's over the 16
  shapes asked but one: an interface beside a `final` class not implementing it is compared.
  `Name.class::isInstance` / `::cast` test / cast their argument, the literal never lowered.
- **A class of Java source stands under `Number`, which stays an intrinsic**: a class extending it
  keeps `superclass == null` and names it in `JavaClass.intrinsicSuperclass`, which only the TYPE
  relations read: no structure included, no constructor called, no body inherited. Rejected:
  `superclass` set to the intrinsic (the 60 other walks of `superclass` would each learn that a
  class above can have no structure), and `Number` as Java source with the boxes under it (a box
  is a Lisp value: every `instanceof` and member through `Number` would pay where no such class
  is). Only where the program can hold such an instance (`isExtended`) does a call of one of the
  four abstract members through `Number` dispatch over the made classes, deepest first, then the
  boxes' form (`|Number.intValue()%v|`); `instanceof`, casts and patterns ask `|Number%is|`,
  `Object`'s three go to `%string` / `%equals` / `%hash`. A program with none is byte-identical
  (`Plain`, `Count`, `examples/java/shop`; `sizes/` of the k08 artefacts); a class of its own took
  `Plain` from 126,407 to 132,331 B of wasm. One of the four left out is javac's
  `.. does not override abstract method doubleValue() in Number`. `AtomicInteger`, `AtomicLong`,
  the adders and accumulators extend it in the library's source. Pins: `standalone:` case
  `a-class-of-java-source-stands-under-number` (a file of its own, keeping the corpus program's
  plain lowering), `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (both
  lowerings of one source), `refused:` case
  `a-class-under-number-declares-the-members-it-leaves-abstract`.
- **The intrinsic classes are `final` but `Object` and `Number`** (`JavaIntrinsics.Builder`), as
  the JDK declares them: extending one, by a class, a local or an anonymous class, is javac's
  `cannot inherit from final Integer` (all eighteen asked), no unsupported construct. Pin:
  `refused:` `a-local-class-extending-a-final-class-of-the-jdk`.
- **The abstract method a class leaves out is named as javac names it** (seven shapes asked): the
  one declared LAST in the first type having one, superclass chain before interfaces; `super.m()`
  of an abstract method says `in <class>`.
- **An intrinsic class counts in a dispatcher and an interface test only where the program can
  hold its values** (`JavaClass.held`: named by a program's declaration, a lowered body or a
  boxing), not by being in the table, which library member types fill (`Collection.stream()`
  reaches `Double` through `Stream`, `DoubleStream`): every program with a collection would carry
  a `FLOATP` arm and `%java-double-compare` in `Comparable%is` and `Comparable.compareTo(Object)%v`
  (`examples/java/shop` 328,194 -> 328,869 B of wasm without the flag, 328,252 with it, the rest
  being `compareTo`'s null test). `StringBuilder` and `StringBuffer` are `Comparable` to their own
  class (k21): a program holding builders and dispatching `compareTo` gains their arm (the shop
  319,385 -> 319,753 B), any other is byte-identical.
- **A simple name finds what a class HAS, not what a class above it declares** (JLS 8.2,
  `JavaLowering.inherits`): a `private` member, and from another package one neither `public` nor
  `protected`, is no member of the classes under it, so the name goes on outward (`use(name)` in a
  `new Thread() { .. }` reads the local, not `Thread`'s private `name`). With nothing else of the
  name, a field is javac's `x has private access in A` /
  `is not public in A; cannot be accessed from outside package`, a method `cannot find symbol`
  (asked of javac: the corpus's two `refused:` cases).
- **The string model: a string's elements are code points** (the host CHARACTER); `hashCode` is
  the specified number over the UTF-16 form. The host's `princ` of a double IS the language's text
  but for the exponent letter (measured 2026-11-17: 628 doubles, four backends).
- **`indexOf(int)` and `hashCode` call no generic helper a character** (2026-12-15). `indexOf(int)`
  asks `%string-search` for the character's one-character string; a code outside 0..0x10FFFF is -1,
  as `lastIndexOf(int)`'s (both raised `CODE-CHAR`'s type error). wasm decides every two strings
  between bounds inside the hay; the JVM declines a character vector (a string a program built) and
  the interpreter anything but two `LispString`s, so a `position` answers there
  (`#-rontolisp-wasm`). **Trap**: a decline taken as -1 lost 12 matches of the java-spec corpus's
  190 declines on the JVM, and `JavaBeansDescriptorCase` failed with an NPE. `hashCode` is a loop
  of `%string-code` over `h` declared `(signed-byte 32)` and wrapped by `%mask-signed-field`, which
  both compilers keep raw. Measured on `rest-controller`'s Worker (`--optimize=closed`, node 24,
  10-12 fresh processes each, medians, load 6-30): first request 183-190 -> 176-186 ms, the next
  10.5 -> 9.8-10.0, a warm one 1.21-1.28 -> 1.14-1.20; wasmtime, 20,000 `hashCode`s of 280
  characters 0.32 -> 0.19 s, 60,000 `indexOf(char)`s 0.45 -> 0.07 s;
  `FetchSpecE2eTest#javaHttpServer` (`spring`, `rest-controller` only) 146.0 -> 137.2 s. Sizes: no
  wasm module of a Java example grows (Preview 1, component, `--no-wasi`: 0-1,653 B smaller);
  `.class` 0-1,216 smaller but for `wit/sockets` +616 (it carries `_strSearch` and the fallback's
  `position`) and the main class of `shiori` +229 and `spring-di` +244 (their parts -1,076);
  `--no-gc` `indexOf(int, int)` +34 B and `lastIndexOf(int)` +41 (the range test), `hashCode` -22.
  The closed Workers grow by the range tests: `rest-controller` 3,192,853 -> 3,192,899 B (the tests
  alone 3,192,893), `hello-mvcfn-spring` 2,671,620 -> 2,671,674 (2,671,659). size-report's Java
  Workers (`--optimize=size`) grow +56 to +69 B, the range tests +35 to +52 of it: there the
  search's call is +13 to +19 against the `position` they keep, the hash -10 to +13; its Lisp
  modules are unchanged. **Rejected**: `search` in place of the primitive (the Workers +731 and
  +582 B); a `position` after it on wasm too (+87, +95); the hash through `(char-code (char s i))`
  (the closed Worker 16 B smaller and its first request 5-19 ms shorter, but every other module 18
  B larger and the loop 0.27 s against 0.14).
- **Where a program starts** (measured against a JDK 25 source launcher): the file's first type
  when it has a `main`, else the class named as the file and no other; `main(String[])` before
  `main()`, declared or inherited, not private; an instance `main` runs on an instance of the
  class DECLARING it. The array is the program's command line past its name,
  `(coerce (cdr (%host-argv)) 'simple-vector)`: `--`'s arguments on the interpreter, the host's on
  the JVM, wasm, the component and `--native`, nothing on a `--no-wasi` module -- read only where
  `main`'s body names its parameter (`readsItsArguments`), else `(vector)`, the module
  byte-identical with no argv import (measured 2026-11-24: reading them costs a program printing
  its arguments 19,893 -> 23,519 B of wasm). With no `main`, the `@WitExport` classes of its
  source tree are a component's entry points (l85, the user's decision of 2026-11-24 that the
  premise of a `main` goes: "WIT exports" below); with none of those, a `--no-wasi` or `--no-gc` module
  exports the public static methods of the class it starts at ("A reactor of public static
  methods" below); every other target refuses it.
- **Lowered until the class table is still**: a library class is read where a body first names
  it, possibly after a call whose dispatch it changes, so `JavaLowering.lower` starts again
  whenever a pass moved the table's version.

## A program of several files (2026-11-17, j74)

- **Found where first named, as a source launcher finds them** (measured against JDK 25's
  `java app/Main.java`): a name the table and the library miss reads
  `<root>/<package>/<Name>.java` (`JavaFiles`), the root a `../` per name of the starting file's
  package; a file read adds all its classes. A file not declaring the class in the package its
  path spells is `bad source file: .. file does not contain class p.Q`, a starting file whose
  directories do not spell its package
  `end of path to source file does not match its package name p` (the launcher refuses a single
  file so too). `-e` reads no other file.
- **The unit of lowering is the program**: a class found moves the table, so the pass is lowered
  again and calls and dispatch sets see every class of every file, each lowered whole and located.
  `(load "app/Main.java")` runs the program as `rontolisp app/Main.java` does, on both paths; a
  file with no `main` is refused as an entry. Two loads sharing a class are two closed programs,
  the second defining the shared names and dispatch sets again.
- **Imports**: a single-type import of the program's class is resolved where written (javac's
  `cannot find symbol` there), one of the library where used, so a program holds only the library
  classes it uses; a static import is checked where written (`cannot find symbol: static m`,
  `cannot find symbol: class C`), and an unqualified call no class around has a method of takes
  every single-static import of the name together. `import p.Outer.Inner` is the member type under
  the longest prefix that is a class (`JavaClasses.canonical`). Trap: a file's member classes are
  declared before its imports are looked for, else a record component of the imported type is
  `cannot find symbol: class Inner` where a body, lowered later, finds it. Pin:
  `JavaLoweringTest#aProgramOfSeveralFilesIsReadFromItsSourceTree`.
- **Access across packages** (`JavaLowering.checkAccess`), on the program's classes only: a
  non-`public` class from another package, a member with no modifier and a `protected` one from
  outside its package and subclasses are javac's errors
  (`X is not public in p; cannot be accessed from outside package`,
  `m() has protected access in C`). Not checked: the receiver rule of a `protected` instance
  member, a `protected` constructor reached by `new` from a subclass (`deviations.md`).
  **A method the call cannot reach is no candidate where another of its name is**
  (`accessible`, JLS 15.12.2.1; a constructor's: `reachable`), in a library's code too: a
  private `told(String)` of the class above took a call meant for a public `told(Object)`
  (Spring Boot 4.2.0, 2026-12-13). Where none is reachable the one picked is refused by its
  access.
- **A member type is inherited as JLS 8.5 says** (`JavaClasses.inherited`, 2026-12-13): no
  private one -- inside one top-level class neither (JDK 25, probe `members`) --, none of package
  access from another package; so a simple name means the class further out or imported, as
  javac reads it. Not asked of the subset's own library, whose classes trust each other.
  Pinned with the candidates: java-spec `a-program-of-several-files-finds-its-classes-by-package`
  (`Under`, `Below`).

## A library from the source path (2026-11-19, k24)

**Invariant: a library a Java program uses is its SOURCE, lowered with the program on every
backend as far as the program reaches it; what the program reaches and the subset lacks
is no error until it runs: the statement naming it warns where the program is compiled and
throws a JVM's link error where it runs (l86, below). Never refused where a class is read; in
the program's own files refused where written.** Asked for YAVI
("YAVI compiled to wasm" below).

- **Source, not bytecode**: a dependency's `-sources.jar` (or a directory) is read through the
  program's `JavaFiles`, one lowering for the four backends. Rejected: a `.class` front end -- a
  second front end with its own semantics (erased generics, no constant folding as the language
  computes it, `invokedynamic` lambdas and concatenation, synthetic bridges), a second leg for
  every corpus case, and a jar calls the JDK by descriptor where the library here is found by
  source name and static type; it would add only jars shipping no sources (YAVI and jspecify both
  publish one). A class with no source at all -- one a generator wrote where the program is
  built -- is read from its class file ("A class no source declares: its class file").
- **Surface**: `--java-source-path DIRS-AND-JARS`, `--java-source-dep G:A:V` (`cli/JavaSourcePath`).
  **Not `--java-dep`**, class files for the host's class loader, refused with a `.wasm` output and
  copied beside a compiled jar: a source-path library is compiled INTO every output, and one flag
  for both would have a jar carry classes its program never calls
  (`JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath`). Coordinates resolve
  through `am.ik.maven` to the runtime class path's `sources` jars; a NAMED coordinate without one
  is refused, a transitive one warned (javac needs only its class file; the program may never
  reach it). The Maven plugin's `wasm` goal passes a project's dependencies (`jvm-export.md`, "The
  plugin's `wasm` goal"); `-e` and a session read the roots. **The playground has none**: its files
  are text (`rontoPutFile(name, content)`), it has no resolver; its uploads are the program's
  source TREE ("The playground's uploads" below).
- **A program's file wins**: `JavaClasses.programClass` asks the source tree, then the roots in
  order (javac's source-path order); a class of a JDK's packages is looked for on neither.
- **Three origins** (`JavaClass.Origin`): `PROGRAM` lowered whole, located, checked; `LIBRARY` (the
  jar's own) lowered as reached, trusted, not located; `DEPENDENCY` lowered as reached, LOCATED
  (an uncaught exception's `at`: `geo-sources.jar!/geo/Table.java:52 in geo.Table.row(Object)`),
  access-checked, but not for what a compiler checked (`@Override`, abstract methods left out, the
  flow, `throws`, type-argument bounds, warnings).
- **A class nobody has is a name until reached** (`JavaClass.absent`): a class a dependency's
  DECLARATION names that is missing, lacking from the subset or refused in its own file is a
  `JavaClass` holding the refusal, outside the table, standing in member types where identity is
  enough (a method taking a `java.util.SplittableRandom` stays an overload); asking what it is made of
  throws `JavaClass.Absent`, the refusal at the asking expression, and a class whose supertype is
  absent is withdrawn (javac's `class file for X not found`), and so is a class read under
  it meanwhile (its file read while the withdrawn one's members were: a JVM loads no class
  whose supertype it cannot load; `JavaClasses.withdraw`, which also takes it out of
  `lambdaTargets`, `made`, `used` -- left there, a whole-program walk asked it
  `isSubclassOf` and the `Absent` escaped as `library/java/util/HashMap.java:1:1: ..`). A
  reached BODY names one as a name too ("What a library's body names that the subset
  lacks" below). Rejected: dropping a member whose
  signature does not resolve (a lost overload can change a call's pick: `f(null)` beside
  `f(Object)`), and refusing the class (YAVI's `ValidatorBuilder` named `java.time` in its
  `constraint` overloads while the library lacked it: no program would have got past it).
- **A method of an interface overrides the one of an interface above it among a class's
  supertypes** (JLS 8.4.8), whichever the walk met first (`JavaLowering.methods`,
  `overrides`): Byte Buddy's `InDefinedShape.AbstractBase` calls `getDeclaringType()`, which
  `MethodDescription` declares returning `TypeDefinition` and `InDefinedShape` returning
  `TypeDescription`; the first met gave `incompatible types: TypeDefinition cannot be
  converted to TypeDescription` once `InvocationHandler` let Byte Buddy be reached that far
  (2026-12-01, n47).
- **A class's supertypes are read ahead of its turn** where a member type it would inherit is
  looked for (`JavaClasses.supertypesRead`), as a compiler completes a class where first
  needed: a file read while another is declared names a type inherited through a class of
  that one (Byte Buddy's `TypePool` extends `Generic.OfGenericArray`, `Generic` inherited
  from `TypeDescription`, read while `TypeDescription.java` is). Before, it was `cannot find
  symbol` and a dependency's file was withdrawn for it. A refusal there is left to the
  class's own turn. Pinned: java-spec `a-program-of-several-files-finds-its-classes-by-package`
  (`kinds.Pool.Typed.Arr`).
- **Declared whole, lowered as reached**: a class named is parsed and its members' types resolved,
  reading the files they name: the classic YAVI program declares 171 of 380 files (24,858 of
  183,636 lines), the schema one 327 (175,141 lines) in 1.7 s, all 380 parse in 0.76 s, so
  resolving a member's types only at its lookup was not needed.
- **No cache of a library's lowering: the backend dominates** (2026-11-29, one `-o X.wasm`
  compile, wall clock, 64 cores; phase times by `System.nanoTime` exclusive of nested phases):

  | | wall | wasm backend | `expand` | Java read | of it DEPENDENCY: parse / declare / lower+clinit | LIBRARY (the jar's Java): parse / declare / lower |
  |---|---|---|---|---|---|---|
  | `Member` (classic, 616,930 B) | 9.9 s | 4.9 | 2.1 | 2.3 | 0.16 / 0.17 / 0.38 | 0.41 / 0.17 / 0.37 |
  | `Booking` (schema, 951,791 B) | 16.8 | 6.5 | 2.65 | 7.0 | 0.63 / 0.38 / 1.69 | 0.46 / 0.22 / 1.14 |
  | `examples/java/shop` | 7.0 | 3.4 | 1.6 | 1.4 | -- | 0.36 / 0.16 / 0.25 |

  `generated` (dispatchers, interface tests) 0.14 / 1.35 s, program-wide. A cache of a
  member's lowered form would save at most its lower+clinit, 4 % / 10 %; parse and declare stay
  (the program is typed against the library's declarations) and so do `expand` and the
  backend, which take YAVI's forms with the rest. And a member's form is not a function of its
  source: it reads program-wide facts that grow as the program is reached (`isLive` under
  `makesUnder`, `formatConversions`, `held` intrinsics, `arrayTypes`, the session), so a key
  would have to record each fact a lowering read, and a missed one gives wrong bytes silently.
  Compile time is the wasm backend's and `expand`'s (70 % / 55 %).
- **Annotations** ("Annotations" below): a dependency's annotation whose type is on no root is
  dropped, as
  javac silently reads a class file whose annotation type is off the class path (jspecify is
  `provided` in YAVI's pom, not in the graph).
- **A class in the file of another class is found** (`JavaClasses.declaring`), as through the
  library's jar: on JDK 25 `lib.Uses` calling `Hidden` of `lib/Lists.java` is `cannot find symbol`
  under `javac -sourcepath src` and the source launcher with `lib/` in its tree, compiles and runs
  against the jar of the library compiled whole, and `lib.Hidden` named by a program against that
  jar is `Hidden is not public in lib`. So a ROOT is searched, the program's source tree not (the
  launcher's rule). Not `public` (JLS 7.6), such a class is in its package's directory, whose
  files under every root are searched once by keyword for the names they declare
  (`JavaParser.declaredNames`; a jar opened once a package, a zip per entry costing ~0.1 s); only
  a file spelling the name is lexed for a top-level declaration. Nearly every package reached is
  searched (each simple name is first a miss in its package: `am.ik.yavi.core.String`). Rejected:
  lexing every file (YAVI's 380, 8.8 MB: 354 ms cold), a scan by characters (305 ms); the keyword
  search takes 75 ms, leaving `Booking`'s 5.6 s lowering and the modules (`Booking`, `Member`) as
  they were.
- **Resources**: a sources jar holds them (maven-source-plugin packs `src/main/resources`: YAVI
  0.18.0's `META-INF/services/..Processor` and native-image `reflect-config.json`, netty's
  `META-INF/native-image/..`); "Resources" below.
- **What a library's body names that the subset lacks: no error until it runs** (2026-11-25,
  l86). A JVM links a class's code to what it names where that code first runs, and libraries
  count on it: pgjdbc guards optional JDK modules by catching `NoClassDefFoundError`, AssertJ
  names `java.text`, `java.lang.management` and Byte Buddy in code no check of l81's probes
  runs. So, in a DEPENDENCY's body only (not the program's files, not the library's own
  source, not during a census):
  - a class name nobody has is a name (`JavaClasses.require`, as in its declarations);
  - **no value is of such a class**: a type test is false, the operand still evaluated, a
    cast lets `null` alone through (`instanceTest`), a `catch` clause of one is dropped
    (`attempt`). JDK-faithful for a JDK class the subset lacks, which no value can be; for a
    class absent where the program runs a JVM throws `NoClassDefFoundError` at a non-null
    `instanceof` instead;
  - what asks what such a class is made of (`JavaClass.Absent`) or names a JDK class or member
    the library lacks (`JavaClasses.Missing`, `NO_CLASS` / `NO_METHOD`) makes the STATEMENT
    throw `NoClassDefFoundError` / `NoSuchMethodError` where it runs, the refusal's words its
    message (`JavaLowering.deferred`): a statement of `sequence` (the condition of a block's
    last `if` whose branch exits too, which lowers the rest inside it: missed, the whole
    method threw), a local's initializer, a field's (`initialValue`), a lambda's expression
    body (a library's `ThreadLocal.withInitial(() -> new SimpleDateFormat(..))` is no throw at
    class initialization), a method whose lowering refused outside its statements
    (`throwing`; a constructor's refusal stands). A class literal of such a class asks it,
    as a JVM's `ldc` loads it. Any other refusal is a gap of the front end and stands;
  - the throw is a visible effect: a static initialization that may throw one is LAZY
    ("Static initialization"). Without it AssertJ's `Assumptions`, with Byte Buddy on the
    path, initialized before `main` and threw, where a JDK never loads the class;
  - **the compilation warns of each statement** (`JavaWarnings.deferred`): `warning: <file>:
    <line>:<col>: <refusal>; where it runs, it throws java.lang.NoClassDefFoundError` and the
    `reached through` lines, after javac's warnings, each once; a lowering that is dropped
    takes its own back (`Standing.deferred`). The default text prints the program's own
    files and the library statements its classes reach in one step (a method they call, and
    a member reflection describes), then `warning: N statements of the libraries the program
    uses throw where they run` for the rest (2026-12-15: spring-boot-webmvc 584 statements,
    20 detailed + 564 counted per `wasm` execution, 100 maven lines instead of 1450;
    spring-di CLI 154, 3 detailed + 151 counted, 5 stderr lines instead of 1650; yavi none).
    The uncapped list is `Java.WarningSink#full`, CLI `--warnings-file FILE`, the plugin's
    `target/rontolisp/<output>.warnings`; the plugin sends lines to Maven `[WARNING]`
    through `WasmSourceCompiler.warnings`;
  - **reflection over a member whose types name such a class** (a method listed or looked up
    by name, a field, a constructor: `JavaLowering.describedAbsent`) throws
    `NoClassDefFoundError` where the program asks for it, as a JDK's `getDeclaredMethods`
    does over a class whose member names one its class path lacks, and warns at the member.
    Trap: it was the `Absent` out of `generatedFunctions`, reported at whatever unit was last
    lowered (`library/java/io/StringWriter.java:1:1: the class java.text.SimpleDateFormat ..`):
    Commons Logging's `SimpleLog.getSimpleDateFormat()`, described because the repository's
    metadata names `SimpleLog`.
  - **also deferred** (2026-12-01, n47; a hard error before, each met in Spring): a method
    of a JDK class ABOVE a library's class the library lacks (`resolveClass(c)` in a class
    loader: `jdkDeclaring` asks `jdk-members.txt` which JDK class above declares the name
    with that arity, `ClassLoader.resolveClass(..) is not supported`); a field of a JDK class
    the library lacks (`Collections.EMPTY_SET`, `Integer.TYPE`: `NoSuchFieldError`, a class
    of the library now); a lambda or a method reference made for an interface that could
    not be read (`java.awt.event.ActionListener`: `presentTarget`, where it said `.. is not a
    functional interface`); an anonymous class of a class that could not be read (`present()` before
    `JavaClasses.local` registers it: registered, a whole-program `isSubclassOf` walk met
    it and the `Absent` escaped as `<last unit>:1:1`); the class of an array of such a class
    where the program asks arrays' classes (`presentElement` in `classValue` and
    `arrayClass`; escaped the same way from `classObjects`).
  - **also deferred** (2026-12-14, o34; an error before): a simple name of a library's file
    that nothing declares or imports by name, where every package the file imports on demand
    is a JDK's or one a root holds (`JavaClasses.platformMissing`): a JDK class the library
    was compiled against. Jackson's `CoreXMLDeserializers` imports `java.util.*` and
    `javax.xml.datatype.*`: `the class DatatypeFactory of java.util or javax.xml.datatype`
    (one JDK package: its qualified name). A package no root holds, or a module, imported on
    demand keeps the error: the name may be there where the program runs.
  - **also deferred**: a qualified name read as a value whose first name is no variable and
    none of whose prefixes is a class (`io.smallrye.mutiny.Uni.createFrom()` in spring-core's
    `ReactiveAdapterRegistry.MutinyRegistrar`): `cannot find symbol: class
    io.smallrye.mutiny.Uni`, a class the library was compiled against
    (`JavaClasses.unknownClass`, beside the JDK-package arm; the program's own files keep
    `cannot find symbol: variable io`). The class named is the whole qualifier (`a.b.C.f.g`
    names `a.b.C.f`): which prefix is a package, no root says. Pinned: the java-spec case below
    (`Linked.named`).
  - **Nothing after a statement that throws where it runs is lowered** (`statements`, as the
    `if` and local paths did): logback's `RollingCalendar` and Jackson's `DOMSerializer` call
    a `super(..)` the subset lacks, then read `this`, which was refused as before the
    supertype's constructor. Spring programs shrink with it (2026-12-14: spring-di -2,983 B,
    `rest-controller`'s Worker -10,643 B).
  - **Nor after a local whose initializer throws where it runs** (2026-12-22, `localVariable`,
    `throwingInitializer`): `declare` gave such a local the throw as its value and the rest of
    its block was the `let`'s body (spring-core's `MutinyRegistrar.registerAdapters`: two
    locals of `io.smallrye.mutiny.Uni`, then eleven statements). The fold cut that tail
    already; what lowering it registered stayed (class values, lambdas' classes, the classes
    used, a warning each). So a fixture pinning several refusals of one method keeps each in
    a block of its own (`lib.Kinds`).
  - **A lambda or a method reference whose function names a class GONE throws where it is
    made** (2026-12-22, `linksFunction`): what the interface's method takes and returns,
    erased, as the target's type arguments give it (`Function<Object, Publisher<?>>`, a
    wildcard's bound, an array's element). JVMS 5.4.3.5: the call site's method type and
    method handle resolve the classes of their descriptors. JDK 25, a probe of 30 shapes with
    the class's file taken away: `NoClassDefFoundError: Gone` where the lambda is made for a
    parameter or a return of the class through a type argument, `? extends` / `? super`, an
    array (`[LGone;`), a non-generic interface, a cast lambda, a nested lambda where the outer
    is called; MADE, and thrown where called, where only the body names the class, where the
    erasure does not (`Function<Object, List<Gone>>`) and for an anonymous class. Only gone
    classes (a JDK class the subset lacks is one a JVM has), dependencies only, not in a
    lowering that is dropped (`trying`, `Late.lowers`: a candidate not chosen would throw the
    statement), not a type an inference has still to find. **Not made** (a JDK throws, here
    the lambda is made): a method reference whose own method names the class where the
    function does not (`Supplier<Object> s = Holder::made`), a captured variable of such a
    type, an inferred type argument (`pass(() -> (Gone) null)`). Measured 2026-12-22, a
    library method of the three with the class's file taken away
    (`.todo/artefacts/o76-spring-s-rest-client-over-the-jdk-s-client/lambda-shapes`): JDK 25 throws
    `NoClassDefFoundError: org/marks/Gone` at each where it is made; here each is made
    (`made true`) and the compilation warns of none. Nothing the six served Spring programs
    answer shows one.
    Measured with `java.util.concurrent.Flow` added (2026-12-22, closed Workers by
    `mvn package`, raw / gzip -9; base a0434ae41 -> `Flow` alone -> + this rule -> + the
    local's -> as committed, the JDK's table with its new rows): hello-mvcfn-spring 926,035 /
    503,207 -> 927,673 -> 926,205 -> 925,915 -> 925,923 / 503,192; mvcfn-spring 1,846,305 /
    918,457 -> 1,846,978 -> 1,846,192 -> 1,845,632 -> 1,845,693 / 918,462 (gzip +5);
    rest-controller 2,137,532 / 1,059,033 -> 2,137,731 -> 2,136,622 -> 2,136,058 -> 2,136,048
    / 1,058,352; `spring-boot-webmvc` 5,011,998 / 2,458,091 -> 5,013,334 -> (not built) ->
    5,006,669 -> 5,006,859 / 2,454,469; hello-servlet identical. `Flow` made spring-core's `ReactiveAdapterRegistry`
    registrars real code where each statement threw (behind `REACTIVE_STREAMS_PRESENT`, which
    the fold does not decide where the class is initialized by a request: `ClassUtils.forName`
    asks `commonClassCache.get(name)` first, a `HashMap` walked for every key); with the two
    rules `FlowAdaptersRegistrar.registerAdapters` throws at its lambdas of
    `org.reactivestreams.Publisher` and `MutinyRegistrar`'s at its first local. Other targets
    (same builds): mvcfn-spring's default component 10,056,191 -> 10,024,568, spring-di
    3,544,146 -> 3,541,338 (component 3,556,594 -> 3,553,858), `spring-boot-runtime-hints`
    26,555,281 -> 26,452,000, spring-proxies 14,042,014 -> 13,990,829 (Worker 2,673,361 ->
    2,672,267), the Boot component 5,153,858 -> 5,146,868. Every Java example that reaches
    no Spring is byte-identical (the 22 poms and the size report's Java rows). **One grows**:
    rest-controller's `-Pwebmvc` Worker 2,433,250 / 1,207,956 -> 2,433,576 / 1,207,102 (+326
    / -854), 12 functions fewer: `Flow` alone +177 (two classes more in the class tables,
    `%class-annotations%placed` +120: the anonymous `Flow.Subscription` and the lambda's
    class `FlowAdaptersRegistrar`'s eager initialization makes), the two rules +89 where the
    ids they renumber re-encode the seven `_dispatch_*` selectors 50 to 131 B larger each
    (+498, [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "Sparse
    arity ladders") against 409 B less of other code.
    **Checked at request level** (2026-12-22, the merged tree, the native binary;
    `FetchSpecE2eTest#javaHttpServer` with `-Drontolisp.fetch-spec.profiles=spring` and
    `-Drontolisp.fetch-spec.only=<name>`, a program a run, the JDK the oracle, 0 failures
    and 0 skipped each): hello-mvcfn-spring 8 (1 request, 8 legs), mvcfn-spring 112 (14, 8),
    rest-controller 120 (15, 8), rest-controller-webmvc 135 (15, 9 with `jdk-aot`),
    spring-proxies 18 (2, 9). `spring-boot-webmvc`, a group of legs a run
    (`-Drontolisp.fetch-spec.legs`, [test-execution.md](test-execution.md)): 108 (12, 9), no
    failure, none skipped. Sizes do not show
    what a rule made throw: the served programs do, and a default run skips all six.
  Pinned: java-spec `a-library-s-code-naming-what-the-subset-lacks-throws-only-where-it-runs`
  (a JDK class the subset lacks in a type test, a pattern, a cast and a catch clause; a class
  the library was compiled against, absent where the program runs, thrown as under the JDK:
  `JavaSpecE2eTest` compiles a case's `provided:` apart, off the JDK leg's class path; a method
  the subset lacks never run), `JavaLoweringTest#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches`
  (the warning's words, the throwing function, the class withdrawn under another; `geo.Kinds`
  and `lib.Kinds` the n47 kinds; `geo.Dated` the o34 ones; `Linked.function` the lambdas of a
  class gone, the JDK leg their oracle).
- **Missing where the program runs (`JavaClass.gone`) vs lacking from the subset**
  (2026-11-30): a class no root has and no JDK package holds (`JavaClasses.NotFound`), or one
  under such a class, is GONE -- a JVM cannot load it either. A JDK class the subset lacks, or
  a library class refused for that, is absent but not gone: a JVM has it. Only gone classes
  drive the two rules below; the subset's own gaps stay statement by statement ("What a
  library's body names that the subset lacks"). Counting them too was rejected unmeasured on
  its blast radius: `jdbc-postgresql`'s `Tls.wrap` returns an `SSLSocket` as a `Socket`, so
  `Tls` would be refused and `Session`'s `Tls.of` throw uncaught.
  **A JDK's packages** (`JavaClasses.isPlatform`) are `java.`, `javax.`,
  `com.sun.net.httpserver.` and the other Java SE ones JDK 25's boot layer exports:
  `org.w3c.dom.`, `org.xml.sax.`, `org.ietf.jgss.` (2026-12-07). Before, a class of them was
  gone, so Spring's `XmlWebApplicationContext` (a `ResourceEntityResolver` passed as an
  `EntityResolver`) could not be linked and `FrameworkServlet`'s initializer, naming its
  class literal, threw. Pinned: java-spec `a-library-s-code-naming-..` (`geo.Entities`).
- **A NESTED class whose supertype is gone goes alone** (with the classes under it), as a JVM
  loads each class apart (probe: `.todo/artefacts/n33-nested-class-absent-supertype`); a
  top-level one still takes its file. **A nested class whose supertype the subset lacks
  takes its file, top-level class included, where a JVM loads it apart: decided by
  measurement** (2026-12-01, `.todo/artefacts/n45-nested-class-lacking-supertype`, the user
  documentation states it). Going alone too -- the condition in
  `JavaClasses.declareMembers` -- changes no output measured and costs the AssertJ case
  (`a-project-s-own-assertj-from-its-sources-jar-..`, 3.27.7 with Byte Buddy 1.18.3): it
  keeps `ClassFileLocator.java` (`ClassFileTransformer`), `ByteArrayClassLoader.java`
  (`URLStreamHandler`) and the dynamic type builders under them, so 16,548 methods are
  reached instead of 7,261 (Byte Buddy's 14,190 / 4,897), the interpreter 24 -> 65 s, a class
  79 -> 154 s and 13.8 -> 27.3 MB, wasm 76 -> 129 s and 6.35 -> 10.16 MB. spring-di +97,865 B
  (four nested classes: `java.beans`, `URLClassLoader`, `javax.lang.model`,
  `ObjectInputStream`), the other 31 Java examples and pgjdbc's `Ladder` the same bytes.
  `jdbc-postgresql`'s `AnyCertificate` stays in a file of its own: nested, the
  `examples/java/jdbc` component is 675,425 B and `Tls` is withdrawn (going alone, the
  1,024,155 B of a file of its own). **No static rule bounds that reach**: JDK 25 runs the
  case's test methods loading no Byte Buddy class, but where a `Configuration` is registered
  as AssertJ's service it runs `ConfigurationProvider.<init>` ->
  `Configuration.applyAndDisplay()` -> `Assumptions.setPreferredAssumptionException` ->
  `Assumptions`' initialization, which makes a `ByteBuddy` (367 Byte Buddy classes): a path
  of the program, decided by a value where it runs (spring-di's SpEL and CGLIB likewise,
  `.todo/n50`). The subset's reach takes it from `WritableAssertionInfo`'s constructor; its
  warnings carry no `reached through`.
- **A class a JVM refuses to link** (2026-11-30): a JVM verifies a class's whole code where
  it first links it, and the type checker's assignability loads classes (JVMS 4.10.1.2
  `isWideningReference`; 4.10.1.5 a handler's class to `Throwable`; 5.4 a class links its
  superclass and interfaces first). JDK 25's answers, one class per conversion, are
  `.todo/artefacts/n34-verification-loads`: a value of class type S taken as T != S loads T,
  and S too where T is a class; T = `Object` loads nothing (the Prolog would load S; JDK 25
  does not), an array store nothing, arrays element by element, a `catch` or `throw` its
  class; javac's choices count (a member call names the receiver's static type, a generic
  result is cast to its target, a local's declared type is checked at a branch in scope).
  `JavaClasses.links` asks it of a DEPENDENCY class where `lowerReached` first lowers its
  code or its static initialization, supertypes first, once a compilation:
  `JavaVerifier` reads every method's code among the classes known
  (`JavaClasses.known`: no file read, a single-type-imported or qualified name no root has
  answered as gone, `unfound`) and only where that met a gone class with no verdict reads it
  again declaring what it names -- a class meeting none never declares anything. A refused
  class is taken out with the classes under it (`unlinked`; a top-level one's file is not
  read again, `refused`), its reached methods and class values dropped. Its uses throw
  `NoClassDefFoundError` where they run, the program's own code included
  (`JavaLowering.deferred`: javac takes the program, a JVM throws where it runs), and
  `Class.forName` of its name throws where it initializes the class
  (`classInitializeFunction`'s arm). The warning's words: `the class X cannot be linked:
  <where its code needs it>: <why that class is missing>`; under it, `the class Y cannot be
  linked: the class X cannot be linked: ..`. **Where it runs the error says `the class X
  cannot be linked` and no more** (2026-12-22, `throwsWhereItRuns`; a class whose file was
  refused `the class X cannot be read`): the place and the chain are the warning's, as a
  JDK's message is the class's name alone (`NoClassDefFoundError: org/marks/Gone`), and a
  Spring program kept a message of 400 characters on average for each such class
  (hello-mvcfn-spring: 18 distinct, 7,281 characters, of its 69 messages' 12,135).
  - **Its class object is the class's still** (2026-12-22, `JavaClasses.loadedOnly`,
    `unlinkedOf`). A class literal loads its class and loading links nothing (JVMS 5.4,
    5.4.3.1; `ldc`, 6.5), and so does `Class.forName(name, false, loader)`. JDK 25, probe
    of a class whose verification needs a class taken away and of a class under it
    (`.todo/artefacts/o76-spring-s-rest-client-over-the-jdk-s-client/class-literal`;
    `Adapter`, `Guard`, `Watch` as in the corpus case): the literal answers its names,
    `getModifiers`, `getSuperclass`, `getInterfaces`, `isAssignableFrom` (the class under it
    too), `isInstance` false, `cast` of `null`, the array type's name, `toString`; the
    literal is the object `forName(name, false, ..)` finds; `forName(name)`,
    `getDeclaredMethods`, `getDeclaredFields`, `getDeclaredConstructors`, `getMethod`,
    `getDeclaredClasses` and a call are `NoClassDefFoundError`; `getAnnotations` answers. A
    class whose superclass is gone is `NoClassDefFoundError` at its literal, as before.
    Here the object is of a class STANDING FOR it, as `standIn`'s is for a JDK type the
    library lacks: its names, kind and the classes above it (each itself or its own
    stand-in), no declaration -- so every table over the class objects passes it by as it
    does a stand-in, `isStandIn` answers for both and no value is an instance. Its
    modifiers are the declaration's (`classModifiers`), `%class-initialize` and the member
    tables (`%class-members`, `%class-method`, `%class-field`, `%class-constructor`,
    `%class-declared-classes`) throw for it, `%class-annotations` answers none. **Trap**: the
    class itself in `made` (its declaration kept) escaped as `<last unit>:1:1` from the
    tables that ask no `reflected` first (`classVariableAnnotationsFunction`,
    `classConstructorFunction`), and `reflectsOver` made every statement calling
    `getDeclaredConstructor()` of any class throw. **Not a JDK's**: its annotations (none
    here), the type parameters and generic supertypes of a generic one (none, and the
    classes above as they are erased; a class with none answers a JDK's), a constant
    of it read by the program's own file (throws; javac inlines it), an array of it
    (throws; a JDK makes one), a name finding a class whose superclass is gone
    (`ClassNotFoundException`; a JDK `NoClassDefFoundError`). Why: with the names of
    "Reflection from reachability metadata" found, Spring MVC registers its Jackson advice,
    which asks `AbstractJackson2HttpMessageConverter.class.isAssignableFrom(..)` on every
    request. Pinned: java-spec
    `a-library-s-code-naming-what-the-subset-lacks-throws-only-where-it-runs` (the literal's
    answers, `Holder.loaded`, `Holder.initialized`, `Holder.literal`, the members).
  - **The classes declared in a refused class are classes of their own** (JDK 25, probe
    `unlinked`;
    2026-12-13): they link, and run until they touch the class around them. A name in one is
    asked of the class around first, which may declare it (`lacks`, `mayDeclare`: not taken
    from further out, nor from an import); a qualified name through the refused class means
    them (`JavaClasses.find`); the holder generated for an annotation on one imports
    statically through it (`staticallyImported`), and only an absent class has no annotated
    function (`classAnnotatedFunction`). Spring Boot's `Log4J2LoggingSystem.Factory` and
    `LogbackLoggingSystem.Factory`, services of classes that cannot be linked without their
    logging library. Pinned: java-spec
    `a-library-s-code-naming-what-the-subset-lacks-throws-only-where-it-runs` (`Guard.Made`,
    `Holder`).
  - **Read as far as the declarations type it**: a lambda's body against its function's type
    and what a method of a gone class returns are not read (the probe's `LambdaReturn`,
    `InstanceFieldInitializer`: JDK refuses, the subset links); a local is taken as stored as
    its declared type (`LocalNoBranch`: JDK links with no branch after it, the subset
    refuses).
  - **Cost** (one compile, 64 cores): 45 ms for 53 classes (the slf4j case), 83 ms / 132
    (YAVI `Booking`), 61 ms / 24 (`examples/java/jdbc`), 272 ms / 154 (the AssertJ case, 30 s
    compile); none read twice. Wasm byte-identical: YAVI `Member` and `Booking`, jmustache
    `Shelf`, `Reflection`, `Httpbin`, jdbc `Notes`, `Hello`, `shop`, the AssertJ case. Commons
    Logging without Log4j: `Log4jApiLogFactory`'s nested `LogAdapter` (extends Log4j's
    `AbstractLoggerAdapter`) goes alone, the class is refused at its first reach (its field
    takes a `LogAdapter` as Log4j's `LoggerAdapter`, `NoClassDefFoundError:
    org/apache/logging/log4j/spi/LoggerAdapter` on JDK 25), no warning, the same output;
    `examples/java/logging` 1,189,821 -> 1,190,407 B (`Class.forName`'s throwing arm).
  - Pinned: java-spec `a-library-s-code-naming-what-the-subset-lacks-throws-only-where-it-runs`
    (`Linked.under`, `Adapter`, `Guard`, `Watch`, `Holder`),
    `JavaLoweringTest#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches` (the words).
- **Rules of the language a library showed missing**, pinned by the fixture: an **exact method
  reference** naming a class counts in applicability by what its method returns (JLS 15.12.2.2,
  `JavaLowering.gives`: `Book::title` picks `constraint(ToCharSequence, ..)` among fifty overloads
  taking a function; an implicit lambda there is ambiguous under javac too); a **capture turned
  back into a wildcard keeps the bound it took from its parameter** (`JavaTypes.uncaptured`),
  a bound naming the capture itself with a wildcard in its place (JLS 4.10.5: an `EnumSet<?>`'s
  element is an `Enum<?>`, Jackson's `ClassUtil.findEnumType`; before, the capture had no
  member; java-spec `a-wildcard-is-captured-where-a-member-is-read-through-it`); a
  **permitted class in a file of its own** read during its `permits` clause is checked once the
  clause is whole; a simple name that is an imported class of a JDK's packages says
  `the class java.text.Normalizer`, not `cannot find symbol: variable Normalizer`. Found by
  AssertJ (l86): a **single-static import of a member of a class still being declared**
  (`Assertions` and `AbstractCharSequenceAssert` name each other; a program's two files too:
  javac takes it) is checked once the outermost declaration is whole, and a library's file is
  not asked, a compiler having taken it (`JavaClasses.importStatic`, the `waiting` checks;
  java-spec `a-program-of-several-files-finds-its-classes-by-package`, `Strings`/`Registry`);
  of **generic methods the most specific** is the one whose parameter types the other's type
  parameters, inferred from them, take within their bounds (JLS 18.5.4: `<T> k(T)` is not as
  specific as `<T extends Throwable> k(T)`, AssertJ's `assertThat` overloads; a method is not
  compared with itself; java-spec `an-overload-is-chosen-by-the-static-types-of-the-arguments`);
  an int **constant narrowed, then boxed** where it is assigned and fits (JLS 5.2: `Byte b = 1`,
  `return 0` from a method of `Short`; java-spec `a-box-is-its-value-but-a-long-s-and-none-is-null`).
  Found by Byte Buddy, wrong in a program's own files too
  (`.todo/artefacts/n45-nested-class-lacking-supertype`): a **member type a class has or
  inherits shadows the class's own name** in its body (JLS 6.4.1:
  `LazyAnnotationValue.ForMismatchedType` makes the `AnnotationValue.ForMismatchedType` it
  inherits; `JavaClasses.find`, `known`; java-spec
  `a-nested-class-is-static-or-holds-the-instance-around-it`, `NestedPool`); an **unqualified
  call is the innermost class's around it of which a method of the name is a member**, one a
  JDK class above declares and the library lacks included (JLS 15.12.1: `definePackage(..)` in
  a class nested in `ByteArrayClassLoader`; before, a method of the name further out was
  called; `JavaLoweringTest#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition`).
- **YAVI's source is not in the repository**; the fixture is a library written here
  (`java-spec.yaml` `a-program-uses-a-library-read-as-source-from-its-source-path`: `library:` is
  zipped to a sources jar for the four legs and compiled by javac for the JDK leg, `provided:` is
  what javac alone reads).
- **The second library: the Jakarta Servlet API 6.1 with the container of
  `servlet-httpserver/`** (`.kb/servlet-httpserver.md`, "What the rontolisp side needs"): one
  servlet reaches 61 functions of the API. The served corpus reads the API's sources jar through
  `am.ik.maven`, skipping where it cannot be had.

## Resources (2026-11-20, k53; a computed name, bundles, services: k58; URLs, a computed service: k69; directories, the playground's uploads, a bundle class only a computed name finds: k75; a computed name's constant prefix and suffix: l40)

**Invariant: a resource is found while the program is lowered, by the loader a source
launcher would give the class, and its octets travel in the output: a constant name's one
file where the call is, and for a name computed where the program runs every file its
loader may find, in one table the program carries (`JavaResourceTable`).** What a program
sees: `doc/en/java/index.md`, "Resources"; the differences: `deviations.md`. Read off JDK
25.0.5's `java -cp libcls app/Main.java`: with no `-cp` the default `.` is often the tree's
top, whose directory rule then answers (`../top.txt` found).

- **Two loaders**, the launcher's (`JavaLowering.loader`), measured: the program's finds a
  tree `lib/label.txt` before the class path's; a JDK class finds none
  (`String.class.getResourceAsStream("/top.txt")` is null); a loader finds no name starting
  `/`, nor a `..` out of a directory root; `getContextClassLoader()` is the program's, not
  the system's.
- **Lowering.** A class literal's lookup is answered where written (no class object made);
  any other receiver is told where the program runs among the classes under its bound
  (`byClass`), so a library's `getClass().getResourceAsStream("note.txt")` reads the
  SUBCLASS's package, as a JDK does. **The octets** travel as a text of one character an
  octet (`Resources.stream`), not UTF-8: one road for every file. A 200,256-octet resource
  adds 200,155 B of wasm if ASCII, 300,160 if random (a character above 127 is two in the
  string data), read back hash-identical on the four backends, NUL included; a program
  naming none is byte-identical.
- **Roots.** The tree is the entry's or the playground's uploads (an upload's octets its
  text's UTF-8), none for `-e`. The Maven plugin's `wasm` goal passes
  `${project.build.outputDirectory}` (`classesDirectory`) as the FIRST root, ahead of
  `<javaSourcePath>` and the sources jars: javac's class path order, holding the resources
  as the resources plugin left them (filtering, `targetPath`), which `src/main/resources`
  read in place would not; left out where it does not exist (before `compile`). Staleness
  (`WasmProgram`) covers every file of the tree and of a directory root; pinned in
  `MavenBuildE2eTest` (a filtered `app.properties`, changed, rebuilt).
- **A computed name: carried, not read where the program runs.** In a local repository's
  753 libraries (the k58 artefacts' `Scan.java`) 129 of 278 `Class.getResource*` calls name
  a constant, 69 a concatenation, 55 a parameter; 147 of 396 loader lookups and 31 of 110
  `ServiceLoader.load` calls a parameter; a parameter or a field bounds nothing. Rejected:
  reading the roots where the program runs (the Clojure front end's way, which it keeps: a
  Ring `:root` serves any request path), which a `.wasm` with no file system, a served
  component and a `.class` moved off the compiling machine cannot.
  - **What is carried** (`JavaClasses.carry`): every file of every root, and of the tree
    where the program's loader may be asked, in name order (not the host's), but those the
    user's page leaves out (a constant name still finds a `.java` file); past its bounds,
    `unsupported`: `a resource named where the program runs while the source tree holds
    more than 10000 files to carry` (a tree whose top is a home directory). A jar's `.kt`
    is left out as its `.java` is (2026-12-01): a sources jar's Kotlin source is a class
    file of the library's own jar, which a JDK running it has. Spring 7.1's sources jars
    carried 89,488 octets of `.kt` in 17 files (`BeanDefinitionDsl.kt` 54,848): spring-di
    -90,580 B of Preview 1. Pinned by
    `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath` (`Dsl.kt`).
  - **What a build left is carried only where the program names it** (2026-12-15): the files
    under `META-INF/maven/` (a jar's `pom.properties`, which a computed `getBundle` or name
    selected in every Worker) and the directories holding a `.class` file at any depth (where
    javac wrote the AOT sources' classes under `target/classes`) are withheld from the table
    unless a string constant of the lowered code names them
    (`JavaClasses.literal`, recorded in `JavaLowering.expression`'s `StringLiteral` arm;
    `JavaResourceTable.optional` / `text`): the constant contains the path (a pattern, a
    start), names a directory whole (`"org/app/"`, `"classpath*:org/app/**"`; not a word of it:
    `"org"` is in Spring's text), or is a directory the path is below (`"META-INF/"`). A
    package spelled with dots is no name: the constants are full of class names, and with
    that clause, or with "contains" for a directory, every class directory of the Boot
    Worker stayed (measured 2026-12-15). The sources of Spring 7.1, Boot 4.2,
    jakarta.servlet 6.1, Commons Logging and tiny-json write no such constant. A name read at run time from a file or a message has none of
    it and finds none of these; a session's table holds them all (a later buffer may name
    any). The listing of a kept directory still lists them. **Measured, not taken**:
    `META-INF/native-image/**` (`native-image.properties`) as a third kind: hello-mvcfn
    -spring's Worker grew +467 B with only those two dropped (+252 with both), -289 with the
    maven records alone; the module is not monotone in the table, so the kind is not
    withheld. Pinned by `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath`
    (a `--no-wasi` module: the default one packs its data, which breaks the text).
  - **A constant prefix and suffix bound it** (`affixes`: the constant text every value of a
    concatenation starts and ends with, however it nests); `concat`, a parameter or a local
    holding the concatenation bound nothing, and an empty prefix bounds no prefix (the name
    may start with `/`). Under a directory root only the suffix's last segment bounds: it
    resolves a `..` the computed part may hold (`"t/" + "../b" + ".txt"` finds `b.txt`, JDK
    measured). A session carries every file (its table is read once). A computed
    `getBundle` base name with no `Control` or module carries the `.properties` files under
    its prefix with `.` made `/` (the run time reads nothing else), and every bundle class.
    Measured (component, 2026-11-23): the WebMvc.fn page over
    `examples/java/mustache`'s templates is 1,405,976 B by `"templates/" + name +
    ".mustache"`, 1,405,861 by constant names, 3,243,344 by the `concat` form, which carries
    every file; the Java shiori's `web/Templates.java` computes its names so.
  - **The table** is one text the run time walks (`ResourceTable.find`). Rejected: maps
    parsed in a static initializer (`HashMap`, `ArrayList`, `Integer.parseInt`), 194,314 B
    of wasm for a program computing one name against 50,285 walking the text (43,195 by a
    constant name). A program computing no name has no `ResourceTable`.
  - **Where the program's own metadata declares resources, a computed name finds what it
    declares** (2026-12-07, native-image's rule): `resources` entries giving a `glob` (one
    naming a `module` or a `bundle` is not read), counted by `typeReached` as reflection
    entries are (`JavaClasses.countResources`, each pass; a count that grows selects
    again). "Own": the tree or a directory root; a jar's entries join only then,
    so a library shipping some changes no program. The glob is native-image 25.0.5.1's,
    probed (`.todo/artefacts/o04-webmvc-fn-on-spring-framework/probes/resource-globs/`): `*`
    within a segment, none included; a segment `**` any number of segments, at least one
    where it ends the glob (`g2/**` finds `g2/s`, not `g2`); `a**` is `a*`; `\*` a star,
    a `\` before any other character itself (`x\y.txt` finds `x\y.txt`);
    a leading `/` and empty segments dropped; a last `/` matches nothing; unescaped `?[]{}`
    or `***` refused at the build. A directory a glob matches lists every entry. Kept the
    JDK's: a directory's listing ends in a newline (native-image's does not), and a class
    loader's constant name finds its file (native-image's finds only a class literal's).
    Not made: native-image registers a class literal's constant name, so a computed name
    finds that file too; carried, the Worker's table held `mime.types` and three
    `.properties` files a second time (+33 KB), each already where its constant lookup is.
    A file whose name holds a `?` native-image does not find even under `**` (`h4/a?c.txt`);
    found here, as by the JDK.
    **No static bound reaches Spring's lookups**: the some 40 the hello world reaches take
    their names from configuration (`DefaultResourceLoader.getResource(location)`,
    `PathMatchingResourcePatternResolver.getResources(pattern)`, `ClassPathResource`'s
    `cleanPath`), so no constant start or end. The Worker's metadata names
    `DispatcherServlet.properties` and `META-INF/spring.factories` (what the
    `native-image-agent` traced a JDK run reading): the table 2,303,527 B -> 19,471 (the two and the `.properties` a computed
    `getBundle` carries), the
    module 18,413,359 -> 16,129,208 B, gzip -9 3,376,892 -> 3,079,503. Pinned by
    `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath` (`Found`, four
    legs; a refused glob; the jar's own entry).
- **`ResourceBundle`**, probed: a library's `getBundle` asks the system's loader, which
  misses the tree; one bundle a loader, name and locale (`getBundle(US)` and
  `getBundle(CANADA)` one object); a `PropertyResourceBundle`'s keys a `HashMap` copied from
  its `Properties`, a `ListResourceBundle`'s one of `contents.length` (3 keys in 4 buckets,
  not 16), `getKeys` its own then its parents' it lacks, `keySet` a `HashSet`; a missing
  key refused with the LAST class's name. The words: `Can't find bundle for base name B,
  locale L` (class name `B_L`, key `""`), `Can't find resource for bundle C, key K`. A
  session's `getBundle` carries every file: a later buffer may name any bundle.
- **`Properties`**: the orders (a `ConcurrentHashMap`'s keys of the capacity given,
  `propertyNames()` a `Hashtable`'s, `stringPropertyNames()` / `list` a `HashMap`'s, filled
  from the deepest defaults up), probed: 40 keys under six capacities, 300 under none, each
  candidate simulated over 40 keys. `load` / `store` are the documented grammar (the
  corpus's 53 lines), `store` by sorted key (JDK 18 on); a string's element here is a code
  point, so `load` joins an escaped pair into one.
- **`ServiceLoader`** resolves the providers where the program is compiled
  (`JavaLowering.services`); where each failure shows (an iterator's `next`, `hasNext`
  true; a stream's advance or `get`), a new instance every `get` and the two caches apart
  are a JDK's answers; `loadInstalled` and the platform loader find none. `provider` makes
  `Supplier` a lambda target (the maker is a raw lambda held as one), else a program whose
  only `Supplier` is a provider's fails in `get` (`get() has no implementation for its
  receiver`; pinned by `a-program-of-several-files-finds-its-classes-by-package`). A
  `Class<?>`'s service is told among those whose class the program has (`byService`): a
  `Class` object it holds is of a class it has. An interface is under `Object`
  (`isSubclassOf` answers false for it, which the bound check must not ask).
- **The JDK leg's default locale is `en_US`**: `JavaSpecE2eTest.runOnJdk` passes
  `-Duser.language=en -Duser.country=US`, the subset's `Locale.getDefault()`, so a line
  reaching the default locale (a bundle's fallback) is not the host's.
- **A resource's URL is a native image's** (decided 2026-12-14): `resource:/` and the path the
  launcher's URL ends with (below the tree's or a directory root's top, a jar's entry; a tree
  directory with its slash, a directory root's name resolved), not escaped; host and
  authority `null`, the port -1; `getResources`' i-th place after the first `#i`; a
  connection's length the octets, -1 for a directory. Read off native-image 25.0.5.1 against
  JDK 25.0.5.1's `java -cp` (probes and their output:
  `.todo/artefacts/o13-a-module-carries-no-path-of-the-build-machine/probes/native-image/`).
  **Why**: the launcher's `file:` / `jar:file:` name where the file is on the compiling
  machine, which a module carries wherever it runs -- the user's home and name in a deployed
  Worker, and other bytes from another checkout or local repository. A native image is the
  Java built in one place and run in another, and Spring runs there: what it does with a URL
  that is no `file:` is the connection's length, then the stream
  (`AbstractFileResolvingResource.exists` / `isReadable`, spring-core 7.1.0), never a file.
  Rejected: the launcher's form with a path made up, which no JDK answers; a prefix map,
  whose URL still names a directory no machine has. The JDK leg's lines differ (`image:` of
  `a-program-uses-a-library-read-as-source-from-its-source-path`). Not carried over: a
  native image reads a URL made again from its text (here nothing, below), its `toURI` of a
  name with a space answers (here `URISyntaxException`), and it does not find a name
  holding `#`. native-image 25.0.5.1 stops its build on a resource name past U+FFFF.
  - **The URL carries the octets** (`URL.located`); any other URL reads nothing, one made
    again from a resource's text included -- a table of URLs to octets would carry every
    constant read twice for a round trip a program rarely makes. The URLs' walk comes only
    with a URL of a computed name.
  - **`java.net.URL`**: the API documentation and 98 probe lines (corpus
    `a-url-is-cut-into-its-parts-as-a-jdk-cuts-it`) -- a JDK 25's protocols (`file ftp http
    https jar jmod jrt mailto`) and a native image's `resource`, refusals and parts; `equals` / `sameFile` compare the
    host's text ignoring case, not the user; `hashCode` our own; `URI.toURL` of a relative
    URI `URI is not absolute`. The checks are ASCII: `Character.isLetter` /
    `toLowerCase` pull the Unicode tables, 56 KB of wasm for a program asking one
    resource's URL.
  - **A module names no directory of the machine compiling it** (2026-12-14): no place's
    path in the table (the run time's `ResourceTable` walks kinds and files alone; a place
    holding none is not written), none in a URL, and a library's file is named in a
    position by its path below its directory root or after its jar's file name and `!/`
    (`SourceLanguage.javaFiles`), so a deferred refusal's message (`<jar>!/<entry>:<line>:<col>`)
    names none either. Before, the Spring Boot example's Worker held 56 absolute paths
    (10,857 B with what followed them), its component 86, `rest-controller`'s
    `WebMvcApplication` Worker 22, `rest-controller`'s 15, `hello-mvcfn-spring`'s 12; after,
    none, and two checkouts in two directories, with their SNAPSHOTs in two local
    repositories and `SOURCE_DATE_EPOCH` set, compile every Java Worker below and the Spring
    Boot example's Worker and component byte-identical. Raw / gzip -9, before -> after:
    Spring Boot Worker 6,128,889 / 2,209,294 -> 6,118,723 / 2,206,164, its component
    19,726,022 / 4,280,198 -> 19,714,620 / 4,279,033, `WebMvcApplication` 4,006,310 /
    1,500,754 -> 4,003,250 / 1,499,380, `rest-controller` 3,239,163 / 1,229,580 -> 3,236,993
    / 1,228,856, `hello-mvcfn-spring` 2,969,216 / 1,122,841 -> 2,966,279 / 1,121,508,
    `uploads-one-source` 374,375 / 155,657 -> 374,233 / 155,610, `hello-mvcfn-one-source`
    310,750 / 126,610 -> 310,693 / 126,564, `hello-servlet-one-source` 255,407 / 106,310 ->
    255,358 / 106,296 (the URL's escapes gone), `hello-java` the same bytes;
    `hello-session-one-source` 300,374 / 124,726 -> 300,297 / 124,840, raw smaller, gzip
    +114. Pinned by `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath`
    (two places, one module, no directory of the test's in it). Trap: `examples/java/shop`
    reaches no `URL` (no string of it in the module), yet `URL.java`'s change alone (bisected)
    reorders one function's dispatch, 208 B in place, same size and output; a Lisp program,
    `hello-java` and `http/Server.java` the same bytes.
- **A member class as a bundle** (`app.Outer$Texts`), probed: a public static one with a
  public constructor of no parameters; a non-public or inner one skipped, `app.Outer.Texts`
  none.
- **A directory**, read off JDK 25.0.5's launcher
  (the four backends print its every
  line but the listing's order): its stream lists `.java`, `.class` and dot names too; in
  the tree the top `""` is none (the loader's `""` is the first class path directory's), as
  is `sub/a.txt/`. Under a class path directory the URL keeps the slash the name ends in or
  a last `.` or `..` leaves, a FILE's too (`app/sub/l.txt/` finds the file); a name with no
  `..` is resolved by the file system (`a.txt/.` none: ENOTDIR), one with a `..` made
  canonical first (`a.txt/..` the directory); a `//` kept there (`lone//x`) is not carried
  over. A jar's directory, only where the jar holds its entry, reads as empty.
  Pinned by `JavaClassPathCliTest.aJavaProgramCompilesItsLibrariesFromTheSourcePath`, not
  `java-spec.yaml`, whose library is a jar on the subset's side and a directory for the JDK
  leg (`a.txt/..` differs there by design). A listing's order is the launcher's default
  locale's collation (`_u`, `.hidden`, `10`, `9`, `a.txt`, `Alpha`, `b.txt`); here the
  names' characters, fixed when compiled. A computed name carries a directory's listing:
  ~18 KB of names over 2,003 classes in 41 directories.
- **A bundle class only a computed base name finds**: the launcher compiles the class
  `getBundle` asks for, which nothing else named. `JavaClasses.declareBundleClasses`
  declares the tree's and the roots' classes that extend a bundle class by its simple name
  (a fixed point), parsing only a file whose text holds one of the names. Rejected:
  declaring every file -- a class of the program is lowered whole, so an unused file with a
  type error would refuse a program the launcher runs (probed: `Unused.java`). A
  2,003-class tree: 5.9 -> 6.0 s.
- **`ResourceBundle.Control`**, read off JDK 25.0.5 (pinned by the corpus's `controls()`,
  which logs every call): `getFormats` once, then for each locale from the target through
  `getFallbackLocale`: `getCandidateLocales`, the candidates from the LEAST specific up,
  each `newBundle` of each format until one is made, then `getTimeToLive`; a base bundle
  found earlier stands for a later locale's root; it stops at a bundle that is not the base,
  is of the locale asked, or of the only candidate. A kept bundle is not asked for again,
  whatever the `Control`; `getBundle` sets the name and locale of a bundle `newBundle`
  made; an exception `newBundle` threw is the refusal's cause; `getControl` /
  `getNoFallbackControl` answer one object a format list (another list:
  `IllegalArgumentException`); an unknown format `unknown format: x`. Not copied: a time to
  live other than `TTL_DONT_CACHE` keeps the bundle for good (`needsReload` never asked); a
  JDK's helpful `NullPointerException` texts. With no `Control` the walk runs on static
  defaults, holding no `Control` and no `catch`: 255,430 B of wasm, 268,514 with
  `Control.INSTANCE` as the default. A `Control` or a module carries every file and bundle
  class: a `Control` may name any (`toResourceName`, `toBundleName`).
- **`Class.getModule()`** is a native: as `ClassLoader.moduleOf(getClassLoader())` in
  `Class` it answered `java.base` for a program class, `byClass` telling a
  `getClassLoader()` in a body of `Class` over the type variable (not looked into).
  `getBundle` of `java.base` refuses (probed).
- **`Class.getProtectionDomain()`** (2026-12-13) answers one domain for every class
  (`ClassLoader.Domain`, made at the first ask): no code source, no class loader, no
  principal -- a JDK's answer for a class of its own; a class of the program has its
  directory or archive there on a JDK and the executable in an image (probe `Domain` of
  `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm`), which no target has.
  `CodeSource` is the type alone. Asked by Spring Boot's `ApplicationHome` (which catches
  `Exception`, not a refusal's `NoSuchMethodError`) and by CGLIB's `ReflectUtils`
  initializer. **Trap: `ProtectionDomain` names no `PermissionCollection`**: the type in a
  constructor's signature was read with `Class` and reordered the structures of 19 of the
  28 programs of the size corpus (the shop example +14 B); a JDK's constructors are left
  out, and the constructor of no parameter is the library's own. Sizes, raw / gzip -9: the
  23 programs without Spring byte-identical; spring-di 3,720,671 / 1,306,400 -> 3,720,601
  / 1,306,312, at `--optimize=size` 1,846,844 / 914,847 -> 1,846,828 / 914,774 (the
  refusal was longer than the answer); the Workers pay for the rest of `ReflectUtils`'
  initializer, which was cut at the refusal (312 B of code): hello-mvcfn-spring 2,968,962
  / 1,122,790 -> 2,969,217 / 1,122,814, rest-controller 3,238,827 / 1,229,761 ->
  3,239,158 / 1,229,553, its WebMvcApplication 4,005,949 / 1,500,041 -> 4,007,080 /
  1,500,877, where the fold of the start-up image, no longer
  cutting what follows the refusal, reaches two more functions and keeps two more globals
  (2,003 -> 2,005), one of them ASM's `MethodWriter.STACK_SIZE_DELTA` (808 B of data).
- **`Properties.storeToXML` / `loadFromXML`**: the API documentation, XML 1.0 and the
  properties DTD, every answer a JDK's (98 probe lines; the corpus's `properties()`): no
  `<comment>` for an EMPTY one, the entries in the table's order (not sorted, as `store`'s),
  what the charset lacks, past the first plane or a lone surrogate as `&#x..;` (UTF-8 too),
  a key or value no `String` refused before a byte is written (`ClassCastException: Keys and
  values in Properties must be Strings`), the stream flushed, not closed; the reader
  (`rontolisp.internal.PropertiesXml`) as lenient as a JDK's where the DTD is not (text
  outside an entry dropped, an entry inside an entry starting a new one, an entity no
  declaration names nothing in text, `&#0;` a NUL); refusals in the JDK's words after
  `jdk.internal.org.xml.sax.SAXParseException; ` (nothing after it where not well formed,
  as a JDK's parser says nothing there) and with no cause (a JDK's is its parser's
  exception).
- **Left** (`.todo/k95`, its locale bullet): the candidate locales of a script and a variant
  and the Norwegian and Chinese cases `Control`'s documentation states, once `Locale` has
  such locales.
- **Beside it**: a qualified name of a JDK package naming no class the subset has, read as a
  value (`java.util.ResourceBundle.getBundle("m")`), is refused as `the class
  java.util.ResourceBundle`, not `cannot find symbol: variable java`
  (`JavaClasses.unknownClass`).
- Pinned by java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
  (`resources()`, its JDK leg's library classes carrying the `library:` entries that are no
  `.java`; `computed()`, `bundles()`, `services()`, `urls()`, `directories()`,
  `controls()`), `a-deque-an-optional-the-utilities-and-the-older-classes` (`properties()`),
  `JavaLoweringTest#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition` (the
  qualified JDK classes), `JavaLoweringTest#aProgramOfSeveralFilesIsReadFromItsSourceTree`
  (more files than a program carries; a bounded name there carries what it may find),
  `PlaygroundReplTest#theJavaPickKeepsItsDeclarationsAcrossBuffersAndRunsAProgram` (an
  upload by a constant and a computed name),
  `PlaygroundReplTest#aClojureRequireReadsTheUploadedDepsEdnLikeEveryOtherRoute` (the
  uploads' directories to Clojure and Common Lisp).

## YAVI compiled to wasm (2026-11-20, k33)

**A program over YAVI (`am.ik.yavi:yavi:0.18.1`, Apache-2.0) compiles from the unpatched
coordinates and prints a JDK's lines on the interpreter, the JVM, wasm and the component,
in both of the library's styles** (`ValidatorBuilder`; the schema, `Yavi.schema()` ..
`fromMap`).

- **Reversible schemas** (`Yavi.reversibleSchema()`) need the upper bound of an argument's
  call, `this::name` ("Inference") and `java.util.IdentityHashMap` (YAVI's `PropertyView`
  keeps the descriptions it has seen in a `Collections.newSetFromMap` of one): java-spec
  `a-type-argument-is-found-from-the-arguments-the-target-and-the-lambdas`,
  `a-hash-map-finds-a-key-by-equals-and-keeps-the-order-a-program-sees`; used by
  `examples/java/shiori/src/main/java/com/example/shiori/book/BookDetails.java`.
- **The examples**, checked in `examples.yaml` on the four:
  `examples/java/yavi/src/main/java/yavi/Member.java` (the classic style, 639,061 B of wasm)
  and `examples/java/yavi/src/main/java/yavi/Booking.java` (a schema, 983,445), measured
  2026-11-22; YAVI is 6 % and 16 % of them, only what is called being lowered
  (`-Drontolisp.wasm.debug-func-sizes`).
  The runtime and **the regex engine, in every YAVI program** (130 KB, `regex-engine.md`,
  "Measured"), are 48 % of `Member`: a string constraint reaches `CharSequenceConstraint`'s
  three static patterns and `VariantOptions`' `replaceAll`; without the patterns the
  classic example is only 937 B smaller.
- **Split in YAVI by https://github.com/making/yavi/pull/604** (released as 0.18.1): 0.18.0's
  `core/UntypedInput` held every type YAVI reads an input as in one table and one method, so
  a schema paid for all (one of a string and an integer 1,144,352 B; -16.9 % without the
  types read from their text, the `Date` / `java.sql` arm and the `Year` arm, -22.3 %
  without the conversion through `BigDecimal` too). Added public API, nothing changed:
  `UntypedConversions` (one conversion a type) and `ValueValidator.untyped(Class,
  Function)` for the callers that know the type (`builder`, `arguments`). Measured
  2026-11-22: that schema -13.8 % (900,588 B), `Booking` -10.8 %, `Member` unchanged;
  `java.math` stays (21 KB: an integer may be a `BigDecimal` or a `double`). YAVI's
  `scripts/generate-args.sh` runs to its end only under bash 3.2 (5.1 and 5.2 stop early
  without failing) and needs `perl`.
- **A variable named `set` put the eval runtime in `Booking`**: both backends' gate counted
  any mention of `set`, `symbol-value` or `fboundp`, and `eval/uri.lisp` has a parameter
  named `set` (on wasm `_eval`, `_apply`, `_dispatch_spread`: 53,761 B). The gate asks
  whether the name is called, taken by `#'` or quoted, or a place written
  (`compiler/FunctionNameUses`).

## FastDoubleParser, which jackson-core shades (2026-12-22)

**Decided: the library has the four parsers of FastDoubleParser that Jackson calls
(`library/ch/randelshofer/fastdoubleparser/`: `JavaDoubleParser`, `JavaFloatParser`,
`JavaBigDecimalParser`, `JavaBigIntegerParser`, their documented parsing methods), the JDK's
parsers behind FastDoubleParser's names. The library's class wins over the source path
(`JavaClasses.qualified` asks the library first), so a `ch.randelshofer:fastdoubleparser` on
it is not read for them.** jackson-core 3.1.8's jar shades FastDoubleParser 2.0.1 (as
`tools.jackson.core.internal.shaded.fdp`; the published pom is the dependency-reduced one, the
jar's own `META-INF/maven/../pom.xml` names 2.0.1); its sources jar imports
`ch.randelshofer.fastdoubleparser` and holds none of it. Jackson 3's defaults take the fast
parsers: a fraction, a `BigDecimal` of 500 characters or more or through
`parseWithFastParser`, an integer past a `long`.

- **Measured** (`Probe.java`: a `Map` with `2.5`, `-0.0`, `1e300`; a `float`; an integer past a
  `long`; a 22-digit `BigDecimal`; `USE_BIG_DECIMAL_FOR_FLOATS`; a `byte[]` source. Its `.wasm`
  by `-o`, raw / gzip -9):

  | route | answers | `.wasm` |
  | --- | --- | --- |
  | nothing added (before) | `NoClassDefFoundError` at the first fraction; 51 library statements warned | 3,467,856 / 984,052 |
  | `--java-source-dep ch.randelshofer:fastdoubleparser:2.0.1` | refused where compiled: `cannot find symbol: variable FastDoubleSwar` -- its sources jar has `FastDoubleSwar.java` under `ch.randelshofer.fastdoubleparser/`, a module directory beside its `module-info.java`, not at the root | -- |
  | that sources jar unpacked, the module directory a second root | `double`, `float`, a short `BigDecimal` as a JDK; an integer past a `long` and a long `BigDecimal` `NoSuchMethodError`: `FastDoubleSwar`'s static initializer makes `MethodHandles.byteArrayViewVarHandle` handles | 3,576,767 / 1,018,693 (+108,911 / +34,641) |
  | the library's part | every line a JDK's; 42 statements warned | 3,471,499 / 985,323 (+3,643 / +1,271) |

  `spring-boot-webmvc`'s Worker (`mvn package`, each jar in a private repository): 5,011,998 /
  2,458,077 -> 5,015,992 / 2,458,923 (+3,994 / +846). A program naming none of the four is the
  same bytes (sha-256: YAVI's `Member`, `hello-java`'s Worker).

- **Rejected**: compiling FastDoubleParser (a `VarHandle` subset to make, a sources-jar layout
  to read, +109 KB to parse what the JDK's parsers already parse); the resolver inferring a
  shaded dependency from the jar's own pom (three places build a source path -- the CLI, the
  Maven plugin's goals, the tests' harness -- and it would compile FastDoubleParser whole);
  refusing the program where compiled (every Jackson program reaches the parsers, the Boot
  examples included).
- **What the four answer** (probed on JDK 25 through jackson-core's shaded copy;
  `.todo/artefacts/o83-fastdoubleparser-probes/`): the value of the JDK's parser wherever
  FastDoubleParser's grammar takes the text (white space trimmed for a `double` and a `float`,
  none for the others). Refused: `NumberFormatException` `illegal syntax` for any text the
  grammar does not take -- the empty one, digits not ASCII, which `BigDecimal` and
  `BigInteger` take; `value exceeds limits` for a `BigDecimal` whose exponent or scale is past
  an `int` (`1e2147483648`, `0.1e-2147483647`; `10e2147483647` is taken);
  `IllegalArgumentException` `offset < 0 or length > str.length` for a part outside the text.
  `JavaBigIntegerParser` reads the text's first character before anything else (an empty text
  throws that read's index exception), answers 0 for an empty part of a longer text, and in a
  radix other than 10 and 16 is `new BigInteger(text, radix)`, its words included.
- **Pinned**: java-spec `a-number-jackson-reads-through-fastdoubleparser-is-the-library-s-parsers`
  (standalone, Jackson 3.1.8 and FastDoubleParser 2.0.1 as dependencies; the JDK leg runs the
  real one; 87 s for its five legs, run alone).

## pgjdbc measured (2026-11-22, l01)

**pgjdbc 42.7.14 (`org.postgresql:postgresql`, BSD-2) does not compile from its sources jar,
and nothing of it runs here yet; this is the measurement the choice between it and a JDBC
driver of our own waited on. The user chose the driver of our own (2026-11-22):
`jdbc-postgresql/`, [jdbc-postgresql.md](jdbc-postgresql.md), whose numbers stand beside
these. pgjdbc itself is the long-term `.todo/l22`.**

- **The inputs.** The sources jar (296 files, 70,780 lines) lacks the SCRAM library the
  binary jar shades: `--java-source-dep com.ongres.scram:scram-client:3.2` beside it. The
  probes: `Hello` (a login, `select 42, 'hello'`) and `Ladder` (what "done" asks: the four
  logins, CRUD, a prepared statement run twice, non-ASCII text; the JDK's 17 lines in
  `probes/Ladder.out`).
- **Named and missing.** The sources import 330 names of a JDK's packages and spell 63 of
  `java.lang`'s; **the library lacks 145 of those classes**, and four more are no better
  (`Calendar` and `Logger`, names only; `Locale.Category`, `ForkJoinPool.ManagedBlocker`):
  the 149 of `census/classes-the-library-lacks.txt`.
- **Refused** (`Ladder`, statement by statement, `census/ladder-no-shells.txt`): 197 over
  1,173 methods reached, `java.util.logging.Level` 133 and `Logger.getLogger` 20 (79 now:
  "pgjdbc: what a connection meets that no other item makes").
- **Once every class is there** (shells of the 147 that can have one and of what their
  signatures name, 307 classes; `census/ladder-with-shells.txt`): `Ladder` reaches 1,569
  methods of the libraries in 178 files and 1,862 of the library's own, names **136 members
  of 48 of the missing classes** (`census/shell-members-named.txt`) and is refused 36 times
  more. The families, what was left to make:
  - Made since: **Logging**, **Reflection** ("Reflection in full", "Reflection from
    reachability metadata", "java.lang.reflect.Array and java.lang.invoke"), **References**
    ("References and the weak map"), **Buffers** and the charset coders ("The buffers", "The
    charset coders"). Two reflection sites run for every connection: `Driver.doPrivileged`
    asks `java.security.AccessController` by name, `TimestampUtils`' static initializer a
    private field of `TimeZone`.
  - **The calendar**: `Calendar` (13 members), `GregorianCalendar` (6), `TimeZone` (7),
    `SimpleTimeZone` (6), which `TimestampUtils` makes where a connection is made.
  - **TLS, certificates, names**: `SSLSocketFactory.createSocket(Socket, String, int,
    boolean)`, `SSLSocket` (5), `SSLParameters`, `SSLSession`, `HostnameVerifier`,
    `Certificate.getEncoded`, `X509Certificate` (3), `X500Principal`, `LdapName` (6), `Rdn`
    (2) (`.todo/l15`); **GSS and JAAS**: `GSSManager` (6), `GSSContext` (8), `Oid`,
    `MessageProp`, `LoginContext` (3), `Subject` (2). None runs in the four logins; all are
    reached.
  - **The rest**: `SQLPermission` (two static fields of `PgConnection`), `NumberFormat`
    (the server's version), `URLDecoder`, `IDN`, `ManagementFactory`, `System.getenv()` (the
    service and password files), what the next section made, `java.sql`'s ("What l00 left
    of java.sql").
- **What a JDK loads** for the four logins and the CRUD (`-Xlog:class+load`), so what has to
  work and not only be there: logging, the calendar's four, `NumberFormat`, `URLDecoder`,
  the references, `SQLPermission` and its superclasses, `ClassNotFoundException`,
  `Constructor`, `Field`, `Array`, the buffers, the charset coders, `Locale.Category`.
  Reached and never loaded: `LogRecord`, TLS, certificates, names, JAAS, GSS,
  `ManagementFactory`, `IDN`.
- **pgjdbc starts threads** (a cleaner's, `LazyCleanerImpl`; a timer's, `SharedTimer`; a
  connecting thread under a login time limit, `Driver`), so on one stack every function
  above a socket read is a resumable body ("Threads").
- **Sizes: a lower bound** (`Hello`; the census's `go` build over the shells, the 36 refused
  statements left out, every body of a shell a throw): wasm 7,800,714 B (`--optimize` the
  same), 50-53 s to compile; the component 7,877,748 B, 52 s; the JVM jar 1,743,439 B, 43
  s. Of the wasm's 7,242,668 B of functions the resumable bodies are 3,218,081 and **71
  lambdas of some 26 KB each 1,844,236** -- one shape, a test of one argument's class
  against some 31 classes, each arm an indexed read and a throw; what makes them was not
  found. The jar runs to `No suitable driver found`: `Driver`'s static initializer ends at
  the first shell.
- **A driver of our own**, estimated: none of the families above needed, 2,500-3,500 lines,
  **0.6-0.9 MB of wasm** (a tenth of pgjdbc's lower bound), no thread. **Made (2026-11-22):
  0.78 MB a component for `Hello`, 0.81 MB for `Ladder` -- the size held, the lines did
  not: 5,500 with the JDBC surface past "done", and 2,400 of refusals written by a script**.
- **Made here, rules of the language** (java-spec
  `a-boolean-operator-short-circuits-or-evaluates-both`, the library of
  `a-program-uses-a-library-read-as-source-from-its-source-path`, `refused:`
  `an-assertion-of-no-boolean`): **`assert`** (JLS 14.10) is never enabled
  (`deviations.md`) and emits nothing. A program's own is typed (the condition a `boolean`,
  the detail no `void`), a library's not -- its compiler typed it, and typing it would reach
  what it names; its flow is JLS 16.2.8's, and a checked exception it throws has to be
  caught. **An annotation ahead of a variable arity parameter's `...`** (`String
  @Nullable ... names`) is dropped as one of a type is ("Annotations").
- **If pgjdbc is taken up** (`.todo/l22`, its first part below): what a library's body does
  where it names what the subset lacks and never runs (TLS, GSS, the XML types) is to be
  decided -- today a refusal where the program is compiled, which no program over pgjdbc
  passes; then the 71 lambdas.

## pgjdbc: what a connection meets that no other item makes (2026-11-25, l22)

**`.todo/l22`'s first part: the refusals of `Ladder` (the census, "pgjdbc measured") that no
other item owns, made; the census taken again.** Each is JDK 25's answer on the four
backends (java-spec); every program naming none of it is byte-identical (the size programs
of `.todo/artefacts/l22-pgjdbc-on-rontolisp/`, `examples/java/shop` and `Ladder` over
`jdbc-postgresql/` among them).

- **The census** (`census/` of the artefacts, l01's tools, `StubGen` not forcing `Logger`):
  with no shells 79 refusals (94 at this item's start, 197 in "pgjdbc measured"); once
  every class is there 7 (19, 36); the members of the missing classes named 116 (90, 136)
  -- more, since the bodies behind a refused receiver parameter and the SCRAM table now
  lower and reach the TLS key managers (`Files`' attribute members), the certificate
  factory and `SSLContext`. Of the 79: `Calendar` and its zones 63
  (`.todo/l79`), `Array` 6 and `MethodHandle` 2 (since made: "java.lang.reflect.Array and
  java.lang.invoke"), `System.getenv()` 3, `NumberFormat` 1 (`.todo/k87`), and 4 in bodies
  that never run in the four logins (TLS, JAAS, `ManagementFactory`).
- **`StringBuilder` / `StringBuffer`**: `insert` of a range of a text and of a `char[]`,
  `getChars`, `ensureCapacity` (nothing: no capacity a program can tell), with JDK 25's
  checks and words: the index first (`StringIndexOutOfBoundsException`, `Range [at,
  length)`), then the text's range (`IndexOutOfBoundsException`) or the array's
  (`StringIndexOutOfBoundsException`); `getChars` the builder's range, then the array's
  (`IndexOutOfBoundsException`).
- **`Boolean.getBoolean`, `Integer.getInteger`, `Long.getLong`**: no property
  `Support.property` answers is `true` or a number, so a constant name is answered where the
  program is compiled (pgjdbc's `org.postgresql.forceBinary`), a computed one where it runs.
- **`Thread.setContextClassLoader`**: the loader is an `InheritableThreadLocal`'s value, so
  a thread made takes its maker's, as a JDK's does; where nothing sets one
  (`Thread.contextSet()`, answered by reaching the setter) `getContextClassLoader` stays the
  program's loader. The local is a holder class's static field: one of `Thread` costs 0 B
  on wasm but 46 B in every JVM jar with a thread (the JVM backend initializes every static
  field of a class it lowers), an instance field 109 B in every wasm program with a thread.
  Setting one costs +2,492 B beside a `HashMap` and an exception (alone +64 KB: the map the
  local's values are).
- **`Locale.Category`**: `Locale.getDefault(Category)` is `US`, as `getDefault()` is, until the
  program sets another ("A default a program sets"). **`ForkJoinPool.ManagedBlocker`**:
  `managedBlock` is the blocker's own wait, `isReleasable` asked before each `block` (a
  JDK's counts: 3/2 and 5/4 in the corpus); a pool here makes no room for a wait, making one
  more thread whenever none is free anyway.
- **The receiver parameter** (JLS 8.4, `LibPQFactory`): `C this` / `C Outer.this` first in
  a method's or a constructor's list, parsed and dropped, checked with javac's words and
  columns (`JavaClasses.receiver`): a static method or a static class's constructor, a
  top-level class's constructor, the type and the name of an instance method's (the class,
  its own type parameters) and of an inner class's constructor's (the class around it), a
  name that encloses nothing, then the parser's three (not first, `final`, variable arity).
- **A field updater's class literal behind casts** (`QueryExecutorCloseAction`'s
  `(Class<@Nullable PGStream>) PGStream.class`): seen through, each cast typed as anywhere
  else.
- **`collectingAndThen(toMap(M::getName, Function.identity()),
  Collections::unmodifiableMap)`** (`ScramMechanism`; "Inference", the tie through `? super
  T`): `toMap`'s `U`, found by nothing, stayed open and the finisher grounded it to `Object`
  (`inference variable R has incompatible bounds`).

## Spring Framework's spring-context (2026-12-01, n47)

**`examples/java/spring-di`: an `AnnotationConfigApplicationContext` over a
`@Configuration(proxyBeanMethods = false)` class of two `@Bean` methods, spring-context 7.1.0
from its sources jars, prints JDK 25's `Hello, Spring!` on the interpreter, the JVM, Preview
1, the component and `--native`.** Commons Logging's `Jdk14Logger` is declared by the
project's metadata ("The host's log, and SLF4J and Commons Logging through it").

- **The native image's property** (2026-12-12): `System.getProperty` of the constant
  `org.graalvm.nativeimage.imagecode` is `runtime` (`JavaIntrinsics.IMAGE_CODE`; `!= null`
  folds true), what Oracle GraalVM `native-image` 25.0.5.1 answers (probe
  `ImageCode`: `getProperty`, `getProperties()` and a computed key all `runtime`; JDK 25 `null`).
  A program here is an image compiled ahead of time with no class file, so a library asking
  takes the image's way: Spring's `NativeDetector` (no `SerializableTypeWrapper` proxy, no
  module-path scan), `AotDetector.useGeneratedArtifacts()` true (Spring "AOT is automatically
  enabled when running within a native image": no `spring.aot.enabled`). A proxied
  `@Configuration` ends in CGLIB's own native-image refusal (`CGLIB runtime enhancement not
  supported on native image. Make sure to enable Spring AOT processing to pre-generate
  '<class>$$SpringCGLIB$$0' at build time`; in CGLIB's `ReflectUtils` initializer until
  `Class.getProtectionDomain()` answered, 2026-12-13): `Could not enhance configuration
  class` either way, where the AOT engine's class files are not on the source path ("A class no
  source declares: its class file"). A computed key and `getProperties()` stay `null`
  (as `user.dir`): a program not naming the key is byte-identical (hello-java, shop,
  reflection, logging, guestbook and httpbin components, mustache). Raw / gzip -9 against the
  tree before: rest-controller's Worker 3,487,416 / 1,288,278 -> 3,482,867 / 1,287,401 with
  the type wrapper's entry dropped, WebMvcApplication's 4,229,485 / 1,506,560 -> 4,226,512 /
  1,504,738, hello-mvcfn-spring 3,197,515 / 1,176,478 -> 3,197,334 / 1,176,464, spring-di
  (size) 1,881,889 / 952,876 -> 1,881,446 / 952,660. Pinned by java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path` (`image`: every leg but the
  JDK's).
  - **A program that sets or clears the key** (2026-12-17): `setsImageCode()` holds when
    `propertiesSet` holds the key, or `setsProgramAnyProperty` (a file of the program -- not
    a dependency read from its source path -- sets a property by a computed name; with a
    dependency's computed key breaking the premise, Spring Boot's logging
    `System.setProperty(name, value)`, spring-boot-webmvc's Worker grew 7,178,073 ->
    7,507,800 raw, +329,727). Then `getProperty`
    of the key (one and two arguments), `setProperty` and `clearProperty` of it lower to
    `rontolisp.internal.NativeImageProperty`, which keeps the key in `SystemProperties`'
    object (the class is reached only then): `runtime` until set, then what the program gave,
    `null` after `clearProperty`; `setProperty` and `clearProperty` answer the old value, as
    the native probe `ImageCode` does. `decidedCall` decides no `getProperty` of the key then,
    so no `static final` field decided from it folds: it is assigned at its class's
    initialization. `getProperties()` does not hold the key. Pinned by java-spec
    `a-program-uses-a-library-read-as-source-from-its-source-path` (`rewritten`, `Late`;
    both legs).
- **A `static final` the property decides** (2026-12-15, `JavaLowering.decidedOf`): a
  `static final` `boolean` / `String` field, no constant variable, whose initializer or one
  top-level statement of a static block (after locals of decided values) is decided -- literals,
  `!` `&&` `||` `?:`, `==`/`!=` against `null` or of booleans or enum constants, `String.equals`,
  `System.getProperty` of the image key, other decided fields, and calls of the program's static
  methods (picked by the count of the arguments) whose body is decided: locals, `if`, `for` over a
  variable-arity array, `return`; an enum constant's final field from its one constructor's
  `this.f = ..`. Covers `NativeDetector.inNativeImage` and `()`, CGLIB's static-block field, and
  `AotDetector.inNativeImage = NativeDetector.inNativeImage(Context.RUN, Context.BUILD)` so
  `useGeneratedArtifacts()` (`inNativeImage || ..`) folds. Used by `answered` (the untaken
  side not lowered: a decided field, or a call of no argument whose body is decided; a call
  of arguments at a condition, `StartupImageTest`'s `named("open")`, is the start-up fold's) and
  `fieldRead`; the initializer is not run, the value set ahead with the
  constants ("settings").
  - Invariants: a decided evaluation reads or calls only classes initialized there or eager
    (`decidedTouches`), and a fold at a site only where the owner needs no initialization run
    (`initializationFor` / `initializationOf` null), so no initialization effect is dropped.
    Every expression a decided call evaluates is decided: an undecided local aborts it. Two
    strings are never compared by `==`. **The count picks a method only among all the class
    has** (`staticMethod`, 2026-12-18): the inherited ones are counted with its own, so one
    inherited of as many parameters leaves the call to the types, and a class around the
    call that only inherits the name ends the search (JLS 15.12.1). Counted over the
    class's own alone, `B.p(true)` beside an inherited `p(Object)` decided a field by
    `B.p(String)`'s body (`false` where a JDK prints `true`); pinned by java-spec
    `an-overload-is-chosen-by-the-static-types-of-the-arguments` (`OverloadsDecided`,
    `OverloadsAround.Within`). **A conditional such a condition answers keeps the type its
    two operands give it** (`answered(Conditional, ..)`, JLS 15.25; 2026-12-18): that type
    picks an overload (`f(T ? "s" : o)` is `f(Object)`), promotes a number (`T ? 1 : 2.0`
    prints `1.0`; `x += T ? 1 : 2.5` adds a `double`) and boxes (`Object w = T ? 1 : 2L`
    holds a `Long`); typed by the operand taken alone they were `f(String)`, `1`, an `int`
    and an `Integer`. The other operand is lowered for its type and dropped (`standing` /
    `restore`), and not at all where the operand taken tells alone (`tellsAlone`): a
    reference that is no box given a reference type, or a number given a primitive one,
    which a JDK converts to that type itself (below) -- so `return built ? 1 :
    Hidden.three()` reaches no `Hidden` (`JavaLoweringTest`); the value of a compound
    assignment is an operand, never alone. One that throws where it runs gives no type.
    **Not in the library's own source**: its questions (`JavaIntrinsics.answered`) stand
    before two operands of one type so that the other is never reached, and lowering it
    for its type reached it (`DateTimeFormatter`'s `calendared(temporal)`, `Step.Words`'
    texts: spring-di +4,719 B, hello-mvcfn-spring's Worker +855, mvcfn's component +8,130;
    no site of a Spring program is outside the library's). Pinned by the same case
    (`OverloadsKnown`).
    **The conditional's type, measured on JDK 25.0.5.1** (probes of 2026-12-18): a `byte`,
    a `short` or a `char` keeps its type beside a constant only of type `int` (`c ? aByte :
    'c'` is an `int`, boxed an `Integer`; `conditionalType` took any constant it holds:
    a `Byte`). **A numeric conditional written with no parentheses is converted operand by
    operand** (`Unconverted`, probes of 2026-12-19, `NumCond*.java` of
    `.todo/artefacts/o61-a-numeric-conditional-with-no-parentheses-is-converted-through-its-own-type/`):
    where a JDK converts it by assignment to a primitive type -- an initializer, an
    assignment, an argument (to the parameter its own type picked), a `return`, an array
    initializer, a lambda's value, a `switch` arm or `yield`, an operand of a conditional
    (to that one's type, even in parentheses or a `var`'s), the value of a compound
    assignment to a `double` -- each operand goes to that type itself (`double d = c ?
    16777217 : aFloat` holds 1.6777217E7); in parentheses, cast, beside an operator,
    given a reference type, or of a condition that is a constant expression (a literal,
    a constant variable, `final boolean t = true`), through the conditional's own type
    (1.6777216E7), as JLS 15.25 has. A constant condition still hands the target to its
    operands: `t ? c ? anInt : aFloat : 0.0` converts the inner one directly. Only an
    `int` or a `long` operand of a `float` conditional wanted as a `double` tells the two
    apart, so only such a conditional is recorded (`roundedByFloat`), and `tellsAlone`
    gives the taken operand alone but there in parentheses or of a constant condition;
    `JavaSyntax.Conditional.parenthesized` is the parser's one trace of parentheses.
    Every program without one is byte-identical (java-spec's corpus: IR and wasm; the
    Java examples). Pinned by the same case (the two lines after `OverloadsKnown`'s).
    The deviation of a decided field: it holds its value before its
    class's initialization assigns it (JDK: default), as a constant variable does
    (`doc/*/java/deviations.md`) -- and as Spring's `PreComputeFieldFeature` makes a native image
    hold these very fields (`NativeDetector`, `AbstractClassGenerator`, `AotDetector#inNativeImage`).
  - Measured (raw / gzip -9, base -> after): hello-mvcfn-spring Worker 2,670,873 / 968,962 ->
    2,533,639 / 919,458; rest-controller Worker 3,189,273 / 1,149,527 -> 3,052,840 / 1,096,048,
    `-Pwebmvc` 3,936,473 / 1,393,685 -> 3,892,501 / 1,376,283; spring-boot-webmvc Worker
    8,335,643 / 2,847,557 -> 8,006,868 / 2,730,025 (component 28,700,685 -> 27,676,992);
    spring-boot-runtime-hints 28,613,521 -> 27,589,029; spring-di 3,691,045 / 1,082,749 ->
    3,670,073 / 1,074,066. The fields and getters alone (no method of arguments) gave the first
    two Workers all of it but the Boot one -105,629 and `-Pwebmvc` -8,669: the rest is
    `AotDetector`. Byte-identical: every other Java example's `.wasm` (hello-java, hello-servlet,
    hello-session, hello-mvcfn, guestbook, httpbin, jdbc, mustache, reflection, logging, mvcfn, yavi,
    shiori) and the size report's 39 modules, compiled from one directory (the size report embeds
    source paths: from two directories they differ).
  - Pinned: `JavaLoweringTest.aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches`
    (`lib.Hidden` not lowered behind the three shapes), java-spec `image` (`kept true true`).
- **A final instance field every construction sets to one constant folds** (2026-12-16,
  `JavaLowering.instanceConstant`): a `final` instance `boolean` / `String` / reference
  (null) field read through `this` (a receiver expression still lowers, its null check kept)
  is its constant where the program is compiled: its initializer's constant, or every `new`
  site's constructor (its `this(..)` chain and constant `new` arguments) as
  `instanceAssigned` decides (top-level statements, locals of decided values; any other
  statement aborts a parameter-dependent value). `JavaClasses.constructions` and `thisCalls`
  record sites and chains; adding or changing one forgets the cached constants it can change
  (`forgetInstanceConstants`) and re-lowers only where a constant a body lowered may have
  changed. Used by `fieldRead` and `instanceCondition` (conditions `answered` decides: the
  untaken `if` or `?:` branch is not lowered). Kept where the premise breaks: a class under
  the field's is instantiated (`new Sub()`), the program writes a field by reflection
  (`Field.set*`: `reflectsFieldWrites`), or makes an instance by reflection (`newInstance`:
  `reflectiveConstructions`) -- both program-wide and conservative; a session folds none.
  - Measured (raw / gzip -9, base -> after): InputStreamReader probe reading a
    `BufferedReader` over a byte stream 86,215 / 25,337 -> 86,057 / 25,276 (closed
    50,083 / 20,055 -> 49,971 / 19,995, component 88,148 / 26,348 -> 88,035 / 26,329);
    `examples/java/mvcfn` component 749,766 / 201,023 -> 748,410 / 200,752; `yavi` booking
    722,552 / 206,219 -> 721,177 / 205,955 (component 725,117 / 207,312 -> 723,742 /
    207,132), member 543,230 / 160,175 -> 541,871 / 159,885 (component 545,566 / 161,564 ->
    544,207 / 161,103). Unchanged: spring-di (both), rest-controller (component and Worker),
    hello-mvcfn-spring (both), spring-boot-webmvc (both) -- their libraries use reflection.
    No module grew. `&&`/`||` do not short-circuit on a folded read: skipping the right
    operand in partial sources changed lambda/interface-test forms and cost +359 B raw
    (750,125 / 199,753 against 748,410 / 200,752), so the dead side stays in the IR
    (`supports` keeps its `IF NIL` branch).
  - Pinned: `JavaLoweringTest#aFinalInstanceFieldOneConstantFoldsAndWhatBreaksThePremiseKeepsIt`
    (also `InputStreamReader`'s `Decoding` not lowered); java-spec
    `a-final-instance-field-one-constant-folds` (a subclass's constructor, a final field
    written after `setAccessible(true)`, a new by reflection).
- **What the JDK runs, measured**: `-Xlog:class+load` (636 Spring classes loaded) and JFR's
  `jdk.MethodTiming` over the 547 loaded classes of the libraries (`jfr configure
  method-timing=<class>;..`): 1,433 methods invoked. The census's refusals and `NAMED`
  members cut to those methods were the list to make: `Method.getDefaultValue`,
  `Class.isAnnotation`, `getEnclosingClass`, `getDeclaredClasses`, `Proxy.isProxyClass`,
  `System.getProperties`, `ModuleFinder.ofSystem()` (`PathMatchingResourcePatternResolver`'s
  static initializer), `new HashSet(int, float)`, `Locale.getAvailableLocales`
  (`MessageSourceSupport`'s), `Externalizable` (`ClassUtils`' static initializer). Each is
  JDK 25's answer in the java-spec cases (`a-class-is-a-value`, the hash map case, the
  utilities case, `a-locale-of-any-language`); where the subset answers otherwise it is in
  `doc/*/java/deviations.md` (`ofSystem` finds `java.base` alone, no class is a proxy's,
  member classes last declared first, a property set in `getProperties()` is not
  `getProperty`'s, five available locales).
- **What a JDK names in a declaration and the subset lacks withdraws classes on the path**:
  `SerializableTypeWrapper`'s nested `InvocationHandler` withdrew its file and the classes
  read meanwhile (`PathMatchingResourcePatternResolver`, `AutowireUtils`): `InvocationHandler`
  is a library interface now. With `java.beans` in the library (below, "java.beans and what
  Spring's binding reaches") the editors and `GenericTypeAwarePropertyDescriptor` are lowered;
  none runs on this path.
- **Warnings**: 101 printed and 90 more (308 in all without `java.beans`), none of which runs: Kotlin, Reactor,
  Mutiny, RxJava, CRaC, CGLIB's class definition (`Lookup.defineClass`,
  `ClassLoader.defineClass`), `Proxy.newProxyInstance`.
- **Sizes and times** (2026-12-03, 64 cores, exec jar): the command line writes Preview 1
  6,547,116 B, the component 6,531,251 B, the JVM jar 3,815,193 B, `--native` 35,342,480 B
  (6,641,356, 6,593,727, 3,836,040 and 35,519,592 before a table's arms were read off a
  text, "The tables over the class objects are segmented"; 6,624,543, 6,579,172, 3,877,741
  and 35,427,936 on 2026-12-02's base; 6,662,018, 6,616,735, 3,916,051 and 36,075,976 before the constructors were texts, "The
  constructors are texts too"; 6,725,449, 6,681,103, 3,917,157 and 36,637,120 on an earlier
  base; 6,897,783, 6,852,132 and 37,487,504 before the class objects were made where first asked
  on a target of one stack, "A class as a value";
  6,907,571, 6,861,920, 3,927,878 and 37,528,536 before the function answering `getClass()`
  of a class of many classes under it read the tag table, "A class as a value"; 6,921,162,
  6,875,516, 3,927,097 and 37,647,584 before a table's arms of one body were one arm;
  6,978,027, 6,932,476, 3,947,065 in 22 classes and 38,050,576 before `%class-members`'
  arms of the JDK's classes were lines of a text, both in "The tables over the class objects
  are segmented"; 7,294,582, 7,248,202, 4,092,122 in 24 classes and 39,208,688 before a
  reflective call's arguments were one function's reads, a jar's `.kt` was left out and past
  256 classes a class object told its loader and a computed resource, each in its passage;
  7,575,040, 7,538,495, 4,140,479 and 40,976,872 before a class's test and a
  dispatch over many classes were one search, "A class's test and a dispatch over many
  classes are one search"; 7,580,966, 7,546,716, 3,834,039 in 5 classes and 41,112,312 before a class held
  at most 2,000 String constants and a resource's computed name was a shared function's
  argument; 8,260,412, 8,226,331, 3,933,622 and 44,605,096 before three cuts, each in its passage: "A
  table answering a literal of each class object is a text", "`getClass().getName()` and
  `getSimpleName()` read the object ..." and "That object is found by the tag ..." ("A class as
  a value"); 12,114,043, 12,133,023, 4,103,871 and some 82.5 MB before the day's six cuts and
  getMethods' lists as one text; `mvn package` through the plugin some 240 B more,
  `target/classes` its first root); the compile of Preview 1 64 s (63.7 against 64.0 s
  before the two; 70.1 s before the closures of "Static initialization"; 92 and 96 s for the two jars before the day's cuts);
  the module runs in 3.0 s under wasmtime (Cranelift's compile), the native executable in
  0.17 s. Start-up, median of 5 runs to its end: the JVM jar 0.71 s (median of 9, in turn
  with the commit before the argument reads, `.kt` and the loader's reach: 0.77 s; Preview 1
  0.241 / 1.72 s against 0.255 / 1.76, the component 0.239 / 1.75 against 0.248 / 1.77,
  `--native` 0.147 against 0.146; the compile the same within noise), 0.81 s, 0.98 s
  before the searches, 1.23 s before the shared
  resource lookups ("The lowering's time") and 3.24 s before its classes held at most 2,000
  String constants (`.kb/jvm-method-size-limits.md`, "A class's String constants"; 2.48 s
  before the three cuts, by where the methods landed); Preview 1 0.25 s with wasmtime's cache
  and 1.80 s without (RSS 1.76 GB), the component 0.25 and 1.80 s, `--native` 0.16 s (0.26,
  1.83, 0.27, 1.85 and 0.16 s before the searches, measured in turn on a host loaded 6-17; 0.25,
  1.85, 0.25, 1.84 and 0.18 s before the two; 0.29 s, 1.93 s and 2.1 GB before the three cuts);
  a JDK 0.55 s; the compile of Preview 1 the same within noise with the searches (66.7 s
  against 65.9 before, two runs each). Before
  the day's cuts, `ExamplesE2eTest`'s legs: the interpreter 69 s, the JVM 130 s, Preview 1
  134 s, the component 148 s (compile and run). Against pgjdbc's lower bound ("pgjdbc
  measured"): 0.97 times its wasm.
- **Against CI's examples job** (4 vCPU, the native binary, 240 s a process): the native
  binary compiles on one thread (user time = wall). Measured 2026-12-01 under `taskset -c`
  to 4 cores of a loaded Xeon E5-2697A v4, the native binary, compile alone: the JVM 160 s
  -> 117 s, Preview 1 155 -> 123 s, the component 157 -> 113 s, the interpreter (run
  included) 81 -> 34 s; the module's first `wasmtime run` (Cranelift) 17-19 s on 4 cores.
  Cut by `madeUnder` and `heldIntrinsics` ("The lowering's time"), output byte-identical
  over every Java example's 58 compiled outputs. On CI itself, before the cut (run
  46529693393, develop `eb6d4c7cc`): every leg passed under the cap, `ExamplesE2eTest` 1,207 s
  for 525 legs, two at a time (JUnit parallelism 2 of 4 vCPUs); the log prints no leg's
  time.
- **The lowering's time**: 166 s -> 60 s for the interpreter's run. JFR (`settings=profile`):
  `immutable` 40 % (a walk of every class per field type, asked again for each type by
  `JavaInitOrder.decide`: one answer a type now), `bodies` 28 % (every class per call site;
  cached by receiver and method while the table's version stands), `JdkArms.number` (the
  text of every arm's forms per member: compared by key now; then a walk of every arm per
  number for the arm an earlier buffer made of it, found by a map since 2026-12-02: 1.55 %
  -> 0.25 % of the compile's main thread, the outputs identical). `byClass` made one form per
  call of `getClassLoader()` testing ~2,000 class names nested 2,000 deep -- 600 KB of IR and
  181,424 B of JVM code for `ConfigurationClassEnhancer.enhance`, past the 64 KB limit --:
  above 256 classes (a table's segment) the tests are a function the call sites share.
  Every other program byte-identical (YAVI `Member` and `Booking`, `shop`, mustache,
  `reflection`, `logging`, `hello-java`): the logging example has 65 such classes. A
  resource's name computed where the program runs is that function's argument:
  tested where it stood, spring-di's `ClassPathResource.resolveURL()` was 20,451 instructions,
  1,669 tests under one handler with 210 locals, some 0.28 s of the JVM jar's start-up in the
  verifier (`verify_exception_handler_targets`): 1.23 -> 0.98 s. Each such function's arms
  group the tests of one answer, at most 128 to an arm (`groupedArms`, as a call site's did; an
  arm a class grew Preview 1 by 46,636 B): Preview 1 -5,926 B, the JVM jar -26,314 B. **An
  answer's key names its kind**: a URL's and a stream's of one name shared a function, so past
  256 classes `getResourceAsStream` answered `getResource`'s URL (java-spec
  `a-class-object-among-hundreds-of-classes-finds-a-resource-as-a-url-and-as-a-stream`).
  **The loader and a computed name are told by the class object** (2026-12-01,
  `reachKept`): past 256 classes, `getClassLoader()` and a resource by a computed name read
  how far the class's loader reaches, kept in the kind's bits 6 and 7 (`CLASS_PROGRAM`,
  `CLASS_LIBRARY`), and the package off its name (`Class.loaderOf`, `Class.beside`,
  `besideUrl`); the files carried are each class's as before. spring-di's three functions
  of 1,669 tests (67,641 B of wasm, their names 1,066 literals no other form reads): Preview
  1 -110,734 B, the JVM jar -124,221, `--native` -438,400; the other Java examples
  byte-identical. A constant name's answer, the resource found, stays a function past 256.
  A session keeps the tests (an earlier buffer's objects have no bits). Likewise a
  table's arm answering one answer for many class objects (`%class-generic`'s classes of no
  generic signature) is cut into arms of at most 128 tests (`groupedArms`): 900 made one
  70,047 B JVM method in the AssertJ case once Byte Buddy's classes were held.
  - **Seven passes** (the table's version moves in six; each lowers the whole program
    again): 69 s of the 146 s wasm compile (exec jar, 4 cores), the last passes 7-8 s each.
    JFR: `bodiesFound` 11 % and `isLive` 6 %, each a walk of the table's 2,505 classes per
    call site or class (11,621 `isLive` calls a pass, `interfaceTest` asking it per class
    of the table), `JavaClass.isSubclassOf` 6.5 % self under them. Now one map a table
    version, every made class under each class above it (`madeUnder`; a class nobody has
    above one asks the table as before, where `isSubclassOf` throws), and the held
    intrinsic classes `target` scans per call site (`heldIntrinsics`): 69 -> 45 s.
  - **The compile's profile** (2026-12-01, JFR `settings=profile` with
    `stackdepth=2048`, 98 s of samples of the main thread, which does all of it; the GC and
    the JIT the rest of 345 s of CPU): reading and lowering 29 % (`lowerReached` 12 %,
    `JavaInitOrder.reached` 6.9 %, `classObjects` 6.2 %), `CompileFrontend.expand` 20 %
    (the surface facts of the prelude's selection and of `LibraryDefunPruner` 10 %), the
    wasm backend 51 % (`shakeCore` 13 % of which `WasmRefTypeFolder` 7.2 %,
    `expandTopLevelDefinitions` 8 %, `compileDefunBody` 4 %, `injectMvSpillGlobal` 3 %),
    the rest whole-program walks of 0.1-2 % each; on the JVM leg
    `JvmLispCompiler.programUsesSymbol` 5.5 %. Cut: a surface fact reads the names of the
    forms off one walk (`LispPreludeLibrary.Spellings`) and the pruner asks no entry it
    rooted again; the transitive effects of an initialization are asked once a pass
    (`decide` and `failingInitializations` share them); Clojure's family names are one set
    (`ClojureArms.isFamilyName`, asked of every symbol of every program): 101 -> 94 s
    (two runs each, 64 cores), every output byte-identical. Fewer passes is the lever left
    in the lowering.
- **The backend's walks after the start-up image (measured 2026-12-20 at `d9b7e36c3`, JFR
  10 ms samples of a JVM compile's main thread)**: `compileProgram` outside the shake is
  ~17 s of the backend's 35-44 s on `WebMvcApplication`. `expandTopLevelDefinitions` is
  4.7 s WebMvc / 10.1 s Boot, spread over ~20 helpers (largest ~0.3 s:
  `computeDescendantStructTags`, `referencesFunction`, `usesSymbol`, `usesAnySymbol`,
  `anyCons`, `splitQualified`, `containsFunctionReference`); the nine system generics'
  `usesSymbol` walks (0.39 s WebMvc / 0.74 s Boot) would become one names walk + 9 lookups
  (below 1 s alone). No single duplicated whole-program walk over 1 s was found; merging
  the ~100 walks needs an audit of which forms are asked the same question twice.
- **What the wasm is made of, 2026-12-07** (develop `2d6398133`; Preview 1 6,490,342 B: code
  4,301,777 in 15,192 functions, data 2,119,298 in 1,691 segments, globals 52,704; the code
  decoded instruction by instruction, each data write's caller logged): **code by owner** --
  Spring 1.81 MB (core/beans/context 1.08 MB, ASM 355 KB, SpEL 261 KB, CGLIB 114 KB), the
  JDK's library 810 KB, the reflection tables 341 KB, `java.lisp`'s run time 336 KB, the
  dispatchers 289 KB; **code by idiom** (default / `--optimize=size`) -- an inlined slot read
  (`WasmStructAccess`, ~34 B a site) 364 KB / none, a defun call's `ref.null` environment
  137 / 169 KB, a trusted 32-bit unbox (~36 B) 141 / 136 KB, the multiple-value clear
  (`ref.null; global.set`) 116 / 66 KB, the root box (~22 B) 85 / 71 KB, the operator
  register set and cleared around a generic helper (~12 B) 67 / 142 KB, a member's null test
  (`(or x (%java-npe))`, ~13 B, 9,367 sites) ~120 KB, a field's sign extension by two shifts
  23 KB; **data by its writer** -- string literals 1.32 MB (the resources a computed name
  carries 253 KB, `%declared-methods` 163 KB, `%class-members` 133 KB, the accessors' report
  texts 197 KB, the zones' names and rules 101 KB, Spring's messages ~230 KB), `_lookup`'s
  names 348 KB (5,295 of 5,640 accessors) and rows, the intern table 164 KB, the instance
  layouts 177 KB. The registry's rows and the environment argument are gone since
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), the
  `%unspelled-quote` bullet and "A parameter no body reads"): Preview 1 5,789,454 B,
  `--optimize=size` 4,812,338, the component 5,769,113 and 4,798,162.
- **The resources a computed name finds are the metadata's** (2026-12-07): spring-di's
  metadata names what the `native-image` agent traced a JDK run reading
  (`META-INF/spring.factories` and four no jar holds; `com/example/spring/AppConfig.class` left
  out: no class file is a resource of a compiled program), so the 253 KB of XSDs, a DTD, a
  `pom.xml` and a LICENSE stay out. Preview 1 4,429,328 -> 4,372,935 B (gzip 1,512,578 ->
  1,463,109), `--optimize=size` 3,230,354 -> 3,173,811 (1,223,292 -> 1,173,982).
- **What the wasm is made of** (2026-12-01; Preview 1 12,114,043 B: functions
  9,676,455, data 2,285,132, globals 113,202; `-Drontolisp.wasm.debug-func-sizes`): the
  tables over the class objects 4.47 MB of the functions -- `%class-members` 2.56 MB,
  `%class-generic` 438 KB (a JDK class's members' generic types written as forms; a text
  since: "Generic types, records and the annotations of members"),
  `%jdk-methods` 360 KB, `%array-of` 246 KB, `%class-annotated` and `%class-annotations`
  290 KB, a dozen of one arm a class object 0.6 MB --, Spring and what it depends on 2.4 MB
  (ASM 424 KB, `beans.factory` 308 KB, SpEL 302 KB, CGLIB 190 KB), the JDK's library
  1.05 MB (`java.util` 599 KB), dispatchers and run-time helpers 0.6 MB, the top level
  229 KB. The class objects: 1,316 of Spring and the program, 655 of the JDK, 99 of arrays,
  each an arm of `%array-of`, `%class-modifiers`, `%declared-methods` .. An arm costs some
  65 B of wasm, some 55 of them its test: `(eq %o X%class)` is `eql` (a global is no
  literal), `ref.eq` and then the string, the i31 and a call of `_eql_tail` for each miss
  where the program runs; 12,583 such tests in the program (cut: an arm asks the class
  object's kind, "The tables over the class objects are segmented"). Each table stubbed (the program then
  fails): all of them -5.38 MB and the compile -24 %; `%class-members` -2.71 MB (getMethods'
  lists -2.30 MB, cut: "Reflection in full"; the JDK's constructors -134 KB), `%array-of`
  -504 KB, `%class-generic` -455 KB, `%jdk-methods` -419 KB, the annotation tables -335 KB.
- **An argument of a reflective call is read by one function** (`%java-given`, 2026-12-01):
  `(aref (the (simple-array t (*)) %a) i)` written where each arm reads it was some 100 B of
  wasm (a cast, a null and bounds test, a slow path calling two helpers), 1,250 in
  spring-di, 1,051 of them `%jdk-methods`' (150,031 -> 57,902 B, some 42 B an arm left: the
  test 11, the call, a boolean's `(if x t :false)`). Preview 1 -116,495 B, the JVM jar
  -10,507; `logging` -4,475, `reflection` -2,745; the other Java examples byte-identical.
  What a JDK class's arm of `%class-members` costs, stubbed (with what only it reaches): the
  303 arms -263,620 B (their code 88 KB, their members' texts 130 KB of data), their 462
  constructors -39,697.
- **The class objects' tests as one table, measured and not made** (2026-12-01): spring-di's
  2,072 class objects each hold `(lambda (%o) (C? %o))` (1,432 functions, 54,083 B of wasm,
  each a case of the arity-1 dispatch ladder). As arms of one table over the objects
  (`Class.test0` given the object): the JVM jar -51,955 B, Preview 1 only -2,640 (the arms
  ~45 B each), and the arity-1 ladder fell under the paging gate, flat, which made the
  module's no-cache start-up 1.73 -> 2.80 s ([wasm-function-body-size.md](wasm-function-body-size.md),
  "Keeping the dispatch ladder bounded"). A ladder of more than 1,024 cases is paged since,
  so removing arity-1 lambdas in bulk no longer flips it.
- **The class objects made from a text before `main`, measured and not made** (2026-12-02;
  the patch is `item1-class-objects-text.patch` of the n50 artefacts): from 64 objects, every
  object a place in the order made (each after the objects it names), `Class.made` reading a
  text of 256 a call -- a head of three base-64 digits (the kind's 8 bits, the class above:
  none, a place, the most common; an enum's constants; the simple name: the name's last
  characters, a digit, or an array's component and "[]"; the canonical name: none, "", or the
  name before the simple one and a '.') and the places named --, the names and the tests
  vectors of their own, a variable kept only where another form names it (978 of 2,072), a
  table's vector of objects a text of places. Preview 1 -147,480 B, the component -145,794,
  the JVM jar -88,433, `--native` -676,208; mustache, mvcfn, hello-mvcfn and the shiori
  smaller, every other Java example byte-identical. Start-up (median of 9, in turn): Preview
  1 -12 / -41 ms (cache / none), the component -6 / -27, `--native` the same, **the JVM jar
  +40-50 ms (0.69 -> 0.74 s), in every run**: JFR (1 ms) puts 30 ms a run under
  `Class.made`, which a JDK runs interpreted (2,072 objects, a call each, every array and
  string access a run-time helper: some 15 us an object, `-Xint` +119 ms), and the helpers it
  makes hot ask C2 for themselves, each such request walking the String constants of its
  class (`.kb/jvm-method-size-limits.md`, "A class's String constants"; ptrace: +36 ms a
  run in `resolve_string_constants_impl`). Tried, each against the change's JVM start-up:
  each object's body a method of its own -12 ms; the simple and canonical names written, not
  derived, +-0; a table's vector of objects as globals +22 ms; the run-time helpers in
  classes of their own -9 ms (only those of no String constant: -23 ms, +21 KB); every method
  of no String constant in a class of its own -45 ms, the base's (+118 KB). Under C1 alone
  the change is 27 ms faster than the base. Made where first asked since, on a target of one
  stack alone ("A class as a value"): a JVM making only the 724 objects a run reaches is still
  +20-30 ms, each read interpreted some 50 times a form making one.
- **What a JDK runs of it**: of the 6,459 methods and constructors of the libraries lowered,
  1,236 are among the 1,425 the JDK runs (`jdk-invoked-methods.txt` of the n47 artefacts;
  the other 189 are 95 static initializers and 64 constructors doing nothing, which have no
  function of their own, and spellings the two lists write apart). The lowered ones no JDK
  run calls are 1.56 MB of wasm against 452 KB that run (accessors and dispatchers 319 KB):
  SpEL 273 KB (`StandardBeanExpressionResolver` is made, `evaluate` never runs), ASM 380 KB
  (`ClassReader` behind `ConfigurationClassParser`'s import by name, the writer behind
  CGLIB), CGLIB 160 KB (behind `proxyBeanMethods = true`): each reached through a value the
  program decides where it runs, which no rule stated against a JDK reads.
- **SpEL, ASM and CGLIB still standing (measured 2026-12-22, `93374d90a`, exec jar built
  there; code bytes of the shipped functions by `-Drontolisp.wasm.debug-func-sizes`,
  parenthesised counts functions; raw / gzip -9 of the module)**:

  | module | ASM | SpEL | CGLIB | all code | module |
  |---|---|---|---|---|---|
  | spring-di Preview 1 default | 306,414 (545) | 212,853 (696) | 70,460 (392) | 3,104,624 | 3,544,146 / 1,042,206 |
  | spring-di Preview 1 `--optimize=size` | 93,785 (491) | 82,264 (636) | 30,178 (341) | 1,281,538 | 1,658,198 / 805,764 |
  | spring-di component default | 306,434 (545) | 212,961 (696) | 70,507 (392) | 3,107,900 | 3,556,594 / 1,049,631 |
  | spring-di component size | 93,800 (491) | 82,283 (637) | 30,193 (341) | 1,283,084 | 1,669,139 / 811,561 |
  | hello-mvcfn-spring Worker (`--optimize=closed`) | 0 | 0 | 0 | 554,318 | 926,035 / 503,182 |
  | rest-controller `Application` Worker (closed) | 1,473 (18) | 74,405 (571) | 10,343 (109) | 1,489,791 | 2,137,532 / 1,059,005 |
  | spring-boot-webmvc Worker (closed) | 28,006 (131) | 77,928 (575) | 10,985 (119) | 3,473,542 | 5,011,998 / 2,458,065 |
  | spring-boot-webmvc component (closed) | 28,673 (138) | 80,126 (586) | 11,603 (122) | 3,601,643 | 5,153,858 / 2,495,843 |

  In spring-di at size, 86% of the 206,227 B is under two entries: 106,949 B (51.9%)
  `CglibSubclassingInstantiationStrategy.CglibSubclassCreator.createEnhancedSubclass` and
  70,955 B (34.4%) `StandardBeanExpressionResolver.evaluate`; 623 B its `<init>` (made at
  run time), 63 functions 5,959 B reached by reflection or interface tables (`equals`/
  `hashCode`/`toString`, `Type.getType(Class)`), the rest 30 tiny entries. Every chain
  starts at `AnnotationConfigApplicationContext.<init>(Class[])`. `evaluate` comes through
  `AbstractBeanFactory.evaluateBeanDefinitionString` (`beanExpressionResolver` set in
  `prepareBeanFactory`), called by `doResolveBeanClass` only when a bean definition's
  `beanClassName` is non-null; `createEnhancedSubclass` through
  `CglibSubclassingInstantiationStrategy.getActualBeanClass` only when
  `bd.hasMethodOverrides()`, itself reached from `prepareBeanFactory` ->
  `containsLocalBean(ENVIRONMENT_BEAN_NAME)` -> `isFactoryBean(beanName)` (the `||`
  operand short-circuited at run time by `isFactoryDereference("environment")`, lowered
  because a library method is lowered once for its parameter). Both guards are run-time
  values; `MethodOverrides.addOverride` is not in the lowered set, but proving `isEmpty()`
  needs an empty-collection object-state analysis. No general compile-time rule drops them;
  the no-class-file-resource fact reaches only `ConfigurationClassParser`'s
  `retrieveBeanMethodMetadata` -> `SimpleMetadataReader` (its `ClassReader` is shared with
  CGLIB's writer). Closed Workers keep their residual in the reachability of the code the
  start-up fold leaves; only hello-mvcfn-spring loses all three.
- **Why those two guards stay undecided (measured 2026-12-22 at `3c42fbc24`; the pom's
  Worker builds with `--java-parameters` and `SOURCE_DATE_EPOCH=1767225600`; `.fold.why`,
  `.fold.edges`, `.fold.reached`, `--dump-ir`; rest-controller `Application` module
  2,137,532 / code 1,489,791 in 14,229 functions, fold 62,143,510 joins, 608,729 walks,
  17,311 of 20,964 reached; Boot Worker 5,011,998 / 3,473,542 in 31,828, fold 179,101,860
  joins, 1,375,260 walks, 46,422 of 54,914, 20.9 M of its budget left; the fine walk is
  given up at 10.0 M in both)**:
  - `bd.hasMethodOverrides()`: `{nil, t}` on every walk (Boot 163; `MethodOverrides.isEmpty()`
    `{nil, t}` -> `CopyOnWriteArraySet.isEmpty()` -> `CopyOnWriteArrayList.isEmpty()` ->
    `size()` = `(LENGTH (slot items))` answers `other`). A `Ref`/`New` slot read joins
    `byClass` (`slotOf`), and `items` is reassigned by `add(int,Object)`/`remove(int)`
    through receivers widened to `any`/`anything` (`writeSlotOf`'s default); `LENGTH` of a
    vector a walk makes is `other` too (`heapLengths` sizes only a heap `LispArray`). So
    `getActualBeanClass` and `instantiate` walk `createEnhancedSubclass`: rest-controller
    from `InstantiationStrategy.getActualBeanClass%v` (`determineTargetType` ->
    `predictBeanType` -> `isFactoryBean` -> `containsBean` <- `ApplicationListenerDetector
    .postProcessAfterInitialization`) and `instantiateWithMethodInjection`; Boot also from
    `AbstractBeanDefinition.<init>(BeanDefinition)` in `RootBeanDefinition
    .cloneBeanDefinition` (`getMergedLocalBeanDefinition`). Sound only with the instances a
    widened receiver stands for (the o64 marks: past 200 M joins there).
  - `doResolveBeanClass`: `getBeanClassName()` answers `{nil, other}` (rest-controller and
    Boot 13 walks each): `beanClass` holds a Class (`Class.getName()` -> `Class.name`, a
    heap string the start-up made) or null, and `valueOf` knows no heap-made string by its
    characters (8,800 computed strings in rest-controller's image, 26,390 in Boot's).
    `parseTemplate`/`parseExpressions` then ask `%JAVA-INDEX-OF text "#{" 0`, a built-in
    answered handed out, so both `>=` arms walk `doParseExpression` -> parser/AST.
    rest-controller SpEL 74,405: `spel.ast` 44,838, `spel.standard` 12,201, `spel.support`
    10,410 (`StandardEvaluationContext`, built on a JDK too), `TemplateAwareExpressionParser`
    1,541. Boot's `evaluate` gets `{nil, other}` from `evaluateBeanDefinitionString`,
    `EmbeddedValueResolver.resolveStringValue` and `AbstractNamedValueMethodArgumentResolver
    .resolveEmbeddedValuesAndExpressions` (the `@RequestParam` name). A sound rule needs
    heap-made strings known by characters (excluded: a start-up string may be written), `==`
    not collapsing distinct strings, and `%JAVA-INDEX-OF` on texts.
  - Boot's ASM 28,006 (131: `ClassReader.readCode` 8,244, `readElementValue` 2,306,
    `accept` 2,178): `SpringApplication.handleRunFailure` -> `FailureAnalyzers.analyze` ->
    `FailureAnalyzer.analyze%v` -> `NoSuchBeanDefinitionFailureAnalyzer` ->
    `BeanMethods.findBeanMethods` -> `AbstractMetadataReaderFactory.getMetadataReader(String)`
    -> `SimpleMetadataReader.<init>` -> `getClassReader` -> `ClassReader.new(InputStream)`;
    its `ClassPathResource`/`ClassPathAllResource` (made after start-up) answer `{new
    ClassReader}` (`UrlResource` `{}`), the resource lookup being a built-in answered handed
    out; the failure path is a `catch` of `run`. Boot's `CglibAopProxy` is "What keeps the
    AOP proxy factories reached" (`AbstractAutoProxyCreator.wrapIfNecessary` walked with its
    bean handed out; the same failure-analyzer chain reaches `getBean`). Nothing kept: no
    rule the fold can afford decides either guard.
- **JDK 25 never loads ASM or CGLIB for spring-di** (`java -verbose:class`: 0 classes of
  either, 25 SpEL classes, no AST): spring-core 7.1.0 is a multi-release jar whose
  `META-INF/versions/24` replaces `MetadataReaderFactoryDelegate` (the base returns
  `SimpleMetadataReaderFactory`, ASM) with `ClassFileMetadataReaderFactory` (the JDK's
  `java.lang.classfile`); the sources jar carries only the base variant. So the compiled
  program's ASM metadata path is the JDK < 24 source, not what a JDK 25 run executes.
- **Trap: a type of an intrinsic member is read when the intrinsic class is made**:
  `System.getProperties()` declared with `statik(.., libraryType("java.util.Properties"))`
  read `Properties` for every program naming `System` and reordered their classes (the shop
  example's bytes). It is added where `Properties` meets `System` (`JavaIntrinsics.named`,
  `meets`).
- **Trap: Spring introspects an object of a class of the library's own where a JDK's is of a
  `java.*` class** (2026-12-08): its annotation scan of a bean skips a class named `java.*`
  (`AnnotationsScanner.hasPlainJavaAnnotationsOnly`) and asks any other's annotations,
  which a program keeping none of its members refuses -- an INFO line a JDK's log has not.
  `System.getenv()`'s map (the `systemEnvironment` bean) was `rontolisp.internal.Environment`;
  it is `Collections.unmodifiableMap`'s view now, of `java.util` as a JDK's (java-spec
  `a-deque-an-optional-the-utilities-and-the-older-classes`), its `containsValue` read through
  as a JDK's (`ImmutableCollections.MapN`'s: the shiori's component +97 B, its libraries
  asking a `Map.of` map). JDK 25 answers `java.util.Collections$UnmodifiableMap` for both
  (`.todo/artefacts/o04-webmvc-fn-on-spring-framework/probes/getenv/`); that view as a class
  of its own beside `ImmutableCollections.MapN` (measured, not kept) grew a program making
  one: the lite hello-mvcfn's component +261 B, httpbin's +45.
- **What is left of its size and start-up, each under 1 % of the module** (2026-12-03): the
  tables' arms of a body a class (`%class-constructor%placed%make`, `%class-annotation`,
  `%jdk-methods`: a `br_table` by the place, "The tables over the class objects are
  segmented"). Not by a static rule: SpEL, ASM's reader and writer and
  CGLIB (some 1 MB of wasm, none of it run by a JDK for this program) and the resources a
  computed name carries (Spring's XSDs 140 KB, a DTD 23 KB, a `pom.xml` 32 KB) are reached
  through values the program decides where it runs.
  The compile (62-65 s, JFR of the main thread: the lowering 33 %, `CompileFrontend.expand`
  19 %, the wasm backend 41 %) has no method above 3 % of its own; fewer passes are the lever.
  Wasm's own run is 23 ms of the 0.23 s (guest profile, 100 us: UTF-8 character indexing
  `FUNC_STR_BUILD` 16 %, `FUNC_STR_CHAR_BYTE_OFFSET` 14, `FUNC_STR_CHAR_COUNT` 13); without
  wasmtime's cache the start-up is Cranelift's, its largest functions first.
- **Left**: XML configuration. A proxied configuration runs from what Spring's AOT engine writes
  ("A class no source declares: its class file"); a program starting from no AOT output fails as
  a native image does.

## A census of a library (2026-11-22, l01)

**`-Drontolisp.java.census=FILE` takes a measurement instead of making a program: every
refusal a program reaches in the libraries of its source path, not the first.** A debugging
switch of the JVM running the compiler, no user surface (`JavaCensus`); without it the
outputs are byte-identical.

- **Statement by statement**: a refusing statement of a DEPENDENCY's body is noted and left
  out (`JavaLowering.counted`), a local whose initializer refuses still declared when its
  type is written (`var`: the rest of its block left out). Without the census such a
  statement naming what the subset lacks throws where it runs ("A library from the source
  path"); a class name nobody has refuses only where what it is made of is asked. So what a
  refused statement would have reached is NOT in the census, and a later statement may
  refuse for a name the
  first would have declared. The program's own files refuse as ever. The compilation ends
  with `N refusals reached, written to FILE`; the file's `NAMED` lines are the members of a
  SHELL the lowered calls name.
- **A class the library lacks hides what is behind it**, so a census is taken over shells: a
  file under `am/ik/rontolisp/java/library/` on the class path AFTER the compiler's classes,
  starting with `// STUB` -- a JDK class's names and signatures, every body a throw
  (`StubGen` of the l01 artefacts writes them by reflection). Measurement only: a shell is
  never shipped ([java-frontend-provenance.md](java-frontend-provenance.md)). An instance
  method of a class nothing makes is not lowered, so the members are counted where they are
  named. A `NAMED` line ends with the bodies naming the member, tab-separated, so a census
  can be cut to the methods a JDK runs (JFR's `jdk.MethodTiming` of a class list gives
  those: "Spring Framework's spring-context" below).
- **Reflection over a member naming a class nobody has** (`describedAbsent`) is counted and
  goes on, as the program does; it used to end the census.
- **Trap: a refusal thrown out of a function's or a lambda's body left `targets` empty**
  (`NoSuchElementException` at the next loop around it); `functionBody` and the lambda's
  expression body restore it in a `finally`. Pinned:
  `JavaLoweringTest#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches` (`lib.Census`).
- **`-Drontolisp.java.census.go=true`** compiles what is left, for a lower bound of a size;
  such an output is not the program (its refused statements are gone).

## jmustache and reflection by name (2026-11-22, l37)

**jmustache 1.16 (`com.samskivert:jmustache`, BSD-3-Clause) compiles from its unpatched sources
jar and prints a JDK's lines (JDK 25.0.5, wasmtime 51.0.0) on the interpreter, the JVM, wasm, the
component and `--native`; its refusals were all reflection in `DefaultCollector`.** Nothing of
jmustache is in the repository; the probes were not kept ("A census of a library").

- **Trap: `Map` contexts keep that reflection from running, not from being reached**: a call
  through `Collector` reaches every class the program makes, and neither `withCollector` nor
  `Compiler` (its constructor `protected`) avoids `Mustache.compiler()`'s `DefaultCollector`.
- **Decided: it is written into the front end** (k89 covers it anyway). jmustache asks every value
  a name is looked up in, a `String` or an `Integer` too, for `getDeclaredMethod(name)`,
  `get`+Name, `is`+Name, `getDeclaredField(name)` up the classes, catching every `Exception`, then
  for `getInterfaces()` outside any `try` (an array type answers `Cloneable` and `Serializable`).
- **Lookups by name** (`%class-method` / `%class-field`): a program class's methods of no
  parameter and fields, the implicit ones included, with modifiers read off a JDK (an interface's
  abstract method 1025, a record's `toString` 17, an enum's constant 0x4019). A JDK class answers
  by l64's table, a library's by m03's metadata (below), any other is refused
  (`UnsupportedOperationException`), which jmustache takes for a member not found. Rejected: every
  class with a source -- a served program then reached every method of no parameter of the
  container's and the libraries' classes, and the hello world grew 508,886 -> 571,241 B.
- **`o.getClass().isArray()` is an array test**: `BasicCollector.toIterator` asks it before
  testing for a `Mustache.Lambda`, which has no class object; `null` raises.
- **`split` of an escaped character skips the regex engine** (`JavaIntrinsics.plainText`):
  jmustache's `name.split("\\.")` carried it, the hello world 723,910 -> 571,241 B of wasm.
- **`Method.Found`** holds a found method's data in one slot: flat, the guestbook grew 2,427 B;
  with it 811 B.
- **Templates in a served component** (`servlet-httpserver`, `wasmtime serve`): as resources they
  are served; from a preopened directory (`Files`) **not**: the service world has no file system,
  the serve bridge answers file functions with errno 76 ([wasi-component.md](wasi-component.md)),
  so the read is `NoSuchFileException`.
- **Pinned by** java-spec `a-class-is-a-value` (`members()`: each answer above as a JDK's, access
  refused from a second top-level class) and `examples.yaml`'s
  `java/mustache/src/main/java/Shelf.java` (its pom's jmustache).

## Reflection in full (2026-11-23, k89)

**Invariant: a class of the program answers its members as a JDK's reflection does -- every
method, field and constructor it declares, the public ones it has, each with its types, modifiers
and text, found by name and types, called, made, read and written with the arguments converted
and the refusals in a JDK's order and words -- from tables the lowering makes over its class
objects; a program pays for a table, a call of parameters and a lookup by types only where it
asks for one.** Written from the API documentation (the members of `Class` and
`java.lang.reflect`'s classes; `getMethods`' published algorithm; the constants' values) and JDK
25's answers to probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **Paid only where asked**: a class's tables (`%class-members`) are made for a list, a lookup by
  types, or `getDeclaredMethods` asked more than names (`IN_FULL`); not for a member's text, which
  any `toString` call reaches (a guestbook asking names alone: +88 KB). **Of the kinds asked
  alone** (`memberKinds`, a bit a kind of `members0`): a lookup of a constructor by its types
  makes the constructors' (`reflectsConstructorTypes`), of a method the methods'
  (`reflectsMethodTypes`; `getMethod` the public ones and the declared ones they are gathered
  from); `getDeclaredMethods` reached with any kind keeps its methods in full. A method of parameters is
  called only where a call gives arguments (`JavaClasses.reflectsArguments`), else holds its
  class's instance test, asked before the count refuses; a session asks all. A lookup by types and
  the conversion of arguments are lowered only where a call gives types or arguments, behind
  natives the backends fold (`methodsTyped0`, `constructorsTyped0`; the guestbook 1.6 KB): `Class.isInstance`'s tests
  would have every class object carry one, which, measured, tagged `Supplier`'s lambdas in the
  library case and broke its providers.
- **Ten arguments at most** (`LambdaLists.MAX_PHYSICAL_PARAMS`; past ten a list is built at every
  call: a factory of twelve made the shiori's `%class-method` +40 KB): the lowering's bits ride on
  the modifiers above the 16 a JDK uses (`Method.DEFAULT`, `VISIBLE`, `OF_ENUM`;
  `Constructor.ABSTRACT`, `ENUM`, `INNER`), and a member's functions take two arguments (a third,
  with a vector made for none at each entry: the shiori +118 KB).
- **The arguments are read from a vector asserted an `Object[]`** (2026-12-01,
  `JavaLowering.givenArgument`; an invoker, a maker, `%jdk-methods`' arms): untold, wasm-GC read
  each through a dispatch over every kind of vector, some 180 B of wasm a read --
  `examples/java/spring-di`'s 1,250 reads: Preview 1 and the component -229,357 B
  (`%jdk-methods` 336 -> 152 KB), `--native` -3,514,368, the JVM jar +1,549 (a cast a read);
  `logging` -5,937, `reflection` -4,818; every other example byte-identical.
- **Calls and fields as the probes answered**: arguments unwrapped and widened (JLS 5.1.2: a `char`
  to `int`, `long`, `float`, `double`; a `short` from a `byte` alone); the refusals in the order
  `Order.java` read off a JDK (the object `null`, the access, then the object's class, the count,
  the arguments; a constructor's enum, abstract class, count, arguments, inner class's `null`
  instance; a typed field access's type first) and in its words, e.g. `Can not set final int
  field X.f to java.lang.String` (naming the object's class), an `InvocationTargetException` of
  the `NullPointerException` an inner class's compiler checks; a member another package may not
  use, of no access modifier `with package access` whatever its other modifiers, any other `with
  modifiers "private volatile"` and the like (probe `Refused`, o40's artefacts, 2026-12-16; java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path`). A final field is set after
  `setAccessible(true)`, never a static one nor a record's. A method of a variable arity has
  `TRANSIENT`'s bit (128); no `strictfp` (no class file of today's has it). `Class.newInstance()`
  throws what the constructor throws as it is.
- **The members the language declares and every modifier as `Members.java` read them off a JDK**
  (`%class-modifiers`): e.g. an enum's constructor private, taking the constant's name and ordinal
  first (the front end's two hidden parameters); an enum's constant `public static final` and
  0x4000; a primitive type and its array 1041, an array of a class `final abstract` and its
  element's access.
- **`getMethods`** (the API's algorithm): per signature as the class sees it the most specific, so
  a method implementing a generic interface's hides it as a JDK's bridge does
  (`Supplier<String>.get()`); not listed (`deviations.md`): the bridge itself, nor a JDK's
  visibility bridge in a public class under one that is not (`Members.java`: `Square.compareTo`
  under a JDK, `Base.compareTo` here). Which of `Object`'s and `Enum`'s methods run: l64's
  `ALWAYS_HELD`. **The list is one text a class** (`%class-members`' kind 3, a JDK class's
  too): runs of `list first last` over the declaring classes' lists of kind 0, which
  `%java-gathered` picks where the program runs. Rejected (measured 2026-12-01): an `aref` a
  method, some 250 B of wasm each in the oversized bodies the backend outlines --
  `examples/java/spring-di` 12,114,043 -> 9,760,318 B (Preview 1), its JVM jar -33 KB,
  `examples/java/logging` 1,190,407 -> 1,173,764, `reflection` -203 B; every other Java
  example byte-identical. Pinned by `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches`
  (`L16`) and java-spec `a-class-is-a-value`.
- **A member's text is lowered only where one can be made in full** (`Method.full0()`): a servlet
  program asking names alone (`HttpServlet.doOptions`) keeps none (the guestbook 2.1 KB).
  `Modifier.toString` reads its words off one string (two arrays of twelve: 2.7 KB of every
  program reaching an access check; the string 0.5 KB).
- **Measured** (2026-11-23): the shop, both YAVI examples, httpbin, mvcfn byte-identical; the
  guestbook +0.6%, the shiori +0.3%.
- **`java.lang.annotation`, `java.lang.ref`, `java.lang.reflect` are in `LIBRARY_PACKAGES`**: a
  compact source file and `import module java.base` name their classes with no import, as a JDK's
  do (no simple name of theirs is in another listed package). Pin: java-spec
  `a-compact-source-file-starts-at-its-instance-main`.
- **Not here**: the JDK's classes, a library's, `Array` and `java.lang.invoke`, generic types and
  annotations: the sections below.
- Pins: java-spec `a-class-is-a-value` (`general()`: every kind of member listed and looked up,
  the texts, calls and refusals, a class's modifiers), the probes on four backends (only a
  `NullPointerException`'s words, the visibility bridge and the constant read again differ from a
  JDK).

## Reflection over the JDK's classes (2026-11-25, l64)

**Invariant: a class of the JDK whose class object the program holds answers its public and
protected members as a JDK 25's reflection lists them -- names, types, modifiers, exceptions,
bridges, `getMethods`, `getFields`, the class's modifiers -- from a table read off a running JDK,
and runs one only where the compiled program holds what it runs: reflection adds nothing to the
program; a program reaching no reflection over a class of the JDK is byte-identical.** Written
from the API documentation (`getMethods`' and `getFields`' published algorithms,
`AccessibleObject`'s access rules) and JDK 25's answers to probes. Nobody opened
OpenJDK's source ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **The table** (`jdk-members.txt`, generated and pinned by `JavaJdkMembersTest`): 738 listed
  classes, 65 named, 612 KB (70 KB deflated in the jar; no program carries it). `getMethods()` and
  `getFields()` are not stored: `JavaJdkMembers` gathers them by the published algorithm, which
  the test holds to the JDK's answers for every class of the library, bridges and inherited
  members included. **A class added to the library changes the table**: the test fails naming the
  regenerated `target/jdk-members.txt` to copy over the shipped one.
- **Which classes answer** (`held`): those `deviations.md` lists; only for them is the table read
  (130 ms of a cold JVM). **A lookup by a name alone answers `named`, not `held`: an interface the
  program reaches only through `getInterfaces()` is refused** as a class whose members are not kept
  (measured, decided, m18): jmustache walks the interfaces of every value's class, and describing
  them -- their members' calls reach every implementation's body -- cost the shiori 77 KB, mustache
  2.5 KB; what is lost is a default method a template names on an interface (`{{stream}}`).
  Except one above a library's class reachability metadata declares ("Reflection from
  reachability metadata"). The full
  tables (`getMethods` ..) still answer `held`. **A JDK class above one answering by name, not
  described itself, has a names-only line** (`jdkNameLines`, `?|` then its methods of no parameter
  and its fields by name): a name it declares none of is `NoSuchMethodException` /
  `NoSuchFieldException`, so `getMethod(name)` / `getField(name)` walk past `Serializable`,
  `Iterable`, `Proxy` as a JDK does; a name it declares is still refused (an abstract class's
  `getMethod("get")` under `Supplier`, a JDK answers `Supplier.get`). Cost (2026-12-10, wasm raw /
  gzip -9): mustache +463 / +366, reflection +123 / +85, logging +99 / +100, spring-di +604 / +397,
  the shiori +1,886 / +510, the rest-controller Worker +1,920 / +451, hello-mvcfn-spring's Worker
  +1,896 / +580; the other Java examples byte-identical. A class object only a member's type gives answers names and kind, no
  members: else the classes its members name would answer theirs, through the whole JDK. Its
  class (a stand-in, `JavaClasses.isStandIn`) has no structure and no instance: `instanceTest`
  answers `NIL`, as for a class nobody has (else `isInstance` called an undefined predicate:
  `ThreadGroup?` in the shiori, 2026-11-28, -439 B; pin: `warnings: ""` of java-spec
  `soft-assertions-collect-what-fails-and-the-chain-goes-on`). `Class`
  and `java.lang.reflect`'s classes answer none (`isReflection`): their members' types are the
  annotations and generic types the subset lacks, and describing them (some 120 methods of no
  parameter, a fifth of those described) cost mustache 16 KB. **One reachability metadata
  names answers** (`jdkRow`, 2026-12-13; an entry of the type alone, as `native-image`
  answers a registered type's lookups: probe `Asks`, Spring Boot asks `Class`'s methods by
  name), and **one above an answering class has its names-only line as any class has**:
  before, `getMethod(name)` on a class of the program under `AnnotatedElement` or
  `InvocationHandler` was refused there instead of walking past. Two lines in every Spring
  module: spring-di +22 B, the Spring Workers +47..52 B raw (the only growth of the corpus,
  2026-12-13). Pinned: java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path` (`isRecord`,
  `isRecorded`). Not kept: the library's own classes
  under a JDK's package that no JDK has public (`ImmutableCollections.ListN`) and a library's
  class no metadata names; both answer as a type no metadata registers (m03, below).
- **What runs (measured, decided): a member runs where the compiled program holds what it runs**
  (`inProgram`; an instance method where every body a call of it can run is lowered), and
  `Object`'s `equals`, `hashCode`, `toString` and `Enum`'s `name`, `ordinal`, `compareTo` wherever
  found (`ALWAYS_HELD`, k89's). Rejected: every member of every held class running -- the invokers
  reached the bodies of every method of no parameter of ~90 classes in mustache and, through
  `Class`'s own, would turn on the full tables of every class, a feedback no size bound holds; and
  an instance method held where one it overrides is called, which reached
  `ConcurrentHashMap.KeySetView`, whose `keySet` the program's narrowed dispatcher never ran. **A
  lookup naming a member by constants** (`String.class.getMethod("length")`) puts it in
  (`literalLookup`), as GraalVM's native image folds it. Any other use is refused where the
  program runs, the member still found with its types: `invoke of java.lang.String.isBlank() is
  not supported by the experimental Java subset where the program uses it only by reflection`; a
  member the library lacks `.. is not supported by the experimental Java subset yet`;
  `Object.getClass()` always (it would carry every class's class object, k89).
- **The representation (measured, m18)**: for the lookups by a name, ONE text of methods and one
  of fields (`%jdk-named-methods`, `%jdk-named-fields`), a line a class by its class object's place
  in `%jdk-types`, which `AccessibleObject.described` finds by identity -- no slot, no arm: an arm
  a class in `%class-method` and `%class-field` (an `eq` test of some 45 B of wasm, the call) cost
  the shiori 73 KB. A line: `+`/`-` public, the class's test number, a module other than
  `java.base`, `|`, entries `name flags returned index [exceptions]` (fields `name flags type`), the
  flags `d` default, `l` the library lacks it, `a` the program does not hold it, `uN` its use. The
  calls are three functions of a number (`jdkFunctions`): `%jdk-tests` a class's instance test,
  `%jdk-methods` a method's call, `%jdk-fields` a field's read and write; numbered by member, kept
  across a session's buffers (`Session.jdkNumbers`: a `Method` a variable holds calls by its
  number; **the arms are kept too** (`Session.jdkArms`): a buffer's three functions replace the
  earlier ones and would drop every arm it did not make itself, `PlaygroundReplTest`), arms of one form shared (`(or (eql k a) (eql k b))`). Against a function a class and a
  dispatcher of `eq` arms: the shiori -22 KB, mustache -3 KB. **Trap: on a threaded wasm target the
  one function went resumable whole** (+38 KB of `_async_resume`): `jdkSuspending` asks the
  analysis of each arm as a function of its own, then splits the arms that can suspend into
  `%jdk-methods-suspending` (wait, a JDBC execute, a lock: a few) from `%jdk-methods-plain`; the
  analysis runs twice, the second from what the first settled ("The rewrite's analysis starts
  from the probe's"). **Trap: dispatch with `cond`, not `case`**: a member
  that can suspend a thread may not stand under a `case` in a resumable body. `%jdk-types` and a class
  object's interfaces are `vector` calls: on wasm an element is its own push
  ([array-literals.md](array-literals.md), "A `vector` call"), cheaper than a list made a vector
  (shiori component -35 KB, mustache -8 KB against that; the JVM -10 KB / -1 KB). Rejected (l64): a member as code (+124 KB in mustache); one vector literal of all
  classes; a function object a class. Constructors stay code (`Constructor.found`): few, made only
  for the full tables and the constructor of no parameter.
- **Protected** (both kinds of class), a JDK's answers: a protected member of another package is
  the caller's where the caller is under its class and, an instance member, the object under the
  caller; a constructor's never (its object is of its own class). A JDK class's member says `(in
  module java.base)` in the refusal; `setAccessible(true)` of a JDK member or class that is not
  public is `InaccessibleObjectException` in a JDK's words, the unnamed module's number the
  declaring class's identity hash in hexadecimal digits written by hand (`Integer.toHexString`
  brought the printer of numbers in a base, 10 KB); `trySetAccessible()` answers `false`.
  **Differs**: a protected static member's `setAccessible` is allowed whoever asks (a JDK checks
  the caller; the library's `setAccessible` is not told it).
- **A reference array a JDK method answers by reflection is of its class** (`jdkCall`,
  `widened`, in a program that asks an array's class: "The class of an array"):
  `(String[]) split.invoke("a,b", ",")` as on a JDK. Each arm answering one records it
  (`(%java-array-widened (call) 'record)`); nearly all are the `values()` of the JDK's enums a
  lookup by name holds (the shiori 22 arms, spring-di 33). Measured 2026-12-10 (wasm raw /
  gzip -9, against the same tree without the records, the records already one constant each):
  the shiori +3,118 / +484, spring-di +3,497 / +912, hello-mvcfn-spring's Worker +3,899 /
  +900, logging +68 / +20, reflection +63 / +28; the other Java examples byte-identical. A
  record is data plus an arm of `%array-class` and the array type's class object, which
  `getClass()` of the answer needs, and each enum's is its own. Not made: one record where
  `Method.invoke` returns, from the method's return type -- the `Method` holds that class
  object only where the program asks return types, and the record's data is the same.
  Rejected (measured): the records of one superclass ending in one shared list ("The class
  of an array").
- **Also**: a program class's `getMethods` gathers a JDK class above it as the table lists it, the
  library's own method standing for it (`jdkStandIn`), so a generic interface's method the program
  implements hides it; a reflective `Object.clone()` refuses a class not `Cloneable`.
- **Measured** (2026-11-25, wasm Preview 1): the shop, both YAVI examples, httpbin, mvcfn
  byte-identical; the guestbook +1,278 B (the held JDK classes' method names, the caller's classes
  and test at each call); mustache +10.0% (624,377 B), the shiori +7.4% (4,106,360 B): jmustache's
  lookups by name make every held JDK class -- of every value `getClass()` can answer and above,
  some 90 in mustache, 250 in the shiori -- describe its members. Of the shiori's +226 KB of
  functions, the class objects of those members' types 46 KB, the arms of `%class-method` and
  `%class-field` 36 KB, the classes' functions and two dispatchers 54 KB, the bodies those reach
  23 KB, resumable bodies 9 KB; and 52 KB of texts in data. **After m18** (2026-11-25, against
  4,117,376 and 624,348 the same day): the shiori 3,867,657 B, mustache 583,786 (pre-l64 3,823,485
  and 567,518). Not made: a class object only a member's type gives as data the library makes at
  first use -- its bound (no such object at all) mustache -4.6 KB, the shiori -32 KB, but there
  every class object carries an instance test (the program reaches `isInstance`), a lambda no data
  makes, and every function over `made` (`forName`, `getModifiers`, ..) would have to learn it.
- **jmustache**: a template naming a member the program calls nowhere (`{{blank}}`, `{{first}}`)
  fails with `MustacheException` where a JDK renders it (deviations.md).
- **Not here**: `canAccess`; the classes above a JDK class are the subset's (`getSuperclass()` of
  `StringBuilder` is `Object`), though `getMethods` gathers by the JDK's; a JDK's private and
  package members (none usable: `setAccessible` of one is refused under a JDK) and its order of
  `getDeclaredMethods` (ours by name).
- Pins: java-spec `a-class-is-a-value` (`jdk()`: the answers above against a JDK's on four
  backends, a template engine's walk to `Enum.name`, a name alone past `Serializable` and `Iterable`
  (and past `Proxy` in `a-program-uses-a-library-read-as-source-from-its-source-path`), the protected members of `AbstractList` and
  `Object.clone` from under and outside, the `String[]` of `split` and an enum's `values()`
  cast and named); `JavaLoweringTest` (`L14`: a member called is in the
  class's function, one called nowhere `a`, one the library lacks `l`, a member's type and `Class`
  answer none); `JavaJdkMembersTest` (the table and the algorithms against the JDK).

## java.lang.reflect.Array and java.lang.invoke (2026-11-25, l65)

**Invariant: an array made of a class object is an array of that class, its class recorded where
it is made and its class object the one a literal or `arrayType()` answers; a method handle is a
member the class objects answer (k89, l64), found and checked by a lookup as a JDK's lookup does
and called through the type a compiler gives the call. A program naming neither package is
byte-identical.** Written from the API documentation (the members of `Array`, `MethodHandles`,
`Lookup`, `MethodType`, `MethodHandle`; `asType`'s conversions and `asVarargsCollector`'s rules;
JLS 15.12.3 for the call's type) and JDK 25's answers to probes.
Nobody opened OpenJDK's source ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **`Array`**: an array's kind is the letter its recorded class's name spells after the `[`
  (`%java-array-kind`), telling a `long[]` from an `Object[]` and a `short[]` from a `char[]`; a
  program calling a native of `Array` arms the records. Elements go through natives typed by their
  Java signatures, so Java's own boxing and widening answer. The refusals are JDK 25's, in its
  order (the dimensions' count before the lengths; for `get`/`set` null, no array, a primitive
  array's `null`, the index, the type) and words (`Argument is not an array`, `argument type
  mismatch`, `Argument is not an array of primitive type`; an `ArrayIndexOutOfBoundsException`
  with no message). **A reference stored into an array of references is not checked**, as the
  language's store is not (deviations.md): it would need every value's class tested against a
  class object by name.
- **One class object per array type** (`%array-type`, made by `Array.newInstance` only where the
  program asks an array its class object): `Array.newInstance(String.class, 0).getClass() ==
  String[].class`, as under a JDK.
- **Method handles are Java over reflection** (the library's `java.lang.invoke`), with k89's
  access, a protected member of another package the lookup class's (the handle then takes its
  objects); a call asks no access again and throws what the member throws as it is. A JDK
  lookup's words: `no such method: C.m(T)R/invokeStatic` (`NoSuchMethodException`,
  `IllegalAccessException`), `symbolic reference class is not accessible: class C, from ..`,
  `Cannot invoke C.m()R/kind with null receiver`.
- **`invokeExact` and `invoke`** (`JavaLowering.polymorphic`): the call's type as JLS 15.12.3
  gives it -- **a lambda's body of no value returns `Object`, javac's answer**. Made at the call's
  first run; in a session at each call (its buffers would share the global's name). Words:
  `handle's method type .. but found ..`; javac's `cannot be applied to given types` (a lambda
  argument), `'void' type not allowed here`.
- **`asType`'s conversions as the API documentation and a JDK's answers give them**, in a JDK's
  words (`Cannot cast X to Y`, `Cannot cast X to <the box of the type>`, `WrongMethodTypeException`
  `cannot convert MethodHandle(..)R to (..)R`) but a value that is no box, refused in the subset's
  cast words without a JDK's modules (`class X cannot be cast to class java.lang.Number`).
- **No box's class object in the conversions** (a box is asked of a value of it,
  `to.isInstance(zero(from))`): written as `Integer.class` and the seven others, they would be held
  class objects whose members l64 describes, `Adapted.java` 402,967 B of wasm against 265,581 B.
- **`MethodType`**: every factory makes a new one, `equals` but not `==` (a JDK's are, by a cache
  the specification does not promise). `void.class` is `Void.TYPE`, as javac writes it.
- **Measured** (2026-11-25): the examples and `Plain` (an `Object` array asked its class)
  byte-identical. Not made: folding a handle of constants into a call where the program is
  compiled would save at most the 31 KB of reflection in `Handled` (208,064 B of wasm), and only
  for lookups of constants.
- JUnit Jupiter's `assertArrayEquals` of `Object[]` runs, its messages JUnit 6.0.3's under a JDK
  but for identity hashes.
- **Not here**, refused by name: `VarHandle`, `MethodHandles`' combinators, `findGetter` and a
  field's other handles, `findSpecial`, `bind`, `Lookup.in`, `privateLookupIn`,
  `MethodHandleInfo`, `CallSite`, `LambdaMetafactory`.
- Pins: java-spec `a-class-is-a-value` (`arrays()`: each kind and its class object, arrays of
  arrays, every refusal; `handles()`: lookups, method types, exact and adapted calls with each
  refusal, a varargs collector, a JDK's member by constants, a statement's and a lambda body's
  type).

## Reflection from reachability metadata (2026-11-25, m03)

**Invariant: a class a computed name finds, and what of a library's classes reflection runs, is
what GraalVM reachability metadata declares, read where the program is compiled from
`META-INF/native-image/` of the source tree and of each root (a library's jar or sources jar
brings its own); a declared library class answers its members as a program's class does and runs
the declared ones; a program reflecting over no class an entry names is byte-identical. A class
read from a class file (`JavaClasses.fromClassFile`) is no library's: reflection answers its
members whole and runs them, as a JDK's.** The
user's choice (2026-11-24) over k89's tables for a library's class. Written from GraalVM's
published documentation of the format (its Reachability Metadata page) and the answers of JDK
25.0.5.1 and Oracle GraalVM `native-image` 25.0.5.1 to probes.
Nobody read GraalVM's or OpenJDK's sources
([java-frontend-provenance.md](java-frontend-provenance.md)). User-facing: `doc/*/java/index.md`,
"Reflection from reachability metadata".

- **What `native-image` answers (measured, default options); where this differs, the JDK's
  answer**: a type a `reachability-metadata.json` entry names answers every query, and an
  unregistered member run is `MissingReflectionRegistrationError: Cannot reflectively invoke
  method '<its text>'` (here the constructor of no parameter runs); an older `reflect-config.json`
  entry answers only the members it registers (here its class lists all); a type no entry names
  answers `[]` to `getDeclaredMethods` (here too; names where a program asks no more of a method
  than its name, l37) and `NoSuchMethodException` to a computed `getMethod`, while a constant `getMethod("run")` or `getDeclaredConstructor()` on its class
  literal is folded and runs. `Class.forName` of a name no entry registers is
  `ClassNotFoundException` (`--exact-reachability-metadata`: `MissingReflectionRegistrationError:
  Cannot reflectively access the class 'X'`), of a constant folded, registering nothing for a
  computed name (here, `literalForName`, that finds it too). `typeReached` is asked as the program
  runs, no entry counting before the class is initialized (here a condition is the compile's
  reach, `reachedTypes`: an entry counts from the start of a program reaching its class anywhere).
  A JDK class is no different (`String.strip` no entry names is refused). On the probes every line
  this prints that differs from the JDK's, `native-image` prints differently from the JDK too.
- **What `native-image` answers of a class no entry names, beyond its members, measured
  2026-12-07** (the probe of "Generic types, records and the annotations of members"): its
  generic superclass and interfaces, its type parameters and their bounds, its annotations,
  as a JDK does.
- **Read only where the program reaches a member of `Class` that reflects** (`REFLECTED`;
  `JavaReachabilityMetadata`), by a JSON reader of its own (RFC 8259; no JSON is a compile error at
  `file:line:column`); the `resources` entries where it computes a resource's name ("Resources").
  Not read: lambdas, `unsafeAllocated`, `serializable`, JNI, `allRecordComponents`, bundles.
  The `proxy` entries: "Proxies", below.
- **`Class.forName`** of a name no entry declares is `ClassNotFoundException`, GraalVM's default
  answer, which a library probing for an optional class (SLF4J, Commons Logging) catches.
- **A library's class an entry names** is described as k89 does a program's; `runs` decides what
  runs: a member an entry declares (by the types reflection answers it takes -- an inner class's
  constructor the instance around it first -- or an `all*` flag) and the constructor of no
  parameter, declared or not. Any other has l64's `MEMBER_ABSENT`, refused where used in l64's
  words. Rejected: GraalVM's `MissingReflectionRegistrationError`, an `Error` of GraalVM's own
  package a program cannot name under a JDK, whose new words would change every program reaching
  the refusal (mustache's `%class-method` arm). A lookup naming a library's member by constants
  declares it (`libraryLookup`). A library's class no entry names answers as a type no
  metadata registers ("A class whose members the program does not keep", below).
- **An entry naming a JDK class** makes it findable and held (l64 describes it) and puts in the
  members it declares as a constant lookup does (`jdkMetadataMembers`).
- **A library's annotation interface whose class object the program holds is declared whole**
  (`allDeclaredMethods`, `declare`), and every class's modifiers are answered from its
  declaration (`classModifiers`): what `native-image` 25.0.5.1 answers with no metadata
  (measured 2026-12-01, `.todo/artefacts/n47-spring-context-di-program/probes/annotations`:
  an annotation type's methods, defaults, meta-annotations, a call by a computed name; a
  plain library class's modifiers, its constructor of no parameter; `getDeclaredMethods` of
  that class `[]`). Spring reads its own annotation types' attributes this way
  (`AttributeMethods`) and asks the modifiers of its post-processors' classes.
- **The shared repository** (`oracle/graalvm-reachability-metadata`, CC0-1.0, release 1.1.14):
  2,445 metadata files, 49,003 reflection entries naming a class, 14,820 of them a JDK class and
  4,688 a class the library has (277 classes, 1,817 members) -- mostly what a JDK's own code asks
  by reflection where the metadata was traced (`Object.<init>()` 77,
  `Thread.getContextClassLoader()` 63, `String.serialVersionUID` 58, `Buffer.address` 49,
  `ClassLoader.classLoaderValueMap` 29). pgjdbc 42.7.3's 95: 20 of `org.postgresql`, each under
  a `typeReached`; 75 of the JDK, 62 its security providers (`sun.security.*`,
  `com.sun.crypto.provider.*`) and 13 of classes the library has (the `java.sql` methods a pooled
  connection's proxy calls, `AccessController.doPrivileged`). Commons Logging 1.2's 7 are all its
  own (`LogFactoryImpl.<init>()`, `Jdk14Logger.<init>(String)`: what Commons Logging without
  SLF4J needs); `jakarta.servlet-api` has none of reflection, `slf4j-api` two of the JDK.
- **Decided: the repository is read by a switch**, `--java-metadata-repository VERSION|PATH`, for
  the coordinates `--java-source-dep` resolved (the Maven plugin's `metadataRepository`). Not by
  default: a network fetch (3.4 MB) of an artifact the program does not name; GraalVM's plugins
  read it by default because `native-image` refuses whatever nothing declares, where the subset
  answers a program's classes whole and a JDK class's members where it holds them. **Its entries
  naming a JDK class are not read** (`ofTheJdk`): they describe a JDK's own reflection, which the
  library, written apart, does not make. Measured with Commons Logging 1.3.6 (a program logging
  once, the interpreter): its own two entries make it pick `Jdk14Logger` and log as a JDK does;
  the repository's seven also declare `SimpleLog.<init>(String)`, whose members name
  `java.text.SimpleDateFormat`: the compile was refused, and since m17 (2026-11-25) it warns
  seven times and runs (`describedAbsent`, "A library from the source path"), so the reason
  left for not reading by default is the fetch.
- **Measured** (2026-11-25, wasm Preview 1): the examples (the shop, both YAVI examples,
  mustache, httpbin, the guestbook, mvcfn, the shiori) and `examples/java/jdbc`'s `Notes` (its
  sources hold no metadata) byte-identical. `examples/java/reflection` 828,680 B, of which YAVI's
  one entry (`ViolationDetail`, all its declared methods; without it the program refuses there)
  3,695 B and the program's own two entries some 16 KB. pgjdbc's 20 entries are not measured:
  pgjdbc does not compile yet (`.todo/l22`).
- **Pinned by** java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
  (`reflection()`: the cases above, an older entry in the library's jar and a condition reached
  among them, the JDK's answers on four backends);
  `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath` (a member no entry
  declares refused, a class none names not found, the repository's entries read and its JDK ones
  not, metadata that is no JSON refused at its position); `examples.yaml`'s
  `java/reflection/src/main/java/com/example/reflection/Reflection.java`, which `native-image`
  builds from the same metadata (`mvn -Pgraalvm package`), printing the JDK's lines there too.
- **The classes and interfaces of a library above a declared one are declared too**
  (`declare`, no member running past the constructor of no parameter), and the JDK's interfaces
  above them answer a lookup by a name (`held`, the exception to m18's rule below): Spring asks
  `getMethods()` of `FormatterRegistry` (above it `ConverterRegistry`, which no entry of the
  agent's names) and `getMethod("close")` of `ResourceUrlProvider` (above it
  `ApplicationListener`, then `java.util.EventListener`). The JDK's answer: `native-image`
  25.0.5.1 (probes of 2026-12-10, not kept) answers a declared class's
  `getMethods()` whole, but of a class above it only the members its image keeps (a public
  inherited method, a default one; not an abstract, protected or private one), and of a JDK
  interface above none. Cost (raw / gzip -9, before the one class of a marker annotation of
  "Annotations read where the program runs"): hello-mvcfn-spring's Worker 5,238,807 /
  1,544,260 -> 5,320,800 / 1,561,461 (the members of `UrlBasedViewResolver`,
  `WebContentGenerator` .. above `DispatcherServlet`'s default strategies, most of it the
  classes of their JSpecify `@Nullable`s); rest-controller's alike.
  **Measured again on the Spring Boot Worker** (2026-12-16, `spring-boot-webmvc`, the rule
  switched off in a build that is no valid one): 7,691,044 / 2,623,752 -> 7,487,677 /
  2,567,829 (-203,367 / -55,923: the reflection tables -122,099 of code, data -59,382), the
  README's twelve requests answered as before; Jackson's entries alone (`JsonMapper`, its
  `Builder`, `JsonFactory` and the classes above them, `ObjectMapper` and `MapperBuilder`
  some 50,000 characters of IR each) -94,446 / -27,831. Those answering members none of
  which runs are lines of the texts since: "A library's class none of whose members runs is
  a line too" below.
- **Binding hints of Spring's AOT output: what they cost, and why none is left out**
  (closed Worker of rest-controller's `WebMvcApplication`, raw / gzip -9; 2026-12-18 on
  2440a8732, 2,600,190 / 1,255,897): the 17 entries with `allDeclaredFields` /
  `allDeclaredConstructors` and method lists (`ResponseEntity`, `HttpEntity`, `HttpHeaders`,
  `MediaType`, .., tiny-json's two) not declared: 2,480,329 / 1,213,595 (-119,861 /
  -42,302; 2026-12-17, before the data pack: 3,508,397 / 1,232,888 -> 3,390,657 /
  1,204,048, `spring-boot-webmvc`'s 7,178,073 / 2,444,251 -> 7,061,262 / 2,415,002 with its
  16). **`findable` is not the cost** (the premise of 2026-12-17, overturned): the 17
  declared and kept out of `findable` give 2,600,192 / 1,255,680 (+2 / -217), every entry
  but the two the start-up asks by name (`Jdk14Logger`, the generated initializer) kept out
  2,596,476 / 1,252,525 (-3,714 / -3,372: a program finding less, no valid one). Each is a
  class value without it, an arm of `%class-of` (`classOfFunction`: `getClass()` of an
  `Object` answers every class the program makes), and a declared class's listed methods
  run for any `Method` (`reflectiveCalls`), as a native image compiles every registered
  method. So no lowering leaves them out: a program binding them (Jackson) needs them, and
  which class objects reach a member lookup the lowering does not follow. Not the cause
  either: `X.class.isAssignableFrom` literals (no class object made of one, by
  `Class.assignableFromName`: +612 raw, -667 gzip, reverted).
  **Where the entries come from**: `ControllerMappingReflectiveProcessor.registerReturnTypeHints`
  (Spring Framework 7.1.0 and `main`) registers the generic return type itself where the
  class or the method carries `@ResponseBody`, the arm before the `HttpEntity` one, so a
  `@RestController` method returning `ResponseEntity<T>` registers `ResponseEntity`'s
  properties, `HttpHeaders` with every accessor's type among them. JDK probe
  (`BindingHintsOfResponseEntity.java` of
  `.todo/artefacts/o60-report-to-spring-the-binding-hints-of-a-responseentity-return/`):
  24 types for a `@RestController`, 2 for a `@Controller`. The example's one such method is
  its `@ExceptionHandler`; returning `String` under `@ResponseStatus` instead (a scratch
  copy, `mvn -Pwebmvc package`): 96 -> 77 reflection entries, the Worker 2,513,159 /
  1,222,940 (-87,031 / -32,957), the component 13,313,517 / 2,799,407 -> 13,112,163 /
  2,774,294. Spring's to change (`.todo/o60`). `examples/java/rest-controller`'s handler
  returns `String` since 2026-12-20 (closed module by `mvn package`, before -> after):
  `WebMvcApplication`'s Worker 2,537,486 / 1,241,093 -> 2,445,386 / 1,206,410 (-92,100 /
  -34,683), its component 13,262,394 / 2,788,011 -> 13,059,920 / 2,758,494; `Application`'s
  Worker, which has no AOT output, 2,147,380 / 1,057,169 -> 2,149,146 / 1,058,064 (+1,766 /
  +895). `spring-boot-webmvc` and `spring-boot-runtime-hints` keep theirs.
- **A computed name's classes evaluated where the program is compiled: measured, not taken**
  (2026-12-18 on 2440a8732; closed Workers by `mvn package`, raw / gzip -9). What an entry
  of the examples' JSON says is what a run decided, not what constants spell:
  - **Census** (`WebMvcApplication`'s Worker): through the 18 parameters that pass a name
    on to `Class.forName` / `loadClass` (`ClassUtils.forName`, `isPresent`,
    `resolveClassName`, `createLogFromClass`, ..), 70 call sites give a constant -- one
    names a class the source path has and no entry declares (`RestClientException`,
    `DisconnectedClientHelper`'s static initializer), the others a class nobody has or one
    a constant lookup finds already -- and 30 a name computed where the program runs (a
    bean definition's class name, SpEL's `T(..)`, an annotation attribute, a property
    editor's text, `findEditorByConvention`'s `+ "Editor"`, `spring.factories`' values,
    ..). Nothing bounds those, so every active entry stays findable.
  - **Commons Logging's `DISCOVER_CLASSES`** (`{ Jdk14Logger, SimpleLog }`) is tried in
    order until one makes a `Log`: a sound evaluation finds both. `SimpleLog` declared
    beside `Jdk14Logger`: hello-mvcfn-spring's Worker 1,813,816 / 893,305 -> 1,819,663 /
    895,272 (+5,847 / +1,967; 2 statements more that throw where they run), spring-di
    (Preview 1) 3,609,810 / 1,055,480 -> 3,617,520 / 1,058,532 (+7,710 / +3,052). The
    entry the front end would declare itself costs a program logging through SLF4J, which
    reaches `LogFactoryImpl` and never runs it: `examples/java/logging` 750,158 / 215,044
    -> 753,964 / 216,318 (+3,806 / +1,274). No entry with `slf4j-jdk14` beside Commons
    Logging (its `Slf4jLogFactory` is a constant name): hello-mvcfn-spring's Worker ->
    1,826,858 / 899,161 (+13,042 / +5,856).
  - **`DispatcherServlet.properties`** names 14 classes, made for the strategies the
    context holds no bean of; the examples declare the 7 or 4 their context lacks. All 14
    declared: hello-mvcfn-spring's Worker -> 2,158,705 / 1,053,346 (+344,889 / +160,041:
    the annotated controllers' mapping and adapter), rest-controller's `Application`
    2,199,973 / 1,070,209 -> 2,224,944 / 1,083,793 (+24,971 / +13,584).
  - **The two `resources` entries** bound the table more than they name files: without
    them hello-mvcfn-spring's Worker is 2,088,472 / 1,109,603 (+274,656 / +216,298), every
    file carried ("Resources": no static bound reaches Spring's lookups).
- **A constant name handed on to `Class.forName` finds its class** (2026-12-22,
  `forwardsName`, `forwardedForName`, `JavaClasses.forwardedNames`): a parameter of a static
  or private method, of the program or a dependency, that the method passes unassigned to
  `Class.forName` or to such a parameter of another (`ClassUtils.isPresent` -> `forName` ->
  `Class.forName(name, false, loader)`); a call giving a constant there makes the class
  findable -- a class of the source path, and a class of the JDK's where the JDK's table
  lists it (`JavaJdkMembers`, `listed`). A JDK finds a class of its class path and has its
  own whatever the class path, and `findable` only ever answers what a JDK finds, so the
  rule cannot answer otherwise than a JDK. A class a JVM loads and refuses to link is
  found too, taken out before the name was met or after (`JavaClasses.unlinkedClass`; "A
  library from the source path", its class object). A class of the PROGRAM asked through a
  library's helper is not found, on a JDK either: the library's loader does not reach the
  source launcher's classes (`Class.loaderOf`). Why: `DefaultRestClientBuilder`'s
  `JDK_CLIENT_PRESENT` and `DefaultHttpMessageConverters`' `JACKSON_PRESENT` ("One thread of
  a component", `RestClient`).
  **What it finds in the Spring programs** (the names a JDK finds and a native image with no
  metadata does not): the three MVC Workers one, `RestClientException`
  (`DisconnectedClientHelper`'s set of the exceptions that are no client's disconnect); the
  Boot example nine -- `tools.jackson.databind.ObjectMapper` (`WebMvcConfigurationSupport`,
  `DefaultHttpMessageConverters`, Boot's `JsonParserFactory`), `RestClientException`,
  `OncePerRequestFilter` (`AbstractFilterRegistrationBean`), `StandardServletEnvironment`,
  `ConfigurableWebEnvironment`, `ServletContextResource`, `JacksonAnnotation`
  (`BindingReflectionHintsRegistrar`), `jakarta.servlet.Servlet` (log4j-api's `Constants`),
  `org.apache.logging.slf4j.SLF4JProvider` (Commons Logging). With `ObjectMapper` found
  Spring MVC registers its Jackson advice (`JsonViewRequestBodyAdvice`,
  `JsonViewResponseBodyAdvice`), which ask a class literal of a class a JVM refuses to link
  on every request: every Boot request was a 500 until that literal answered.
  (`ch.qos.logback.classic.LoggerContext`, `SLF4JBridgeHandler` and
  `java.util.logging.LogManager` are found by the AOT output's and the starter's entries.)
  **What a class found costs** (2026-12-22; closed Workers by `mvn package`, raw / gzip
  -9, base 6be824aa8 -> this rule with the class object of "A library from the source
  path" and a refusal's words cut where it runs): hello-servlet the same bytes (205,344 /
  90,269); hello-mvcfn-spring 799,624 / 437,450 -> 799,710 / 437,485 (+86 / +35);
  mvcfn-spring 1,672,878 / 826,184 -> 1,672,154 / 825,420 (-724 / -764); rest-controller
  1,933,852 / 955,153 -> 1,934,164 / 954,340 (+312 / -813); `spring-boot-webmvc` 4,524,226
  / 2,210,814 -> 4,526,000 / 2,208,541 (+1,774 / -2,273), its component 5,099,332 /
  2,481,884 -> 5,097,550 / 2,480,323. A class found is its class object, which the program
  then holds as a JDK does (`DisconnectedClientHelper`'s set), an arm of `%class-named` (12
  B) and one of `%class-initialize` where it or a class above has an initializer
  (`NestedRuntimeException`'s, 23 B), and what it is used for (the Jackson advice). On the
  tree before the range-coded pack (c3024a058 -> the same change) the four were +149 /
  +119, -553 / -549, +212 / -94 and -659 / -1,001: the pack takes the words cut for less
  than their length, so the raw bytes of three Workers are not paid. Paid by
  `%class-named` as one text ("A class by a computed name").
  **By function** (2026-12-22, after the text; the source path's names on and off in one
  jar, `-Drontolisp.wasm.debug-func-sizes`): `rest-controller -Pwebmvc`'s Worker 2,120,710 /
  1,031,058 -> 2,121,499 / 1,031,995 is code +16 B in the same 16,019 functions and the
  packed data +773; the component +102. No dispatch ladder moves: the 14 functions and
  +3,193 B of code the rule cost on its own tree are gone.
  Not followed: `ClassLoader.loadClass`, a name a method builds (`ClassUtils.forName`'s
  nested-class retry), a method that is neither static nor private.
  Pinned: java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
  (`geo.Formats.present`: `java.util.concurrent.Flow`, a class of the library in the file
  of another, the program's own class, two names nobody has);
  `FetchSpecE2eTest#javaHttpServer`'s `spring-boot-webmvc` and `spring-boot-rest-client`
  under `spring` (the nine names' paths, the requests a JDK's on every leg).
  **Checked at request level with the rule** (2026-12-22, 6be824aa8 merged, the native
  binary's compiles but for the example's first eight legs; 0 failures, 0 skipped):
  `spring-boot-webmvc` 84 on its seven compiled legs, `spring-boot-rest-client` 63 on its
  nine, the five other Spring programs 141 on `closed`, `component-closed` and the
  interpreter.
- **A condition the classes the program has decide: measured, not kept** (2026-12-18 on
  2440a8732; the diff: `.todo/artefacts/o27-spring-aot-output-compiled-to-wasm-no-hand-written-metadata/class-presence-outcomes.diff`).
  Spring's `PreComputeFieldFeature` computes every `org.springframework..*Present`
  `static final boolean` where a native image is built; here `ClassUtils.isPresent` of a
  class nobody has is `false` in every run (the class path is fixed where the program is
  compiled). Upper bound, a measurement build deciding such a field as `decidedOf` decides
  one (initializer not run, reads folded; unsound as built: nothing proves the helper
  completes and does nothing else): hello-mvcfn-spring's Worker -6,464 / -3,950, its
  component 9,827,748 / 2,145,734 -> 9,750,255 / 2,131,848 (-77,493 / -13,886),
  `WebMvcApplication`'s Worker -12,712 / -7,330, `spring-boot-webmvc`'s 5,201,170 /
  2,488,692 -> 5,193,387 / 2,483,851. The sound half, built: the source followed with no
  class declared (`Class.forName` of a name nobody has never returns; a
  `Map<String, Class<?>>` its file fills only by `put(type.getName(), type)` holds none
  under such a name: `ClassUtils.commonClassCache`), the initializer kept, only the `if`
  statement such a condition never takes left out (49 `if`s of the program): the Worker
  1,813,888 / 893,253 (+72 / -52: the start-up fold drops those branches already), the
  component 9,813,149 / 2,142,439 (-14,599 / -3,295). The rest of the bound is the
  initializers elided and their classes needing no initialization, which takes proving
  `ClassUtils.isPresent` throws nothing and does nothing a run can tell (its class's
  static initializer included). **Trap**: a walk that resolves names through `find` /
  `classNamed` declares and marks classes used ahead of the lowering, which reorders every
  program's output; `JavaClasses.known` alone answers a class of lower precedence where
  the right one is not declared yet.
- **Lookups through a helper** (2026-12-12, `forwardsLookup`, `passesLookup`,
  `JavaClasses.forwardedLookups`): a static or private method whose member lookup takes the
  class, the name and the types from its parameters, none assigned
  (`ClassUtils.getMethod(clazz, methodName, paramTypes)`), declares what a call giving a class
  literal and a constant name names, as `libraryLookup` declares the lookup written with them;
  a helper passing its own parameters on (the types by variable arity or an array) is one in
  turn. `native-image` 25.0.5.1 (probe of 2026-12-12, not kept): a helper of
  `ClassUtils.getMethod`'s shape (the lookup in its first statement) folded; one that walks
  `getMethods()` before its lookup not (`NoSuchMethodException`). Here both: the JDK's answer.
- **A constant name looked up in a class the program computes** (2026-12-12, `askedArms`,
  `Method.declares`): the names `getMethod`/`getDeclaredMethod` give as a
  constant on no class literal (`JavaClasses.askedNames`) answer, of a class whose members are
  not kept, `null` from `%class-method` where it declares no method of no parameter of the
  name (`getMethod` walks on, to `NoSuchMethodException`), as a JDK answers; refused where it
  declares one; any other name finds none (2026-12-13, below). A class's declarations: the JDK's table of a class of
  the JDK's (public and protected, as `jdkNamed`), the source of any other, the library's own
  classes that are no public class of the JDK's among them; a class of the JDK's the library
  does not have finds none (before 2026-12-13 refused, an arm each, 57 in `Application`).
  `native-image` answers
  `NoSuchMethodException` of an unregistered type even where it declares the method. Spring's
  destroy-method inference (`getMethod("close")`, `"shutdown"` of each `@Bean`'s class) needs
  no entry. Cost: webmvc-fn-lite.md, "Component scanning through Spring's AOT engine".
  Rejected: a `!` line per class in the JDK's text, each class a `%jdk-types` place (+41-48 KB
  raw: 32 KB of text, 8.9 KB of image, the places forcing the class objects into it).
- **A class a local holds that a constant names** (2026-12-14, `heldName`, `heldLookup`): a
  local initialized with `Class.forName` or `ClassLoader.loadClass` of a constant and assigned
  nowhere (`JavaClasses.assignedVariables`; an assignment lowered later lowers the program
  again) is that class, or the call threw. A member lookup in it is the one written with the
  class literal (`literalLookup`), none where the program has no class of the name, and the
  census leaves it out. `VfsUtils`' nine names (no JBoss VFS), raw / gzip -9: hello-mvcfn-spring's
  Worker 2,957,069 / 1,119,416 -> 2,955,994 / 1,119,492, rest-controller's 3,225,943 /
  1,226,033 -> 3,224,823 / 1,225,501, spring-di (Preview 1) -552 raw; the other Java examples
  byte-identical. The census's cost left there is `DisposableBeanAdapter`'s `close` /
  `shutdown`, of a computed class. Pinned by java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path` (`geo.Loaded`, `geo.Absent`).
- **A class whose members the program does not keep answers as a type no metadata registers
  in an image** (2026-12-13; before, every question of it was refused where the program ran):
  a library's class no entry names, the library's own under a JDK's package that is no public
  class of the JDK's, a lambdas' class, a class object only a member's type gives, `Class`
  and `java.lang.reflect`'s with no entry. It declares none -- the four `getDeclared*` lists
  and `getDeclaredClasses` empty, a lookup by a computed name or by types
  `NoSuchMethodException` / `NoSuchFieldException` --; its public methods are those of the
  classes above that answer theirs (`Class.publicListed`, the class chain read off the
  object), its public fields those of the classes and interfaces above. One whose signature
  nothing reads (the library's own under a JDK's package, a lambdas' class) names no generic
  type: the last arm of `%class-generic`, where `Types.jdk` with no line answers `null` for
  the class and refuses a member; a library's class and a public class of the JDK's answer
  their own signature as before. Spring Boot's start asks all three of classes nothing registers
  (`ReflectionUtils.findMethod` over `Class`'s interfaces, the signature of a
  `LinkedHashMap.values()`'s class, `NullBean` by a computed name).
  `native-image` 25.0.5.1: probes `Listing`, `Unkept`, `Inherited` of
  `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/README.md`.
  **Still refused, each a question a JDK answers from the class itself and the lowering can
  tell**: a constant name of no parameter the class declares (`Method.declares`), a name of a
  JDK class's names-only line, `getRecordComponents`, the generic questions of `Class`,
  `Constructor` and `TypeVariable` with no entry (`unread`, an arm only where the program asks
  a class its own signature: a JDK declares the three with type parameters).
  **The library's own classes under a JDK's package answer the modifiers and the annotations
  their declarations write** (2026-12-14, o34; refused before): Jackson asks both of a
  value's class (`ClassUtil.isNonStaticInnerClass`, `AnnotatedClassResolver`) to write a
  `List.of(..)`. A documented deviation, measured on JDK 25: `List.of(..)`'s is `static final`
  (0x18) with one annotation there, `static` with none here; `emptyList()`'s `private static`
  (0xa); `HashMap.keySet()`'s `final` (0x10), not static. **`%class-annotations` tests the
  refused classes where such a class is made** (the reflection's: few), its last arm none
  (lambdas too); else the classes answering none, as before: the library's own are each
  collection's and iterator's implementation. Spring Boot's Worker 82,294 -> 12,213 B of that
  function (the whole module -69,750 B, gzip -8,900); a JDK annotation's class is such a class
  (`rontolisp.internal.JdkAnnotations`), so a program asking a JDK class's annotations takes
  that table too (`JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms`,
  its 600 classes of none no test: 240,863 -> 240,696 B, 2026-12-14).
  **Differs from the image, measured**: a method the class overrides is the class above's
  (the image: none of the name; its call runs the override); `getMethods` and a typed
  `getMethod` leave out a registered interface's default method. The walk that does both as
  the image does cost `publicListed` 3,195 B of wasm on arrays and 1,334 B on an `ArrayList`,
  against 165 B: logging +2,895 / +1,040 / -60 B raw.
  **Sizes** (Preview 1 or the Worker module, raw / gzip -9, against the commit before; 18 of
  the 28 programs byte-identical, none grows): mustache -12 / -8, reflection -240 / -97,
  logging -60 / -18, the guestbook -1,145 / -98, the shiori -4 / +1, spring-di 3,741,314 ->
  3,687,113 / 1,341,003 -> 1,295,284 (`--closed` size build -53,343 / -46,099), the MVC.fn
  Spring Worker 3,201,093 -> 2,956,273 / 1,176,996 -> 1,118,119, the rest-controller Worker
  3,489,062 -> 3,235,690 / 1,289,408 -> 1,227,657, the webmvc one 4,312,349 -> 4,001,924 /
  1,574,340 -> 1,499,112. The bytes were data, the table of the names each class declares
  (`%declared-methods`), which a program answering its methods in full made beside them: the
  MVC.fn Worker's data section -243,227 B (at `--optimize=size`, with no start-up image,
  7,447,363 -> 7,202,323 the same way), spring-di's -51,765 B.
  **Trap: `%declared-methods` is made only where the methods are answered by name**
  (`memberKinds & 1 == 0` and `getDeclaredMethods` reached); in full `methods0` is `NIL`
  (`JavaLoweringTest`, `L16`). **Lost**: the refusal naming the class -- a serializer walking
  the fields of a library's class no entry names writes nothing, as in an image.
  Pinned by java-spec `a-class-is-a-value` (`unkept()`),
  `a-library-s-code-naming-what-the-subset-lacks-throws-only-where-it-runs` and
  `a-program-uses-a-library-read-as-source-from-its-source-path` (`geo.Extended`).
- **Pinned by** java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
  (`reflection()`: `geo.Rect`'s `close`/`shutdown`, `geo.Formats.method` through
  `found`), four backends and the JDK.
- **Reporting what was answered as unregistered** (2026-12-16, o31): `--java-reflection-report`
  prints, on the standard error where the program runs, each reflection question of a class
  whose members it does not keep and each computed `Class.forName` name it found no class
  for -- `<question> of <class>, whose members the program does not keep, answers as
  unregistered: declare the class in reachability metadata`, `Class.forName("<name>") found no
  class: declare the class in reachability metadata` -- once per class and question; the
  interpreter (CLI and its REPL evaluator) and a compiled output report only with the
  flag. Questions hooked in the library `Class` through natives `unregistered(Class,String,int,int,String)`
  and `unregisteredName(String,int)` (`JavaIntrinsics`), the question an id and the member's name
  where looked up by one (the texts live in `java.lisp`, pruned when unreachable, so the
  library source holds no new string literal and the unflagged IR is identical): getDeclaredMethods, getDeclaredMethod,
  getMethod, getMethods, getDeclaredField, getField, getDeclaredFields, getFields,
  getDeclaredClasses, getDeclaredConstructor, getConstructor, getDeclaredConstructors (which
  getConstructors reaches), getTypeParameters, getGenericSuperclass, getGenericInterfaces
  (generic ones only for a class whose generic signature is unregistered: a dependency class
  answers its own) and `Class.forName` misses. With the report off the intrinsic emits a
  dropped statement (`JavaLowering.expressionStatement`, `reportDropped`), so no form and no
  byte: rest-controller's and spring-boot-webmvc's `--dump-ir` are byte-identical to the
  tree before, and the six examples' 13 wasm outputs rebuilt with both jars (`mvn package`;
  base 8bf5bd18b against this branch) are sha256-identical: hello-mvcfn 9,881,184 /
  worker 2,458,121 B, rest-controller 11,775,515 / worker 2,952,894, spring-boot-webmvc
  27,172,419 / worker 7,178,073, yavi 4 outputs, spring-di 2, mvcfn 1. **Trap: a question
  string written in `Class.java` is interned to a `%stringNNNN` global even where its
  report statement is dropped** (spring-boot-webmvc +156 code / +315 data B); the hooks
  pass question ids and the texts live in `java.lisp`. The predicate is generated per program as
  `%class-unregistered`: unkept = `ClassType` not `reflected`, not a JDK class the tables
  answer (`held`/`named`/`jdkTabled`), arrays and primitives excluded; the synthetic
  lambda class (kind bit 29) is unkept for both member and generic questions. **Decided
  against a compile-time report of the classes whose class objects the program holds and
  keeps no members of**: measured on rest-controller, that report lists 2,313 classes (2,315
  with the Jdk14Logger entry removed; 20,835 distinct names over the passes), and with the
  entry removed the Jdk14Logger class object is not made at all (its reference is a computed
  `Class.forName`), so neither the class nor the question is named. Measured on
  `examples/java/rest-controller` with the Jdk14Logger entry removed, on the interpreter:
  before the report the run fails at `LogConfigurationException: No suitable Log
  implementation`, naming no class; with `--java-reflection-report` it prints five
  `Class.forName` lines before that failure (WeakHashtable, SLF4JProvider, Slf4jLogFactory, Jdk14Logger,
  SimpleLog -- a name probing does not have is reported too, where `native-image` has no
  class to report; Jdk14Logger is the class to register). Pinned by
  `JavaClassPathCliTest#aJavaProgramReportsReflectionOnUnkeptClassesOnceEach` (interpreter,
  JVM, wasm, component).
- **Not here**: `Class.forName` of an array type (`[Ljava.lang.String;`); a library's class
  above a class of the program is not declared by it (`getMethods()` of `WebMvcConfigurer` an
  `@EnableWebMvc` configuration implements needs its entry, which the agent writes); record
  components ("Generic types, records and the annotations of
  members", below); a configuration file of another name a library's `native-image.properties`
  names (`-H:ReflectionConfigurationResources`).

## Proxies (`java.lang.reflect.Proxy`)

**Invariant: `Proxy.newProxyInstance` answers an instance of a class written where the program
is compiled, one a list of interfaces -- a list the call writes as class literals, one a
`proxy` entry of the reachability metadata declares, in its order, or the list of one
annotation interface a file writes where a call computes its list ("Decided 2026-12-13",
below) --, each method of which is the handler's `invoke(proxy, Method, args)`; any other list
is refused by name where it runs (`UnsupportedOperationException` naming the entry to
declare); a program reaching no `newProxyInstance` is byte-identical, and one reaching it with
no list holds the refusal alone.** Written from the API specification of `Proxy`, `InvocationHandler` and
`UndeclaredThrowableException`, GraalVM's Reachability Metadata page (the entry's form) and
the answers of JDK 25.0.5.1 and Oracle GraalVM `native-image` 25.0.5.1 to probes
(`.todo/artefacts/o15-java-lang-reflect-proxy-from-reachability-metadata`, whose `README.md`
gives each behaviour's basis). User-facing: `doc/*/java/index.md`, "Reflection from
reachability metadata"; `doc/*/java/deviations.md`, "A proxy class is written when the program
is compiled".

- **What `native-image` answers (measured 2026-12-10)**: a list written as class literals at
  the call, or in the local variable handed to it, needs no entry; a computed list no entry
  declares is `MissingReflectionRegistrationError: Cannot reflectively access the proxy class
  inheriting [..]`, naming the entry; `[A, B]` declares no `[B, A]`; a `typeReached` entry
  counts once its class is reached (here the compile's reach, `reachedTypes`);
  `proxy-config.json` counts in both its forms (an array of lists, an array of
  `{"interfaces": [..]}`), an entry of it under a `typeReachable` condition never (not read
  here either). The tracing agent writes the new form.
- **A proxy class is Java source** (`JavaProxies`, declared as a generated file of a library),
  so every backend has it by the ordinary lowering and it costs what such a class costs. Its
  `Method` objects are found once, by constant lookups (`getDeclaredMethod` on a class
  literal), which keep the interfaces' methods as a program's lookup does. `equals`, `hashCode`
  and `toString` are `Proxy`'s own, one for every proxy class (written in each class they
  cost about 850 B a class).
- **One method a signature** (the name and the erased parameters as the listed interface has
  them), handing the `Method` of the foremost interface that has it -- an interface's own
  methods before those of the interfaces it extends -- and returning the one return type under
  all the others: the API specification's rule ("Methods Duplicated in Multiple Proxy
  Interfaces"). JDK 25 differs where the methods of a signature return different types or a
  bridge stands for one: a call through the wider interface returns the handler's wider
  answer (here a `ClassCastException`) and may be handed another `Method` than the foremost
  (`[P, Q]`: `Q.v` through `Q`; the bridge `put(Object)` through the generic interface).
  Decided: the specification's rule, as a class written in Java has one method a signature.
- **What a JDK refuses, in this order (measured)**: for each interface in the list's order
  `<name> is not an interface`, `<name> is a sealed interface`, `repeated interface: <name>`;
  then `cannot have non-public interfaces in different packages`; then `methods with same
  signature <name>(<types>) but incompatible return types: <the first primitive type or void>
  and others`, or the list of the types none of which is under another (`[class .., interface
  ..]`). Which of several such signatures it names follows neither the declarations nor the
  names (`Which`): here the first met. The loader is not asked here.
- **Checked exceptions**: a method lets through what every method of its signature declares
  (the specification's intersection), anything else checked inside an
  `UndeclaredThrowableException`; `getInvocationHandler` of no proxy instance is
  `IllegalArgumentException: not a proxy instance`.
- **The name** is `jdk.proxy1.$Proxy<n>`, `public final`, or `$Proxy<n>` in the package of an
  interface that is not public, `final`; a public interface nested in a class that is not
  public counts as public (`Packages` probe). A proxy class's source so names types its
  package cannot access: the access check is skipped for its file (`JavaProxies.wrote`).
- **Traps**:
  - A member the library's interface has and a JDK's lacks is no method of the proxy class,
    and a `Method` of a JDK interface is found by the JDK table's types (`reflectedBy`):
    reflection finds a JDK member by its row, and the library's method standing for it may
    take other types.
  - An interface of `java.lang.reflect` answers no reflection (`isReflection`); one a proxy
    class hands the methods of does (`JavaProxies.declaring`, lifted in `jdkRow`), since a
    handler calls them by reflection (Spring's type wrapper: `ParameterizedType`'s methods on
    the wrapped type). Only then: a program with no such proxy is byte-identical.
  - The proxy's method casts the handler's answer (`(Type[]) ..getActualTypeArguments()`):
    it works because a reflective call of a JDK method records the class of a reference array
    it answers ("Reflection over the JDK's classes").
  - A lookup by constants reaches every body a call of the method can run (`literalMembers`
    calls `target`): a handler invoking `Collection.isEmpty` on an `ArrayList` met no body
    before.
  - `proxy0`, `proxied0` and `handler0` fold to `NIL` in a program with no list or no proxy
    class: one asking `isProxyClass` and `getInvocationHandler` alone grew 42 B.
- **Decided 2026-12-13 (reverses 2026-12-10): the list of one annotation interface has a proxy
  class with no entry**, where a call of `newProxyInstance` / `getProxyClass` gives a list that
  is not class literals (`JavaProxies.computed`, noted by `literalList`): of every annotation
  interface of runtime retention whose class object is made and that a file writes
  (`JavaClasses.written`), appended after the given lists in `classProxyFunction`
  (`annotationProxied`; `JavaProxies.annotated` re-lowers a program that had no list). Spring
  synthesizes an annotation with `@AliasFor` attributes so; a Spring program wrote one entry
  an annotation by hand.
  - `native-image` (probes `AnnoProxy`, `AnnoProxy2` of
    `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm`): the proxy of a computed
    `[A]` needs no entry where an annotation of `A` is on a class the image holds, on an
    annotation interface, in an element of one, on a member looked up by constants, or `A` is
    the JDK's own; `MissingReflectionRegistrationError` for an `A` nothing carries, one only
    members nothing reflects over carry, an interface that is no annotation, any list of two.
    The 2026-12-10 note that it needs the entry too was wrong for these. The subset does not
    ask which element carries `A` (spring-di: 15 of its 16 are carried the image's way), and
    refuses one of the JDK's own that no file writes.
  - **The class is lean** (`JavaProxies.ofAnnotation`): no `Method` field, no static
    initializer; each method is `Proxy.asked(this, A.class, "name")` -- `askedString` for a
    `String`, whose inlined cast is 220 B a method --, the call noted as the constant lookup it
    stands for (`literalLookup` at a call of `asked*`), and it is never `membered`. Deviations:
    a `Method` equal, not the same, at each call; no member by reflection. A list an entry or a
    literal gives keeps the other class.
  - **Cost** (wasm raw / gzip -9, against integration dd6cedc2b, the hand-written entries
    removed): about 240 B a class in a closed Worker (136 B of it the start-up image's data).
    The Spring Boot probe's Worker (71 classes, 5 entries before) 6,020,232 / 2,170,719 ->
    6,031,029 / 2,174,981; `rest-controller`'s (26, 4 entries before) 3,235,690 / 1,227,658 ->
    3,238,827 / 1,229,761; `WebMvcApplication`'s (37) 4,001,924 / 1,499,113 -> 4,005,949 /
    1,500,041. A Spring program that had no proxy pays the first one's price, every handler's
    `invoke` and what `isProxyClass` guards becoming reachable: spring-di 3,687,113 /
    1,295,284 -> 3,720,671 / 1,306,400 (+33,558: Spring's synthesizing handler 11.0 KB, its
    AOP proxy's `invoke` 6.7 KB, other handlers and guarded code 6.7 KB, `Proxy` 3.2 KB, the
    16 classes 2.9 KB), `--optimize=size` 1,830,847 / 907,693 -> 1,846,844 / 914,847,
    hello-mvcfn-spring's Worker (17) 2,956,273 / 1,118,120 -> 2,968,962 / 1,122,790. The
    other 23 programs of the corpus (the Java examples and their Workers) are byte-identical.
    Written as the other classes (a `Method` array found once, members answered where
    `getProxyClass` is reached, which Spring reaches) the same rule cost spring-di +73,698 /
    +17,634 and `WebMvcApplication`'s Worker +63,212 / +17,846.
- **Spring's type wrapper** (`ParameterizedType`, `SerializableTypeWrapper$SerializableTypeProxy`,
  `Serializable`) made no proxy since 2026-12-12: `NativeDetector`'s property is answered
  (Spring "The native image's property", above). Before, it worked by its entry: +31,454 /
  +10,934 on spring-di, a second list (`TypeVariable`, ..) +9,000 / +2,691.
- **What the classes cost a program that declares no list** (wasm, raw / gzip -9, 2026-12-10,
  against the tree before): spring-di 4,175,422 / 1,472,687 -> 4,185,413 / 1,476,029
  (+9,991 / +3,342: Spring's cglib `UndeclaredThrowableStrategy` and what it reaches compile now
  that `UndeclaredThrowableException` is a class, and `newProxyInstance`'s refusal);
  hello-mvcfn-spring's closed Worker 5,234,173 / 1,543,431 -> 5,237,054 / 1,543,463
  (+2,881 / +32). Byte-identical: hello-java, the shop, both YAVI examples, mustache,
  reflection, logging, the http server, httpbin, the guestbook, mvcfn, hello-servlet,
  hello-mvcfn (component and Worker), jdbc, the shiori, `no-wasi/Calc`.
- **Pinned by** java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
  (`proxies()`: a literal list, lists the tree's and the library's metadata declare -- one
  under a condition reached --, an annotation interface's with no entry and the type
  wrapper's shapes, what a handler's answers and throws become, `getProxyClass` and the members it opens,
  `invokeDefault` of the program's and the JDK's interfaces and its refusals, on the JDK and
  four backends); `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath`
  (`proxy-config.json` in both forms, a list no entry declares refused by name -- an
  annotation interface nothing writes among them --, members an entry declares, a local
  interface's list refused).
- **A proxy class's own members by reflection: where the metadata entry of its list declares
  members, or the program reaches `Proxy.getProxyClass`** (`JavaProxies.membered`); then the
  constructor taking the handler and the public methods answer as a JDK's, and `Proxy`'s row
  is read for `getMethods()` (the class above). Otherwise refused as a library class no entry
  declares. Measured 2026-12-10: `native-image` with no entry answers the constructor alone
  (`getMethods()` `Object`'s six, `getMethod("open")` `NoSuchMethodException`); an entry's
  `allPublicMethods` (or `methods`) makes it answer them. Answering every proxy class cost the
  `@RestController` probe's closed Worker (five proxy entries) +14,013 / +3,667 (raw / gzip
  -9): Spring reflects over every class object it holds. Deviations kept: `equals`,
  `hashCode`, `toString` list as `Object`'s (a JDK's proxy class declares them; written in
  each class they cost about 850 B a class), and `getDeclaredFields`/`getDeclaredMethods`
  hold the class's private helpers (`$M`, `$methods`, `$defaulted`) where a JDK's holds
  its own.
- **`Proxy.getProxyClass`**: `proxy0` given no handler answers the class object, an arm's
  `if` written only where the program reaches `getProxyClass`; its arguments written as class
  literals are a literal list (`literalProxyClass`). Rejected: an instance made with a
  handler class of the library's and dropped -- the class cost spring-di +201 B though never
  made (it reflects over every class). `newProxyInstance`'s refusal stays written in line,
  `getProxyClass` has its own: sharing one cost the Spring Worker +40 / +59.
- **Cost** (wasm raw / gzip -9, 2026-12-10, against the tree before): hello-mvcfn-spring's
  closed Worker byte-identical; the `@RestController` probe's closed Worker (five proxy
  entries) 5,431,923 / 1,588,787 -> 5,431,935 / 1,588,817 (the handler's `null` check of the
  proxy class's constructor), `examples/java/rest-controller`'s 5,416,526 / 1,585,767 ->
  5,416,534 / 1,585,775; spring-di (Preview 1) 4,185,413 -> 4,185,326. Byte-identical:
  the other Java examples (`ExamplesE2eTest -Drontolisp.examples.only=java/`, every wasm leg).
- **`InvocationHandler.invokeDefault`** calls the proxy class's `$defaulted`, written where its
  interfaces have default methods and reached only through `invokeDefault`: a constant lookup
  of each default method, compared with `equals`, then `I.super.m(..)` through the first
  listed interface that does not override it (`JavaProxies.defaults`). Of `[P, Q]` where `Q`
  overrides `P.m`, `P.m` runs through `P` (measured; `P.super.m()` is JLS 15.12.3's error
  there, which the generated file is not checked for). Refusals in a JDK's order and words
  (measured, `Own`, `Defaults`, `Converts` probes): `NullPointerException` (proxy or method
  `null`), `'proxy' is not a proxy instance`, `"<method>" is not a default method`,
  `"<method>" is not a method declared in the proxy class`, `"<method>" is overridden
  directly or indirectly by the proxy interfaces`, `array is not of length <n>`, then each
  argument: a box widened to a primitive parameter, else `Cannot cast <box> to <box>`, a
  value that is no box `class <name> cannot be cast to class java.lang.Number` (a JDK adds
  the modules), `null` for a primitive an `IllegalArgumentException` with no message (a
  JDK's carries the helpful `NullPointerException` text unless
  `-XX:-ShowCodeDetailsInExceptionMessages`). `native-image` needs an entry naming a JDK
  internal method of the proxy class for it; here it needs none.
- **A list holding a local interface** is refused as such (`a proxy class of the interfaces
  [..], one of them local, ..`): no source names a local class.
- **Decided, not changed** (measured 2026-12-10): one method a signature (the
  specification's rule, above); of several conflicting signatures the first met is named
  (a JDK's choice follows neither declarations nor names); the loader is not asked (a JDK
  refuses an interface the loader given does not see -- a program that runs on a JDK gives
  one that does).
- **Not here**: `getMethod(name)` with no types naming no method, on a class whose interfaces
  include a JDK class the program does not hold (`Serializable` above `Proxy`), is refused
  where a JDK answers `NoSuchMethodException` -- a program's class implementing
  `Serializable` alike (`.todo/o22`).

## A class no source declares: its class file (2026-12-15)

**Invariant: a class the program names that no file of the tree or the source path declares is
read from its class file where a root of the source path holds one (`a/B.class`, the first root
that has it), written as Java source of the same name, members and behaviour
(`JavaClassFiles`) and declared as a library's file is (`JavaClasses.classFile`); a class file
holding what the translation does not read is the class's refusal, as a library's file the
subset refuses is. A program whose source path holds no class file of a class it names is
byte-identical.** Written from the JVM specification (chapter 4, the class file and its
`StackMapTable`; chapter 6, each instruction) and the `java.lang.classfile` API documentation;
what CGLIB and Spring do from their sources (Apache-2.0) and JDK runs. It is for the classes a
generator writes where the program is built: Spring's AOT engine writes a proxied
`@Configuration`'s CGLIB subclass and the two `FastClass`es its `MethodProxy`s load by name, as
class files beside the generated sources, which native-image compiles as any class. "Source, not
bytecode" ("A library from the source path") stands: a class with a source is read from it.

- **Decided by measurement (2026-12-15)**, A (AOT's class files read) against B (the compiler
  writing the subclass from the configuration's source): B has to be CGLIB's class as Spring's
  run time calls it -- `CGLIB$SET_STATIC_CALLBACKS` by reflection, a `MethodProxy` a `@Bean`
  method whose `invokeSuper` indexes a `FastClass` loaded by `SpringNamingPolicy`'s name, the
  callbacks `ConditionalCallbackFilter` picks, Spring's `$$beanFactory` field --, so B is Spring
  7.1's and CGLIB's generators again in the Java front end; A reads what they wrote. Sizes,
  the closed Worker of rest-controller's `WebMvcApplication` (`WebConfig` with one `@Bean`
  called by `configureMessageConverters`; raw / gzip -9): A 3,931,340 / 1,393,308, B written by
  hand at its least (`FastClass`es of the one `@Bean` method, no `CGLIB$findMethodProxy`)
  3,919,681 / 1,392,321 (A +11,659 / +987: the two `FastClass`es' `getIndex` and `invoke` over
  the class's 34 methods, 7.5 KB of code, and their member rows); the same configuration with
  `proxyBeanMethods = false` 3,985,595 / 1,420,625, the example before it (no `@Bean`)
  3,974,704 / 1,416,479. Every one answers the corpus's requests as the JDK. A is the smaller
  than the unproxied program because the start-up run initializes CGLIB's
  `AbstractClassGenerator` (`inNativeImage` true in the heap the module starts from) and the
  fold drops the class generator behind its `throw` -- ASM's writer and CGLIB's emitters: code
  2,195,764 -> 2,132,736 B, 19,001 -> 18,436 functions. Every program drops it since
  CGLIB's `inNativeImage` is decided where it is compiled ("A `static final` the property
  decides").
- **What is read**: loop-free code (every jump forward) of the instructions CGLIB's `Enhancer`,
  `MethodInterceptorGenerator` and `FastClassEmitter` and javac's straight code use -- the
  stack ones (`dup2`, `dup_x1`, `swap` ..), `new` across a branch to its constructor, `tableswitch`
  and `lookupswitch`, exception ranges -- of a class that is no interface, enum, record, module
  or nested class. Refused, the class absent with the reason: a loop, `invokedynamic`, a monitor,
  `jsr`/`ret`, a jump into the range of a handler, ranges that overlap.
- **How**: a value of the operand stack is an expression until a statement could change what
  it answers (every value not a constant or a variable's read is held in a variable first, the
  deepest first, so evaluation keeps the instructions' order); a value the stack carries into
  another block is a variable of the depth and of the type the `StackMapTable`'s frame there
  gives; a slot is a variable of its kind, declared as the join of every type it holds, which
  the code is read twice for (the first reading finds the types); a jump is a `break` out of a
  labelled block ending where it lands, each block started at the first block jumping to it and
  moved out over the spans it overlaps; a range of handlers is a `try`, each handler a `catch`
  writing the exception to the handler's stack variable; an object `new` made is a token until
  its constructor's call, which makes the `new` expression.
- **What source cannot say** (`doc/*/java/deviations.md`): a static field written outside
  `<clinit>` (CGLIB's `CGLIB$STATICHOOK1`) is not `final`; `return` in a static initializer is a
  `break` out of the block its body is; a bridge to a method of the same parameters (a narrower
  return) is left out, the method overriding as source writes it -- a bridge of other parameters
  (a generic interface's) stays a method of its own; parameters are `arg0` .. (reflection's names
  of a class file keeping none); generic signatures and annotations are not read; a call of a
  method the class above declares nowhere (CGLIB's `CGLIB$setBeanFactory$N` calls
  `super.setBeanFactory`, which a configuration not `BeanFactoryAware` lacks) is
  `throw new NoSuchMethodError(..)`, as a JVM throws where it runs it -- decided only where every
  class above is the program's or a library's own (`resolves`), a JDK class's member left to the
  lowering's own refusal; the access of the names it uses is not checked
  (`ConfigurationClassEnhancer.EnhancedConfiguration` is a public interface of a class that is
  not), as a JVM checks a class's own flags.
- **Class-based AOP proxies** (2026-12-16 probes): Spring's AOT engine writes one CGLIB
  subclass per case -- `@Lazy` on a class-typed injection point (bean type the target,
  metadata `allDeclaredConstructors` alone), a scoped proxy `proxyMode = TARGET_CLASS`
  (`ScopedProxyFactoryBean`; adds `ScopedObject`, `Serializable`, `AopInfrastructureBean`
  and `removeFromScope`/`getTargetObject`) and an advised `ProxyFactoryBean` of a class with
  no interface (metadata also `allDeclaredFields`/`allDeclaredMethods`, from
  `ClassHintUtils.registerProxyIfNecessary`). Unlike a configuration's proxy
  (`Enhancer.setUseFactory(false)`), each implements `Factory` (`newInstance*`,
  `getCallback`, `setCallback`, `getCallbacks`, `setCallbacks`) and uses `tableswitch`,
  `checkcast` to `Callback[]`; `Enhancer.wrapCachedClass` sets `CGLIB$FACTORY_DATA` and
  `CGLIB$CALLBACK_FILTER` by reflection and `getCallbacksSetter` reads
  `CGLIB$SET_THREAD_CALLBACKS`. A `@Lazy` proxy's metadata names no fields, so
  native-image 25.0.5.1 refuses the reflection at `CGLIB$FACTORY_DATA`; the subset's
  `fromClassFile` rule above runs it from what the engine wrote.
  - `SpringObjenesis` on a JDK 25 probe: `isWorthTrying()` true, `ReflectionFactory` makes
    the instance. On native-image 25.0.5.1: Substrate VM picks `UnsafeFactoryInstantiator`;
    `Unsafe.allocateInstance` of an unregistered type throws `IllegalArgumentException` (not
    `ObjenesisException`), `isWorthTrying()` stays true, `ObjenesisCglibAopProxy` catches
    `Throwable` and falls back to the default constructor; a type the AOT metadata names
    even emptily allocates without constructor. The subset has no `java.vm.name` (null),
    `PlatformDescription.isThisJVM` throws NPE, caught the same way; the proxy's
    constructor runs.
  - Trap: a StackMapTable frame writes a boolean, byte, char or short local as `INTEGER`;
    `JavaClassFiles`' `Body.read` keeps the variable's declared type for the same non-reference
    kind (`iload` of a boolean parameter became `(int) arg0` otherwise, which Spring's
    `AopProxyUtils` proxies hit).
  - `Class.isSynthetic()` answers the lambdas' kind bit (`1 << 29`): JDK 25 probe: lambda
    and method reference true; anonymous, local, member, program class, array, primitive,
    void, interface, enum, record, annotation, dynamic proxy false. `Class.isSealed()`
    (`%class-sealed`, the sealed declarations the program and its libraries write): JDK 25
    probe: `sealed interface`, `sealed class` and an enum with a constant of a body true,
    their permitted subtypes, array, primitive, void and other classes false. The words
    `sealed` and `non-sealed` of `Class.toGenericString()` are not written: +705 to +788 B in
    the Spring programs, whose libraries reach it (2026-12-24).
  - Pinned by `FetchSpecE2eTest`'s `spring-proxies` (`GET /proxy` on the AOT-processed
    `Application`: `hello lazy advised:hello`, on the legs the compiler reaches) and java-spec
    `a-lambda-is-a-function-until-the-program-can-tell-its-interface` and
    `a-pattern-binds-where-its-test-holds`.
- **Traps**:
  - A range no instruction of which throws is dropped: javac's handler of a `finally` covers its
    own first `astore` (`[42, 44) -> 42 any`), which would read as a loop.
  - A top-level class's own name may hold a `$` (`WebConfig$$SpringCGLIB$$0`): `binaryNamed` tries
    the qualified name one `$` further where member classes spell none -- before, the metadata's
    entries of such classes found nothing.
  - **A member class's class file is no class of its name** (2026-12-16): the plugin's first root
    is `target/classes`, where javac's `WebConfig$Greeter.class` lies beside the engine's
    `WebConfig$Greeter$$SpringCGLIB$$0.class`; `binaryNamed` of the proxy tried
    `WebConfig$Greeter` as a top-level name, the reader refused that file as a nested class's,
    and the refusal ended the search: the class-based AOP proxies of `mvn package` were never
    read, and the module answered `CGLIB runtime enhancement not supported` where a JDK answers
    (the test's AOT legs kept the program's class files off the source path, so only `mvn
    package` met it; they hold them now, as `target/classes` does). `JavaClassFiles.source`
    answers `null` for a member's file, and `classFile` no class. Pinned by java-spec
    `a-class-no-source-declares-is-read-from-its-class-file` (`gen.Made$Part$$Proxy` beside
    `gen/Made$Part.class`) and `FetchSpecE2eTest`'s `spring-proxies`.
  - Reading a class file asks the table about classes, which may be the one being read: answered
    without a lookup (`readingClassFiles`), or the lookup reads the class file again, unbounded.
  - **A `FastClass` is numbered again before it is read** (`JavaFastClassFiles`, 2026-12-15):
    CGLIB numbers its methods in `getDeclaredMethods` order (unspecified), and on JDK 25 the
    order of the subclass the engine just defined changes per run -- six runs of the plugin's
    `SpringAot` driver on one project, four different `App$$SpringCGLIB$$FastClass$$1` files
    (`$$0`, of the configuration itself, and the subclass stayed the same), and three builds
    three modules. Indexes are renumbered by the rank of the signature in `getIndex(Signature)`'s
    table, `invoke`'s case blocks laid out in that order, the pool written anew
    (`NEW_POOL`), the stack maps computed again: the six files give one, idempotent, which
    `-Xverify:all` runs (`one journal: true`). Any other shape is left as it is. The same
    function digests a `.class` in `maven/WasmProgram` (else the build is never up to date) and
    is applied by `ProcessAotMojo` to what it writes (one jar per source). A Spring Boot build's
    jar still differs per run (its `process-aot`); its module does not. `spring-proxies`'s
    `WebConfig` (measured as `rest-controller`'s before the move): six driver runs,
    `FastClass$$1` in three variants, canonical one; two `mvn package` in two directories,
    one component, Worker (3,936,473; 3,935,507 by whichever order the engine gave before)
    and jar, and the second build up to date.
    `MavenBuildE2eTest#aSpringProgramBuildsFromWhatTheAotEngineGenerated` pins it (the
    `FastClass` bytes and the up-to-date line across two builds; it failed on the plugin before).
  - Spring's and the plugin's `process-aot` compile the generated sources with the generated
    classes on javac's class path (`WebConfig__BeanDefinitions` names `WebConfig$$SpringCGLIB$$0::new`):
    the plugin's lacked it until now; the classes then join `target/classes`, the `wasm` goal's
    first root, so neither goal needs more.
- **The example** (2026-12-15, measured on `rest-controller`'s `WebMvcApplication` before
  the move to `examples/java/spring-proxies`: its `WebConfig` proxied, its
  converter a `@Bean` that `configureMessageConverters` calls, `ConverterController` showing the
  call answers the bean): the closed Worker of `WebMvcApplication` 3,974,704 / 1,416,479 ->
  3,935,491 / 1,395,805 (raw / gzip -9; the start-up run's fold, above), from
  `mvn -Pwebmvc package` 3,935,507 / 1,395,847 (its component 14,462,239 / 3,035,754), whose
  `GET /converter` answers `true` under node 24; `Application`'s 3,192,389, byte-identical. Of the Worker's code, ASM 89,027 B in 404 functions -> 32,909 in
  131, CGLIB 36,093 in 385 -> 11,076 in 129 (against the configuration with
  `proxyBeanMethods = false`), the three classes read from class files 8,586 in 18. The probe of
  a `GenericApplicationContext` (three `@Bean` methods, one prototype, two calls of another):
  Preview 1 3,773,349 B against B's 3,768,428, the JDK's seven lines on the interpreter, the
  JVM, Preview 1 and the component. After the move (2026-12-16, `mvn package`):
  `rest-controller`'s component 11,781,518 / 2,505,302 -> 11,775,515 / 2,503,753 and Worker
  2,962,245 / 1,057,796 -> 2,952,894 / 1,054,748, the deployed bytes (its `Application`
  reaches no `WebConfig`: the commits between account for both); `spring-proxies`' component
  14,285,884 / 2,974,718 and Worker 3,897,631 / 1,366,483, each answering as the JDK.
- **Byte-identical** (2026-12-15, the commit before against this one, the same sources): the
  rest-controller `WebMvcApplication` Worker with `proxyBeanMethods = false` from its AOT output
  (3,974,704), and 26 modules -- the size report's programs (`hello_world` x4, `pi_approx`,
  `zlib`, `dom_reactor`) and Workers (`hello`, `hello-java`, `hello-clack`, `httpbin`,
  `dog-fetcher`, the Java http server, `hello-servlet`, `hello-mvcfn`), the Java examples
  (`hello-java`, `shop`, both YAVI ones, `reflection`, `mustache`, `logging`, `httpbin`'s
  component, spring-di's Preview 1 and component) and the rest-controller `Application` Worker.
- **`Class.isSynthetic()` and `Class.isSealed()`** (2026-12-16): a class-based AOP proxy of
  Spring AOP (`@Lazy` on a class-typed injection point, a scoped proxy `proxyMode =
  TARGET_CLASS`, an advised `ProxyFactoryBean` of a class with no interface) goes through
  `DefaultAopProxyFactory.createAopProxy`, which asks `ClassUtils.isLambdaClass` ->
  `Class.isSynthetic()`, and `AopProxyUtils.completeProxiedInterfaces` ->
  `Class.isSealed()`. Measured (raw / gzip -9, base -> after): yavi's four modules and
  mvcfn's component byte-identical; spring-di Preview 1 3,663,961 / 1,070,187 -> 3,664,250 /
  1,070,267, component 3,676,145 / 1,077,950 -> 3,676,462 / 1,078,014 (reachable
  `ClassUtils.isLambdaClass` now lowers calling `isSynthetic`, 35 -> 225 B,
  `Class.isSynthetic()` 91 B and `%class-sealed` 75 B, net +289); hello-mvcfn-spring Worker
  2,477,733 / 892,732 -> 2,477,782 / 892,747, rest-controller Worker 2,982,780 / 1,062,324 ->
  2,982,829 / 1,062,331, spring-boot-webmvc Worker 7,440,995 / 2,504,693 -> 7,452,858 /
  2,508,309 (+11,863 / +3,616: the reachable auto-proxy infrastructure lowers the AOP proxy
  factories past the two checks; what keeps them reached: [startup-image.md](startup-image.md),
  "What keeps the AOP proxy factories reached"). Other programs measured byte-identical.
- **Pinned by** java-spec `a-class-no-source-declares-is-read-from-its-class-file` (`classFiles`:
  a library javac compiled, its class files on every leg but the JDK's: values across branches,
  a constructor computing its superclass's argument, a string switch, a `finally`, both kinds of
  bridge, a static final set by a branch, a slot read before `iinc` writes it, `dup2_x1`),
  `FetchSpecE2eTest#javaHttpServer`'s `spring-proxies` (`GET /converter`: the `@Bean` method
  called again answers the bean; `GET /proxy`: a scoped proxy, a `@Lazy` injection and an
  advised `ProxyFactoryBean` answer `hello lazy advised:hello`) on every leg, and java-spec
  `a-pattern-binds-where-its-test-holds` (`Class.isSealed()`). What kept the wasm legs from
  it (2026-12-16): `WebConfig$$SpringCGLIB$$FastClass$$1.invoke`, 47 cases in a `try` in an
  async resume, branched past 128 labels ([do-return-block.md](do-return-block.md), "A
  branch's label is a LEB128"), the closed Worker's fold dropped a `Match` joined with
  anything ([startup-image.md](startup-image.md), "What anything stands for is handed out"),
  and `mvn package` read no AOP proxy class ("A member class's class file", above). Spring's
  AOT bean definition of a `@Bean` `ProxyFactoryBean` has an instance supplier and the
  generic `FactoryBean<Object>`, so `getType` answers `Object` and an injection of the
  proxy's type finds no bean (JDK, native): a separate `@Primary` `@Bean Speaker
  speaker(ProxyFactoryBean)` answers the product.

## The tables over the class objects are segmented (2026-11-28)

- The reflection tables (`%array-of`, `%class-members`, `%class-constructor`,
  `%declared-methods`, `%jdk-methods`, ..) are one `cond` an arm a class object, and the compile
  passes recurse once per arm: `settleTail`/`settleIf`, `collectAssignedValues`, `usesSymbol`,
  `PackageResolver.resolveForm` and others. Measured: a 5,000-arm `if` chain overflows a 1 MiB
  stack in `usesSymbol` before it reaches the two passes the first measurement named, so making
  two of them loop would not bound the depth.
- `JavaLowering.segmented` cuts every `defun` whose body is one `cond` of more than 256 clauses
  into functions `name`, `name%2`, .. of 256 clauses, each ending in `(t (name%k+1 args))`; run
  after `jdkSuspending` where threads are resumable, so that analysis still sees one
  `%jdk-methods`. Only plain parameter lists are cut.
- **An arm asks the class object's kind, not the object** (`JavaLowering.placed`, after every
  table is made): `(eq %o X%class)` is `eql` of two values no backend knows are no numbers --
  on wasm some 55 B and, a miss, a call of `_eql_tail` where the program runs. Each class
  object a table tests carries its place among them (from 1, in the order made) above the
  eight bits of `Class`'s `kind`, so no two kinds are one; `NAME` calls `NAME%placed` with
  `(Class.kind %o)` and each arm is `(eql %kind K)`, an i31 `ref.eq`. An object no table tests
  keeps its kind (an array's made where the program runs, a program asking only names), so a
  program with no such table is byte-identical; a session's tables stay as they are (its
  objects outlive a buffer). Measured 2026-12-01: `examples/java/spring-di` 9,760,318 ->
  9,268,353 B (its tables 2.23 -> 1.67 MB of functions, 12,583 arms; the component
  9,779,276 -> 9,233,723, the JVM jar 4,070,835 -> 4,054,112, `--native` 55,993,800 ->
  53,520,632), the shiori -4,919, `logging` -1,699, spin-postgres -1,232, guestbook -797,
  uploads -775, `reflection` -258, mustache -36; every other Java example byte-identical.
  Rejected: the place alone with `(ash kind -8)` in `NAME` (spring-di 11 KB smaller, a
  place being a shorter literal than a kind, but mustache +144 B: the shift costs more than
  a table of few arms saves).
- **A table answering a literal of each class object is a text** (2026-12-01,
  `JavaLowering.textual`, `arrayOfText`; `%java-text-placed`, `%java-text-line`,
  `%java-array-record` in `java.lisp`): where a `cond` begins with 64 arms or more
  (`TEXT_TABLE`) of a kind each answering a number, a string or a class object, they are one
  text read where the program runs, by the place -- a number in base-64 digits of one width
  a place (the number and 1, a class object's place, 0 no arm), a string a line after `=`;
  the arms after them stay. `%array-of`'s records (some 75 B of wasm an arm, their names in
  data) are lines: the object's simple name and name are read off it, then each supertype's
  array by the place of its element's class object (`%class-objects`, a vector by place
  made after the objects) or its descriptor. Measured 2026-12-01 on
  `examples/java/spring-di`: Preview 1 8,260,412 -> 7,792,853 B (`%array-of` alone
  -373,385), the component 8,226,331 -> 7,758,492, the JVM's classes -324 KB (jar
  3,933,640 -> 3,861,628); the other 104 legs of the Java examples byte-identical (none has
  a table of 64 arms). The bound, each table's body stubbed (with what only it reaches):
  `%array-of` -415 KB, `%declared-methods` -209 KB, `%class-modifiers` -109 KB. The readers
  are 5.0 KB of wasm (`%java-array-read` 2.7 KB): a table of fewer arms is smaller as arms.
  java-spec with every such table a text (the threshold 1): the JDK's lines on the four
  backends.
  **Rejected (2026-12-08): a text's words written each as one character** (U+0100 up, the
  word at its code less 255 of a text of the words; `%java-text-line`'s three tables over 1
  KB saved): the lines repeat names (`toString` 646 times among Spring's declared methods),
  but the compressor every host or pack applies had the repetition already --
  hello-mvcfn-spring's Worker 5,664,416 / gzip 1,595,690 -> 5,532,583 / 1,609,022 (-132 KB
  raw, +13 KB gzip), spring-di +10 KB raw and gzip at every level (its data LZ4-packed,
  `WasmDataPack`); the Worker trade is the pack's too: a `--no-wasi` module packs its data
  as every non-served target does (raw what its size is asked in, gzip up a few percent).
- **`%class-members`' arms of the JDK's classes are lines of one text** (2026-12-02,
  `JavaLowering.jdkMembersText`; `%java-line-field`, `%java-line-number`,
  `%java-line-numbers` in `java.lisp`): where 64 classes of the JDK or more (`TEXT_TABLE`)
  answer their members, each one's arm -- `Method.jdkAll` and `Field.jdkAll` of its two
  texts, its module, flags and test, the lists and the picks of the public methods it
  gathers -- is its line, by the place of its object, of fields between '|' (`java.base`,
  a public class's flags and no test left out), which one arm of `%class-members%placed`
  reads for all of them; the classes of the program, and the constructors of a class of
  the JDK (a function making each), are `%class-members%placed%rest`'s. An arm was some
  290 B of wasm and its texts each a literal of its own. Measured on spring-di (303 such
  classes): `%class-members` 105,442 -> 45,152 B of wasm, Preview 1 -56,865 B, the
  component -56,960, the JVM jar -19,968, `--native` -402,992; the start-ups and the
  compile the same within noise; the other Java examples byte-identical (none has 64).
  java-spec with every such arm a line (the threshold 1): the JDK's answers on the four
  backends.
- **The constructors are texts too** (2026-12-02): where `%class-members` answers those
  of 64 classes of the JDK or more (`jdkConstructorsText`, decided after every arm is
  made, so that a program of fewer makes its class objects in the same order), each
  class's are `Constructor.jdkAll` of a text, `flags[u use] parameters [exceptions]` an
  entry, its line's field 8; one the program holds makes an instance through an arm of
  `%jdk-methods` (`Constructor.makes0`, the use's number). `%class-constructor`'s arms
  answering a constructor taking nothing are lines `[-]flags|index|package|top-level`
  (`constructorLines`, `Constructor.lined`: the fields after the flags left out where they
  are 0, the package of the class's name and that name; '-' no maker; the package `~` where
  it is the class's own and the top-level class the length of the head of the class's name
  it is, where shorter -- no name begins with a digit), the instance an arm
  of `%class-constructor%placed%make` by the kind, where `(lambda () (X.new))` was a case
  of the arity-0 dispatch (some 36 B an arm, now some 23). Measured on spring-di (180 and
  554 arms): `%class-members` 47,440 -> 14,245 B of wasm, `%class-constructor` 33,051 ->
  15,758, `%jdk-methods` 57,902 -> 66,707; Preview 1 6,662,018 -> 6,624,543 B, the
  component 6,616,735 -> 6,579,172, the JVM jar 3,916,051 -> 3,877,741, `--native`
  36,075,976 -> 35,427,936; the start-ups the same within noise (median of 7, in turn);
  the other 33 wasm outputs of the Java examples byte-identical. java-spec's corpus and
  its reflection cases with `TEXT_TABLE` 1 pass on the four backends. What a
  `%class-constructor%placed%make` arm costs is its test (14 B) as a chain; its arms test
  the place, a `br_table`'s range where dense ("Left on the Spring Boot Worker", below).
  The short package and top-level (2026-12-09): a nested class wrote its package twice;
  the Spring Worker 5,319,809 / 1,534,754 -> 5,281,561 / 1,532,801 (the text 46,350 ->
  some 8,000 characters), `examples/java/spring-di` Preview 1 -1,080 / -1,025, its jar -769;
  every other Java example and Worker byte-identical. Checked by hand against a JDK on the
  four backends: 70 private and 70 package-private nested classes made by
  `getDeclaredConstructor().newInstance()` from their nest and from another top-level class
  of the package.
- **A library's class none of whose members runs is a line too** (`ownLineable`,
  `ownMembers`; `Method.linedAll`, `Field.linedAll`, `Constructor.linedAll`,
  `AccessibleObject.owned`): a class reachability metadata declares, or one above such a
  class, whose every method and field is absent (no entry declares it) and whose methods the
  front end has every one of answers `%class-members` by a line of the members text, where
  16 such classes or more (`OWN_LINES`) and 64 lines in all are made. The JDK's line, but: in
  the module's place `~` and, where its top-level class is not itself, the length of the head
  of its name that is (its package the name up to its last '.'); in the flags' its visibility
  alone, empty or `0`; its members' absence unwritten (the reader adds `ABSENT`); its
  constructor of no parameter made through a number of `%jdk-methods` where the JDK's
  constructors are texts. Each `Method`, `Field` and `Constructor` is its arm's, the invoker
  `null` as before. Its lookups by a name read the list its line makes (`Method.named`,
  `Field.named`; `JavaClasses.ownLined`, only added to, so that the pass lowered again for it
  keeps it) in the last arm of `%class-method` and `%class-field`, which asks `%class-members`
  kind 4 (`OWN_LINED`: a line beginning `~`, or `(4 t)` in the arm of an `ownLined` class that
  stayed one) where an arm tested each such class's kind: the Spring Boot Worker 7,201,562 /
  2,453,306 -> 7,190,622 / 2,450,202 (2026-12-16, each table 5.2 KB of wasm less, 395 tests),
  its twelve answers the same; programs with no such line byte-identical by construction (the
  arm and the kind are made only with one). Trap: the kind is no member's, so an array's arm
  (`(vector)` for any kind but 3) answers it truthy -- the lookups never ask an array or a
  primitive type (`Class`'s `kind & 6` tests). And its generic signature, its members'
  included, is its line of the generic text (`ownGenericLine`; a method's type variable `T`,
  one of another declaration keeps the arm).
  The annotations of such classes are a line too (`ownAnnotationLineable`, `ownAnnotationsLine`):
  field 9 of the members line, the JDK's annotations form (`;_=n,m;.field=n;N=n;N:a/b`), read by
  `%java-jdk-annotations` with `%own-annotation` whose arms call the holder functions (386 in the
  Spring Boot Worker: `X$Annotations.aN()`, `X$Members.pN()`, 212 class and 174 member). The
  last arm of `%class-annotations` and of `%class-annotation` (which makes them all and picks
  the asked type by `Annotations.ofType`) answers them; `%class-members` kind 5 reads field 9
  (the kind is made only where a line has annotations). Kept as arms: records (their accessors
  and canonical constructor answer their components' annotations) and a class inheriting an
  annotation it does not override. Enabled only at `OWN_ANNOTATION_LINES` 160 annotations: the
  lists are counted before any holder class is made, so a program below it is byte-identical
  (rest-controller and hello-mvcfn-spring Workers). 2026-12-17, Spring Boot Worker 7,098,004 /
  2,445,352 -> 7,088,694 / 2,444,821 (-9,310 / -531, its twelve answers the same); the smaller
  rest-controller and hello-mvcfn-spring Workers' counts are below it and stay byte-identical
  (counting before any holder class is made: making them grew rest-controller's module +521
  and hello-mvcfn-spring's +21 even with the lines unused). Pinned by java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path` (the racked classes'
  annotations: class, field, method, constructor, parameter, an inherited one kept, an
  overridden one, `@Deprecated`, `@FunctionalInterface`). Confirmed 2026-12-18 on 23eafaa77
  against the same tree with its source reverted: FetchSpecE2eTest#javaHttpServer with
  profiles=spring 1,280 tests (26 skipped, 0 failures), JavaSpecE2eTest 981 tests (0
  skipped, 0 failures), the 31 Java examples at default and size and size-report's 39 rows
  and the spring-proxies Worker (3,845,071 / 1,362,697) all byte-identical. The constructor
  makers of such classes (`%class-constructor%placed%make`) are a use number too: the
  line's flags carry `uN`, the use `ownConstructors` numbers for the same constructor, and
  `Constructor.linedOwned` makes the instance through `%jdk-methods` (its arm holds the
  creator call already); `%class-constructor%placed` calls `linedOwned` only where the lever
  is on. Enabled only at `TEXT_TABLE` 64 such constructors (rest-controller's 8 stay off):
  2026-12-18, Spring Boot Worker 7,084,548 / 2,443,937 -> 7,083,991 / 2,443,156 (-557 /
  -781, 157 arms, its twelve answers the same); rest-controller, hello-mvcfn-spring,
  spring-proxies and the 31 Java examples at default and size and size-report's 39 rows
  byte-identical. Per arm it saves the kind test (some 5 B) against the `uN` (3-4 B): the
  creator call stays its `%jdk-methods` arm. Trap: reading the `u` in `Constructor.lined`
  itself grew rest-controller +851 / +117 (its `lined` code changes in every program that
  has constructor lines); hence the separate `linedOwned`, called only where the lever is
  on. Below 16 the three readers (3.8 KB of wasm unoptimized, 0.9
  KB at `--optimize=closed`) cost more than the arms (some 370 B a class unoptimized):
  `examples/java/spring-di`'s six stayed arms, the module byte-identical. The threshold,
  measured 2026-12-16 on spring-di with `OWN_LINES` 1 (its six as lines) against 16: Preview 1
  3,663,968 / 1,070,173 -> 3,665,946 / 1,071,142 (+1,978 / +969), the component +1,969 /
  +873, `--optimize=size` 1,810,297 / 840,599 -> 1,808,863 / 840,966 (-1,434 / +367),
  `--optimize=closed` -1,459 / +152: the example's two outputs grow, the optimized levels
  trade raw for gzip, so no level's own threshold. Measured 2026-12-16:
  the Spring Boot Worker 7,454,444 / 2,506,836 -> 7,190,915 / 2,450,550 (395 classes; the
  tables' code 825 -> 479 KB, `%class-generic` 152 -> 17 KB; the members text +121 KB, 55 KB
  of it names), `rest-controller`'s 2,982,780 / 1,062,254 -> 2,962,196 / 1,057,773,
  `hello-mvcfn-spring`'s 2,477,733 / 892,668 -> 2,464,638 / 888,328 (each by `mvn package`
  too, deployed so with wrangler 4.173.1: 2,898.63 KiB / gzip 1,048.05 and 2,412.72 / 880.28,
  `/` 200 and `/nope` 404 from each public address); every other Java example
  and Worker byte-identical but where the refusal's words above moved it (`guestbook` +25 B,
  `logging` +49, `mustache` +51, `reflection` +41, the shiori +43, spring-di +7, the uploads
  Worker -29). Pinned by
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (L17's `lib.Shelf`)
  and java-spec `a-program-uses-a-library-read-as-source-from-its-source-path` (`geo.Shelf`,
  `geo.Stand`, `geo.Shelf$Slot` and the fourteen of `geo.Racks`: past `OWN_LINES`, so lines on
  every run of the five legs -- the members, their generic signatures (a method's own type
  variable, an outer class's), the lookups by a name and by types, an interface's constant and
  its default method through a class, an inner class's constructor, a nest's private
  constructor made, the refusals by access: package, `protected`, `private`). `Racks.Box.Lid`
  reads no instance around it: a JDK then lists `this$0`, which the subset does not (a member
  its compiler adds, `deviations.md`).
- **Own-lined classes' declared classes and kept parameters are fields of their lines**
  (2026-12-18): field 10 of the members line is the declared classes' places
  (`numbersText`), answered by `%class-members` kind 6 and made by `%java-placed-objects`
  (`#'%class-object` where objects are made where first asked for, else a lambda over
  `%class-objects`, whose places `placed()` adds the member class objects to and whose
  `texts.objectsNamed` makes it emitted); `%class-declared-classes%placed` drops the
  own-lined arms and their empty-vector arms (they equalled the old default, not the
  reader). Enabled at `OWN_DECLARED_LINES` 32 such arms (68 in the Spring Boot Worker):
  7,083,991 / 2,443,156 -> 7,083,055 / 2,442,893 (-936 / -263). Field 11 is the parameters
  text (`%java-own-parameters`, `ownParametersLine`: entries `key:name,mods,name,mods`,
  `-` for nil), answered by kind 7; enabled at `OWN_PARAMETERS_LINES` 64 such classes
  (214 in the Spring Boot Worker): with it the Worker is 7,080,371 / 2,442,430 (-3,620 /
  -726 from base; code -6,537, data +2,856; its twelve answers the same). The old merged
  arms keep shared bodies, so the line repeats names, but the kind tests and case bodies
  save more. Traps: `%java-line-field` for an index past a line's last separator returns
  its last non-empty field, so when these fields are on every line without parameters
  ends with `|` (without it `%java-own-parameters` read the declared classes' text and
  trapped in the Spring Boot app compiled without the startup image); and the non-lazy
  path's lambda over `%class-objects` needs `texts.objectsNamed`. Pinned by java-spec
  `a-program-uses-a-library-whose-own-lined-members-are-fields-of-its-lines` (64
  own-lined records with nested classes, generic and empty records; its five legs pass
  2026-12-18; JavaSpecE2eTest 986 tests 0 failures, JavaLoweringTest 16; FetchSpecE2eTest
  javaHttpServer profiles=spring only=spring-boot-webmvc 85 tests 0 failures 1 skipped).
  rest-controller, hello-mvcfn-spring and spring-proxies Workers, the 31 Java examples at
  default and size and size-report's 39 rows byte-identical (2026-12-18). Record
  components as a line field (kind 8, 8 arms of `%class-components%placed`) were rejected
  2026-12-18: on a 64-record program it saved 947 B of wasm, but on the Spring Boot
  Worker the module grew 7,079,731 / 2,442,383 -> 7,084,178 / 2,442,864 (+4,447 / +481)
  and the cause was not found; the code was removed.
- **A library's class a member of which reflection runs is a line too** (2026-12-23,
  `ownRuns`, `ownText`, `classUsesFunction`; `Method.ranAll`, `Field.ranAll`,
  `AccessibleObject.uses0`): where `OWN_RAN_LINES` (16) own-lineable classes or more have
  a method or a field that runs, `ownLineable` asks of a class no more than its methods all
  had and `ownWhere`. The entry of a member that runs ends its flags in `u` and the number
  of its use among its class's (`u-1`: it runs and no call of the program reaches it; no
  `u`: absent, as a line's member was). `%class-uses`, a table over the class objects,
  answers of the class and the number the function `invoker` and `reader` made a lambda a
  row of: `(%class-uses%uN k)`, a closure over the number of ONE lambda a class, `(if a
  (cond ((eql k 0) call) ..) instance-test)`, a field's arm `(if (consp a) (progn write
  nil) read)`. Gone with the rows (some 40 B of wasm each): the lookups' arms by a name
  (`ownLast` reads the list), a lambda a row and its arm of the funcall dispatch (some 50
  B). The constructors' uses stay arms of `%jdk-methods`.
  **Measured** on `171e2b5d2`, the CLI's build of each pom's execution (raw / gzip -9): the
  Spring Boot Worker 4,263,456 / 2,103,493 -> 4,035,870 / 2,048,890 (-5.34% / -2.60%; 234
  such classes, 2,192 rows: the tables' code 410 -> 250 KB, the funcall dispatch 154 -> 95
  KB, the packed memory +10 KB; [spring-boot-worker-census.md](spring-boot-worker-census.md),
  "The members' rows as lines"), its component 4,399,819 / 2,141,589 -> 4,163,293 /
  2,085,497, `spring-boot-rest-client`'s Worker 4,356,065 / 2,140,120 -> 4,124,310 /
  2,084,062, `rest-controller`'s Worker 1,856,895 / 915,766 -> 1,833,015 / 907,966 (36
  such classes) and its component 1,924,941 / 936,784 -> 1,897,597 / 930,010,
  under `@EnableWebMvc` 2,167,465 / 1,060,864 -> 2,079,458 / 1,039,000 (the corpus's leg),
  `examples/java/spring-di` Preview 1 -8,437 / -1,393, at `size` -10,981 / -1,322, its JVM
  jar 2,727,154 -> 2,723,264; `mvcfn` and `hello-mvcfn` `-Pspring` (6 such classes each),
  the lite hello world, `hello-servlet`, 89 of the corpus's 96 modules (the Java examples
  at default and size, the Workers, size-report's rows) and ci-spec's cases as one program
  at three levels byte-identical, none larger. The Boot Worker's first `GET /` under node
  24 compiles 2,652,852 -> 2,654,608 B of machine code (3,203 -> 3,152 functions;
  `%class-uses%placed`, a call a class, 30,884 of it) and takes 300.4 -> 289.0 ms (15
  processes each, in turn, thread CPU medians, load 60), its `_initialize` 119.7 -> 113.1;
  its twelve answers, `rest-controller`'s fifteen and the others' the same.
  **Below the threshold the arms stay**: a line is data, which a fold that closes does not
  drop where it drops an arm no request reaches -- `hello-mvcfn` `-Pspring`'s 6 such
  classes as lines +211 B (756,581 -> 756,792), `mvcfn` `-Pspring`'s 6 -1,955.
  **What the fold of a start-up needs of the uses** ([startup-image.md](startup-image.md),
  "The fold"), each measured on the Boot Worker, whose fold given up leaves the module
  with its start-up in it, +150 KB:
  - A use numbered program-wide, an arm of `%jdk-methods` as a JDK member's is: a `Method`
    made after the start-up holds a closure of one form over a number the fold does not
    know, so it is every use. Given up.
  - One lambda for every class, taking the class: more than 8 closures of one form in a
    value are the form's wild one (`StartupFold.PER_SITE`), whose class is any class. One
    form a class collapses within its class alone.
  - `owned(module)` asked by the reader: one function walked once for every caller
    answers both, and each line's class got the JDK reader's closures beside its own.
    `ranAll` tests the character itself (`Method.jdkAll` walked for 13 classes, not 102).
  - A line's names, types and flags are strings the fold does not read, where a row's were
    literals -- a name compared with a constant was decided for a class of 8 names or
    fewer, a lookup's arm by a name for any. It reached as many functions (46,284 for
    46,410 of the Boot Worker) in 45% more joins (165.4 M -> 239.6 M,
    `spring-boot-rest-client` 178.3 M -> 224.0 M) until the fold asked the start-up's
    interpreter what a known class's members are: 163.9 M and 167.9 M, within the budget
    of 200 M ([startup-image.md](startup-image.md), "The fold": a table of a class's
    members).
  Pinned: `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (L17:
  sixteen boxes whose `size` and `lids` an entry names, fourteen it does not) and java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path` (28 classes with a use:
  `Method.invoke` on an instance, through the interface declaring a default method, of a
  static method of variable arity, `Field.get` and `set` of an instance's final field, a
  static one and a constant, the refusals), the JDK's lines on the four backends.
- **A class written for annotations answers no constructor of no parameter** (2026-12-23,
  `JavaLowering.nullaryConstructor`; `JavaClasses.annotationValueSource`): an annotation's
  class (`$Plain`, one nested in `$Annotations`, `$Members` or `$Defaults`) and the classes
  making annotations. A JDK's annotation is an instance of a proxy class whose one
  constructor takes an `InvocationHandler` (probed on JDK 25.0.5.1: `getDeclaredConstructor()`
  throws `NoSuchMethodException`, `newInstance()` `InstantiationException`); the classes
  making them no JDK has. `%class-constructor` answered each one's implicit constructor where
  `getDeclaredConstructors()` answered none, and a reflective construction over any class
  object (`Reflection.NULLARY`) kept a maker of each: 1,504 of the Spring Boot Worker's 2,649
  (1,017 annotations' classes, 487 classes making them). Measured on 56f85a5d8 (raw / gzip -9
  -n, the fold's joins; the CLI's build of each pom's execution):

  | module | before | after |
  | --- | --- | --- |
  | `spring-boot-webmvc`'s Worker | 3,986,925 / 2,039,462, 163.9 M | 3,964,262 / 2,027,948, 162.7 M |
  | its component | 4,114,583 / 2,079,636, 168.7 M | 4,089,551 / 2,065,839, 165.1 M |
  | `spring-boot-rest-client`'s Worker | 4,077,359 / 2,078,407, 167.9 M | 4,052,602 / 2,066,134, 170.6 M |
  | `rest-controller`'s Worker | 1,813,092 / 905,255, 60.4 M | 1,800,667 / 895,359, 61.0 M |
  | its component | 1,877,571 / 927,015, 60.2 M | 1,872,836 / 924,685, 61.1 M |
  | `mvcfn` `-Pspring` | 1,594,635 / 788,408, 79.4 M | 1,591,076 / 786,836, 79.3 M |
  | `hello-mvcfn` `-Pspring` | 749,754 / 417,438 | 749,774 / 417,535 |

  The Boot Worker: code -13,733 B (315 functions), data -8,537. `hello-mvcfn` `-Pspring`'s
  code is the same bytes; its image holds 41 objects less (287 B as written) and the pack's
  stream is 20 B more. `examples/java/spring-di` -5,892 / -2,882, at `size` -4,715 / -2,678,
  its component -5,893 / -3,169; `hello-servlet`, the lite hello world, 87 of the corpus's 96
  modules (the Java examples at default and size, the Workers at size, the components,
  size-report's rows) and ci-spec's cases as one program at three levels the same bytes. The
  seven Workers' answers under node 24 the same (3 to 15 requests each); the Boot Worker's
  first `GET /`, eleven fresh processes each in turn at load 250, 348.5 / 335.3 -> 353.2 /
  329.7 ms thread CPU (median / least), `_initialize` 136.2 -> 136.7. The makers left are
  real classes' (1,145 on the Boot Worker): 18,923 B in five chains, 31,670 in eleven
  before -- their places spread over 1 to 7,394 at 0.08 to 0.22 of each range, where the
  annotations' classes, numbered together, had made eight of the eleven tables.
  On f0a09efc9, whose wasm backend searches spread keys and tables the arms that tail-call
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)), one pair each
  started together:

  | module | before | after |
  | --- | --- | --- |
  | `spring-boot-webmvc`'s Worker | 3,964,777 / 2,040,482 | 3,944,400 / 2,028,856 |
  | its component | 4,092,237 / 2,078,816 | 4,068,616 / 2,064,231 |
  | `spring-boot-rest-client`'s Worker | 4,054,048 / 2,078,167 | 4,033,735 / 2,065,000 |
  | `rest-controller`'s Worker | 1,809,471 / 905,921 | 1,796,364 / 895,674 |
  | its component | 1,874,307 / 927,561 | 1,869,734 / 925,300 |
  | `mvcfn` `-Pspring` | 1,592,616 / 789,759 | 1,588,575 / 787,610 |
  | `hello-mvcfn` `-Pspring` | 749,754 / 417,438 | 749,774 / 417,535 |

  The Boot Worker's makers 22,246 -> 9,028 B of code in 12 -> 6 functions, the table's
  slots 35,280 -> 34,677 B; two segments whose arms are mostly an allocation inlined
  (`i32.const`, a call, `return`: no tail call to table) stay arms, 7.5 KB. Its compile,
  three pairs started together (load 5 to 53): wall 4:38, 5:50, 5:53 -> 4:38, 5:53, 6:00,
  the process's user CPU 1,047, 1,251, 1,222 -> 1,043, 1,220, 1,195 s, the fold 54.1, 75.6,
  76.6 -> 56.7, 76.2, 81.5 s; its first `GET /` under node 24 (eleven fresh processes each
  in turn, load 84 to 112) 312.6 / 284.0 -> 308.5 / 290.3 ms thread CPU (median / least),
  `_initialize` 107.9 -> 108.1; the seven Workers' answers the same. Pinned by
  java-spec `a-class-is-a-value` (`annotated()`: `Spec`'s, `Label`'s and `Kept`'s, which
  `$Plain` makes), failing on the four backends without it.
  - **One maker with no body a class is not to be had**: wasm-GC allocates a structure of a
    type the instruction names, so each class's instance is made by code of its own (a
    `return_call` of its creator, or the allocation inlined, some 8 B) wherever the arm is.
  - **Measured, not taken: the makers' classes placed first** (`placed()` numbering the
    objects `%class-constructor` makes an instance of 1 to 1,145, so their arms are one range
    of tables; on 56f85a5d8 with the makers above, before the search of spread keys; raw /
    gzip -9): the Boot Worker -5,066 / +174 (the makers 18,923 -> 12,365 B, the data +817),
    its component -5,649 / -2,180, `spring-boot-rest-client` -2,795 / +1,810,
    `rest-controller` -3,072 / -1,017, `mvcfn` -1,345 / -276, and `hello-mvcfn` `-Pspring`
    +3,628 / +3,811 (its makers the fold's to cut, its data the texts by place in another
    order).
  - **An annotation's class is in no class** (2026-12-23, `classEnclosingFunction`,
    `classModifiers`): as a JDK's proxy class (probed on 25.0.5.1: `getEnclosingClass()` and
    `getDeclaringClass()` null, `isMemberClass()` false, no `static`, modifiers `final`, or
    `public final` of a public annotation type), a class of an `annotationValueSource`
    answers the same four (the public bit is not matched: `$Plain` is `public final`, a
    written annotation's class package-private `final`). Pinned by java-spec
    `a-class-is-a-value` (`annotated()`: `Spec`, `Label`, `Kept`, `Deprecated`), failing on
    the four backends without it. Raw / gzip -9, the CLI's build of each pom's execution at
    fec526dbc, before -> after: the Boot Worker 3,897,466 / 2,020,170 -> 3,897,040 /
    2,019,794 (-426 / -376); `rest-controller` 1,764,683 / 890,130 -> 1,764,818 / 890,443
    (+135 / +313); `mvcfn` `-Pspring` 1,558,213 / 783,162 -> 1,558,136 / 783,165 (-77 / +3);
    `spring-boot-rest-client` 3,987,340 / 2,056,656 -> 3,987,362 / 2,056,972 (+22 / +316);
    `hello-mvcfn` `-Pspring` 743,387 / 415,923 -> 743,400 / 415,956 (+13 / +33). The code
    sections kept their size (59 bytes differ in `rest-controller`): the modifiers' 24 ->
    16 and the pack of the start-up image moved only the data section, so three grew by the
    pack's bytes. Of the 95-module corpus (the Java examples at default and size, Workers,
    size-report's), 89 are the same bytes and 6 larger: `spring-di` +21, its component
    +21, at size +204, `hello-mvcfn` `-Pspring`'s Worker +13 and `rest-controller`'s +135.
- **A table's arms of one body are one arm** (2026-12-02, `JavaLowering.merged`): in a
  table of 64 arms or more, each but the last testing kinds, an arm answering what the
  table answers past its arms is left out, and the arms of one body of 24 characters or
  more are one arm, at the first's place, testing an `or` of their kinds (the kinds are
  apart, so such arms' order is free): `%class-constructor`'s 247 `Constructor.unknown`,
  99 array types' members, `%class-annotations`' alike. Measured on spring-di: Preview 1
  -13,591 B, the component -13,596, `--native` -119,048, the JVM's classes -7,631 (the jar
  +781: the bodies compressed alike); without wasmtime's cache Preview 1 starts in 1.57 s
  against 1.67, the component 1.53 against 1.73 (median of 15), the others the same; every
  other Java example byte-identical. Rejected: every body merged, the shiori's arms of
  `(cond)` in `%class-method` and `%class-field` too (the component -100 B, the JVM's
  classes +144): a short body costs no more than the test it adds to the `or`.
- **A table testing many kinds for few bodies reads the arm off a text** (2026-12-03,
  `JavaLowering.dispatched`): a `cond` whose arms test kinds is a text of each place's arm
  number (`%java-text-placed`, 0 none) and a `cond` over the number, each body once; an
  `or` of kinds a text of 1s. Where `(tests - bodies) * 16 > places * width + 900`
  (`dispatches`): a kind test some 12 B of code, and **the string data its literal can pin
  (the tree shaker keeps a range an `i32.const` lands in)**: spring-di's 247 tests of
  `%class-constructor%placed%rest` were 3.6 KB of code and 8.0 KB of data; 900 the
  reader's, which a program of few tests has for no other table (logging's, reflection's
  and the guestbook's tables: 40-600 B less and the reader 880 B more). The `or`s were the
  classes of no annotation, 128 tests an arm (`groupedArms`): `%class-annotations` 49,586
  -> 25,324 B of wasm, `%class-annotated` 28,881 -> 3,253, Preview 1 -75,982 B alone.
- **A class of the JDK's annotations are a line** (`jdkAnnotations`,
  `%java-jdk-annotations`): `;_=` the class's, `;.name=` a field's, `;N=` a member's place's
  own, `;N:` each parameter's between `/`, numbers of the annotations a function made
  beside the table makes (`%jdk-annotation`, each a new one). Each annotation was its form
  where a member asked it, some 40 B: `%class-annotations` 25,324 -> 10,665 B, the readers
  1.7 KB, Preview 1 -10,750 B. Rejected: the entries as quoted lists (+6.3 KB, built in
  code), `search` and `position` in the reader (2.9 KB against 0.95).
- **Measured together** with `getClass()` of more than one class under a class read off
  the tag table ("A class as a value"), against cb60eab43 (spring-di Preview 1 6,641,356,
  the component 6,593,727, the JVM jar 3,836,040, `--native` 35,519,592 B): Preview 1
  -94,240 B (code -72.5 KB, data -21.9 KB), the component -62,476 (code -72.6 KB, data
  +9.9 KB), the JVM jar -20,847, `--native` -177,112; the shiori -62 / jar -75; the other
  51 wasm and jar outputs of the Java examples byte-identical. The start-ups (median of 9,
  in turn, host load 20-30) and the compile the same within noise. java-spec's corpus with
  every table dispatched and every class's `getClass()` by tag passes on the four
  backends. Left, by body: `%class-annotation`'s 210 arms (9.3 KB, a test of the kind and
  of the type asked each), `%class-constructor%placed%make`'s 503 (11.8 KB, a body a
  class): tests a backend's `br_table` by the place cuts, not a text (below).
- **Left on the Spring Boot Worker** (2026-12-18, its 5,194,985 B Worker of 79e2823f1, IR and
  module): 6,398 kind tests in the tables, 5,239 of them a `ref.eq` and its `if` in the module
  (71 KB, 13.6 B each; 2026-12-14's 4,821 of `%class-generic%placed%2` gone with the own-lined
  generic lines): 2,732 in `%class-constructor%placed%make`'s eleven segments (a body a class),
  889 in `%class-annotation%placed` (each with a test of the annotation type), 683
  `%class-annotations%placed`, 465 `%class-members%placed%rest`, 361 `%method-default%placed`,
  329 `%class-constructor%placed%rest` (an `or` of 328 for two bodies), 303 `%class-method`, 241
  `%class-field`. Why `dispatched` leaves them: a text is a number for each of the 7,432 places
  (7.4 KB, 15 KB at two digits) and its reader, which fewer than some 520 tests over the bodies do
  not pay for (`dispatches`); `armText` takes 256 bodies at most; and a body a class gains nothing
  by a text, only by a table of the arms. Taken: a chain over integer keys is the wasm backend's
  `br_table` where fewer bytes ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
  "A chain over integer keys, a table": the `%jdk-*` tables' uses, the `%arm` numbers), and the
  constructor makers test the place (`byPlace`, `%p` the maker's parameter): a place is one class
  object's, so `(eql %kind K)` is `(eql %p (ash K -8))` of every object a table tests, and where a
  table's kinds are 256 apart its places are a range -- the makers 54,553 -> 32,665 B of wasm,
  eight segments tables (densities 0.31-1.0), the three over places 1-4,090 (0.15-0.20) chains. Left
  (2026-12-18): 2,767 kind tests, 35 KB -- `%class-annotations%placed`' 675 (9.2 KB),
  `%class-constructor%placed%rest`'s 328 (5.0 KB), `%class-members%placed%rest`'s 327 (4.5 KB),
  `%class-method%placed`'s 302 (3.6 KB), `%class-field%placed`'s 241 (2.7 KB): places spread over
  the 7,432, so a table by place is larger than the tests; the `or`s of few bodies are a text of
  the entries (a sparse one), not of the places.
- **Tests of a few of the places are a text of those places** (2026-12-19, `JavaLowering.sparse`,
  `sparseText`; `%java-text-sparse`): where the text of a number a place does not pay, the
  places a `cond`'s arms or an `or` test, each with its arm's number (none in an `or`'s: a place
  listed answers 1), in the order of the places, found by halving the entries; the first two
  characters are a place's digits and a number's. Weighed against the chain as wasm spells it (a
  kind test and its arm's `if` 11 B, an `or`'s further test 4 more: the Spring Boot Worker's
  2,766 measured 2026-12-18): a byte a digit, 6 B an arm of the dispatch over its number
  (`KeyDispatch`'s `br_table`; a test below three arms), 16 B the call, the reader (349 B
  measured, 400 counted) for each table alone. The Spring Boot Worker (the CLI's build of its `worker` execution, raw /
  gzip -9) 5,121,877 / 2,470,740 -> 5,109,236 / 2,472,912 weighed as `dispatches` weighs (16
  B a test less a body):
  code -18.5 KB, data +6.3 KB (`%class-constructor%placed%rest` 5,067 -> 95 B; gzip grows,
  digits compressing worse than the tests they replace). Rejected: the reader among the fold's
  constant readers (`StartupFold.CONSTANT_READERS`), the Worker +3,483 B (dispatch pages of
  the lambdas the walk then keeps).
- **An arm is a function of its own where the texts pay for it** (2026-12-19,
  `JavaLowering.armFunctions`): V8 compiles a function whole at its first call, and the
  Worker's first `getDeclaredMethods()` compiled `%class-members%placed%rest` (63 KB) and its
  `%2` (27 KB), `%class-method%placed` (40 KB) and the annotations' (36 KB) for the arms of a
  few classes. An arm of 4 nodes or more of a table's `cond` (the function's body, or the
  `cond` over a text's number) is a function `NAME%aN` of the table's parameters its body
  names, the largest first, 8 B each, while what the texts saved pays (`Saved`, as `sparse`
  weighs it, less the reader once): a program with no sparse text is as before. The Worker
  (its `mvn package`): 748 arms, 5,102,488 / 2,476,464 (-19,389 raw, +5,724 gzip against the
  tree before both); rest-controller `Application` 2,170,992 / 1,063,164 -> 2,167,777 /
  1,064,743 (280 arms), `WebMvcApplication` 1,824,526 / 856,526 -> 1,822,949 / 857,263,
  hello-mvcfn-spring 1,789,203 / 887,196 -> 1,784,609 / 887,249, mvcfn-spring 1,875,860 /
  925,368 -> 1,871,732 / 925,733, spring-proxies 2,099,977 / 1,073,521 -> 2,098,390 /
  1,074,067, spring-di Preview 1 3,583,728 / 1,048,600 -> 3,582,717 / 1,049,518, size
  1,674,444 / 806,308 -> 1,670,407 / 807,294, component 3,596,086 / 1,054,658 -> 3,595,131 /
  1,055,700, size component 1,685,672 / 811,775 -> 1,681,274 / 812,534, its JVM jar 2,739,676
  -> 2,741,396; the lite hello-mvcfn, the other 30 Java examples at default and size and
  size-report's 39 rows byte-identical (its two full tiny-routes Workers 10 and 22 B apart in
  one run, alike when built again with each jar);
  `GET /` compiles 3,225 functions, 527,313 B of body, against 3,202 and 673,306 (9 arms of
  `%class-members%placed%rest`'s 238). Left at `GET /`: `%class-annotations%placed` and its
  `%2`, 7.8 and 7.5 KB of tests and calls (511 arms, more than `armText` takes), and
  `%method-default%placed`, 6.5 KB (each a test of a kind and a name). With the texts weighed
  as `dispatches` weighs, every arm split (1,106) was 5,109,775 B and the 581 of 64 nodes or
  more 5,112,796: what an arm costs moves with the dispatch pages' packing more than with its
  own bytes, so the budget, not one module's measure, bounds it. `WasmInliner` moves no arm back: it leaves
  a module with an element section alone, which a Java program's `ref.func`s declare.
- **A sparse-text table of more than 256 bodies, and a method's defaults by class** (2026-12-19):
  `armText` takes any body count; `segmented` cuts a `cond` under a one-binding `let` too,
  each part binding the text again, so the dispatch over `%arm` is at most 256 clauses a
  function (2 for `%class-annotations%placed`'s 511 arms, 3,417 characters of text).
  `methodDefaultFunction` groups an annotation's elements under one test of its kind and
  tests the names in the arm (`armFunctions` makes it one `%aN |%n|` function) where the
  annotations of defaults are `TEXT_TABLE` (64) or more: rest-controller `Application`'s 32
  classes (111 elements) grew +2,439 B raw and +1,139 with the arms kept inline, while its
  `GET /` saved 1,142 B of body, so below 64 the arms stay a test of kind and name each and
  the module is byte-identical. The Worker's 115 classes (361 elements) cost 760 B raw over
  the sparse text alone and save 5,215 B of `GET /`'s body and 485 B gzip: 5,063,853 /
  2,462,290 -> 5,060,479 / 2,461,661, `GET /` 3,226 functions and 502,997 B of body ->
  3,218 and 492,961 (`%class-annotations%placed` and its `%2` compile as the dispatch alone,
  4,718 and 4,517 B), `/hello/Spring` 449 and 53,515 -> 451 and 53,313, `/greeting/Spring`
  1,121 and 97,131 -> 1,121 and 97,186.
  **`ARM_FUNCTION_BYTES` is a bound, not a measure** (2026-12-19): at 1 on the Worker it
  split 1,436 arms against 1,313, 5,057,047 / 2,461,842 B (raw -3,432, gzip +181), `GET /`
  493,876 B of body (+915): an arm's cost moves with the dispatch pages' packing and the
  optimizer, so 8 stays as the budget's upper bound.
- **Pinned by** `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms`
  (the segments, a text of names and of records, a table's arms by a text, a JDK class's
  line of annotations, a sparse text and the arms its saving pays) and
  `#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`L17`: the JDK's lines with
  their constructors, the array types' arms of one body).

## A class's test and a dispatch over many classes are one search (2026-12-01, n50)

**Invariant: in a program making 64 classes or more (`JavaLowering.STRUCTURE_SEARCH`,
`searchesClasses`), a class's structure and the structures under it are written one after
another (preorder), a
class with classes under it is tested by one search over their layouts (`%obj-which`), and
so are a dispatch of 64 arms or more (`DISPATCH_SEARCH`: a virtual call's, an intrinsic
member's, `Object`'s `toString`/`equals`/`hashCode`) and an interface's test of 4 classes
or more (`TEST_SEARCH`); a program of fewer classes is written as before, byte for byte.**

- **`(%obj-which obj '(tag..) '(tag..) ..)`** (`LispNames.OBJ_WHICH`): the index of the
  first clause listing the instance's tag, else nil. The interpreter keeps a map of each
  tag to its clause by the identity of the site's first clause (`FormMemo`). Wasm reads the
  layout record's address once into an i64 scratch local and searches the runs of records
  answering one clause (records in registration order, so a subtree is one run); an async
  resume body, which has no i64 scratch, tests the clauses in turn. The JVM's
  `_rank(Object)I` reads the instance's layout array in an identity map of the layout
  constants to their places in the registry (`JvmStructRanks`: made at the first call by a
  synchronized `_rankInit`, of the constants by their fields -- a tag no constant is made for
  is no instance's), then searches the runs of places alike. `AstOutliner` leaves the form
  whole: its clauses are read where it is compiled.
- **The lowering**: a searched test is the class's predicate (`(:predicate nil)` and
  `(defun C? (%o) (if (%obj-which %o '(subtree)) t nil))`); a dispatch's clause is each
  arm's class with the classes under it, deepest first, the first listing a tag answering,
  as the chain of tests did; the arm is then found by a chain of `(eql %i K)` tests over the
  clause's index, declared `(integer 0 n)`, the last arm its else (the index is always one
  the dispatch chose, so for every value the search sees the chain answers what a binary
  search did; `JavaLowering.armChain`/`armChainAt`); the wasm backend's table over integer
  keys (`KeyDispatch`) takes the chain as a `br_table` where that is fewer bytes
  (`.kb/optimize-dead-code-elimination.md`, "The classes' arm search is a chain over the
  arm's index"); the arms no structure takes (lambdas, Lisp values) and the miss stay a
  chain behind it. `JavaResumable` reads a
  searched predicate's structure off its first tag, and a searched dispatcher as one arm.
- **Measured** (2026-12-01, `examples/java/spring-di`, 64 cores): Preview 1 7,575,040 ->
  7,294,582 B, the component 7,538,495 -> 7,248,202, the JVM jar 4,140,512 -> 4,092,122
  (classes 18,600,535 -> 18,321,888, with the bound on a tail group's copies,
  `.kb/jvm-self-tail-calls.md`); of the wasm, the virtual calls' dispatchers 313,216 ->
  157,172 B, the interface tests 81,728 -> 32,504, `toString`/`equals`/`hashCode` 56,338 ->
  45,512. The JVM jar starts in 0.80 s, 0.98 s before (median of 7; JFR's samples of Java
  code a run 274 -> 124: `hashCode()` over Spring's classes, a chain of 327 tests of one tag
  each before `Class`'s default, had been 44 % of them). The other Java examples' 107 legs:
  a program making fewer than 64 classes has its wasm byte-identical and its JVM classes
  changed only by the bound on a tail group's copies (three: -211 to +518 B); the others'
  wasm 3-95 KB smaller (YAVI `Member` -3,004 B, the shiori -95,521), their JVM classes
  -119,141 B (the shiori) to +3,414 (`Member`).
- **The thresholds, measured**: a search is larger than a chain of tests of compact
  predicates, nested classes' clauses interleaving -- spring-di's virtual calls'
  dispatchers 157,011 B of wasm as chains, 174,025 searched from 4 arms, 159,853 from 16 --
  so a dispatch is searched where it is long enough to cost its time; `Object`'s methods
  searched from 16 arms grew the JVM legs of smaller examples by up to 10,560 B, from 64 by
  up to 3,414. An interface's test is smaller searched: 59,939 B as chains, 32,504 searched
  from 4 classes, 37,359 from 16.
- **Rejected**: clauses of the classes an instance can be of alone (the records of abstract
  classes between them made a run of each: 182,760 B against 174,025, both from 4 arms); the
  JVM's map of the tags' texts packed in strings (~47 B a tag: the JVM legs of smaller
  examples +5-14 KB), and filled in `<clinit>` beside each layout constant (it pushed the
  layouts' `<clinit>` into segment methods of their own and their strings into parts: YAVI
  `Booking` +47 KB).
- **At the size levels a search of 128 runs or more is a table in the data** (2026-12-22,
  `WasmInstanceCompiler.emitRunTable`, `RUN_TABLE_MIN`; wasm-GC alone, the form and the other
  backends as they were): the runs in address order, five bytes each -- its start in three,
  its clause in two, `0xFFFF` for none -- halved by a loop, the last run starting at or below
  the layout's address the answer. A run was a split and its leaf, some sixteen bytes of
  code, which an engine compiling a function at its first call compiles whole
  ([startup-image.md](startup-image.md), "The first request"). The table's address is the
  loop's one `i32.const`, what keeps its bytes through the data's shake; every other constant
  is an `i64`, no address. The tree stays below 128 runs, in a test position (an interface's
  test, a class's predicate: a few compares the processor predicts), at the default level, in
  a resume body (no `i64` local) and where an address passes 2^24 or a clause 65,534.
  Spring Boot's Worker (raw / gzip -9): 4,488,665 / 2,169,779 -> 4,417,104 / 2,147,333, six
  functions' searches: `%string` 46,823 -> 19,394 B, `%equals` 40,822 -> 18,105, `%hash`
  36,326 -> 14,020, `Retention.value()` and `Target.value()` 5,227 -> 1,256 and 5,094 ->
  1,236, `Iterable.iterator()` 2,467 -> 989 (at `closed` the six loops call two functions of
  the shared runs: the compare of a run's start with the address, 23 B, and the read of its
  clause); rest-controller's 1,919,316 / 941,307 -> 1,899,130 / 934,499; hello-mvcfn
  -Pspring's 790,692 / 429,162 -> 784,071 / 427,727; hello-servlet's the same bytes. Six requests a round, once the engine
  has optimized them: 6.9-7.0 ms where 6.7-6.9 (the least of 300 rounds, three series in
  turn, the LZ4-packed modules of the day before). Pinned by
  `WasmLispCompilerIntegrationTest#compileAndRunInstancePrimitives` (201 runs as one search
  against 101 and 100 as two, at the default and the size level).
- **And the arms behind the search are one call through a table of functions** at the size
  levels (`am.ik.wasm.WasmTabledArms`,
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The arms of a
  dispatch, a table of functions"): `%string`, `%equals` and `%hash` are the search, the
  clause for an index and `return_call_indirect`, 133-141 B each in Spring Boot's Worker
  where the arms' `br_table` was 7-11 KB, and an engine compiling a function at its first
  call compiles the methods a request calls.
- **Pinned by** `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms`
  (a searched predicate, a dispatch of 600 arms, an interface's test of 5 classes) and
  java-spec, whose cases are one program of hundreds of classes, on the four backends.
- **Object's three merge arms with the same lowered body** (2026-12-18): in `%string`,
  `%equals` and `%hash` (`JavaLowering.objectSearch`), an arm whose method's lowered defun
  (parameters, declarations and body, without its name) prints alike an earlier arm's is
  that arm: its class tags join the earlier arm's clause (tag ownership first-wins in clause
  order as `%obj-which` was), so one search step and one call serve both; arms whose bodies
  differ lower byte-identically. Of 575/454/455 arms, 79/81/90 merge (annotation `toString`
  and `hashCode` constants and other equal bodies); arms whose compiled bodies fold equal
  while their defun text differs (parameter or temporary names) stay. Measured (raw / gzip
  -9 -n): rest-controller `Application` 2,199,972 / 1,070,206 -> 2,196,895 / 1,069,006,
  `WebMvcApplication` 1,853,338 / 864,947 -> 1,851,380 / 864,153, hello-mvcfn-spring
  1,813,811 / 893,316 -> 1,811,742 / 892,299, spring-di 3,609,810 / 1,055,480 -> 3,605,795
  / 1,053,958, its size 1,704,743 / 813,554 -> 1,700,757 / 812,903, component 3,622,168 /
  1,061,355 -> 3,618,153 / 1,060,137, size component 1,715,973 / 820,038 -> 1,711,987 /
  818,606, hello-mvcfn-spring at size 5,145,925 / 1,722,800 -> 5,143,739 / 1,722,139,
  start-up left 2,449,153 / 1,147,526 -> 2,446,500 / 1,146,361, mvcfn-spring 1,903,359 /
  931,598 -> 1,898,661 / 931,359, spring-proxies 2,128,789 / 1,082,018 -> 2,126,831 /
  1,081,199; hello-mvcfn lite the same bytes.
- **Few merged arms keep their clause places; unlike names merge** (2026-12-18, round 12):
  renumbering the clauses when few arms merge changes most tags' clause indices, breaks the
  `global.get` leaf constants that `WasmOutliner` shares between `%equals` and `%hash`, and
  grew Shiori at size by 655 B (1 and 5 merges of 137/138). With fewer than 10 % of the arms
  merged, every clause keeps its place (`%obj-which` over the original clauses) and the arm
  search covers the runs of merged arms by their original indices; at 10 % or more the
  clauses are renumbered as before. The key is the defun body normalized by bound-name
  binding order (`normalizedBody`), which merges one more arm per dispatcher (Hashtable /
  ConcurrentHashMap's synchronized `toString`, `equals`, `hashCode`, temporary `%tN`).
  Raw / gzip -9 -n versus before this round: Shiori default 2,462,843 -> 2,462,876 (+33,
  still 104 under pre-merge 2,462,980) and size 1,327,270 -> 1,326,509 (-761, 106 under
  pre-merge 1,326,615), spin-postgres default -6 and size -33, spring-di default -44 and
  size -53, size-report 2 smaller / 37 same (-33 raw), rest-controller `Application`
  2,196,895 -> 2,196,006, `WebMvcApplication` 1,851,380 -> 1,851,310, hello-mvcfn-spring
  1,811,742 -> 1,810,397, spring-di 3,605,795 -> 3,605,751, its size 1,700,757 -> 1,700,704,
  component 3,618,153 -> 3,618,109, size component 1,711,987 -> 1,711,934, start-up left
  2,446,500 -> 2,446,433, mvcfn-spring 1,898,661 -> 1,897,827, spring-proxies 2,126,831 ->
  2,126,761; all 31 Java examples and all 14 Workers at or under pre-merge `d69c9eeca^`.
  spring-boot-webmvc Worker (`mvn package`) 5,178,441 -> 5,178,789 / 2,481,133 -> 2,481,244
  (348 over round 11, 29,039 under pre-merge 5,207,828 / 2,488,538).
  Rejected: parameterizing immutable globals in `WasmOutliner` (runs share windows differing
  in `global.get` immediates) grew Shiori by 3,628 B (greedy selection fragments the runs
  it shared); alpha-renaming without clause-place keeping left Shiori +575 B.
  Pinned by `JavaLoweringTest#aFewMergedArmsKeepTheirClausePlaces`.

## Generic types, records and the annotations of members (2026-11-25, l66)

**Invariant: a declaration answers the generic types it writes, a record its components, and
every declaration the annotations written on it, as a JDK 25's reflection answers them -- of a
class of the program and of a library's class reachability metadata declares from what the
lowering knows, of a class of the JDK from the table of its members; each through a function the
lowering makes only where the program reaches the member asking it, so a program asking none is
byte-identical.** Written from the API documentation (`Type` and its four kinds, `Parameter`,
`RecordComponent`, `AnnotatedElement`, `Package`; `Annotation`'s `equals` and `hashCode`; JVMS
4.7.9.1 for a signature's text; JLS 9.6.4.1 for `@Target`, 9.7.5 for a container) and JDK 25's
answers to probes.
Nobody opened OpenJDK's source ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **Generic types** (`%class-generic`): `NIL` where a declaration names none, answered with the
  erased types, so a class naming none costs one arm of an `or`; a type variable's bounds are
  asked lazily, as one may name the variable (`S extends Comparable<S>`); texts, equality and
  hashes as the probes show a JDK's (`Generics.java`, `Edges.java`). **A constructor's generic
  parameters are its signature's**: javac keeps one for an enum's always (`Size(String)` answers
  `[String]`, `getParameterTypes()` `[String, int, String]`) and for any other declaring type
  parameters or naming a generic type; with none they are the erased ones, an inner class's
  instance around it included.
- **Made of what the program can ask** (`JavaLowering.generics`): each `what` only where its
  asker is reached (`Class.getTypeParameters`/`getGenericSuperclass`/`getGenericInterfaces`,
  `Method.getTypeParameters`/`getGenericReturnType`, `Executable`'s two, `Constructor`'s,
  `Field`/`RecordComponent.getGenericType`, `Types.Variable.getBounds` for 10 and on); a method
  or a constructor of parameters only where one can be an object (a list or a lookup by types
  of its kind, `getDeclaredMethods` by name): a lookup by a name alone finds one of no
  parameter. Pinned by java-spec `reflection-asked-in-part-answers-that-part` and
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`L15`); that
  program 267,301 -> 206,628 B of wasm.
- **The JDK's classes** (`jdk-members.txt`, with JVMS signatures and the annotations as the JDK
  writes them: 238 classes with a signature, 2,312 members, 538 annotations, 7 of parameters;
  815 KB, 612 without): a listed class's generic types answer for each of its class objects, its
  members' where it answers its members; `Class` and `java.lang.reflect`'s none, as l64 decided
  for their members.
- **A JDK class's are read where the program runs** (2026-12-01): no arm a class;
  `%class-generic`'s last arm reads the class's line of one text (`%jdk-generics`,
  `Types.jdk`), found by its object's place in `%jdk-types` as l64's named texts are. The
  table's signatures (JVMS 4.7.9.1) but a type naming no generic one is a place among the
  class objects the lowering makes, a type variable is resolved where the program is compiled
  (`T` the member's, `t` the class's, its place and name), and what the program cannot ask, or
  what answers none, is left out or `_`: the answers and the class objects made are the arms'.
  `examples/java/spring-di` (409 classes, 1,258 members): 402 KB of wasm functions -> a text
  of 31.7 KB and a reader of 6.5 KB; Preview 1 -378,120 B, the component -377,473, the JVM's
  classes -257,968, `--native` -3,474,504, the compile 88 -> 74 s; every other example
  byte-identical. The text starts with each line's end
  (digits of a base of 64 from `0`): finding a line by skipping those before it took 400
  microseconds a call on wasm (a probe asking 9,000: 3.5 s against the arms' 0.09). Pins:
  `JavaLoweringTest` (`L15`: Optional's line, StringBuilder's `_`), java-spec
  `a-class-is-a-value` (`generics()`: a member class's owner, an array of a variable, a
  variable thrown, a constructor of a JDK class).
- **A library's class no metadata names answers its own type parameters, superclass and
  interfaces** (`declaredGenerics(.., members=false)`), what Oracle GraalVM `native-image`
  25.0.5.1 answers with no metadata, measured 2026-12-07 beside JDK 25 (identical lines:
  `.todo/artefacts/o04-webmvc-fn-on-spring-framework/probes/native-image/`: a type token's
  superclass, a generic interface, a type parameter's bound, a class annotation). Spring
  WebMvc asks them of `FrameworkServlet$ContextRefreshListener` (an `ApplicationListener<E>`)
  and of its `ParameterizedTypeReference` tokens; refused before. A signature naming a
  class the subset lacks throws `NoClassDefFoundError` where asked (`describedAbsent`).
  Arms of forms cost `examples/java/spring-di` +21,350 B when made (Preview 1, 4,685,502 ->
  4,706,852); a test for each class naming none +99 B. **Where the program reads the JDK
  classes' text, each such class is a line of it** (`ownGenericLine`, 2026-12-08): what the
  arm answered, a variable of the class written `t` as a JDK class's; one naming a variable
  of a method (around a local class) or of the class around an inner one keeps its arm, the
  text writing neither. spring-di Preview 1 4,208,763 -> 4,195,077 B (`%class-generic%placed`
  17,327 -> 2,693), the Spring WebMvc Worker 5,663,135 / gzip 1,595,669 -> 5,578,581 /
  1,580,483 (the table 60,444 -> 8,151 B). A program reading no text keeps its arms,
  byte-identical (the reader would cost it 6.5 KB). Pinned by java-spec
  `a-program-uses-a-library-read-as-source-from-its-source-path` (`geo.Sized`: a bound, a
  variable in a nested argument, a type token).
- **A record's components** (`%class-components`): a JDK's, a new `RecordComponent` each.
- **Parameters** (`%class-parameters`): what javac with no `-parameters` keeps (a record's
  canonical constructor's names, the modifiers of what a compiler adds, and where it records
  those, which of the others are `final`), read off its class files through a JDK's
  reflection; one a compiler adds has its erased type for `getParameterizedType()`, as a
  signature leaves it out. **`--java-parameters`** (`JavaFiles.parameterNames`,
  `SourceStandards.javaParameters`) is javac's `-parameters`: every member's names and
  `final`, the added ones named as javac names them (`this$` and the depth of the class of
  the instance around, `$enum$name`/`$enum$ordinal`, `valueOf`'s `name`, a record's declared
  `equals`' `o`, an anonymous class's by its `passesTo`), for a program class and for what a
  library class's metadata declares (`runs`). Cost on the `@RestController` probe's Worker
  (2026-12-10, raw / gzip -9): 5,353,220 / 1,560,567 -> 5,354,784 / 1,560,314; naming every
  member the metadata's classes list was 5,360,187 / 1,561,768. Evidence:
  `.todo/artefacts/o16-java-parameters-a-parameters-name-as-javac-parameters-keeps-it/`.
  The Maven plugin passes it where `maven-compiler-plugin` compiles with `-parameters`
  (`JavacParameters`). Off, byte-identical (shop, reflection, spring-di, the
  hello-mvcfn-spring Worker, 2026-12-10). Pins: java-spec
  `a-program-compiled-keeping-its-parameters-names` (standalone `parameters: true`: the JDK
  leg runs `javac -parameters`; the source launcher takes no javac option),
  `a-class-is-a-value` (`final` beside the instance around).
- **Annotations of members and the rest** (`%class-annotations`): of a type of runtime retention
  whose `@Target` names that kind of declaration or that has none (`JavaClasses.appliesTo`;
  JSpecify's `TYPE_USE` `@Nullable` on a method is a type's, not the method's), a record
  component's where javac puts them by their targets. Held beside the class's holder, so a
  program reading a class's alone holds what it held. `getAnnotations()`: the inherited, then
  the own, one of the same type taking the inherited one's place (a JDK's `LinkedHashMap`,
  `Texts.java`). **Repeated annotations are one of the container**, as javac writes the class
  file: `getAnnotation(Role.class)` of a class carrying two answers `null`, as a JDK's.
- **A package**: a `package-info.java` of the program's source tree is parsed where its
  annotations are asked, as a JDK's source launcher compiles one on demand; not a library
  root's.
- **The JDK's annotations** (`rontolisp.internal.JdkAnnotations`, the table's text): an instance
  where the library has the type, else one answering its type alone (`jdk.internal.ValueBased`
  ..). `java.lang`'s `Deprecated`, `FunctionalInterface` and `SafeVarargs` are library
  annotation types (`@Override`, `@SuppressWarnings` none: source retention), so a program's are
  carried as a JDK carries them, and the library's annotation types declare the JDK's
  meta-annotations, which a program's annotation type then carries.
- **`equals`, `hashCode` and `toString` of an annotation**: `Annotation`'s hash code, a JDK's
  text (`Texts.java`, `Escapes.java`). **The order is a hash map's**: the elements with a
  default as a `HashMap` grown from no capacity iterates their names, then the others as
  written; two defaults of one bucket in the order declared, where a JDK uses its VM's order of
  the type's methods, which the probes show differs (`Quoted`'s `c` and `min`): `deviations.md`;
  no test names two of one bucket. **Made in full only where a program's own code reads an
  annotation or anything lists them** (`JavaClasses.annotationsRead`): else the guestbook, whose
  container reads its servlets' annotations, holds them through the dispatchers of `equals`,
  `hashCode` and `toString` on any object, +20 KB measured.
- **What it took to keep the others byte-identical, measured**: `Package` keeps no `HashMap`
  (one declared with `Class` moved `AbstractMap`'s structure ahead in every program); the class
  objects of `Class` and `java.lang.reflect`'s list `Type`, `GenericDeclaration` and
  `AnnotatedElement` only where the program asks a generic type or an annotation list, holds
  such an interface's class object or tests an array of one (jmustache's walk of
  `getInterfaces()` over the reflection classes was +1,345 B).
- **Measured** (2026-11-25; wasm Preview 1 / component / JVM class, B): the shop, both YAVI
  examples, mustache, httpbin, the guestbook, mvcfn, jdbc and `examples/java/reflection`
  byte-identical; the shiori 4,109,210 / 4,286,856 / 4,196,951 -> 4,109,332 / 4,286,878 /
  4,196,714 (jmustache's walk describes a held `ClassLoader`, whose `getDefinedPackages()` names
  `Package[]`). Reading an annotation's elements (`Read.java`) byte-identical; printing one and
  comparing two (`Printed.java`) 87,501 -> 91,016; a super type token (`Token.java`) 133,025;
  the test's part (`Part.java`) 1,250,126.
- **Not here**: a type variable of the method around a local class (its declaration `null`);
  identity -- a JDK answers one annotation object and one type variable each time, this a new
  one; the members of `Class` and `java.lang.reflect`'s by reflection. Annotated types and a
  type variable's annotations: next section.
- Pins: java-spec `a-class-is-a-value` (`generics()`, `annotated()`: each kind of type, element
  and declaration), `a-program-of-several-files-finds-its-classes-by-package` (a
  `package-info.java`); `JavaJdkMembersTest` (the table).

## Annotated types and `@Target` (2026-11-26, m30)

**Invariant: a use of a type a declaration names answers, as a JDK 25's reflection does, the
type annotations of runtime retention written in it, and an annotation stands only where its
type's `@Target` lets it, refused with javac's words.** Written from the API documentation
(`AnnotatedType` and its four kinds, `TypeVariable`, `ElementType`), JLS 9.6.4.1 and 9.7.4 and
JDK 25's (javac's) answers to probes; nobody opened OpenJDK's source.

- **What the parser keeps** (`JavaSyntax.TypeAnnotations`, by a type's position): the
  annotations ahead of each word of a type's name (the first's ahead of the type) and of each
  `[]`, a variable arity's `...` the innermost dimension (`String @A [] @B ...` is
  `String @A [] @B []`, measured); and where each annotation on a declaration stands
  (`JavaSyntax.AnnotationSite`). Annotations between a method's type parameters and its type
  are its modifiers' (JLS 8.4); a receiver's are its type's.
- **Where a declaration's own stand** (`JavaClasses.placed`): of a `TYPE_USE` type, on the
  first word of the type a type annotation may stand ahead of (`admissible`: the last word, or
  a class around it, every class stepped through an inner one), an array's element. Where the
  word written is a package or a class scoping a static member, javac -- for a type whose
  `@Target` names the declaration too -- writes it on the type the name names (`@Both
  java.lang.String`, `@Both W.N`: measured), not nowhere as JLS 9.7.4 reads.
- **The runtime** (`rontolisp.internal.AnnotatedTypes`): a use is made of the generic type and
  the paths the lowering answers (`%class-annotated`, `annotated0`: `C` component, `O` owner,
  `A<n>;`, `U<n>;`, `L<n>;`). Owner of a class: the class it is a member of (`annotated0` 7),
  none of a local or an anonymous one. Receiver: `Types.self` (a parameterized type where the
  class or an inner class's outer has type variables); a constructor's of an inner member class
  alone; a constructor's return type the plain class chain. Texts, equality (type, annotations,
  owner, parts; a new object each time) as probed; hash codes consistent with equality, not a
  JDK's numbers (a JDK's start from `Class.hashCode`, an identity hash).
- **Parameters, measured**: over the generic types where there is one a parameter, else the
  erased ones; an inner member class's constructor's annotations after the instance around it;
  an enum's and a local class's on the parameter in the declared one's place, shifted by the
  name and ordinal or the instance, as a JDK's are.
- **Which declaration carries a `TYPE_USE` one** (`JavaClasses.appliesTo`, measured): a class,
  a type parameter and an enum constant (whose field's type then carries none); a field, a
  method, a constructor, a parameter or a record component not (`declaresOn` is the check's
  wider rule: a record component takes what its field, accessor or parameter does).
- **A type variable's annotations** (`%class-variable-annotations`, `variableAnnotations0`):
  a function of its own -- reached through `AnnotatedElement` by any program holding type
  variables, it would otherwise make `%class-annotations` take a computed `what` (+7.4 KB of
  wasm measured on `Classes.java`); arms only for annotated type parameters and refusals for
  reflected library classes.
- **The check** (`JavaClasses.applicable`, a program's files alone): `annotation interface not
  applicable to this kind of declaration`, `annotation @X not applicable in this type context`
  (a type parameter's too), `type annotation @X is not expected here` (canonical name), as
  javac 25 writes them; `java.lang`'s targets from their documentation, no file read.
- **Measured** (2026-11-26; wasm P1 / component / JVM class, B): shop, both YAVI examples'
  `Member`, mustache and reflection byte-identical; `a-class-is-a-value`'s program before this
  item's lines 3,784,952 / 3,786,316 / 2,418,617 -> 3,785,352 / 3,786,716 / 2,419,100 (its type
  variables are `AnnotatedElement`s, as a JDK's: their class's interface list and the
  dispatchers of `AnnotatedElement`); a program printing one annotated field type 172,552 /
  174,614 / 236,581, against 135,988 (wasm) printing its generic type.
- **Not here**: a member type of a generic class named through the raw class (`Outer.Inner` in
  `Outer<T>`): a JDK's raw class, the subset's parameterized type, as its generic type already
  was; the annotations of a library class's types (refused, as its annotations are); a JDK
  class's (none written, `NIL`).
- Pins: java-spec `a-class-is-a-value` (`typed()`), its two `refused:` `@Target` cases;
  `JavaLoweringTest#anErrorTheLoweringDependsOnIsReportedAtItsPosition` (the scoping refusal,
  which needs a `TYPE_USE` type no JDK class is).

## A session (2026-11-17, j74)

**Every buffer lowers the whole session again**: the earlier buffers' declarations, kept as
TEXT, follow the buffer and every function is defined again, so a later buffer's subclass,
overload or new body reaches an earlier caller by name. Rejected: a call table a later buffer
replaces (every call of a closed program indirect, two lowerings to keep); lowering the affected
declarations again (what a change reaches is the program). Measured (2026-11-17, interpreter): a
buffer after 120 declarations 10 ms, after 480 28 ms. A failing buffer leaves the session as it
was; `$<n>` numbers expressions as a snippet shell does (`doc/*/java/index.md`).
- **What does not run again**: every class is lazy (`JavaInitOrder.allLazy`), set up by the
  buffer declaring it or once where none does, so a static field lives on; a variable whose type
  names a class declared again is set to `null` (its instance has the old slots). Carried for
  earlier values: the library classes made (a dispatch must reach an `ArrayList` no later buffer
  names), a lambda's interfaces, every one tagged (no later buffer may find an untagged one it
  must tell apart), whether `Thread` was reached. An enum's `$VALUES` is added where the enum is
  declared, as a later buffer's `values()` finds it initialized and nothing would set the field
  (`RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot`).
- **No source tree**, as `-e`: the REPL's working directory is no package root, and a snippet
  shell reads none either; the source path is read
  (`JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath`).

## The playground's uploads (2026-11-20, k44)

**The uploaded files are the source tree of the page's program, which is read from no file**: a
class it names is read from the upload its qualified name spells, as a source launcher reads a
file beside the one it starts at, and checked as the program's own. Not a root: a root's file is
a library's, trusted and lowered as reached ("A library from the source path") because its
authors compiled it; nobody compiled an upload, and `javac -sourcepath` checks a file it reads
there as one it was given. The uploads are a directory (`eval/UploadedFiles`), so a computed
name finds one and the page's other languages see directories, where a host with none answered
nothing a user chose (a WIT package directory binds; a loader listing none refuses it:
`a WIT package directory is read only where the loader lists directories`). Pinned by
`PlaygroundReplTest#theJavaPickKeepsItsDeclarationsAcrossBuffersAndRunsAProgram` (an upload's
error at its own position), `WitImportInlinerTest` (the page's loader) and
`web/playground-check.js` (the image's `.wasm` button, a computed name).

## Across languages (2026-11-17, j74)

**Nothing is converted but a `char`, a `boolean` and a collection (below); the door is a call,
both ways**, as
[starlark-frontend.md](starlark-frontend.md)'s. `(load "Geometry.java")` runs a file's `main`,
or with none defines its classes (the CLI entry refuses no `main` but where it is a reactor:
"WIT exports", "A reactor of public static methods"); a static method is
`|Class.name(erased,params)|`. A program's `native` static method is the Lisp function its name
spells (`JavaForms.lispName`: `toJSON` -> `TO-JSON`), a `char` `code-char`ed and `char-code`d, a
`boolean` result `(if r t nil)`, a `String` result `%java-lisp-string`; an instance one is
refused. Pinned by java-spec `common-lisp-and-java-call-each-other` (a `.lisp` standalone, no
JDK leg; four backends).

**Collections cross at the boundary, never in a dispatcher** (2026-11-29). Where the program
takes an `Iterable` / `Collection` / `SequencedCollection` / `List`, a Lisp list or vector is a
view (`NIL` the empty list), where it takes a `Map` a hash table; a value of an `Iterable`, a
`Collection` or a `Map` type crossing back is copied into a list / an `EQUAL` hash table, a view
unwrapped (`rontolisp.internal.LispValues`, its natives in `JavaIntrinsics`). The boundary is
(1) a `native` method's arguments and value (`JavaForms.lispFunction` -> `Context.toLisp` /
`fromLisp`) and (2) in a program Common Lisp loads only, a method or constructor of the
program whose signature names such a type: `Method.lispEntry`, its function renamed `..)%java`
(`JavaNames.function` / `creator`) and the Lisp name a wrapper converting arguments and value
(`JavaLowering.lispEntries`), so the program's own calls convert nothing.
`UncaughtReport.functionName` strips `%java` (`java` cannot import `compiler`: the suffix is
spelled in both).

- **Rejected: a cons arm in the dispatchers of `List`'s members**, measured 2026-11-29 with a
  minimal arm `((consp r) (car r))` before the structure arms: `examples/java/shop` 321,439 ->
  322,682 B of wasm (a real arm per member far more), and every call where `ArrayList` is the
  one class made loses its direct call -- a `get(i)`/`size()` loop over a 1,000-element
  `ArrayList` 24 -> 29.5 ns an element on wasm, 6.4 -> ~10 on the JVM; the enhanced `for` +2%
  (`iterator()` once, `Iterator`'s members untouched). A view also gets every member of
  `AbstractSequentialList` / `AbstractMap` for free.
- **`Object` positions do not cross**: with them every loaded program converting at its
  records' `equals(Object)`, the case above went 100,879 -> 147,411 B of wasm; without, it and
  `shop` are byte-identical, and a program loading `List` alone is 4,431 B.
- **A list's first cell is the Lisp value**: `add(0, x)` moves the first element into a new
  second cell, `remove(0)` the second into the first; adding to `NIL` or removing the one
  element is `UnsupportedOperationException`. A vector is fixed-size (`set` only); a hash
  table's entry walk goes over a vector of its keys taken at the start.
- **A cons with a keyword cdr is a box** (`(n . :long)`, java.lisp's header), so a view is made
  only of `%java-cell-p`; crossing back, a boxed long/short/byte/float is its number, `false`
  `NIL`, a string the program's own (`%java-lisp-string`).
- Measured (wasm, 2026-11-29): the enhanced `for` over a view of a 1,000-element list ~75 ns
  an element, over an `ArrayList` copy of it ~58; a returned 1,000-element `List` copied
  ~0.17 us an element.

## Annotations (2026-11-17, j74)

Parsed and dropped, on a declaration and on a type, but for what a program reads where it runs
(next section; "Generic types, records and the annotations of members" above). The name must be
an annotation type the file sees (`java.lang`'s, no file read; `java.lang.annotation`'s; an
`@interface`, a `java.lang.annotation.Annotation` by JLS 9.6): `cannot find symbol: class X`,
`incompatible types: X cannot be converted to Annotation` (javac's); where its `@Target` does
not let it stand, javac's refusal ("Annotated types and `@Target`" above). An unknown name is refused
because a processor or a framework gives it a meaning whose absence would change the program.
Decided for a dependency by what javac does with a class file: an annotation whose type is
missing from the class path is dropped silently, so a library's file is not asked
(`Source.partial`). `@Override` and `@FunctionalInterface` are checked;
`@SuppressWarnings("unchecked")`: "Warnings" below.

## Annotations read where the program runs (2026-11-22, l21)

**Invariant: an annotation a program can read is one of a class of the program or of its
libraries, of a type whose retention is RUNTIME, read through the class's object; what makes it
is Java source the front end writes and lowers as far as the program reaches it; and a program
that reads no annotation holds none of it.** What `servlet-httpserver`'s discovery asks with the
code it runs under a JDK (`.kb/servlet-httpserver.md`, "Discovery"; the user's decision of
2026-11-22: `Class.getAnnotation` for RUNTIME annotations and the list of annotated classes
prepared when the program is compiled). Members: "Reflection in full", "Generic types, records
and the annotations of members" above.

- **The class literals a program names decide what it can read, with no flag**:
  `%class-annotation` is a `cond` over the pairs (class object, annotation type's class object)
  BOTH of which the program has -- a type whose class object is not made can equal nothing
  asked. Never the front end's own library's: its source is not the JDK's.
- **An annotation is an instance of a class written as Java** (`JavaAnnotations`, a member class
  each, declared `DEPENDENCY`: only the elements asked are lowered). Rejected: one class a TYPE,
  an element a field and a constructor parameter (`@WebFilter`'s eleven elements made a
  constructor of 1,935 B of wasm, every default computed for every annotation; the guestbook's
  holders: 1.3 KB). **Each call answers a new object and each element a new array**, as a JDK
  clones (a JDK answers one object for an empty array, which the corpus does not ask).
- **An annotation written with no element is of one class of its type** (`annotationPlain`,
  `<Type>$Plain` beside `$Defaults`; not a library annotation type of the front end's own):
  such annotations are equal wherever written, and Spring 7 writes JSpecify's `@Nullable` on
  nearly every member. No field and no constructor, unlike the rejected design above.
  Measured 2026-12-10 (raw / gzip -9): hello-mvcfn-spring's Worker 5,320,800 / 1,561,461 ->
  5,204,381 / 1,540,225, rest-controller's 5,509,430 / 1,605,957 -> 5,391,508 / 1,583,720,
  spring-di 4,186,899 / 1,476,350 -> 4,175,679 / 1,471,668; the guestbook (Preview 1) +8 B
  (gzip -18: the one `@WebListener`'s class, named longer), uploads' component -4; shop, both
  YAVI examples, mustache, reflection, logging, hello-java, httpbin, mvcfn, hello-servlet,
  hello-session, hello-mvcfn (lite), jdbc and the shiori byte-identical.
- **Annotation classes of many annotations share one `annotationType()`** (2026-12-18):
  the `Annotation.annotationType()%v` dispatcher's 8,782 B in rest-controller `Application`
  (267 bodies, 222 `...A$NNNN`) is `structureDispatch`'s two searches -- the bodies are
  constant reads after the fold/inliner (replacing them with class values in the arms grew
  the 143-arm probe +187 B). A program whose lowering writes 64 or more annotation classes
  (`JavaClasses.ANNOTATIONS_BASE`) is lowered again from the start (`JavaLowering.lowered`):
  the pass stops where it writes the 64th (`JavaClasses.rebased`; the count only grows, so
  the decision is the one the whole lowering would make; pinned at two passes by
  `JavaLoweringTest`'s 70-annotation program), or the first starts so where 64 are foreseen,
  or goes on under the base from its first annotation class where the class objects'
  holders are counted to write 64 or more ("The lowering's passes", "Many annotation
  classes foreseen"). Measured 2026-12-18 on the Spring Boot
  example's Worker, which writes its 64th in the first pass's second round: the passes'
  main-thread CPU 100.0 s with the first lowering run to its end, 63.4 s stopped (a pass of
  14.4 s, then 2), the same bytes. Each annotation class extends
  `rontolisp.internal.Annotations.Base`, whose constructor keeps the annotation type's class
  literal in a slot and whose `annotationType()` reads it, instead of a method of its own;
  the call through `Annotation` is one body and the dispatcher is gone (probe 4,112 -> 112 B,
  wasm 66,219 -> 64,812). Below 64 classes byte-identical (an unconditional base grew
  guestbook at size +173 B with 4 classes and a one-annotation program +123 B). Workers raw /
  gzip -9: rc-app-image 2,858,746 / 1,063,573 -> 2,852,540 / 1,059,926, rc-webmvc 2,337,748
  / 852,187 -> 2,334,331 / 849,846, spring-di 3,637,182 / 1,072,159 -> 3,624,015 /
  1,064,278 (size 1,794,496 / 842,472 -> 1,782,460 / 835,259, component -13,355 / -6,463,
  size component -12,121 / -6,828), spring-proxies -3,418 / -2,471; hello-mvcfn-spring,
  mvcfn-spring and hello-lite the same bytes (below 64); spring-boot-webmvc Worker
  (`mvn package`) 7,056,266 / 2,472,719 -> 7,048,307 / 2,456,950 (-7,959 / -15,769); Java examples 31 at default and size:
  only spring-di smaller (-6,819 / -3,256; -7,051 / -2,999), 0 larger; size-report 39 rows
  same.
- **Trap: `Method.invoke` / `Field.get` answer an `Object`, so a reference array they return is
  a widening** (`invoker`, `reader`, a JDK method's `jdkCall`: `widened`): unrecorded, its class was `Object[]` and Spring's
  attribute check (`RequestMethod[]` expected) refused it. Pinned by `Route` in the
  `a-class-is-a-value` case of `java-spec.yaml` (JDK + four backends); a program asking no array
  class records nothing, so its output is unchanged.
- **A class named only by an annotation element's class literal**
  (`JavaClass.annotationValueOnly`, `JavaClasses.annotationValueLiteral`/`used`,
  `JavaLowering.classLiteral`): a class literal in generated annotation source (not
  `annotationType()`) loads a program class with its class object alone, lowered as partial;
  other code of the program naming the class (type resolution, `classNamed`) clears it and
  the next pass lowers it whole. Its members answer none unless so lowered. Measured
  (`spring-native-lessons.md`, 2026-12-17): an `@ImportRuntimeHints(Foo.class)` registrar's
  members and the hint API its `registerHints` calls leave the module. Pinned by
  `JavaLoweringTest` `aProgramOfSeveralFilesIsReadFromItsSourceTree`.
- **A class by a computed name: the classes an index lists** (`%class-named`; else
  `ClassNotFoundException`, but see "Reflection from reachability metadata"): a compiled program
  has no class file to look in, so it finds by name what it was told to look for -- the index
  `META-INF/annotations/<annotation type's binary name>`, asked by a CONSTANT name and generated
  for the tree and each root. **A file the program never names joins the program**: the tree is
  a class path root, as a JDK's scan reads every class file of one, so two programs of one
  directory share their annotated classes (measured). Rejected: listing every class of the
  program (a class object, its constructor and what it reaches for each); answering a computed
  name (which type is asked is then unknown, and the lookup carries every file).
  **Eight arms or more are one text where the objects are made where first asked**
  (`JavaLowering.classNamedText`, `NAMED_TEXT`; `%java-text-named`): the count of a place's
  digits, then each name after a space, a "!" and its object's place. A name holding a
  space finds nothing (no binary name holds one; with one, a name could span two entries).
  An arm was some 17 B of code (`equal`, the place, a call). The fold reads the text by
  calling the reader with the asked name (`.kb/startup-image.md`, "A call of constants"), so
  `Class.forName` of a text still answers that one class and the reach is the same (the Boot
  Worker 31,825 functions before and after). Measured (2026-12-22, `mvn package`, raw /
  gzip -9, the same tree b635db6f3 without -> with): Workers hello-servlet the same bytes,
  hello-mvcfn-spring 777,533 / 421,095 -> 777,202 / 420,872, mvcfn-spring 1,629,019 /
  794,301 -> 1,628,786 / 794,081, rest-controller 1,880,754 / 917,030 -> 1,880,474 /
  916,079, `spring-boot-webmvc` 4,381,187 / 2,111,813 -> 4,370,159 / 2,109,867 (376 arms:
  4,532 B of code -> the reader's 69); components hello-mvcfn -27, rest-controller -122,
  Boot -7,395; **`mvcfn -Pspring`'s component (default level) +561 / +198**: the reader is
  some 340 B at the speed levels (its arithmetic generic), its 14 arms were 178. Declaring
  the reader's integers: 75 B at the size levels, 304 at speed. `%java-text-at` (the
  backend's search) for `search`: the same 67 B at size, 406 at speed.
  The other examples, the same way: `spring-boot-rest-client` Worker 4,475,823 / 2,147,184 ->
  4,465,055 / 2,144,606, component -11,849; `rest-controller -Pwebmvc` Worker -1,569 / -290,
  component -882; `spring-proxies` Worker -862 / +498; **at the default level
  `spring-proxies` +745 and `spring-boot-runtime-hints` +1,134** (the reader's 340 B and
  more, not traced); guestbook, logging, mustache, reflection, spring-di and yavi (14
  modules) the same bytes. The lowering did not know the level then, so speed paid for
  size (see "The level picks the smaller form" below).
  **What the default level pays** (2026-12-22, `mvcfn -Pspring`'s component, the same tree
  with the arms -> the text read by a reader of 121 B): code -48 B in the same 19,555
  functions, the module +337 -- the names. An arm's name is a literal the class's name
  elsewhere shares; the text holds it again. The reader is 342 B there, 67 at the size
  levels, where `(- (char-code (char text 0)) 48)` is a call shared with
  `%java-class-names` (3 B).
  **Measured, not taken**: readers with no sum of three and no difference, each against
  the text above (raw, default-level components / size-level modules): the place as one
  character after a NUL (121 B; -224 to -232 / -199 to +280, the packed data moved by the
  bytes above 127), the count of digits as an argument (71 B at size; -162 to -244 / -538
  to +60), the count read by `%java-text-digits` (114 / 73 B; -147 to -229 / -15 to +22).
  None leaves every size-level module no larger: the last adds 5 to 22 B to eight of nine
  (its reader 73 B against 67), the other two move the packed data hundreds of bytes
  either way. Left to the level -- taken 2026-12-23, the next bullet.
  **Measured, not kept: a refusal's words joined where its error is made** (2026-12-22): a
  private static `unsupported(String)` on `NoClassDefFoundError`, `NoSuchMethodError` and
  `NoSuchFieldError` appending " is not supported by the experimental Java subset yet", the
  refusal (`throwsWhereItRuns`) calling it with the words before (a call as many bytes as
  the constructor's). On 634961f28 with the text above, Workers hello-mvcfn-spring -9,
  rest-controller -42, mvcfn-spring +311, components hello-mvcfn +639, mvcfn -1,466, and the
  Boot Worker 59 functions more (every refusal's error made at one place: the likely cause,
  not traced). `%class-initialize`'s arms are calls of
  each class's initialization: no text holds them.
- **The level picks the smaller form, and a speed-0 function is compiled cold** (2026-12-23).
  `compiler.DeclaredOptimize` reads a defun body head's leading `(declare (optimize
  (speed 0)))` (docstring skipped, last `(speed n)` wins, exact integer 0 only); the
  wasm-GC compiler sets `Ctx.declinesSpeedTrades` from it at the speed levels (off and
  default), declining the two trades `speedTradesEnabled` gates -- integer
  expression-tree fusion and unboxed dual-representation locals, as a leaf's cold copy
  does -- and leaves the size levels untouched (byte-identical). `%java-text-named`
  declares it: default-level components mvcfn -Pspring -208 raw / -35 gzip,
  spring-proxies -207 / -53, spring-boot-runtime-hints -207 / +129; size levels the same
  bytes. `Options.prefersSize` (from the wasm compilers' `prefersSizeOverSpeed`, never
  on the JVM) adds `Features.PREFERS_SIZE` beside `ONE_THREAD` through
  `CompileFrontend` to `JavaHostBoundary.prefersSizeOverSpeed`, which `classNamedText`
  reads: the text is emitted only where the level prefers size, the default level
  keeping the arms (the JVM never reaches `lazyObjects`, so its output is unchanged).
  Merged tree (171e2b5d2), base -> final, raw / gzip -9: mvcfn -Pspring component
  9,865,315 / 2,151,363 -> 9,864,761 / 2,151,050 (-554 / -313); spring-proxies
  component 13,750,727 / 2,881,685 -> 13,750,080 / 2,881,516 (-647 / -169);
  spring-boot-runtime-hints component 25,959,271 / 5,178,278 -> 25,958,146 / 5,179,821
  (-1,125 / +1,543: arms grow code +9,851 and globals +1,390 where data falls -12,367,
  and the code is less gzip-compressible than the text; Workers, which are the
  gzip-limited output, are closed and unchanged). Every listed Worker (hello-servlet,
  hello-mvcfn-spring, mvcfn-spring, rest-controller, `rest-controller -Pwebmvc`,
  spring-boot-rest-client, spring-boot-webmvc, spring-proxies) and closed component,
  and the default hello-servlet and mvcfn components, are the base's bytes, plus 1 B
  raw on spring-proxies' Worker: that example's build varies by itself (one spring-proxies
  Worker and component rebuilt twice from one jar differ 1 and 41 B raw), so its deltas
  carry that noise. The size levels are byte-identical (the speed-0 program compiles to
  the same bytes with or without the declaration). Probes:
  a 70-class computed `Class.forName` program default 57,210 / 20,817 -> 52,964 /
  19,175, size 42,048 / 19,100 the same bytes as base, all four backends print the same
  answer; cl-colors2's real sources (the one corpus defun head with speed 0 whose cost
  moves) wasm P1 1,377,758 -> 1,376,157, component 1,380,921 -> 1,379,320, the same
  answer on four backends; iterate and ironclad's speed-0 defuns compile to the same
  bytes there (no trade site reached).
- **`getDeclaredConstructor()`** (`%class-constructor`): **`newInstance` is a native told the
  class calling** (the unit's package and top-level class as constants), a caller-sensitive
  check with no stack, as a JDK answers (corpus). **Static initialization**: these functions are
  lowered with their effects dropped; the call sites carry them.
- **Four questions a library asks are answered while the program is compiled**
  (`JavaLowering.answered`, in a `partial` source only: a program's own file keeps its flow
  analysis), so what the answer does not take is not lowered: `System.getProperty` of a key no
  target has `== null`; `isAnnotationPresent(T.class)` of a variable of type `Class` where no
  class carries `T`, of any other variable (a member, a parameter, an annotated type, a
  package) where no file of a class the program has writes an annotation named as `T`'s
  simple name; a `ClassLoader`'s `getResource` / `getResourceAsStream` of a constant name no
  place holds `== null`; `x instanceof C` of a variable and a class of Java source of which the
  program makes no instance, nor of one under it (`isLive`), a class made later lowering the
  asking body again (2026-12-23: hello-mvcfn-spring's Worker 743,400 -> 742,758 B raw, 415,956 ->
  415,323 `gzip -9`; the JDK's own library tests a list's kind so at no cost). **Trap (2026-12-10)**: the second was once asked of a class's
  annotations alone, so Spring's `Nullness` asking a parameter's annotated type for JSpecify's
  `TYPE_USE` `@Nullable` was answered `false`, and `@EnableWebMvc`'s `@Qualifier(..) @Nullable
  ApiVersionStrategy` parameter injected as required (no bean). Cost of the wider census (raw /
  gzip -9): hello-mvcfn-spring's Worker 5,237,054 / 1,543,453 -> 5,238,807 / 1,544,260,
  rest-controller's 5,426,037 / 1,589,082 -> 5,427,587 / 1,588,811, spring-di +90 / +45. An `else if` is asked link by link, else a class made only under an answered one is
  lowered. Measured: 53 KB off the guestbook's component (a library's `java.class.path` scan),
  54 KB off a one-servlet hello world (the two registration kinds it has no class of); the third
  keeps `servlet-httpserver`'s default servlet out of a program with no `META-INF/resources`
  (22 KB of the guestbook: [servlet-httpserver.md](servlet-httpserver.md), "Static resources").
- **The library**: `FileSystems.newFileSystem(Path)` finds no provider
  (`ProviderNotFoundException`), as a JDK without the zip file system.
- **Measured** (wasm P1, 2026-11-22): reading one annotation 87,676 B, ~25 KB of it what a
  program that throws carries; `examples/java/shop` and a program holding an annotated class's
  object byte-identical with and without; the corpus probe prints a JDK's lines on four
  backends. The guestbook: `.kb/servlet-httpserver.md`, "The example".
- **Pinned by** java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
  (`annotations()`: an index file the JDK leg needs and the others find beside the generated
  one; `geo.Marked.asked`: untaken branches naming the refused `Thread.getAllStackTraces()`) and
  `FetchSpecE2eTest#javaHttpServer`'s `guestbook` (no index file).

## WIT imports (2026-11-22, l26)

**Invariant: a Java interface annotated `@WitImport` stands for a WIT interface: its abstract
methods are the WIT functions the program calls, checked against the WIT on every target; its
implementation is a `ServiceLoader` provider -- the program's own under a JDK, on the
interpreter and on the JVM, the host's on a WASM target, where it is a BINDING of generated Java
source over a `rontolisp:wit-import` naming the members the program reached.** The user's
decision (2026-11-22): WIT imported from Java through an annotation, in a library of its own
that `javac` and a JDK build and run. User-facing: `doc/*/java/wit.md`.

- **The library** `rontolisp-java-wit/` (`am.ik.rontolisp.wit` alone, no dependency, outside
  the root reactor) is read from the source path, its annotation known to the front end by
  qualified name alone; it holds what only rontolisp gives a program, as plain Java that behaves
  the same under `javac`.
- **A WASI interface the project declares is a module of its own** (the user's decision,
  2026-11-30), `rontolisp-java-wasi-<name>` depending on `rontolisp-java-wit`, its WIT and the
  provider a JDK finds in its `src/main/resources`: `-config`, `-blobstore` (with `wasi:io`'s
  `Streams` / `Errors`, blobstore their only user; a `rontolisp-java-wasi-io` when a second
  comes), `-keyvalue` (`KeyValueStore`, `MemoryKeyValueStore`, moved out of
  `servlet-httpserver-keyvalue`). So `@WitImport` alone brings no provider onto a class path,
  and a WASI draft's change re-releases its module alone. Packages `am.ik.rontolisp.wasi.*`.
  Measured on the split (2026-11-30, 15 programs naming the modules, 42 component / reactor /
  Worker / class compiles): byte-identical but for (1) a table of the program's resources
  holding one `D0;0;` entry per source-path ROOT, 5 bytes more a root (an empty extra root
  reproduces it), so a split adds bytes to every program whose path lists more roots; (2) a
  class output's absolute source paths (`javap -v` with the paths mapped: identical); (3) a
  program reaching `KeyValueStore`: its new names and the line tables the moved files shift.
- **An interface, not `native` methods**: a JDK runs no `native` method a program supplies (JNI
  only); a provider implements an interface on the JDK, the interpreter and the JVM alike.
- **The implementation is the JDK's own SPI**: `META-INF/services/<binary name>` of the source
  tree (measured: JDK 25's source launcher finds one there, unnamed package included), so a
  program runs on the interpreter and the JVM as on the JDK, identity included, nothing
  converted; on WASM a listed provider is not consulted (`wit-provide`'s rule). Rejected:
  `wit-provide` on the interpreter and the JVM as Clojure does (every value converted twice, a
  provider's objects copied where the JDK hands them over, an interface with no provider present
  where the JDK has none); a static lookup in the library (its body would be the JDK's, and the
  front end would have to recognise it).
- **The check** (`JavaWitImports.Checker`) covers the members declared alone, so an interface
  declaring what two drafts of `wasi:keyvalue` share checks against either (`list-keys`' cursor
  is `option<u64>` in draft, `option<string>` in draft2). Of that page's refusals, an `option`
  of `bool`, `list`, flags or `option` is refused because the boundary's none is nil, as is each
  of their values, a tuple in an error arm thrown because no type is written for it.
- **A `result` is `WitResult<T, E>` wherever the WIT has one** (the user's decision, 2026-11-26):
  a sealed interface of `Ok(T value)` / `Err(E error)` in the library, an arm carrying nothing
  `Void` (`null`). Decided: `WitResult`, not `Result`, as the library's names are `Wit*` and a
  program's own `Result` is common; no helper (`map`, `orElseThrow` ...): the records and a
  `switch` cover access, and a helper is surface the library keeps for good while nothing of
  rontolisp needs it. A method's answer takes either spelling, the binding following the
  declaration (`JavaWitImports.thrown`): the `WitResult` of the whole when the declared
  `WitResult`s nest as deep along the ok arms as the WIT's `result`s, else the ok arm with a
  `WitException` -- so `result<result<A, B>, E>` is `WitResult<WitResult<A, B>, E>` or
  `WitResult<A, B>` thrown.
- **The binding** (`JavaWitImports.Writer`): `%raw` for a result's envelope, so wit.lisp is not
  spliced for the arm; `:octets t`, a `byte[]` being already the vector a component lifts
  (measured: no conversion). A nested `result` is the same envelope, `(:ok . v)` /
  `(:error . v)` both ways (the lift always conses; the lowering takes the cons), converted to
  `WitResult` by a converter like a variant's. Measured 2026-11-26: the test's program of a
  `result` in every place printed the JDK's lines as a component composed (`wasm-tools compose`)
  with a Rust provider (wit-bindgen 0.62), by hand: no provider component runs in CI, where the
  `--no-wasi` module under node is the canonical-ABI leg. That program: a component of
  195,146 B, a `--no-wasi` module of 187,829 B; `PageHits.java`'s component, which names no
  `WitResult`, byte-identical before and after.
- **Where the WIT is: a resource of the interface's class** (l75, so a library's WIT can live in
  `src/main/resources`), of a directory or a jar of the source path (a sources jar of
  `--java-source-dep`). Decided: `.` and `..` are resolved in EVERY place, a jar's included,
  unlike a run-time resource there -- the compiler reads the WIT and no loader ever does, so
  there is no JDK answer to match; a climb above a root's top is refused
  (`it names a resource above the top of a root`); not found:
  `no file of the source tree and no root of the source path holds kv/wit/x.wit`. The directive
  names a jar by its absolute path, as it lies in a repository, not beside the program; a
  sources jar merges `src/main/java` and `src/main/resources`, so a WIT in either is the same
  entry. Clojure keeps the file-relative rule (`.kb/clojure-frontend.md`).
- **Measured** (2026-11-22, wasmtime 51.0.0): the boundaries stage a `u32` argument differently
  -- a component's import takes its value (`-1` traps "integer overflow"), a core module's the
  `s32` of its bits (`4294967295` traps "unreachable") --, so the binding masks a `u32` under
  `--component` (and `--no-wasi`, below), not on Preview 1; a `u64` past `Long.MAX_VALUE`
  crosses no wasm-GC boundary (`.todo/169`). `--native`, a Preview 1 module whose runner
  provides no WIT interface, refuses the counter at the WIT line, and a flat interface's program
  exits 1 at its start (`unknown import: calc::add has not been defined`), as a Lisp
  `wit-import`'s does. `examples/wit/keyvalue/PageHits.java` as a component 236,739 B, 249,819 B
  on `new MemoryStore()`: the binding costs less than a map of its own.
- **On a `--no-wasi` module** the directive carries `:canonical t`
  ([wasm-import.md](wasm-import.md), "A WIT interface beyond the flat set"), the binding written
  before the reached set is known. Such an import may suspend: a program reaching one from
  `main` is refused (`PageHits.main(String[]) -> Store$Wit.open(String)`), and every export is
  promising, as the call walk does not follow the servlet container's dispatch to the store.
- **A program's settings: `Config` of `rontolisp-java-wasi-config`** (`am.ik.rontolisp.wasi.config`,
  `wasi:config/store@0.2.0-rc.1`, the WIT and `META-INF/services` in the module's
  `src/main/resources`, so that root goes on the source path). Decided from what
  `System.getenv("X")` gives each target, measured 2026-11-29: the interpreter and the JVM
  the process's variable; Preview 1 and a component only `wasmtime run --env` (null
  without); `--no-wasi` null (the stub environ). So `getenv` has no path to a Worker's
  variables and secrets, nor to a host's own settings store (wasmtime 51
  `-S config -S config-var=K=V`, run and serve); `wasi:config` is that path, and the JDK
  provider `EnvironmentConfig` keeps the environment as the settings where a JDK runs it
  (`getAll` sorted by name, as an environment has no order; wasmtime's `get-all` order is
  its own, not the `config-var` order). Rejected: system properties for the provider (the
  subset answers none but the separators); answering `System.getenv` from the Worker's
  `env` (a process's environment and a host's settings are different things on a
  component; the glue would have to answer a flat import per variable). wasmtime 51 answers
  `0.2.0-rc.1` alone (`0.2.0-draft`: "instance export `get` has the wrong type").
  Pinned by `JavaWitImportTest.aProgramsSettingsAreTheEnvironmentOnTheJdkAndTheHostsOnEveryTarget`
  (a JDK, the interpreter and the JVM in processes given the variables, wasmtime, node).
- **A program's files: `wasi:blobstore@0.2.0-draft` of `rontolisp-java-wasi-blobstore`**
  (`am.ik.rontolisp.wasi.blobstore`: `Blobstore`, `Containers`, `Types`; the value bodies'
  `am.ik.rontolisp.wasi.io.Streams` and `Errors`, `wasi:io@0.2.2`; one WIT package directory,
  `blobstore/wit` with `deps/io`, which the io interfaces name from the top). Decided: the
  draft wasmCloud answers, its bodies `wasi:io` resources a core module carries
  ([wasm-import.md](wasm-import.md), "`wasi:blobstore` over R2"), not
  `wasmcloud:blobstore@0.1.0` (async funcs and `stream<u8>`: a component's alone). The
  annotated interfaces of `container` and `error` are `Containers` and `Errors`: a member
  type may not have its enclosing class's name (JLS 8.1), and the resources are `Container`
  and `Error`. `Streams.inputStream` / `outputStream` (static, plain Java: the checker binds
  the abstract methods alone) are the `java.io` faces: writes in pieces of 4,096
  (`blocking-write-and-flush`'s limit), `closed` the end, `last-operation-failed` an
  `IOException` of its debug string. The JDK provider `FileBlobstore` (both services, one
  class): containers the directories of `BLOBSTORE_DIR` (else `./blobstore`), an object a
  file whose name is the name's UTF-8 percent-encoded but `[A-Za-z0-9_~-]` and a `.` not
  first (so `a` and `a/b` are two files, no name a path); a value read held whole;
  `created-at` the file's modification second (R2's `uploaded` is the last put too); error
  texts wasmCloud's (`object 'x' does not exist`). Rejected: a facade of byte arrays in the
  library (the WIT's own shape is what every host shares; `Streams`' two adapters cover the
  bytes). Measured 2026-11-29: the test program the same on the JDK, the interpreter, the
  JVM, node over the glue and wasmCloud's filesystem store bar an empty object; `Uploads.java`
  as a component 574,906 B / gzip 175,847. Pinned by
  `JavaWitImportTest.aProgramsFilesAreADirectoryOnTheJdkAndTheHostsOnEveryTarget`.
- **`Part.write` of a servlet over blobstore**: `servlet-httpserver-blobstore/`, a
  `PartStore` of the container's ([servlet-httpserver.md](servlet-httpserver.md), "Parts in
  `wasi:blobstore`").
- **A library's interface**: `servlet-httpserver-keyvalue/`, `servlet-httpserver-blobstore/`
  ([servlet-httpserver.md](servlet-httpserver.md), "Sessions in `wasi:keyvalue`"); a host's own,
  no JDK provider: `jdbc-spin-postgres/` ([jdbc-spin-postgres.md](jdbc-spin-postgres.md)).
- **What the host answers in pieces** (2026-11-26, m55). Decided from what the Lisp side binds
  (`.kb/wit.md`): an `async func` is a method that WAITS, as any call -- Java has threads, not
  futures, so the directive carries `:blocking t` (a synchronous lowering) and the binding is a
  sync member's -- unless its method answers the `WitFuture` of its result ("A call started"
  below). A `stream<T>` of values the host answers is `am.ik.rontolisp.wit.WitStream<T>`
  (`read(max)`, `close()`), a `future<T>` `WitFuture<T>` (`get()`, `close()`; a
  `future<result<T, E>>` the ok arm, the error arm a `WitException`; `Void` for no ok value),
  both in `rontolisp-java-wit` with providers' factories (`WitStream.of(Iterator)`,
  `WitFuture.of`, `.failed`). Rejected: `CompletableFuture` (completing it on a component means
  Java code run by the scheduler outside any thread, and a `join` with no thread to wait in)
  and `Iterator` / `java.util.stream.Stream` (no way to ask for so many, no release of the
  readable end). The binding writes a class per type (`S<n>`, `F<n>`) over the built-ins of an
  alias the directive adds (`:aliases (("java-stream-0" "stream<row>") ...)`, the spelling
  `describe` gives); `get()` reads, drops the readable end and keeps its answer, making what
  it throws at each `throw` (made outside one, a `Throwable` gives a loop calling `get()` a
  turn: [jdbc-spin-postgres.md](jdbc-spin-postgres.md), "The streamed path"); nil from the
  read is a dropped future. A stream of resources is a `WitStream<R>` too, its read answering
  one handle (the alias's read takes no count). A `stream<u8>` the host answers is an
  `InputStream` (the binding's `S<n>` extends it, a chunk a read). A read waits as a sync call
  does: every thread of a component waits with it -- the directive carries `:blocking t`
  whenever a read is reached, and its reads then wait in asyncMode too (`.kb/wit.md`,
  `:blocking t`), where a byte or handle read would answer a pending future the binding has no
  way to await outside a resumable method.
- **What the program hands the host** (2026-11-26, m68), decided from what the Lisp side
  binds (`-new`, `-write`, `-drop-writable` of a byte stream and a future; no write of a
  stream of values or handles). A `stream<u8>` parameter is a `Consumer<OutputStream>`: the
  binding makes the pair, hands the readable end in the call, then hands the consumer a `W<n>`
  over the writable end, which the program may keep -- as sockets.lisp keeps `send`'s writer
  -- a write waiting until the host took all of it (a write the host took none of: the reader
  has gone, `IOException`), `close()` the drop. Rejected: an `InputStream` parameter the
  binding copies after the call (`send` is called once, so a request/response exchange could
  not write its second request); a pipe class in `rontolisp-java-wit` (the binding would need
  a public hook into it). An `option<stream<u8>>` parameter is an
  `Optional<Consumer<OutputStream>>`, no pair made for none. Refused at the method: a stream
  of values or handles handed over; a `stream<u8>` handed to an async func that waits (the
  call waits while the host reads what can be written only after it; a started one takes it)
  or held in another type than that option. Measured 2026-11-26: programs using neither byte-identical (`PageHits.java`,
  m55's rows program, `examples/net/echo-client.lisp`, `page-hits.lisp`); a Lisp program
  with `:blocking t` reading bytes in asyncMode 61,796 -> 61,418 B (no scheduler entry).
  Pins: `JavaWitImportTest.aStreamAndAFutureTheHostAnswersAreReadInPieces` (JDK,
  interpreter, JVM, the directive, the refusals: both byte directions and the futures handed
  over through the program's provider), `.everyKindOfValueCrossesWasmtimesOwnInterfaces`
  (the HTTP client: trailers read after a withdrawal, a region reused, a request never sent;
  `tcp-socket.connect`,
  an async func, refused by wasmtime 51 as a blocking call; `listen`'s connections, `send`
  written after the call, `receive` read; `wasi:cli/stdin` read in a thread before its bytes
  arrive), the Spin leg of `ClPostgresE2eTest` (the example reading its notes in pieces),
  `examples.yaml`'s `wit/sockets/Echo.java` (an echo on the interpreter and the JVM over
  `java.net` and as a component under `-S inherit-network=y`, one output; `send` written
  inside its consumer, which the binding calls after the call).
- **A future the program hands the host** (2026-11-27, m89): a `future<T>` parameter is a
  `WitFuture<T>` the program made (`WitFuture.of`, `.failed`, a class of its own), the mapping
  of the one a host answers. Decided from what a program knows between `request.new`,
  `client.send` and `consume-body`: a request's trailers and a body reader's `res` are known
  where they are handed over, and the host reads them within a later call the subset waits
  on (`.kb/wit.md`, "`<alias>-resolve`"). So the binding calls `get()` once BEFORE the call --
  a result's arm by what it answers or throws, the error cast to the mapping's type -- then
  makes the pair and resolves it (`Writer.resolved`): a host reading within that very call
  finds the value, an async func's included, and a `get()` that throws leaves no end. Under a
  JDK, the interpreter and the JVM the provider is handed the object. Rejected: a type the
  program completes later (nothing between those calls needs it while a body cannot be
  written during `client.send`; a class of the program's implementing `WitFuture` leaves the
  way open); `CompletableFuture` (m55's reasons, and a class every binding would carry). One
  the program hands over may be of a `bool`, a list or an option: the nil a dropped writer
  reads as is a reader's ambiguity. Held in another type it is refused, as a stream is.
- **A resource of another interface** (`use`; 2026-11-27, m89): the member interface of the
  `@WitImport` interface standing for the interface defining it, told by the type written
  (`Checker.matches`: its outer class is checked, its id the one `Description.used` names),
  its handle the class THAT interface's binding makes (`Writer.handleClass`,
  `<Home>$Wit.R<n>`). `wasi:http/client`'s `send` needs it. So an import's `resources` holds
  every member interface named after a resource of its WIT, reached by its own methods or
  not (checked, a class written; unreached it is not lowered: the eight outputs below
  byte-identical).
- **A type of another interface** (a record, a variant, an enum, flags; `use`, or nested in
  one): told by its shape's `home` (`Checker.foreign`). The type written decides
  (`Checker.foreignType`): the member type of the `@WitImport` interface standing for
  `home`, or the using interface's own of the definition's name. None written (an error arm
  thrown): the own one if declared, else the unique one of the interfaces standing for
  `home` (`homeTypes`, found by the annotation's `value` before `of`; an interface under
  check skipped, else a check asking for its caller recurses), kept in `Import.types` for
  the binding (`Writer.classOf`). Unlike a resource, two classes for one type may meet in
  one interface: a converter is keyed by the type written (`Converters.memberClass`).
  `Description.used` stays resources only: the scaffold follows it to the interfaces it
  declares, and a value type needs no import of its own (the scaffold: "The skeleton").
  Measured 2026-11-28 (wasmtime 51): the test's HTTP client with `Client`'s copy of `error-code` (39 cases, 3 records) dropped 307,528 ->
  286,946 B (gzip 93,223 -> 89,621); 15 outputs byte-identical (`PageHits`, `page-hits`
  Lisp and Clojure, `Shapes` and the two Lisp shapes programs, `Counters`, the Lisp and
  Clojure counters, the resource app, `Echo.java`, `analyzer.lisp`, both pipeline programs,
  the HTTP client with its copy). Pins: `JavaWitImportTest.everyKindOfValueCrossesWasmtimesOwnInterfaces`
  (`send`'s error arm caught as `Types.ErrorCode.InternalError`),
  `.theDeclarationsAreCheckedAgainstTheWitTheyName` (a written `Types.ErrorCode` accepted, a
  wrong one refused).
- **An HTTP client over `wasi:http@0.3.0`** (measured 2026-11-27, wasmtime 51, against
  `wasmtime serve`): a GET of a Java program 304,488 B / 91,644 gzip; in a thread (asyncMode)
  too. wasmtime reads a request's BODY within `client.send`, so a body written before the
  call waits for ever; one is sent by a started `send` ("A call started"). wasmtime answers
  `other("PATCH")` as `patch`.
- **A call started**: an `async func` whose method answers the `WitFuture` of its result
  (`JavaWitImports.startedForm`; for a result that is a future itself the call's future is
  a `WitFuture` of a `WitFuture`) answers at once. The binding names the directive's two
  halves (`.kb/wit.md`, "`<member>-start`"), both whenever one is reached, and writes a
  `C<n>` per member: `get()` waits once and keeps the answer, the error arm thrown as the
  waiting form throws it; `close()` unread forgets the call, the host going on with it
  (measured: a component ending with a call never waited for exits 0). A stream handed to
  it is written after the start, as after a sync call's return. Refused where the WIT has
  a member `<m>-start` / `<m>-wait`. Decided from measurements (2026-11-28, wasmtime 51,
  an echo backend under `wasmtime serve`, the Lisp tier's async `send` + write): one write
  pending before a sync-lowered `send` is not enough -- a response came with the writable
  end still open only where `content-length` said the body was whole, without it nothing
  came (20 s), and a busy end cannot be dropped, so the end could come only after `send`
  returned. Rejected with it a buffering `OutputStream`: every later wait of every binding
  would have to feed it, and a sync-lowered call feeds nothing. Kept: a write waits for the
  host's read, however many it takes (`.kb/wasi-component.md`), so `flush()` does nothing, `close()`
  ends the body. The scaffold writes an imported async func handed a stream started.
  Sizes: the test's HTTP client 300,526 -> 303,218 B (GET, waiting -> started; gzip
  91,204 -> 91,880), 307,528 B with the POST; Lisp under `:blocking t`, a POST 45,110 B
  against 79,358 B awaited. Byte-identical, 13 outputs: `PageHits` (component, class), the
  Lisp and Clojure `page-hits`, `echo-client.lisp`, `http-hello.lisp`, `Echo.java`, the
  test's sockets, rows, stdin and HTTP programs, a Lisp `send` awaited and one under
  `:blocking t`. Pins: `JavaWitImportTest.everyKindOfValueCrossesWasmtimesOwnInterfaces`
  (a POST the backend echoes, a future closed unread), `.aStreamAndAFutureTheHostAnswersAreReadInPieces`
  (`upload` started on the provider legs, the directive's two halves, the refusal),
  `WitScaffolderTest.aJavaSkeletonLeavesOutWhatTheCheckRefusesWordedAsItWordsIt`.
- **The lookup is the binding** (`JavaLowering.hostLookup`; 2026-11-28): on a host-import target
  `ServiceLoader.load(I.class).findFirst()` then `.orElseThrow()` or `.get()` (no argument, no
  type argument) lowers to `new I$Wit()`. Exact: the binding is the loader's one provider, has no
  field and an empty constructor, and a fresh loader makes a fresh one. It is what lets `--no-gc`
  import (a loader, an `Optional`, a `Supplier` lambda: no scalar value; the binding is
  `NoGcStructures`' "structure nothing reads", its methods never reading `this`); a program's own
  provider in the tree is not made, so the call stays direct. Other spellings (a held `Optional`,
  `orElseThrow(supplier)`, `iterator()`) keep the loader and are refused on `--no-gc` at the
  `LAMBDA`. Measured (wasmtime 51): a `--no-gc --component` `async func` export waiting on
  `wasi:clocks/monotonic-clock@0.3.0` 929 B (`pause(20)` 21.3 ms; the Lisp one 425 B), its GC
  component 86,797 -> 18,019 B; GC components that use it shrink: `PageHits` 233,445 -> 218,364,
  `Echo` 256,140 -> 239,204, `java-calls-rust`'s `App` 172,395 -> 129,017. Byte-identical: the
  counter (GC and `--no-gc` components), `Worker` (`--no-gc`, `--no-wasi`), `Hello`,
  `page-hits.lisp`. A `--no-gc` core module imports as a Preview 1 one (bare names, `--preload`).
  Pins: `JavaWitImportTest.aFlatInterfaceIsACoreModulesImportFromItsHost` (the `--no-gc`
  module, a static field and `.get()`), `.aClassImplementsTheWorldAComponentExports` (the clock
  wait, the program's own provider beside it).
- **An interface of the component's own WASI surface** (`wasi:filesystem`, the base world's
  `wasi:cli` / `wasi:clocks` / `wasi:random`; 2026-11-28): its binding is lowered from the
  import block like any `wit-import` of it (`.kb/wasi-component.md`, "A user import of an
  interface of the fixed surface"), so a program on the host's filesystem may use
  `java.nio.file` beside its `@WitImport` -- one import, one `descriptor` type. A WIT declaring
  a member otherwise than WASI 0.3.0 is refused by the component build, naming the WIT member,
  not the Java line: the template is the backend's, which the front end does not see.
  `examples/wit/filesystem/Notebook.java` (wasmtime 51): 337,148 B, its `java.nio.file` read
  49,565 B of it; the four outputs alike.
- **The user-facing reference is `doc/*/java/wit.md`'s four tables** (each WIT type's Java
  type and where it is declared; each type by direction and position; each output; the
  boundary rules), every cell read off `JavaWitTypes` / `JavaWitImports` / `JavaWitExports`
  and the directives, then a test or a probe. A WIT behavior changed changes its cell.
  Measured 2026-11-27 by probe, not pinned: a `u64` past `Long.MAX_VALUE` that a `--no-wasi`
  host answers traps (`unreachable`, node 24); `null` handed to an import traps on WASM
  (`illegal cast` for a `string`, `unreachable` for a record), and an export answering it
  traps, writing the `NullPointerException` only for a converted answer (a `String` or a
  `byte[]` crosses unconverted); `error-context` is no type of the WIT reader, so an
  interface naming it anywhere is refused whole at the annotation and a world's export at
  its line; an export answering a `char` that is no scalar value is refused by wasmtime 51
  (`converted integer out of range for char`). Pins of the tables' refusals:
  `.aStreamAndAFutureTheHostAnswersAreReadInPieces` (`option<bool>`, a future in a list
  handed over), `.aClassImplementsTheWorldAComponentExports` (`option<bool>` answered),
  `.everyKindOfValueCrossesWasmtimesOwnInterfaces` (a closed resource called, closed twice).
- **Pinned by** `JavaWitImportTest` (a JDK, the interpreter, the JVM, the component, the
  Preview 1 refusal; the WIT's lookup; every kind of value; the checks, the two drafts;
  `aResultIsAWitResultWhereverTheWitHasOne`, a `--no-wasi` module under a JavaScript host) and
  `examples.yaml`'s `wit/keyvalue/PageHits.java`.

## WIT exports (2026-11-24, l85)

**Invariant: a class annotated `@WitExport` stands for a WIT world: each function the world
exports is a static method of it, each interface it exports a static member class of it, checked
against the world on every target; a program whose entry class has no `main` starts at the
`@WitExport` classes of its source tree, and on a component target lowers to a
`rontolisp:wit-export` of each world with `:reactor t` -- no new export path, the world's
exports the component's entry points.** The user's request (2026-11-24): the opposite of
`@WitImport`, and the premise that a program starts at a `main` gone.

- **The shape, decided**: named as `@WitImport` names; static because a component's export is a
  function with no receiver -- the component instance's state is the program's static state, and
  under a JDK a test calls `Counter.vowelCount` as it is. Rejected: a class implementing a Java
  interface for an exported WIT interface (a Java interface the WIT already is, an instance
  nothing else names); a class per interface naming it in `value` (it loses the world, the
  export list a composition checks).
- **The check** (`JavaWitExports.Checker`; the world through `WitExportDirective.describe`, so a
  type the export boundary does not carry is refused at its WIT line in `wit-export`'s words)
  refuses an instance method (no host has an instance); two exports
  of one label are two methods, keyed apart in `:names` (`.kb/wit.md`). Only the program's own
  classes are checked and exported (`Source.partial`).
- Flags and a type of another interface (`use`) cross an export since the directive carries
  them, with nothing added here (measured 2026-11-26, wasmtime 51): flags are the `Set` of a
  member enum `JavaWitTypes` already converts; a used type is a member type of the using scope's
  class under the clause's name, since `describe` answers the scope with its clauses written
  out (`.kb/wit.md`, "A type of another interface"). Pin: `examples/wit/shapes/Shapes.java`
  (`WitOracleE2eTest.aComponentCallsWhatAnotherExportsOverCompoundTypes`).
- **The types are `@WitImport`'s, one mapping for both** (`JavaWitTypes`: `Table` the check,
  `Converters` the generated conversions; the import's `Checker` and `Writer` and the export's
  extend them). Decided: a named type is a member type of the class holding the export -- the
  `@WitExport` class for the world's own, the interface's member class for an exported
  interface's --, as an import's is of its interface; a tuple any record of the components.
  Overloads are told apart by the declared types alone (`fits`), then the one chosen is checked:
  a definition is checked once, so a rejected candidate must not mark it.
- **A compound export goes through generated Java** (`JavaWitExports.wrappers`, a class
  `<Holder>$WitExport` per holder, each method `Object`s in and out, reached in
  `exportEntries`; `JavaBoundary.Export.canonical` is `lower`'s test, `JavaHostBoundary.flat`). A flat export
  beside it keeps the method, or the `%wit` defun. The directive carries `:octets t` (a
  `list<u8>` is the `byte[]`, no conversion) and `:envelope t`: a top-level `result` follows
  the declaration as an import's does (`JavaWitImports.thrown`) -- the `WitResult` converted, or
  the ok arm with `catch (WitException e)` making the error arm, its `error()` cast to the
  mapping's type (another class: a `ClassCastException`, uncaught). Trap: the wrappers are kept
  in world order (a `LinkedHashMap`); an identity map's order reached them differently each run
  and the component's bytes with it.
- **A `u64`**: flat, the `long` as it is, no mask (a negative answer traps at the boundary). The
  mask it had answered a number the wasm-GC integer rounds (`Long.MIN_VALUE + 1` came out as
  9223372036854775808) and a constant `--no-gc` refuses to compile. In a compound ANSWER the
  canonical lowering stores a negative integer's 64 bits, so there a `long` crosses whole; a
  `u64` argument past `Long.MAX_VALUE` traps at the lift either way (`.kb/wit.md`).
- **Where a program starts** (`JavaLowering.exportEntries`): an entry class with no `main`
  starts at the source tree's `@WitExport` classes, found as the index finds classes, so the
  Maven plugin's entry may be any file declaring one. Elsewhere than on a component it is
  refused ("no main method found in Counter: its entry points are the exports of the @WitExport
  class Counter ..."): the interpreter and the JVM have no host to call it, a module no WIT type
  for a world, and `--native` is a module. A program WITH a `main` is a command, its
  `@WitExport` classes exported nowhere: both would need the export path to run the setup
  without `main` (`_start` is both), else the first export call runs `main`. Decided against
  until a program needs it.
- **An `async func`** is a static method answering its value, decided from what the Lisp side
  lowers: `wit-export` lifts the same `defun` with `:async t` (`ComponentWriter`'s async
  function type, the one byte that differs: 73,214 B either way for a `Thread.sleep` world),
  so the call's task may block where the method does. Not a `WitFuture<T>` result: the WIT's
  result is `T`, a `future<T>` another signature. Measured 2026-11-26, wasmtime 51:
  `Thread.sleep(20)` in an async export answers, in a sync one traps (`cannot block a
  synchronous task before returning`); `--component --no-wasi` lifts it async too, where a
  sleep is a bare trap, sync or async. jco 1.42.0 calls an async export of a `--no-wasi`
  component (and of a Lisp WASI component); it translates no Java WASI component at all,
  async or not ("exceptions proposal not enabled": EH mode). `--no-gc --component` lifts it
  async too, waiting where it reaches an `async func` `@WitImport` (`.kb/no-gc-scalar-wasm.md`, "An `async
  func`"). A sleeping export imports `wasi:cli/exit`:
  `Thread.currentThread()` makes a `Thread`, whose id counter is `synchronized`, and the wasm
  monitor entry reaches `%java-unforeseen`. A compound type crosses it as any export's (the
  wrapper class's method, `.kb/wit.md`, "An `async func`"): `examples/wit/shapes/Shapes.java`
  with three functions made async (a list, a record and a `result` answered) answers the same
  on `--component` and `--component --no-wasi`, 174,323 -> 174,491 B (56 B an export, the mark
  it holds: `.kb/wasi-component.md`).
- **The lowering**: a flat export's `u8`, `u16` or `u32` crosses through a `defun`
  `<function>%wit` converting it; a `u64` past `Long.MAX_VALUE` traps (`.kb/wit.md`). An EAGER class is initialized in the
  top level, which the reactor runs in the first export call, a LAZY one at the top of its
  static methods, as no entry form initializes the class such a program starts at
  ("java.util.logging", "The host's log").
- **Uncaught** (`JavaLowering.reportingExports`): the top level is `(%reporting-uncaught
  #'line nil init..)`, so an export call, and the initialization its first call runs, write
  the line a command writes (`Exception in thread "main" ...`) and trap; `after` is nil, a
  host call ending as a trap. Not on a reactor (`JavaBoundary.reportsUncaught`): a
  `--component --no-wasi` component imports nothing, its standard error a sink (the counter
  7,202 -> 6,748 B without the report, 2026-11-26), and `--no-gc` has no condition to write a
  line from. It is what a command pays, on wasm-GC EH mode: measured
  2026-11-25, `examples/java/rust-calls-java`'s counter 7,853 -> 15,056 B, gzip 4,006 -> 6,961
  (EH mode and the `%warn` +4.1 KB, `%java-uncaught-line` and the host-report readers +3.1 KB), a counter
  that throws 3,898 -> 43,738 B, the same code as a command 49,226 B. The `--no-wasi`
  reactor of public static methods keeps its silent trap: its standard error is a sink.
- **Measured** (2026-11-25): `examples/java/rust-calls-java`'s counter 7,853 B before the report
  above (8,164 while it
  imported `wasi:cli/exit`, which no export calls: 291 B, not the 1 KB first estimated), the
  Lisp one of `examples/wit/rust-calls-lisp` 3,879 B over `(find c "aeiouAEIOU")`.
- **Measured** (2026-11-26, wasmtime 51): `examples/wit/shapes/Shapes.java` 102,959 B / 37,528
  gzip against the Lisp file's 69,764 / 26,645 (`ArrayList`, `Optional`, the string `+`, the
  uncaught report); a world of one `flip(point) -> point` 15,739 B against the counter's 15,076.
  Its `--emit-wit` is the Lisp component's, byte for byte, and `app.lisp` composed with it
  prints the same lines; 1,500,000 composed calls (five exports of records, lists, an option, a
  thrown error arm) under `-W max-memory-size=50331648`, no growth. Byte-identical before and
  after, 12 outputs: the counter (GC, `--no-gc`, `--no-wasi` components), `JavaWitImportTest`'s
  `Kinds`, `PageHits` (component and class), the Lisp shapes pair and counter, the Clojure
  greeter, the Worker.
- **A resource of an exported interface**: a static member class of the
  interface's class named after it -- the constructor the WIT constructor, an instance
  method a method (the receiver the object `self` stands for), a static method a static
  function, a declared or inherited instance `close()` the destructor, optional; a handle is
  the object, cast where it arrives, `null` answered an NPE. Decided as the mirror of
  `@WitImport`'s member interface: `new`, a receiver and `AutoCloseable` are what Java has for
  the WIT's constructor, `self` and release. The wrappers stay `<Holder>$WitExport`'s, grouped
  by the interface's class (`Bound.holder`; the method is the resource class's), named by the
  member (`counterAdd`), `counterDrop(Object)` calling `close()`. A handle of another exported
  interface's resource (`use`) is that interface's class; of one the component imports, the
  member interface of a `@WitImport` interface standing for its `home`, told by the type
  written (`Types.matches`, as the import's `Checker.matches`), an object of its binding.
- **A handle lent to an export is closed when the call ends** (`JavaWitImports.lend`): the
  binding's `R<n>` of a resource an export lends gets `boolean[] lent`, the call's flag the
  in-converter hands it (`Converters.lends`, a converter taking the flag) and the wrapper
  clears in a `finally`; `live()` then throws, and `close()` releases nothing (the export
  releases the loan). Registered in `wrappers()` before any binding is written, so no other
  binding's text moves. Measured 2026-11-28 (wasmtime 51) without it: an object kept from one
  call read ANOTHER counter in the next (the handle index reused), and a lent object's
  `close()` trapped the call's end (`unknown handle index 1`, dropped twice). One handed on as
  owned traps in wasmtime, unchecked (`cannot lift own resource from a borrow`).
- `--no-gc --component` refuses a resource where the scalar backend reads the object
  (`reads a structure`, at the generated wrapper): the front end knows no `--no-gc`, both it
  and `--component --no-wasi` being reactor components.
- The skeleton writes the class (the constructor and methods throwing, an empty `close()`)
  and imports each interface whose resource an export takes (`JavaWitScaffold.importedHomes`).
  A Java source tree exports every `@WitExport` class it holds, so two worlds' classes are two
  directories (`WitOracleE2eTest.beside`).
- Measured 2026-11-28 (raw / gzip): `examples/wit/resource/Counters.java` 78,754 / 29,077 B
  (`--no-wasi` 72,795 / 26,791) against `counters.lisp`'s 58,921 / 21,971; the Java reporter
  58,852 / 23,636 against `reporter.lisp`'s 11,570 / 5,656 (the uncaught report, the binding).
  Byte-identical before and after, 18 outputs (the Java counter on three shapes, `Shapes` on
  two, `PageHits` component and class, `Echo`, `Worker`, the Clojure greeter and page-hits,
  the Lisp counters, reporter, app, shapes and page-hits) and four Java skeletons.
- **Pinned by** `JavaWitImportTest.aClassImplementsTheWorldAComponentExports` (each scalar kind,
  an interface, static state, an `async func` that sleeps, each refusal, no `wasi:cli/exit`; JDK,
  interpreter, JVM, component, the `--no-gc` component and its bare trap; a world of every
  compound kind, an `async func` of them that sleeps, both spellings of a `result`, its
  refusals; a resource's class and its refusals, a mistyped imported handle, a resource on
  `--no-gc`) and `examples.yaml`'s
  `java/rust-calls-java`, `wit/shapes/Shapes.java` (`totalArea`: an `async func` that
  sleeps and answers a `WitResult`, `app.lisp` binding it with `:blocking t`; the component
  174,323 -> 194,659 B with it, measured 2026-11-27, the Lisp one 71,410 -> 72,532) and
  `wit/resource/Counters.java`,
  `WitOracleE2eTest.aComponentCallsWhatAnotherExportsOverCompoundTypes` (the Lisp command
  composed with the Java component; the reporter and the relay, lent handles closed with
  their call), `WitScaffolderTest.aJavaSkeletonPassesTheCheckAndCompilesToTheWorld` (the
  counters and reporter worlds); by hand, the example's `CounterTest` under
  `rontolisp test`, `MavenBuildE2eTest` with no `<mainClass>`.

### The skeleton (`--scaffold-wit`)

`-o X.java` or `--source-language java` writes the `@WitExport` class of a world
(`java/JavaWitScaffold`, reached through `eval/JavaHostBoundary.scaffold`; `cli` names no
`java` class). **One source of truth**: the world is `JavaBoundary.outlineWorld`
(`WitExportDirective.outline`), the text `JavaWitTypes.javaText` over a `Spelling` naming the
types it is about to declare, the refusals `JavaWitTypes.refusal` and
`JavaWitImports.handedRefusal`, the definitions walked as `Table.definition` walks them -- so a
function the check refuses is left out with the check's message (pinned by writing it back in
and compiling: the error ends with that message).

- Decided: a `result` is a `WitResult` (the mapping's first spelling); a tuple a record named
  after its place (`BoundsResult`), an alias's after the alias (`Ipv4Address`), components
  `v0`...; an import a `@WitImport` MEMBER interface of the class, so one file compiles
  unchanged (measured 2026-11-28: the keyvalue skeleton filled by hand answered `1` under
  `wasmtime run -S keyvalue=y --invoke`, the nested binding as a top-level one's), with each
  interface whose resource an import takes with `use`, transitively; a resource of the
  interface always declared, as the check covers it unreached. A value type an import takes
  with `use` is declared once, in the scope standing for its `home` (`Scope.home`, written
  `Types.ErrorCode` from the using one), and its refusal named there as the check names it.
  Decided: a value type alone pulls no interface in (the whole interface's members for one
  type the check accepts as a copy), so where `home` is not declared the using interface
  keeps its copy. The declarations are made for every scope before any is written
  (`Scope.declare`, to a fixpoint): one scope's declaration may reach another's type.
  Measured 2026-11-29: a world importing `wasi:http/client@0.3.0` (the bundled `http.wit`)
  29,031 -> 29,551 B, the copy gone from `Client` and `Types.ErrorCode` written with the
  WIT's docs, which the copy lacked (they are keyed by the defining interface); compiles to
  a component unchanged. Seven skeletons byte-identical (shapes, page-hits, echo, the
  counters, reporter and client worlds, a world importing `wasi:filesystem/preopens`).
- Traps: a variant case shadows a type of its name inside the sealed interface, so its
  payload names such a type in full (`Shapes.Geometry.Point`); a library class is named simply
  only where no declared type has its simple name (a WIT `set` record keeps `java.util.Set`).
- A world's inline function import refuses the whole world in `wit-export`'s walk, so it is a
  refusal of the skeleton too, not an interface; a WIT above the Java file's directory is
  warned of (`Class.getResource` names none).
- Pins: `WitScaffolderTest.aJavaSkeletonPassesTheCheckAndCompilesToTheWorld` (shapes, and
  keyvalue, sockets and counters given a world importing them: compiled with `--emit-wit`, its
  exports the world's; no type declared twice; `tally` taking registry's `reading`, declared in
  `Registry`, and an undeclared interface's `span`, its own),
  `.aJavaSkeletonCarriesTheMappingTheDocsAndTheSignatures`,
  `.aJavaSkeletonLeavesOutWhatTheCheckRefusesWordedAsItWordsIt`.

## A reactor of public static methods (2026-11-24, l94)

**Invariant: a program with no `main` and no `@WitExport` class, compiled to a core module with
no WASI (`--no-wasi`), exports each public static method its entry class declares as a
`rontolisp:wasm-export` named as the method -- no new export path, a Lisp reactor's glue and
host calls it; every other target refuses it.** The user's request (2026-11-24): a Java program
with no `main` usable from a browser page or a Cloudflare Worker, with nothing of `@WitExport`.

- **The shape, decided**: the public static methods the entry class DECLARES, named as written
  (`:as "vowelCount"`, the JavaScript property), not `wasm-export`'s lowercased symbol; on a JDK
  the class is an ordinary library a test calls. Rejected: an annotation marking the exports (a
  dependency on `rontolisp-java-wit` for what `public static` already says); every static method
  (a helper would need a modifier it does not want).
- **Types** (`JavaReactorExports.boundary`): the Java values as they are, nothing converted;
  refused at the method: `float` (no f32 boundary), `char` (a CHARACTER no integer boundary
  carries unconverted), arrays and objects, a second method of one name ("a module exports a
  name once"). A `null` `String` result traps (`illegal cast`), an uncaught exception traps
  unreported (`unreachable`), as a Lisp reactor's condition does.
- **Where it is decided** (`JavaLowering.exportEntries`): a program WITH `@WitExport` classes
  keeps "WIT exports"' rules on every target (its `--no-wasi` refusal says `--component`). A
  component with neither stays refused: its exports are a WIT world, which `@WitExport`
  declares, and two ways to state them were not wanted. Its IR: `--dump-ir --no-wasi`
  (`ir-dump.md`).
- **Initialization**: `_initialize`, which `--emit-js-glue`'s `instantiate` calls, runs the
  eager classes' static initializers once, as a Lisp `--no-wasi` reactor's does: the core
  reactor's ABI, shared by the Lisp glue and the WASI reactor convention, not the component's
  init-once flag. A lazy entry class is initialized at the top of its static methods: a reactor
  has no entry form to do it, and a `static final Logger` would read `null` in every export
  ("java.util.logging", "The host's log").
- **`--no-gc`**: the scalar subset of the same reactor ("A reactor on `--no-gc`" below).
- **A quit is refused only where an export reaches it** (`uiop:quit needs a host exit call`,
  after `LibraryDefunPruner`): `java.lisp`, spliced whole for any `%java-` reference, holds
  `System.exit`'s and the threads' exits, so refusing a mere reference fails every Java reactor
  that can throw (`Integer.parseInt`).
- **Measured** (2026-11-24): `examples/cloudflare-workers/hello-java`'s `Worker` 3,956 B at the
  default `--optimize`, 5,000 B at `=size` (`.kb/wasm-int-fusion.md`); the same three functions
  in Lisp with `princ-to-string` 11,597 / 9,014 B (the printer; Java's `%decimal-piece` is not).
- **Pinned by** `JavaReactorTest` (JDK, interpreter and JVM against the module under node:
  types, static state, an exception path, refusals), `JavaLoweringTest`'s refusal row,
  `examples.yaml`'s `cloudflare-workers/hello-java/Worker.java`; by hand, `WorkerTest.java`
  under `rontolisp test` on the four targets.

## A reactor on `--no-gc` (2026-11-25, l97)

**Invariant: a reactor of public static methods compiles `--no-gc` to the scalar backend's plain
module wherever every value it holds is one that backend has -- a primitive, a `String`, a
`double[]`, a structure nothing reads -- and is refused by name, at the Java position, where it
leaves that subset. The lowering is the `--no-wasi` one, unchanged; what Java needed the backend
learnt as Lisp (`.kb/no-gc-scalar-wasm.md`: "The top level", "A structure nothing reads; an error
is a trap", "Exact mode"), so no backend learns a Java name.**
- **What the premise listed, each measured, then made**: `%mask-signed-field`, which every
  integral operation is (a `long`'s `/` and `>>>` two shapes of it); the top level (a class's
  `defstruct`, which nothing reads; the statics' `defvar`s, wasm globals; an eager class's
  initializers, the start function); `java.lisp`'s exception path (a `throw` makes a structure
  nothing reads and signals it -- a trap, as the `--no-wasi` reactor's uncaught exception is);
  the `+` of a `String` (`%string-concat`, `%decimal-piece`, a `char`'s `string`: made; a
  double's text: refused, below).
- **Sizes** (2026-11-25, default `--optimize`, raw / gzip -9): `examples/cloudflare-workers/
  hello-java`'s `Worker` 1,103 / 699 B against 3,956 / 2,089 on `--no-wasi` (`../hello`'s Lisp is
  465 B); `JavaReactorTest`'s `Tally` 3,770 / 1,956 against 11,102 / 5,297; a 44-method probe of
  the subset 13,552 against 28,328 (`Math.pow`/`sin` pull the fdlibm runtime into both).
- **Exact** (the module's `Builder.exact`, set for a lowered program): the run time's index or
  nil is nil apart from 0 (`.kb/no-gc-scalar-wasm.md`, "Exact mode", with the sizes), so
  `substring` (both), `compareTo`, `indexOf` and `lastIndexOf` of a `String` and of a `char`,
  `contains`, `Integer.parseInt`, `Long.parseLong`, `Character.digit` and a `double` in a `+`
  answer as a JDK; a test of a float is refused, an index outside a `double[]` traps, a null
  `String` result traps. A `float` computes (`%single-float`: demote and promote, as on wasm-GC);
  its text refuses (`rational` in `%java-float-string`).
- **`%java-unicode-digit`'s zeros are a string** (2026-11-26), read with `char`: a quoted list is
  conses, which `--no-gc` has none of ("`Character.digit`" below, with what it measured).
- **Outside the subset, refused where the backend meets it**: a read of an object (`reads a
  structure (Point)`), an array of another element type, a lambda, a box (its null test), a
  `StringBuilder`, `try` (`handler-case`), a lazy class (its `<clinit>` catches to wrap in an
  `ExceptionInInitializerError`), `toUpperCase`, a static `String` assigned during a call (the
  call's memory is given back when it ends). At the innermost form the lowering locates, or
  with the chain of methods that reached a library's function.
- **A command is refused** (`exports nothing`): a `main` makes one, and the scalar module is a
  reactor (`.todo/111`).
- **A `@WitImport` of scalar types** is imported, its lookup the binding ("WIT imports", "The
  lookup is the binding").
- **`--component`: a `@WitExport` world** ("WIT exports"), the lowering the GC component's but
  for the report (`JavaBoundary.reportsUncaught`, false on every reactor): the initialization
  is the top level as is, the start function's, and an uncaught exception the bare trap.
  Measured 2026-11-26: `rust-calls-java`'s counter as written 2,345 / 1,282 B gzip against
  15,076 / 6,984 as a wasm-GC component, its `indexOf(char)` a `position` ("Exact" above);
  with the `indexOf` written as `==`s 2,040 / 1,075 against 12,988 / 5,913;
  `JavaWitImportTest`'s `Kinds` with its `StringBuilder` a `String`, 2,226 B.
- **Pinned by** `JavaReactorTest.aReactorOfScalarValuesCompilesWithNoGcAndWhatLeavesTheSubsetIsRefusedByName`
  (a JDK against the module under node, no glue; the traps; the refusals),
  `RontoLispCliStreamsTest.aJavaFileRunsCompilesAndIsRefusedWhereItCannot` (a command).

## The tools (2026-11-17, j74)

`rontolisp test` runs a `.java` file's tests ("Tests of a program" below); `rontolisp format`
refuses a `.java` and a `.star` named explicitly (re-indenting is no whitespace-only change
there). The Maven plugin's `compile` goal compiles `.lisp` only: a `.java` file of a Maven
project is javac's, and a subset program compiled to a class of the same name would collide with
it. Its `wasm` goal compiles `src/main/java`'s program to a `.wasm`, which collides with nothing
(`jvm-export.md`, "The plugin's `wasm` goal"); with no main class, the classes `@WitExport`
marks ("WIT exports" above).

## Tests of a program (2026-11-24, l81; JUnit Jupiter from the program's dependency: l93)

**Invariant: `rontolisp test FILE.java` runs the test sources javac and surefire compile and
run, unchanged, on the program rontolisp makes: the tests are FOUND WHILE THE FILE IS
COMPILED and called by generated Java source; JUnit Jupiter is the program's own dependency
compiled from its sources, AssertJ a part the library has under its names; the report is one
shape on five legs; the exit status is the verdict (0; 1 where a test failed or none ran; 2
for a wrong command line). What a run does not run, and what the library's part lacks, is
refused by name where the file is compiled, never skipped.** The user's reason
(2026-11-24): a JDK's green run is no proof of the compiled program, which differs from the
JDK in the front end's semantics, the library and the host.

- **Measured first: what the tree's own suites use** (10 test classes, 2026-11-24): `@Test`
  25, `@ParameterizedTest` 19, `@TempDir` 5, no assertion of JUnit's; AssertJ's `assertThat`
  499, `assertThatThrownBy` 60, `isEqualTo` 306 .. 29 checks at 7 or fewer.
- **Not compiled: the JUnit Platform**: its discovery scans a class path for class files,
  which a compiled program has none of, and a `ServiceLoader` engine calling tests by
  `Method.invoke` would carry the tables of every test class. The front end finds the tests
  as it finds an annotation index's classes ("Annotations read where the program runs").
- **AssertJ answers from the library's part: measured and decided** (2026-11-25, l86; 3.27.7's
  sources jar, 792 files, 163,194 lines). AssertJ's sources
  compile (renamed `org.assertjx`, the measurement's copy only, so that the library's part does
  not answer) and run l81's ten assertions (`probes/Probe2.java` of its artefacts) with the
  JDK's bytes on the four legs. Of the 22 classes of a JDK they import and the library lacked,
  they need `AtomicMarkableReference` and `AtomicStampedReference` (a class literal of each is
  evaluated in the representation of every value), which the library now has; 12 statements
  naming the others (`java.text`'s dates, `java.lang.management`) or Byte Buddy's `Assumptions`
  are warnings and never run. With Byte Buddy on the path (assertj-core's
  `compile` dependency, which `--java-source-dep` brings) the same output: `Assumptions`, whose
  initialization makes a `ByteBuddy`, is lazy and never initialized, as a JDK never loads it.
  Against the library's part, the same ten: JVM class 2,851,896 B / 396,156, Preview 1
  3,732,811 / 269,877 (13.8x), component 3,739,326 / 272,135, a leg's compile 35-46 s / 6.4-7.7
  s, the interpreter 14.1 s / 2.3 s. Of the IR (3,965 forms, 2.31 MB of text / 442 forms, 144
  KB), the class objects' generic types and members (`%class-generic`, `%class-members`: 0.69
  MB, reflection over everything a representation may print) and AssertJ's methods. Of
  l81's 202 failing checks (`probes/Messages.java`), the sources jar answers 102 as AssertJ does
  under a JDK, class and text, where the library's part answers 187: 63 the same text in
  `java.lang.AssertionError` where the JDK run (opentest4j on its class path) throws
  `org.opentest4j.AssertionFailedError`, 8 `NoSuchMethodError` (`Thread.getStackTrace()` in the
  text of a group's check), 29 another text (a stack trace's frames, the opentest4j classes).
  **Decided**: the library's part answers `org.assertj` in a run of tests and a project's
  AssertJ on the source path is not read for it (`JavaClasses.isPlatform`): 14x the module
  and 5x the compile for ten checks, and fewer messages AssertJ's own.
- **A project's own AssertJ, as its choice: measured** (AssertJ 3.27.7, JUnit 6.0.3, JDK 25,
  2026-11-29; pinned by the `tests:` case
  `a-project-s-own-assertj-from-its-sources-jar-says-what-it-says-under-a-jdk`, four backends
  against the oracle; probes: `.todo/artefacts/m43-project-assertj-from-its-sources-jar/`).
  `rontolisp test --assertj-from-source-path` / the plugin's `assertjFromSourcePath`
  (`SourceStandards.javaOwnAssertj`, `JavaFiles.ownAssertj`): `JavaClasses.isPlatform` leaves
  `org.assertj.core.` AND `org.opentest4j.` to the source path and the library's resources of
  both are not read -- opentest4j too, since AssertJ reflects on its classes and a class of
  the library's part keeps no members for reflection (`declaredMethods` answers none of a
  library-origin class). Not "AssertJ on the source path": the plugin puts every test
  dependency's sources jar there. A case naming `org.assertj:assertj-core` in
  `dependencies:` runs so (`Standalone.ownAssertj`).
  - **What decides a failure's class, asked of AssertJ under a JDK** (`probes/jdk/`: a
    loader printing what `Class.forName` asks, AssertJ's public `ConstructorInvoker` and
    `AssertionErrorCreator` given a logging invoker and a watched `MultipleFailuresError`):
    AssertJ finds `org.opentest4j.AssertionFailedError`, `org.opentest4j.MultipleFailuresError`
    and its own `AssertJMultipleFailuresError` by name, makes them by reflection and calls
    `getFailures` by reflection; a group's line under each failure comes from the failure's
    `getStackTrace()`, made again through `AssertionError(String, Throwable)` by reflection
    (also `org.junit.ComparisonFailure`, absent here as on JUnit 5's class path). So where
    the program's AssertJ is its own the front end declares those three classes' public
    constructors and methods and that constructor as reachability metadata
    (`JavaClasses.ASSERTJ_BY_NAME`), and in a run `getStackTrace()` answers the mark's frame.
    Before, every failure was `java.lang.AssertionError` and a group
    `MultipleAssertionsError` (AssertJ's words without opentest4j); after, the oracle's
    class and text for every check the case holds, five legs byte-identical.
  - **Sizes and times** (`sizes.txt`; ten passing checks, cold CLI): part / own: wasm
    328,813 / 3,038,294 B (9.2x), component 331,263 / 3,045,664, class 495,345 /
    3,108,216; compile 7.9 / 43.0 s (wasm), 6.8 / 39.2 (class); the interpreter 3.2 / 26.3
    s. IR 264,751 / 2,780,497 B, of it `%class-generic` 453,792 and `%class-members` 296,618.
    `examples/java/shop`, `UrlCodecTest`, `SqlTest` byte-identical.
  - **What made the tables whole** (2026-11-29; the IR's callers and the calls looking a
    member up by types, `.todo/artefacts/n30-class-objects-a-representation-describes/`):
    `%class-generic` is asked by `Method.toGenericString()` of
    `StandardRepresentation.toStringOf(Object)`, which can be handed only methods of no
    parameter (AssertJ finds its methods by a name alone) and asks no class's own;
    `%class-members` by `getConstructor(types..)` alone (`ConstructorInvoker` on
    `Class.forName`'s class, `Throwables` on an error's `getClass()`), which made all four
    kinds. Made of what can be asked ("Reflection in full", "Generic types, records and the
    annotations of members"): wasm 3,038,294 -> 1,767,340 B, component 3,045,664 ->
    1,774,785, class 3,108,241 -> 2,698,791; compile 41.8 -> 35.7 s (wasm), 41.0 -> 34.3
    (class), the interpreter 22.7 / 22.8 s; IR 2,768,509 -> 2,139,719, `%class-generic`
    107,318, `%class-members` 87,533 (the constructors). The `tests:` case 3,149,928 ->
    1,831,884 B of wasm, every leg's output the same. **Not made**: the constructors' table
    only for the classes those two receivers can be (a hack keeping forName's and a
    `Throwable`'s): -36,017 B (2%), for a flow of a local holding `forName`'s result.
  - **Differences kept**: a trace a message prints (`hasMessage` of a thrown exception:
    `Throwable that failed the check:`) has no frame -- the JDK's has JUnit's; soft
    assertions: `new SoftAssertions()` throws `ExceptionInInitializerError` where it runs
    (Byte Buddy's class file version of the running VM: `Java version property is not set`,
    `System.getProperty` answering `null`; 2026-12-01), and Byte Buddy could not make a class
    where the program runs anyway (it was refused at compile time until the inference read a
    bound on the type called on, 2026-11-29); a `Date` written reaches
    `java.text.SimpleDateFormat` (`.todo/k87`). `JavaTests`' code for the soft extension and
    `JavaLowering.softCheck` are written for the library's part (the extension with the
    program's own AssertJ: not measured).
- **Where the API is.** JUnit Jupiter (l93; the user's decision on the licences:
  [java-frontend-provenance.md](java-frontend-provenance.md), "A test API under its own
  names") is read from the source path as any library ("A library from the source path"):
  `--java-source-dep org.junit.jupiter:junit-jupiter-params:V` brings `junit-jupiter-params`,
  `-api`, `junit-platform-commons`, `apiguardian-api`, `opentest4j`, `jspecify`, of which a
  run reads the first four. AssertJ and opentest4j are the library's, found before any
  source path as a JDK's packages are (`JavaClasses.isPlatform`; the source path's under
  `--assertj-from-source-path`, below): a class of them it
  lacks is refused by name, and JUnit's own code throws the library's
  `AssertionFailedError`. A JUnit Jupiter class whose artifact no root has is `the class
  org.junit.jupiter.api.Test is not on the source path: JUnit Jupiter is a dependency of the
  program, compiled from its sources (--java-source-dep
  org.junit.jupiter:junit-jupiter-params:VERSION)` (`JavaClasses.junitMissing`), one the
  artifact lacks `cannot find symbol`.
- **JUnit Jupiter's sources compile: measured** (given to the front end, not read). With 6.0.3 the corpus case
  and the tree's four suites print on four backends the same bytes as with l81's part of
  JUnit, the corpus case also with 5.10.5, 5.11.4, 5.14.4, 6.1.3 (interpreter; 5.8.2 has
  two messages of its own). Called alone, of 6.0.3's 312 public static methods of
  `Assertions`, `Assumptions`, `Arguments`, `Named`, `assertTimeoutPreemptively`
  (`Thread.getStackTrace()`, measured before the library had it) refused; the `assume*` and `abort` throw the library's
  `TestAbortedException`, a skip ("Skips, `@TempDir`" below). Against l81's part: the corpus case +17% on
  wasm, +24% as a class, a suite calling no assertion of JUnit's the same bytes, the jar 21
  files (26,468 B of source) lighter.
- **What a run does not run is refused** (`JavaTests.check`): with JUnit's own annotation
  types there, it would compile and be skipped (measured: a `@TempDir` field stayed `null`,
  a `@RepeatedTest` never ran, green). Refused where written, in every file whose classes
  run: an annotation of a package under `org.junit.` that `JavaTests.RAN` does not hold
  (JUnit 4's included), an element of one it holds that the run does not read, an
  `@ExtendWith` on an annotation type (JUnit would find it on a field or a parameter too), a
  parameterized test's parameter of JUnit's type (`ArgumentsAccessor`, `Named`), which JUnit
  makes, an `ArgumentsProvider` or `TempDirFactory` the run cannot `new` (`JavaTests.made`:
  abstract, inner, no constructor of no parameter), an `AnnotationConsumer` whose annotation
  type is not named, a `@Timeout` whose `threadMode` is
  `SEPARATE_THREAD`, a `RepetitionInfo` given around a test that
  is not repeated (JUnit: a `ParameterResolutionException` of that test), a text a
  `@ValueSource(strings)` or `@CsvSource` gives a `Class` parameter (JUnit's `Class.forName`
  of a computed name, which finds a class only through reachability metadata here).
- **JUnit's rules for a source written twice and a `Named` argument**
  (`doc/en/java/testing.md`), pinned by `p.FifthTest` of the corpus case: measured,
  `@CsvSource("a") @ValueSource("b") @CsvSource("c")` runs a, c, b (javac's container;
  `@Repeatable` since 5.11); a `Named` argument is its payload (`TestSources.object`), which
  a `Named` parameter would get and JUnit fails to convert.
- **The surface** (`cli/TestCommand.java`, `JvmSourceCompiler.javaTests`): the target is the
  file itself (`SourceStandards.javaTests`), so positions and the source tree are the
  file's; `-o` compiles the run with every compile flag. **A directory is the `.java` files
  below it** in path order (`TestCommand.javaFiles`, no `package-info`/`module-info`), every
  one handed to the front end: no text prefilter, since a class with no test annotation of
  its own inherits tests, and a file with none runs nothing.
  **Several files of one tree are one run**, a further file found below the first file's
  tree at the path its package and class spell (`JavaClasses.treeFile`) and run in the
  order given, one not of the tree or with no class of its path's name refused at the first
  file's start. Pinned by the `tests:` case of `java-spec.yaml` with `q/OtherTest.java` in
  `files:`. Measured 2026-11-24 on `SqlTest`, `ScramTest`, `TargetTest`: one program 3.9 s
  on the interpreter against 8.3 s for three runs, its compile 7.5 / 8.9 / 8.9 s (JVM / P1
  / component) against 17.1 / 20.4 / 21.6 s, JUnit's sources and the library being most of
  a compile.
- **The generated Java** (`JavaTests`): a static import of each test class, as a
  `@CsvSource` element may name its constant; a source annotation an INSTANCE
  (`annotationValue`) handed to `rontolisp.internal.TestSources`, which is Java,
  `@MethodSource` and `@EnumSource` read where the file is compiled; an argument converted
  by its parameter's STATIC type, so no class object is made. Generated source reaches what
  its class reaches (`JavaClasses.isGenerated`): a private constant in an annotation of its
  own class is legal Java, and the holder is another class.
- **The report** (`rontolisp.internal.TestRun`): surefire's lines without the times, so five
  legs print the same bytes
  (`Tests run: n, Failures: f, Errors: e, Skipped: s[ <<< FAILURE!] -- in C`;
  `doc/en/java/testing.md`); a throwing `@BeforeAll` / `@AfterAll` is one error of the
  class, a disabled class one skipped test. Of a problem's trace, one line ("A failure's
  frame" below).
- **Pinned against the frameworks themselves** (`testsupport/JavaTestOracle`,
  `JavaSpecE2eTest`'s `tests:` cases): the JDK leg compiles the file with javac against
  JUnit Jupiter 6 and AssertJ 3.27 and runs it on the JUnit Platform with a listener
  printing the runner's shape, so one `stdout:` holds both (the corpus case: 36 tests, 38
  failure messages and their classes); the other legs read JUnit's sources of the JDK
  leg's version (`JavaSpecE2eTest.junitSources`; skipped where they cannot be had). JUnit
  orders a class's tests its own way, ours is the order declared: the oracle sorts a class's
  problems, the case declares its failing tests in the order of their names. Of 202 failing
  checks probed (`probes/Messages.java` of the artefacts), 187 answer AssertJ's class and
  text; the rest carry stack frames, a JDK's class name or an identity number.
- **The tree's suites that run** (`JavaSpecE2eTest#theSuitesOfTheTreesModulesRunUnchanged`,
  four backends): `SqlTest`, `ScramTest`, `TargetTest` of `jdbc-postgresql` and
  `UrlCodecTest` of `servlet-httpserver` (65 runs), green as they are, none failing under
  rontolisp only; `KeyValueSessionStoreTest` of `servlet-httpserver-keyvalue` (2 runs) on
  the interpreter and the JVM, its source path its module's and `rontolisp-java-wasi-keyvalue`'s
  `src/main/java` AND `src/main/resources` (the `@WitImport`'s WIT), `servlet-httpserver`'s and
  `rontolisp-java-wit`'s, with `--java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0`.
  Its wasm legs cannot run (2026-11-27): Preview 1 refuses `open`'s `result` at the WIT
  boundary at compile time, and `wasmtime run` 51.0.0 links no `wasi:keyvalue/store` for
  the component. **The five others stop at the library or the host, not the runner**
  (measured 2026-11-26): `ServletHttpServerTest` at `java.lang.Process` (`ss` for the accept
  backlog), then `URLClassLoader` and TLS (`SSLContext`, `KeyStore`); `ServletContainerTest`
  and `DiscoveryTest` at Tomcat's and Jetty's classes (`Container.java`) and `javax.tools`;
  `PostgresDriverTest` at Testcontainers; `ConformanceTest` (webmvc-fn-lite) at
  `javax.tools.JavaCompiler`. A program that is no run of tests holds none of it: the lowering changes
  only where `javaTests` is set or a test package of the library's is named
  (`examples/java/shop` 323,921 B, byte-identical across l87).
- **Past one instance a test and the order declared: measured** (JUnit 6.0.3, 2026-11-26;
  pinned by the corpus case's `q/LifecycleTest.java`, four backends against the oracle).
  The class's members are read level by level from the top (`JavaTests.levels`): for each
  class from the class above all down, its interfaces not yet seen (each after those it
  extends), then the class -- so an interface's `@BeforeEach` runs before its implementing
  class's, a superclass's interface's before the superclass's. A method a later class (or
  a subinterface) redeclares is no test. An interface's static `@BeforeAll` runs.
  `@TestInstance` and `@TestMethodOrder` are found on the class, then its interfaces in the
  order named (depth first), then the class above (`inherited`); a `@Nested` class takes the
  enclosing class's orderer but not its lifecycle. Tags (`TestInfo.getTags`): the method's,
  then the class's (the class above's, each interface's, own, in the order written), then
  the enclosing class's, trimmed, invalid ones (`@Tag`'s documented syntax) dropped, first
  kept. A method's display name is `name(SimpleTypes)`, a class's its simple name. Ordering
  happens at run time (`TestRun.ordered`): `@Order`'s value is an expression of the holder;
  `Order.DEFAULT` for none; equal names by the parameters' qualified types (consistent with
  every probe). `PER_CLASS`: the instance made before `@BeforeAll` (its fields' `@TempDir`
  still per test); a constructor that throws is the class's error and NO `@AfterAll` runs,
  static ones neither; a non-static `@MethodSource` runs on it. `@RepeatedTest`: checks in
  the order value, threshold (`Integer.MAX_VALUE`, the default, or `0 < t < value`), blank
  name, each a `PreconditionViolationException` of the test naming the method as
  `Method.toString` does; a run past the threshold still MAKES the instance (its constructor
  runs, and one that throws is that run's error), then is skipped; an abort is no failure;
  `{displayName}` is replaced first. A constructor `@TempDir` under `PER_CLASS` is made with
  the instance and deleted after the class, as a static field's; a run past the threshold
  makes its constructor's and deletes it, `ON_SUCCESS` too (the skip is no failure: the
  generated code calls `TestRun.exceeded`). Cost (wasm, one test):
  `TestInfo` +6.0 KB (the tag set made in `getTags`, else a `LinkedHashSet` +49 KB;
  `getTestMethod` costs only where called), `@RepeatedTest` +11.1 KB; a run with none of it,
  the two tree suites and `examples/java/shop` byte-identical (`TestRun.repetition` is a
  method of its own for that).
- **An argument converted as JUnit converts it: measured** (JUnit 6.0.3, 2026-11-26; pinned by
  the corpus case's `q/ConvertedTest.java`, four backends against the oracle). By the
  parameter's STATIC type in the generated code (`JavaTests.argument`): a primitive type or
  its box, `String` and `Object` by methods of `TestSources`; any other class type by
  `TestSources.converted` handed `instanceof` and a lambda converting a text: JUnit's
  conversion of a JDK type (`JavaTests.CONVERSIONS`: `Locale.forLanguageTag`, `URL` through
  `URI.create(..).toURL()`, a number's `_` dropped, `BigDecimal`'s too), an enum's
  `valueOf`, else the type's own (`JavaTests.factory`): its ONE static non-private method
  taking a `String` and returning exactly the type, inherited ones counted; else its
  non-private `String` constructor (not of an abstract, inner or local class); else the same
  of `CharSequence` -- two `String` factories fall to the constructor, a factory returning a
  subclass is none. Widening only to a primitive type (byte to short to int to long to float
  to double, char to int); a box takes its own box or a text, never another (`Integer` from
  a `Byte` is an error). What is not converted throws JUnit's chain:
  `ParameterResolutionException: Error converting parameter at index N: M`, caused by
  `ArgumentConversionException: M`, caused for a text by `ConversionException: M`, caused by
  what the conversion threw (`PreconditionViolationException: String must have length of
  1: ab` / `String must be 'true' or 'false' (ignoring case): yes` for a char and a boolean);
  M is `Failed to convert String "x" to type T`, `No built-in converter for source type S and
  target type T` or `Cannot convert null to primitive value of type int`, T a binary name.
  **Differences kept**: S of an array is `[C` where JUnit writes `char[]`
  (`Class.getTypeName` costs every parameterized test 10 KB of wasm: `UrlCodecTest` 251,963
  against 241,703 B); a row shorter than the parameters is `IllegalArgumentException: No
  argument for the parameter at index ..` where JUnit says `No ParameterResolver registered
  for parameter [int arg1] in method [..]`; no rows is `IllegalStateException`, JUnit 6's
  `TemplateInvocationValidationException` (5.11 has no such class) with the same text; the
  valid names of an `@EnumSource` in the order declared, JUnit's a JDK `HashSet`'s (`[XL, L,
  M]`), which the library's does not keep. `@FieldSource` (measured): a field of the test's
  class or one above, not of the class around a `@Nested` one (`Could not find field named
  [..] in class [..]`, a compile error here as a missing `@MethodSource` method is); static,
  or of the shared instance under `PER_CLASS`; a `Supplier` is called first (`Object must not
  be null`); an `Iterable`, an array of objects or of a primitive type, a stream from a
  `Supplier`; a stream or an `Iterator` field refused (`must not be a stream`, `must not be an
  Iterator`), anything else `must be convertible to a Stream`; `"Class#field"` refused as
  `"Class#method"` is. `TestSources.field` is an overload per static type, so a `List` field
  reaches no stream class. `@EnumSource`'s `from`/`to`: the range first (`Invalid enum range:
  'from' (L) must come before 'to' (M) in the natural order of enum constants.`), an unknown
  bound `Enum.valueOf`'s `No enum constant C.X`, names checked against the range (the
  annotation written as a JDK's `toString` writes it: `mode, from, to, names, value`). Cost:
  `UrlCodecTest` 238,387 -> 241,703 B wasm (the three exception classes), `SqlTest`,
  `ScramTest` and `examples/java/shop` byte-identical; JUnit 5.11.4's sources run the same
  file to the same bytes.
- **A run's display name, the CSV sources, a holder per file: measured** (JUnit 6.0.3,
  2026-11-28; pinned by the corpus case's `q/NamedRunsTest.java`, `q/CleanedTest.java`,
  `q/SourcedTest.java`, `q/InheritedTest.java`, four backends against the oracle):
  - **Names** (`rontolisp.internal.TestNames`, made only where a `name` is written or a
    `TestInfo` is given: else the run is byte-identical): `{default_display_name}` is
    `[{index}] {argumentSetNameOrArgumentsWithNames}`; a blank name is the test's
    `PreconditionViolationException` before its sources are read, naming the method as
    `Method.toGenericString` writes it (`@RepeatedTest`'s check as `Method.toString`:
    modifiers, `throws`, no type parameters). The six placeholders are found wherever
    written, quotes or none; each stretch between them that holds a `{` is a MessageFormat
    of the arguments' texts (else verbatim: `it''s {index}` keeps `''`), one that is no
    pattern the test's `JUnitException` ("... is invalid"), checked before the sources;
    `{argumentSetName}` of a row that is no set fails at that run, the runs before it
    having run. An argument's text: `Named` its name, a `CharSequence` and a `char` quoted
    with `\t \b \n \r \f \\` and the quote escaped (`quoteTextArguments = false`: as
    is), an array by `deepToString`, a `toString` that throws `Class@identityhash`, each cut
    past 512 to 511 and `…` before quoting; an argument set's name uncut; only the first
    as many arguments as the method has parameters. The whole name then, as every display
    name: `\r` `<CR>`, `\n` `<LF>`, any other ISO control U+FFFD. `@DisplayName` stripped
    (`strip`, so U+2003 too), a blank one the default (JUnit warns at discovery), then the
    same. A format type (`{0,number}`, which JUnit applies to the RAW argument) is the
    library MessageFormat's refusal. A `TestInfo` or `@TempDir` after a row longer than
    the parameters before it is JUnit's "multiple competing ParameterResolvers" with its
    resolvers' identity hashes, here this program's (`TestNames.alone`): no oracle pins it.
  - **CSV** (`TestSources.Csv`): a record a line but where a quoted column goes on, an open
    quote taking the rest; an empty line none, a blank line one null column; a comment
    only in a text block or a file and only at column 0 (`  # x` is a value); anything
    but blanks after a closing quote, or a column past `maxCharsPerColumn`, is
    `CsvParsingException` caused by FastCSV's shaded `CsvParseException` ("Exception when
    reading first record" / "... record that started in line N"), here a class of
    `TestSources` of that simple name. `useHeadersInDisplayName`: a literal, the first
    record the headers, each argument `header = value` (`TestSources.Headed`, a `Named`),
    more columns than headers `PreconditionViolationException`. `@CsvFileSource`: resources
    before files, `numLinesToSkip` physical lines, a resource by the TEST class's
    `getResourceAsStream` where the program is lowered (a name with no `/` in its package,
    measured), a missing one `Classpath resource [..] does not exist`, a file `File [..]
    could not be read` caused by the `NoSuchFileException`, both empty `Resources or files
    must not be empty`, a bad `encoding` "The charset supplied in @.. is invalid". JUnit
    writes the annotation in those messages in an order of a JDK's own that differs
    between runs; here in the order declared. `@ValueSource`: exactly one element given
    (`there were 0`/`2`, measured), `classes` through `TestSources.classes`.
  - **`"pkg.Class#member"`** of `@MethodSource` (also with `()`) and `@FieldSource`: a
    binary name; a missing class, member or a non-static method is a compile error in
    JUnit's words (`Could not load class [..]`, `Could not find factory method [..] in
    class [..]`, `.. must be static: .. external factory methods must always be static.`).
  - **A holder per file** (`JavaTests.written`): an expression of an annotation of a class
    of another file (an inherited test's, an interface's) is a method of a class generated
    beside that class, in its package, under its file's imports and its static scope
    (`<Top>$Tests$N`), so it names what only its file imports. Also fixed: a type
    variable parameter takes its erasure (`(T)` named no class).
  - **Cost** (wasm): `UrlCodecTest` (a `@CsvSource` text block) 242,243 -> 251,551 B: the
    reader 6.0 KB, the annotation's text of its errors 3.3 KB (`Integer.toHexString` alone
    cost 12 KB: `Csv.hex` is by hand); `SqlTest` 294,333 -> 294,716, `ScramTest`
    368,549 -> 368,869, `TargetTest` 391,391 -> 391,751 (`unsuccessful`);
    `examples/java/shop` 321,439 byte-identical.
- **Composed annotations, `@ArgumentsSource`, a program's `TempDirFactory`: measured**
  (JUnit 6.0.3, 2026-11-28; probes: `.todo/artefacts/n17-composed-annotations-providers-factories/`;
  pinned by the corpus case's
  `q/ComposedTest.java`, `q/ProvidedTest.java`, `r/Shown.java` and the timed case's `@Quick`,
  four backends against the oracle):
  - **Meta-present** (`JavaTests.annotations`, `Written` = an annotation and the class it is
    written in, whose file and scope its expressions are of): a type not repeatable is the
    one written on the declaration, else the first found depth first through the annotations
    written, in order (`@ViaNamed(@Named) @Shallow` -> `@Named`'s); a repeatable one's (tags,
    sources, a consumer's annotation) all, depth first, a repeated one where the first stands.
    An annotation type is looked through once per search (`@A(@B @VS(8)) @B` -> B's once); a
    program's annotation written twice, in its container, hides from the first what is on it
    (`@RT @RT`, `@RT` composing `@Test`: no test) but not from the repeatable search. Holds
    for every annotation of `RAN` (classes too: `@Nested`, `@TestInstance`, the orderers,
    `@Disabled`, `@Timeout`) and on a class above whatever `@Inherited` says. An annotation
    type nested in a class reads its expressions in that class's scope (`inline`: `Elsewhere`),
    and an annotation's instance is made once per run class (`valued`), as a meta-present one
    serves several tests.
  - **Sources kind by kind** (`Kind`): each built-in source type where first found, each
    `@ArgumentsSource` provider once (equal ones dropped); a kind's annotations then all in the
    repeatable order: `@CsvM @VS("v") @CsvSource("c")` -> m, c, v. A `@NullSource` found twice
    gives one row.
  - **Lazy rows** (`TestSources.Rows`, a sink running each row as added): a method's, a
    field's or a provider's stream element runs before the next is asked for, the provider is
    made when its turn comes, and a source that throws after some rows is the test's error once
    they ran (JUnit: same). A CSV source is parsed whole first (measured: a bad record of three
    runs none). Cost: `UrlCodecTest` 254,496 -> 258,620 B wasm; `SqlTest`, `ScramTest`,
    `TargetTest`, `examples/java/shop` byte-identical.
  - **A provider**: `new P()`, then `accept` for each annotation its `AnnotationConsumer<A>`
    finds (the last wins in a plain one), none found `JUnitException: P must be used with an
    annotation of type A`; `provideArguments(ParameterDeclarations, ExtensionContext)` where
    the source path's `ArgumentsProvider` declares it (5.13+), else the context alone.
    Declarations: every parameter (`TestInfo` too), `getParameterName` empty without
    `-parameters`, `method [<Method.toString>]`.
  - **A factory** (`rontolisp.internal.TestDirectory`): one instance per directory, told the
    `Field`/`Parameter` and the context; the directory deleted by its cleanup mode, then the
    factory closed (`NEVER` too), the last first; a close that throws is `Failed to close
    extension context`. One that throws or makes no directory (`temp directory must be a
    directory`) is `ExtensionConfigurationException: Failed to create default temp
    directory`, for a parameter inside `ParameterResolutionException: Failed to resolve
    parameter [T argN] in method [..]` (`constructor [p.T(..)]`), and is never closed.
  - **The `ExtensionContext`**: a class generated from the interface the source path holds
    (`JavaTests.implementation`, also `ParameterDeclarations`, `ParameterDeclaration`,
    `AnnotatedElementContext`), answering from `rontolisp.internal.TestContext`, a chain
    engine -> class (-> nested class) -> test, template (-> run). Unique IDs `[engine:junit-
    jupiter]/[class:p.T]/[nested-class:Inner]/[method:m(java.nio.file.Path)]`,
    `[test-template:..]/[test-template-invocation:#N]`, `[test-factory:..]`, a type by
    `Class.getName` with `[` as `%5B`. A provider sees the template (no instance under
    PER_METHOD), a factory the run (its instance; none for a constructor's parameter) or the
    class (a static field, `@BeforeAll`'s parameter; the shared instance under PER_CLASS).
    Tags: the method's then the class's; lifecycle on every level but the engine's;
    `getExecutionMode` SAME_THREAD; no configuration parameter, no execution exception;
    `getStore`, `publish*`, `getExecutableInvoker`, `getTestInstances` throw
    `UnsupportedOperationException` naming the method (no oracle: JUnit answers them).
- **Skips, `@TempDir`, closed arguments: measured** (JUnit 6.0.3, surefire 3.6.0, 2026-11-25).
  Surefire counts a skipped CLASS as its direct children (each test, a parameterized test
  one, each `@Nested` class one): `@Disabled` on a class of two tests is `Tests run: 2,
  Skipped: 2`, as is an `abort` in its `@BeforeAll`; an `abort` in `@AfterAll` adds
  nothing. The runner (`TestRun.around(body, tests)`, `skipped(n)`) and the oracle count so.
  A later failure goes before an abort (`TestRun.then`: an abort, then an `@AfterEach`
  throwing, is that error with the abort suppressed). `@TempDir`: one directory per
  declaration (`junit-<digits>` in `/tmp`, `Files.createTempDirectory`), a static field's
  made before `@BeforeAll` and deleted after `@AfterAll`, an instance field's and a
  parameter's around each test, deleted after `@AfterEach`; a lifecycle method's parameter
  gets one too (probed: `@BeforeEach`'s and `@AfterEach`'s differ, as `@BeforeAll`'s and
  `@AfterAll`'s). `cleanup` (2026-11-28): `NEVER` is never deleted (its slot not kept),
  `ON_SUCCESS` deleted only where the test (with what runs around it) threw nothing, an
  abort too, or for a class's where nothing of the class or its `@Nested` classes failed
  or aborted, an abort of `@BeforeAll` too (`TestRun.unsuccessful`, ~300 B of wasm in
  every run); JUnit's INFO log of a skipped cleanup is not written. A `factory` of the
  program's: "Composed annotations, ..." above; a `final` field or one not `Path`/`File`
  is a compile error here, an `ExtensionConfigurationException` of the test under JUnit; a
  `@TempDir` parameter before a row's is refused (JUnit: competing `ParameterResolver`s). A `.wasm` reaches `/tmp` only preopened:
  java-spec's wasm legs and the plugin's run `--dir /tmp::/tmp`; without it the class errors
  `NoSuchFileException: /tmp/junit-..`. An `AutoCloseable` argument (a `Named` one's payload,
  extra row elements too) is closed after `@AfterEach`, the last first; a close that throws
  is `JUnitException: Failed to close extension context` caused by the first, later ones
  suppressed (`TestSources.closed`). Deleting directories is an overload of its own, so a
  run with no `@TempDir` reaches no file code. Cost of the closing (try per parameterized
  test, `JUnitException`): `UrlCodecTest` 231,738 -> 238,354 B wasm, `SqlTest` 295,769 ->
  297,171. Pinned by the corpus case's `q/OtherTest.java` (four backends against the
  oracle).
- **A factory's tests, the orderers, a test's time: measured** (JUnit 6.0.3, surefire 3.6.0,
  2026-11-27; pinned by the corpus case's `q/FactoryTest.java` and, the time, by the case
  `a-test-is-given-its-time-and-interrupted-when-it-is-over`, four backends against the
  oracle):
  - **`@TestFactory`** (`TestDynamic`): the factory is a container -- the instance,
    `@BeforeEach`, the method, each node as its stream makes it, the stream closed,
    `@AfterEach`, all once, the `TestInfo` the factory's. surefire names a dynamic test by its
    legacy name (`f()[1][2]`), the report `f[1][2] -- display name`, as a parameterized run is
    `m[2]`. Counted: each `DynamicTest`; nothing for a factory or a container whose nodes were
    made; one error for one that threw, the tests made before it having run; nothing for one
    whose assumption did not hold (no `testcase` in surefire's XML for a factory; a container
    by the same rule, not probed under surefire). `null` returned is `JUnitException:
    @TestFactory method must not return null`; a blank display name is JUnit's own check.
    **A compile error here, a discovery warning and no run under JUnit**: a static or private
    factory, one declared `void` or `List<Object>`. **Refused the same way, validated at run
    time by JUnit**: `Object`, a raw `Stream` (`Cannot convert instance of java.lang.String
    into a Stream`), an "iterator provider". A `null` node is a JDK's
    `NullPointerException` with its helpful text, here one with none. Cost on wasm (two
    tests, 139,663 B): `DynamicTest.dynamicTest` called by a test with no factory 458,881
    (JUnit's own classes), a factory 467,831.
  - **Orderers**: `@TestMethodOrder` of a program's orderer is inherited by the `@Nested`
    classes; `MethodOrderer.Default` and `ClassOrderer.Default` are the order declared again;
    an orderer is handed the tests only of a class that has some; `@TestClassOrder` orders
    the `@Nested` classes of its class and of those inside. `JavaTests.Orderer`: a key the run
    sorts by (`TestRun.ordered`, `shuffled`) or a class made where the class runs (`new X()`,
    `TestMethods`, `TestClasses`), whose descriptors reflect the method and its annotations
    only where asked. **`Random` is a key, not JUnit's class**: `Collections.shuffle` seeded
    by `System.nanoTime()`, the default its documentation states; JUnit's own, compiled,
    reaches its `LoggerFactory` and `java.util.logging` (459,577 B against 160,054, and a
    warning of `LogRecord.setResourceBundleName`). **Differences kept**: JUnit orders every
    class at discovery with one instance of an orderer, here each class where it runs; an
    orderer that throws is JUnit's critical discovery issue (no test runs), here uncaught
    where its class runs; a descriptor dropped from the list runs after the others (JUnit:
    "retained with arbitrary ordering", seen before them), one added does not run; no
    configuration parameter (`Optional.empty`), so no seed; equal `@Order`s of classes in
    the order declared. Sizes (wasm, two tests): `OrderAnnotation` 165,081, of two nested
    classes 165,809 (140,645 with none), `Random` 160,054, an orderer of its own by display
    name 178,578, by `getMethod().getName()` 225,368; the corpus's `OrderedTest` alone
    1,717,137 B (its orderers reflect the methods and annotations of its classes).
  - **`@Timeout`** (`TestTimeout`): the method runs on the run's thread and a watcher thread
    interrupts it ONCE when the time is over (a second sleep goes on; the flag is set in a
    test that never waits). Then, whatever the method did: `TimeoutException: m(T, U) timed
    out after N unit`, the types as `Class.getName()` (`[I`, `t.Sig$Size`), the unit the
    `TimeUnit`'s name in lower case, singular for 1 (probed: nanoseconds to seconds; minutes
    and above by the same rule, unprobed), with what the method threw SUPPRESSED in it -- an
    `AssertionError`, a `TestAbortedException` too, so a timed-out abort is an error --, and
    the thread no longer interrupted when `@AfterEach` runs. On a class: each test, each run
    of a parameterized or repeated one, a factory's method (not its dynamic tests), never
    what runs around tests, which takes only its own; found as `inherited` finds it, then on
    the class around (a class above's 20 ms beat the 5 s of the class around). Not positive:
    `PreconditionViolationException: timeout duration must be a positive number: 0` -- of a
    test once its instance is made, with no `@BeforeEach` and no `@AfterEach`
    (`TestTimeout.positive`, emitted only for a value that is no positive literal); of a
    class the class's error, nothing of it run; of what runs around tests where it is
    called. `SEPARATE_THREAD` (thread `junit-timeout-thread-N`, left running when the time
    is over, the cause an `ExecutionTimeoutException`) is refused: what it leaves running
    would never get a turn on wasm. **Where threads take turns** a test that never waits
    gives the watcher none: the time is read when the call returns, so the report is the
    same and only the flag inside the test differs (stated in `testing.md`). Cost: wasm
    139,663 -> 202,418 B for one `@Timeout` (a program of threads); hence a case of its own,
    the corpus case's program starting no thread. A run with none of the three is
    byte-identical (a file of `@Order`, `@Nested` and `@CsvSource`: wasm, component, class).
  - **The oracle** sorts a class's problems by method, stably -- what a factory made in the
    order it ran -- and a class's own problem last, as it is known when its tests are over.
- **A failure's frame: a mark the run's own files set, measured and decided** (2026-11-28;
  pinned by the three `tests:` cases of `java-spec.yaml`, four backends against the oracle,
  which writes the innermost frame of a class compiled from the run's files; numbers and
  probes: `.todo/artefacts/n04-rontolisp-test-java-a-failed-tests-file-and-line/`):
  - **What is written**: under a failure's message, and under an error's exception and each
    cause, `\tat C.m(F.java:N)` -- surefire's trace cut to its first frame of the program's
    source tree (the tests'; `Origin.PROGRAM`) where the throwable was MADE; none where no
    function of the tree ran (what JUnit's engine makes: a conversion, a timeout). `C` the
    binary name, `m` javac's (`lambda$m$0`, `<init>`, `<clinit>`: `CompilationUnit.lambdaNames`).
  - **The mark** (`JavaLowering.TEST_MARK`, `frame << 16 | line`, a small integer on every
    backend; frames `TEST_FRAME`'s table), set in the tree's functions only: at each
    statement (its first token's line), at a call on another line or whose operands set
    another (the line of its `(`, once its receiver and arguments are evaluated: the last
    argument or the receiver as `(prog1 x mark)`), at each loop's next test. A function puts
    back the mark it was called with when it returns (not when it throws), a `finally` of the
    tree what it began with; a `catch` anywhere what its `try` was entered with, once the
    object it takes is made. A throwable takes it as it is made: a slot `at%` of `Throwable`'s
    structure whose initform is the mark (`THROWABLE_MARK`), only in a run, as `soft%`.
  - **javac 25's line table, probed** (`probes/javac/Lines.java`, eighteen shapes): a
    statement starts a line; a method invocation is the line of its argument list's `(` (a
    name and a `(` on two lines: the `(`), again after its arguments; a creation, an
    operator, an array or field access and a cast take the line set last; a lambda's frame
    the line of its body. Of the probe's twenty failures (`probes/lines/`), every leg writes
    surefire's first frame of the tests' tree.
  - **Measured against frames read off the condition where the run catches it** (the other
    design): the interpreter's `ConditionTrace` and the JVM's sites keep where it was
    thrown, but a `.wasm` has frames only under `--report-locations` (the corpus case
    5,915,466 -> 6,557,822 B, +10.9%, with `line` over every located file), each backend a
    form to read a caught condition's, and a throwable thrown again names the second throw
    (a JDK's trace, where it was made). The mark: the corpus case +1.2% wasm (+71,796 B),
    +1.9% of its three JVM classes, `UrlCodecTest` +2,895 B wasm / +13,100 class, one test of
    one check +1,972 / +9,365; `examples/java/shop` byte-identical; run time unchanged. The
    JVM's share: every class of throwable gets an accessor of the slot.
  - **Traps**: the mark is one for every thread -- the `@Timeout` watcher waits on its
    monitor to be told the test ended rather than being interrupted, since a catch it ran
    put back the line it read as it started, a passing timed test's, into every timeout after
    (measured, four legs); a test whose own code runs on two threads at once may be told the
    other's line. An enum's text is converted over `values()` (`TestSources.constant`), not
    the enum's own `valueOf`: JUnit's conversion makes no frame of it (measured).
  - **A check's own failure names its caller** (measured, `probes/copies/TracesTest.java` of
    the n28 artefacts): a JDK's trace of what `failWithMessage` throws starts past the frames
    of AssertJ and of each class the assertion is an instance of (a class above, a lambda of
    one; a helper of another class between stops it), from the innermost on; a built-in
    check a check calls keeps the check's frame. In a run each function of a program class
    under `AbstractAssert` pushes itself on `TEST_CHECKS` (`(list* frame called checks)`, a
    global defined only where used) and puts it back in an `unwind-protect` -- not a `let`
    of a special variable, which the component backend refuses around a suspension
    (measured: a check that sleeps in an `@Timeout` test) -- and `Where.calledBy` walks it while the
    mark's frame is the innermost entry's and the assertion is of that frame's class. The
    soft case's `lAFailureOfACheckOfTheProgram` pins surefire's frame of it.
- **AssertJ's checks by reflection and of the other kinds: measured** (AssertJ 3.27.7, JDK
  25, 2026-11-26; pinned by the corpus case's `q/AssertjTest.java`, four backends against
  the oracle). Every message was asked of AssertJ under a JDK by probes; the signatures are
  `javap`'s:
  - **How a value is shown** (`rontolisp.internal.Shown`, every check's): a map's entries in
    the order of their keys where all compare (keys of two kinds, a `null` key: the map's
    order); any `CharSequence` quoted; a class by its canonical name; a `Path` as its text
    (it is an `Iterable` of paths: shown as one it never ended); a `File` by its absolute
    path; a `Duration` without `PT`; `LocalDate`, `LocalDateTime`, `OffsetDateTime`,
    `ZonedDateTime` followed by ` (java.time.X)`, `LocalTime` and `Instant` not. An
    `Iterable` or an array of objects of two or more elements whose one line passes 80
    characters is one element a line (`",\n    "`, nested ones the same); a map, a tuple
    and a primitive array never. `Expecting actual:\n  %s` indents no continuation line;
    `expected:`/` but was:` put BOTH values under their headings where either has several
    lines. Cost on wasm: `UrlCodecTest` 238,341 -> 240,369 B, `SqlTest` 292,253 ->
    294,333 (`Arrays.asList` for an `Object[]` alone was +6.3 KB: the elements are copied
    into an `ArrayList`); `examples/java/shop` byte-identical.
  - **A property** (`Introspected`): `getX`, then `isX` (public, called `setAccessible`: a
    package-private class's getter is refused under a JDK too), then a field of the class
    or above, static and synthetic aside; a dotted name walks, a `null` on the way is the
    value. `extracting` by name describes the result `Extracted: <names>` unless described.
  - **The recursive comparison** (`Recursion`): the EXPECTED value's kind decides --
    an `Optional` (path `.value`), an array, an ordered collection (`List`, `SortedSet`,
    `LinkedHashSet`: by index; any other actual is `expected field is an ordered collection
    but actual field is not`), any other `Iterable` or `ignoringCollectionOrder` (each
    expected element matched by a nested comparison), a map (by key; a sorted one in
    order). Else a JDK type on either side (`java.` names) by `equals`, with `Compared
    objects have java types ...`; an enum by `equals`; else the ACTUAL's fields, read as
    properties (getter first), each of which the expected must declare. A `Double` /
    `Float` actual compares within 1e-15 / 1e-6 (inclusive; `==` first); any other expected
    prints AssertJ's `WARNING: Comparator was not suited ...` on standard output.
    Differences are sorted by their path as a string (`[10]` before `[2]`); a root index is
    `Top level ... element at index N`; values whose texts are equal get
    ` (SimpleName@identityhash)`. Not made: the comparators, the introspection strategy,
    `withEqualsForType` and the rest (refused by name).
  - **Cost of the field names (measured, decided)**: listing them with `getDeclaredFields`
    makes `%class-members` (k89's tables) for every class the program makes a class object
    of -- a test of one recursive comparison 974,834 B of wasm against 183,521 B without
    it. `Introspected.fieldNames0` is a native (`%class-field-names`, a vector of a program
    class's instance field names) that makes no table: 351,945 B; the rest is reflection by
    name (`%class-field`, `%class-method`, `Method.invoke`) and the comparison. A class of
    a library the program keeps no members of is refused where compared field by field.
  - `asInstanceOf` of one factory initializes `InstanceOfAssertFactories` whole, every
    assertion class a constant makes: +62.6 KB on a test of one check. An interface's
    fields are initialized together; not made lazy.
  - `isCloseTo` of a finite `double`/`float` measures the difference in decimal
    (`BigDecimal.valueOf`, `Float.toString`): `1.0` and `1.1` are within `0.1`; an `int`
    and a `long` with `Math.abs` of the wrapped difference. `hasContent` of a path or a file
    is a longest common subsequence's runs of lines, each at its line in the EXPECTED text.
  - Seen differ, not this item's: `List.of(1, 2)` is the library's `ListN` where a JDK has
    `List12` (`Expecting List12:`); a `File` directory's listing order.
  - An assertion another one answers is described as the first (`carried`): `cause`,
    `rootCause`, `Optional.get`, an iterable's `extracting` by a function, `filteredOn`,
    `map` too (measured 2026-11-27; they dropped it); an element's is the collection's
    description, else `List` / `Iterable`, and ` check first element`.
- **Soft assertions: measured and decided** (AssertJ 3.27.7, JUnit 6.0.3, JDK 25, 2026-11-27;
  pinned by the `standalone:` case `soft-assertions-collect-what-fails-and-the-chain-goes-on`,
  `q/SoftTest.java` and `q/SoftExtensionTest.java`, four backends against the oracle; the
  refusals by `JavaSpecE2eTest#whatARunOfTestsDoesNotRunIsRefusedByName`):
  - **The front end makes the check, the library does not write it**
    (`JavaLowering.softCheck`). In a program that reaches `rontolisp.internal.Soft`
    (`JavaClasses.softAssertions`, a pass flag as `monitors` is) an instance method of a
    class under `AbstractAssert`, neither private nor -- in a program's class -- final, is
    two functions: its body (`name%thrown`) and `if (!Soft.begins(this)) body; else try {
    body } catch (AssertionError) { Soft.failed; answer } finally { Soft.ended }`. The
    collector is a slot (`soft%`) the lowering adds to `AbstractAssert`'s structure under
    the same flag, read and written by `Soft`'s two natives: the Java source has no field
    for it, so **a program that makes no soft assertion is byte-identical** (`UrlCodecTest`
    242,289 B wasm / 367,293 class / 244,499 component, `SqlTest` 294,379,
    `examples/java/shop` 321,439). Against that, measured: the wrapper in every check of
    every run (the flag forced on, what checks wrapped by hand would cost) `UrlCodecTest`
    244,119 B, `SqlTest` 298,550, the class 372,251; a Java field for the collector alone
    +219 / +560 B, and +4.5 KB on a test of `asInstanceOf` (a slot of every assertion
    structure the factories make). A test of two checks: 192,417 B wasm, soft 203,909,
    under the extension 204,216. Rejected: a subclass an assertion class as AssertJ's
    proxies are (every inherited check overridden for each concrete class, and each
    assertion a method answers would need its subclass made), and wrappers by hand (a
    program's own assertion class could not be soft, and each new check would have to
    remember).
  - **What AssertJ does, each by a probe**: a failure is collected and the chain goes on;
    only the OUTERMOST check collects, of any soft assertion -- a soft check inside
    another provider's check, or inside `satisfies`, throws to the one running
    (`Soft.running`, one static flag); a failed check answers the assertion where the
    method's erased type takes it (`Object` too), else `null` / `0` / `false`
    (`answeredFailing`); a final method of a program's class is no check, a protected or
    package-private one is; AssertJ's own final checks hand over to `xForProxy` methods,
    so every final method of the LIBRARY's is wrapped (no body has to be written that
    way); another exception than an `AssertionError` goes through; `wasSuccess` is the
    last check's (`check` of code that returns sets it too); `satisfies`, of a hard
    assertion too, runs every group and throws an `AssertJMultipleFailuresError`.
  - **`@Uncollected`** (`rontolisp.internal`, read as a modifier of a library method
    alone): the methods answering another assertion and those setting what a failure
    says. Their wrapper holds `running` and catches nothing, so what fails in them is
    thrown, as AssertJ's `asInstanceOf`, `cause`, `rootCause`, `content`, `succeedsWithin`
    and `havingCause` throw it. **Differences kept**: AssertJ's `extracting` / `map` of a
    `null` value and `Optional.get` of an empty one collect the failure and then throw
    another exception (`IllegalArgumentException`, `NullPointerException`,
    `NoSuchElementException`); `first` / `last` / `element` / `singleElement` are checks on
    both sides (collected, `null` answered). An assertion a LIBRARY method answers is made
    soft where it is answered (`Soft.answered`: the collector, and the description of the
    first one only -- measured: a soft `extracting` or `first` says no `Extracted:` /
    `check first element`); one a program's method answers is not (measured).
    `wasSuccess` after an `@Uncollected` method is left as it was (AssertJ sets it after
    `extracting`, `first`, `cause`; not after `as`, `asInstanceOf`, `isThrownBy`).
  - **The text**: `\nMultiple Failures (N failure[s])`, then for each `\n-- failure i --`
    and the message (`Where.said`), on a line of its own where it starts with `[`.
  - **The line under each failure, measured** (AssertJ 3.27.7, JDK 25, 2026-11-29; pinned
    by the soft case, four backends against the oracle, which no longer strips it; probes:
    `.todo/artefacts/n28-assertj-line-under-each-soft-failure/`): `at C.m(C.java:N)`, `C` the
    binary name without its package and the file named after it, of the frame where the
    failure was MADE (one made in a helper and collected later names the helper) -- a run's
    mark (`Where.line`). It takes the place of ONE final `\n` (`x\n\n` -> `x\n\nat ..`,
    `\r\n` keeps the `\r`), is not added where the message already ends with it (a copy
    collected again: `assertAlso`), and is added under another such line. Which classes:
    `AssertionError`, `AssertionFailedError` and any class with a public `(String,
    Throwable)` constructor; none for one with only `(String)`, an anonymous one,
    `MultipleFailuresError`, `AssertJMultipleFailuresError` (whose own text carries its
    failures' lines). `AssertJMultipleFailuresError`'s text writes it of each failure
    (`satisfies`' `getFailures()` are the originals); `errorsCollected()` /
    `assertionErrorsCollected()` answer `decorateErrorsCollected`'s list, a NEW copy of each
    such failure every call (cause, suppressed, trace and compared values kept), any other
    the object itself; what `setAfterAssertionErrorCollected` is told is the original; a
    program overriding `decorateErrorsCollected` gets no copies but `assertAll`'s text keeps
    the lines. A `null` message: AssertJ's `errorsCollected` and `assertAll` throw a
    `NullPointerException`.
  - **Differences kept**: only `AssertionError` and `AssertionFailedError` get the line (a
    class of the program's would take reflection on constructors in every soft program,
    `proxy` measured +64 KB); a copy's compared values are not kept (the subset has no getter
    of them); a `null` message gets no line; the frame is the tests' tree's innermost, where
    AssertJ names the first outside AssertJ and the JDK (`MainChecks.check` of the main
    code); outside a run, none (no throwable has a mark: `Where`'s natives answer 0,
    `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches`; a
    `standalone:` case of it cannot be had: its JDK leg has no AssertJ on the class path
    without `dependencies:`, whose sources the other legs then resolve).
  - **Sizes** (`sizes/sizes.txt` of the n28 artefacts): a run of no soft assertion and no
    requirements +33 B wasm, +142 B class (`UrlCodecTest`, `SqlTest`); n04's soft probe
    286,165 -> 299,224 B (parsing the frame 2.7 KB, the copies 4.2 KB); a program that is no
    run and names AssertJ +12.8 KB (`Where.of`'s reflection 3.5 KB); `examples/java/shop`
    byte-identical.
  - **`proxy`** is reflection (`getDeclaredConstructor(actualClass)`, `setAccessible`:
    the assertion class may be package-private); a test of it 493,283 B wasm against
    429,259.
  - **The extension** (`JavaTests`: `@ExtendWith(SoftAssertionsExtension.class)` on a
    class, found as `inherited` finds it and on the class around; the library's class is
    a name, the generated code does the work): one `DefaultAssertionErrorCollector` a
    test; a provider for each parameter (`Soft.delegating(new T(), soft)`) and ONE
    provider a type for all the `@InjectSoftAssertions` fields of the test's instances
    (measured: two fields, a class above's and the class around's are one object, a
    parameter another); `assertAll(soft)` right after the test's call, so a test that
    throws keeps its exception and `@AfterEach` sees what was collected; under
    `PER_CLASS` the field keeps its provider and the collector is new each test.
    **A compile error here, a `ParameterResolutionException` of every test under JUnit**:
    soft assertions given to what runs around tests ("Only test methods are supported").
    Refused: the extension on a method (JUnit: that test, fields too), any other
    extension, a static or final field, and `SoftAssertionsExtension.getSoftAssertionsProvider`
    / `getAssertionErrorCollector` (they take an `ExtensionContext`, which a run has none of).
  - **BDD and the extension on a method** (measured JUnit 6.0.3, AssertJ 3.27.7, 2026-11-28; in
    the same case): `BDDSoftAssertions`, `AutoCloseableBDDSoftAssertions` and their providers
    are the `then..` twins of the standard ones (`thenSoftly` too), a `BDDSoftAssertions`
    parameter or field is given as a `SoftAssertions` one is. `@ExtendWith(SoftAssertionsExtension
    .class)` on a test method applies to that test, and the `@InjectSoftAssertions` fields of
    its class are given to it alone (`JavaTests`: `softFields` is read when any test of the
    class names the extension, `soft` is per test); on a method that is no test it is
    refused. `SoftAssertionsProvider.assertSoftly(Class, ..)` makes the library's four
    provider classes by name (the program holds no constructors of a library's class to
    reflect on: `Constructor.unknown`) and any other class of the program by reflection.
  - **Why a case of its own**: a program that makes a soft assertion lowers every check
    another way, so the main case keeps the plain lowering. (That case with these two
    files, 1,456 class objects, overflowed a 1 MiB stack in the wasm compile: `.todo/n11`.)
  - **Traps**: `Soft.running` is one flag for every thread; a session that holds an
    assertion made before its first soft one has no slot for it.
  - Seen, not this item's: `asInstanceOf` beside a property read by name prints `warning:
    the function java.io.FileDescriptor? is undefined` on a compiled leg (`.todo/n10`).

## Declarations and statements past the first slice (2026-11-17)

- **A nested class's name** is canonical (`Outer.Inner`) in Lisp names, binary
  (`Outer$Inner`) for `getName()`; local and anonymous ones (`Outer$1Local`, `Outer$1`) are
  numbered by a walk of the tree in the order written (`JavaClasses.number`), as a compiler
  numbers them, not in the lowering's order.
- **A class of a compact source file is a member of the file's class**, inner unless static,
  a record, an enum or an interface, as a JDK 25 answers: `new A()` in a static method is
  `non-static variable this cannot be referenced from a static context`, `getName()`
  `Compact$A`.
- **An inner class holds its outer instance** in a slot `this$<depth>`, its depth in its
  `extends` chain, so a class's and its superclass's slots never meet; a constructor owing
  an inner superclass its outer instance with neither `o.super(..)` nor `this(..)` is
  javac's `an enclosing instance that contains O.I is required`. **`Name.this` is the
  instance of `Name` itself, lexically around** (`lexicallyAround`), not the nearest of a
  class under `Name`, which would make `Step.this.apply(a)` in an anonymous class of a
  default method of `Step` call itself for ever (YAVI's `Arguments1Validator.this`). **So is
  the instance of `Name.super`** (JLS 15.11.2, 15.12.1; `JavaLowering.around`): a call, a field
  (`Outer.super.x`, `Super` with a qualifier), `getClass()`, a method reference (`Q.super::m`,
  the call through super on the function's parameters, a method javac makes and numbers as a
  lambda: `SuperNumbering.java` of the k21 artefacts). The call took the nearest class under
  `Name` until 2026-11-30: `A.super.m()` from a class under `A` nested in it ran on itself, a
  JDK on the instance around (`SuperInstance.java`), and from a class under `A` not around
  it compiled, where javac says `not an enclosing class: A`. The refusals in javac's order, for
  `this` and `super` alike: a class not around first, then one a static context keeps out of
  reach (`non-static variable super cannot be referenced from a static context`), then the
  class itself ahead of `super(..)`; `I.super` in a static context is `not an enclosing
  class: I` (45 shapes asked, `super/refused/javac.out` of the artefacts: all javac's but a
  field of `Object` through `N.super`, `.todo/k21`).
- **`[]` after a declarator's name or a method's parameters** (JLS 10.2, 8.4) are the outer
  dimensions of its type (`JavaParser.declared`): `int a[], b;` is read as one local
  declaration per run of declarators of one type (`localVariables`), so no pass learns a
  type per declarator. On `var` it is javac's `'var' is not allowed as an element type of an
  array`, on `T... a[]` `legacy array notation not allowed on variable-arity parameter`; an
  annotation on such a dimension is refused by name. Spring's cglib code is the user (36
  sites).
- **A hexadecimal floating-point literal** (3.10.2, `JavaLexer.hexadecimalFloat`) is the
  host's reading of the normalized text, rounded once to the type its suffix names
  (`0x1.000001p0f` is `1.0`, `0x1.0000018p0f` `1.0000001`); javac's `too small` /
  `too large` / `malformed` / `must contain at least one hexadecimal digit`. **An underscore
  stands between digits** of every number (`endOfNumber`, `illegal underscore` at it).
- **A record component of variable arity** makes the canonical constructor one; a declared
  canonical constructor's parameter of the other arity is javac's `invalid canonical
  constructor in record R` (8.10.4).
  Pins: `variable-arity-arrays-of-several-dimensions-text-blocks-and-the-unnamed` (the
  `[]`), `a-double-prints-as-the-shortest-text-that-reads-back` and
  `float-byte-and-short-are-a-double-and-integers-of-their-width` (the literals),
  `a-record-has-the-members-its-components-give-it`, the `refused` cases after
  `an-annotation-in-a-type-its-target-does-not-name`.
- **`transient`** on a field means nothing (nothing serializes); on a method, a class, a
  constructor or an interface's field it is javac's `modifier transient not allowed here`,
  as `private`, `protected` and `volatile` on an interface's field are. `strictfp` is
  refused by name.
- **A local read across a local or an anonymous class's boundary is a CAPTURE** (a slot
  `val$<name>$<depth>` set where an instance is made): by value, hence effectively final
  ("The flow" below). Rejected: the class's methods as closures (a method is a `defun`
  taking `this`; dispatch and `super` calls name it).
- **An enum's `values()`, `$VALUES` and `valueOf` are made where a program first names
  them** (`JavaClasses.enumMethod`): `valueOf` throws, and a program naming only `values()`
  holds no exception class (measured: 83 -> 60 forms).
- **A record**'s `toString`, `equals` and `hashCode` are parsed from text the class table
  writes (`JavaParser.synthetic`): `equals` compares a `double` by `Double.compare`,
  `hashCode` is `31 * h + hash` over the components (unspecified by the language; a
  `double`'s `Double.hashCode`). The text names `java.lang`'s classes by their qualified
  names: a record named `Boolean` or `String`, or one whose sibling is (a WIT variant's
  cases, `@WitImport`), would read the bare name as itself.
- **A switch is a `cond` over the selector**, run-on cases under `(if (<= picked i) ..)` in
  a `block`, no `tagbody` (`runOn`), a `null` selector `%java-null-switch` unless a case
  names `null`; `case` would be no faster: it expands to the same chain of `eql` tests
  (measured below).
- **A pattern's binding is a variable of the statement around it**, set where the test
  holds, by an `if` or a `?:` testing it at the head of its branch (`branch`): the truth
  value of `(and (Circle? o) (progn (setq c o) t))` tested again costs a loop of pattern
  tests 9% on wasm and the component, nothing on the JVM; a `let` in the branch measured
  the same (below). Rejected: a `let` per binding nested into the condition (the else
  branch is duplicated or needs a block).
- **What patterns cover** (`JavaPatterns.covers`): a sealed type when every type it permits
  is, a record when its record patterns cover its components together; a switch
  expression, and a statement with a pattern or `null`, must cover, and then ends in
  `%java-no-match`. The constants of an enum named in full over a type above it
  (`qualifiedConstant`) cover the enum once all are named. Such a label initializes no enum
  (JDK probe), so its test asks the selector for `null` first: an enum not initialized has
  `null` in its constants' globals.
- **An enum that leaves an interface's method to its constants' bodies is abstract** (JLS
  8.9; `leavesToConstants`, settled before any body is lowered: `getModifiers()`, a constant
  without a body refused as `abstract; cannot be instantiated`); one with a constant of a
  body is sealed, which a sealed interface's `permits` asks for. A constant's class is
  `final` with the enum bit, a local enum and a local record `static` (JDK probes,
  `idiom/` of the k95 artefacts). Spring's libraries ask for these marks: rest-controller's
  Worker +315 B raw and -5 `gzip -9`, spring-di +57 (default) and -1,093 (`size`), 90 of 95
  example programs the same bytes (2026-12-24).
- **`this(..)` / `super(..)` after statements**: ahead of the call the instance is refused
  (`early`) but for a field's store and the instance around. A `final` local with a
  constant initializer is a constant variable (`while (DONE)`, a `case` label).

## The lowering's passes (2026-12-15)

**Invariant: a pass's forms are kept only when the class table did not change during it**
(`JavaLowering.lower`, `JavaClasses.version()`); any other pass is lowered again from the start
with what the earlier ones learned: a class registered from the source path, a class of the
library made (`makes`: the bodies a call can run), a lambda's target or placement, a capture.
How many a program took: `JavaLowering.lowered(..).passes()`; pinned at two for a chain of four
classes, a lookup passed on twice, a formatter's `ISO_INSTANT` read by the chain's last class
and the report of what nothing caught (four passes before 2026-12-16) by
`JavaLoweringTest#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches`.

- **A class made reaches its bodies for the calls the pass already dispatched** (`reachMade`,
  rapid type analysis inside the pass): each call over a type -- `target`, an intrinsic's
  dispatcher, a reflective call -- is noted by the type (`dispatches`); a class made, or an
  interface a lambda is made for, reaches what it runs for each noted call over a type above
  it, so the next pass starts from every body. Otherwise a call reached the body of a class
  made after it by the next pass, and the passes were the depth of the chains of classes each
  made by the body before. Left out: the arms of `%jdk-methods` (`heldCalls`), which a JDK
  method joins only where the program holds every body a call of it runs (`inProgram`): noted,
  they reached bodies reflection alone calls (`CharBuffer.rewind()`, `COWArrayList.listIterator`,
  nine functions of the Spring Boot example). What it reaches is a call of each body that
  dispatched the call (`dispatching`, their `Effects`): the order of the static
  initializations is decided by those effects (`JavaInitOrder.decide`), and the next pass,
  lowering every body with every class made, decided four classes lazy more (`AutowireUtils`,
  Jackson's `NumberDeserializers`, ...) -- a change of the table, so a pass more.
- **A body lowered under an answer a fact found later changes is lowered again in the same
  pass** (`lowerAgain`, `asked`, `noted`, `reasked`; 2026-12-16): every question a body of the
  library asks of the program -- the emitters' (`JavaEmitter.Context`: a format's conversion
  named, a class made under one, a member reached, a field wanted, a property set, ...), the
  natives of reflection (`reflectsArguments`, `testsByClass`, a lambda's class, a proxy class),
  whether a class object can carry an annotation -- is noted with its answer and the body
  asking it, a method or a class's static initialization. Where a sweep of `lowerReached` ends
  in a pass whose table changed since it started, the questions are asked again and each body
  answered otherwise is lowered again; so are the callers of a method found to look a member
  up by its parameters (`forwardsLookup`, `passesLookup`; a static initialization among them)
  and the bodies asking for a proxy class while no list had one (`proxiesAsked`). What
  `Class.forName` initializes is asked again only where a round over the class objects starts
  (`lateQuestions`). Only a pass whose table changed lowers a body twice: the kept pass
  lowers each once.
- **A call of reflection over every class object runs, where a round starts, for the class
  objects found since** (`Reflective`, `reflectionsAgain`, `reflectAgain`; 2026-12-18):
  `reflectiveCalls`, `reflectiveConstructions`, a `Field`'s read or write, `newInstance`.
  Where its body was lowered again, walking every class object, at nearly every round; it runs
  where `lowerReached` meets the body, in the context it was lowered in, so what it reaches is
  met in the order the body lowered again met it. The body is still lowered again where its
  calls would run otherwise for the class objects they ran for: a call gives arguments now, a
  class object was taken out (its calls naming the class lower throwing), or reflection
  answers the members of another number of them; and a call in a local or an anonymous class
  is not run again (lowered once a pass, it was not lowered again with its body).
  - **Trap: a body lowered again lowers otherwise what changed with no question of its own**
    (an enum's class object calling `values()` once `getEnumConstants` is reached): running
    the calls where reflection answers the members of more class objects (an annotation's
    value alone naming a class, named otherwise since) met `Normalizer.Form.values()` later
    in the Spring Boot example's Worker, which reordered its output ("the kept pass's output
    follows the history of the passes", below).
  - Measured (2026-12-18; the Worker by the CLI, `--dump-ir`, each version twice in turn
    with the order's change of "Static initialization" (2026-12-18), load 18-24): where a
    round starts 6.5 and 4.9 s -> 4.3 and 4.5 s, what the calls reach lowered included; the
    rounds over the class objects 14 -> 13 (the last of the first pass's was of the bodies
    lowered again); the passes' main-thread CPU 66.9 and 60.4 s -> 58.0 and 63.4 s, as far
    apart as the load moves it. The same bytes: the 33 programs of the corpus (the Java
    examples' 31 and spring-di's two components), the Spring Boot example's Worker and
    component.
- **Trap: a fact can change without the version**: a class object asked for before the
  generation is over moves none, so `reasked` asks again where the version or the count of
  the class objects moved.
- **The program's classes a pass registers are lowered in it** (`lowerTrees`, where a sweep
  ends): the Spring Boot example's controller is registered by its AOT sources; lowered by the
  next pass only, what it reached (`ResponseEntity.badRequest()`) was that pass's.
- **What the entry, the static initializations and the report of what nothing caught reach is
  lowered in the pass** (the loop of `program`): `ExceptionInInitializerError.of`,
  `Throwable.trace`; where that lowered a body or moved the version, the rounds over the class
  objects run again. `%initialization` is added after the test run's functions, as before.
- **In a pass whose table changed, `placed` leaves the tables' arms as they are**: their texts
  (`dispatched`, `merged`, `textual`) are forms only, a fifth of a round.
- **`madeUnder` follows the classes made and registered** (`madeUnderAdd`, in the table's order
  by `tableOrder`), walked again only where a class's supertypes changed or one was taken out
  (`JavaClasses.hierarchy()`): walked again at each version, it was a seventh of the Spring
  Boot example's first pass. `immutable` (the order's question of a field's type) reads the
  table's index of the classes under a type (`classesUnder`) where it walked the table.
- **What the table's version empties is made again at nearly every call site of a pass that
  registers classes** (2026-12-22; the native binary's samples, `--enable-monitoring=jfr`, of
  the Spring Boot example's Worker: the first pass 43.7 s, the kept one 10.7 s): `bodies`'
  found bodies 5.0 s, `madeUnder` 3 s (2.3 s in it and the table's iterators: it walked the
  table whole to reach the classes added since), `implementation` 2.3 s, `heldIntrinsics`
  2.1 s, `searchesClasses` 1.5 s; and the library's resource asked for each new name 1.4 s
  (`Class.getResourceAsStream`, slow in an image), the parse of the library's files 3.6 s.
  Kept: `heldIntrinsics` follows the intrinsic classes' own changes (`JavaClasses.intrinsics`:
  one registered, taken out, found held) and `madeUnder` reads the classes registered and
  made since from the table's end (`registeredSince`, `madeSince`): the first pass 33.6 s
  by the same samples (its thread's CPU 44.5 -> 33.5 s; `bodies` 2.8 s, which asks
  `madeUnder`), the same bytes.
- **A call's bodies stand while as many classes are made under its receiver, and a sweep
  passes by the bodies behind it** (2026-12-23). `bodies` keeps what it found by receiver
  and method with the length of the receiver's list of `madeUnder` (`Found`), emptied where
  `madeUnder` walks the table again (`madeUnderWalks`: a class's supertypes changed, one
  taken out). Between two walks the lists only grow, and what a body is read off -- a
  class's methods, `isAbstract`, the classes above it -- is its declaration's: the members
  an intrinsic class is given later (`JavaIntrinsics.meets`) are no body of a made class
  (`isMade` leaves intrinsics out, `implementation` reads the methods of the classes above
  and an interface's defaults). `lowerReached` starts a sweep past the reached methods and
  used classes the sweeps before went over (`sweptMethods`, `sweptInits`): each was lowered,
  or is one no sweep lowers (a local class's, an abstract method, one of a class a JVM
  refuses to link, none of which it ceases to be). A body given back (`lowerAgain`) starts
  the next sweep at its place (`sweptPlaces`), a class taken out (`JavaClasses.withdrawals`:
  the places move) at the first, and a sweep with bodies marked for the class objects found
  since (`reflecting`) goes over all. `searchesClasses` ends its walk at the count that
  answers. `-Drontolisp.java.walks-always` goes over every body and finds every call's
  bodies again: the same forms in as many passes, `Lowered.walks` the count
  (`JavaLoweringTest#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches`).
  - Counts of the Spring Boot example's first pass (the Worker): bodies found 146,579 ->
    51,691 (the kept pass finds 20,564), `implementation` asked 1,065,019 -> 329,514 times,
    235 sweeps over 4,949,474 methods and 889,348 classes -> 719,367 and 132,126, the table
    walked whole for `searchesClasses` 1,462 times -> not once past its 64th made class.
    The pass's thread CPU by the native binary, the two started together in three
    rounds: 29.5 -> 26.6 s (load 24 falling to 17), 49.0 -> 44.2 s (95 to 56), 33.9 ->
    30.0 s (55 to 32). The same forms (a digest of the forms `Java.read` answers): the
    Worker and the component, and the 43 lowerings that the legs of the 23 Java examples
    and nine closed outputs of theirs differ by; the same bytes by the binary before and
    after: the Worker's module in the three rounds, and the 73 outputs of those legs (JVM
    classes, modules, components).
  - **Trap: a JVM does not show a first pass's seconds**: 28.7 and 29.4 s of thread CPU
    before and after in a JVM, whose first pass is code not compiled yet; the binary's
    samples and its thread's CPU are the measure.
- **Measured** (the Spring Boot example's Worker, compiled by the CLI as the pom's `worker`
  execution, byte-identical to the plugin's; 64 cores, load 5-10; JFR's method tracing,
  `-XX:StartFlightRecording:method-trace=am.ik.rontolisp.java.JavaLowering::program;...`):

  | | passes | the passes s | `Java.read` s | backend s | compile |
  | --- | ---: | ---: | ---: | ---: | ---: |
  | before | 10 | 5.8, 17.6, 18.6, 18.1, 12.9, 10.0, 14.0, 11.4, 11.1, 11.8 | 134 | 53 + 76 | 6:19 |
  | after | 3 | 39.4, 13.0, 9.9 | 65 | 89 | 4:36 |

  `mvn package` of the example, both executions, measured the same way: 12:30 -> 8:18 min, 7.2 ->
  6.1 GB RSS. The component's `Java.read` 190 -> 108 s (its passes 136 -> 62; the rest is the
  resumable rewrite of the kept pass), its backend 64 + 99 -> 104 s; the Worker's `Java.read`
  121 -> 51 s, its backend 49 + 73 -> 90 s (the member table's cut, "Keeping a defun bounded" of
  [wasm-function-body-size.md](wasm-function-body-size.md)). The component 28,719,368 ->
  28,700,685 B (gzip -9 5,689,128 -> 5,663,985), the Worker 8,340,626 -> 8,335,643 (2,862,492 ->
  2,847,545).

  Methods lowered by pass, after: 43,613, 43,747, 43,747 (before: 2,757 .. 43,746). Of pass 1's
  39 s, the functions over the class objects take 15.6 (`generatedFunctions`, eight rounds:
  each reaches bodies, 24,143 in the second, that ask for more class objects); the kept pass
  makes them twice, 2.0 s. `JavaClasses.written` read every file of the table for each
  annotation interface on every round, an eighth of those functions: it reads each file once.
- **What the second pass found** (2026-12-15: 21 changes) the first finds (2026-12-16), each
  traced by `JavaClasses.changed()`'s caller and the body being lowered (`StackWalker`), the
  bodies and static initializations each pass lowered first, and the facts each pass added
  (class objects, declared classes, forwarded lookups): a format's argument classes
  (`Conversions.more`'s questions), the controller (`lowerTrees`), a formatter's ISO forms
  (`wantedField`), `Proxy.isProxyClass` (a proxy class), jspecify's `NonNull` through
  `Nullness` (an annotation a class object can carry), what `AnsiOutput.detectIfAnsiCapable()`'s
  `Method.invoke` runs over the class objects found later, `Class.forName`'s initialization of
  what it finds (85 interfaces' static initializations), `ExceptionInInitializerError.of` from
  the initialization, the order of the static initializations (`dispatching`), and
  `annotationsRead` set by the functions over the class objects made after the entry, in the
  entry's file (the unit is put back).
- **Measured** (2026-12-16; the Worker by the CLI, `--dump-ir`, the start-up image off; JFR
  method tracing, back to back under one load, 7-9):

  | | passes | the passes s | `Java.read` s |
  | --- | ---: | ---: | ---: |
  | before | 3 | 38.6, 12.8, 9.7 | 64 |
  | after | 2 | 40.1, 10.2 | 53 |

  What the first pass costs more: the rounds over the class objects run again after the entry
  (2 or 3, 13-16 s in all), the order of the initializations is decided twice (1.4 s each), the
  reflective bodies are lowered again as the class objects grow (1.8 s), 1,300 bodies are
  lowered twice; `madeUnder` kept up to date takes 2.6 s less. `mvn package` of the example
  (both executions, JFR as above): 8:04 and 9:03 min (6.0 and 6.1 GB RSS) before, 8:10 after
  (5.3 GB), under loads of 4 to 37 -- the machine's load moves it more than the lowering's 4 to
  11 s an output: the Worker's `Java.read` 50 and 52 s before, 49 after (its passes 48.6 and
  51.0 s, 47.8); the component's 108 and 143 s, 104 (its passes 61.5 and 87.0, 56.0).
  The outputs (raw / gzip -9; the corpus of `examples/java` and the size report's Java Workers by
  the CLI, 31 modules): 22 the same bytes; smaller `spring-di` -415 / -1,427 (at
  `optimize=size` -405 / -889), `rest-controller`'s Worker -742 / -1,404, `mvcfn` -14 / -54,
  `logging` -5 / -382, the HTTP client -1 / -78; larger raw `shiori` +78 (gzip -51) and
  `hello-mvcfn`'s Worker on Spring Framework +32 / +1,812. By `mvn package` the Spring Boot
  example's Worker 7,682,129 / 2,619,357 -> 7,681,929 / 2,617,868, its component 27,600,809 /
  5,431,392 -> 27,601,160 / 5,425,134, `spring-boot-runtime-hints`' component 27,512,018 /
  5,425,817 -> 27,512,619 / 5,419,355. The definitions are the same (`hello-mvcfn` on Spring:
  13,375 defuns, 18,975 forms each); the first pass finding more, the kept pass's order and the
  numbers of the JDK's members it uses are another ("Trap: the kept pass's output follows the
  history of the passes" below).
- **Trap: the kept pass's output follows the history of the passes**: it lowers
  `classes.reached` and walks the class table in the order they were first met over all
  passes, so a change to what a pass finds reorders the output of every program lowered more
  than once; only a program of one pass keeps its bytes. Rejected: an order the kept pass
  makes by its own walk from the program's classes: the bodies of one call are taken in the
  table's order of the classes made under it, so such a walk inherits the order it starts
  from; a canonical order (by name) reorders every program, one pass or not.
- **The reordering, measured as a size lever** (2026-12-15: the Java examples' `mvn package`
  and the size report's Java Workers, before and after the in-pass reach): the Spring outputs
  smaller -- `spring-boot-webmvc`'s component -18,683 B raw / -25,143 gzip -9, its Worker
  -4,983 / -14,947, `spring-boot-runtime-hints` -20,386 / -23,399, `rest-controller` -1,086 /
  -5,887 (its Worker -3,116 raw, +371 gzip), `spring-di` -130 / -6,636 (the component -241 /
  -7,671); every other output within 60 B raw and 1 KB gzip either way. Larger raw:
  `reflection` +25 / +41, `jdbc` +14, `mvcfn` +2, `hello-servlet-one-source` +28,
  `hello-session-one-source` +36; larger gzip: `shiori` +777, `logging` +115 to +171,
  `mustache` +35 / +41, `java-http-server` +30, `shop` +4 / +15, `java-calls-rust` +6. The
  definitions are the same (`reflection`'s IR, 1,701 each): their order is the difference.
- **Trap: a call lowered before a class it names was taken out** (`withdrawn`: a class a JVM
  refuses to link, found where its code is first lowered) is a statement the next pass lowers
  as throwing, yet `reachMade` reached the body of a class made after it for that call: the
  Spring Boot example holds `AspectJAnnotation.getPointcutExpression()`, which no pass reached
  before. Rejected: leaving out the calls noted before a withdrawal: five passes again (pass 1
  takes classes out all along), and other such bodies still.
- **A pass whose table changed makes no form it finds nothing by** (`discarded`): its forms
  are thrown away, what it finds is not. Left out: `Object`'s functions' search
  (`objectSearch`, `defunBodies`), `interfaceTest` past its `tag`, `%array-of`'s arms where
  the objects are lazily made, `program`'s assembly of the forms.
  `-Drontolisp.java.forms-always` makes them all: the same forms in as many passes
  (`JavaLoweringTest#theSameSourceLoweredTwiceGivesTheSameForms`; with `objectFunction`'s
  `reach` left out as well, a pass more there and another IR in each of the six Java
  examples tried).
  - **Trap: most makers of forms find something too**: `library(..)` in `placed` reaches
    `Method.linedAll`, `Class.made`, ...; left out, the kept pass reaches them later, in
    another order ("the kept pass's output follows the history of the passes").
- **In a pass thrown away an arm of a class object stands while nothing it reads moved**
  (`standing`, `Part`, `making`; 2026-12-23): the functions over the class objects are made
  again while they reach more, 15 times in the first pass of the Spring Boot example's
  Worker, and an arm made again over the same facts finds what it found, which is all such a
  pass keeps. What an arm reads is of three kinds:
  - of the whole program (`making`): the members of `Class` reached, `Asked`, the kinds of
    tables made, the methods of reflection's own classes reached, whether annotations are
    answered in full, their base, and `JavaClasses.facts()`, the version less the changes that
    only add to the table (`grown()`: a class registered or made, a member, a lambda's
    interface, what is declared of a class). One of them moved, every arm is made again.
  - of its class and the classes above it (`ClassFacts`, `moved`): what metadata declares of
    it, whether reflection answers its members or a row of the JDK's does, how many members it
    has, a lambda made for it or for an interface under it. One moved, its arms and those of
    the classes under it that read it are made again.
  - a count of the pass's own (`stamp`): the constructors held of a JDK's class.

  A kind of arm the table below gives a reading of the whole table (`classObject`,
  `classOfFunction`, `classModifiersFunction`, `arrayOfFunction`, `classProxyFunction`) is made
  every time. An arm that stood reaches nothing again, so what an arm notes for the pass beside
  what it answers (`jdkMembers`, `ownUses`, a line of a text) is noted from the answer, outside
  `standing`. A wrong `standing` cannot make a wrong form -- the kept pass makes every arm --
  but another order of the output or a pass more; `-Drontolisp.java.arms-always` makes every
  arm: the same forms in as many passes, `Lowered.arms` the count
  (`JavaLoweringTest#theSameSourceLoweredTwiceGivesTheSameForms`).
  - That Worker's arms: 502,020 made -> 200,710. Its first pass by the native binary, two
    binaries started together: main-thread CPU 42.6 -> 32.0 s (load 56-80), 47.9 -> 33.7 s
    (load 90-111). The same forms (a digest of what `Java.read` answers) and the same bytes:
    the 73 legs of the Java examples and their closed outputs, the Worker, the component.
- **What the tables over the class objects read** (read off the source, 2026-12-20):

  | the arm | reads, past the declaration and what of `Class` is reached |
  | --- | --- |
  | `classObject` | `testsByClass`, `reachKept`, `enumConstants`, `universes` |
  | `classOfFunction` | `classOfs`, `made`, the held intrinsics, `classedLambdas` |
  | a program's or library's class in `classMemberFunctions`, `classMembersFunction`, `classConstructorFunction` | `declared` (`reflected`, `runs`), `ownLined`, `memberKinds`, `Asked`, `proxies.membered`, the bodies of what `invoker` calls |
  | a JDK's class there | `held`, `named`, `jdkTabled`; `inProgram`: `reached`, `intrinsicsCalled`, `loweredMethods`, the bodies (`made`, `hierarchy`); a static field: `used` |
  | `classGenericFunction`, `classAnnotatedFunction` | the members of reflection reached, `memberKinds`, `ownLined`, `declared` |
  | the annotations' | `annotationsInFull`, `ownLined`, `declared` |
  | `classModifiersFunction` | the superclasses of the whole table |
  | `arrayOfFunction` | `listsInterface`: `nativeReflection`, `classValues` |
  | `classProxyFunction` | `proxies`, the metadata's lists, the types reached |

- **A tree parsed is kept for the table made in the first's stead** (`JavaParser.Trees`),
  each parse of a file a tree of its own within a table: what a table knows of a tree it
  knows by identity.
- **A look-ahead's failed guess is one exception, made once** (`JavaParser.GUESS_FAILED`,
  2026-12-23): the five look-aheads that answer no where the grammar does not fit (a method,
  a declaration, a pattern, a cast, a referenced type) caught a `LispReadException` made for
  each failed guess, its position a scan of the source up to the token
  (`SourceLocation.at`) and its stack trace filled in: 102 samples of 10 ms under
  `JavaParser.error` in the Spring Boot Worker's compile by the native binary, a fifth of the
  parser's. While one runs (`speculating`) a syntax error is that one exception without
  either, which the look-ahead reads nothing of; outside them an error is as it was. In the
  same compile after: none.
- **Many annotation classes foreseen** (`JavaClasses.foreseesAnnotations`,
  `annotationClasses`): where the metadata of the source tree and of the source path's
  directories has 64 reflection entries or more, the first pass writes annotation classes
  under `Annotations.Base`, and the program is lowered again without it where it wrote fewer
  than 64. Entries and annotation classes: the Spring Boot example 433 and 1,060,
  spring-proxies 102 and 383; rest-controller 8 and 236, spring-di 1 and 145, hello-mvcfn on
  Spring 5 and 59, the other Java examples at most 3 and 5. Below 64 entries the pass
  decides where the class objects' annotations are about to be made (`annotations0`
  reached): the holders of the class objects write a class for each runtime annotation they
  carry, a plain marker one for its type -- a lower bound, so the base is never chosen where
  fewer than 64 are written. At 64 or more the pass goes on under the base from the first
  annotation class, as one that foresaw them would (`classes.annotationsBase`; the rebuild
  is under the base the count calls for). Lower bounds: rest-controller 122, spring-di 80,
  hello-mvcfn on Spring 41. Measured 2026-12-21 (base `84a7965e9`, concurrent runs,
  the passes' main-thread CPU): rest-controller 26.98 and 26.70 s (4 passes) -> 23.17 and
  22.73 s (3 passes; -3.8, -4.0 s), spring-di 28.44 and 20.65 s (3 passes) -> 19.26 and
  17.08 s (2 passes; -9.2, -3.6 s; 16.70 -> 13.39 and 32.07 -> 25.37 s at loads 86-150). What
  is saved is the rebuild's warm preamble; the first pass's cold preamble is paid once either
  way. The same bytes: the 33 programs of the corpus (raw, SHA-256).
- **Measured** (2026-12-20; the Spring Boot example's Worker by the CLI, the passes'
  main-thread CPU, two runs each in turn, loads 8-22): 59.35 and 52.97 s -> 45.86 and 45.17 s
  by the forms left out, the trees kept and the walks below, -> 40.39 and 41.43 s with the
  annotation classes foreseen (3 passes -> 2); `generatedFunctions` 22.6-23.9 -> 14.0-14.1 s.
  shop 0.99 -> 0.97, mustache 1.91 -> 1.87 (medians of 11). The same bytes (raw, gzip -9,
  SHA-256): the 33 programs of the corpus, rest-controller's `WebMvcApplication`,
  spring-proxies' Worker, the example's IR, Worker (5,040,937 / 2,456,277) and component
  (26,842,947 / 5,319,437).
- **A walk of the table, or of a class's methods, for each class object** was much of the
  rounds (JFR): `classModifiers` (the table for each enum and record), `classOfFunction` (the
  table copied and sorted for each of 138 `classOfs`), `declaredMethodList`,
  `classAnnotationFunction` (the objects for each annotation of a JDK's class). Each is an
  index made once a call, or kept while the class has as many methods.
- **A question every call asks is answered by its method** (2026-12-23): `reach` and `uses`
  read a mark of the method and the class (`reachedIn`, `usedIn`) before the set, and
  `answers`, whether reaching a method can move an answer (`lowerAgain`), is a fact of the
  method. What a reflective call runs of a class (`Run`) is kept while what metadata declares of
  the class, its members and whether a call gives arguments stay.

## The flow (2026-11-17, j77)

**What a compiler decides from the flow is decided after the lowering, per class, over the
tree (`JavaFlow`), as a compiler's flow analysis follows its attributed tree:**
reachability (JLS 14.22), definite assignment and unassignment (16), effective finality
(4.12.4), the checked exceptions a body throws (11.2, "Checked exceptions" below). A
top-level class is flowed whole after its lowering, as a compiler types it whole first: an
error of typing in a later member comes ahead of any flow error. A library class is not
checked. Reported as javac 25 answered 41 probes: the first
problem of the first kind (reachability, assignment, exceptions, captures), each kind in
javac's order over the classes and members (`JavaFlow.problems`; a method written ahead of
a constructor first, a local or an anonymous class where the walk around it meets it); a
class with an error of typing gets no flow, one after a flow error is not flowed, so the
first error is all that is reported.

- **The walk mirrors javac's analyzers** (`might be assigned in loop`, `not initialized in
  the default constructor`) over what only typing knows, which the lowering records by node
  identity (`JavaFlow.Facts`). A condition the lowering has not met yet is no constant to
  `exits`, which can only make a statement look like it completes.
- **Rejected: following assignments inside the lowering**: a lambda's body is lowered per
  overload candidate and again for its type, a switch expression twice, initializers once
  per constructor, methods before initializers, so what one pass assigned was neither one
  path nor all of them.

## Type parameters (2026-11-17, j70)

- **Erased, and typed through** (`JavaTypes.memberType`): only the conversions reach the
  forms (a `T` that is `Integer` unboxes where an `int` is wanted); a method's name has its
  erasure. A pattern naming a generic class with no argument takes what the static type
  settles (`JavaTypes.refine`).
- **An override through a type parameter is ONE dispatch entry, no bridge** (`signatureIn`).
  Rejected: bridge functions (a function more per override and a call more; the cast a
  bridge adds, failing on a polluted heap, is stated in `deviations.md`).
- **A wildcard is captured where a member is read through it**, projected back (`upward`):
  `? extends T` takes no value but `null`, `? super T` a `T`; a field written through one
  takes `CAP#1`, named as javac names captures (`JavaTypes.diagnostic`).
- **A type of an inner member class carries the arguments of the classes around it**, after
  its own (`JavaClass.allTypeParameters`): `Stack<String>.Cell`, `s.new Cell()` and
  `new Cell<>()` give `value` the type `String`. Rejected: an `outer` component of
  `ClassType` (every relation would learn a second list; javac's `allparams` is this
  flattening). javac's errors: `cannot select a static class from a parameterized type`,
  `improperly formed type, some parameters are missing`, `type arguments given on a raw
  type`, and against a parameter's bounds (`JavaClasses.withinBounds`; a wildcard not
  checked) `type argument String is not within bounds of type-variable T`.
- **An intersection is a type variable no declaration names** (`JavaTypes.intersection`):
  members and subtyping come from its bounds; `(A & B) x` casts to each in turn; a lub of
  several least supertypes is their intersection, the class first (`Record & S`). A lambda
  cast to one is made for an interface extending each (`JavaClasses.intersection`, named by
  the names joined by `&` so a session finds it again), an instance of each by the tagging
  of "Lambdas" below. javac's errors: `INT#1 is not a functional interface`, `bad
  intersection type target` (a class but `Object`), and for lambdas in a conditional or a
  switch in a cast `lambda expression not expected here`.

## Inference (2026-11-17, j70)

One `JavaTypes.Inference` per candidate: what each type parameter IS (`exact`), is ABOVE
(`lower`: an argument's type) and is UNDER (`upper`: the target); resolved exact, else the
lub of the lowers, else the one upper under every other and under the declared bounds that
name no variable of the call (JLS 18.1.3, 18.4: `Object a = f(null)` for
`<V extends Number> V f(Class<V>)` makes `V` a `Number`, not an `Object` out of its bound;
java-spec `a-type-argument-is-found-from-the-arguments-the-target-and-the-lambdas`), else an
upper, else OPEN.

- **A method's type parameter bounded by its class's is read on the type called on**
  (`Inference.site`, `JavaTypes.bindings(site, owner)`): `<U extends S> Junction<U>
  and(..)` called on a `Junction<Method>` is under `Method` (Byte Buddy's
  `ElementMatchers.isDefaultFinalizer`; it was `inferred type does not conform to upper
  bound(s)`). Pinned: java-spec
  `a-type-argument-is-found-from-the-arguments-the-target-and-the-lambdas` (`word`).
- **Order** (`resolve`): the arguments that are no lambda, each lowered ONCE with no target;
  the phases; the most specific; then the lambdas and method references, once the types
  they TAKE are known (`returns`).
- **OPEN variables stand for the inference a compiler finishes from the target**: a
  parameter nothing spoke of converts to and from every type; a call that is an ARGUMENT
  leaves open what only its own arguments said (`flexible`: `best(listOf(a, b))` needs
  `Node<Integer>` where `listOf` alone finds `Leaf`), a parameter only an upper bound speaks
  of too: fixed at that bound, YAVI 0.18.1's `fromMapReversible` is `cannot be applied to
  given types` (`List.of` finds the lub `ReversiblePart<?, ?>`; `Booking` 983,445 B either
  way). Rejected: lowering an argument again with its parameter's type (exponential in the
  nesting depth; the switch expression's two passes are bounded) and javac's joint
  inference of nested calls (JLS 18.5.2; the forms depend on no type argument, only the
  conversions do).
- **What the call an argument is given to says of its type parameters** (JLS 18.5.2.1, in part;
  2026-12-23; until then `stream.collect(toList()).get(0).length()` was `Object.length() is not
  supported`):
  - an open variable met at a type is above it (`tie`, `settles`): the `? super String` of the
    `collect` of a `Stream<String>` makes `toList()`'s `T` one; in the value of a call that is
    no argument it is that type, unless the target wants another (`JavaTypes.least`);
  - an argument that lowers but settled on a type naming a parameter nothing was said of
    (`Inference.unsettled`: a lambda or a `Type::name` took it by default, or what was made for
    `C extends Collection<T>` holds it) waits for its parameter's type where one candidate has
    the arity (`Waits`): `collect(toCollection(TreeSet::new)).first().length()`. A call that then
    fails is resolved as before, so nothing that lowered is refused;
  - a type the value is wanted as that the arguments contradict is dropped (`untargeted`, once a
    chain): it says what a parameter is under, not what it is (`Object o =
    s.collect(groupingBy(f, TreeMap::new, counting()))`).
  - No program's forms change but one's that was refused: 95 programs (the Java examples,
    Spring's too) byte-identical at default and `size`, +2 % of CPU time to compile them.
  - Left: `List<Object> o = s.collect(filtering(p, toList()))` (`toList()` learns the `Object`
    only through `filtering`'s `R`), and a block lambda's `return new
    TreeSet<>(comparing(s -> ..))`.
- **A parameter an argument gave a value for takes what a lambda beside it gives** (JLS
  18.5.2.2; `returning`): `pick(new Round(1), () -> new Flat(2))`. The body is lowered against
  the type found, then against none; the other way round where that type is a `Byte`, a `Short`
  or a `Character`, which would narrow a constant (`kind(() -> 1, 'c')` is an `Integer`). What a
  lambda writes its parameters as is said before any argument that waits is lowered.
- **An exact method reference says what the function takes** (`exact`, JLS 15.13.1);
  `this::name` is exact in a generic class too, its receiver bound (else
  `PropertyView.of(this::write, ..)` in YAVI's `ObjectInputValidator.Reversible<X>` erases
  `X` to `Object`), one inherited from a generic superclass not.
- **A reference through an expression or `super` takes a count of parameters only where a
  method of that name does** (`takes`, `searched`; 2026-12-13): the expression is lowered once
  for its type and what that made is dropped (as `givesNothing` lowers a lambda's body).
  Before, every count passed, so `pick(Supplier)` beside `pick(Function)` was ambiguous for
  `helper::one`. Pinned: java-spec `a-method-reference-is-the-lambda-calling-the-method`
  (`picked`).
- **A call that is an argument and fails without a target waits** (`mayNeedTarget`,
  `Late`) for its parameter's type after the inference: with several candidates, tried
  against each, the most specific by subtyping; for a variable arity parameter, against the
  array first only where it lowers there (else `Map.ofEntries(Map.entry("a", s -> s))` is
  `cannot infer type-variable(s) V`); against what the target says through the
  candidate's return type (`tried`; else
  `new PriorityQueue<>(Comparator.comparingInt(p -> p.rank()))` is `Object.rank() is not
  supported`); and a call is resolved once more with its lambda-holding arguments waiting
  (`Waits.lowered`; failing again, the first error stands). A failure marks each, or an
  argument left unsettled (above), so a program that lowered keeps its forms and its cost, and a
  failing path pays one more lowering of the call's lambdas, linear in the nesting depth.
  Rejected: lowering every such argument twice.
- **A lambda for a parameter typed by the call's type variable waits** for it
  (`pick(() -> "p", () -> "q")`); found by nothing, javac's `cannot infer type-variable(s)
  T`. So do a conditional and a switch expression of lambdas, an arm that is no lambda
  lowered as the type (else `cond ? () -> x : null` is `cannot be applied to given
  types`). An open variable is a reference type (`JavaTypes.takes`): no `T[]` is an `int[]`
  (JLS 4.10.3), so between `<T> f(T[])` and `f(Object)` a primitive array picks the second,
  and alone it is `cannot be applied to given types` (`Inference` in the corpus, `which`). Each value given is checked against the target (`conflict`): `List<OPEN>` does
  not hide a `new ArrayList<Integer>()` beside it for a `List<String>`. An array's element
  type is not captured (`lowerBound`).
- **What the collectors needed**, found by probes of
  `collect(groupingBy(.., mapping(.., toList())))` (`Gathered` in the corpus): an argument
  lowered late captured as one lowered early (`deferred`); under captures of one
  `? super T` is `T` (`Inference.resolved`); an exact type told through a declared bound
  (`incorporateExact`: `M extends Map<K, D>`); an open variable of an argument's type the
  parameter it stands at (`tie`: `collectingAndThen(toList(), l -> ..)` gives the lambda a
  `List<String>`), and one met at a `? super T` is `T` wherever else the value's type names
  it (l22: `toMap(M::getName, Function.identity())` under `collectingAndThen`).
- **A constructor reference made for a parameter its declared bound speaks of takes the
  bound, its parameters found, as its target** (`Inference.foundBound`; JLS 18.2.1:
  `LinkedHashSet::new` for `C extends Collection<T>`, `T` found, makes a `LinkedHashSet<T>`).
  `collectingAndThen(toCollection(LinkedHashSet::new), Collections::unmodifiableSet)` wanted
  as a `Set<Entry<..>>` (Spring's `ReadOnlyHttpHeaders.headerSet()`) was `inference variable
  R has incompatible bounds`: the constructor's open element type grounded to `Object` in the
  finisher. The eager pass still fails; the retry with the argument waiting finds `T`.
  The expression a lambda gives there has the same target (`found`: `() -> new
  TreeSet<>(comparing(s -> s.length()))`), and both come after an argument that waits and says
  what the bound names (`boundUnfound`: `groupingBy(f, TreeMap::new, toCollection(..))`).
  Pinned: java-spec `a-collector-gathers-..` (`own()`: `held`, `sorted`).
- **A creation with `<>` compares its constructors with the class's type parameters among
  each one's own** (JLS 15.9.3; `resolve`'s most specific, `inferred`):
  `new HttpEntity<>(HttpHeaders.EMPTY)` picks `HttpEntity(HttpHeaders)` over
  `HttpEntity(T)`, where it was `reference to HttpEntity is ambiguous`. Pinned: java-spec
  `an-overload-is-chosen-..` (`OverloadsBox`).
- **A type variable in scope is never the one a call finds** (met by YAVI's schema
  example): the inference's variables are the callee's type parameters, so
  `nest(List.of(value), depth - 1)` in `<T> List<T> nest(T, int)` would solve `T` by a type
  made of `T`. A method's type parameters are types of their own in its body
  (`Method.inside`), a `<>` creation's fresh (`diamondArguments`); two captures share the
  variable both are under (`JavaTypes.above`). Rejected: fresh variables for the callee at
  every call (the `Method` keys `reached`, the effects and the names; every reader of its
  types would need the view).
- **A lambda's shape picks among overloads** (its parameter count, whether its body gives a
  value); a body that is a call is asked whether it gives nothing (`givesNothing`) only
  where several candidates remain and the lambda writes its parameter types or has none, as
  the language does. A call applying only by the unchecked conversion of a raw argument is
  told no target and gives the erasure (JLS 18.5.2; "A raw argument, `Stream.toList()`, the
  digits and the members met").
- **The errors are the compiler's first lines**: `incompatible types: inference variable T
  has incompatible bounds` (one type given) or `inferred type does not conform to upper
  bound(s)` (several) -- matched on eight programs, not derived --, `cannot infer type
  arguments for Box<>`, `method m in class C<T> cannot be applied to given types;`, `no
  suitable method found for m(..)`, `reference to m is ambiguous`, `bad return type in
  lambda expression`.

## Lambdas (2026-11-17, j70)

- **A lambda is a function** for any functional interface (`functional`). A raw constructor
  reference to a generic class given type arguments is javac's `invalid constructor
  reference`, with `<>` `cannot infer type arguments`; a method that is not generic ignores
  type arguments written (JLS 15.12.2.1).
- **An anonymous class made with `<>`** extends the type the creation finds
  (`anonymousType`), refused as javac refuses where that is a capture (`cannot infer type
  arguments for G<>`); every non-private method it declares overrides one (JLS 15.9.5;
  `method does not override or implement a method from a supertype`). As an argument it
  waits for its parameter's type (`anonymousDiamond`; with no target it would extend
  `ArrayList<Object>`); one the expected type cannot be by its class is refused before its
  body (`incompatible types: cannot infer type arguments for HashMap<>`), so
  `order(Runnable)` beside `order(Comparator<String>)` is not taken. A creation finding
  another supertype lowers it again (`inferredLowerings`), else the candidate tried first
  (`total(Object)` beside `total(List<Integer>)`) would fix it. Rejected:
  `classes.changed()` (every pass tries the types in the same order, so the passes would
  never settle).
- **Of two candidates whose parameters are functional interfaces, a subtype is the more
  specific** (JLS 15.12.2.5), before the rule of what each returns: else
  servlet-httpserver's `filter(String, Filter, ..)` takes a lambda meant for
  `filter(String, FilterHandler, ..)`. java-spec
  `a-type-argument-is-found-from-the-arguments-the-target-and-the-lambdas` (`checked`).
- **Measured: `functionp` first is kept** (2026-11-17; 20,000,000 calls through one
  interface, the lambda a function / a structure holding it): JVM 0.76 / 1.57 s, wasm
  1.35 / 1.41 s. **A structure only where the program can tell**: an interface's lambdas
  become `Iface$$Lambda` structures (`taggedLambdas`), the program lowered again, when an
  `instanceof` or a cast asks for an interface some lambdas are and others are not, or when
  they would not run the same body for a method (a default overridden below, one's own
  method another's default), where a bare function would run the wrong default silently.

## Boxes (2026-11-17, j70)

- **A boxed `long` is `(number . :long)`** (a `byte`, `short`, `float` with its keyword;
  `%java-long-p`); no other value of a program is a cons, so `Integer` and `Long` differ by
  `equals`, `hashCode`, `getClass()`, a pattern switch and as `HashMap` keys. Rejected: one
  value for both (j68: `case Integer i` took a `Long`, silently) and a structure in
  `java.lisp` (the pruner keys a bundled structure by name, `.kb/library-defun-pruning.md`;
  a cons needs nothing).
- **Unboxing tests for `null`** (`%java-null-unbox`: `NullPointerException`), a literal
  not. **`==` of two boxes compares the values**: the language promises it from -128 to 127
  and allows it elsewhere (`==` of two strings: "The library" below).
- Measured 2026-11-17, before / after the two (a 1,000,000-element list summed 20 times,
  30,000,000 unboxings): `List<Integer>` JVM 2.47 / 2.75 s, wasm 9.95 / 9.60 s;
  `List<Long>` JVM 9.85 / 10.35 s, wasm 32.90 / 41.14 s, owned by the `long` arithmetic
  (with j72's `long`, `ListLong` JVM 5.14 -> 1.44 s, wasm 28.02 -> 1.35 s); `Fib`,
  `WrapInt`, `Sieve`, `WrapLong` unchanged in time and wasm bytes.

## Warnings (2026-11-17, j86)

A JDK 25 source launcher prints a program's unchecked warnings on standard error before it
runs (it compiles with `-Xlint:unchecked`); so does the front end, byte for byte on the
measured programs.

- **Where**: a `CompileWarnings.note`, never counted (`--warnings-as-errors` is about Lisp
  forms), at most 100 as javac; the interpreter before the program runs, a compile (`-o`,
  JVM and wasm alike) once as it reads the source, the compiled program nothing (as a
  `.class` javac made), a session none. Sorted by file and position (`JavaWarnings`), as
  javac's attribution order came out on every program tried.
- **What**, at javac's caret: `unchecked call to add(E) as a member of the raw type List`,
  `unchecked conversion` (for an argument `unchecked method invocation` at the call),
  `unchecked cast` (none for an intersection, as javac), a raw type's field written,
  `Possible heap pollution` and `unchecked generic array creation` but under
  `@SafeVarargs` (the library's methods carry it as the JDK's do), with javac's `where`
  lines; for a raw argument, "A raw argument, `Stream.toList()`, the digits and the members
  met". `@SuppressWarnings("unchecked")` silences its declaration's span
  (`JavaParser.suppressed`); `"all"` suppresses nothing: JDK 25's javac still warns under
  it (measured).
- **The library follows the JDK where a message names it**: `List` and `Set` redeclare
  `add(E)` and `addAll(..)`, so `raw.add(x)` names `List`, not `Collection`. Not warned: a
  raw value returned from a lambda body, a conditional's arms, a method reference through a
  raw type, an override whose return type converts unchecked; no other category
  (`[removal]`, `[deprecation]` ...) (`deviations.md`).

## The library (2026-11-17, j71)

- **The split.** INTRINSIC: `Object`, `String`, `StringBuilder`/`StringBuffer`, `Number` and
  the five boxes, `Math`, `System`, `IO`; SOURCE: everything else, a `native` method a form
  (`JavaIntrinsics.NATIVES`). An intrinsic member is a form of the host where the host has one
  and Java in `rontolisp.internal.Support` where it throws a library class that is none of
  `RAISED` or walks text (`Support.appendRange`): one more class in `RAISED` costs every
  program with a `catch`. An intrinsic class implements a source interface (`Comparable`,
  `CharSequence`, `Appendable`) and has the members naming a source class once a program names
  it (`Library.implemented` / `meets`), looked for by name first (`JavaIntrinsics.named`) so
  that `"abc".subSequence(0, 2)` resolves in a program naming no `CharSequence`.
- **Measured both ways before choosing** (`ArrayList` as an adjustable vector, j68, against
  Java over `Object[]`, ns an operation): wasm `add` 11 / 46, `get` 17 / 24, the enhanced
  `for` 16 / 50 to 65, `set` 32 / 35; JVM `add` 66 / 75, `get` 5 / 6, `for` 6 / 16 (34 with
  every loop in one `main`: the JIT, not the form), `set` 10 / 7; the same shapes hand-written
  in Lisp cost the same. Source was chosen: only it finds a key by a program's
  `equals`/`hashCode`, lets a program's class be a `List` or an `Iterable`, and keeps the JDK's
  order. Found with it: a Lisp loop of `(setf (aref b i) (aref a i))` is 56 ns an element on
  wasm, so `System.arraycopy` is `replace`; the run-time library stores into a non-string
  vector with `%aset`.
- **Lowered as far as the program reaches** (`lowerReached`): of the source classes only the
  methods a pass CALLED, the static initialization of the classes it USED, and in a dispatcher,
  `%string`/`%equals`/`%hash`, `%class-name` and an interface test only the classes it MADE an
  instance of (`made`; a first instance lowers the program again); the sets persist over the
  passes. A structure is emitted for a made class, the classes above it and one whose predicate
  or slot the forms name. A program's own classes are lowered whole.
- **The jar is asked for a class's source only under a root of the library**
  (`JavaClasses.LIBRARY_ROOTS`, 2026-12-23): of the 14,553 names the Spring Boot example's
  Worker asks for nearly all are the framework's own, 64 microseconds each in a native
  binary's table of resources (0.9 s of the lowering's first pass). A file under a new root
  is not found until the root is listed (`JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles`).
- **A missing member of a library class is refused by name** (`Random.nextExponential()`, whose
  numbers of a seed a JDK draws by tables of its own),
  never `cannot find symbol`. **Decided: a class we do not have never falls through to the
  host's.** Probed 2026-11-17: `java:call` of `TreeMap.put` with a boxed `long` fails on the
  interpreter and the JVM (`LispCons cannot be cast`), and wasm has no `java:`; the front end's
  values are not the host's objects, and such a program would not compile to wasm.
- **`HashMap` keeps the order a program sees**, a JDK 25's
  (`a-hash-map-finds-a-key-by-equals-and-keeps-the-order-a-program-sees`): the hash folded with
  its upper half, masked by a power of two doubling past three quarters, the table made at the
  first `put` (16, or the power of two above the capacity asked); a chain in the order put,
  `compute`/`computeIfAbsent`/`merge` putting AHEAD; a ninth key of a chain (an eighth for those
  three) doubling a table shorter than 64; `putAll` and the copy constructor sizing for
  `ceil(n / 0.75)`, `HashSet(Collection)` for `max(n, 12)`. Not kept: the tree a longer chain
  becomes in a table of 64 or more (below). `Hashtable`: 11 slots, `2n + 1`, a key put ahead of
  its chain, read from the last chain; a copy 11 slots up to five mappings, two per mapping
  above (the one size the JDK's order fits, 2 to 64;
  `a-deque-an-optional-the-utilities-and-the-older-classes`). An unseeded `Random()` need only be
  unlikely to repeat (the specification): ours steps a counter by 2^64 over the golden ratio,
  the clock mixed in.
- **`LinkedHashMap` is a second chain through `HashMap`'s nodes**, through two hooks of
  `HashMap`'s it overrides: measured before choosing, they cost a program with no
  `LinkedHashMap` 39 B of wasm and no time; rejected, a list beside an untouched table, whose
  `remove` must find a key's cell, so every member of `HashMap` would be written again over
  cells. In access order and for `removeEldestEntry` a member a JDK counts as reaching a key
  compares the size before and after (grown: the eldest is asked for; not: the key moves to the
  end); what reaches is a JDK 25's (`computeIfAbsent` answering `null` reaches nothing). Pin:
  `the-linked-collections-keep-the-order-their-elements-came-in`.
- **`==` of two strings is `eq`**; in a program making one, two constants of a text are one
  object (`%java-intern`), the one `intern()` answers. Each is set by a top-level form: the
  corpus's 2,296 inside the initialization form took its JVM method to 65,740 B, past the
  65,535 a method holds ([jvm-method-size-limits.md](jvm-method-size-limits.md)). One such
  comparison anywhere the lowering reaches makes every constant a global: Jackson 3.1.8's
  five (`HashedMatcherBase.matchName` twice, `PropertyName.internSimpleName`,
  `FromStringDeserializer`, `EnumDeserializer._fromString`) made 11,399 of
  `spring-boot-webmvc`, the Worker 8,006,868 B where the same build with none is 7,713,920
  (measured 2026-12-16, not a valid build; on the later tree with a start-up image's three
  levers, none interned is the larger, 7,704,399 / 2,647,860 against 7,691,044 / 2,623,752:
  a literal global costs its `_lit_init` store where a constant costs its `%startup-value`
  one, so a literal per text would gain nothing on wasm). A start-up image keeps of them in `intern()`'s
  table only what something else holds ([startup-image.md](startup-image.md)).
  `new Object()` is `(make-array 0 :fill-pointer 0)`: no other value is a non-string vector
  with a fill pointer.
- **`String.format`** is `%java-format` over the program's `%string` ("java.util.Formatter and
  the conversions a format lacked"); `%f`/`%e` round the SHORTEST digits half up, as a JDK
  (`0.15` at one place is `0.2`). `Double.parseDouble` is exact integer arithmetic then
  `%java-nearest-double`; `doubleToLongBits` is `integer-decode-float`, which loses the sign of
  -0.0 (tested by the reciprocal). `%h` is a branch of `java.util.Conversions.more`: as an arm
  of `%java-format` it was 401 B in every program that formats.
- **`Math` is `%strict-math`**: the same bits on every backend; a JDK's may differ in the last
  digit. `System.exit` is `%host-exit` after `finish-output` (the interpreter has no `uiop` in
  a Java program).
- **The library is Java a JDK compiles** (j79, decided by measuring): javac of JDK 25 takes it
  as a patch of its own `java.base` (`--patch-module java.base=<library>`) with no error -- a
  `native` member and a raw type are Java. The front end does not check the library's accesses
  across packages (javac found a package-private member of `Charset` reached from `java.io`),
  hence `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles` (3 s).
- **A long chain of a `HashMap`: measured, not written** (j79). Under JDK 25 an 11th key of one
  hash code in a table of 64 makes the bin a tree whose root moves to the chain's head, and the
  walk departs from ours; `Double` keys of few digits (their hash codes in the high bits) or a
  `hashCode` of `x ^ y` get there, string and `int` keys never did. The order inside a tree
  comes from the JDK's red-black insertion, its tie-breaks (the identity hash among them) and
  where it links a node: no part of the API, so only derivable from outputs -- the provenance
  rule forbids writing it from the JDK's source. **Decided 2026-11-18 (j87): not derived.** It
  first departs for `Float` keys `i * 0.5f` at 25 keys, `Double` keys at 176 (`i * 100.0`) to
  1,800 (`i * 0.01`), `Long` keys `i << 32` not within 600, and moves with every put: matching
  it is the JDK's tree per bucket through every put, remove and resize, some 250 lines in every
  program with a `HashMap` (a list program is 3.7 -> 25.6 KB for less), for an order the API
  leaves open and keys with no `compareTo` lack even between two JDKs. `deviations.md` names
  the `Float` and `Double` keys.
- **Regular expressions run on the engine the Clojure front end runs on**
  ([regex-engine.md](regex-engine.md): `eval/regex.lisp`, written from the `Pattern`
  documentation and a JDK's answers).
  `Pattern`, `Matcher`, `MatchResult` and `PatternSyntaxException` are Java source whose
  `native` members are the engine's functions; a refusal comes back as a value,
  `(:refused text index)`, for the source to throw (`PatternSyntaxException` holds fields a
  run-time `%java-raise` cannot make). `Pattern.compile` and `String.matches` / `replaceAll` /
  `replaceFirst` / `split` are lowered where called, so the Unicode tables travel only with a
  pattern that may read them (`regexProviders`). A split by a constant text with no operator,
  or one escaped (`"\\."`), needs no engine (`%java-split-text`): `"to be".split(" ")` is
  66,664 B of wasm, by a pattern 251,975 B, by one computed at run time 317,580 B. Its
  occurrences are `search`'s (2026-12-02): a `%java-starts-with` at every position made a
  substring each, 4 % of the JFR samples of spring-di's JVM jar (reflection splitting the JDK's
  member texts under Commons Logging); -14 ms (0.730 -> 0.716 s, median of 25 in turn), its
  Preview 1 -357 B. Positions count characters, as `length` and `charAt` do. Pin:
  `regular-expressions-run-on-the-engine-the-front-ends-share`.
- **`appendReplacement`** as a JDK's, measured: a malformed replacement appends nothing; a
  group number the pattern lacks appends the input before the match and the replacement up to
  the reference, then throws, moving nothing on; a match appended twice is the
  `IndexOutOfBoundsException` of its range. A `Matcher`'s region and `hitEnd` / `requireEnd`:
  [regex-engine.md](regex-engine.md). `usePattern`, `namedGroups`: "What k82 left" below.
- **A program's class named as a `java.lang` source class** (`Iterable`, `CharSequence`,
  `Comparable`, `Appendable`) is refused once the program reaches the library's, so their Lisp
  names stay simple: none of the repository's 156 Java programs and 72 corpus cases declares
  one (counted 2026-11-18).
- **A JDK 25's grids** (the j98 probes): a parse's refusal names a radix that is not ten
  (`Support.parseable`); `parseUnsignedInt` refuses at the digit passing 2^32;
  `Map.entry(..).setValue` says `not supported`.
- **An intrinsic member whose `String` may be `null` says so** (`Builder.nullable()`:
  `IO.readln`, `System.getProperty`); any other's text is concatenated as it is. Unmarked,
  `"x" + IO.readln()` at the end of the input is `x` on wasm and an error on the JVM, where a
  JDK writes `xnull` (the last line of
  `the-standard-input-is-read-as-bytes-and-through-a-reader`).
- **`Character`'s tests are the Unicode tables' on every backend.** The host's `alpha-char-p`
  and `digit-char-p` are full Unicode on every backend now (.todo/269 fixed the wasm side,
  2026-12-22: `isLetter('é')` was `false` on wasm alone), and `upper-case-p` means "has a
  mapping" (`ª`, `ǅ`) rather than Java's `isUpperCase`. The tests read
  the regex engine's table (`%regex-uni-combo`, a running JDK's answers:
  [regex-engine.md](regex-engine.md), "Tables") through `%java-char-combo`, the first 256 code
  points kept in a vector, each filled where first asked from their own runs
  (`%regex-uni-low`, 67 runs): decoding every run (4,709) made a program's first
  `isUpperCase` 36 ms on the JVM, 1.3 ms on wasm and 0.63 s on the interpreter, now 1.7 ms,
  0.03 ms and 0.46 s (2026-12-01; spring-di's JVM start-up 0.787 -> 0.733 s, Spring's
  `ClassUtils.forName` asking `isUpperCase` after a class it misses); +292 to +488 B of wasm
  for a program asking one. Measured: a program counting letters 12,538 -> 42,124 B of wasm;
  10,500,000 `isLetter` calls 0.68 -> 0.99 s on wasm (4.37 s without the
  vector), 18.6 -> 34.8 s on the interpreter; a program calling none holds none. Not on the
  table: `isWhitespace`, `toUpperCase` / `toLowerCase` (the host's fold is uniform); `digit`:
  "A raw argument, `Stream.toList()`, the digits and the members met".
- **`System.getProperty` and `Runtime` answer what every target can**: the separators, the
  encodings and `java.version` / `java.specification.version` (`25`, the release the API
  follows: log4j-api's `Constants` splits `java.version` in a static initializer, an NPE
  without it; 2026-12-14), `null` for any other key; one processor; `gc` is nothing;
  `totalMemory` and `freeMemory` one number, `maxMemory` `Long.MAX_VALUE` (no `.wasm` is told
  its collector's heap, and an answer by target would differ). `System.getenv` is
  `%host-getenv`: the host's variable on every backend, a `.wasm`'s those its host hands it. `System.getenv()` is `rontolisp.internal.Environment`
  over `%host-environ`, read once: an `AbstractMap` whose `get` / `containsKey` /
  `containsValue` throw NPE for null and CCE for a non-`String` (the API documentation's
  words) and whose every mutator throws UOE, even one that would change nothing (as
  JDK 25's does). Not `Collections.unmodifiableMap` over a checking map: the subset's
  wrapper answers `containsValue` without the inner map's, so `containsValue(null)` was
  `false`. Measured against JDK 25 on the four backends
  (2026-11-29): the same answers and exception classes; the class name
  (`Collections$UnmodifiableMap` there) and the NPE / UOE messages differ. Pinned by
  java-spec `a-deque-an-optional-the-utilities-and-the-older-classes`.
- **A program that sets a system property reads every property from the one object**
  (2026-12-13; `System.setProperty` / `clearProperty` -> `rontolisp.internal.SystemProperties`,
  `Context.setsProperty` / `propertySet`): `getProperty`, `Boolean.getBoolean`,
  `Integer.getInteger`, `Long.getLong` go through it, and no key the program may set is
  answered where it is compiled -- the constant keys it sets (`propertiesSet`), or every key
  where it sets one by a computed name (`setsAnyProperty`: `setProperty("probe." + n, ..)`
  then `Boolean.getBoolean("probe.3")` folded `false`). The first set lowers the reads again
  (`classes.changed()`). **A program calling neither is byte-identical and keeps the folds**:
  `getProperties().setProperty(..)` alone switches nothing (a JDK's `getProperty` would read
  it; `deviations.md`) -- every Spring module holds `System.getProperties()`, and reading
  through it would undo the `== null` folds of `answered`. `user.dir` and the image's key by a
  constant keep the target's answer whatever is set. JDK 25's refusals (a null or empty key,
  a null value) from probe `Props`. Spring Boot sets `java.awt.headless` and reads it back.
  Pinned: java-spec `a-main-with-arguments-is-chosen-over-one-without`.
- **`StackWalker` walks the one frame known** (2026-12-13): the `main` the program was
  launched by, on its thread, once it is called -- no frame is kept where a program runs. The
  entry form sets `%launched` (the thread and the class) only in a program naming the class
  (`walksStack`, `launchedMain`), so no other program changes; a suite, another thread and a
  static initializer of the main class walk none. Spring Boot's
  `deduceMainApplicationClass` asks exactly that frame. A walker without
  `RETAIN_CLASS_REFERENCE` refuses `getDeclaringClass` with a JDK's words; a stream kept past
  its walk throws a JDK's `IllegalStateException` (probe `Walk4`). Pinned: java-spec
  `the-class-named-as-the-file-starts-when-the-first-has-no-main`.
- **`System.console()` is `null`** on every target, as a JDK's with no terminal on its input
  (the JDK leg of the tests): `java.io.Console` is there to be named, and nothing makes one.
- **`java.time.Duration`** (`java.time` is `java.base`'s, so in `LIBRARY_PACKAGES`), from the
  API documentation and a JDK 25's answers
  (a grid of 3,321 lines, a JDK 25's on the four backends). `hashCode` is
  `Long.hashCode(seconds) + 51 * nanos`, no part of the API: read off the probe. `dividedBy`:
  "What k82 left" below. The rest of `java.time` costs a program of a `Duration` nothing
  (155,029 B of wasm). `Thread.sleep` of a negative `Duration` is no sleep, of zero one an
  interrupt ends (measured).
- **`java.text.MessageFormat`** (a `Format` since k87: "java.text: DecimalFormat, NumberFormat,
  ChoiceFormat and a message's number and choice types") takes argument indexes with or
  without a format type; date, time, list and the `java.time` types are refused by name when
  the pattern is read (`deviations.md`).
  What the specification leaves open -- the refusals' words (`negative argument number: `), the
  largest index (10,000), the quotes `toPattern` writes, how a number with no type prints -- is
  a JDK 25's answers to a grid (printed by the four backends but for the refused types and `1e23` / `2e23`). A number with no
  type is what a JDK's English `NumberFormat` writes: an integral box or atomic grouped by
  three, any other `Number` its `doubleValue` half to even at three decimals of
  `Double.toString`'s shortest digits; from 2^53 to 2^63 a JDK's whole-number digits with the
  last 0 (to 2^58), 1 (to 2^61) or 2 rounded away. Exact below 2^63 (200,000 values); above, a
  JDK's older algorithm differs from the shortest digits in 1 of 100,000 random doubles, 6 of
  2,602 `d*10^p` (`1e23`) and 173 of 7,671 `d*2^p` (`deviations.md`). A refused `applyPattern`
  keeps the old pattern (a JDK's keeps a mix). Cost: one message is 154,047 -> 175,771 B of
  wasm against `String.format`, 11 KB of it the double path (a digit string with `insert` was
  5.9 KB more). Pins: `a-message-format-puts-its-arguments-in-a-pattern`;
  `RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot` (a format type).
- **`java.text.Normalizer`** is Java source over `%unorm-normalize`, shared by the front ends
  ([unicode-normalization.md](unicode-normalization.md)). With it YAVI's classic example
  compiles from the unpatched coordinates (`--java-source-dep am.ik.yavi:yavi:0.18.0`) and
  prints a JDK's lines on the four backends; YAVI stays unchanged, its scan below the form's
  first code point making each call the cost of a `charAt` loop. Pin:
  `a-normalizer-puts-a-text-in-the-four-forms`.
- **`java.util.UUID`** is two longs, `compareTo` signed as specified. Past the canonical form
  the specification gives, `fromString` is a JDK 25's answers: five signed hexadecimal longs
  (a leading `+`, any Unicode digit) each cut to its field, so `1-1-1-1-1` is a UUID; a bad
  part is `Long.parseLong`'s refusal of a range (`Error at index N in: "part"`), a digit
  outside ASCII read as `Character.digit` reads it (`deviations.md`). Refused by name:
  `timestamp`, `clockSequence`, `node`. Pin:
  `a-uuid-is-two-longs-read-from-its-text-as-a-long-is`.
- **Members a line of Java answers**: `Character.toChars` into an array writes the low
  surrogate first, so a short array keeps the high one's place; `codePointCount` of a range is
  its length (a string's elements are code points). `Members.java` beside `Dur.java`: 866
  lines, a JDK 25's on four backends. Still refused: `.todo/k95`, "The members met and left".

## The sorted collections (2026-11-20, k47)

**Invariant: a `TreeMap` is the red-black tree its documentation names (Cormen, Leiserson and
Rivest); what a program sees of it -- the order, every answer and refusal of the map and of its
views, what each spliterator reports, which pairs of keys its comparator is asked about, in
their order -- is a JDK 25's, learned from probes.** Written from the API documentation and
JDK 25's answers ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **The tree** relinks the next node into a removed node's place, never taking its key, so an
  entry a program holds and an iterator's next node survive a removal. As a JDK's, a put into
  an empty map compares the key with itself (refusing `null` and a key with no order), and a
  copy of a sorted map compares nothing (`Calls.java`): it is the balanced tree of its size
  whose nodes below the last full level are red.
- **The comparator's calls** (`TreeSeq.java`, `TreeViews.java` of the k95 artefacts, seeded):
  0 of 440 rounds over a map and a set and 0 of 2,351 lines over views differ from JDK 25's in a
  program that can tell them (`Arrays.asked()`, above): there a range is a `TreeMap.Counted`,
  counted once until the map changes and keeping its descending view, whose `keySet()` asks for the
  size before and after a `remove` (+1.1 KB default, +0.4 `size`). Any other program's range is
  counted at each call (`deviations.md`). A key is passed down with
  its own static type, never read back from the node: `node.key` loses the type flow, and the
  comparisons of a map of strings go through the dispatcher (+232 B).
- **A view is the tree and its bounds** (`TreeMap.View`, one class for the four kinds; its
  refusals `Bounds.java`, its spliterators `SplitGrid.java`). A JDK keeps one `keySet`,
  `entrySet` and `descendingMap` of a map (`==`); here each call makes one, as `HashMap`'s do
  (`deviations.md`): three fields in every `TreeMap` for an identity no probe compared.
- **`ConcurrentSkipListMap` is a `TreeMap`, or a view of one, under the map's monitor**
  (`java.util.concurrent.Ordered`; no skip list), its views refusing as a JDK's, not as a
  `TreeMap`'s (`inconsistent range`). Its iterator reads the next entry by the key it gave
  (`higherEntry`), so it never refuses and gives a key put between the two after a removal,
  which a JDK's, following the removed node's link, passes by (`deviations.md`; the corpus
  case keeps clear).
- **Measured and not made**: a JDK's unmodifiable map entry refuses `setValue`, and an
  unmodifiable view's iterator `remove`, with no message, where these say `not supported` and
  `remove`: the JDK's words were 2,282 B of wasm in a program walking an unmodifiable map's
  entries (a second entry class in the dispatchers), and are 106 to 113 B in every program walking
  a `Set.of`, a `Map.of` or a wrapper of either (a slot of the iterator; 2026-12-23).
- `AbstractSet.removeAll` walks the smaller of the two, as documented: a set under a
  case-insensitive order loses `A` to `removeAll(List.of("a"))`.
- **Measured**: a program naming none is unchanged to the byte; 200,000 puts and gets, a walk
  and 100,000 removes take JDK 25 196 ms, the JVM 369, wasm 739 (a `HashMap` 46, 209, 270);
  `Stress.java` and `Grow.java` (seeded) print a JDK's lines on the four backends.
- Pins: `a-tree-map-keeps-its-keys-in-order-and-a-view-is-a-range-of-them` and the sorted rows
  of `a-spliterator-reports-what-a-jdk-reports-of-each-collection-and-a-stream-is-made-of-one`.

## The enum collections (2026-11-20, k47)

`EnumSet` is a `long` word for each 64 constants, a bit by ordinal; `EnumMap` a slot for each
constant. Read off a JDK 25 (`Enums*.java` of the k47 artefacts): a set's iterator reads a word
when it comes to it; a map's iterator never refuses; a map's entry is its slot, which, set
again after its key left the map, holds the value uncounted, where a JDK's `size()` counts down
to `-1`. Hash codes are the constants' identity numbers ("The decisions"). Pin:
`an-enum-set-is-a-bit-of-each-constant-and-an-enum-map-a-slot`.

- **The constants come from the enum the call names, not from `getEnumConstants`**: the
  universe is `Support.universe(Class)` (a private `Class.universe` over the same slot). A call
  making one -- an `EnumSet` static but `copyOf(EnumSet)`/`complementOf`, an `EnumMap`
  constructor but `EnumMap(EnumMap)`, by a call, a reference, `new`, an anonymous or named
  subclass's `super(..)` -- names the enum as its type argument (`enumUniverse`): that enum is
  called `values()` of at the call and its class object alone holds the constants
  (`JavaClasses.universes`). A type argument that is no enum of source (a type variable, a raw
  type) sets `enumConstants`, as reaching `getEnumConstants` does; calls inside
  `EnumSet`/`EnumMap` take their caller's. Rejected: lowering `noneOf(X.class)` alone -- `of`,
  `range` and `copyOf` reach the class through `getDeclaringClass()` and would keep every enum.
- **Measured** (wasm, 2026-11-26): the basic view read by name 350,810 -> 307,169 (removing the
  set's constants altogether: 306,849), with `posix:permissions` and the permission calls
  309,363 -> 265,074; `EnumSet`s and an `EnumMap` over three enums beside a fourth 152,256 ->
  148,888; one `EnumSet` 128,442 -> 125,558. Every enum otherwise unmade -- `ChronoField` with
  `ValueRange`, `ChronoUnit`, `Month`, `DayOfWeek` and 14 more -- left the file program.
  Byte-identical (wasm and class): no `EnumSet`, a program reaching `getEnumConstants`,
  `Files` without views, `examples/java/shop`, a Lisp program.
- Pins: JavaLoweringTest `theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (an enum held
  but in no set has no `values()`; a type variable gives every enum's) and the standalone
  `a-set-or-a-map-of-enum-constants-takes-the-constants-of-the-enum-its-call-names` (each way
  of making one, in a program not reaching `getEnumConstants`, on four backends).

## The sequenced collections (2026-11-20, k55)

**Invariant: a list, a deque, a linked or sorted set and a linked or sorted map are a
`SequencedCollection`, `SequencedSet` or `SequencedMap`, and `reversed()` is a view of it in
the other order through its own public members; what a JDK 25 answers through such a view --
each index and refusal with its words, what a walk sees of a change -- is the corpus's.**
Written from the API documentation (the defaults' stated implementations) and JDK 25's
answers to probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **The defaults**: an entry `firstEntry` .. `pollLastEntry` answers is an
  `ImmutableCollections.Pair` (`setValue` says `not supported`, as a JDK's), in `SortedMap`'s
  defaults too: a `SimpleImmutableEntry` refuses with no message. A map's sequenced views ask
  it for its view at every call, as a probe counted a JDK's doing.
- **A list's view** (`ReversedList`) checks an index against itself before the list is asked
  and walks the list's `listIterator` back, so a change behind it is the list's
  `ConcurrentModificationException`; `LinkedList.reversed()` is a `LinkedList` holding no
  cell; a deque's view calls the member of the other end.
- **`LinkedHashMap`, `LinkedHashSet`**: `putFirst` / `putLast` move a key held to that end, a
  change unless it is there; a new key is put, moved, then asked about as eldest, so
  `putFirst` into a full LRU map removes that key (a JDK's answer). A set's view's spliterator
  has no `ORDERED`, as a JDK's. A program calling none of them is unchanged to the byte.
- **A sorted set or map that is not navigable** (`unmodifiableSortedSet(..).reversed()`) is
  walked live, seeing what was added ahead. Its refusals are a JDK's, read off every bound of
  three ranges (`Seq3.java`), a JDK's own quirk among them: `tailSet` of a range keeps only the
  end it stops before (`headSet(3).tailSet(4)` is `[5, 4]`).
- **A JDK's, met beside the views** (`Fixes.java`): an unmodifiable collection or map refuses
  `removeIf`, `compute` and their kind even where nothing would change; `HashMap.newHashMap`
  and its kin ask for `(int) Math.ceil(n / 0.75)` (a JDK's table order at 6 to 97 mappings);
  the concurrent queues' iterators remove from the queue the element at its place, else the
  first equal one (`java.util.concurrent.Copied`, `deviations.md`).
- **Measured** (wasm bytes): a list printed reversed 133,376 -> 143,015, the view in place of
  a copy; iterating a `ConcurrentLinkedQueue` 63,954 -> 66,243, a second iterator class making
  the loop's calls dispatched.
- Pins: `a-sequenced-collection-has-two-ends-and-a-reversed-view`;
  `JvmLispCompilerTest#aCycleTheRootDoesNotCloseDispatchesOnAMemberIndex` (the view's `next`
  and `previous` call each other's: a JVM tail group of members of two arities,
  [jvm-self-tail-calls.md](jvm-self-tail-calls.md)).

## The collections of Collections, a bridge's cast and PriorityQueue (2026-11-20, k60)

**Invariant: the collections of no element, of one and of n copies of `Collections` are
classes of their own over the abstract collections, so a change is refused where it would
change something and answered where it would not; the list of `List.of` refuses every change
and a null asked for; an arm of a dispatcher whose body takes a narrower type than the method
called tests the argument as a JDK's bridge method casts it; `PriorityQueue` is a binary
heap whose order is a JDK's.** Written from the API documentation and JDK 25's answers to
probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **`Collections`**: the empty ones are one object each, their refusals a JDK's (`Imm.java`),
  their reversed views the changing ones, as a JDK's. What several answer alike is a member of
  a class above them (`Few`, `FewSet`, `FewMap`), one arm of a dispatcher: the five classes'
  spliterators as five arms were 1.3 KB of YAVI's schema example. `Objects.requireNonNull(o)`
  is `native`, `(or o (%java-npe))`, so no exception object is made where nothing is null.
- **`List.of`'s list** (`ListN`): `get` is the array's read, the JDK's
  `ArrayIndexOutOfBoundsException` for 0 and 3+ elements (577 -> 240 B of wasm).
  `CopyOnWriteArrayList.reversed()` hands the list the index of the other end unchecked, as a
  JDK's (`get(-1)` of six: `Index 6 out of bounds for length 6`).
- **A bridge's cast** (`JavaLowering.bridged`; `Integer.compareTo(Integer)` for
  `Comparable.compareTo(Object)`): anything but `null` or an instance raises the
  `ClassCastException` of a failed cast (`%cast-refused`); a call straight to its one body
  tests nothing, nor a lambda. A program sorting strings: 157,884 -> 158,398 B of wasm (three
  arms). A dispatcher made for the one body too was 2.6 KB in a program putting into an
  `EnumMap` through `Map`: not made.
- **A checked cast's refusal is `%cast-refused` too** (2026-12-01; `JavaLowering.castTo`): its
  words test every kind of lambda the program makes (a lambda's class has no name to give),
  so written at each cast they grew with the program: `examples/java/spring-di` lowers 908
  casts (21,949 lambda tests), 430 of them left in its wasm at some 900 B each (435 makings of
  a `ClassCastException` there, 6 after). Its Preview 1 -400,464 B, the
  component -400,562, the JVM jar -86,766, `--native` -1,926,664; every Java example that
  casts smaller (the shiori -46 KB, mustache -5.8 KB, the shop -589 B), none larger. The
  words and the uncaught report's location line are the same on every backend: the innermost
  form of the program's file is the cast's.
- **`PriorityQueue`**: an array (Williams 1964; Floyd's 1964 sinking for a collection in no
  order and for what a bulk removal leaves). Which of equal elements goes where, which pairs
  the comparator is asked about and the order of a walk that removes are a JDK's answers
  (`PQOrder`, `PQWalk`, `PQSeeded`: every line a JDK's on the four backends); `removeIf` of
  nothing is a change; with no comparator even the first element added is cast to
  `Comparable`, one of a collection not. Measured 2026-11-29 (`Heap.java` of the k95
  artefacts): 1,000,000 adds and polls of `Integer`s 1.62 -> 1.44 s on wasm since an element
  of the heap's array is no unboxed local ([wasm-unboxed-locals.md](wasm-unboxed-locals.md),
  "Eligibility"), 1.74 to 1.93 s on the JVM, 0.49 s under a JDK. The guest profile's third of
  the samples was `_ub_read`, the boxed read of an unboxed local, charged with its caller's
  time ([wasm-int-fusion.md](wasm-int-fusion.md), "Profiling trap"). What a level of
  the heap still costs: the boxed `int` slots and parameters unboxed at each read, and four
  calls a comparison (`order`, `Comparable%is`, the dispatcher, `%java-compare`).
- **A null asked of `Set.of`'s and `Map.of`'s** is refused as a JDK's refuse it, but by the
  entries of a map of none or of two and more (`OneEntry.java`): +88 B (default), +20 (`size`) in a
  program of a `Set.of`, +333 and +36 in one walking a `Map.of`.
- **An iterator of a list nothing changes** refuses `remove()` and `set` before `next()` too, and
  `Arrays.asList`'s says `remove` (`AbstractList.fixed`): what tells the list is an
  `instanceof` of a class the program makes none of, answered while it is compiled ("Four
  questions a library asks"), so a program without such lists pays nothing.
- **`List.of()`, `Set.of()` and `Map.of()` are one object each**, a static field of a class of
  its own (`ImmutableCollections.NoList` ..), initialized only where a program reads it: +118 B
  (`List.of()`), -19,691 (`Map.of()`, which built a `HashMap` of varargs). As fields of
  `ImmutableCollections` itself they were in every program calling any static of it (+4,693 B of
  a `Map.of` program). `List.of` of an empty array and `copyOf` of an empty collection are
  still new ones.
- **A sort makes a JDK's comparisons where the program can tell them** (`Arrays.asked()`, a
  question answered while lowering, `JavaComparisons`): the published list sort
  (`rontolisp.internal.Sorting`; Peters' `listsort.txt`: runs, their minimum by halving below 32,
  galloping from 7, the invariant of the top four runs, the refusal of a comparator contradicting
  itself) asks exactly a JDK 25's pairs (`SortSeq*.java`: 0 of 9,000 seeded rounds differ), at
  +12.8 KB (default), +4.8 (`size`). What tells: a comparator of the program's own source -- a
  function made for `Comparator` or given to a member of it, a `compare`, a `compareTo`, read with
  the program's methods it calls -- that stores into a field or an element, calls a library's
  member that answers nothing or is named as changing what it is called on, answers constants of
  one or two signs, or cuts an arithmetic result to an `int` (`sort/told.py`: a program of each).
  Every other program sorts by a merge of our own whose runs of fewer than 32 elements are the
  published sort's insertion, and is what it was to the byte. Not told (`deviations.md`): a
  library's comparator (its counting would put the 12.8 KB in every program of the library), a
  counting function held in a variable, `a - b` overflowing.
- **Measured and not made** (wasm bytes): the array's words of `List.of` of one or two as a
  JDK's (+632 default, +264 `size` in every `List.of(..).get` program), `Map.of`'s keys and
  values as `AbstractMap`'s views (500 B), the cause of an `AbstractList` iterator past its end
  (a `catch`: +7.1 KB default, +3.5 `size` in a program walking such a list).
- **Left** (`deviations.md`, `.todo/k95`): `Map.of`'s views refuse a change that changes
  nothing; a map's views are new at each call.
- Pins: `a-deque-an-optional-the-utilities-and-the-older-classes` (`immutables()`,
  `priorities()`), `JavaLoweringTest#typeParametersLambdasAndBoxes` (the bridged arms).

## A raw argument, `Stream.toList()`, the digits and the members met (2026-11-21, k71)

**Invariant: a call that applies only by the unchecked conversion of a raw argument is typed
as JLS 18.5.2 and javac type it -- the type it is wanted as says nothing of its type
parameters, its value is the erasure of the type returned -- and warned of as javac warns;
the list of `Stream.toList()` and of a gatherer's window is a list of `List.of`'s kind that
holds nulls; `Character.digit` is one rule on every backend, Unicode's decimal digits read
from a list of their zeros.** Written from the API documentation, the JLS and JDK 25's
answers to probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **A raw argument** (`JavaLowering.resolve`): the target is not told -- `Object` would make
  the `T` of `Collections.max(raw)` an `Object`, no `Comparable<? super T>`; a type parameter
  is what the other arguments found, else its first bound that is not `Object`, as javac's
  refusal of `int x = call(raw)` names it (`Types.java`). `Collections.max` / `min` declare
  `T extends Object & Comparable<? super T>`, as the API does (a warning's `where` line names
  both bounds).
- **Unchecked through a bound too** (`Inference.uncheckedWithin`): a type found under its
  declared bound only through a raw type (`CAP#1` of `? extends Enum` under `Enum<E>`,
  Spring's `EnumSet.noneOf(Class<? extends Enum>)`) makes the call unchecked, erased, as
  javac warns `unchecked method invocation` there. Checked after the solution, so the
  target has already been told; the probes met no case where that mattered.
- **A type pattern naming no argument is raw** (JLS 14.30.1; `Collection<String> c`,
  `c instanceof List l` takes `l.add(1)` with javac's unchecked warning); only a record
  pattern's type is inferred (18.5.5, `patternType`). A refined `List<?>` refuses Spring's
  `if (v instanceof List list) list.add(x)`.
- **Constructor candidates** (`reachable`): a private constructor of another top-level class
  is no candidate (15.12.2.1; Spring's `new PlaceholderResolutionException(.., null)` was
  `ambiguous`), unless none is left, then refused as private. A protected constructor is
  reached by an anonymous class from any package (6.6.2.2: its `super(..)`).
- **A lambda's state is restored in a `finally`**: a census going on past a library's
  statement refused inside a lambda would keep the lambda's `returnType`/`lambdaBody`, and
  the method's later `return`s read `bad return type in lambda expression`.
- **Its warnings** (`JavaWarnings`) are javac's, read off `Warnings.java`:
  `unchecked method invocation` where the call applies by the conversion,
  `unchecked conversion` where a parameter still needs it (`? extends Object` is `?`, JLS
  4.5.1); a value's conversion comes after what its expression said.
- **`Stream.toList()` and a gatherer's window** are a `ListN` of the kind `NULLS`. The streams'
  classes cannot name a non-public class of `java.util` (javac compiles the library as
  `java.base`), so `Flow.listed(Object[])` is a `native` member calling
  `ImmutableCollections.listed`: no member a program could name.
- **`Character.digit`** (`%java-digit`): ASCII and the fullwidth Latin letters by base 36, a
  Unicode decimal digit (Nd) by its distance from its zero, the 75 zeros above ASCII the
  characters of a string (`%java-unicode-digit`, pinned to the running JDK by
  `JavaLoweringTest#theLoweringTable`); the host's `digit-char-p` knows Unicode's digits on the
  interpreter and the JVM, none on wasm. A number's text and a format's control read ASCII
  digits only, as a JDK. `Sweep.java` of every code point gives a JDK's `digit` and
  `toTitleCase` on the JVM and wasm. Measured at first (k71): the zeros a quoted list, 670 B of
  wasm and its scan 590 (+1,538 in a program parsing an int), where a string of bounds decoded
  into a vector was 3,166, a vector literal +3.8 KB, the zeros as a string +2.6 KB. **Measured
  again 2026-11-26, the string against the list** (the list conses 75 cells at each call, and
  `--no-gc` has none): a command parsing ints, longs and a double -1,604 B of JVM classes, -215
  of wasm, -171 of component; one whose only string work is `Character.digit` -1,274 JVM, -294
  wasm, +271 component; a `--no-wasi` reactor of `parseInt` 12,083 -> 11,789, of
  `Character.digit` alone 3,982 -> 4,529 (the string's indexing is its only one). **Not
  made**: `getNumericValue` of the numbers that are no digit (`Ⅷ`, `²`, `½`; 4 KB as text) --
  in every program calling it, and programs call it for ASCII digits.
- **Members** (`Strip.java`, `Title.java`): `translateEscapes`' refusal is a JDK's (U+0000
  named after a final backslash); `toTitleCase` is the uppercase but for the digraphs `Ǆ` ..
  `ǌ`, `Ǳ` .. `ǳ` and Georgian's Mkhedruli, which has none.
- Pins: `the-unchecked-warnings-are-printed-before-the-program-runs` (a raw argument),
  `a-wildcard-is-captured-where-a-member-is-read-through-it` (a raw pattern, through a bound,
  the private constructor), `a-program-of-several-files-finds-its-classes-by-package` (the
  protected one), `a-deque-an-optional-the-utilities-and-the-older-classes` (`toList()`'s list),
  `a-gatherer-is-a-stage-holding-what-it-pushes-until-it-is-asked` (a window),
  `the-boxes-parse-print-and-compare-and-math-is-strict` (the digits),
  `a-string-has-its-everyday-surface-and-two-constants-of-a-text-are-one` (the members).

## The copies of `copyOf` and the halves of a surrogate pair (2026-11-21, k82)

**Invariant: `List.copyOf`, `Set.copyOf` and `Map.copyOf` answer a collection of `List.of`'s,
`Set.of`'s and `Map.of`'s own kind as it is, as a JDK does; where text is made of UTF-16 units
-- `new String(char[])`, a concatenation, a builder's `toString` -- a high surrogate followed by
a low one is the one character the two spell, on every backend, as a JVM string makes it;
`chars()` answers the units `toCharArray` does.** Written from the API documentation and JDK
25's answers to probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **`copyOf`** keeps a list of `List.of`, `List.copyOf` or `Collectors.toUnmodifiableList` and
  copies a part of one, a list holding nulls (`Stream.toList()`) and a view (a `Map.of` map's
  keys), as a JDK (`CopyOf2.java`).
- **The halves of a pair** are joined where each backend makes a string (`Seams.java`), on wasm
  only in a module holding this front end's run time
  ([characters-code-points.md](characters-code-points.md), "The two halves of a surrogate pair
  meeting"); a builder counts them as two, as a JDK's, its `toString` as one. Rejected: a join
  at every change of a builder (+5 KB in every builder program), `_str_cat` writing each seam in
  place (+904 B) or without a cast of a string piece (+140 B: the fold met an i31), the joins in
  every module (every language paid them).
- **`chars()`** is `toCharArray`'s units (`Chars.java`): code points lose a supplementary
  character's high bits under `(char)`.
- **A half written alone** (2026-12-24; `half/Half.java` of the k95 artefacts): under a JDK, and by
  the host's encoder on the interpreter and the JVM, a stream holds a high surrogate ending a
  print for the next print (an empty one and a flush leave it held, the program's end drops it)
  and writes any other lone half as `?`. On wasm `%java-written` does that, and `getBytes` is
  `?` for a lone half on every backend (`%java-encodable`), **only in a program that can hold one
  alone** (`halvesPairs`): its own source takes text apart into units (`toCharArray`,
  `toChars`, `highSurrogate`, `lowSurrogate`; `chars()` wherever reached) AND makes a text or an
  object of one computed `char`, or a constant of it holds a half. There +1,275 B of wasm
  (default), +493 (`size`); the 95 example programs are the same bytes. Not told, and three
  bytes as before (`deviations.md`): a half cast from a computed number (`(char) n` is in every
  other program), one only appended to a builder, one a dependency makes. A `PrintStream` of the
  program's own over another stream encodes each print by itself.
  Trap: a variable NAMED `error` in a `java.lisp` function counted as a use of `cl:error` and
  kept the condition reports, 16 KB.
- **A `StringBuilder` as a `Comparable`** (a JDK's since 11) was measured here and left
  (+385 B in every program dispatching `compareTo` that makes a builder); k21 made it ("The
  decisions": an intrinsic class counts only where the program can hold its values).
- Pins: java-spec `a-deque-an-optional-the-utilities-and-the-older-classes` (`immutables()`),
  `a-string-has-its-everyday-surface-and-two-constants-of-a-text-are-one` (`halves()`, `written()`).

## What k82 left: four members and what a format costs (2026-12-03, k95)

**Invariant: `Duration.dividedBy`, the relative index of a format (`%<s`),
`Matcher.usePattern`, `namedGroups` and `Collections.EMPTY_LIST` / `EMPTY_SET` / `EMPTY_MAP`
answer as a JDK 25 does; a program pays for a format's conversions of a double only where
a control of its own can name one, and no test of a flag is a scan written in line.**
Written from the API documentation and JDK 25's answers to probes (`members/` of the k95
artefacts; [java-frontend-provenance.md](java-frontend-provenance.md)).

- **`Duration.dividedBy`**: the nanoseconds as one integer of the host's, divided toward
  zero (`native` members over `truncate`, `floor` and `mod`: the longest duration times a
  long takes 128 bits); by one, the duration itself. `Div.java`: 0 of 435 grid lines and 0
  of 400,000 seeded draws differ from that rule; the refusals' words are its answers.
- **The relative index** (`%java-format-to`): the argument the specifier before took,
  whatever index is written beside the flag; the specifiers with no index count on apart;
  `%n` and `%%` take none. With nothing before it: `MissingFormatArgumentException`, its
  text the specifier as written without the index (a JDK writes the flags in its own
  order, `- # + space 0 , ( <`, an index after them: not taken, as before; `deviations.md`).
- **`usePattern`** (`%regex-matcher-use`, [regex-engine.md](regex-engine.md)) is a new
  matcher of the engine standing where the old one stands. `start()` and `end()` are the
  bounds of the last match, which a JDK keeps while every group is lost (`start(0)` is -1,
  `group()` null), so they read the matcher's own slots (`first0`, `last0`), not group
  0's. `namedGroups()` is `Map.copyOf` of the engine's names: a new map at each call, as a
  JDK's. `MatchResult`'s members by name are its documented defaults over `namedGroups()`;
  a snapshot looks a name up before it asks for its match, as a JDK's does.
- **`Collections.EMPTY_LIST`, `EMPTY_SET`, `EMPTY_MAP` are fields a static method answers**
  (`JavaIntrinsics.ANSWERED_FIELDS`, the `Accessor` an intrinsic class's field has, set
  where a class of the library's source is declared): written as `static final` they are
  no variable (`staticInitialization` leaves them out), so a program naming `Collections`
  makes no empty collection and holds none of their classes. A program using the class and
  no field is byte-identical.
- **A scan written in line was 0.5 to 2.2 KB of wasm a call site**: `position` 474 B (0.9 KB
  inside `%java-format-to`), `find` 558, `parse-integer` 2,186, where `count`, `search`,
  `remove` and `member` are calls of 80 to 220 B (measured 2026-12-03, a defun of the one
  call each; on the JVM a `position` is 2.8 KB of class). A program of two sites now calls
  one function of each ([position-runtime.md](position-runtime.md)). `java.lisp` tested a format's
  flags by `position` at 19 sites: they ask `%java-find-char` (one loop over a string),
  which also finds the next specifier, an exponent's letter and a point; a double's
  digits are read by `%java-whole`. `%string-search` is no replacement: it answers -1 for
  a miss and nil for "not decided" (the interpreter's answer to any bound). Over two whole
  strings it is decided everywhere, and every Java program holds it (`%java-text-at`, the
  reports'): `%java-double-string` finds its exponent's letter by it, where the helper's
  string indexing was +114 B in a program that only concatenates a double.
- **A double's conversions are a function of their own** (`%java-format-float`, the
  eight-argument protocol of a format's `to-more`): `JavaLowering.formatFunction` hands it
  to a format where a control of the program names `%f` or `%e` (`namesFormat`; a computed
  control names all), alone or after `Conversions.more`, whose answer for a number written
  by its own digits comes first. `%java-format-one` knows no `f` or `e`: one that reaches
  it is an unknown conversion, as `%g` in a program naming none. **A control the library
  hands on that no call of the program names keeps the function**
  (`JavaClasses.unseenFormat`: a computed control formatted in a reached method that is no
  member of `FORMAT_CONTROLS`): a library on the source path may format what it is given.
  AssertJ's members that format a description or a message (`as`, `withFailMessage`, `fail`,
  `hasMessage` of arguments ..) are `FORMAT_CONTROLS`: a call's constant control names its
  conversions, as `String.format`'s does.
- **Measured** (wasm / component / JVM class, B; `sizes/` of the k95 artefacts): a program
  of one `String.format("%d items", n)` 154,336 -> 122,295 / 156,521 -> 124,496 / 171,507
  -> 128,874; with `%.2f` beside it 154,352 -> 131,798 / 156,537 -> 133,980 / 171,524 ->
  136,991; one concatenating a double and formatting nothing 23,336 -> 22,622 / 25,502 ->
  24,789 / 33,647 -> 32,929. A program with neither a format nor a double's text is
  byte-identical. On the interpreter 20,000 formats of four specifiers took 7.0 to 8.0 s
  before and 6.0 to 6.5 s after (load 70, in turn). Of 82 java-spec cases compiled one by
  one, 10 are the same bytes, 70 no larger (1.0 to 1.4 KB less where `%string` holds a
  double's arm, 20 to 33 KB where the case formats) and two larger on Preview 1 (+16 and
  +95 B):
  the search's literal `"e"` stays in the literal table where the shaker drops
  `%java-double-string` itself, and a global more moves others past a one-byte index.
- **Not made, measured**: `"ß".toUpperCase()` as `SS`. A JDK 25 maps 102 code points to
  several characters in upper case and one (`İ`) in lower case, and a final sigma by what
  stands around it (`Cases.java`): a table and its scan in every program calling
  `toUpperCase`, where the host's fold is one character to one.
- Pins: java-spec `a-duration-counts-seconds-and-nanoseconds`,
  `format-renders-the-conversions-programs-write` (`relative()`),
  `a-matcher-keeps-a-region-tells-what-it-read-and-appends-its-replacements`
  (`changed()`), `a-deque-an-optional-the-utilities-and-the-older-classes`
  (`immutables()`), `a-file-of-tests-is-run-and-reported-as-junit-and-assertj-do` (a `%.1f`
  in a message of `withFailMessage`);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the function a
  control naming `%f` brings).

## A format's control refused as a JDK refuses it, `%c`, the boxes' `TYPE` (2026-12-06, k95)

**Invariant: a format refuses its control as a JDK 25 does -- class, words, order -- before it
writes anything; a program whose controls are all constants and none is refused holds no
check.** Written from the `Formatter` documentation (its syntax, its table of the flags each
conversion takes, the exceptions it names) and JDK 25's answers to probes (`fmt/` of the k95
artefacts; [java-frontend-provenance.md](java-frontend-provenance.md)).

- **Where the check is**: `JavaFormatControls` parses every constant control the lowering
  names (`namesFormat`). A program with a control computed where it runs (`everyFormat`), one
  the library formats unseen (`unseenFormat`), a session, or a constant control refused
  formats through `%java-format-checked` / `%java-format-to-checked`, which run
  `%java-format-check` over the whole control after the arguments are evaluated
  (`checksFormats`); any other is the bytes it was. The two parses are one rule written twice,
  each held to a JDK: the Java one by `JavaLoweringTest#aConstantControlIsRefusedWhereAJdkRefusesIt`
  (every conversion, every set of flags in both orders, an index none, `1$`, `0$`, a width, a
  precision, and the syntax's edges), the Lisp one on the four backends by the corpus case
  `a-formatter-writes-to-an-appendable-and-a-format-has-every-conversion` (every set of at most
  two flags; the full grid, `Grid.java`, was run on the four by hand). `Conversions.check` (a
  refusal of `%h %g %a %t` made where the walk reached it) is gone.
- **The parse's order, a JDK's answers**: a text after `%` that is no
  `%[index$][flags][width][.precision][tT]conversion` names its first character (`%5.s`:
  `'5'`); then an index of 0 or past an int (`Format argument index: (not representable as
  int)`), a flag written twice, a width past an int (`IllegalFormatWidthException:
  -2147483648`, whatever the number), a precision past an int, the conversion (`%Tq` names
  `'tq'`), then the conversion's steps: the Clojure front end's table
  ([clojure-frontend.md](clojure-frontend.md)) and `t` (precision, letter, `#+ 0,(`, `-` with
  no width). A `MissingFormatWidthException` spells the flags in a JDK's order, the index after
  them, none on `%%`, a `T`'s letter in capitals.
- **What is refused where an argument is read stays in the walk**: `%#s` of no `Formattable`
  and `%o` / `%x` with `+`, a space or `(` of a number of a fixed width (a `BigInteger` takes
  them) are branches of `Conversions.more` behind `sharps()` and `signs()`, which a control
  naming them turns on (`#`, `(` in `formatConversions`).
- **A refusal's class is made only in a program that formats** (`FORMAT_RAISED`):
  `IllegalFormatConversionException`, `UnknownFormatConversionException` and
  `MissingFormatArgumentException` where it formats at all (they were in `RAISED`, made in
  every program catching `IllegalArgumentException`), the parse's where it `checksFormats`,
  `IllegalFormatCodePointException` where a control can name `%c`. Their getters read the
  message, which `raised` makes the object of: a field and a parse in `raised` were 2.1 KB in
  every program that catches and formats.
- `%c` takes a `byte` and a `short` (it refused them), a number that is no code point is
  `IllegalFormatCodePointException: Code point = 0x` and its 32 bits (it was a host error);
  `%#0Nx` writes its zeros after `0x`. AssertJ's members that format a description or a
  message are `FORMAT_CONTROLS`: their constant controls name `%h %g %a %t`.
- **Measured** (wasm / component / JVM class, B; `sizes/` of the k95 artefacts): no format:
  the same bytes; catching `IllegalArgumentException`, formatting nothing: 56,848 -> 55,327 /
  59,287 -> 57,715 / 89,401 -> 85,987; one constant control: +644 / +650 / +561 (`%c`'s code
  point 287 B, `%java-format-one` 258 B); a computed control: 150,394 -> 154,977 / 152,719 ->
  157,281 / 161,004 -> 169,865 (`%java-format-checked-one` 2,335 B, `-steps` 1,216 B with their
  integers declared; 6.4 KB undeclared); catching and formatting: +806 / +682 / +812.
- **Not made, measured**: a `MissingFormatArgumentException` spelled as a JDK spells it
  (`%java-format-spelled` reached from `%java-format-to`): +560 B in every program that formats;
  a class of the program named in an `IllegalFormatConversionException` (`%java-structure-name`
  from `%java-class-name-or`): +580 B. A print of a format refused at an argument writes
  nothing, where a JDK writes the text before it: `printf` makes the whole text first.
- **The boxes' `TYPE`** is a field a static method of `rontolisp.internal.Primitives` answers
  (`JavaClass.Accessor`), declared where the program names `Class` (`JavaIntrinsics.meets`;
  `named` brings `Class` for a `TYPE`): a program reading none holds no class object of a
  primitive type. `Locale.PRIVATE_USE_EXTENSION` and `UNICODE_LOCALE_EXTENSION` are constants.
  `translateEscapes` names a character outside the first plane by its high surrogate.
- Pins: java-spec `a-formatter-writes-to-an-appendable-and-a-format-has-every-conversion`
  (`refusals()`, `parsed()`), `a-file-of-tests-is-run-and-reported-as-junit-and-assertj-do`
  (`%h %G` in `withFailMessage`), `a-class-is-a-value` (`TYPE`), `a-locale-of-any-language`,
  `a-string-has-its-everyday-surface-and-two-constants-of-a-text-are-one`
  (`translateEscapes`); `JavaLoweringTest#aConstantControlIsRefusedWhereAJdkRefusesIt`,
  `#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (where the checked entry is lowered),
  `JavaJdkMembersTest` (the three public exceptions).

## A joiner, a tokenizer, a bit set, a scanner and a char buffer (2026-11-21, k72)

**Invariant: `StringJoiner`, `StringTokenizer`, `BitSet`, `Scanner`, `Readable`, `Buffer` and
`CharBuffer` are Java source answering what a JDK 25 answers -- each refusal's words, `BitSet`'s
`size()`, when a `Scanner` reads more of its input and what its text says -- and a `Scanner`
whose program names no pattern holds no regular expression.** Written from the API documentation
and JDK 25's answers to probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **Read off the answers**: a `StringJoiner` merged with itself doubles and refuses the prefix's
  null first, then the delimiter's, the suffix's (`Joiner.java`); a `StringTokenizer`'s null set
  is refused by `countTokens` only where it has a character to look at (`Tokens.java`);
  `BitSet.size()` (`BitSize.java`). `BitSet.stream()`'s spliterator is the subset's
  (`ORDERED|SIZED|SUBSIZED`, no split; `deviations.md`), a JDK's `DISTINCT|SORTED`, split at the
  middle of the set bits' span (`BitSplit.java`).
- **`Scanner`** holds its input as a `String`, a `Reader` read in pieces of
  `max(1024, what is held)`: `match()`'s and `toString()`'s positions are in it, a JDK's in its
  own buffer (the same up to 1024 characters; `deviations.md`). Its default delimiter is no
  pattern (`Character.isWhitespace` is `\p{javaWhitespace}`); a member taking a pattern's text
  is `native`, the pattern compiled where it is called (`JavaIntrinsics.scanning`):
  `useDelimiter(",")` is 311,455 B of wasm (`Pattern.compile(",")` and a matcher alone 286,623),
  a million ints 146,358, 265,496 with one member parsing every kind of number (`java.math` with
  it), so each kind has its own.
- **Read off the answers** (`ScanReads.java`, scripted pieces; `Scan1.java` .. `Scan9.java`):
  when each member reads more (the fast path where `\p{javaWhitespace}+` would); any decimal
  digit a digit of every radix, one past it refused with the parse's words
  (`For input string: "9" under radix 8`), a token the grammar refuses with none; the locale's
  `\u221e` taken, then refused; a refused token left, the position past the delimiters; what a
  `hasNext` keeps (`Scan5.java`); `tokens()` and `findAll` refusing with
  `ConcurrentModificationException` once the scanner was asked anything else; a search's
  transparent, non-anchoring bounds (`Scan8.java`); `toString()`'s text (`Scan3.java`).
  `match()` after a number has no group, a JDK's its pattern's (35 for an `int`, 132 for a
  `double`: `deviations.md`).
- **`System.in` closed is at its end**: a `Scanner` over it again has no token, as under a JDK,
  whose read throws `IOException("Stream closed")`; not thrown, measured: a program reading
  `System.in.read()` 21,588 B of wasm, 53,180 throwing (the exception classes).
- **`CharBuffer`** (`Chars.java`): a wrapped `String` has no array
  (`UnsupportedOperationException`), another `CharSequence` is read live; the refusals' words
  (`newPosition > limit: (9 > 8)`) and `hashCode` are a JDK's.
- **Hexadecimal floats** in `Double.parseDouble` and `Float.parseFloat` (`%java-read-number`). A
  number's size counts from its first digit that is not `0` (else `0` times 500 then `1` is
  `Infinity`). `DecGrid.java` (8,000 seeded decimal texts), `HexGrid.java` (6,000 hexadecimal,
  33 at the formats' ends): a JDK's bits on the four backends. Rejected: radix 16 as a function
  of its own (+5,169 B of wasm), over `(expt base power)` (+13,247 B: the generic `expt` brings
  the complex numbers).
- **A million ints from `System.in`** (10 MB, `bench/` of the artefacts): a JDK 2.16 s, the JVM
  class 2.35 s, wasm 7.84 s, 5.63 s of it reading through an `InputStreamReader` (a byte a host
  call); `BufferedReader` and `StringTokenizer` 0.95 / 2.81 / 13.62 s. With the runtime's
  standard-input buffer (2026-11-30, `.kb/character-sequence-io.md`): wasm 8.15 -> 3.61 s (the
  component 3.77, the JVM class 2.25).
- **Left**: `java.text` `.todo/k87`. A `Scanner` of a file: "Files" below.
- Pins: java-spec `a-scanner-reads-tokens-numbers-and-lines-of-a-text` (every kind and radix,
  finds), the `standalone:` case `a-scanner-reads-the-standard-input` (a contest's input, the
  closed `System.in`), `joiners`, `tokens` and `bits` in
  `a-deque-an-optional-the-utilities-and-the-older-classes`, the hexadecimal and leading-zero
  parses of `the-boxes-parse-print-and-compare-and-math-is-strict`;
  `JavaLoweringTest#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition`.

## The buffers (2026-11-23, k88)

**Invariant: `ByteBuffer`, `ByteOrder`, the buffers of shorts, ints, longs, floats and doubles,
the views of a byte buffer and the members over a buffer (`Charset.encode` / `decode`,
`MessageDigest.update`, `Mac.update`, `Base64`'s `encode` / `decode`, `BitSet.valueOf`) are Java
source answering what a JDK 25 answers -- every text, refusal, order and hash code -- and a
program naming none of them is byte-identical to what it was before them.** Written from the API
documentation and JDK 25's answers to probes
([java-frontend-provenance.md](java-frontend-provenance.md)).

- **One class a kind**, a direct one an array it does not hand out; the five buffers of numbers
  are one template (`gen/buffers.py` of the artefacts). **A view is a subclass** made only where
  asked, so the dispatchers hold none ("The library"); the char view overrides what `CharBuffer`
  writes inline, as `CharBuffer` gaining `set` and `made` cost a program with a `CharBuffer` and
  no view 263 B of wasm.
- **Read off the answers** (`Bytes.java`, `Typed.java`, `Views.java`): the refusals' words
  (`capacity < 0: (-1 < 0)`) and order; `hashCode` over elements cast to `int` (a float's
  saturating); `compareTo` and `mismatch` taking -0.0 for 0.0 and NaN for NaN; the order of
  `order(null)` (little-endian), of a byte buffer's slice, duplicate and read-only copy
  (big-endian), of `compact` (kept), of a view and its slices (the one it was made in); each
  kind's text (`U` where the order is the native one).
- **The native order is little-endian on every target**: a wasm memory is by its specification,
  and `BuiltinSystems` announces `:little-endian` everywhere; a JDK on a big-endian host answers
  otherwise (`deviations.md`, "Buffers").
- **`Charset.encode` / `decode` are `getBytes` / `new String`** (`Codec.java`: identical over
  six charsets, malformed and unmappable input too, but where a lone surrogate in UTF-8 is not
  told, "The copies of `copyOf` and the halves of a surrogate pair"),
  their capacity a JDK's coder's: the length times the average in `float`, then `2n + 1` until
  it fits (every length up to 40, and 1,572,869 characters, where the float and the double
  product differ).
- **The members over a buffer** (`Over.java`) leave it at its limit, but `BitSet.valueOf`, which
  reads little-endian whatever the order; `Mac.update(null)` is `Buffer must not be null`;
  `Base64.Decoder.decode(ByteBuffer)` leaves a refused buffer where it was,
  `incorrect ending byte at N` indexing the array where there is one, else from the position (a
  copy decoded, so `decode(byte[])` is byte-identical; in place cost 66 B).
- **Not made**: the channels (refused by name); the HTTP client's `BodySubscriber` /
  `BodyPublisher` of buffers `.todo/k95`.
- Pins: java-spec `the-buffers-are-arrays-read-in-an-order` (with the `CharBuffer` lines), lines
  in `a-digest-is-the-standards-function-of-its-message`,
  `a-mac-is-an-hmac-of-a-digest-under-a-secret-key`,
  `base64-is-the-rfcs-alphabets-and-a-jdks-refusals` and the `bits` of
  `a-deque-an-optional-the-utilities-and-the-older-classes`.

## The charset coders (2026-11-24, l63)

**Invariant: `CharsetEncoder`, `CharsetDecoder`, `CoderResult`, `CodingErrorAction`,
`CoderMalfunctionError`, `Charset.newEncoder` / `newDecoder` / `canEncode` and
`ByteBuffer.alignmentOffset` / `alignedSlice` answer what a JDK 25 answers -- every step's
result and where it leaves both buffers, every text and refusal -- for the six charsets and for
a coder of the program's own.** Written from the API documentation and JDK 25's answers to
probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **The specified machine around `encodeLoop` / `decodeLoop`**, one package-private class a
  direction for the six charsets (`StandardCharsetEncoder`), so `Utf16` gains nothing; a
  read-only output buffer is a `CoderMalfunctionError`, as a JDK's.
- **Read off the answers** (`Enc`, `Dec`, `Order`, `Result`): the words of each refusal and
  illegal change of state (`Current state = .., new state = ..`,
  `Non-positive averageBytesPerChar`); the averages and maxima (UTF-8 1.1 / 3.0, UTF-16 2.0 /
  4.0, the decoders 1.0 or 0.5 / 1.0); the replacements (`?`, UTF-16 `FF FD`, UTF-16LE `FD FF`);
  a high surrogate ending the input waiting; UTF-16's mark, written at the first step with input
  before looking at it, read in the first two bytes only; which comes first, the room or the
  input; the states each member answers in; `CoderResult` of a length one object; the hooks.
- **The library's encoders take their replacement unchecked**: `replaceWith` asks
  `isLegalReplacement`, which makes a decoder, so a program with an encoder and no `replaceWith`
  holds no decoder; a program's own encoder is checked.
- **Alignment**: a heap buffer refuses a unit above one byte
  (`Unit size unsupported for non-direct buffers: n`), as a JDK 25's. A direct one, an array
  here, answers as if at an address every unit divides; a JDK's starts at a multiple of 16 on
  the Linux host measured (glibc: 16 or 32 over 3,000 allocations), its answer for a unit above
  16 where the allocation fell (`deviations.md`, "Buffers").
- **Measured** (wasm): a program naming no coder is the same bytes, one making a
  `CharacterCodingException` (a strict file read) -34 to +2 B (that class defined earlier):
  `CharsetEncoder.encode` names it in its `throws`, so it enters the table with `Charset`'s
  members ("java.time: the regions"): the API's signature, no way around it. A private member
  answering the `IllegalStateException` of a change of state moved `RuntimeException` likewise
  in EVERY program: it throws instead and returns nothing.
- Pins: java-spec `the-buffers-are-arrays-read-in-an-order` (three encoders step by step, a
  decoder across a split sequence, a coder of the program's own, an aligned slice).

## References and the weak map (2026-11-23, k89)

**Invariant: `java.lang.ref` (`Reference`, `WeakReference`, `SoftReference`, `PhantomReference`,
`ReferenceQueue`, `Cleaner`) and `WeakHashMap` are Java source, and the collector of no target
clears a reference: the program's `clear()` and `enqueue()` do, `enqueue()` alone puts one on
its queue, a weak map keeps a key until it is removed, a cleaner's action runs where `clean()`
is called. Every other answer -- texts, refusals, the queue's order, the map's walks -- is a JDK
25's.** Written from the API documentation and JDK 25's answers to probes
([java-frontend-provenance.md](java-frontend-provenance.md)). The Clojure front end's
portable map keeps every key too ([clojure-frontend.md](clojure-frontend.md)).

- **Why no clearing, measured** (`Collect.java`, 2026-11-23): the specification lets a collector
  keep what it could reclaim, and a JDK under Epsilon (reclaiming nothing) answers every line as
  the four backends do (`Collect.epsilon.txt`); under the default one the difference shows only
  after `System.gc()` (a weak map of 101 keys at 1). A cache of 200,000 dropped keys stays whole
  under both with the default heap; at `-Xmx64m` the default collector clears some, and Epsilon,
  like the compiled class (run with `-Xmx128m`; the `.wasm` takes 151 MB), ends in
  `OutOfMemoryError`. wasm GC has no weak reference: clearing on the JVM and the interpreter
  alone would make the targets differ where a program can tell. `System.gc()` does nothing.
- **Read off the answers** (`Refs.java`, `Queue.java`, `Cleaners.java`): `enqueue()` with no
  queue clears and answers `false`; a reference goes on its queue once, a cleared one too;
  `clone()` throws `CloneNotSupportedException` with no message; a queue answers the last put
  first; `remove` with one there leaves the interrupt set; `Negative timeout value`; a cleaner
  checks `obj` before `action`, runs an action that threw no more and refuses a factory's `null`
  (`NullPointerException`) and started thread (`IllegalThreadStateException`), its thread
  waiting in `TIMED_WAITING`. `create()` starts none: no program can name that thread, and a
  thread on wasm makes functions resumable. A cleanable is a class of its own, a JDK's a
  `PhantomReference` (`deviations.md` says nothing of it).
- **The weak map's order** is a JDK's (`Weak.java`: a model over 600 seeded runs of every
  change, none walking otherwise): the buckets, the chains, the doubling, the walks and the
  lengths, `putAll` giving the length it grew to back where the map holds less than half of what
  it may (a source claiming 40 mappings and walking none reorders a map of five keys). The null
  key's bucket is the last, walked first; a JDK's is an identity hash code's, changing from run
  to run (`deviations.md`).
- **Differ from a JDK** (`deviations.md`): the words of a `NullPointerException`; `trySplit`
  answers `null`, as every spliterator of the subset's does.
- **Measured** (wasm): a program naming none of the classes is byte-identical; `notifyAll` in
  the queue's put is 60 KB of a thread's runtime, paid only where the program calls `enqueue()`,
  as a cache of weak keys never does.
- Pins: java-spec `a-reference-keeps-its-object-until-the-program-clears-it` (its imports are
  the corpus's), and the sealed `Reference` refused as javac does
  (`class is not allowed to extend sealed class: Reference ...`).

## The sublist and the walks of a list (2026-11-20, k62)

**Invariant: `AbstractList` keeps `protected int modCount`; `ArrayList`, `LinkedList` and
`Vector` count their changes of size in it; a walk of an `AbstractList` and a `SubList` of one
refuse with `ConcurrentModificationException` once the count moved behind them, where a JDK's
do.** Written from the API documentation and JDK 25's answers to probes
([java-frontend-provenance.md](java-frontend-provenance.md)).

- **A walk** (`IndexIterator`) re-reads the count after its own change, `set` too (a program's
  `set` may count); a removal leaving the cursor past the end is a refusal at `next`, not a
  silent stop. A part's walk ends at its own length (`walkEnd()`, overridden;
  `list instanceof SubList` in each walk was 800 B), which a change behind it does not move:
  past a removal at the tail `hasNext` is `false`, on a stale part `true`, then `next()`
  refuses. Not made: a part's own iterator as the walk both ways (+2,596 B of wasm in `SzOwn`).
- **A part** (`SubList`) checks the root's count after the index
  (`Index 9 out of bounds for length 2`, `Index: 9, Size: 2`), before it for `listIterator`;
  `subList` and `addAll(int, ..)` check the range against its own length first (`toIndex = 9`,
  `fromIndex(2) > toIndex(1)`): `subList` of a stale part MAKES a part that refuses when used;
  `addAll(i, nothing)` answers `false` unchecked; its spliterator knows its size from when it
  was made. A change through it is seen by a part of a part, its parent and its own walks, not
  by a sibling; a program's list that never counts is never refused.
- **`ArrayList`'s count** moves on `addAll` of nothing, `trimToSize`, `ensureCapacity` past the
  array, `replaceAll` and `sort` (each refusing a change its function makes), not on `set`,
  `removeIf` and `removeAll` of nothing. `ReversedList.subList` is the list's part of the other
  range, reversed, not `RandomAccess`; `LinkedList.Reversed.subList` the view's
  (`Range [2, 1) out of bounds for length 5`).
- **`removeRange` and `clear`**: `AbstractList.clear()` is `removeRange(0, size())`, which is
  `remove(from)` repeated, from the FRONT; `part.clear()` calls the ROOT's `removeRange` once,
  so a program's class overriding it sees every clear; `ArrayList.removeRange` is one change of
  `modCount` (an empty range too; `From Index: 3 > To Index: 1` reversed), not called by
  `ArrayList.clear()`. A range past the end of a program's list ends in its own refusal, a JDK's
  in a `NoSuchElementException` caused by it. Rejected: removing through `listIterator(from)` as
  the specification describes it (+9.7 and +7.7 KB: a virtual call bringing every walk of the
  program and the library).
- **`CopyOnWriteArrayList`'s part** (`COWSubList`, the name and `RandomAccess` a JDK's) checks
  the list's array against the one it last saw (`!=`) before every member but the iterator's, so
  a part of a part, a sibling and the parent refuse once one of them changes the list (a JDK's
  parts are flat); a change that changes nothing (`set` of the element there among them) leaves
  them fresh, `sort`, `replaceAll` and a part's `clear()` never. Its walks are over a copy
  (`for (x : part) part.add(0, x)` runs twice). The index comes first for `get`, `set`,
  `remove`, `addAll(i, ..)`, the change for `add(i, ..)`, `subList`, `listIterator`,
  `addAll(i, nothing)`. Rejected: a `lo` and a `hi` in the list's walk (+499 B in every program
  holding the list).
- **Left** (`deviations.md`): the part of a `LinkedList` or a program's list, which a JDK builds
  from the ROOT's iterator (a stale part's `subList` works, `next()` past the end is a
  `NoSuchElementException`, `remove()` before `next()` a `ConcurrentModificationException`),
  and, by the same cause, the class name: a JDK has two part classes, here one,
  `java.util.AbstractList$SubList`. A second class would cost every program holding a part, for
  `getClass()` and a stale part's answers, which a JDK's program does not rely on. A
  `CopyOnWriteArrayList` part's `trySplit` answers `null`, as no spliterator of the subset
  splits.
- Pins: java-spec `a-collection-is-java-source-and-a-program-s-class-can-be-one` (the walks,
  parts and counts, `removeRange` through `clear()`),
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`ArrayList`'s struct
  holds no `changes`).

**An index outside a `Vector` (2026-11-25, probes `Vec.java`, `Vec2.java`; JDK 25).** Each member
throws `ArrayIndexOutOfBoundsException` in its own words, checked in `Vector` before `ArrayList`'s
(an `ArrayList` refusal is `IndexOutOfBoundsException`): `elementAt`/`setElementAt`
`3 >= 3`; `get`/`set`/`remove` `Array index out of range: 3`; `removeElementAt` below zero
`Array index out of range: -1`; `add(int, ..)`/`insertElementAt` `4 > 3`; `addAll(int, ..)` any
bad index `Array index out of range: i`; `listIterator` unchanged (`Index: 4`).
- **A JDK words a negative index by its array's capacity** (`get(-1)`: `Index -1 out of bounds
  for length 10` of a default `Vector`, 3 of one made from a 3-element collection; `add(-1, ..)`:
  `arraycopy: source index -1 out of bounds for object array[N]`, N the capacity after the growth
  the add makes). The subset keeps none (`Vector extends ArrayList`, whose array is private and
  grows by half where a `Vector` doubles), so these words carry the SIZE: exact for a `Vector`
  whose capacity is its size, otherwise a deviation (`doc/en/java/deviations.md`). Keeping a
  capacity means shadowing every growth (`add`, `addAll`, `ensureCapacity`, `trimToSize`,
  `Vector(int)`); not made, no consumer.
- **Sizes** (2026-11-25, bytes, wasm P1 / component / JVM class): a program using eight members
  of `Vector` 137,258 / 141,072 / 166,693 before, 139,273 / 143,309 / 171,501 after; a program
  naming no `Vector` byte-identical (130,114 / 133,842 / 159,137).
- Pins: java-spec `a-deque-an-optional-the-utilities-and-the-older-classes` (the lines of
  `elementAt` through `addAll`, the negative index of `add`/`insertElementAt` left out).

## java.util.Formatter and the conversions a format lacked (2026-11-21, k85)

**Invariant: every conversion of a format is written and refused as a JDK 25 writes and refuses
it -- `%java-format` writes `%s %d %x %o %c %b %n %%`, `%java-format-float` `%f %e` (k95: "What
k82 left"), one Java method of the library (`java.util.Conversions.more`) the rest -- and a
program holds a branch of that method only where a control of its own can name the conversion
and it makes what the branch reads.** Written from the API documentation; what it leaves open
is a JDK's answers to probes.

- **The shape**: a `Formatter` of an `OutputStream` writes through a `BufferedWriter`, as a
  JDK's; an index's digits are no flags (`%10$5d`).
- **The questions** (`JavaIntrinsics.FORMAT_CONVERSIONS`) are answered while the method is
  lowered: the conversions the controls name (a computed one names all: ints and strings
  159,987 -> 177,181 B of wasm), the host's zone (some 62 KB) only where a format can be given a
  `long` or a `Date`. `printf` and `format` of `PrintStream`, `PrintWriter` and `Formatter` name
  their control where called (`JavaIntrinsics.FORMAT_CONTROLS`), so the library's computed
  controls name nothing (a program's own `PrintStream` -5,812 B).
- **A refusal is the run time's raise** (`Conversions.refuse` is `%java-raise`): with
  `throw new` a program formatting `%h` was 195,388 B, with raises 168,278 (a thrown object
  brings the condition report and its printer).
- **What a JDK answered**: `%g` rounds the shortest digits half up, a `BigDecimal`'s zero `%f`'s
  at scale 0 and `%e`'s at any other (`0.00` is `0.00000e-02`); `%a` rounds a precision of 1 to
  12 half to even, a subnormal after its first bit (`0x1.8p-1073`), and counts a width without
  the zeros a precision adds (`%020.3a` of 1.0 is 22 characters); `%t` reads a `long` and a
  `Date` as `Date` does (1582 has 355 days), divides `%ts` toward zero, refuses a
  `TemporalAccessor` lacking a field under the letter asking
  (`IllegalFormatConversionException`; `R` and `T` ask `H`), writes the year of the era for `Y`,
  `C`, `y` (`-12345` is `12346`), ISO's for `F` (`+12345`, `-0005`), and `%tZ` as an offset's id
  or a formatter's `z` in `Locale.US` (all 1,812 zones and instants asked:
  `probes/ZoneNames.java`). The refusals' order (of `%g` and `%a` Clojure's table) and words:
  `Conversion = 'tq'` for `%Tq` too; `MissingFormatWidthException` writes the flags in order,
  then the index (`%-1$g`), `T`'s letter in capitals (`%-TC`). A null array of arguments is a
  null for each specifier, a null under a precision cut (`%.1g` is `n`); `%E`, `%X` and `%C` of
  null and `%E` of an infinity are in capitals; a mismatch names the conversion in lower case
  (`e != java.lang.String`); a `Formattable` writes into a new `Formatter` over the same output,
  of the format's locale.
- **The grid** (`probes/Grid.java`, 9,885 lines): a JDK's lines on the four backends under
  `TZ=UTC` but the 512 refusals of `%s`; `Appended.java` and `Pieces.java` a JDK's but the
  padding (one append of the padded text, a JDK's a character at a time) and the refusal before
  appending.
- **Not there** (`.todo/k95`): the refusals of a flag or precision the run time's conversions do
  not take, every refusal made before a `Formatter` appends anything. The relative index
  `%<s`, and a double's conversions as a function of their own: "What k82 left" above.
  A `Formatter` of a file: "Files" below.
- **A format's locale**: `%t` writes the words of the locale any member is given, as a JDK 25
  does: the root
  (an unknown language too) `%tB` and `%tA` short (`Sep`, `Thu`), British `%tb`/`%th` `Sept`,
  Canadian `%tp` `a.m.`/`p.m.` (so `%tr` `P.M.`). **A zone's short name in the root is not
  always its offset**: `%tZ` is a formatter's `z` in the same locale on all 1,812 zones and
  instants in each of `ROOT`, `ENGLISH`, `UK`, `CANADA` (`Zones.java`), the root writing
  `GMT+hh:mm` on 1,492 only (`UTC`, `GMT`, `EDT`, `MSK`, a zone's standard offset in 1950 ...);
  a `long`'s and a `Date`'s host zone stays its offset. A JDK's `Singapore` in `CANADA` depends
  on what the run asked before (`MYT` or `GMT+08:00`); ours is `MYT`. The locale is handed
  (`Conversions.moreIn`) only where the controls can name `%t` or the program makes a
  `Formattable`, and it is no read of `Locale.US` or `Locale.ENGLISH` (`readsEnglish`): the k85
  size programs, `examples/java/shop`, `http/Server.java` and `hello-servlet` are the same
  bytes; a `Formatter` of no locale writing `%t` +2,692 B of wasm (its locale is not known where
  it is lowered).
- Pins: java-spec `a-formatter-writes-to-an-appendable-and-a-format-has-every-conversion`
  (standalone: the refusals as counts and a hash per conversion, each locale's words);
  `a-locale-of-any-language` (an unknown language's `%t`);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the branches a
  `BigInteger` and a `LocalDate` bring, the `NIL` of a program needing none).

## java.math (2026-11-20, k31)

`BigInteger`, `BigDecimal`, `MathContext` and `RoundingMode` are Java source written from the
API documentation; what it leaves open is a JDK 25's answers to a grid
(94,160 lines), which the
four backends print, all of it.

- **A `BigInteger` is the host's integer held in a field**: against a tagged value (a cons
  `(n . :big)`) a sum of small numbers costs 1.4 times on wasm, less as they grow, nothing on
  the JVM. Source was kept: an intrinsic's `toString`, `equals`, `hashCode` and class name are
  arms of run-time functions every program holds, a program's class could not extend it, and
  `BigDecimal` is source either way.
- **A `BigDecimal` is a `BigInteger`, a scale and the count of its digits once asked**: the
  specification's exact result at its preferred scale, then ONE rounding of an integer quotient
  (`pow(n, mc)`: the documentation's algorithm). In `add(x, mc)` **a number wholly below both
  the other's last digit and the rounding place is replaced by one unit just below them** (it
  moves the sum off the other number and across no boundary of any mode), and `compareTo`, the
  exact conversions, `longValue` and `doubleValue` decide by the place of the first digit
  before any power of ten is made: `1E+1000000000 + 1` at seven digits is seven digits of work,
  `1e1000000000` compares, overflows and is `Infinity` at once. `doubleValue` / `floatValue`
  round once (`%java-nearest-binary` of the ratio).
- **Read off the grid**: the hash codes; a bad digit refused with its group of digits (`For
  input string: "4567890x1"`, ` under radix 16` after it where the radix is not ten); an exact
  `divide(x, mc)` loses its trailing zeros as far as the preferred scale, a rounded one keeps
  them, `sqrt(mc)` loses them as far as `scale / 2` even where rounded (`0.5` at two digits,
  `DOWN`, is `0.7`); a division by zero at a scale is `/ by zero` where the scale moves a
  number at most 18 places and the moved dividend is below 2^63, else `BigInteger divide by
  zero` (224 probe lines); `Division impossible`, `Exponent overflow.`; a text stopping where a
  character must follow has NO message where it ends its array (every string: `"1e"`), `No
  digits found.` / `No exponent digits.` where a range ends inside a `char[]`.
- **`MessageFormat` asks `rontolisp.internal.Exact`** (`-0` where no digit is left), an
  interface, not two `instanceof`: a test of an interface and a call through it hold only the
  classes a program MADE, so a program with no big number pays 33 B; one naming neither class
  is byte-identical.
- **An enum may declare an overload of `valueOf` or `values`** (`RoundingMode.valueOf(int)`):
  `JavaClasses.enumMethod` looks for the signature; the name alone would hide the enum's own
  (`valueOf("X")` then `no suitable method found`).
- **YAVI**: `shelf/Price.java` beside the grid (`UntypedInput.convertNumber`, `decimal` and
  `typeName` lowered as written) prints a JDK's 19 lines on the four backends.
- **`String.format` writes the two by their own digits** (`java.util.Conversions.more`), only
  in a program that MADE a class under `Exact` (asked by name, so that no file is read:
  "java.util.Formatter and the conversions a format lacked"); making a `BigInteger` costs a
  formatting program 8,111 B of wasm whatever it formats, the arguments being an `Object[]`.
  Read off a JDK 25 (`Fmt.java` of the k26 artefacts, 1,006 lines): `%x` / `%o` write the sign
  ahead of the digits (`-0xff`, `(ff)`); `%f` / `%e` round half up; a zero's exponent is its
  scale's place (`0.00` is `0.000000e-02`); a width's zeros stand after the prefix and inside a
  negative number's parenthesis (`%(010d`).
- **The primes are Baillie-PSW** (`prime`: trial division by 2..47 through one remainder by
  47#, a strong test to base 2, a strong Lucas test with Selfridge's D), written from the
  literature, no recalled JDK structure. A JDK tests with random bases: at certainty 1 or 2 it
  calls composites prime by chance (`21`, `25`, Carmichael numbers, base-2 pseudoprimes), a
  different set each run, once at 5 (`4033`) and never at 100 over 1.4 M checks (2026-11-29,
  `.todo/artefacts/k90-java-library-the-primes-of-biginteger/`). The answers differ only
  where a JDK's is wrong by chance; `nextProbablePrime` (the least prime above) never
  differed. Read off probes: certainty `<= 0` is `true`, a negative number answers for its
  magnitude, `start < 0: n`. Cost (Wide.java of the artefacts, every answer equal): JDK 7.5 s, JVM 27.8 s,
  wasm 69.9 s.
- **`new BigInteger(numBits, rnd)` is one `rnd.nextBytes` of `ceil(numBits / 8)` bytes**, the
  high byte first, its bits above `numBits` cleared; `0` asks nothing (probes: a logging and a
  fixed-bytes `Random`).
- **`probablePrime` and `new BigInteger(bitLength, certainty, rnd)` search by the library's
  own rule** (the user's decision, 2026-11-30: a value other than a JDK's is acceptable):
  `new BigInteger(bitLength, rnd)` with its highest and lowest bits set, drawn again until
  `prime` (a random search, Handbook of Applied Cryptography 4.44); the certainty is unused.
  A JDK's value is not reachable: its test draws its bases from `rnd` (the calls between
  candidates change with the certainty: `CallLog.out`), its internal algorithm. So the corpus
  prints properties, never the number (bit length, prime, the same seed's same number).
  Refusals read off `PrimeEdges.out`: `bitLength < 2` first, then a `null` `rnd` (named
  `nextBytes` at every length; a JDK names `nextInt()` below 95 bits), then `Prime search
  implementation restriction on bitLength` from 2^30 (checked before the draw; a JDK draws
  first, and its limit below 2^30 is not measured). 512 bits on wasm: 0.25 s.
- A program with a `BigInteger` and a `Random` and no `probablePrime`: byte-identical wasm,
  component and `.class` (2026-11-29, again 2026-11-30).
- Pins: the `standalone:` case `big-integers-and-decimals-compute-round-and-print-exactly` (a
  class under `Number` changes how the corpus program lowers `Number`); the parentheses line of
  `format-renders-the-conversions-programs-write`;
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (a format's third
  function `NIL` with no such number); `valueOf(int)` of an enum in
  `an-enum-is-a-class-whose-constants-are-made-once`.

## java.text: DecimalFormat, NumberFormat, ChoiceFormat and a message's number and choice types (2026-11-30, k87)

**Invariant: `DecimalFormat`, `NumberFormat`, `DecimalFormatSymbols` and `ChoiceFormat` read a
pattern, write a number and read a text back as JDK 25 answers, on the four backends; a
`MessageFormat` makes a format of the type `number` or `choice` only in a program whose
patterns can name one. A program naming none of it holds none of it.** Provenance: every rule
is a JDK 25's answer to a probe of `.todo/artefacts/k87-java-library-java-text-beyond-messageformat/`
(its `README.md` maps each probe to what it settled); nothing of OpenJDK's source or Javadoc
prose.

- **The grammar is a counting of the pattern's characters wherever they stand**
  (`DecimalFormat.part`): `#`, `0`, `,` and `.` count even after the suffix began (`0x0` is
  `#00x`); a `#` after a `0` counts on the right and is refused at the end unless a point
  precedes it; a `0` after such a `#` is refused at once (`Unexpected '0'`); a pattern of no
  `0` and a point has its last `#` before the point, or its first after it, made a `0`; an
  empty negative part is none, one whose affixes are the positive's is the default; a
  negative part's number is read and not checked. `Grammar.java` (every pattern of up to four
  of ten characters and of five of six: 18,887 lines, 14,438 refusals in seven wordings):
  identical on the four backends. Kept as a JDK's quirk: an unquoted exponent letter in the
  suffix after the exponent (`0E0E`) makes the negative prefix the positive's with no suffix
  (52 of the probe's patterns).
- **A double is written by the shortest digits**, a whole number from 2^53 to 2^63 by its own
  digits with the last 0, 1 or 2 rounded half up as the exponent grows (`MessageFormat`'s rule,
  now shared): of 2,000,000 doubles (`Digits.java`) the digits differ only at 2^63..2^65 (5)
  and at 2^84 (32 of 961), a JDK's older digits (`deviations.md`, as `MessageFormat`'s).
  Rounding is of those digits in the mode: a tie in them is decided by the double's own value
  (the native `DecimalFormat.side`, `(rational x)` against the digits), but **a whole number
  below 2^63 rounds a tie away from zero in every half mode** (`125.0` at two digits is
  `1.3E2`, `125L` `1.2E2`: `WholeTies.java`), and **a number whose first digit stands two or
  more places past the last kept is zero in every mode, UNNECESSARY too** (`0.05` at `0` is
  `0` under UP). A long, a `BigDecimal` and a `BigInteger` (their plain digits through
  `rontolisp.internal.Exact.plain`) are exact; a multiplier multiplies a double as a double
  and the others exactly.
- **Scientific notation** keeps `maxInt + maxFrac` significant digits and at least
  `minInt + minFrac`; where `maxInt > minInt` and `maxInt > 1` the exponent is a multiple of
  `maxInt` and the integer digits are 1 to `maxInt`, else exactly `minInt` (`#E0` writes
  `.1E1`, and nothing but `E0` for zero).
- **Reading** (`Parse`, `ParseEdges`, `ParseWhole`): NaN only at the start; the longer prefix,
  and of equal ones the longer suffix; grouping separators skipped before the point and given
  back where no digit follows (`1,E3` is 1000 at index 1); the exponent's sign is the minus
  symbol alone; reading integers only, the whole number is read and the index left at its
  point; a multiplier divides (a Long where the quotient is whole, a BigDecimal at its own
  scale in the rounding mode where it has no end). Strict reading (JDK 23's `setStrict`) is
  refused by name at the parse: its rules (`Strict.java`) are not worked out.
- **The locales** (`DecimalFormatSymbols`, `NumberFormat`): the root, an unknown language and
  the English ones have the same symbols and patterns but the currency pattern (the root's
  `¤` and a no-break space) and the currency, the region's: US `$` or `US$`, GB `£`, CA `$` or
  `CA$`, none `¤` `XXX` (`Regions.java`); any other region's currency is refused where it is
  asked for. `getCurrency` is not there (a `Currency` has no locale). The symbols' hash code is our
  own: a JDK's follows its `Currency`'s identity and changes from run to run (`Hashes.java`).
  `NumberFormat.hashCode` is `37 * maxInt + 3` (the maximum capped at 309 in a
  `DecimalFormat`), `DecimalFormat`'s 37 times that plus the positive prefix's,
  `ChoiceFormat`'s the count of the limits xor the last text's: read off the probes.
- **Who pays** (wasm Preview 1 / component, 2026-11-30): a program naming no `java.text` class
  is byte-identical (`Hello` 21,848 / 24,036 B, its `.class` too). A message of an untyped
  pattern (`MessageFormat.format("{0} items cost {1} at {2}", ..)`) 165,030 -> 170,815 B:
  `Format` above `MessageFormat`, its `toString` (JDK 23's) through `toPattern` in the string
  dispatcher, a `FieldPosition`; a log record with parameters 356,714 -> 366,914. **Without the
  question below they were 291,156 and 489,500** (every NumberFormat and ChoiceFormat in every
  message). A `DecimalFormat` writing is 182,567 B, reading too 217,558, as a BigDecimal
  284,266; a message of `{0,number,#.##}` and a choice 287,451. The locales' names of the two
  `toString`s are `LocaleNames`, a class of no fields: in `DecimalFormat` they brought its
  constants into every message.
- **The questions** (`JavaIntrinsics`): `MessageFormat.typed()` is answered by whether a
  pattern of the program can name `number` or `choice`: a constant given to a member of
  `MESSAGE_PATTERNS` (MessageFormat's constructors, `applyPattern`, `format`; `Logger.log` and
  `logp` with parameters) names its types (`JavaLowering.namesMessageType`, a closed argument's
  type of either case), a computed one or a call of `LogRecord.setParameters` all of them; the
  library's own calls pass on what a call of the program named. A type no call gives (a JUnit
  test's name) is refused as the other types are. `MessageFormat.decimals()` and `choices()`
  (MADE) keep `toPattern` and the choice's recursion out of a program making neither;
  `DecimalFormat.bigDecimals()` (REACHES `setParseBigDecimal`) keeps BigDecimal out of a
  reading. **Trap: a question asked in a nested class names its class**
  (`DecimalFormat.bigDecimals()` in `Read`): unqualified, the lowering looks for it under the
  nested class and does not fold it -- the native answers NIL where it runs, but the branch
  and all it reaches stay (the IR showed `(IF (IF NIL ..) ..)`).
- **A JDK as the harness of the library**: the item compiled the library's `java.text` files
  as a patch of `java.base` (`javac --patch-module`), the natives stubbed, so that every probe
  ran against them in seconds; the four backends were checked after.
- Not there (the item's rest, `.todo/k87`): `DateFormat`, `SimpleDateFormat`,
  `DateFormatSymbols` and MessageFormat's date and time types, `MessageFormat.parse`,
  `CompactNumberFormat`, strict reading, `BreakIterator`, `Collator`, the character
  iterators, `AttributedString`, `formatToCharacterIterator`.
- Pins: java-spec `standalone:` `numbers-are-written-read-and-chosen-by-the-formats-of-java-text`;
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the three
  questions); `RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot` (a date
  type refused by name).

## java.beans and what Spring's binding reaches

- **Written from the Javadoc and probes of JDK 25** (the probes' answers are the java-spec
  expectations): `PropertyEditor`, `PropertyEditorSupport`, `PropertyChangeListener`/`Event`,
  `FeatureDescriptor`, `ParameterDescriptor`, `BeanDescriptor`, `MethodDescriptor`,
  `EventSetDescriptor`, `PropertyDescriptor`, `IndexedPropertyDescriptor`, `BeanInfo`,
  `SimpleBeanInfo`, `IntrospectionException`, `Introspector` (no `getBeanInfo`),
  `ConstructorProperties`; beside them `java.util.Currency`, `HexFormat`,
  `TooManyListenersException`, `org.xml.sax.InputSource` and `java.security.ProtectionDomain`
  (what it answers: "Resources"), which Spring's default editors and property filter name.
- **Spring 7.1 needs no `Introspector.getBeanInfo`**: `SimpleBeanInfoFactory` /
  `PropertyDescriptorUtils` make the descriptors. What it relies on: `PropertyDescriptor(String,
  Method, Method)` calls the overridable `setReadMethod`/`setWriteMethod`
  (`BasicPropertyDescriptor`), `GenericTypeAwarePropertyDescriptor` calls `super(name, null,
  null)`.
- **Probed traps**: the names constructor resolves its methods lazily through
  `getReadMethod()`/`getWriteMethod()` (a subclass's overrides are what it asks);
  `getPropertyType` computes from the getters when nothing set it; `equals` ignores the name;
  the indexed methods constructor calls no overridable `setIndexed*`. `PropertyEditorSupport`
  fires on every `setValue`, one event shared by the listeners, of a snapshot of them.
  `FeatureDescriptor.toString`'s values are a `Hashtable`'s order.
- **A JDK overload the library lacks beside one it has is the same refusal as a missing method**
  (`JavaLowering.jdkOverloads`, by the members table's count of that name and arity, bridges
  left out): in a dependency a warning and `NoSuchMethodError` where it runs, not a type error
  (`Jsr354NumberFormatAnnotationFormatterFactory`'s `Currency.getInstance(Locale)` stopped
  `@EnableWebMvc` at compile time once `Currency` existed).
- **Known differences from a JDK**: an NPE's message (none), identity hash codes, the order of
  an `IndexedPropertyDescriptor`'s calls of its own overridden getters, a `Currency` code or a
  name holding a character beyond the BMP (UTF-16 units counted).
- **Cost** (the same base; raw / gzip -9): spring-di 4,045,275 / 1,423,882 -> 4,170,789 /
  1,470,868; hello-mvcfn-spring's Worker 5,143,782 / 1,512,477 -> 5,229,864 / 1,542,183. Of
  spring-di's +108,095 code bytes: Spring's property access now lowered 44.7 K, its default
  editors 16.6 K, `java.text` reached by `CustomNumberEditor` 11.6 K, `java.beans` 11.1 K,
  `java.time` 5.2 K, `java.util` (HexFormat 2.9 K, Currency 1.1 K) 5.0 K. Output unchanged. The
  Java examples not on Spring are byte-identical but shiori (-20: a reflected JDK member's
  `Currency` is the class now, not an absent one's stand-in).
- Pins: java-spec `an-editor-of-the-program-s-own-extends-property-editor-support`,
  `a-property-descriptor-finds-a-bean-s-accessors-by-reflection`, and Currency, HexFormat and
  InputSource in `a-deque-an-optional-the-utilities-and-the-older-classes`.

## java.time (2026-11-20, k35)

The date and time classes, zones, clocks, fields and units (`doc/en/java/classes.md`) are Java
source written from the API documentation; what it leaves open, each answer and each refusal,
is a JDK 25's answers to a grid
(27,197
lines), which the four backends print, all of it.

- **The calendar is arithmetic over the day counted from 0000-01-01** (`Iso`), our own
  formulation, no port: 800 seeded days agree with a JDK over the whole range.
- **A text is read first and its fields checked after** (`IsoText`, one scanner for the eight
  ISO forms), which gives a JDK's three refusals (`could not be parsed at index n`, `unparsed
  text found at index n`, `could not be parsed: <why>` with the `DateTimeException` as cause).
  Read off the grid: fields are refused year, month, day, date, minute, hour, second, then the
  offset's range, but an offset's hours of 24 to 59 at once (`Value out of range: Hour[0-23],
  Minute[0-59], Second[0-59]`), before a wrong month and unparsed text; `Instant.parse` reads
  `24:00:00` as the next day and a second 60 after `23:59` as 59, and refuses wrong fields at
  index 0 with no cause; `Year.parse` alone takes any sign and one to nine digits; `10:15:3` is
  `10:15` and unparsed text at 5; in `10:15+01:00[+02:00]` the offset places the instant and
  the zone writes it (`11:15+02:00`); a text over 64 characters is cut to 64 and `...`. **Not
  copied**: the order of the fields a JDK lists as making no value (`Unable to obtain Instant
  from TemporalAccessor: {..}`) changes from run to run (a hash map of enum constants); the
  library writes one, the corpus compares the words before the brace.
- **Read off the grid, in no documentation**: the hash codes (a region's its id's;
  `ValueRange` and `ZoneRules` hash to numbers of ours, the clocks to a JDK's: 26 clocks of
  the four kinds); a date's
  `compareTo` is
  the difference of the first differing field; `LocalDate.plusDays` past the last day names the
  year within 59 days of December's start, else the epoch day; `INSTANT_SECONDS`' range is an
  `Instant`'s; `Instant.until` in milli- and microseconds cuts toward zero; `ZoneOffset.of`
  reads by the text's length (`UT` is `non numeric characters found: U0T`).
- **A zone every program knows keeps one offset**: an offset, `UTC` / `GMT` / `UT` (as a JDK
  normalizes them: `UTC+1` is `UTC+01:00`) and the 42 names of the tz database fixed by
  definition (computed, no table). **A region whose offset changes is known to a program that
  holds it** ("java.time: the regions"), to any other unknown (`ZoneRulesException: Unknown
  time-zone ID`), as a name its database lacks is under a JDK. Rejected: every region in every
  program reading a zoned text (some 123 KB plainly encoded, more than a tenth of the YAVI
  schema example: `Zones.java` of the artefacts, asked of JDK 25's `java.time.zone`); the
  host's rules -- wasm has no host to ask, and a zoned text would read differently on the four
  backends.
- **`ZoneId.systemDefault()` is the host's offset NOW** as a `ZoneOffset` (the region `TZ`
  names where the program holds it: "java.time: the regions"): `%local-time-offset` is the one
  question every backend can answer (`.kb/time-environment-builtins.md`; on wasm `TZ` and the
  zone files, else UTC, 2.3 KB for the reader). `Instant.now()` is `%unix-nano-time`; nothing
  else is native.
- **A class object costs with its interfaces**: of the 119,841 B of wasm the YAVI schema
  example grew by, 14 KB are 15 class objects (the eight classes and the seven interfaces above
  them). A program naming none is byte-identical.
- **YAVI**: `shelf/Loan.java` beside the grid (`UntypedInput`'s table and the `Year` arm of
  `convertNumber` lowered as written) prints a JDK's 77 lines on the four backends.
- `Duration.dividedBy` is `.todo/k95`'s.
- Pins: java-spec `dates-times-and-instants-are-read-from-their-texts-and-computed-with`; a
  class the subset lacks (`java.util.SplittableRandom`, `java.util.Observer`) in
  `JavaLoweringTest#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches` and the library
  of `a-program-uses-a-library-read-as-source-from-its-source-path`.

## java.time: the regions (2026-11-20, k42)

**Invariant: a program holds the regions of the tz database it names, each with the changes of
its offset as a JDK's `java.time.zone` answers them; a program that holds none has nothing of
what a region needs -- the forms it had before.** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md).

- **Who pays.** `ZoneId.of`, `getAvailableZoneIds` and the `ZoneRulesProvider` members naming a
  zone are natives whose emitter notes the name (`JavaLowering.namesZone`): a constant region
  adds it, a computed name or the question for the names every region; a session carries what
  was noted. A zoned text a file of the program or of a library of the source path parses
  brings what it names (`JavaLowering.readsZones`), so a YAVI schema asking for a
  `ZonedDateTime` reads `"..[Asia/Tokyo]"` as a JDK does, not as a violation (+80,068 B, a
  computed text bringing every region; YAVI 0.18.1 reaches `ZonedDateTime::parse` in no other
  schema). The host's zone brings nothing.
- **No option of the compile holds regions** (decided k51): the source says it already -- a
  constant `ZoneId.of` per region, one `ZoneId.getAvailableZoneIds()` for all -- the same way
  on the CLI, the Maven plugin, the playground and a session, where an option would be one more
  input to four embedders and the same text would compile to two behaviours.
- **`ZoneId.regional()` is a question answered while lowering** (`JavaIntrinsics.answered`),
  behind which stands everything a region needs, so a program without one lowers the same forms
  (YAVI's `Member.java` the same bytes). **A class enters the table where a member of a class
  already there names it**, so a new API member naming a class moves the order of the forms:
  none can keep the bytes.
- **The table** (`src/main/resources/am/ik/rontolisp/java/zone-rules.txt`, read by `JavaZones`)
  is generated by `JavaZoneRulesTest` from the running JDK's public `java.time.zone` and pinned
  to it, the `UnicodeNormalizationTablesTest` way: a zone's `getTransitions()`, its
  `getTransitionRules()`, and its standard offset, which no list holds, asked every five days
  from 1800 to 2100 and a change found to the second. JDK 25.0.5 answers tz database 2026e: 562
  names beside the 42 computed ones (`SystemV/`'s seven fixed names are in the table), 329 sets
  of rules. A line is the names sharing a set, then its text; `tzdb` names the version, `short`
  the pairs of `ZoneId.SHORT_IDS` (JDK 25 maps `EST` to `America/Panama`, `MST` and `HST` to
  regions too, where JDK 8's documentation had offsets). **A JDK with a newer tz database fails
  the test**, which writes `target/zone-rules.txt`; an older one is skipped, saying so (a JDK
  update moves the tz database inside a feature release, where it does not move Unicode).
  `ZoneRulesProvider` is this table's: `getRules` refuses `UT` and offsets with a JDK's
  `ZoneRulesException`; no `registerProvider`.
- **The encoding** (`JavaZoneRulesTest.text`): numbers in digits of five bits and a sixth
  saying more follow, in `$` to `d` without the backslash; a set is its offsets, the two it
  starts with, its yearly rules, then its changes as runs of years one wall-clock rule gives.
  Measured over all sets: a change as seconds since the one before and an offset 123 KB; runs
  with three offsets each 51 KB; what ships 40,825 B. Not taken: sharing a set's tail (a sixth
  of the changes saved); a dictionary across sets (half the runs' rules are distinct: the
  references cost what it saves); gzip (some 15 KB). **Copies of an earlier set's runs** (k51)
  save 11,492 B of the runs' 35,456, only in a program holding all, while a reader following
  them costs every program holding a region 5,867 B of wasm (measured 2026-11-20; with an
  `int[]` and an exception of its own `placed` also lost 2,181 B of the type-test fold's
  proofs) and `JavaZones.table` would have to resolve a copy whose set is not held. Not taken.
- **A program's table** holds only its regions (`JavaZones.table`): all 46,661 B, `Asia/Tokyo`
  alone 57, `Europe/Paris` 328. **Not taken: a region as arrays the compiler writes** (k51), to
  spare the reader: Paris's 102 changes as three `long[]` literals are 38,732 B of wasm (each
  second past an `i31` a boxed literal), so the reader (13.2 KB, most of it array accesses:
  "Numbers") is the cheaper half from the first region on.
- **A zone table stays text** (2026-12-18): every target carries the regions' tables as
  written; with `WasmDataPack` packing every non-served target's whole image, its LZ4
  reads the text smaller than pre-packing a table (all regions: rules 46,660 -> 26,320 B,
  written 53,901 -> 18,740, read 26,831 -> 10,333; 55,393 in all, against 61,445 for
  pre-packed chars packed again) and needs no decoder. The
  display-name parts (`Step.ZoneText.print`/`read`) are reached -- Spring's `HttpHeaders`
  has `zzz` patterns -- so the names tables are needed, and the dynamic lookups
  (`ZoneIdEditor.setAsText`'s `ZoneId.of(String)`, `TimeZone.getDefault`,
  `TimeZoneEditor.setAsText`) are statically reached, so `everyRegion` stays (levers 1a
  and 1c found no cut).
- **The rules in the library** (`ZoneChanges`, under `ZoneRules`, which stays the rules of one
  offset): `java.time` asks them in numbers through natives, so `java.time.zone` has no public
  member a JDK lacks. Read off a JDK, in no documentation: a yearly rule counts only past the
  last listed change of the clock and not at all where none is listed (`ZoneRules.of` with
  rules alone answers its base offset for good); a change is before any instant after its
  second, to the nanosecond; a local date-time from the lesser to the greater of a change's two
  local times is in its gap or overlap, the greater excluded; `isFixedOffset` wants no list and
  equal base offsets, and such rules equal `ZoneRules.of(offset)`.
- **A `ZonedDateTime` in a region** moves and settles as a JDK answers (pinned);
  `LocalDate.atStartOfDay` of a skipped midnight is where the gap ends, not midnight moved by
  its length (Toronto 1919-03-31 is `00:30`).
- **`ZoneId.systemDefault()`** in a program holding a region is the zone the host names where
  the program knows it, else the host's offset now. The name, as JDK 25.0.5 answered on Linux:
  `TZ` less a leading colon, or where it is unset or empty the link `/etc/localtime`'s path
  after `zoneinfo/` (`%read-link`: a `.wasm` reads it where `/etc` is granted). A JDK answers
  `GMT+09:00` for `TZ=JST-9` and `GMT` for a name it lacks; here the offset now. Pinned by
  `LocalTimeZoneTest` (`TZ=:<zone>` on the four backends, an `/etc` of the test's on the two
  wasm legs).
- **Five years of yearly rules are kept** (k51): past the last change, `ZoneChanges` keeps the
  changes of the five years about the one the seconds divided by an average Gregorian year
  (31,556,952) give -- the second's year or one beside it (the calendar is never more than 1.2
  days off the average over 400 years), so the window holds the year before and after -- until
  a question leaves it. Against a `LocalDate` and six `Yearly.at` per question (Paris, ns, wasm
  / JVM / JDK): `ZonedDateTime.of(local, zone)` 5,286 -> 2,214 / 1,367 -> 724 / 282;
  `ZoneRules.getOffset(Instant)` 3,572 -> 1,089 / 1,654 -> 437 / 81. Cost: 6.7 KB of wasm in a
  program holding a region; a one-year window bounded by `LocalDate` cost 8.9 KB, an index
  computed per element 9.7.
- **What a program pays** (wasm, `ZonedDateTime.of(.., ZoneId.of(..)).plusHours(1)`, less the
  five years): `"UTC"` as without regions, `"Asia/Tokyo"` +50,261 B. **What cost**: a list of
  `ZoneOffsetTransition`, a `HashMap` or a `Duration` brings each class with its `toString` /
  `equals` / `hashCode` (arrays of numbers do not); a cast brings `ClassCastException` and
  `%class-name`; `System.arraycopy` 6 KB of `replace`; `"..." + offset` of a value the backend
  cannot type is the generic `%string`, whose float arm keeps 17 KB of float printing
  (`offset.getId()` does not).
- **The walk** (every
  change of the 604 zones and the instants and local date-times about it, 362,528 lines): the
  four backends print a JDK's 605 lines.
- **A newer tz database**: under a JDK that has it, `./mvnw test -Dtest=JavaZoneRulesTest`
  fails and writes `target/zone-rules.txt`; copy it over the shipped file, run the test again,
  then `-Dtest=JavaSpecE2eTest` (the region case's lines are the JDK's own) and the walk on the
  four backends.
- Pins: `JavaZoneRulesTest` (the shipped table is the JDK's; a program's table holds what it
  names by every route above; a program naming none has no form of `ZoneChanges`; a session
  goes on holding); java-spec `a-program-holds-the-regions-of-the-tz-database-it-names` (a file
  of its own: the corpus's one program holds no region); `LocalTimeZoneTest` (the host's zone).

## java.time: the formatter (2026-11-20, k43)

**Invariant: a formatter writes a value through the parts its pattern or builder names, reads a
text back through them and makes the fields a date and a time in its resolver style, as a JDK
25 answers; a program that makes no formatter has nothing of it, one that reads no ISO form
makes none, and the classes read a value of another class through its fields only in a program
that can hold one.** Provenance: [java-frontend-provenance.md](java-frontend-provenance.md).

- **The shape** (`java.time.format`): `Patterns` makes a pattern's parts by the API
  documentation's table of letters; `Texts` holds the words of the five locales `Locale` has,
  CLDR's as a JDK writes them (the root's `BCE`, the British `Sept` and `am`, the Canadian
  `a.m.`); `Parsed` has the name a JDK's refusals show (`of type java.time.format.Parsed`).
- **The classes' own `parse` stays `IsoText`'s**, the formatter a second reader of the same
  fields: `LocalDate.parse(text)` is 141,206 B of wasm, with `ISO_LOCAL_DATE` 365,475, which
  one engine would put in every program reading a date. The java.time grid's 503 texts read
  through the ISO forms give the JDK's answers, so the two readers agree.
- **Read off the grid**
  (8,394 lines,
  a JDK's lines on the four backends), in no documentation: the digits a number takes beside
  its neighbours (a run's first reads at most 19, one fewer where 19 pass a long; leniently
  nine: "java.time: what the formatter left"), which sign in which style (`EXCEEDS_PAD`; no
  `-0`), the base of a reduced number, which of two equal words wins (the later: `J` is July),
  the no-offset text read first (`x` reads `+0030` as `+00`), a zone's name the longest the
  program has (`Step.region0` notes no name), a second 60 as 59 (`parsedLeapSecond`), a setting
  changed in a failed optional part staying changed; resolving, style by style: a year of an
  era is a year (strictly only beside an era or a year), a date strictly `LocalDate.of`,
  smartly cut to the month's last day, leniently added up, a time checked minute, hour (smartly
  `24:00` is the next day), second, nanosecond, every field left checked against the date or
  the time (`Conflict found: Field .. derived from ..`; a conversion's conflict `while
  resolving` the field), half a day alone its middle (`AM` is `06:00`).
- **Who pays: two questions answered while lowering** (`JavaIntrinsics.answered`).
  `DateTimeFormatter.wanted()` makes an ISO form only where the program reads its static field
  (a parse by a pattern 428,993 B, 446,350 with every form made); `Iso.foreign()` lets `from`
  read another class's value through its fields only where the program can hold one
  (`JavaLowering.foreignTemporals`; a session always): `LocalDate.until` 167,943 B, 202,041
  otherwise. A program making no formatter is unchanged: the same bytes, or the same forms in
  another order. Of a pattern-format program's wasm, 16 KB are the float arm of a generic
  `%string` that `"" + field` of an interface type brings.
- **YAVI**: `CharSequenceConstraint.isoLocalDate()` and `localDate(pattern)` run: the
  artefacts' `yavi/Event.java` prints a JDK's lines on the four backends. Strictly a pattern of
  `yyyy` makes no date (the year of an era stays a field), so such a check takes `2026-02-30`
  as a JDK does.
- Pins: java-spec `a-formatter-writes-and-reads-a-date-by-a-pattern` (standalone: the corpus
  program makes no formatter);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the two questions).

## java.time: what the formatter left (2026-11-20, k52)

**Invariant: the classes and the pattern letters below write, read and resolve as a JDK 25
answers; a program pays for the calendar only where it can ask a value for it, for resolving a
field that is no `ChronoField` only where it makes one, and for the letters of weeks, quarters
and Julian days only where a pattern of it can name one.** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md). The grid (`Grid.java`, 4,561 lines,
a JDK's lines on the four backends) and the sizes were measured.

- **The classes** and a JDK's texts: `MonthDay` (`Unable to obtain MonthDay from
  TemporalAccessor: {MonthOfYear=.., DayOfMonth=..},ISO of type java.time.format.Parsed`, the
  list in one order), `OffsetTime` (an offset past 18 hours: `Unable to obtain OffsetTime ..
  {OffsetSeconds=n},ISO resolved to <time>`), `InstantSource` (clocks in UTC:
  `FixedClock[..,Z]`, `SystemInstantSource`, `SourceClock[source,zone]`), `datesUntil` (the
  count estimated by 146,097 days in 4,800 months, so `MIN.datesUntil(MAX, P1M).count()` runs
  no date).
- **The calendar** (`Chronology`, `IsoChronology`, `Era`, `IsoEra`, `ChronoPeriod`) is paid
  only where the program reaches `TemporalQueries.chronology()` (`JavaLowering.reach`):
  answered unasked in every class, a program writing by a pattern grew 1.3 KB. Read off the
  answers: `ChronoLocalDate.from` of a value of no calendar names `class java.time.LocalTime`;
  `epochSecond` refuses the year, month, day of the month, hour, minute, second, then the date.
  **Not copied**: `IsoChronology.hashCode` is a class's identity under a JDK (it moves with
  `-Xshare:off`), so ours hashes as an object.
- **`IsoFields`, `JulianFields`, `WeekFields`** are written from the definitions (ISO-8601's
  week 1 holds January 4; a locale's week 1 is the first of the period holding `minimalDays` of
  its days), one formula for all (`WeekFields.weekOne`), compared with a JDK over all 49
  `WeekFields` and 382 seeded dates. A refusal names what a JDK reads first (`Unsupported
  field: DayOfWeek`). `WeekFields.of(Locale)`: `UK` Monday and 4, the others Sunday and 1.
  **The premise was wrong** (measured 2026-11-20, JDK 25.0.5): under `C.UTF-8` a JDK's default
  locale is `en`, whose weeks start on Sunday with one day, as under `en_US.UTF-8`; only
  `en_GB` differs.
- **Resolving a field that is no `ChronoField`** (`Parsed.resolveOthers`, only where the
  program makes such a field; after the time's fields are made hours, "java.time: an instant
  read beside a date or a time"): each, in the order read, is asked `resolve(map, parsed, style)`,
  a change asking the first again; fifty changes are `One of the parsed fields has an
  incorrectly implemented resolve method`; two dates are `two different dates`, two times
  `different times`; the week fields' rules are read off the grid. **Not copied**: a JDK
  resolves them in the order of a hash map of identity hashes, which changes from run to run
  (user docs).
- **The letters** `Y`, `w`, `W`, `e`, `c` (`Localized(..)` in the text), `Q`, `q` (the words
  `1st quarter`, `Q1`, `1`), `g` and `ISO_WEEK_DATE` are paid only where a pattern can name
  them: `ofPattern` and `appendPattern` are natives whose emitters note the letters of a
  constant pattern outside its quotes, every letter for a computed one
  (`JavaLowering.namesPattern`). A computed pattern pays 429,380 -> 495,505 B, and so does
  YAVI's `isoLocalDate()`, whose `localDate(pattern)` passes its pattern on (`yavi/Event.java`
  946,257 -> 1,020,590); a program naming none of it is the same bytes or 20 fewer.
- **Runs of numbers** (1,760 lines of `Runs`): leniently a number of no fixed width reads one
  to nine digits and those it keeps for the numbers after it; one appended right after a run
  ends it (`Step.Digits.ended`); a fraction of a fixed count and no point is one of a run.
  `uuuuMMddHHmmssSSS` reads `20260307123456789`.
- **Type arguments are checked once the outermost declaration is complete**
  (`JavaClasses.complete`): checked while another was completed, before its supertypes were
  set, they made `LocalDate` "not within bounds"; a program of several files can hit the same.
- Pins: java-spec `weeks-quarters-a-month-day-an-offset-time-and-the-iso-calendar`
  (standalone); `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the
  letters, the resolving and the calendar where a program names them);
  `JavaLoweringTest#aProgramOfSeveralFilesIsReadFromItsSourceTree` (the type argument).

## java.time: the names in words, the localized forms and a day's periods (2026-11-20, k57)

**Invariant: a formatter writes and reads a zone's name in words, a localized form and a
period of the day as a JDK 25 does in the five locales `Locale` has, among the zones the
program has; a program pays for the names of the regions it holds, and for each of the
three only where it can make the part that writes it.** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md). The grid (`Grid.java`: a JDK's
lines on the four backends) and the sizes were measured.

- **The localized forms** are the patterns a JDK answers to `getLocalizedDateTimePattern` in
  the four kinds of locale (`Texts.kind`: the root, English for `ENGLISH` and `US`, British,
  Canadian), made into parts once per kind (`Step.Styled`). A value with no date shows the
  calendar in its refusal (`Unable to extract ZoneId from temporal 12:00 with chronology ISO`).
- **A zone's names**: `zone-names.txt`, generated by `JavaZoneRulesTest` from a running JDK's
  public `TimeZone`, `ZoneId`, `DateFormatSymbols` and `DateTimeFormatter` -- regenerate it
  there, never by hand; `JavaZoneNames` makes a program's tables of the regions it holds
  (`ZoneNames.written0`, `read0`). UTC's, GMT's and the fixed zones' names are rules the
  generator asserts (`ZoneNames.fixed`).
- **A name a JDK writes as an offset** (`GMT-05:00`) is the zone's offset when the JDK runs,
  not at the instant written. Measured 2026-11-21 (JDK 25.0.5 at 61 clocks, 1970 to 2030): a
  standard name's is `ZoneRules.getStandardOffset(now)` (604 zones, no difference; 213 change
  with the clock); a daylight name's moves with the zone's past daylight time, not `raw +
  getDSTSavings`, by a function not worked out. **So time passing fails `JavaZoneRulesTest`**
  (at 2024-06-15 in 11 regions) until the file is regenerated. A program carries the snapshot
  of the jar's tz database, as it carries its rules (user docs, "A program holds the
  regions"). Not taken: computing the name where the program runs (a clock read and the rules
  in every program writing one, and that function to find, for a change none is pending of in
  2026e).
- **Which name is written** is a JDK's: of an instant, the rules' `isDaylightSavings` but in
  9 zones' spans, which the generator finds asking the JDK at each change and halfway to the
  next; of a local date-time the same with no span, the zone as a whole in a gap or an
  overlap; with no date-time, the zone as a whole. A JDK that has written `ENGLISH`'s names
  writes some `UK` and `CANADA` ones as `ENGLISH`'s (148 zones): the generator asks `ENGLISH`
  last (user docs).
- **Reading a name** (a JDK's answers): the longest of the names and the ids, a name beating
  an id as long. One a JDK reads as a region the program does not hold is read as the
  program's first region writing it (`JavaZoneNames.read`), one it reads as none not at all.
  The ids are looked through once per reading (`ZoneName.longestId`): `ZoneId.region` per
  length cost 850 µs a name on wasm with 40 regions.
- **A day's period** (`B`) resolves as a JDK's, with an hour of the day checked before the
  hour is, leniently not (`Conflict found: Resolved time 24:00 conflicts with
  DayPeriod(12:00-24:00)`: midnight holds 24:00); the last period read wins. `localizedBy`'s
  null refusal is a JDK's helpful message.
- **Who pays.** `z`, `v` and `B` make their parts only where a pattern can name them
  (`Patterns.zones()` and its kind), a localized form's time notes `z` unless its style is
  short, medium or null. Rejected, measured: a `HashMap` of the names (every class's `hashCode` and
  `equals`, 49 KB), array literals of the patterns and periods (16 KB of top level),
  `Long.parseLong` (3.7 KB).
- Pins: java-spec `localized-forms-a-zones-name-in-words-and-a-days-period` (standalone);
  `JavaZoneRulesTest` (the shipped names are the JDK's; a program's tables hold what it
  holds); `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the
  letters, a localized form's time).

## java.time: what k57 left (2026-11-21, k70)

**Invariant: a formatter writes and reads numbers in the characters of its `DecimalStyle`,
reads from a `ParsePosition` resolved or not, serves as a `java.text.Format` and cuts the
fields it read to the ones it resolves; `IsoChronology` and a program's `AbstractChronology`
make a date of a map of fields -- all as a JDK 25 answers; a program pays for each only where
it reaches the member that makes it.** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md). The grid (`Grid.java`: a JDK's
lines on the four backends) and the sizes were measured.

- **A decimal style** (a JDK's answers): numbers and fractions are written and read in it,
  offsets, instants, zones and literals written in ASCII, an instant read in it.
- **A reading from a position** (`parseUnresolved`, `parse(text, ParsePosition)`) and **a
  formatter as a `java.text.Format`** (`toFormat`, `DateTimeFormatter$ClassicFormat`): what
  each throws, wraps or notes in a position (`Index 30 out of bounds for length 19`,
  `Format.parseObject(String) failed`) and the two positions' hashes are a JDK's.
- **The fields resolved** (`withResolverFields`) are an array: a `HashSet` put every class's
  `hashCode` in the program (449,446 B of wasm against 415,823).
- **The date fields over a map** (`Chronology.resolveDate`; `AbstractChronology`,
  `IsoChronology`): the documented combinations in order, each field taken out of the map as
  checked, so what is left after a refusal is a JDK's; ISO's refuses an era as `Invalid value
  for era: 2` (the generic `Invalid value for Era (valid values 0 - 1): 2`) and leniently
  leaves a proleptic month unchecked. **`Parsed` keeps its own copy over its arrays**: through
  the map a program reading a date by a pattern was 56 KB larger, so the algorithm is written
  twice and the grid holds both to a JDK.
- **Leniently, a day of the week in an aligned week is the day before the one asked**
  (`Invalid value for DayOfWeek: 0` where `(d - 1 + 6)` truncated modulo seven is none;
  136,518 answers of 136,518). The calendar week's day a day earlier agrees only inside the
  start's week.
- **A localized offset is read as a JDK reads it**: no part range-checked (`GMT+25:00`); in
  full both characters of a pair read before either is tested, so a text ending inside one is
  `StringIndexOutOfBoundsException` at its length (`GMT+1` 5). Leniently `CE` is read in
  English, `BCE` not.
- **Also a JDK's**: the null refusals' helpful words, written out (`Cannot invoke
  "java.time.DayOfWeek.getValue()" because "dayOfWeek" is null`); `Chronology`'s defaults
  (`epochSecond` refusing the offset, the time, then the date).
- **Who pays** (`JavaIntrinsics.REACHES`: whether the program reaches a member, the first
  reach lowering it again): `DateTimeFormatter.decimals()` by `withDecimalStyle`,
  `Parsed.filtered()` by `withResolverFields`, `Parsed.lenients()` by `withResolverStyle`,
  `Patterns.localizedOffsets()` by `O` and `Z` (`GmtOffset`, 3.7 KB).
- Pins: java-spec `a-formatters-decimal-style-a-reading-from-a-position-the-fields-it-resolves-and-a-calendars-map`
  (standalone); `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the
  four questions).

## java.time: the localized pattern of a requested template (2026-11-21, k77)

**Invariant: `ofLocalizedPattern`, `appendLocalized(String)` and
`getLocalizedDateTimePattern(String, ..)` find the pattern a JDK 25 answers for a requested
template in the five locales `Locale` has and refuse what it refuses; a program pays for the
skeletons and their matching only where it calls one of them, and for a week's, a quarter's,
a period's or a zone's parts only where a template can name one.** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md). The grids (`Grid.java`,
`Every.java`: a JDK's lines on the four backends) and the sizes were measured.

- **The rule, read off a JDK's answers** (JDK 25.0.5: every date and every time template of
  bounded counts, every resolving date before every time and 2.5 million seeded ones, in each
  kind of locale and `en-001`; a model of it gave all of some sixteen million answers), not
  UTS #35's matching: j and C are the locale's hour, `h` beside a `B` (a British template then
  matched among `en_001`'s skeletons, the root's `Bj` having none); the skeleton has the
  template's letters, each as many but the month's and the day of the week's, and is the
  nearest by the month's width, then the day's; **no width is adjusted** (`yMMMMEEEEd` is
  `y MMM d, E` in the root); with none, the date part and the time part are matched alone and
  joined as a localized form joins them, a part with none refused (`Requested template "s"
  cannot be resolved in the locale "en_US"`); no skeleton has `z`.
- **Refusals**: `getLocalizedDateTimePattern` checks the template, the calendar, the locale
  for null, then the order (`Requested template "dM" is invalid.`; with j or C `... which
  translated into "HHdC" after the 'j' or 'C' substitution.`); `ofLocalizedPattern` and
  `appendLocalized` at once (`Requested template is invalid: jjj`). A calendar of no type
  (`getCalendarType` null) is refused where a JDK looks up a locale's patterns, in its words
  (`Cannot invoke "String.equals(Object)" because "calType" is null`; `"requestID"` for a
  localized form's styles).
- **A formatter of a template** (`Step.Templated`; `Localized(yMMMd)` in its text) finds its
  pattern where it writes or reads, once per kind of locale, and refuses there.
- **The data** (`Texts.skeletons`, CLDR's as a JDK answers them, under the Unicode entry of
  `THIRD-PARTY-NOTICES.txt`): five sets, each what differs from the one it adds to. A newer
  JDK: the spec case's JDK leg fails first; `Every.java`'s lines under it against the build's
  say which skeletons moved.
- **Who pays**: `ofLocalizedPattern` and `appendLocalized(String)` are natives
  (`JavaIntrinsics.templateLetters`): a constant template names its `w` (`w` and `Y`), `Q`,
  `B` and `v`, a computed one all five. `Texts.ownCalendars()` keeps the calendar's check and
  `Step.templated()` the locale handed to the parts out of other programs (handed always: 249
  and 362 B on programs writing and reading by a pattern; behind the question 106 and 146).
- **Rejected, measured**: `String.indexOf(String)` and `replace(char, char)` in the lookup
  (6.2 KB of the run time): the text is walked by characters. **Not taken: an index of where
  each set's first letters start**: a time's lookup 14 µs on wasm against 130, but 1,066 B in
  every program of a template, which looks its template up once per kind of locale; nor the
  times first in a set (92 µs, a date's of `y` 166).
- Pins: java-spec `localized-forms-a-zones-name-in-words-and-a-days-period` (the templates);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (a template's
  letters, the calendar's check where no calendar of the program's own is).

## java.time: a calendar of the program's own (2026-11-21, k78)

**Invariant: a calendar of the program's own has the date-time, the zoned date-time and the
period a JDK 25 gives it, its dates the defaults, and a formatter of it writes and reads in
it, as a JDK answers; a program pays for any of it only where it makes a `Chronology` that is
not ISO's, and for the calendar's zoned date-time where it writes only where it can give a
formatter a zone.** Provenance: [java-frontend-provenance.md](java-frontend-provenance.md).
The probes (`probes/`: the same lines on the four backends; where a JDK's differ, the README)
and the sizes were measured.

- **A JDK's `zonedDateTime` fails** (measured 2026-11-21, JDK 25.0.5) with an internal
  `ClassCastException`, casting the calendar's date-time made from ISO's; `localDateTime` of
  a calendar of `LocalDate`s is ISO's `LocalDateTime`.
- **The calendar's values** are `java.time.chrono`'s package-private `ChronoLocalDateTimeImpl`,
  `ChronoZonedDateTimeImpl` and `ChronoPeriodImpl` (the names a JDK's `getClass()` and casts
  show). Read off the answers, where they differ from ISO's: a time-based unit carries half
  days in 256ths of the amount first (ISO's `LocalDateTime` too), and `until` cuts the days and
  the times each by itself; a zoned date-time moves its local date-time by every unit, keeping
  the offset where it can (ISO's moves the instant), and counts `until` at this offset; a
  period adds months and years together only where the calendar's months of a year are a
  fixed count (else `Chronology mismatch, expected: Shifted, actual: ISO`). A change is
  checked by a cast and the calendars compared (`expected: X, actual: Y` for a date,
  `required: X` for the others; a refused cast in a JDK's words, `(java.time.LocalTime and
  java.time.chrono.ChronoLocalDate are in module java.base of loader 'bootstrap')`).
- **The defaults** of `ChronoLocalDate`, `ChronoLocalDateTime`, `ChronoZonedDateTime` and
  `ChronoPeriod` are the documentation's. ISO's values order one of another calendar the same
  way, `Period` refuses one (`Period requires ISO chronology`), `IsoFields` has no field of
  one.
- **A formatter of a calendar** (`DateTimeFormatter.calendared`): a value with an instant is
  written as the calendar's zoned date-time, one with date fields but no date refused (`Unable
  to apply override chronology 'Thin' because the temporal object being formatted contains
  date fields but does not represent a whole date: 2026-03`); a text's date is the calendar's
  `resolveDate` over a map, one of another calendar refused (`ChronoLocalDate must use the
  effective parsed chronology: Thin`), excess days an ISO period the calendar's date refuses.
- **An era is a number in a calendar of a type** other than `iso8601` or `gregory`: a JDK has
  the words of five other types (`buddhist` `BE`, `japanese` `Meiji` ..), the library not
  (`.todo/k92`).
- **A wildcard given is read as its capture** (`JavaTypes.contains`, JLS 5.1.10): a
  `ChronoLocalDateTime<?>` is a `ChronoLocalDateTime<? extends ChronoLocalDate>` by the
  declared bound, which the library's own `localDateTime` needs.
- **Who pays**: `Iso.ownCalendars()`, `IsoFields.ownCalendars()`, `Texts.ownCalendars()`
  (`JavaIntrinsics.OTHERS`: a `Chronology` made that is not ISO's), `DateTimeFormatter.zones()`
  (`REACHES`, `withZone`). Other programs pay at most 138 B; one reading a date in its own
  calendar pays the map's `resolveDate`, the 56 KB ISO's dates do not. Rejected, measured: a
  static list of the date's fields (1.7 KB in every program with a formatter), a loop over
  `ChronoField.values()` (3 KB of constants), the zoned date-time and the refusals' class
  objects in every program writing in its own calendar (30 KB).
- Not there: the other types' words (`.todo/k92`). Other differences: helpful null messages,
  identity hashes, a map's order.
- Pins: java-spec `a-formatters-decimal-style-a-reading-from-a-position-the-fields-it-resolves-and-a-calendars-map`
  (`calendarsOwn`, with ISO's half days past the end);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`L17`, `L18`: the
  calendar's writing and reading where a program makes one, its zoned date-time where it can
  give a zone).

## java.time: the weeks of a calendar of the program's own (2026-11-30, k92)

**Invariant: `WeekFields`' fields read, set and resolve over the calendar's own dates, the
Julian days resolve to its dates, and `appendChronologyId` / `appendChronologyText` write
and read as a JDK 25 answers; a program pays only where it makes a `Chronology` that is not
ISO's (`IsoFields.ownCalendars()`, asked by `WeekFields.own`) or the part that reads a
calendar (`Parsed.calendarsRead()`, `Step.CalendarName`).** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md). Probes:
`.todo/artefacts/k92-weeks-julian-days-chronology-id/` (README: what each shows).

- **Read off the probes** (a calendar of 13 months, years from ISO's March, a leap year in
  three; java-spec's `Shifted`, whose dates leave `range` to the interface): a year's length is
  the date's `range(DAY_OF_YEAR)`; a day before week 1 is a week after the day a week before the
  year's last (no length of the year before is read: `Shifted`'s default range would make it
  366); the next year's weeks are those of a day half a year on. A week-based year set, or read
  with a week and a day, is `date(y, 1, 1)` plus days, a week past the year's last its last;
  that week is checked against **ISO's** year's weeks (`2120/53/7` in `Shifted` refused, though
  its 2120 has 53). Leniently the week is added in weeks. A year's or a month's week checks the
  month against ISO's twelve. `with` of a week-based year answers the calendar's date whatever
  the value, and so does ISO's (a date-time refuses it: `ClassCastException`). Strictly the date's year is
  read checked (`-1000000000` refused).
- **A field's or an adjuster's answer is checked to be the class asked** in each of the nine ISO
  classes' `with` (`Iso.refused`, a JDK 25's words with the modules; the cast of a lowered program
  has none). Gated by the compiler, so a program with nothing to refuse pays nothing:
  `Iso.fields()` (`OTHERS`: a `TemporalField` that is no `ChronoField`, `WeekFields` and
  `IsoFields` among them), `Iso.adjusters()` (`makesOwn`: a class, lambda or method reference
  of the program's own under `TemporalAdjuster`; the library's `TemporalAdjusters` answer the
  class asked). Measured (wasm P1, 2026-11-30): a program using `with` of `ChronoField`s and
  `TemporalAdjusters` only, byte-identical to before (194,611 B; component 196,926); one making
  a field of its own +1,004 B (234,618 -> 235,622), one using `WeekFields.weekBasedYear` +1,141
  B (229,885 -> 231,026). Pins: java-spec `weeksOwn`'s "an adjuster's date to ..." and "a
  week-based year's date to ...".
- **A calendar's id and name**: every name is the id (`ISO` in each of a JDK's 1,158 locales, a
  program's own its id whatever `getDisplayName` it declares); no calendar refused as `Unable
  to extract Chronology from temporal 12:00`, an override written for any value. Read, `ISO` is
  the calendar the rest of the text is read and resolved in, undone with a failed optional
  part. `Reading.chronology` holds it, or the formatter's other one (an ISO override kept as
  none there, so an unresolved reading shows `ISO` only where read).
- **Who pays** (wasm, measured): programs of ISO's weeks, a date read by a pattern and
  `ISO_ZONED_DATE_TIME` the same bytes. Rejected, measured: a field of its own in `Reading`
  (93 B in every program copying one). A calendar of the program's own reading no calendar
  +35 B (an instant made only where a time was read: a date past ISO's range is no instant).
- Pins: java-spec `a-formatters-decimal-style-a-reading-from-a-position-the-fields-it-resolves-and-a-calendars-map`
  (`weeksOwn`), `a-locale-of-any-language` (a name in `ja`);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`L15`, `L18`).

## java.time: an instant read beside a date or a time, and the order of resolving (2026-11-30, k93)

**Invariant: `Parsed.resolve` resolves in a JDK 25's order, measured by probes
(`.todo/artefacts/k93-an-instant-read-beside-a-date-or-a-time/`: every line on the interpreter
as the JDK's, the java-spec lines on the four backends).** Provenance:
[java-frontend-provenance.md](java-frontend-provenance.md).

- **The order**: an instant with a zone or an offset is placed first (`placeInstant`): its
  date set, its second of the day then its offset put "while resolving InstantSeconds", its
  time set; then the date's `ChronoField`s, then the time's made hours (clock hours, a half
  and its hour, the fields of a whole day, then a period's half of `h B`: "while resolving
  HourOfAmPm"), then the fields that are no `ChronoField` (a time field one puts made hours
  again), then a period or half a day read alone and the halves' checks, then the time, then
  the fields left checked. Every resolver style alike.
- **Read off the probes**: a date the fields make is checked against the instant's (`Fields
  resolved to two different dates: <instant's> <fields'>`, an offset conflict before an
  invalid month); a time read conflicts while its second of the day is made hours, so excess
  days never meet an instant; a period of the day checks no hour where an instant or a field
  that is no `ChronoField` made the time (`B` alone or `B H` then pass); the resolved map
  keeps `InstantSeconds` and `OffsetSeconds`; with neither zone nor offset nothing is placed.
  In a calendar of the program's own the instant is the calendar's `zonedDateTime` (Thin's
  `ClassCastException` as a JDK's).
- **A zone a formatter of ISO's calendar finds no zone for** (`Writing.shown`) names the
  calendar where it is not the value's own (`2026-03` and `MARCH` no, `12:00` and `MONDAY`
  yes). A program asking for a calendar has the value's answer; one that does not counts a
  value with a year or a month as ISO's (user docs: a value of the program's own differs).
  Measured (wasm, a zone written): asking in every such program 1.6 to 1.9 KB, naming the
  eight classes 1 KB, the two fields 92 B (taken). **Not copied**: an unresolved `Parsed`
  with a year counts as ISO's.
- **What a program pays** (wasm): a date read by a pattern 294,744 -> 291,895 B, an
  `ISO_ZONED_DATE_TIME` and `ISO_INSTANT` read 354,380 -> 351,236 (one way to place an
  instant); a zone written +92 B; a program writing no zone and reading no text, and one
  writing a date by a pattern, the same bytes.
- Pins: java-spec `a-formatter-writes-and-reads-a-date-by-a-pattern` (ISO's instant, the zone
  refusal of a program not asking), `weeks-quarters-a-month-day-an-offset-time-and-the-iso-calendar`
  (the hours before the fields of its own, the zone refusal of a program asking),
  `localized-forms-a-zones-name-in-words-and-a-days-period` (`HourOfAmPm`),
  `a-formatters-decimal-style-a-reading-from-a-position-the-fields-it-resolves-and-a-calendars-map`
  (`Shifted`'s and Thin's instant).

## java.time: what a formatter costs (2026-11-21, k79)

**Invariant: a formatter's parts, the lenient resolving and the names of zones in words are
in a program only as far as its patterns, styles and zones can name them, read through the
constants every call of a static or private method passes; what a program prints is a JDK
25's.** Provenance: [java-frontend-provenance.md](java-frontend-provenance.md). The programs
(each way to a parameter: a JDK's lines on the four backends) and the sizes were measured.
Four leads, each measured first (wasm):

- **A constant passed on** (taken): a pattern, template or zone id a native notes (`ofPattern`,
  `ZoneId.of` and their kind) that is a parameter of a static or private method no body
  assigns names what every call passes there, a capturing lambda included
  (`JavaClasses.namingParameters`); the first such parameter, or a later assignment, lowers
  the program again; a reference or a session names what a computed text names. A
  constructor, an overridable instance method and a field are no such parameter. YAVI's
  `isLocalDatePattern` is private: k43's `yavi/Event.java` 921,352 -> 848,308 by this alone.
- **Resolving leniently** (taken): every lenient branch of `Parsed` is behind `lenients()`,
  which `withResolverStyle` answers unless its argument is a read of `STRICT` or `SMART`; a
  question folds through `!`, `&&` and `||` where its first operand decides
  (`JavaLowering.answered`). A date read by a pattern 1.2 KB smaller.
- **The masked operations of the parts** (not taken: the premise does not hold):
  `Step.DayPeriod.parse` is 2,331 B, `ZoneNames.read()` 2,472, `Parsed.hourInPeriod` 904, not
  4 to 6 KB each.
- **The names of every region** (taken): the written table holds each group of six names a
  kind of locale writes once, and a region the numbers of its four (`JavaZoneNames.written`):
  every region 90,405 -> 53,865 characters, one region 517 B more for the lookup. Not taken:
  the root's city out of its group (some 50,500 characters); the names read (26,798) repeat
  little.
- **The parts of letters no pattern names** (taken, the largest): a date written by
  `uuuu-MM-dd` was 39.5 KB over one by the builder's numbers, read 55 KB. Words, a reduced
  year, a fraction, a zone's id, offsets, a pad and an optional section are behind questions
  of the letters noted (`Patterns.words()` and its kind). A gate not taken throws the
  subset's refusal, which no pattern of the program reaches. Three or more of `e`/`c` note
  words, not the letter: only one or two read a locale's weeks.
- **A localized form names the letters its styles hold** (taken, 2026-11-29): the natives of
  `ofLocalizedDate` and its kind note the patterns `Texts.Forms.STYLES` has for a constant
  style in the four kinds of locale (a style that is no read of a constant: every style's);
  a constant template those of every skeleton of `Texts.Forms` whose letters it can match
  (`JavaIntrinsics.within`: each letter at most as many, a run of `M`/`E` any width, `j`/`C`
  either hour), a computed one every skeleton's. The front end reads the library's
  constants from their initializers' literals (`Context.libraryText`), so there is no copy.
  **Trap**: a `static final String` of a class the program uses is a global of every program
  using it (2.3 KB for these); the data lives in the nested `Texts.Forms`, which constant
  reads never initialize. Measured (wasm, a date written and read): before, of the 41.9 KB
  `ofLocalizedDate(MEDIUM)` (356,813 B) paid over `ofPattern("MMM d, y")` (314,898), the
  parts behind the old `localizes()` were 36.6 KB, `Step.Styled` and the styles 5.3 KB.
  After: `MEDIUM` 320,242 B; `ofLocalizedPattern("yMMMd")` 363,209 -> 327,127, `"yMd"`
  363,199 -> 327,117; a program of no localized form the same bytes. Not taken: finding the
  skeleton nearest a template in the front end (`Skeletons.nearest` restated) -- it would
  save only the words (8.2 KB: `"M/d/y"` 306,685 against `"MMM d, y"`) for a template of a
  numeric month, which the alike skeletons of a month in words name now.
- **What a program pays**: a date written by `uuuu-MM-dd` 281,671 -> 254,076 B, read 358,978
  -> 315,477; `Event.java` -> 799,945; a program of no pattern the same bytes. The floor, a
  date by the builder's numbers: 242,116 written, 303,530 read.
- Pins: java-spec `a-pattern-and-a-zone-a-method-is-given` (standalone: no other case's
  pattern names its letters);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`L15` the parts
  and the lenient branches, `STRICT` too; `L16` a localized form's constant styles, `L17` a
  template, name only their patterns' parts; `L19` a pattern
  through two methods, a reference, an assignment);
  `JavaZoneRulesTest#aProgramsTableHoldsTheRegionsItNames` (a zone through a static method,
  the groups).

## java.util.Date and java.sql (2026-11-20, k37)

`java.util.Date` and `java.sql`'s `Date`, `Time`, `Timestamp` are Java source, written from
the API documentation; what it leaves open is a JDK 25's answers to a grid.

- **`java.sql` is outside `java.base`**: `import module java.sql` brings `java.sql`,
  `javax.sql` and the library's packages of the modules it requires transitively, as on JDK
  25 (`JavaClasses.SQL_MODULE`). Two `Date`s take a compiler's two
  levels of imports: a package imported on demand shadows a module imported (a compact source
  file's implicit `java.base` included); two of one level are `reference to Date is
  ambiguous` where the name is written.
- **The calendar is `rontolisp.internal.Dates`**, our own day count per calendar: Julian
  before 1582-10-15, Gregorian from then on, the year of its era (1 BC is `1`, as a JDK
  writes it). A wall time carries its seconds into the day first and THEN picks the calendar
  (`1582-10-14 24:00:00` is the Gregorian 10-15).
- **The zone is the host's at the instant** (`%local-time-offset`, clamped to the +-8.64e12 s
  every host answers), as a JDK's `Date` reads its zone's rules at the instant -- unlike
  `ZoneId.systemDefault()`, which keeps today's offset; a time the clock skips or shows twice
  takes the offset that is not summer time, as a JDK does in the zones probed. Differences:
  before a region's first rule the host's local mean time (New York `-04:56:02` before 1883,
  a JDK EST); past the year 275,760; the zone's name, `UTC` at offset 0 and `GMT+hh:mm`
  otherwise, what a JDK writes for a zone of no name (a JDK `JST`, `EST`).
- **A text is read as a JDK reads it**: `Timestamp.valueOf` trims and range-checks the date
  before the time, whose fields are any int and carry (`25:61:61`); `java.sql.Date.valueOf`
  and `Time.valueOf` do not trim; a number is refused as `Integer.parseInt` of a range
  refuses it (`Error at index 1 in: "1x"`).
- **`Timestamp` keeps the whole seconds in `Date`'s milliseconds and the rest in `nanos`**;
  `Date`'s `hashCode`, `equals`, `before` and `after` read `getTime`, so
  `date.equals(timestamp)` can be true and the converse not.
- Refused by name: the members deprecated since JDK 1.1, `Date.parse`, `toGMTString`. A
  non-ASCII digit is read on the interpreter and the JVM only, as `Integer.parseInt`'s.
- **YAVI**'s schema example compiles unpatched; it and `shelf/Row.java` beside the grid
  (`java.sql` values read by a schema of the `java.time` classes) print a JDK's lines on the
  four backends.
- Pins: java-spec `a-date-is-milliseconds-and-java-sql-reads-and-writes-wall-times` (its lines
  hold in any zone: a `Date`'s text is printed without the zone's name), the `java.sql.*` line
  of `a-compact-source-file-starts-at-its-instance-main` (the shadowing),
  `JavaLoweringTest#anErrorTheLoweringDependsOnIsReportedAtItsPosition` (the two ambiguities).

## java.sql's interfaces and DriverManager (2026-11-22, l00)

**Invariant: `java.sql`'s and `javax.sql`'s interfaces carry every member of JDK 25's, so a
program's class implements them as it would under a JDK (a driver of its own included), and
each default member answers what a JDK's does; `DriverManager` and the `SQLException` family
are Java source answering what a JDK 25 answers, the lines they write to the log writer
included.** Theme: JDBC for PostgreSQL (l01): what pgjdbc 42.7.14 implements and calls
decided the cut. The interfaces were written by a script from the API documentation's
signatures (`gen/gen.py` in the artefacts), the classes by hand. Provenance:
`java-frontend-provenance.md`, the l00 entry.

- **A `throws` clause is checked once the outermost declaration is whole** (`boundChecks`):
  checked at once, `Throwable`'s `printStackTrace(PrintStream)` made every program's first
  declaration a cycle through `AutoCloseable.close() throws Exception` (`Exception cannot be
  converted to Throwable`).
- **What the JDK answered, kept**: the defaults
  (`getLargeUpdateCount`, `setLargeMaxRows`, `executeLarge*` throw
  `UnsupportedOperationException("<name> not implemented")`, not a delegation to
  `getUpdateCount`; the others
  `SQLFeatureNotSupportedException("<name> not implemented")`); the lines each
  `SQLException` constructor writes to a log writer; `DriverManager` making the services'
  drivers once at the first lookup, a provider that cannot be made ending the making
  unreported, and trying each driver in order (`    trying C`).
- **Not matched**: a trace's frames (none here); `jdbc.drivers` (`System.getProperty` knows
  no such key); the caller's class loader (one here); `getDrivers()`'s enumeration class.
- **Sizes** (2026-11-22, wasm Preview 1 / component / JVM class, bytes): a program naming no
  `java.sql` byte-identical (`Hello`), programs that trace (`examples/java/shop`) within 84 B
  with each class byte-identical; the corpus case 374,461 / 378,719 / 638,675, `--native` 4,453,024.
- **Pinned by** java-spec `a-driver-of-the-program-s-own-answers-rows-through-driver-manager`
  (`standalone:`, a services file of the tree; `--native` checked by hand with the artefacts'
  `legs.sh`), `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles` (every new file compiled
  by javac, the throws clauses against JDK 25's by reflection),
  `#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition` (`TimeZone.getAvailableIDs()`).
- **Not made here**: `SQLData`, `SQLInput`, `SQLOutput`, `SQLPermission` (pgjdbc's
  `PgConnection` holds two in static fields) and `javax.naming` (pgjdbc's `BaseDataSource` is
  `Referenceable`): next section. `Calendar`: "Calendar, GregorianCalendar, TimeZone,
  SimpleTimeZone" below; `java.util.logging`: "java.util.logging" below (l78); `jdbc.drivers`: decided by l20.

## What l00 left of java.sql (2026-11-24, l20)

**Invariant: `SQLData`, `SQLInput`, `SQLOutput`, `SQLPermission` with `java.security`'s
`Permission`, `BasicPermission`, `PermissionCollection` and `Guard`, and `javax.naming` as far
as a data source reaches it (`Referenceable`, `Reference` and its addresses, `NamingException`,
the interfaces a program implements, `javax.naming.spi.ObjectFactory`) answer what JDK 25's
answer; a program naming none of them compiles to what it did.** The interfaces are l00's
script's.
Provenance: the l20 entry of `java-frontend-provenance.md`.

- **What the JDK answered, kept** (probes `SqlDefaults`, `Perm`, `Perm2`, `Naming`,
  `Naming2b`, `Bin`): `SQLInput.readObject(Class)` and `SQLOutput.writeObject(Object,
  SQLType)` throw `SQLFeatureNotSupportedException()` with no message;
  `Permission.checkGuard` throws `SecurityException("checking permissions is not
  supported")` -- JDK 25 has no security manager --, so nothing is checked anywhere;
  `BasicPermission` implies only of its class, `*` or `.*` every LONGER name starting with
  what is before the `*` (`**`, `a*`, `*.` are plain names), its collection in a
  `ConcurrentHashMap`'s order (a JDK's table grows at the twelfth name, a `HashMap` at the
  thirteenth); the addresses' and a `Reference`'s equality, hashes, texts and clones
  (`Reference.equals` reads the OTHER's class name first); `NamingException`'s root cause is
  `getCause`.
- **A trace's causes are what `getCause` answers**, not the private field, so
  `NamingException`'s and `InvocationTargetException`'s are traced as a JDK traces them
  (probe `Vec`; java-spec `a-class-is-a-value`'s `traced`). What nothing caught is reported
  with its causes where a cause constructor, `initCause` or `addSuppressed` is reached, and
  also where a class of the program, or a library class of a reached member, overrides
  `getCause` under `Throwable` (`JavaLowering.answersCause`; "Exceptions" below).
- **Not made**: `NamingException.appendRemainingComponent`, `CompositeName`, `CompoundName`,
  `InitialContext`, the other packages of `java.naming` -- no consumer. `jdbc.drivers` stays
  unread: no target has the key (`System.getProperty` answers the separators and the
  encodings, and a program cannot set one), and a class it names could be found only through
  an index (`Class.forName`, "Annotations read where the program runs" above); the services
  file is the way a driver is found. A `NullPointerException`'s words differ, as everywhere;
  `Reference.get(int)` out of range is `Vector`'s refusal ("An index outside a `Vector`").
- **Sizes** (2026-11-24, wasm Preview 1 / component / JVM class, bytes): without the
  `Throwable` change every program measured is byte-identical (`Hello`, a `getConnection` of
  no driver, the shop, httpbin, mustache); the trace through `getCause` moves every program
  that traces by -41 to -87 B of wasm, mustache +564 and the guestbook +848 (both reach
  `InvocationTargetException`, whose target the trace now writes).
- Pins: java-spec `a-driver-of-the-program-s-own-answers-rows-through-driver-manager` (a
  `Point` of the program through `SQLData`; the defaults; `SQLPermission`'s wildcards, its
  collection past the growth; a `Referenceable` `PoolSource` and its `ObjectFactory`;
  `NamingException` and its trace), `a-class-is-a-value` (`InvocationTargetException`'s
  trace), `an-uncaught-exception-answers-its-cause-through-get-cause`,
  `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles` (every new file through javac, the
  throws clauses against JDK 25's).

## Calendar, GregorianCalendar, TimeZone, SimpleTimeZone (2026-11-25, l79)

**Invariant: the four classes answer what JDK 25 answers -- the rules of the item's `spec.md`,
each with its evidence, and nothing else: what no rule covers is refused with
`UnsupportedOperationException`; a program naming none of them is byte-identical.** Written
under rule 8 of [java-frontend-provenance.md](java-frontend-provenance.md): the spec and its
probes were written by one session, the code by another from them; `rules.md` there maps every
rule to the member answering it.

- **The shape**: `Calendar` keeps the fields, their set order (`order` per field: 0 never, 1
  computed, then 2, 3 .. by the program; reset by each computation) and the documented
  protected fields; `GregorianCalendar` resolves (`computeTime`), computes the fields of an
  instant (`computeFields`), adds and rolls; `CalendarDays` is the day arithmetic of both
  calendars. A zone answers a calendar through three package-private members of `TimeZone`
  (`offsets`, `instant`, `skips`) a program's zone and `SimpleTimeZone` inherit (rule 19);
  `NamedZone` (one offset) and `RegionZone` (a region whose offset changes) override them.
- **When a JDK computes** (m45, rules 68-69): setting the instant computes its fields at once
  (a `null` zone throws there); a set computes nothing, so after `setTimeZone` it joins the
  earlier zone's fields; a new week pair recomputes them at once. A field computation the
  library refuses at `setTimeInMillis` is kept in `Calendar.refused` and raised by the set or
  the computation that needs the fields, so a program reading only the instant (a sentinel
  at the long's end in a region) goes on.
- **A region is java.time's rules read three ways** (`RegionZone`): before
  1900-01-01T00:00Z the raw offset; to 2100 in the raw offset's local time the rules; after,
  the rules where they go on by yearly rules, else the raw offset, Gaza's and Hebron's
  Saturday-the-24th change a week later. The 1900 and 2100 switches are changes like the
  rules': a local time is read by walking back from 18 hours past it to the last change it is
  after (rule 39). The rules are asked in numbers of `ZoneChanges` through natives
  (`RegionZone.wall0` ..): seven new static methods there, none of the old touched, so a
  program holding regions without a calendar keeps its bytes.
- **Who pays**: `TimeZone.getTimeZone` notes its id as `ZoneId.of` does (a three-letter id
  the region it stands for; a computed id every region); `TimeZone.getDefault` -- and with it
  `Calendar.getInstance()`, `new GregorianCalendar()`, the protected `Calendar()` -- notes
  every region through `host0`'s native (`JavaLowering.namesHostZone`, which counts a call in
  the library too: the library's body is lowered only where the program reaches it), since
  the host names its zone where the program runs. Rejected: the host's offsets
  (`%local-time-offset`, as `Date` reads them) for the default zone -- a JDK's default is the
  region with its rules (raw before 1900, the standard/daylight split), which the host's TZif
  does not give. A `RegionZone` is made only where `TimeZone.regional()` answers that the
  program holds a region, so a program of fixed zones carries none of it.
- **Sizes** (2026-11-25, wasm / component / jar, bytes; `sizes/` of the artefacts): byte-
  identical without a calendar: `Hello`, a `Date` and a `Timestamp`, a `ZonedDateTime` in
  Paris, `examples/java/shop`, l01's `Ladder` over jdbc-postgresql. A calendar in a fixed zone
  85,680 / 88,027 / 59,519; in one region 123,217 / 125,651 / 74,227; `Calendar.getInstance()`
  (every region) 183,915 / 188,498 / 118,221 (m45's rules 68-69: about 1.5 KB of wasm more).
- **Traps the JDK showed** (each a rule of phase 2 with its probe): `WEEK_OF_MONTH`'s
  `7 x (n - 1)`, `DAY_OF_WEEK_IN_MONTH`'s `7 x n` and `12 x AM_PM` wrap in 32 bits while the
  other sums are exact; a `SimpleTimeZone`'s year is the instant's, so a southern schedule with
  a start year is in daylight saving the January after the start year begins; a set
  ZONE_OFFSET of a simple zone takes the raw offset's place in the question of daylight saving.
  A JDK's `SimpleTimeZone` answers depend on what that zone (or the zone a clone copies) was
  asked before; probe with a zone never asked per question (`SimpleReach.java`): one zone
  asked in order showed misses days from any new year. A year whose start and end are one
  instant has no daylight saving.
- **Refused** (no rule; `deviations.md`, "Calendars and time zones"): the offsets of a region
  given another raw offset, the long's last three years of a region or a schedule, a schedule
  before 1600 or within |raw| + savings of a new year where a change is as near
  (`SimpleReach.out`: 0 of 334,215 misses outside), the four week rolls about 1582-1583 and
  of another year's week, a time field rolled into a skipped time from after that change, `DAY_OF_WEEK_IN_MONTH` below -306783378, a week pair outside 1 to 7. `toString` is
  `Object`'s.
- **A locale's calendar** (2026-12-14, o34: Jackson's `StdDateFormat` makes one): `new
  GregorianCalendar(Locale)` / `(TimeZone, Locale)` and `Calendar(TimeZone, Locale)` take
  `WeekFields.of(locale)`'s week, in fourteen locales a JDK's; a null locale is refused
  before the zone, a plain `NullPointerException`. `setLenient(false)` is refused (no rule).
  `java.text.DateFormat` is the abstract class alone (`SimpleDateFormat` is `.todo/k87`'s).
- **The limits, the constructors of fields, `isSet`, `clear(int)`** (2026-12-24, k95's
  `calendar/`): a constructor's hour past the afternoon's is an hour of the morning; the least
  greatest week of a year is 1582's, of a month the one October 28, 1582 is in;
  `getActualMaximum` reads a copy, so what is set stays pending. A JDK's `getTime()` computes
  the instant alone, ours the fields too: only `isSet` and `clear(int)` after it tell (50 of 720
  lines), and a mark of it would be a slot in every calendar.
- Pins: java-spec `a-calendar-reads-sets-and-moves-the-fields-of-an-instant-in-a-zone`
  (standalone: the default zone holds every region; its lines hold in any zone, the
  three-letter warning on the standard error); `JavaJdkMembersTest` (the three new classes in
  `jdk-members.txt`); `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles`.

## A default a program sets: the locale, the zone, the standard streams (2026-12-24, k95)

**Invariant: a program that sets none of them is the same to the byte: each is a question
answered by whether the program reaches the member keeping what was set
(`Locale.choose`, `TimeZone.setDefault`, `StandardOutput.replace`, `StandardInput.replace`), and
what is set lives in a nested class only such a program holds.**

- **The locale**: `Locales.chosen()`; a member of the library taking none asks
  `Locales.format()`, a format in line `JavaIntrinsics.defaultFormats`, `toUpperCase()` its kin
  `cased` -- but not where the library's own source calls it (`Context.inLibrary()`), which
  writes keys and names. `Locale.setDefault(Locale.US)` in a program giving no other is left
  out by the compiler: the usual first line of a `main` costs the constant alone (+883 B
  default, +512 `size` where the program names `Locale` nowhere else).
- **The zone**: `Dates.chosen()`, read by `Dates.zone` (the texts of a `Date`, `java.sql`),
  `ZoneId.systemDefault()` and `TimeZone.getDefault()`. The program still holds every region
  only where it asks for the host's zone.
- **The streams**: in a program that calls `System.setOut` or `setErr` no print is the
  host's stream's (`JavaLowering.directReceiver` answers none), `IO.println` is
  `StandardOutput.say` and `System.out` the object set; `IO.readln` reads a reader made over
  the `System.in` of its first call, as a JDK's. What `main` leaves uncaught goes to the host's
  standard error (`%reporting-uncaught`), a started thread's to the stream set.
- **What a program that sets one pays**, raw (default / `size`): a locale +14.4 / +7.8 KB
  beside a format, a zone +3.9 / +2.4 beside a `Date`'s text, `setOut` +10.5 / +3.9 beside a
  `PrintStream` of its own (no print is the host's in place any more), `setIn` +3.4 / +1.2
  with the stream it gives.
- **What a member added costs who does not call it**: nothing, but in a program that asks a
  class of its members where it runs, whose tables name them, or whose libraries call them
  (Boot's Worker: 368 library statements that throw where they run, now 353). The 200 of
  2026-12-24, raw / `gzip -9`: hello-mvcfn-spring's Worker +352 / +169 B, rest-controller's
  +731 / +581, Boot's +2,465 / +626, `spring-di` +1,387 / +292 (default), +3,776 / +1,503
  (`size`, half of it an arms' table `WasmTabledArms` takes now); 51 of the other 55 the same
  bytes, 4 (`logging`, `reflection`) their functions in another order, -4 B.
- **Two traps of adding members** (both found by comparing the corpus's bytes): a form names
  a library method by its name and its NUMBER of arguments (`Context.library`, which refuses
  two such since a private helper of `Support.decode`'s count took the place of a `new
  String(bytes, 0, n, charset)`); and an intrinsic class whose members name another reads it
  with every program, which reorders the structures of all (44 of 61 programs moved by -206
  to +4 bytes): `new String(StringBuilder)` joins `String` where the builder's class is read.
- Pins: java-spec standalone
  `a-program-sets-the-default-locale-the-zone-and-the-standard-streams`. Probes with a JDK's
  answers: `defaults/` of the k95 artefacts.

## java.util.logging (2026-11-24, l78)

**Invariant: a program's loggers, levels, handlers, formatters and records answer what JDK
25's do with no configuration, `SimpleFormatter`'s two lines included, and a record knows the
class and the method that called its logger, named as javac names them; a program naming no
`java.util.logging` member compiles to the bytes it did.** Probes (`Lv`, `Lg`, `Lg2`, `Fm`, `Fm2`,
`Fm3`, `Hd`, `Mg`, `Lz*`, `Gp`: every line but those named under "Not matched" a JDK's on the
four backends); provenance: the l78 entry of `java-frontend-provenance.md`.

- **Where a record was made**: a JDK walks its stack; here the call tells it
  (`JavaLowering.toldCaller`, `Logger.calledFrom`). A super call from a subclass of `Logger`
  tells the subclass's method, as a JDK; a method reference tells `nil` (a JDK names the
  frame calling the functional interface).
- **The method's name**: **javac 25 names a lambda's method `lambda$<member>$<n>`, `<member>`
  the method's name, `new` for a constructor, an instance initializer and an instance
  field's initializer, `static` for a static one; `n` counted from 0 per class body and
  member name, overloads sharing one count, in the order the lambdas START in the source (an
  outer one before its inner ones)** (`javap -p`, probes `P2`-`P6`). A lambda is named by its
  position (`CompilationUnit.lambdaNames`): the parser undoes and redoes a reading.
- **What the JDK answered, kept**, though it looks wrong: `Level.parse` of an unknown number
  makes a level; a logger made re-parents over a `setParent`; `isLoggable(OFF)` is true
  unless the level is `OFF`; `Logger.global` before any `getLogger` writes nothing;
  `formatMessage` leaves `{٤}`; a `StreamHandler` writes nothing before a flush;
  `SimpleFormatter`'s time is proleptic at the host's offset (eleven instants, years 1 to
  9999, under UTC and New York). `getProperty` lacks a JDK file's `FileHandler` keys.
- **Not matched**: the frames (none here); a record's thread is `threadId()`, rontolisp's own
  (main 1, a JDK's 3); a method reference's source; a lambda after a reference javac makes a
  method of for types; a `MessageFormat` type (`{0,number}`) throws
  `UnsupportedOperationException` (the subset's `MessageFormat`), which a handler reports; a
  `NullPointerException`'s words.
- **Decided, not made**: a configuration file (`java.util.logging.config.file` /
  `config.class`: no target has a system property a program can set, l20's reading of
  `jdbc.drivers`): a program sets levels, handlers and formatters itself, as under a JDK,
  or gives a stream to read ("A configuration read" below; decided against until
  2026-12-13, when Spring Boot's `JavaLoggingSystem` asked); `SimpleFormatter`'s format property (a computed control
  would make every logging program carry every conversion of `Formatter`); resource bundles
  (a subclass's bundle name refused at run time); `FileHandler`, `SocketHandler`,
  `MemoryHandler`, `XMLFormatter`, which no consumer asks for (pgjdbc, JUnit, SLF4J's and
  Commons Logging's JUL bindings).
- **Sizes** (2026-11-24; `size/` of the artefacts): byte-identical on wasm, the component and
  the JVM where no logging member is named (`NoDriver`, whose `Driver.getParentLogger` names
  `Logger`; the eight examples). Chosen on `Logger.getLogger("app").info("started")`
  (Preview 1): the tree's children a `ConcurrentHashMap` too, no `HashMap` beside it (383,699
  -> 370,593 B); a message's parameters a `LogRecord.Parameters` made only by
  `setParameters`, so `MessageFormat` is only where some can be given (-> 338,386).
- **Pinned by** java-spec `a-program-logs-through-java-util-logging` (`standalone:`;
  `SimpleFormatter`'s time checked against `%tb %td, %tY ..` of the record's instant),
  `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles`.

### The host's log, and SLF4J and Commons Logging through it (2026-11-25, m14, m17)

**Invariant: the build decides where a program's records go, the program does not change:
the standard error by default; under `--wasi-logging` the root logger's default handler,
`java.util.logging.HostHandler`, hands each record to `wasi:logging/logging` (`0.1.0-draft`),
a component's import or a `--no-wasi` module's through the canonical ABI, which the glue
answers on the level's console method. SLF4J 2 through `slf4j-jdk14` and Commons Logging
compile from their published sources jars and run through it, each record naming the frame
that called the facade, as its binding does under a JDK. A build without the flag compiles to the bytes it did.**
Provenance: the m14 entry of `java-frontend-provenance.md`.

- **Measured first** (2026-11-25): wasmtime 51.0.0 (`-S help`) and jco 1.42.0's shims offer no
  `wasi:logging`; wasmCloud's documentation (v1) lists `wasi-logging 0.1.0-draft`, Spin v3's
  API guide does not. So the import is opt-in, the console the default.
- **Opt-in by a flag, not by the program's handler** (decided): that handler would be a class
  no JDK has, so one source could not run on every target (a Preview 1 module refuses the
  `enum` at its WIT line), and SLF4J's and a library's records go where the root's go.
  `--wasi-logging` (the plugin's `wasiLogging`, the feature `rontolisp-wasi-logging`) takes
  `--component` or `--no-wasi`; the rest refuse it by name (no WIT interface on a WASI
  command module's host or `--native`'s runner, the standard error on the interpreter and the
  JVM, no enum under `--no-gc`).
- **`HostHandler`** is package-private, as no JDK has it, and passes INFO and above, as the
  console: the flag changes where the lines go, not which (levels:
  `doc/en/java/logging.md`). Its native `%host-log` is a WIT import
  (`.kb/wasm-import.md`, "A WIT interface beyond the flat set", the Worker's glue too);
  `logging.wit` holds the interface's names and types, no text of the proposal.
- **SLF4J 2.0.20 through `slf4j-jdk14`**: its census's refusals (`java.lang.SecurityManager`,
  `ClassLoader.loadClass`) are written from the API and JDK 25's answers (`Setting a
  Security Manager is not supported`; `getClassContext` answers no class, five under a JDK).
  Its binding finds the caller on a JDK's stack; here a call of `org.slf4j.Logger`'s methods
  tells it (`JavaLowering.tellsCaller`) and a class of `org.slf4j.` tells nothing. Not
  matched: an argument whose `toString` logs through SLF4J while the binding formats the
  message (its record takes the inner call's frame).
- **Commons Logging (1.3.6, 1.4.0; m17)** picks as under a JDK: SLF4J beside it, its
  `Slf4jLogFactory` (a constant name, folded, no metadata); else `LogFactoryImpl` (constant)
  and `Jdk14Logger`, found by a name held in a field, which only reachability metadata
  declares (the program's, or `--java-metadata-repository`'s; without it `No suitable Log
  implementation`). A call of `org.apache.commons.logging.Log`'s `trace` .. `fatal` tells the
  caller, a class of `org.apache.commons.logging.` tells nothing (`JavaLowering.facade`).
  **Trap: telling is not enough for `Jdk14Logger`**: it finds the method on its own stack
  (`new Throwable().getStackTrace()[2]`, "unknown" when there is none, as here) and hands it
  to `logp`, whose source wins over the told one. So a facade class's call of `logp` gives
  `Logger.toldMethod(<its argument>)`, the told method where one was told; the class it
  gives is the logger's name under a JDK too. Rejected: a told stack from `getStackTrace()`
  (the frames between are not known; every program asking a stack would read logging's
  state).
- **A program whose entry points are exports** (a `--no-wasi` reactor, `@WitExport` classes)
  initializes its launched class at its first use (`startsNowhere`): `JavaReactorTest`'s
  logger field, read in `greet`.
- **Sizes** (2026-11-25): byte-identical without the flag; with it the console's formatter
  leaves (`Logger.getLogger("app").info("started")` as a component 345,980 -> 226,800 B).
  SLF4J's four calls are 636,235 B of Preview 1 (522,125 as a `--wasi-logging` component),
  `%class-members` 23 KB of it: the explicit provider's `getConstructor().newInstance()` stays,
  as the `slf4j.provider` property no target has is read through a helper, which the property
  question does not see. Commons Logging 1.3.6's four calls (2026-11-25, m17; SLF4J's same
  program 615,801 / 505,133 then): 1,212,894 B over `Jdk14Logger` (1,201,696 as the
  component), 1,211,683 over SLF4J (1,200,312) -- `LogFactory` and `LogFactoryImpl` are in
  whichever runs, the factories being constant names; `%class-members` 29,462 B,
  `String%jdk-methods` 11,674. Trap: a program run from a directory carries the directory as
  resources once `LogFactory` names a resource it computes (`commons-logging.properties`), so
  outputs written there grow the next compile (12.6 MB measured).
- **Pinned by** java-spec
  `a-program-logs-through-slf4j-and-commons-logging-and-the-build-says-where-the-records-go`
  (Commons Logging through SLF4J and through `Jdk14Logger` by the program's metadata; the five legs;
  `hostLog`: the `--wasi-logging` component composed by `wasm-tools compose` with
  `testsupport/wasi-logging-host`, a WAT host, `JavaSpecE2eTest.hostLogged`; CI's `test-e2e`
  installs wasm-tools 1.263.0), `JavaReactorTest` (the Worker route under node),
  `RontoLispCliTest` (the refusals).

### A configuration read (`LogManager.readConfiguration(InputStream)`, 2026-12-13)

**Invariant: a configuration a program gives the log manager is applied as JDK 25.0.5.1
applied it, key by key; a class a key names is one reachability metadata registers with its
constructor of no parameter, as in a native image (the library's `ConsoleHandler`,
`StreamHandler` and `SimpleFormatter` by their names); a program reaching no
`readConfiguration(InputStream)` is byte-identical.** The API documentation names the keys
and not when each is applied: every rule is a probe's answer (`ReadConfig`, `ReadConfig2`
to `ReadConfig7` and `ReadConfigNi` of
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm`, whose `README.md` says what
each asked). User-facing: `doc/*/java/deviations.md`, "Logging".

- **The read**: a reset, then the load. A null stream is a `NullPointerException` after
  the reset, a stream's `IOException` thrown as it is, a malformed escape an `IOException`
  of the `IllegalArgumentException`'s message with it as the cause. The lines ahead of a
  failure are the properties, with no level applied and no handler for the root. The
  stream is not closed.
- **Levels**: each key ending in `.level` is parsed trimmed, in the order of
  `Properties.propertyNames()` (`Bad level value for property: <key>` on the standard
  error), and set on the logger there is. A logger added later takes its level where it has
  none, its `handlers` made at once (a class listed twice is made twice), and
  `useParentHandlers` off only for `false` in any case or `0`, untrimmed. A logger there
  at the read takes the level alone.
- **Handlers**: the root's are made where first asked for. A list is cut at commas and
  whitespace, not at `;`. The manager gives a listed handler `<class>.level` alone,
  UNTRIMMED (`Can't set level for <class>`, the handler kept). A `ConsoleHandler` or a
  `StreamHandler` reads `level` (trimmed), `filter`, `formatter` and `encoding` (trimmed)
  under its own class's name, the class names untrimmed, the filter made before the
  formatter; `new StreamHandler(out, formatter)` takes level and encoding and makes no
  formatter. A class of another kind is made, then refused (`Can't load log handler
  "<name>"`, the exception and its trace; a formatter or a filter leaves the default,
  silently). A class or a constructor that is not public is `IllegalAccessException`; no
  constructor of no parameter, `InstantiationException` of the name caused by
  `NoSuchMethodException`; what a constructor throws is told as it is.
- **In an image** (`ReadConfigNi`): a handler class nothing registers is `Can't load log
  handler` with `ClassNotFoundException`, a formatter's leaves the default, a class
  registered with its constructor is made. Spring Boot's `logging.properties` names
  `org.springframework.boot.logging.java.SimpleFormatter`, which no hint of Spring's
  registers: `servlet-httpserver-spring-boot`'s metadata holds the entry.
- **`Configuration`** (package-private; no JDK has it) keeps the properties and the
  rules. `LogManager.reads()` is the question "does the program reach
  `Configuration.read`" (`JavaIntrinsics.REACHES`), and the library writes
  `Configuration`'s name only behind it. The instance of a named class is made in
  `LogManager` (`instance`): the library's reflection words an `IllegalAccessException`
  with the class holding the call, a JDK's with `java.util.logging.LogManager`.
  **Trap: a type in a member's signature is read with the class, as an import is**: the
  rules as members of `LogManager` (one taking a `StreamHandler`) moved `StreamHandler`'s
  structure in a program that logs and gives no configuration -- the same size, other
  bytes; `readConfiguration`'s `InputStream` is written in full for the same reason.
  **Trap: `Class.newInstance()` marks the constructor of no parameter of every class value
  as called** (5,596 class objects in the Spring Boot probe): the instance is
  `Class.forName(name).getDeclaredConstructor().newInstance()`, the reflected classes
  alone.
- **Under `--wasi-logging`** a list naming `java.util.logging.ConsoleHandler` gets the
  `HostHandler`, at the level the configuration gives the console's.
- **Not matched**: the frames; the words of `IllegalAccessException` and
  `ClassCastException` (no module, no loader); `java.util.logging.Handler` or `Formatter`
  named as the class to make is `ClassNotFoundException` with no metadata (a JDK:
  `InstantiationException`); a class registered without its constructor is told as one
  that cannot be made (an image: `MissingReflectionRegistrationError`, uncaught); the
  `config` key is not read.
- **Sizes** (2026-12-13, Preview 1): `Logger.getLogger("app").info("started")` 262,876 B,
  byte-identical; a two-line configuration read ahead of it 315,598 B, 107,690 with
  `gzip -9` (code +47.4 KB; its 41.5 KB of data is left unpacked, the pack's saving just
  under `WasmDataPack.MIN_SAVING`: the build with `instance` in `Configuration` was over
  it, 299,238 / 107,472 packed). The 23 programs of the size corpus without Spring are
  byte-identical.
- **Pinned by** java-spec
  `a-program-logs-through-slf4j-and-commons-logging-and-the-build-says-where-the-records-go`
  (the block of `configured()`, the `hostLog` leg too; its handler and its formatter are a
  `library:` of the case, since a JDK finds a configuration's classes on its class path
  and not in the source launcher's memory) and `a-program-logs-through-java-util-logging`
  (no configuration: `reads()` is false).

## java.io (2026-11-17, j79)

**Invariant: a stream is Java source over `byte[]`, `char[]` and the stream under it; the
host is reached at three classes only -- `StandardOutput`, `StandardInput` (`java.io`, not
public) and the UTF-8 pair of `java.lisp` -- and a program that only prints holds none of
it.** The classes: `doc/en/java/classes.md`; files: "Files" below.

- **`System.out`, `System.err`, `System.in` are two things** (`JavaLowering.directReceiver`):
  the host's stream as the receiver of a print or a `flush`, in a method reference or through
  a static import, and a `PrintStream` made at the first ask as a value
  (`xs.forEach(System.out::println)` 67,439 B of wasm, 71,120 through the object). Rejected:
  a `PrintStream` intrinsic holding the host's stream (j68: no `OutputStream`, so `new
  PrintWriter(System.out)` has no type); `System` as source (every program would hold the
  class and its initialization).
- **`StandardOutput`** buffers nothing, nor do the direct forms, so their lines keep their
  order; `close()` flushes and leaves it open (`deviations.md`).
- **`StandardInput`**: a read of several goes on while `%java-input-more` says so: `listen` on
  the interpreter and the JVM, to the line's end on wasm, where `listen` of the standard
  input traps (measured, wasmtime 49 and 51.0.0); so a bulk `System.in.read(buf)` mixed with
  another reader splits otherwise on wasm (`deviations.md`).
- **A `PrintStream` a program makes** keeps an `IOException` for `checkError()` by a
  `try`/`catch`, so making one costs the handler. The writers' 8,192-unit buffers are a JDK's.
- **UTF-8** is decoded by `%java-utf8-string`, not the host's `octets-to-string`, which takes
  what is no UTF-8 as it comes. The U+FFFD rules, measured against JDK 25 (6,000 random
  sequences over the bytes that matter, identical through `new String` and a reader): a byte
  starting nothing is one; a start whose second byte is outside its range (`E0`: `A0`..,
  `F0`: `90`.., `F4`: ..`8F`) is one, alone; a sequence cut by a byte or by the end is one;
  the three bytes of a surrogate are one.
- **`LineNumberReader` counts as JDK 25 does, measured** (1,900 random scripts of reads,
  skips, marks and resets over it and the three readers beside it; a grid over ten inputs).
- **A `BufferedReader` standing directly on `System.in` takes its line from the host**
  (`%java-readln`; `Reader.hasLines`, answered only by an `InputStreamReader` over
  `StandardInput`, so a program with none holds none of it): 200,000 lines summed, wasm 1.28
  -> 1.06 s (`IO.readln` 0.89), the JVM 0.62 -> 0.44 s, for 143,022 -> 147,639 B of wasm.
- **`new InputStreamReader(in, CharsetDecoder)` decodes through the decoder** (SnakeYAML's
  `UnicodeReader`; 2026-12-14): bytes it reports stay, so the next read reports them again,
  and characters decoded before them in the same read are not handed over (JDK 25 measured
  at read sizes 1/3/8, mid-stream and at the end: java-spec
  `a-byte-stream-reads-and-writes-bytes-and-a-string-is-its-bytes`). Not pinned: a JDK
  throws `IllegalStateException` on a read after an error at the end. The decoding is a
  nested class only that constructor makes, so other programs hold no `CharBuffer` of it:
  a probe reading a `BufferedReader` over a byte stream grew 90,093 -> 101,168 B of wasm with
  it in the reader, 90,421 B out of it (the null test and an armless dispatcher; o43 folds
  them).
- **A charset is its codec, and a program holds the ones it names** (j98): the UTF-16 ones
  are objects of a subclass, `rontolisp.internal.Utf16`, only in a program making one;
  `StandardCharsets`' fields are read through static methods, so `UTF_8` initializes nothing
  of UTF-16; a charset NAMED BY A CONSTANT is the charset (`Charset.forName` lowered where it
  is called; `JavaLowering.charsetsNamed`): `"UTF-8"` named three ways 143,937 -> 132,911 B
  of wasm, a computed name in `getBytes` 64,129 -> 77,465 B. Rejected (j87): the charset
  chosen at run time put the UTF-16 codec in every program with a reader or a named charset
  (143,022 -> 161,075 B).
- **UTF-16's rules, measured against JDK 25** (186 grid lines and 3,000 seeded sequences,
  identical on the four backends; the rules: `Utf16`): a high surrogate followed by a unit
  that is no low one is ONE U+FFFD for both; one followed by one byte or by nothing is one; a
  byte or a surrogate with no partner is one. A reader keeps back an odd byte and the last
  high surrogate of an odd run ending its bytes (keeping any splits `D83D D83D DE00`
  otherwise than the JDK). The mark's state is no slot: a reader, a writer and a
  `PrintStream` swap their charset for the rest's, so `PrintStream.charset()` after the first
  print is another object named `UTF-16` (`deviations.md`). A writer closed on a high
  surrogate writes `?`, U+FFFD in UTF-16.
- A surrogate with no partner encodes to `?`, as a JDK's, only in a program told to hold one; a
  pair's halves appended one `char` at a time are one character on every backend (a JDK: 2
  units); a string constant holding a lone surrogate keeps it on wasm ("The copies of `copyOf`
  and the halves of a surrogate pair").

## Files (2026-11-21, k86)

**Invariant: `File`, the file streams and readers, `RandomAccessFile`, `Path` and `Files` are
Java source answering what a JDK 25 answers on a Unix host -- each path, each refusal's
exception and words, a directory's names in the host's order -- over one class of `native`
members, `rontolisp.internal.Disk`, and a program that reaches no file holds none of it.**
Written from the API documentation and JDK 25's answers to probes
([java-frontend-provenance.md](java-frontend-provenance.md)), each run under the JDK and
the four backends, each in a directory holding `locked.txt` (mode 000) and `ro/` (mode 555).

- **The host layer**: `Disk`'s natives are `%java-file-*` of `java.lisp` over Common Lisp's
  file functions and the host's `stat` ("What l67 added"). Measured on the four backends: an
  `:io` open of a missing file with `:if-does-not-exist :create` fails on both wasm ones (the
  file is made first); a directory opens for reading on the interpreter and wasm (the Java
  asks its kind first). A write reaches the file before it answers (`finish-output`), as a
  JDK's unbuffered `FileOutputStream`.
- **readdir's order** is a JDK's `File.list()` and `Files.list`, and every leg's
  (`WasmLispCompilerIntegrationTest#directoryListingResumesPastOneReaddirRound`,
  [directory-listing.md](directory-listing.md)); ext4 hashes names with a seed of each file
  system's own, so no expected text holds it: the corpus sorts what it lists, the wasm test
  compares the JVM's `File.listFiles()`. Also pinned below the layer: the interpreter's
  `read-byte` at the end (ci-spec `file-position-round-trips-on-a-binary-file-stream`,
  [read-load-streams.md](read-load-streams.md)).
- **A `.wasm` sees a file it may not open** through the host's `stat` (`path_filestat_get`
  needs no open), not `%probe-file`, which opens what it probes: wasmtime (49, 51.0.0)
  refuses a mode-000 file even an open asking no rights (measured). Lisp's `probe-file` is
  unchanged.
- **Paths** (`FilePaths.java`, `NioPaths.java`: every line a JDK's on four backends but its
  helpful `NullPointerException` texts): on a `.wasm` `getAbsolutePath` is a JDK's where the
  first preopen has an absolute name (`--dir d::d`, the native runner's), relative under
  `--dir .`; a NUL is `Invalid file path`; `relativize` refuses a `..` it would climb, the
  paths as given: `Unable to compute relative  path from ..` (two spaces).
- **The refusals** (`FileOps.java`, `NioFiles.java`, `Odds*.java`) are a JDK's words, `Stream
  Closed` with its capital C; a move names both paths (`a -> b`), `createDirectories` under a
  file the absolute path.
- **Streams**: the component reads nothing past a file's end until a seek (measured), so a
  `FileInputStream` read at the end asked again seeks to read what the file has grown by; a
  shorter `RandomAccessFile.setLength` writes the kept bytes into the file emptied (no
  truncate below).
- **Strict codecs** (`Malformed.java`, `Malformed2.java`, `Malformed3.java`): `Files`' readers
  and a `Scanner` of a `File` refuse what is no text, `Files`' writers what the charset cannot
  write, counting a refusal's bytes as a JDK does (read off every lead byte before every
  kind of byte, identical on the four backends: `Charset.malformed`). A lone surrogate is
  `MalformedInputException(1)` to a writer and in US-ASCII and UTF-16,
  `UnmappableCharacterException(1)` to `writeString` in UTF-8 and ISO-8859-1.
- **A `Scanner`'s reads were measured and left** (`Odds2.java`): past its first read a JDK's
  asks for the room its buffer has (1024, then 1020), ours for 1024, so a `Scanner` of a
  `File` whose bytes stop being text past 1024 characters gives the tokens before another
  read (`deviations.md`). Asking as a JDK does: +1,021 to +1,444 B of wasm in every
  `Scanner` program (`ScanLine`, `SumScan`, `ScanDelim`), for that case alone. Not made.
- **In the browser** a Java program whose forms reach a `%java-file-` function is refused
  before it runs (`PlaygroundRepl.refuseFiles`, `JavaLibrary.reachesFiles`), a whole program
  and a session's buffer alike: the page's interpreter would answer every file missing, and
  so would a module it compiles (`BrowserModule`'s `path_open` is `ENOENT`).
- **Measured** (2026-11-21; `sizes/` of the artefacts): 34 programs that reach no file and
  `examples/java/shop` are byte-identical; `readString` of 8.3 MB takes 3.10 s on wasm, 0.77
  on a JDK: the decoding and the text scan, Java of the subset.
- **Pinned by** cases run in their directory (`directory: true`; `modes:`, its legs skipped
  for root; `links:` for an absolute link, which no WASI leg makes): java-spec
  `a-program-makes-reads-lists-and-is-refused-its-files-through-java-io` and
  `a-program-makes-reads-copies-moves-lists-and-is-refused-its-files-through-java-nio-file`,
  `PlaygroundReplTest#theJavaPickKeepsItsDeclarationsAcrossBuffersAndRunsAProgram` (the
  browser's refusal), `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles` (the classes and
  their `throws` against a JDK's).

### What l02 added (2026-11-24)

Written from the API documentation and JDK 25's answers to probes
(k86's legs
with `lockd/`, mode 000): `Matchers.java` (globs, `FileTime`, `file:` URIs) and
`FilesMore.java` a JDK's on four backends but where said.

- **URIs** escape as a JDK's (RFC 2396's excluded characters as `%XX` of UTF-8; past ASCII
  `toUri` every character, `toURI` a control or a space character only), unnormalized;
  `Path.of(URI)` / `new File(URI)` refuse in a JDK's order (`Missing scheme`, `URI is not
  absolute`, ..). On wasm a URI of `..` above the preopen has no slash (the host cannot see
  the directory).
- **`FileSystems.getDefault()`** (`rontolisp.internal.LocalFileSystem.HOST`): `getPathMatcher`
  takes `glob:` and `regex:` in any case, else `Syntax 'x' not recognized`.
- **Globs** (`rontolisp.internal.Glob`, a backtracking matcher, so `newDirectoryStream(dir,
  glob)` holds no regex engine) refuse at a JDK's indexes (`Missing ']` at the last, `Invalid
  range` at a backwards range's first character, ..); an empty set (`[]`, `[!]`, `[]a]`) is
  `Unclosed character class` at the `]`, where a JDK refuses it in words of the regular
  expression it makes (`deviations.md`).
- **`FileTime`**: huge values (`from(Long.MAX_VALUE, DAYS)`, `Instant.MAX`) saturate
  otherwise than a JDK's; not probed.
- **Attributes**: the host's `stat` ("What l67 added" below); `readAttributes` of a class
  takes `BasicFileAttributes.class` alone.
- **`walkFileTree`** lists a directory before `preVisitDirectory`, so one that cannot be
  listed is `visitFileFailed` with no pre or post (a JDK's).
- **Temporary files**: `File.createTempFile` keeps the prefix's last name (`a/bc` makes
  `bcN`) and refuses a prefix under 3 characters (`Unable to create temporary file,
  <name>`); `Files`' refuses a slash (`Invalid prefix or suffix`).
- **Options**: `DELETE_ON_CLOSE` deletes at the open, as a JDK on Linux (measured);
  `ATOMIC_MOVE` is the host's rename after the kinds are checked, so every leg answers
  rename(2)'s words (the interpreter's `%rename-file` is `Files.move` with
  `REPLACE_EXISTING`); `copy` with it is `Unsupported copy option: ATOMIC_MOVE`. A move the
  host refuses names both paths (`AccessDeniedException: a -> ro/a`, java-spec's nio case,
  "move read-only").
- **`user.dir`** named by a constant is `%java-file-working-directory` where it is called, so
  `Support.property` carries nothing of the files (`getProperty("user.dir")` 47,501 -> 2,356
  B of wasm), but a library's `getProperty("user.dir") == null` is not answered where it is
  compiled; the browser refuses a program asking it. `java.io.tmpdir` stays null though
  `createTempFile` defaults to `/tmp`: answering `/tmp` failed
  `FetchSpecE2eTest#javaHttpServer`'s `/app/upload` on the component (500), servlet-httpserver
  putting a part past its threshold there and a served component having no file system
  ([servlet-httpserver.md](servlet-httpserver.md), "Storage").
- **Measured** (`sizes.txt` of the artefacts): k86's 34 programs and `examples/java/shop`
  byte-identical; `newInputStream` asks an option by name, not by `==` (+2,673 B:
  `StandardOpenOption`'s initialization).

### What l67 added (2026-11-25)

Written from the API documentation and JDK 25's answers to probes
(l02's legs with links): `Kinds.java`, `Views.java`, `Walks.java`, `Links.java` and
`Times.java` a JDK's on four backends but where said; l02's `FilesMore.java` differs only in
lines with nothing of a stat (2 on the interpreter and the JVM, 3 on wasm).

- **`%file-stat` (and `%file-set-times`), one primitive per backend**: `stat` (or `lstat`)
  with no file opened, the time of making nil on both WASI backends, where `Disk.stat` takes
  the time of last writing (`.kb/read-load-streams.md`). So a `.wasm` sees a mode-000 file,
  and sizes, nanosecond times and links are the host's (a JDK on Linux: the birth time
  `statx` gives).
- **The words, read off a JDK**: a stat's ENOTDIR is `NoSuchFileException` where an open's is
  `Not a directory`; ELOOP is `FileSystemException` with `Too many levels of symbolic links or
  unable to access attributes of symbolic link` in `java.nio.file` and `(Too many levels of
  symbolic links)` in `java.io`; `notExists` is true only for ENOENT. `Disk.refused` asks
  `stat`'s why, not the parent's listing, which calls a read through a dangling link
  `Permission denied`.
- **The basic view by name** refuses in a JDK's order (the view, `View 'x' not available`,
  then each name, then the file); its map is a `HashMap` filled in a JDK's order (each pair
  of names shares a bucket); `creationTime` is not written (a JDK on Linux).
- **Writing times**: a JDK's `Files.setLastModifiedTime` and `setAttribute` open the file
  first (measured: `AccessDeniedException` for a mode-000 file), so ours do;
  `File.setLastModified` writes by the path, keeping the time of last access to the
  microsecond, as a JDK's `utimes`. On WASI a time is unsigned, below zero written as 0
  (`deviations.md`); wasmtime 51.0.0's Preview 1 reads a pre-1970 time as 0, the adapter's
  signed. For a file the program may not read, the interpreter's and the JVM's
  `%file-set-times` (a `BasicFileAttributeView`, which opens it) write the time of last
  writing alone, in milliseconds, where wasmtime writes both by the path (measured).
- **Links**: a make, a delete, a move and a copy's target see a link as itself, what a copy
  or `isSameFile` reads follows it (`move(link, its target)` is
  `FileAlreadyExistsException`, `copy(link, its target)` a no-op); a walk with `FOLLOW_LINKS`
  reports a directory it is already in as `FileSystemLoopException`.
- **The empty path is the working directory to `File`** (JDK 25, measured): `createNewFile`
  of it is `No such file or directory`.
- **Measured** (`sizes.txt` of the artefacts): byte-identical: k86's 34 programs,
  `examples/java/shop` and Lisp programs reaching files but a `file-write-date` component
  (6,572 -> 6,638: the adapter's errno table).

### Links made and read, and the basic view (2026-11-25)

Written from the API documentation and JDK 25's answers to probes
(`probes/Make.java` and `View.java`, run by l67's `four.sh` with `abs`): a JDK's on four
backends but the helpful `NullPointerException` texts, `fileKey`, the leg's own path and, on
wasm, absolute links.

- **`%make-link` (target, path -> t or nil), one primitive per backend**:
  `Files.createSymbolicLink` on the interpreter (`SourceLoader.makeLink`) and the JVM
  (`_makeLink`), an injected `path_symlink` on Preview 1 (`path_filestat_get`'s type where the
  program has that one), the adapter's over `symlink-at` on the component (one member of
  `core.wat`). The target passes as given, never resolved against a preopen. Reading is
  `%read-link` unchanged.
- **Why, asked afterwards**: the primitive says only whether; `Files` asks as for a file it
  makes (`own` first: `FileAlreadyExistsException`, else `refusal(link, true)`). A JDK's
  order, measured: a null attribute (NPE), any attribute (`UnsupportedOperationException:
  Initial file attributes not supported when creating symbolic link`), an empty target
  (`NoSuchFileException` of the link, whatever is there), then the host's answer.
  `readSymbolicLink` of no link: lstat names a kind -> `NotLinkException`; nothing ->
  `refusal(link, false)` (`Not a directory` under a file, where a stat of the path is
  `NoSuchFileException`).
- **WASI refuses an absolute target** (wasmtime 51.0.0: `path_symlink` and `symlink-at` both
  `perm`, as `readlink` already was; Preview 1 in `wasi/run.p1.txt`, the component through
  the java-spec case). So a `.wasm` makes, reads and copies no such link:
  `AccessDeniedException` (a read: the lstat says a link, the read is refused). A relative
  target climbing above the preopen is made; an empty one is `noent` on both hosts.
- **The basic view** (`Files.View`): of any path, asked when used; another class is null (a
  JDK's for `FileAttributeView.class`). `setTimes` with neither time asks nothing, of a
  missing file too; the time of making is not written; else `given` and `written`, as
  `setLastModifiedTime` (the file opened with `NOFOLLOW_LINKS` too: a JDK refuses a mode-000
  file either way). `given` answers `refusal` whether following or not: `f.txt/x` with
  `NOFOLLOW_LINKS` is `Not a directory` to a JDK.
- **A copy of a link with `NOFOLLOW_LINKS`** reads it and makes it again after the same-file
  check and the clearing, with none of its times (a JDK's, `COPY_ATTRIBUTES` too).
- **Measured** (`sizes/sizes.txt` of the artefacts): byte-identical: k86's and l02's
  programs, `examples/java/shop` (wasm and component), l67's Lisp programs (wasm, component,
  class); `Files.copy` +217 B of wasm, its link arm reaching `%read-link` and `%make-link`.
- **Pinned by** java-spec
  `a-program-makes-reads-copies-moves-lists-and-is-refused-its-files-through-java-nio-file`,
  which makes its own links; `links:` keeps `links/abs: /`, the link no WASI leg can make.
- **A hard link** is "Hard links and a file's key" below.

### Hard links and a file's key (2026-11-26)

Written from the API documentation and JDK 25's answers to probes
(`.todo/artefacts/m50-hard-links-and-file-keys/`, its `README.md`): every line a JDK's on
four backends but the key's class name, the leg's own path and, on wasm, a path outside the
preopens.

- **`%make-hard-link` (target, path -> 0 or a Preview 1 errno), one primitive per backend**:
  `RontoFileModes.hardLink` on the interpreter and the JVM (the exception mapped to the
  errno), an injected `path_link` on Preview 1 (its own `(i32 x 7) -> i32` type), the
  adapter's over `link-at` on the component (`$p1_link_errno` adds exist, name-too-long and
  cross-device to `$p1_errno`, which stays as it was). The errno, not a "whether": EEXIST,
  ENOENT, EPERM (a directory), ENOTDIR, EXDEV and ELOOP are each a JDK exception or words of
  their own, naming `link -> target`, which a stat afterwards cannot tell apart. A link in
  the target's last name is not followed (a JDK's: the hard link to a symbolic link is one).
- **`%file-stat` carries the device and the inode** (its 7th and 8th): `Disk.DEVICE`,
  `Disk.INODE`, both 0 where the host does not say. Same call count on the interpreter (the
  unix view read `unix:mode,dev,ino` where it read `unix:mode`). On WASI they are the host's
  numbers, which are no inode: wasmtime 51.0.0's Preview 1 answers device 1 and a 64-bit hash
  of the file's identity, the same for two names of one file and after a write (measured);
  WASI 0.3's stat has neither, so the adapter's `path_filestat_get` calls `metadata-hash-at`
  after `stat-at` (upper half the device, lower the inode). That is one host call more per
  stat: `WasmComponentBuilder.Narrowing.asksFileKeys` (the program names `%file-stat`)
  retains it, else `path_filestat_get_keyless`, so a `file-write-date` program keeps its
  bytes. Its price: 20,000 `isRegularFile` on a component 0.13-0.16 s -> 0.22-0.26 s
  (about 5 us a stat; precompiled, a loaded host).
- **What a JDK does, measured**: `isSameFile` of equal paths asks nothing; else it stats
  both, the first first, refusing as `refusal(path, false)` does (`Not a directory`, the
  loop words: not `readAttributes`' `NoSuchFileException`), and compares device and inode;
  where the host gives neither, the real paths. `copy` and `move` onto another name of the
  source are a no-op (`ATOMIC_MOVE` too), `mismatch` of two names of one file is -1 unread,
  and `copy` of a file the program may not read is `AccessDeniedException` of the source
  before the target is looked at, onto itself too. `createLink`: the empty path is the
  working directory (`FileAlreadyExistsException:  -> a`, `j -> : Operation not permitted`);
  a hard link of a mode-000 file is made.
- **On WASI**: across preopens a link is made (wasmtime 51.0.0, both legs); outside them
  `perm` (`Operation not permitted`, where a JDK makes it or says `Invalid cross-device
  link`; `deviations.md`).
- **Measured** (wasm / component / class bytes; `sizes/` of the artefacts, m27's programs):
  byte-identical: programs of no file, of collections, `examples/java/shop` and a Lisp program
  of files (`file-write-date`: the keyless stat). Every Java program reaching `%file-stat`
  +490 to +504 / +783 to +794 / +999 (the stat's two slots; `Described.fileKey` and `Key`);
  reading attributes by name +2,961 / +3,253 / +4,715 (the map's `fileKey` reaches `Key`'s
  `toString`, whose hexadecimal is written by hand: `Long.toHexString` cost 14.7 KB of wasm
  there). `createLink` with `isSameFile`: 187,227 / 194,333 / 324,271.
- **Pinned by** java-spec
  `a-program-makes-reads-copies-moves-lists-and-is-refused-its-files-through-java-nio-file`
  (`hard link` .. `copy unread onto itself`).

### What l68 added: permission bits and the space of a disk (2026-11-25)

Written from the API documentation and JDK 25's answers to probes
(`Modes.java`, l67's legs under umask 022 with `x.sh` 755, `wo.txt` 200 and `wd/` 300). The
interpreter and the JVM answer every line a JDK's but its helpful `NullPointerException` and
`ClassCastException` texts (3 of 88).

- **The decision: two backends answer, a `.wasm` answers as a JDK does on a file system with
  no POSIX view.** WASI preview 1 and `wasi:filesystem` have no mode bits, no `access`, no
  `statvfs`, so nothing a `.wasm` asks can say them. Refusing the members there would refuse
  every program naming one; instead each answers what the specification allows where the
  host cannot tell: `getPosixFilePermissions`, `setPosixFilePermissions` an
  `UnsupportedOperationException` (no message), a `posix:permissions` `FileAttribute`
  `'posix:permissions' not supported as initial attribute`, `canExecute` / `isExecutable`
  false, `canWrite` / `isWritable` of a directory false ("access cannot be determined" is
  false in `isWritable`'s specification), `canRead` / `canWrite` of a file whether it opens,
  the setters false ("the operation failed"), the space 0 ("the size cannot be obtained").
  `Disk.modes()` (`%java-file-modes`, `#+rontolisp-wasm` nil) is asked first, so the order of
  a JDK without the view holds (the view before the file).
- **The host layer**: `%file-stat`'s list has a sixth element, the mode (nil on both WASI
  backends). Four primitives on the interpreter and the JVM only, as `%run-program` is:
  `%file-access`, `%file-space`, `%file-set-mode` (`Files.setAttribute(p, "unix:mode", m)`,
  which keeps 07000) and `%file-make` (with a `PosixFilePermissions` attribute, so the host
  applies the umask). One class, `runtime/RontoFileModes`, answers them for both, the JVM by
  `invokestatic` with the class beside a program that calls one
  (`JvmLispCompiler.FILE_MODES_RUNTIME_CLASS_FILES`). `java.lisp`'s `%java-file-*` are
  constants under `#+rontolisp-wasm`, so no WASM backend compiles a name it lacks.
- **What a JDK does, measured** (the bits as `File` and `Files` state them): `setReadable` ..
  keep the bits not asked (07000 too), false where nothing is there; `setPosixFilePermissions`
  gives exactly the nine (07000 cleared), follows a link, refuses as a stat does
  (`NoSuchFileException`, the loop words, `AccessDeniedException`). A file made with an
  attribute has its bits less the umask, the last attribute winning; `createDirectories`
  gives each directory it makes the bits, and names the level refused, absolute
  (`AccessDeniedException: /abs/ro/x` for `ro/x/y`, with or without bits).
  `Files.createTempFile` is `rw-------`, `createTempDirectory` `rwx------`;
  `File.createTempFile`, `createNewFile`, `mkdir` the host's default. A copy has the
  source's nine bits less the umask (`rwxrwxrwx`: `rwxr-xr-x` under 022), `COPY_ATTRIBUTES`
  the source's mode exactly (a setuid bit too), and a source the owner may not write copies
  all the same. `PosixFilePermissions.fromString` refuses anything but nine characters each
  its letter or `-` (`Invalid mode`); the sets are `EnumSet`s in the enum's order (a JDK's
  `asFileAttribute` value is a `HashSet`, whose order is the enums' identity hashes: not
  reproducible).
- **The test of a deviation**: java-spec's `wasi:` (a map of a line's label to its text on
  both WASI legs; `JavaSpecE2eTest.Standalone.stdout(leg)`, every label must be a line) pins
  what a `.wasm` answers where it cannot answer a JDK's. The two file cases carry the
  permission lines with it; the bits printed are of `r-xr-x---`, `rw-------` and
  `rwx------`, which no umask of 022 or 002 changes, as the JDK leg runs under the test's.
- **Measured** (wasm bytes; `sizes/sizes.txt` of the artefacts): byte-identical: k86's 34
  programs that reach no file, `Prop`, `UserDir`, l67's `Hm` and `examples/java/shop` (wasm,
  component, class) and l67's Lisp programs (wasm, component, class). Java file programs: +5
  (`Path` arithmetic) to +587 B (a temporary file, its `rw-------`), `Files.copy` 192,533 ->
  194,992 (the bits it gives). New: `getPosixFilePermissions` and `setPosixFilePermissions`
  192,406, `getUsableSpace` 52,690. A `static final` of `Disk` is a global in every program
  reaching the class, so the selectors of `access` and `space` are literals.

### The owner, posix and unix views (2026-11-26)

Written from the API documentation and JDK 25's answers to probes
(`.todo/artefacts/m27-owner-posix-unix-views/`, its `README.md`): the interpreter
and the JVM answer every line a JDK's but the helpful `NullPointerException` and
`ClassCastException` texts and `fileKey`.

- **Two backends answer, a `.wasm` has no such views** (as the permission bits are): WASI has no
  owner, `getOwner` / `setOwner` / `readAttributes(p, PosixFileAttributes.class)` are an
  `UnsupportedOperationException` (no message), the views by name `View 'posix' not
  available`, `getFileAttributeView` null, `supportedFileAttributeViews` `[basic]`. A JDK's
  zip file system, its one without the views, says `view <posix> is not supported` and
  `Attributes of type .. not supported`: provider words, not the default provider's.
  `dos` and `user` are absent on every backend (`supportedFileAttributeViews` names
  `[owner, basic, posix, unix]` where a JDK on Linux has `[owner, dos, basic, posix, user, unix]`).
- **The host layer: two primitives of the interpreter and the JVM only**, beside the four of the permission bits in
  `RontoFileModes`: `%file-unix path follow names` (the unix view read in one call: `uid gid
  ino dev rdev nlink ctime mode`, the mode WITH the kind's bits, then the owner's and the
  group's names where asked) and `%file-set-owner path follow uid gid` (`unix:uid` /
  `unix:gid`, -1 leaving one). Not `%file-stat`: every file program asks a stat, and the
  numbers and names are asked only by the programs that name a view (Disk.unix / owners /
  setOwner). A name is the host JDK's `getpwuid` answer (the number where the user database
  has none), so no backend reads `/etc/passwd`. Why 5 is `EPERM` (`FileSystemException: f:
  Operation not permitted`, a chown or a chmod of another's file).
- **What a JDK does, measured**: a principal's hash is its uid or gid, it equals one of the same
  kind and number (an owner never its group of the same number), `toString` and `getName`
  the name. `setOwner` refuses null (`NullPointerException: 'owner' is null`, `setGroup` too),
  then a principal of another class (`ProviderMismatchException`), then a group
  (`IOException: 'owner' parameter can't be a group`), then the path. chmod follows a link
  even with `NOFOLLOW_LINKS` (Linux has no lchmod; a dangling link `NoSuchFileException`);
  chown with it is lchown. `posix:permissions` and the view's `setPermissions` give the nine
  bits (07000 cleared), `unix:mode` all 07777. Names refused: `'uid' not recognized` for the
  basic, posix and unix views, `'owner:size' not recognized` for the owner view and every
  `setAttribute` (`'unix:ino'`). The owner view's map is a plain `HashMap` (a JDK's: `put`
  works), the others unmodifiable. The maps' iteration is a `HashMap` filled in the order
  basic, `permissions owner group`, `mode ino dev rdev nlink uid gid ctime`: 3000 random name
  sets of the three views against a JDK, no difference.
- **`fileKey`**: a JDK's is `(dev=<hex>,ino=<decimal>)`, its hash `(int) (dev + ino)`
  (measured with `/proc/self/ns/net`, ino 4026531840); "Hard links and a file's key" below.
  The inode is written unsigned: a WASI host's is a 64-bit hash, negative for about half the
  files (measured 2026-11-26, wasmtime 51.0.0, both wasm legs); the java-spec case's `hard
  link key` stats forty fresh files so that a signed print fails on every run.
- **Measured** (wasm bytes; the artefacts' `sizes/`): byte-identical (wasm, component,
  class): a program of no file, one of collections, `examples/java/shop`, one reading and
  writing through `Files`, one of `java.io.File`, a Lisp program of files. The slots of
  `Disk.unix` and EPERM's why live in `Files.Unix`: as `Disk` static finals they cost every
  file program 79-87 B of wasm and 2,092 B of class. `getPosixFilePermissions` and
  `setPosixFilePermissions` 256,381 -> 256,397; with the basic view by name too 329,595 ->
  343,110 (the views' own code); the basic view by name alone 268,969 -> 340,630, the
  `EnumSet` a `posix:permissions` value made the program reach `getEnumConstants`, so every
  enum's `values()`; no longer ("The enum collections"). `getOwner` alone 175,843.
- **Pinned by** java-spec
  `a-program-makes-reads-copies-moves-lists-and-is-refused-its-files-through-java-nio-file`
  (`views` .. `unix set refused`, each with its `wasi:` line). EPERM and a foreign principal are
  probes only: the legs run as whoever runs the test.

### deleteOnExit and shutdown hooks (2026-11-25, l69)

**Invariant: a program that registers something for its end -- `Runtime.addShutdownHook`,
`File.deleteOnExit` -- does it at every end there is but `halt`, on four backends; a program
reaching neither is byte-identical to what it was.** `rontolisp.internal.Shutdown` (Java
source) holds the hooks and the paths; `JavaIntrinsics.ends` tells whether
`Shutdown.addHook` or `Shutdown.deleteOnExit` is reached, a watched member, so the program
is lowered again when one is. A program starting threads enters through
`%java-thread-ending`, its end run once the threads that are no daemons ended; on wasm that
end is a body of its own on main's carrier (it waits for the hooks), then the threads take
their turns again; not while a server serves. `%java-thread-main` takes no optional end:
that changes every program starting threads.

- **Measured under JDK 25**
  (probes): hooks run
  after the last thread that is no daemon, after the uncaught report, on the thread calling
  `exit`; on threads of their own (`Thread-N` named as made); one that throws is reported as
  its thread and the status stays; files go after every hook, the path registered last
  first, a path once at its first place (`LinkedHashSet`: a, dir, a leaves dir), a NUL path
  ignored, one a hook registers deleted too; a hook the program started or that ended is not
  started again (no message) and is waited for; `halt` runs nothing. `add` checks: `Shutdown
  in progress` (before the null), the null (`isAlive`'s NPE), `Hook already running`, `Hook
  previously registered`; `remove`: `Shutdown in progress`, then a bare NPE. **`exit` in a
  hook waits for ever** (a JDK hangs, measured to 120 s): here the hook's `exit` writes a
  line and halts with 1 on four backends (`deviations.md`); an `exit` on another thread
  during the end waits for ever, as a JDK's.
- **Hooks are threads** (an interface `Hooks` made by the first `addHook`, so a program with
  only `deleteOnExit` starts none), started in the order added -- a JDK's order is its
  identity map's -- then joined.
- **Sizes** (2026-11-25, wasm / component / class bytes; `sizes/` of the artefacts):
  byte-identical: `Fib`, `System.exit`, `Runtime.exit`/`halt`, an uncaught exception, a
  counter under four threads, `main` dying under a thread, a `FileReader` program (an
  `import` of `Shutdown` in `File.java` reordered the classes of every program reaching
  `File`: the name is written in full). `deleteOnExit` alone 100,035 / 106,777 / 133,644, one
  hook 135,846 / 146,841 / 174,632.
- **Pinned by** java-spec's `the-shutdown-hooks-run-and-the-files-go-at-system-exit`,
  `the-program-ends-when-its-threads-have` (a hook after the threads and the uncaught report)
  and the java.io case's `delete on exit` (`exists:`, which `JavaSpecE2eTest` checks on every
  leg); the hook's `exit` by
  `RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot`.

## java.util.stream (2026-11-19, k12)

**Invariant: a stream is a function answering its next element, each stage a closure over
the stage before it; nothing runs until the last operation pulls, and what a JDK 25 shows
of a pipeline -- which stage sees which element when, what `count()` skips, the order of
a collected map -- is what the corpus pins.** Written from the API documentation and
JDK 25's answers to probes ([java-frontend-provenance.md](java-frontend-provenance.md)).

- **The shape** (`rontolisp.internal.Flow`): a stage holds a `Pull`, a functional interface
  only lambdas implement (a pull is a `funcall`), and an `Ending` the pull sets when it has
  no element -- no sentinel, so `null` is an element and an `int` needs no box. Rejected: an
  `Iterator` class a stage (two dispatched calls an element: 50 to 65 ns on wasm), a sentinel
  (a cast a stage, a box an `int`), sinks pushed into (no `iterator()`, no lazy `flatMap`).
- **Laziness and `count()` are a JDK 25's** (`Lazy.java`; `Sized.java`, 114 sources and
  stages, 102 rows in the corpus), but for a PARALLEL stream's `sorted().skip(n).count()`,
  which runs under a JDK. **Everything runs in order on the calling thread**: `parallel()`
  only sets the flag, a combiner is never called (`deviations.md`; halves: `.todo/k95`). A
  stream is asked once (the JDK's `IllegalStateException` and words); close handlers run
  once, in order, the first failure holding the others suppressed.
- **A stage is told that no more is asked** (`Flow.Told`), in a JDK 25's order (`Multi.java`
  of the k26 artefacts); `limit` and `takeWhile` tell only the stages before them, so a
  gatherer after a `limit` is not finished as rejected. Left as measured: a later stage that
  throws closes nothing (a `try` / `finally` in every operation ending a stream would put the
  exception machinery, 47 KB of wasm, in every stream program); `iterator()` and
  `Stream.concat` take an inner stream an element at a time, a JDK whole. A `flatMap`
  program pays 1,124 B of wasm.
- **`mapMulti` and a gatherer hold what they give for one element**, where a JDK pushes each
  through the later stages while the function runs: a `peek` after `mapMulti` sees the
  outputs after the function returned, and a gatherer's `push` answers `true` until the
  pipeline said `LEAVE` (a JDK's turns mid-element), so a gatherer looping until `push`
  answers `false` does not return here. Rejected: stages pushed into (as sinks above, or the
  library twice).
- **A gatherer** answers as a JDK 25 (`Gather.java`, `Gather2.java`): every state is made
  before the first element is asked for, even under `limit(0)`; the finisher always runs;
  **a gatherer straight after a gatherer is one gatherer**, as `a.andThen(b)`. A JDK's
  `mapConcurrent` may hand a finished result on sooner, by the clock.
- **A double stream's sum is Kahan's compensated one**, the last compensation subtracted:
  no documentation says which summation a JDK uses, and of plain, Kahan, that and Neumaier
  only that gave a JDK 25's bits on all 20,000 seeded sums (`Sum.java`: 9,816 / 19,879 /
  20,000 / 15,002).
- **The collectors**, measured where the documentation leaves it open (`Ch.java`, the
  corpus): the order keys sharing a bucket are walked in, `toMap`'s `Duplicate key ..
  (attempted merging values .. and ..)`, the FIRST of equal elements kept by `min` / `max`,
  `characteristics()`. **The marks are read only where one can say something**
  (`Collected.own()`, a question: the program makes a collector of a class of its own, or gives
  `Collector.of` a finisher): a finisher is not applied under `IDENTITY_FINISH` (such classes
  answer `null` or throw there), and `mapping`, `groupingBy` .. report the marks of the
  collector they are made of (`coll/Nulls.java` of the k95 artefacts: 88 of 201 lines differed
  from JDK 25, 14 do: a `null` member refused later). +3.2 KB (default), +1.3 (`size`) of wasm
  in a program with such a class, +18 and +15 B beside a `Collector.of` with a finisher, any other
  byte-identical. The set `characteristics()` answers is one class of an `int`: as an
  unmodifiable list under an `AbstractSet` it was +16.6 KB in such a program.
- **A string's `chars` and `codePoints` are one stream, of code points.** `Matcher.results`
  starts where the matcher stands when the stream is READ and leaves it there (measured).
- **Measured** (2026-11-19, ns an element, JVM class / wasm / JDK 25): `Arrays.stream(a).sum()`
  13.0 / 56.0 / 1.8, with three `map` 86.5 / 156.4 / 8.0. **A stage is some 33 ns an element
  on wasm and 16 to 40 on the JVM: a closure call's cost there**, the lead, not the library.
  A program calling no stream holds nothing more
  (`JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches`) but reads 97
  library files, not 46 (`Collection` names `Stream`): 1.89 -> 1.95 s for one list on the
  interpreter (`.todo/k95`).
- **`String.compareTo(null)` throws** (23 B of wasm where strings are compared).
- **Spliterators** (`rontolisp.internal.Splits`) take a collection's iterator and size at the
  first `tryAdvance` or `estimateSize`, as a JDK's `ArrayList`; `Iterable.spliterator()`
  takes the iterator at once. What 50 collections report is a JDK 25's (the corpus case
  `a-spliterator-reports-what-a-jdk-reports-of-each-collection-and-a-stream-is-made-of-one`).
  **Decided: nothing splits** (`trySplit` answers `null`, within the specification: a stream
  here runs in order, and how a JDK's `AbstractSpliterator` batches is its own). Left as
  measured: a change while one is read throws before the next element (a JDK's `ArrayList`
  and `HashSet` hand it on first). A collection's stream takes the elements of its iterator;
  where the program's own source has a collection that declares its `spliterator()`
  (`Flow.overridden()`, a question) every collection's takes its spliterator's, as a JDK's. A
  library's does not count: Spring's maps have three that answer their iterator's elements,
  and the asking was +1.3 KB in its smallest Worker, +7.7 in `spring-di`.
- **The spliterators of numbers** are a JDK 25's (`Prim.java`). **A stream keeps what its
  source reports only in a program that asks a stream for its spliterator** (`Flow.marked()`,
  a question: `Flow.own` is reached): there a source is a `split` of a spliterator of a JDK's
  marks (`told`, a native answering its argument elsewhere), the pipeline's origin a
  `Flow.Marked` holding them and that spliterator, each stage says which it leaves, and
  `sorted()` of a `SORTED` stream and `distinct()` of a `DISTINCT` one hand on what they are
  given. Any other program is byte-identical; one asking pays 4.4 KB (default), 2.1 (`size`)
  of wasm (`marks/SzSplitAsked.java` of the k95 artefacts; kept in every stream program they
  were 0.4 to 2.5 KB: an `&=` of an `int` field is 221 B, `field/F1.java` there, the slot's
  unbox of both tiers, the box with its range test, `_int_new`). JDK 25's answers
  (`marks/Marks.java`, 44 sources by 43 stages and 35 streams of numbers: 3 of 1,927 lines
  differ, `chars`, `codePoints` and `lines`; `Chains.java`, 3,000 seeded chains walked: 50
  differ, all in what is reported once the first half of a `concat` is through, after a
  `limit(0)` or of a `builder` of one). Trap: a question is found by the class declaring it,
  so a subclass asks `Flow.marked()`, never `marked()` (the branch stays in every program).
- **A `Random`'s streams** draw an element when it is read. A `long` and a `double` between
  bounds are the documentation's draws; for an `int`, which no documentation states, the
  long's draws over `nextInt` gave a JDK 25's numbers on all 2,891 seeded ranges,
  `nextInt(width) + origin` on 2,414 (`Rand.java`); the bounded `next*` draw so too. Bounds
  too far apart for a `double` or a `float` are halved and the draw doubled (`Wide.java`:
  14,000 doubles and 10,000 floats a JDK's; scaling by each bound gave 7,417).
- **A concurrent map's collectors** are also `CONCURRENT` and `UNORDERED`, their arguments
  unchecked for `null` when made, as a JDK's (`Conmap.java`).

## java.net.http (2026-11-18, k03)

**Invariant: a request is the lowered program's own `rontolisp:fetch` call, so every
transport fetch has carries the client and none is new; the API is the JDK's, and the
host's future is never a value of the program.** No class of a package of our own was
needed: what a transport cannot give has no member (refused by name as any missing
member) or is refused where the request is sent (`deviations.md`, "The HTTP client").

- **Where it sits.** Java source (`rontolisp.internal.Http`). `start0` is lowered to
  `(%java-http-exchange (rontolisp:fetch url ..))` in a `handler-case` answering the error's
  `princ-to-string`, so the forms the seam hands on NAME fetch:
  `HostFetchLibrary.processForRunner` and `HttpLibrary` splice their transports,
  `WasmFetchCompiler.reject` refuses a plain Preview 1 `.wasm`, and a program reaching no
  member of the client holds no fetch. A failure comes back as text, thrown by
  `Http.failure`: `RAISED` did not grow.
- **The future travels in a vector.** Trap: a resumable function answers through an
  `await`, which flattens a future it is handed, so a bare one was awaited and the
  scheduler, settling only its own, ended a program with a `BodyPublisher` and a
  `sendAsync` with `every thread .. waits` (the component, `subset`).
- **`sendAsync` hands the rest to `CompletableFuture.supplyAsync`** (the client's
  `executor`, else the common pool, as a JDK 25), so it starts threads; requests are in
  flight at once on every transport (`/held` + `/release`).
- **The wait for a reply is a suspension.** Under a component the thread waits among the
  others ("The host's events give the turns under a component"), in a `--native` module too
  ("A reply waited for among the threads on --native" below); where the host answers a
  fetch when asked (a reactor's, a browser page's) it gives one turn, then waits in the host
  with no thread going on. Rejected: yielding while others can go on (a thread spinning on
  a flag the reply's dependent sets never lets the reply in). On one thread of a component it
  is a wait on the stack, bounded ("One thread of a component").
- **A deferred future where the state machines run**: in a Preview 1 module whose program
  starts threads, the runner's `%future-deferred` is a `TYPE_FUTURE` that `_future_poll`
  resolves ([async-await.md](async-await.md), "Preview-1 wasm-GC, a module naming .."), so
  threads and HTTP compile together for `--native`.
- **Redirects** are Java (`Client.redirected`): the policy measured for the Clojure client,
  asked again of JDK 25 (a PUT's 302 keeps its method and body).
- **`java.net.URI` is `eval/uri.lisp`** (`eval/UriLibrary`), shared with the Clojure client;
  a base with no scheme or authority resolves too (`a/b` + `c` is `a/c`). From a JDK 25's
  answers (76 references, 18 refusals): an opaque part (`Illegal character in opaque part`,
  `Expected scheme-specific part`), an address in brackets (not its syntax), an authority's
  host. **`toASCIIString`** (2026-12-07, 16 references measured: an `e` and a combining
  acute, U+212B, U+FF21, an escape in lower case, a host): the text itself where it is
  US-ASCII; else in NFC, each run of other characters the upper-case `%XX` of its UTF-8
  octets; a lone surrogate a `NullPointerException`. Spring's `HttpHeaders.setLocation`
  calls it, so a program setting a `Location` holds the normalization tables
  ([unicode-normalization.md](unicode-normalization.md), "What a program pays").
- **Measured against JDK 25** (the corpus's cases): the builders' refusals and their order,
  `hashCode`, `toString`, a blocking `send`'s exception holding the failure as its cause; a
  refused connection is a `ConnectException` by the transports'
  three texts (`java.net.ConnectException`, `:CONNECTION-REFUSED`, `cannot connect`).
- **`BodyHandlers.ofString()` reads three charsets off `Content-Type`** (UTF-8, ISO-8859-1,
  US-ASCII), else UTF-8: a lookup by a computed name would put the UTF-16 codec into every
  program reading a text ("java.io").
- **Time limits** are fetch's `:first-byte-timeout` and `:connect-timeout`
  ([fetch-http.md](fetch-http.md), "Timeouts"). **Only a program that gives a builder a time
  limit hands fetch the two options**: `Http.limit` makes the `TimedWire` the requests leave
  by, and a class a program never makes is in no dispatcher, so any other program's
  transports carry no timeout arm (a blocking GET's component: 470,546 -> 472,868 B; with a
  limit 489,891). The transports' texts (`request timed out`, `CONNECTION-TIMEOUT`, ..)
  become `HttpTimeoutException` / `HttpConnectTimeoutException` as JDK 25 answered on four
  legs (`Invalid duration: PT0S`; a redirect keeps its timeout). A program's own
  `HttpRequest` stating a `timeout()` is refused by name where no builder was given one; a
  `--host-fetch` reactor refuses a client's `connectTimeout` at the send.
- **Pinned by** `FetchSpecE2eTest#javaHttpClient` (`java-http-spec.yaml`: three programs
  under the JDK, the oracle, and on the interpreter, the JVM, `--native` and the component;
  `subset`, the client's refusals, has no JDK leg),
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the fetch form),
  `#theLibrarysSourceIsJavaAJdkCompiles`,
  `RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot` (the Preview 1
  refusal), `NativeFetchTest` (the deferred future), the `doc/*/java/index.md` example
  (`DocExamplesTest`).
- **A cookie handler is the client's own jar** (`Http.Jar`): a client given none sends the
  request's fields and keeps nothing (`Jar.NONE`); `cookieHandler(h)` makes a `HandledJar`,
  which a program giving no handler never makes, so no dispatcher of its holds the handler's
  calls. As JDK 25 answered (`java-http-spec.yaml` `client` and `async`): `get` before each
  request a send makes, redirects too, with the request's URI (its fragment kept) and fields;
  its `Cookie` values (any case) ahead of the request's own in ONE field joined by `"; "`, its
  `Cookie2` values a field each unless the request has its own, other names not sent; `put`
  with each reply's URI and fields, before the redirect is decided. What the handler throws
  is the cause of an `IOException` of its message from a blocking `send` and what the future
  of `sendAsync` fails with (`Http.Refusal`). Sizes (2026-11-27): a blocking GET's component
  452,660 -> 454,197 B, its JVM class 437,839 -> 442,725 (the three `Refusal` catches 672 /
  2,849 of it); with a `CookieManager` 519,081 / 529,120; a program reaching no client
  (`examples/java/shop`, 321,439 B) byte-identical.
- **`java.net`'s cookies** (`HttpCookie`, `CookieManager`, `InMemoryCookieStore`, the name a
  JDK 25's `getClass()` answered): every rule the Javadoc leaves open is a JDK 25 answer, the
  corpus case `cookies-are-read-kept-and-sent-as-a-jdk-does` (`java-spec.yaml`) asking it
  again. **Traps**: a header's version is guessed from its whole text (`expires=` 0, else
  `version=` or `max-age` 1, else a `set-cookie2:` prefix) and a `Version` attribute is only
  checked; `put` parses each value WITHOUT its field's name, so a `Set-Cookie2` value of two
  cookies is one of version 0; a version 0 cookie's domain is matched by the host ending in
  it (`a.example.com` reaches `xa.example.com`), a version 1 cookie's by `domainMatches`;
  `domainMatches` takes a dotless host as `host.local` for the suffix but not for a leading
  dot (`.foo.local` / `foo` false). **Not matched** (`deviations.md`): a JDK orders the
  cookies of one path length by its store's own structure (one `.example.com` cookie came
  second among the host's in one probe, third in another), ours by the order kept, domain matches first; its
  `getURIs` order; its log of a field `put` cannot read.
- **A body a publisher gives** (2026-12-22; `BodyPublishers.fromPublisher`, `Http.Published`,
  `Taker`): every `BodyPublisher` is a `Flow.Publisher<ByteBuffer>`, as the API has it. All of
  a published body is taken before the request leaves, as `ofInputStream`'s: the client asks
  for everything at once (`request(Long.MAX_VALUE)`) and waits for the end on a future. A JDK
  25 asks for one item at a time (two requests more than the items it is given) and sends
  each, in chunks where no length was given. **Why all at once**: Spring's
  `OutputStreamPublisher` writes on a thread of its own and parks it while nothing is asked
  for -- on one thread of a component a wait for the thread below, refused. JDK 25, probes
  (`PubProbe`, `Zero`, the corpus case their record): `(null)` a `NullPointerException`, a
  length under 1 `IllegalArgumentException: non-positive contentLength: N` ahead of the null;
  fewer or more octets than the length an `IOException`, `Too few bytes returned by the
  publisher (3/5)` / `Too many bytes in request body. Expected: 5, got: 7`, a JDK's behind the
  names of its connection and thread (`SocketTube(1) [main] `, not carried); `onError(t)` an
  `IOException` of `t`'s message holding it from `send` and `t` itself from `sendAsync`
  (`Refusal`, as a cookie handler's); a redirect that keeps the body subscribes again.
  **Framing is the transport's, not the body's**: every leg takes the body whole and states its
  length, a component too ([fetch-http.md](fetch-http.md), "The request on the wire"); JDK 25
  chunks `ofInputStream` and a publisher given no length. Not worth chunking there: a length is
  what every origin takes. A
  body of `BodyPublishers` subscribed to by the program (`Body.subscribe`, `Whole`): at the
  first request its octets as one item where it has any, then the end; a request for none
  `IllegalArgumentException: non-positive subscription request: N`; a stream's failure that
  error; nothing after `cancel`. **`Published` is a class under `Body`**, which lost its
  `final`: with a class beside it (`Sent`, both under it) a client that publishes nothing
  grew (`examples/java/http`'s `Client` component 545,079 -> 545,196, closed 271,477 ->
  271,527); under `Body` both are byte-identical. A `BodyPublisher` of a program's own class
  stays refused: taking any publisher would put the taker in every program that sends a body.
  Pinned: java-http-spec `async`, `a-body-a-publisher-gives` (a publisher giving in the
  thread asking and in one of its own), `subset` (the refusal).
- **Not made** (`.todo/k95`): bodies as they arrive, the `--host-fetch` reactor as a leg,
  `URI`'s constructors of several parts.

## com.sun.net.httpserver (2026-11-19, k04; the threads, the executor, filters and authenticators: k11)

**Invariant: a server is the lowered program's own `rontolisp::%http-serve-begin` call, so
every transport a served application has carries it and none is new; the API is the JDK's;
an exchange answers through Clack's delayed response, whole or through its streaming
writer, which the transport that can sends chunk by chunk -- on the socket legs through
the exchange's reply the delayed function is handed; a request is a task the server's
executor runs, and on one stack a thread of the program's own scheduler; an exchange
outlives its handler, answered by whichever thread ends it, and no thread waits for it once
its handler returned.**
No class of a package of our own was needed (`deviations.md`, "The HTTP server").

- **Where it sits.** Java source (`rontolisp.internal.HttpServing`); `com.sun.net.httpserver.`
  is a platform prefix (`JavaClasses.isPlatform`: a class of it the library lacks is refused
  by name). `open0` is lowered to a `handler-case` around
  `(%http-serve-begin (lambda (env) ..) port host)`, so the forms the seam hands on NAME the
  transport: `HttpServeLibrary` splices the target's leg, and under `--component` its
  directive makes a `wasi:http/handler` component (`.kb/clack.md`, "Transport selection").
  On a plain Preview 1 module `create` throws `an HttpServer needs a transport: compile with
  --component .. or with --native`.
- **The two-step serve** (`http-serve.lisp`), since `%http-serve` blocks or cannot be joined
  and a Java program goes on after `create`: `%http-serve-begin` binds at once,
  `%http-serve-run` answers once the server stopped (the join on the socket legs, **the
  serving loop itself on `--native`**, at once under a host). Where the host has threads,
  **the lowering appends `HttpServing.serve()` after `main`**: the thread the program started
  on parks until the last `stop` -- a park, so that the interpreter's `System.exit` on a
  request thread wakes it ("Threads") -- then joins the transport.
- **A program that makes no server serves nothing.** It serves -- monitors held,
  `HttpServing.serve()` after `main`, the scheduler's entry on one stack -- once a pass makes
  `HttpServing.Server` (`JavaLowering.serves`), never for another member of that file it
  reaches: `Headers.of`'s fields (`fixed`), `Request.with`, a filter's `adapted`, the output
  filter's `sent`. Measured 2026-12-05 against counting any member reached: a program
  printing `Headers.of("Allow", "GET")` was refused on Preview 1 (`%FUTURE-SETTLE requires
  an async program`: the scheduler's entry with no future in the program), and its `.class`
  carried the transport (`RontoHttpServer` and its seven nested classes, `RontoHttpClack`,
  `RontoClackEnv`, `RontoFuture`, `RontoConditionVariable`): 338,704 -> 243,538 B, the
  component 192,806 -> 168,907, Preview 1 166,842; the java-spec file-handler case 973,286
  -> 878,622 (`.class`), 700,863 -> 682,140 (component), Preview 1 672,645. A call on
  `HttpExchange` reads only the made classes' arms (`bodiesFound`): that case's IR held no
  function of `HttpServing.Exchange`. Byte-identical: the servers measured
  (`examples/java/http/Server.java`, the corpus's `server`, `files`, `peers`; on each target
  it compiles to, `--native` by its IR), threads alone, a Lisp program. Pinned by
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` and the java-spec
  file-handler case.
- **On one stack a request is a thread of the scheduler's.** Every program making the
  server is lowered resumable on wasm ("Sizes" below) and runs while a thread that is no
  daemon lives OR a server runs; where no thread can go on, the scheduler serves: on
  `--native` `%http-serve-step server limit`, waiting at most until the soonest time a thread
  waits for; on a component the host's events give the turns ("The host's events give the
  turns under a component"). **The instance's start ends where `main` returned or every
  thread waits.** So a `main` waiting for ever, a handler waiting for a thread and a
  handler's own `Thread.currentThread()` hold on both wasm targets (`/worker`, `/thread`).
- **A thread outlives the request that started it: `%task-swap`.** Trap: a frame is owned by
  the task current when it is made, and `_wake_list` defers a waiter of another task to that
  task's doorbell -- a task long ended (`every thread .. waits` at the third request). So
  `%java-http-request` runs with no current task ([async-await.md](async-await.md),
  "`%task-swap`"); under a component the swap is the pump's.
- **`wasmtime serve`** (49.0.0, 51.0.0): an instance answers up to 128 requests, 16 at once,
  and is dropped after 1 s idle (`--max-instance-reuse-count`,
  `--max-instance-concurrent-reuse-count`, `--idle-instance-timeout`), so a static field
  counts per instance; one with a thread of the program waiting is not idle
  ([servlet-httpserver.md](servlet-httpserver.md), "Sessions"). Standard output is the host's
  log (`stdout [n] :: ..`); no `Host` field and no peer: the local port is 80,
  `getRemoteAddress()` `0.0.0.0:0`.
- **An instance starts for a request, never before one** (measured k15, 2026-11-30, wasmtime
  51.0.0, `.todo/artefacts/k15-*/serve/Sleeper.java`): nothing of the program ran in the 3 s
  before the first request; `main` ran as it arrived, the request was answered at once (2.6 ms)
  and a thread `main` put to sleep woke at its time (301 ms; 2,501 ms for 2.5 s), the first
  request kept in hand until then (the start's timer armed again on it, "The host's events
  give the turns under a component"); JDK 25: 304 ms with no request. So the program is never
  asleep before a request: decided, nothing to make. An instance with no request in hand and
  no thread waiting for a time or a reply is dropped after 1 s: the host's.
- **A request before `start()` waits**, as a connection a JDK has not accepted yet.
  Rejected: binding at `start` (no `BindException` from `create`, and `getAddress()` of port
  0 would be 0 until then).
- **A request is a task; the thread the transport called on waits for nothing.** With no
  executor `Task.work()` runs under the server's `Turn` monitor (one at a time, as a JDK's
  `HTTP-Dispatcher` thread), else `executor.execute(task)` under it. The monitor is a class
  of its own because `JavaResumable.Lock.mayBe` takes two `new Object()` locks for one,
  making every `synchronized (LOCK)` an entry that may block; with no executor the task is
  called by its class, since `Runnable.run`'s dispatcher reaches every `Runnable` a program
  makes. On the host each request binds `%java-carrier` to its
  own carrier (else every request thread WAS the thread the program started on), `bind`
  makes the run time's tables shared (`%java-shared`), and a served program holds monitors.
  The transport's thread is `HTTP-Dispatcher`, with no `Thread` until asked for (rejected:
  an `instanceof` and two casts in `currentThread()`, a `ClassCastException` everywhere).
- **An exchange outlives its handler**, as a JDK's lives until its response ended, whoever
  ends it (`Later.java`: answered 300 ms after its handler returned, by another thread).
  `answer` hands the request over and returns; each transport answers an exchange whenever
  it ends: the socket legs through its REPLY (`RontoHttpServer.Reply`), written by the
  thread that writes it -- whole at its end, or a body in chunks as each is written;
  `--native` by an async frame resumed on the stack of whoever ends it, taking other requests
  meanwhile (2,000 asynchronous servlet requests in hand, where
  nesting the one stack trapped at 800: [servlet-httpserver.md](servlet-httpserver.md), "No
  thread a request in hand"); a component's request task waits for the response's end; a
  reactor's call runs the threads until the exchange ended, answering 500 one no thread of
  the call ends. Pinned by `FetchSpecE2eTest#javaHttpServer` (`/held` by `/release`,
  `/later`; `/silent`, `/short` unanswered on every leg as on a JDK), `JavaLoweringTest`
  (`Server.dispatch` a plain function on one stack).
- **`stop(delay)`**, as JDK 25 answered: `stop(3)` with a request in hand returns once it is
  answered; `stop(0)` cuts it; `stop(2)` by a handler takes 2 s (its own request is in hand);
  an exchange its handler left open is closed with nothing after the delay. Not matched
  (`deviations.md`): a JDK's `stop` waits its whole delay once a handler threw ("The socket
  legs' cut" below); here that request is out of hand. `stop` waits for
  no exchange in hand or the delay, then closes the transport's server: draining with none
  in hand ([http-server.md](http-server.md), "A draining stop"), else cutting.
- **Filters, authenticators, canned handlers** are Java source a program naming neither
  lowers none of. As JDK 25 answered the corpus's requests: the filters in order, then the
  authenticator, then the handler (a filter before it sees no principal); a chain run twice
  runs the handler again; `BasicAuthenticator`'s challenge (`WWW-Authenticate: Basic
  realm="..", charset="UTF-8"`), its credentials and the realms it refuses. Its base64
  decoder is RFC 4648's.
- **An exchange answers through Clack's delayed response** (the transports' side:
  `.kb/http-server.md`), whole or, after `sendResponseHeaders(code, 0)`, chunk by chunk
  through the responder's writer. The refusals' words are a JDK 25's (`headers already
  sent`, `response headers not sent yet`, `too many bytes to write to stream`, `insufficient
  bytes written to stream`, `stream closed`, `Stream is closed`); a context is the longest
  path the DECODED request path starts with.
- **Measured against JDK 25**; NOT matched (`deviations.md`): a handler that throws, an
  exchange closed with nothing answered and a body short of its length are a 500 (a JDK
  closes the connection); a write after a chunked close is `IOException: stream closed` (a
  JDK's own `StreamClosedException`). A handler returning with nothing answered leaves its
  exchange open, as a JDK does. Not copied: a stream taken BEFORE the head and written after
  it sends nothing, and a refused `sendResponseHeaders(200, -2)` breaks the chunked send
  after it.
- **A handler that throws after a chunked head.** JDK 25 sends the head and the chunks
  written, then closes with no last chunk; thrown before any head, it closes with nothing.
  A component unwinds the delayed function, which ends a body on its way short
  (`.kb/http-server.md`, "Clack's streaming writer"): `wasmtime serve` 51.0.0 closes with no
  last chunk -- nothing at all where the handler threw at once, the head and `4\r\nsent\r\n`
  where it waited 500 ms first -- and logs the report and `error: hyper::Error(User(Body),
  InternalError(None))`.
  The interpreter and the JVM send a body in chunks as it is written and close the
  connection as a JDK does ("The socket legs' cut" below). `--native` and a reactor keep the
  body, so the throwable is an application's failure there: a 500 `Internal Server Error`,
  `HTTP-HANDLER: handler failed: ..` on standard error; a Worker answers the same 500, the
  report on its log (l76; `.kb/http-server.md`, "A failure is the socket transports' 500").
  Pinned by `java-http-server-spec.yaml` `a-handler-that-throws-after-the-head`; a
  one-context server's component 430,336 -> 433,283 B.
- **The socket legs' cut** (k15, 2026-11-30). Measured (JDK 25.0.5.1, probes `Cut.java` and
  `Stop.java` of `.todo/artefacts/k15-*/cut/`, raw bytes off the socket): a body in chunks ends
  short -- the head and the chunks written, then the connection closed, no last chunk, nothing
  on standard error -- only where a HANDLER's thread throws, a `RuntimeException` or an
  `IOException` alike, and also where it threw while another thread wrote; once the body
  ended, a handler's throw changes nothing (keep-alive serves the next request). From another
  thread once the handler returned, `close()` and closing the body send the last chunk, and
  throwing, closing the request body or a filter's stream whose `close` keeps what it wraps
  leave the connection open: no public member cuts it. `stop(3)` returns at once with a
  handler still running whose exchange is closed, and waits 3 s for an exchange open, its
  handler running or returned. So on the socket legs the transport's thread that dispatched
  the exchange (a virtual thread of `RontoHttpServer`'s JDK server) is the one that cuts: it
  waits while `HttpServing` says a handler of the exchange runs on a thread of the executor's
  (`handling0` -> `%http-server-hold`, a count; with no executor the handler runs on that thread
  itself) and throws where the reply was cut (`%java-http-cut` -> `%http-server-finish reply
  t` after a streamed head); a server's stop releases the threads still waiting. Rejected:
  the thread waiting for the response's end (no Java change, but a thread a request in hand,
  which [servlet-httpserver.md](servlet-httpserver.md), "No thread a request in hand", took
  out). A write to a client gone is not reported to the program (as before: nothing was
  written before the end).
  **Trap, measured**: a JDK counts the exchange of a handler that threw -- after a head in
  chunks or before any -- as in hand until a stop's whole delay has passed (`Stop.java`:
  `stop(3)` 3,000 ms), so the drain the Java subset's `stop` asks for once it holds no request
  (`.kb/http-server.md`, "A draining stop") waited the 30 s grace after a cut, and a program
  ending on it ended 30 s late. Closing the exchange once its JDK task returned sends nothing
  more and releases it (`Closed.java`: `stop(3)` 0 ms, 50 of 50 runs with no last chunk), which
  `RontoHttpServer`'s executor does (`closeCut`).
  Sizes (bytes, before -> after): a server with an executor 454,361 -> 454,458 (Preview 1),
  557,226 -> 557,325 (component), 646,307 -> 646,404 (reactor), 8,530,384 -> 8,530,448
  (`--native`), 526,708 -> 526,849 (`.class`, `RontoHttpServer` travelling); with none 34 to
  138 B more. Byte-identical: a program reaching no server (threads alone, a Lisp program) on
  every target.
- **A handler that sends a request through the client** leaves its instance to the host
  under `wasmtime serve`, and its turn to the others in a `--native` module, whose `main`
  may ask its own server ("A reply waited for among the threads on --native").
- **What a request as a thread costs on wasm** (measured 2026-12-04, wasmtime 51.0.0,
  `-Drontolisp.java.resumable`, `-Drontolisp.wasm.debug-func-sizes`; in 2026-11 it was +57,403 B,
  +15%, of a one-context server's component, 17 KB of it eight resume bodies). Of a program
  whose handlers do not wait no function is resumable any more -- a one-context server 0 of
  197, `examples/java/http/Server.java` 0 of 338: the analysis that reads what a receiver may
  be took the resume bodies out ("What made functions resumable that cannot suspend", "What a
  receiver may be"). What is left in the one-context server's component (399,737 B): the
  scheduler 5,253 B, the monitors 3,547 B, and 6,167 B of resume bodies more than a Lisp
  `http-handler` component of the same `:raw-body` mode has (12,534 against 6,367) -- 14,967
  B, 3.7%, at most; the holder and its queue stay under any lowering, since an exchange
  outlives its handler. **Decided: a handler is not called plainly where no thread can wait.**
  It would take at most 3.7% out of the smallest server and nothing out of one whose handlers
  wait, for a second request path on each one-stack leg (a component, `--native`, a reactor,
  `--host-timer`).
- **Pinned by** `FetchSpecE2eTest#javaHttpServer` (`java-http-server-spec.yaml`, each program
  under the JDK and on the interpreter, the JVM, `--native` and `wasmtime serve`; `/stream`
  reads `seen` on the JDK, the interpreter, the JVM and the component, `unseen` where the
  body goes whole, `--native` and the reactor; `httpbin`
  is `examples/java/httpbin/src/main/java/httpbin/Httpbin.java`, its seven bodies the JDK's
  byte for byte; `servlet` runs on `servlet-httpserver/`; `guestbook` is
  `examples/java/guestbook/src/main/java/guestbook/Guestbook.java`,
  `.kb/servlet-httpserver.md`), `HttpHandlerTest#stoppableSeamServesJoinsAndStops`,
  `#directiveSupportsTheDelayedResponse`,
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the begin form,
  the scheduler's entry), `#theLibrarysSourceIsJavaAJdkCompiles`, the `doc/*/java/index.md`
  example, `examples/java/http/` (`ExamplesE2eTest`).
- **A server binds the address it is given; only an `InetSocketAddress` of a name is looked
  up, by the transport where it binds** ("java.net's names and addresses of sixteen
  octets"): `HttpServing.bind` hands the transport an address's numbers, as `Socket` and
  `ServerSocket` do. **Trap, measured** (2026-12-06): handed `getHostString()`, the name of
  `getLoopbackAddress()` (`localhost`) was looked up again, and where the hosts file gives
  `localhost` both addresses the runner's resolver answers `::1` first: `files` listened on
  `[::1]` and its 17 requests to 127.0.0.1 were refused on CI's three native legs, while
  every local run passed ([test-execution.md](test-execution.md), "A hosts file like CI's").
  JDK 25.0.5.1 binds 127.0.0.1 named `files.invalid` or `127.0.0.2` alike. Pinned by
  `java-http-server-spec.yaml` `files` (127.0.0.1 named `files.invalid`, a lookup of which
  fails on every host).
- **An unresolved address is refused, and `getAddress()` is the socket's own** (JDK 25.0.5.1,
  `.todo/artefacts/o00-*/`): `createUnresolved` (a name or numbers) and a name of no address
  are `SocketException: Unresolved address`, after `HttpServer already bound`, the server
  left unbound; `getAddress()` is a new address in numbers with no name (`/127.0.0.1:p` for
  `localhost`, numbers or a named address alike), every interface `/[0:0:0:0:0:0:0:0]:p` on
  a host with IPv6 (`/0.0.0.0:p` under `preferIPv4Stack`). `createUnresolved` is told from an
  address of a name by `InetSocketAddress`'s `lookup` flag: `HttpServing.ofName` is a native
  the lowering answers with the package-private static `InetSocketAddress.ofName` (a class
  of `rontolisp.internal` cannot reach a `java.net` member, and a JDK compiles the library).
  A name of no address is the transport's `... Unresolved address` (the JDK's words on the
  interpreter and the JVM, the runner's on `--native`), which `failure` maps. The address is
  the transport's octets, `%http-serve-address` (`%http-server-address`: the JDK server's;
  `rlhttp` `address`: the runner listener's `local_addr`), made an address by
  `getByAddress`, not by parsing text (that cost Server.java +22,589 B `.class`, +5,244
  Preview 1: the parsers); nil where the host owns the socket, which keeps the address given.
  `http-serve.lisp` defines it, and a `--native` module imports it, only for a program
  naming it (`HttpServeLibrary.ADDRESS_ASKED`, as `FIELDS_APART`): ungated, the unused import
  changed every Lisp `--native` server module. `--native` binds every interface as
  `0.0.0.0` (`deviations.md`). Pinned by `java-http-server-spec.yaml` `server` (the two
  refusals, every leg) and `files` (a name of no address, the address), the runner's
  `a_malformed_request_is_answered_400_and_an_occupied_port_or_a_name_of_no_address_is_refused`.
  Sizes (B, 2026-12-06): `examples/java/http/Server.java` `.class` 333,032 -> 340,972,
  Preview 1 353,698 -> 356,256, component 439,645 -> 442,237, reactor 526,510 -> 531,136,
  `--native` 7,687,760 -> 7,742,048 (`SocketException`, `getByAddress`, `Inet6Address`);
  `RontoHttpServer.class` +161 in every JVM server output; a program whose output carries the
  table of call shapes (`BuiltinCallArity`, the new row of `InternalCallShapes`) +32..36
  (`hello-clack.lisp` on every target), the cost of any new internal operator; `rlrun-net` rebuilt (same size, 3,462,568), so a network `--native` output
  differs in its runner; every other program (a Java program of no server, a Java socket
  program, Lisp, Clojure Ring) byte-identical on every target, its `--native` module too.
- **Trap: an interface's static method is no member of a class implementing it**
  (`Headers.of("Allow", "GET")` resolved to `Map.of`): `JavaLowering.methods` leaves it to
  its interface; `java-spec.yaml`
  `an-interface-has-defaults-static-and-private-methods-and-constants`.
- **A request's fields are the transport's own account of them, a field sent more than once
  a value for each time** (2026-12-04; JDK 25: `X-A: 1` and `x-a: 2` are `[1, 2]`, `X-B: a,
  b` one value). Clack's `:headers` joins them, so `fields0(env, responder)` lowers to
  `(%java-http-request-fields (%http-serve-fields env responder))`
  ([http-server.md](http-server.md), "A request's fields apart"): the reply's on the socket
  legs, the host's under `wasmtime serve` (51.0.0 hands a field sent twice as two entries, as
  `wasi:http`'s `copy-all` states), the runner's in a `--native` module. A reactor's host has
  joined them (the fetch standard's `Headers`): one value there (`deviations.md`).
  Rejected: a key of Clack's environment (the fields a second time for every request of
  every served program of every language, for one adapter); cutting the joined value at its
  commas (a `Date` holds one). Sizes (B, before -> after, `examples/java/http/Server.java`,
  which reads a field): `.class` 367,738 -> 367,232, component 465,006 -> 463,851, reactor
  555,261 -> 554,524 (the walk of the table and its lambda went), `--native` 7,929,384 ->
  7,945,840 over one runner. Byte-identical: a Java server that reads no field (its `.class`,
  component, reactor and `--native`), a Lisp `http-handler` and a Lisp `%http-serve` program
  (component, `.class`, reactor, Preview 1, `--native`), a Java program of no server; the
  travelling `RontoHttpClack`, `RontoHttpServer` and its `Reply` gained the fields (722 B
  beside every served `.class`). Pinned by
  `java-http-server-spec.yaml` `the-request-as-a-handler-reads-it-and-fields-both-ways` (the
  client sends `X-Probe` under two spellings, so on two lines, the second value with a comma:
  `[p1, p2, p3] 2 p1`; the reactor `1 p1, p2, p3`) and `serve.rs`'s
  `a_kept_alive_connection_carries_requests_and_their_bodies_both_framings`.
- **Not made**: `HttpsServer` (`.todo/050`). `--native` and a reactor send a body whole: the runner frames a response by its length
  ([http-server.md](http-server.md), "--native: the runner's server"), the envelope's body is
  one JSON string. **A second server stays refused by name** (decided k15): under `wasmtime
  serve` the host binds one address and calls one exported handler, so two servers of one
  component could not be told apart; the JVM's one handler slot (`.kb/clack.md`) could be
  lifted, the component's cannot.

### SimpleFileServer (2026-12-05, n78)

**Invariant: `SimpleFileServer` is Java source over `java.nio.file` and the server's public
API; every answer is a JDK 25's to a probe (`.todo/artefacts/n78-*/README.md`, k15's
`files/`), none is in the specification.** A program naming no member of it lowers none of it.

- **Resolution** (`Served.resolved`): the decoded path minus the context's, refused when it
  does not start with `/` under a context not ending in `/` (`/vf.txt` under `/v`); then
  `String.split("/")`'s names in turn from the root, each refused when not there, hidden, a
  link, unreadable, `.` or `..` -- so an empty name (a leading or doubled slash) checks the
  directory reached again, and a hidden or linked ROOT answers 404 under `/v` and at `/`
  but serves under `/` for `/f.txt`. An empty rest (`/v/`) resolves the root, checked after
  the attribute `request-path` is set. All of it a JDK's (Probe4); nothing simpler fits.
- **Methods**: GET, HEAD; POST, PUT, DELETE, OPTIONS, TRACE, PATCH, CONNECT 405 `Allow:
  HEAD, GET`; any other name (`get`) 501, no field. HEAD sets `Content-length` itself and
  sends `-1`; an empty file's GET is `sendResponseHeaders(200, 0)`, so in chunks.
- **The filter's fields are a JDK's exchange's** (`HttpServing.sent`): the program's, then
  `Date`, and `Content-length` of the length told, `Transfer-encoding: chunked`, or
  `Content-length: 0` for `-1` but 1xx, 204, 304 and HEAD -- read off the exchange, since
  ours puts neither in `getResponseHeaders()` (`deviations.md`). Rejected: the server adding
  them, a date formatted in every response of every served program. Not shown: HTTP/1.0's
  `Connection`.
- **Trap: a `Headers` is a `HashMap` of 32 slots** (`Order.java`): with 16 the filter's
  `Date` came after `Content-length`. It reaches `HashMap(int)`: `examples/java/http/Server.java`
  358,298 -> 358,890 B (`.class`), 448,410 -> 448,674 (component), 539,247 -> 539,510
  (reactor); `HttpServing.sent` alone left it byte-identical, as is a program of no server.
  The corpus's `files` program: 706,523 B `.class` (and a part of 61,945), 728,688 component,
  9,625,224 `--native` (`Server.java`: 7,749,480).
- **A program serves once it MAKES the server** (`HttpServing.Server`; "A program that
  makes no server serves nothing" above), so the filter and `Headers.of` beside a program's
  own exchange are a program with no thread on every leg.
- **No file system, no directory**: a component under `wasmtime serve` (the serve bridge's
  errno 76) and a reactor: the factories' `Path does not exist`. `wasmtime serve --dir`
  exists in 51.0.0; the bridge does not use it.
- **Types**: a `switch` of the 118 extensions JDK 25 typed of 48,490 asked (`Types.java`),
  the last extension lower-cased; anything else `application/octet-stream`.
- **Pinned by** java-spec `a-file-handler-answers-each-request-as-the-directory-has-it`
  (an exchange of the program's own, all five legs: every answer, the types, a listing's
  encoding of each character, `Headers`' order, the output filter's lines at each level,
  `Headers.of`'s fields as the exchange's request), `java-http-server-spec.yaml` `files`
  (served: interpreter, JVM, `--native`; the `VERBOSE` lines under a context) and `server`
  `the-lines-the-output-filter-wrote` (the filter around a program's handler on every leg).

### A server as a reactor: the program a host calls (2026-11-24, l95)

**Invariant: a Java server program compiled `--no-wasi` is the same lowered program on the
reactor leg of `%http-serve-begin`; its `main` runs once at `_initialize`, a request is one
call of the synthesized `handle-request`, and what cannot go on within that call ends the
INSTANCE by a trap.**

- **Nothing of the lowering is the reactor's**: `examples/java/http/Server.java`,
  `hello-servlet`, `hello-mvcfn` and the corpus's `httpbin`, `guestbook`, `mvcfn` and
  `servlet` answer through the generated glue as they stand.
- **The exit of a reactor is a trap, for a Java program alone.** Every Java program names
  `%host-exit` (what `main` left uncaught, `System.exit`, a refusal), which a reactor refuses
  at compile time; so `ExitLibrary.process` makes it `rontolisp::%trap` (`exit.lisp`'s
  `#+rontolisp-reactor` arm) where `JavaLibrary.runs(program)` and the program still reaches
  it after `LibraryDefunPruner`; any other reactor reaching a quit is refused. `%trap` is the
  bare `unreachable`: no `handler-case` takes it (a Java `catch (Throwable)` is one, and does
  take a Lisp `error`) and no cleanup runs, as none runs after a process's exit; the glue
  retires an instance whose call trapped and instantiates anew. Rejected: `%host-exit` in
  `java.lisp`'s reactor variant (both name gates refuse a definition that is no `%java-`
  name); a `%java-host-exit` wrapper the lowering calls (five pinned lowerings and every Java
  output's bytes change for one target).
- **No time passes within a call** (`.kb/wasm-export-no-wasi.md`: the clock is the cell the
  host writes). `JavaLibrary.Variant.REACTOR` (`Features.WASM_REACTOR`, before `COMPONENT`:
  `--component --no-wasi` is a reactor too) differs from the one-stack variant in
  `%java-sleep-until` alone, a refusal naming the wait: where no thread can go on and the
  soonest waits for a time, the instance ends. Rejected: `sleep`'s error out of the scheduler
  (the sleeping thread kept the server's `Turn` monitor: every request a 500 until the
  deadline). So `Thread.sleep`, a timed wait nothing ends and a request waiting for
  another's (`/held`) end the instance; a wait after the answer (`/stop`'s `stop(1)`) ends
  nothing ("An exchange outlives its handler" above). `--host-timer` lifts it: "A server's
  waits through its host" below.
- **An `:async t` import in a module with the state machines** settles to a fulfilled
  `TYPE_FUTURE` (`WasmImportCompiler.emitSettledFuture`): such a module polls `TYPE_FUTURE`
  alone, and a `TYPE_P1_FUTURE` passed `%future-force` unresolved. `octets-both-ways`
  crosses a body as octets.
- **What a Worker's host does to a response** (node 24, `wrangler dev` 4.167.0): a field set
  twice is one line joined with `, ` (`Set-Cookie` apart); a `TRACE` request cannot be made
  a `Request`; no peer and no port (`getRemoteAddress()` is `0.0.0.0:0`); on the envelope
  boundary a string body with no `Content-Type` gets `text/plain;charset=UTF-8`, on the
  streaming boundary none.
- **`java.net.http` is the glue's `defaultHost()` fetch under JSPI**: every
  handler is a lambda `main` registers (the transport's `answer` too), so `anyTakenAsValue`
  makes `handle-request` promising. **Measured sound** (node 24.22.3, 2026-11-25): a fetch in a handler, in
  two `Thread`s it joins and under a fixed pool, six requests at once: the whole wasm stack
  (scheduler, `%java-carrier`, ready lists) parks, the glue's queue admits one call, the
  answers and a shared `AtomicInteger` come out in order; a refused connection is the
  `IOException` the handler catches. Module bytes unchanged; only the glue differs. No other
  thread of the program runs while a fetch is suspended.
  A socket is refused by name (`.. add --host-sockets`) unless the build says so:
  "A reactor's sockets" below.
- **What a Worker offers a socket** (Cloudflare's docs, read 2026-11-25):
  `connect(address, {secureTransport: "off"|"on"|"starttls", allowHalfOpen})` of
  `cloudflare:sockets`, outbound TCP only, `readable`/`writable` Web Streams (writes take
  `Uint8Array`), `opened`/`closed` promises, `close()`, `startTls()` once (the old socket is
  then unusable). Not in global scope and not shared across requests; port 25, Cloudflare's
  ranges, `localhost` and private addresses refused; each open socket counts toward the
  simultaneous-connection limit. Postgres and MySQL through Hyperdrive: the binding's
  `connectionString` (or `host`/`port`/`user`/`password`/`database`), dialled over the same
  `connect()`; transaction-mode pooling (a `SET` lasts one transaction, no session advisory
  locks).
  `SecureRandom`: the server's 500, unless `--host-random`. `wasi:keyvalue` sessions: the
  WIT line is refused. Standard output and error are discarded unless `--host-output`
  (`.kb/wasm-export-no-wasi.md`; the two Workers say it), which shows what ended an instance
  before `handle-request failed: RuntimeError: unreachable`. A wait through the host:
  `--host-timer` (below).
- **`--component --no-wasi`** makes a zero-import reactor component exporting
  `handle-request: func(p0: string) -> string` (582,977 B for `Server.java`), with no clock.
- **Sizes** (`--no-wasi --optimize=size`, raw / `gzip -9`): `examples/java/http/Server.java`
  465,042 / 129,323; `hello-servlet` 801,347 / 198,289; `hello-mvcfn` 1,026,977 / 244,546.
  The first request takes 80 - 120 ms under node 24 (instantiation and `main`), then about
  1 ms; under `wrangler dev` 204 ms, then 5 - 11 ms.
- **The build's clock load-path line** is true (a start may wait for a time); the glue sets
  the clock before `_initialize`.
- **Pinned by** `FetchSpecE2eTest#javaHttpServer`'s `reactor` leg (every program of
  `java-http-server-spec.yaml` compiled `--no-wasi --emit-js-glue` with the host opt-ins,
  `--host-timer` too for a `hostTimer` program, served by node through the generated
  `worker()`; the spec's `reactor:` deviations; skipped: TRACE and the peer),
  `JavaLoweringTest` (the exit arm, the refusal for any other program, the variant naming no
  `sleep`), `HostGlueEmitterTest` (the two Workers' glue), `examples.yaml` (`wasm-reactor`
  legs). By hand under `wrangler dev`: `examples/cloudflare-workers/hello-servlet-one-source/`
  and `hello-mvcfn-one-source/`.
- **Where node has no JSPI the leg of a `hostTimer` or `fetches` program is skipped**
  (`Server.java`, the servlets; `async-handlers`), as a `keyvalue` one's: `--host-timer`'s
  waits suspend, and so does a fetch. `fetches` alone keeps the `closed` leg. Trap: `instantiate` wraps
  what `defaultHost()` marks `suspending` (`env.fetch`, `env.readResponseBody`) in
  `WebAssembly.Suspending` whether or not a call reaches it, and node 22.23.5 (V8 12.4, the
  `ubuntu-24.04-arm` runner) has none: a module importing them answers `500 internal error`
  to every request there (`TypeError: WebAssembly.Suspending is not a constructor`). node
  24.22.3 (V8 13.6) passes.

### A reactor's sockets: `--host-sockets` (2026-11-25, m44)

**Invariant: under `--host-sockets` (`Features.HOST_SOCKETS`,
`JavaLibrary.Variant.REACTOR_SOCKETS`, with `--host-timer` `HOST_TIMER_SOCKETS`) a reactor's
`Socket` is the `--native` shape over the other host: a connect and a read are where a
thread waits among the others (`%java-socket-ready`, `%java-socket-poll`), and where none
can go on the call waits in the host's `tcp.wait` (JSPI), for the soonest time a thread
waits for at most. Nothing of the lowering or of the Java socket classes is the
reactor's; the transport is [tcp-sockets.md](tcp-sockets.md), "A reactor's sockets".**

- **Why not the one-stack shape** (a read that parks the whole stack, as a fetch does): a
  reader thread and a writer thread of one socket would never both run, and a thread's
  deadline would be the stack's.
- **Where the scheduler waits**: `%java-thread-run`'s arm (`#+rontolisp-host-sockets`: with
  `%java-polling` set, the host's wait instead of the refused `%java-sleep-until` -- time
  passes in it, and the glue writes the clock again), and under `--host-timer`
  `%java-http-serve`'s, ahead of the idle: a call whose thread waits for a socket KEEPS the
  module (other requests queue; an idle would not be rung by a socket). So a thread waiting
  for a socket with no deadline holds back a request another thread of the call waits for.
- **A socket ends with its request** (the glue's `worker()`): one kept in a static field
  throws `SocketException: Socket closed: the request that opened it has ended` at its
  next use, a JDBC connection `SQLNonTransientConnectionException` (08006) with that
  cause; a pool has to be the host's (Hyperdrive). `main` cannot wait for a socket (the
  glue names `host.tcp.wait` before the trap) unless `--host-timer`, where the socket it
  made ends with the first request.
- **A `ServerSocket` and a bind** are a `BindException` with the provider's words; a
  failed connect a `ConnectException` with the host's (`Sockets.failure`: "cannot
  connect", a Worker's words for a refusal and for a name not found alike).
- **The settings path is `wasi:config`** ("WIT imports", "A program's settings"):
  `System.getenv` is null on a Worker, so `hello-jdbc`'s `Visits.java` reads `DATABASE_URL`
  through `Config` and its `index.js` adds the Hyperdrive connection string to the settings
  (`worker(module, { config })`). The price: `Visits.java` no longer builds `--native`
  (the WIT is refused there). Module 1,027,720 -> 1,025,774 B (the header read gone), glue
  38,755 -> 53,577 B (the canonical-ABI block), 2026-11-29.
- **Pinned by** `FetchSpecE2eTest#javaHttpServer`'s `peers` (a served program whose
  handlers connect to the test's `TcpLinePeer`: a line, octets, 300,000 octets to the
  end, a deadline and the read after it, two threads on one socket, a half-close, a
  connect limit against `@HELD@`, a kept socket and a listener, the last two the
  reactor's deviations) and `ClPostgresE2eTest`'s reactor test (both variants).

### A server's waits through its host: `--host-timer` (2026-11-25, m01)

**Invariant: under `--host-timer` (`Features.HOST_TIMER`, `JavaLibrary.Variant.HOST_TIMER`)
a reactor's wait is its host's: a wait for a time is `sleep`, the host's timer
(`env.sleep`, holding the module), and a request's call whose threads cannot go on IDLES in
the host (`env.idle(token, at)`), which calls the module for other requests meanwhile, until
`env.ring(token)` or `at`. Calls overlap only there, where the run time holds nothing of a
call's: no thread is mid-body, the scheduler re-reads its state on return, the call holds no
arena staging.** Without the flag every output is byte-identical (measured: `Server.java`,
`hello-servlet`, `dog-fetcher`, a Lisp `sleep` on Preview 1 and on `--no-wasi`).

- **What a thread answers of an exchange is done by the exchange's own call**
  (`%java-http-later`: a function queued in the exchange, the call rung if it idles): any
  thread may answer any exchange, a request's or another's, but only its call has the
  request's body and response at the host (the streaming boundary's imports carry no call
  id). The call runs what is queued between thread turns (`%java-http-serve`). Exchange:
  `#(ended failure responder writer nil queue token idle)`; slot 4 stays nil for the
  shared `%java-http-ended`.
- **One call keeps the time** (`%java-keeper`, `(deadline . exchange)`): an idling call waits
  with a deadline only where it is the soonest; others wait for their ring alone, so a timer
  wakes one call, not every one. A call that returns leaving threads ready, or a time no idle
  call keeps (`%java-hand-on`), rings an idling call to take them.
- **With none idling the program asks its host for a turn of its own**: `env.wake(at)` (0: at
  once), and the glue calls `__ronto_turn` at that time through the queue, a call like any
  other (`call`, the arena, `serially` with no state). The turn is `(%java-hand-on t)`: the
  threads take their turns until none can go on, then hand on again (ring, or wake for the
  soonest time). The start hands on too where `main` leaves the server serving
  (`%java-http-turn`'s reactor lambda). So the threads go on after the last answer: the corpus's
  `servlet` and `server` logs are the JDK's, but for the port. The glue arms one turn, the
  soonest asked for; `lisp.turning` settles once none is armed, and `worker()` hands it to the
  request's `ctx.waitUntil` (a Worker is kept for it only as long as the platform allows).
  - **Who declares it**: `eval/HostTimerLibrary`, after the pruner, where the program names
    `%host-wake` (only the server's hand-on does): the `env.wake` directive, a bridge
    `(defun %host-turn () (%java-hand-on t))` and its `rontolisp:wasm-export` as
    `__ronto_turn` -- an export, not a backend hook, for the ordinary wrapper (re-entry
    guard, promising). `WasmExportCompiler.checkNames` lets that one `__ronto_` name through;
    the backend keeps it out of the glue's entry points (`Surface.turn`). A turn defined in
    `java.lisp` would be pruned: nothing the program reaches names it.
  - A thread waiting for a socket with no deadline is not a turn's to wait for: it goes on
    in the next call, as before.
- **An exchange nothing answers stays open**, as a JDK's (`/short`, `/silent`: no response
  where the reactor answered 500 without the flag), until a stop that does not drain cuts
  it: `close0` is `%http-serve-stop`, which calls the `%http-serve-cutter` the timer variant
  sets (`%java-http-cut-in-hand`: every call in hand ends, `500` and the host's report
  `the server stopped with the exchange in hand`). Cut, `Server.java`'s `/short` and
  `/silent` leave no call in hand: `main` goes on after the stop in a turn of the program's
  own (below).
- **Rejected: `--reentrant`.** It overlaps calls wherever one parks, a fetch inside a thread's
  body included: another call's scheduler would run while that thread is mid-body
  (`%java-carrier` taken over, its monitors entered by threads whose entry the analysis made
  non-suspending: `%java-unforeseen`). Refused beside `--host-timer`.
- **The module side**: the imports are `rontolisp:wasm-import` directives
  (`eval/HostTimerLibrary`, spliced after the pruner where what is left names `sleep` or the
  run time's `%host-idle`/`%host-ring`: before it, `java.lisp`'s idle gave every Java program
  `env.idle`), so ordinals, types and the shake are
  the ordinary ones; `sleep` lowers to `%host-sleep` (ms, a float) where the directive is
  (`WasmExprCompiler`); the idle wrapper lowers the re-entry guard around its host call and
  raises it after (`WasmImportCompiler`, keyed on `compiler/HostTimer`'s names); every export
  is promising, a sleep reaching one being lowered only after the walk that asks.
- **The glue** (`HostGlueEmitter`, `Surface.timer`): `instantiate` is async and enters
  `_initialize` through `promising` under the queue (main may sleep before `start()`); the
  queue is a lock an idling call hands on and re-takes; `serially(work, state)` gives the call
  its state, `lisp.context` whenever it runs (the worker's request body and chunks); the
  arena is popped to where the first call in hand found it (an idling call holds none of it;
  popping to one's own mark left the gap of an earlier call's return); a trap retires the
  instance (`discard`), and a call idling in it wakes to a refusal.
- **Measured** (2026-11-25, node 24.22.3): `/app/later/timeout` 200 `timed out` in 116 ms;
  `/held` asked 200 ms before `/release` answered in 218 ms, either order of the servlet pair
  answers; a Lisp `(sleep 0.12)` reads 121 ms on the module's clock. Sizes (`--no-wasi`, the
  corpus's flags; raw / `gzip -9`): `Server.java` 955,440 / 251,935 -> 961,277 / 253,414;
  the servlets 1,942,421 -> 1,948,771; `hello-servlet` (`--optimize=size`, no wait at all)
  763,973 / 195,585 -> 768,070 / 197,172, its glue 10,697 -> 15,555 B. A program of no
  server imports `env.sleep` alone. The turn (2026-11-26, the examples' `Server.java`, the
  corpus's flags, default `--optimize`): 564,753 / 161,321 -> 565,123 / 161,552, glue 22,938 ->
  25,281 B; a Java program of no server under the flag and every module without it
  byte-identical.
- **Pinned by** the corpus's reactor leg (`hostTimer: true` on `server` and `servlet`: `/held`,
  `/app/later/held`, `/app/later/timeout`, `/short`, `/silent`, and the logs, read once whole:
  `servlet`'s the JDK's, `server`'s but for the port),
  `JavaLoweringTest` (the variant names `sleep`, `%host-idle`, `%host-ring`, `%host-wake`),
  `WasmImportCompilerTest.aSuspendingImportGuardsEveryExportAgainstReentry` (the idle's guard),
  `WasmHostGlueE2eTest.aSleepUnderHostTimerWaitsInTheHostsTimerAtTheTopLevelAndInACall`,
  `RontoLispCliTest` (the refusals).

## java.net.Socket and ServerSocket (2026-11-21, k98)

**Invariant: a socket is the program's own TCP socket (`rontolisp:tcp-*`,
[tcp-sockets.md](tcp-sockets.md)) on every target that has one; `Socket`, `ServerSocket`,
their streams and `javax.net`'s factories are Java source answering what a JDK 25 answers,
each refusal its exception and words; a connect, an accept and a read are where a thread
waits, so on one stack the program's other threads go on meanwhile.** Theme: JDBC for
PostgreSQL (`.todo/l01`); what pgjdbc 42.7.14 calls decided the scope. Written from the API
documentation and JDK 25's answers to probes.

- **`SocketsLibrary` triggers on a `RONTOLISP::%JAVA-SOCKET-` name too**: the classes are
  Java source over `rontolisp.internal.Sockets`' natives, `%java-socket-*` of `java.lisp`,
  which is spliced after `SocketsLibrary.process`, too late for the textual trigger on its tcp
  calls; `WaitForLibrary` asks `SocketsLibrary.references` (a component's read deadline races
  a `wait-for` timer).
- **A read is one host read**: `%java-socket-read` is `rontolisp::%tcp-read-some` with a wait,
  `InputStream.read`'s "at least one, then what has come" ([tcp-sockets.md](tcp-sockets.md),
  "What has come, in one read"); `available()` the same with no wait, into the stream's 8 KiB
  buffer, which a one-byte `read()` fills too. A stream that read the end answers -1 again
  once closed, as a JDK's (`Ended.java`). Measured 2026-11-24 (`measure/Bulk.java`, ms: a MiB
  through an 8 KiB array / 2,000 round trips of 100 bytes): JDK 5-6 / 42-44, `--native` 42 /
  59, component 47 / 172, JVM 233 / 139, interpreter 2,155 / 1,019; a host call a byte was
  524 / 214, 1,099 / 564, 2,149 / 818, 5,261 / 1,950.
- **A write goes out before it returns**, as a JDK's: every socket target buffers a socket's
  writes until a wait ([tcp-sockets.md](tcp-sockets.md), "Per-backend mechanics"), which two
  threads -- one reading, one writing and then waiting on something else -- would never see
  sent. Each `write` is one send, the segments a JDK's are.
- **A socket is made before its connect**, then connected in place within its time limit
  ([tcp-sockets.md](tcp-sockets.md), "A socket made before its connect"), for pgjdbc's
  `localSocketAddress` and `connectTimeout`: `tcp-connect` has only the OS's limit, some two
  minutes on Linux for a dropped SYN. JDK 25 answered: a failed bind leaves the socket open
  and unbound; every bind failure, a listen's too, is a `BindException` with the host's words;
  a socket bound to every interface answers `0.0.0.0/0.0.0.0` until its connect gives it the
  route's address; a connect past its limit closes the socket, a bound one keeping its port; a
  close from another thread ends a connect, an interrupt does not end a platform thread's.
  A half-close is the host's (the output's after what is buffered), the rest answered from two
  flags as JDK 25 answers it (a write after the output's end is `SocketException: Broken
  pipe`, the host's word on Linux, not asked of the host); an accept's deadline is
  `tcp-set-timeout` of the listener ([tcp-sockets.md](tcp-sockets.md), "Read deadlines"), one
  set before the bind given to the host at the bind.
- **What the JDK answered, kept**: the states and the refusals in their order and words (an
  unresolved address closes the socket, as a failed connect does; another kind of address
  leaves it open). Not matched: a JDK's `getSendBufferSize` is the host's (8,192 fresh,
  1,313,280 connected on Linux); here 8,192 and 65,536 until set.
- **The words of a failure** are the JDK's after the operator's on the interpreter and the JVM
  (`tcp-connect: cannot connect to H:P: Connection refused`); `--native`'s are musl's
  (`Address in use`), which `Sockets.failure` maps to a JDK's class and words; a component's,
  the host's error code (`*sock-last-error*`) in the operating system's words. A name not
  found is an `UnknownHostException` of the host everywhere. A name is looked up where the
  socket connects or listens ("java.net's names and addresses of sixteen octets"); one
  `createUnresolved` made is refused there, as a JDK's is.
- **A thread's wait for a socket keeps its time limit** (a "general" suspension of
  `JavaResumable`). A component awaits the host's future in a frame of its own; on one thread
  of a component the thread waits for it on its own stack ("One thread of a component"). On
  `--native` the runner blocks the module on every call, so the thread parks until the runner
  says its socket has something (`%java-socket-ready`); where no thread can go on, the
  scheduler waits in the runner (`poll(2)` after the writes are sent:
  [tcp-sockets.md](tcp-sockets.md), "--native: the runner's sockets") until the soonest time a
  thread waits for. **A connect waits among the threads too**: begun with no wait, polled for
  writability, then ended. Beside a server of `com.sun.net.httpserver` it is ONE wait for a
  socket or the next request (the runner's server rings a bell polled beside the sockets, a
  socket first): two waits taking turns cost a served handler 10 ms each reply of its database
  ([jdbc-postgresql.md](jdbc-postgresql.md), "In a served program", whose measurement pins the
  scheduler's half); swapping their order was rejected unmeasured: it moves the same wait onto
  a request that arrives meanwhile. No timed spec case: a wall-clock bound (40 round trips
  under 5 ms each) failed at load 64 and 15, measuring the box's load. Preview 1 has no socket:
  its first tcp call is `SocketException: a socket needs the host's network ..`.
- **Sizes** (class / Preview 1 / component / `--native`, bytes): threads and no socket cost 13
  B of Preview 1 (`%java-thread-due`'s polling test), a component nothing. **A string
  conversion of an object of a class the lowering cannot tell keeps every reachable class's
  `toString` and the number printing**: one refusal's text joining an `InetSocketAddress` made
  a blocking client (`measure/Bulk.java`) 248,290 / 179,385 / 319,088 / 4,660,248 against
  175,426 / 112,559 / 265,935 / 4,397,328.
- **A count of milliseconds handed the runner is capped at 2^30 - 1** (some twelve days):
  `setSoTimeout(Integer.MAX_VALUE)` reached an `:s32` import ([wasm-import.md](wasm-import.md))
  and trapped `--native`; pinned by the spec's `the longest` line.
- **Pinned by** `FetchSpecE2eTest#javaSockets` (`java-socket-spec.yaml`: the JDK's outputs on
  the four legs, the component with `-S inherit-network=y`, a plain Preview 1 module's
  refusal; `@HELD@`, a loopback listener whose queue is full, which a connect waits on --
  Linux drops a SYN that finds the queue full, so no peer is needed; two threads noting what
  they saw in one array, the JVM's general array widened from two threads:
  [adjustable-arrays.md](adjustable-arrays.md), "Where another thread can run the program's
  Lisp"), the runner's `tcp::tests::a_wait_answers_the_first_socket_that_has_something` (the
  bell, no clock), `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles`, the
  `doc/*/java/index.md` example (`DocExamplesTest`).
- **The options**:
  every getter answers the field the setter kept, and `TCP_NODELAY`, `SO_KEEPALIVE`,
  `SO_LINGER`, `SO_OOBINLINE`, `IP_TOS` and urgent data reach the host through ONE primitive,
  `rontolisp::%tcp-option` ([tcp-sockets.md](tcp-sockets.md)), only once the socket is
  connected: set before, they are given after the connect (`given()`). Reading the host back
  was not built: it would need a get path on four backends, and the host's answers differ by
  OS (the buffer sizes: a JDK's fresh socket answered 4096 for a set 4096 and 2304 for 0).
  Kept only: the buffer sizes, `SO_REUSEADDR`, `SO_REUSEPORT`, a listener's `IP_TOS`; an
  accepted socket takes its listener's `SO_REUSEADDR` (a JDK's answered `true`) and receive
  size. `IP_TOS` keeps `tc & 0xfc` (JDK 25 on Linux: 3 -> 0, 255 -> 252). `supportedOptions`
  holds the eight (Socket) and four (ServerSocket) standard options; a JDK's adds
  `jdk.net.ExtendedSocketOptions`' five. No `IP_MULTICAST_IF` (no `NetworkInterface`).
  A component keeps nodelay, linger, OOB inline and TOS, and refuses urgent data: so the
  spec's `urgent` program (urgent data apart and inline, linger 0's reset) skips that leg.
  **The supported set is a holder class's and the check is by identity**: a `Set.of` in
  `Socket`'s static fields made every socket program call `hashCode` on options of a class
  the lowering cannot tell, which doubled `measure/Bulk.java` (class 173,542 -> 341,830).
  Measured 2026-11-25, Bulk (no option set) class / Preview 1 / component: 173,542 / 112,487 /
  264,039 -> 178,624 / 114,320 / 267,180 (`given()`, the native, `_tcpOption`); a program
  without sockets byte-identical; a Lisp tcp component +162 B (`%tcp-option` spliced).
- **Not made**: TLS sockets (`javax.net.ssl`, pgjdbc's `sslmode`: `.todo/l15`).

## java.net's names and addresses of sixteen octets (2026-12-05, n79)

**Invariant: an `InetAddress` is four octets (`Inet4Address`) or sixteen (`Inet6Address`),
read from numbers by Java source that answers what a JDK 25 answers; a name is asked of the
target's own resolver through three internal primitives every provider defines --
`rontolisp::%host-lookup` (a name's addresses as octet vectors, four-octet ones first, or the
host's words of why there are none), `%host-name-of` (an address's name or nil) and
`%host-local` (the host's name and its addresses, or why none).** Evidence:
`.todo/artefacts/n79-*/` (probes and outputs, JDK 25.0.5.1, wasmtime 51.0.0) and k15's
`addresses/`.

- **Which texts are numbers** (`InetAddress.literal`; probes `Literals`, `Gate`, `Digits`,
  `Posix`, `Rest`): a text in brackets must be sixteen octets; a text whose first character is
  a hexadecimal digit or `:` is tried as four octets (one to four decimal numbers, fifteen
  characters at most), then, holding a `:`, as sixteen (RFC 4291 section 2.2; a group any
  number of digits up to 0xffff, a dotted tail four octets); any other text is a name, but
  one C's `inet_aton` reads (`Inet4Address.ofPosixLiteral`'s forms) is refused with the text
  alone before any lookup. A scope is digits that fit an int, else `no such interface X`: no
  interface is looked up (a JDK's `%lo` answers `no scope_id found`).
- **`localhost`, any case, is the loopback address where the resolver does not know it**, as a
  JDK answers (a hosts file holding `localhost`: `getByName("LocalHost")` was
  `localhost/127.0.0.1`): a component without lookup permission, Preview 1 and a reactor too.
- **Four octets first**: a JDK's `getAllByName` partitions the resolver's answer, each family
  in its order (the hosts-file probe); every provider answers that order.
- **The hash code of sixteen octets**: each octet as a byte shifted left by 24, 16, 8 or 0 by
  its place in its group of four, summed in an int, the scope not counted (k15 `Hashes.out`).
- **An `InetSocketAddress` of a name stays unresolved until a socket uses it** (decided). A
  JDK resolves it when it is made, but then every program building one from a string would
  reach the lookup, and a served component reaching it imports
  `wasi:sockets/ip-name-lookup`, which `wasmtime serve` 51.0.0 links only under `-S cli=y`
  (measured: `instance export resolve-addresses has the wrong type`). For the same reason a
  served component that opens no socket is spliced the resolver of none (`SocketsLibrary`,
  `UNSERVED_NAMES`), and a command component that opens none the resolver alone: the
  ip-name-lookup directive and the three defuns, no `tcp-socket` import.
- **A component's resolver**: wasmtime 51.0.0 answers `resolve-addresses` only under
  `-S allow-ip-name-lookup=y` (without it `permanent-resolver-failure`, a literal's too),
  parses literals itself (`[::1]`, `1.2.3` as `1.2.0.3`), refuses a scope (`invalid-argument`)
  and keeps `::ffff:1.2.3.4` sixteen octets. An error code is put in glibc's words
  (`name-unresolvable` and `invalid-argument` are `Name or service not known`). No reverse
  lookup and no host name: `%host-name-of` is nil, `%host-local` a text.
- **The runner's resolver** (`tcp.rs` `lookup`, `name_of`, `host_name`; the `rltcp` imports
  `lookup`, `nameOf`, `hostName`): musl's `getaddrinfo`, `getnameinfo` (`NI_NAMEREQD`) and
  `gethostname`. musl's words for EAI_NONAME (`Name does not resolve`) and EAI_AGAIN (`Try
  again`) become glibc's. musl reads `0x7f.1` as 127.0.0.1 (a connect reached it), one reason
  the library refuses those texts itself.
- **Trap: a JDK caches a name of no address for 10 s**, and `getByName` of it then says the
  name alone (`Twice.java`): `RontoNames` asks `getByName` before `getAllByName` so the
  reason survives the first ask, and the corpus looks up a fresh `.invalid` name per run (the
  interpreter and JVM legs share one JDK).
- **Trap: the program-wide scans read a provider before the tree shaker prunes it**: the
  resolver's defuns spliced into every socket program changed a `--native` Lisp tcp module
  (+191 B of data: `POSITION: `, `%class-PARSE-ERROR`) though their functions were pruned. So
  they are spliced only where a program names the resolver (`withoutResolver`).
- **`getLocalHost`**: a JDK 25's `UnknownHostException` for a host name of no address starts
  with an object's identity (`jdk.internal.util.Exceptions$NonSocketInfo@...`); the runner's
  says `name: why`. A component, a reactor and Preview 1 are told no name: an
  `UnknownHostException` (decided against a loopback address under a name the host lacks).
- **Sizes** (bytes, 2026-12-05, against the tree before; `--native` over the same runner): a
  program naming no address, Lisp or Java, byte-identical on every target; a Lisp tcp
  program's `.class`, Preview 1 and `--native` module identical, its component +6,362
  (218,390 -> 224,752: `sockets.lisp`'s sixteen-octet parser, a char-code walk of 4,833 B,
  where one over `search` and `parse-integer` cost +14,697); a Java socket program making its
  address of a string (`new Socket("127.0.0.1", p)`) +9,720 Preview 1 (121,973 -> 131,693),
  +16,355 component, +20,484 `.class`, +50,248 `--native`: the two parsers and the text of
  sixteen octets; `rlrun-net` +16,384 (3,446,184 -> 3,462,568), in every network `--native`
  output. `Integer.toHexString` in `Inet6Address.getHostAddress` cost a socket program the
  radix printer (+18,098 B of Preview 1): the digits are written out instead.
- **Not made**: a scope by an interface's name and the members of a `NetworkInterface`;
  `isReachable`; a dual-stack wildcard listener on `--native` (the runner binds `0.0.0.0`; a
  component cannot: wasi:sockets' IPv6 sockets are v6-only). usocket's `get-host-by-name`
  is over the resolver too ([tcp-sockets.md](tcp-sockets.md), "The usocket shim").
- **Pinned by** `java-spec.yaml` `an-address-of-sixteen-octets-is-read-and-written-as-numbers`
  (the JDK, the interpreter, the JVM, Preview 1, a component without lookup permission),
  `java-socket-spec.yaml` `sockets-on-the-loopback-of-sixteen-octets` (four legs) and `names`
  (forward, reverse and the local host on the JDK, the interpreter, the JVM and `--native`),
  `WasmLispCompilerIntegrationTest#componentTcpConnectRefusedOrUnresolvedReturnsNil` and
  `#componentTcpWithoutNetworkFlagsReturnsNil` (the component's resolver with and without
  permission), `StdinLibraryTest#theThreeDispatchSplicesDefineTheSameNamesAndShapes`,
  `WasmLispCompilerTest#socketBuiltinsInPreview1ModeAreCallTimeErrors`, the runner's
  `tcp::tests::the_resolver_answers_names_addresses_and_the_hosts_own_name`.

## java.security and javax.crypto (2026-11-21, k99; 2026-11-24, l18; providers and a DRBG's parameters: 2026-11-25, l72)

**Invariant: a digest is the function of its message RFC 1321 (MD5), RFC 1319 (MD2), FIPS
180-4 (SHA-1 and the six of SHA-2) and FIPS 202 (SHA3-224 .. SHA3-512, SHAKE128 and SHAKE256
cut to 32 and 64 bytes) state, an HMAC RFC 2104's and a PBKDF2 key RFC 8018's, computed by
the library's Java source on every compiled target and by the interpreter's kernels
(`eval/DigestKernels`) where the interpreter runs; a name written as a constant makes its
algorithm's class and no other; a SecureRandom's every bit is the host's entropy.** Theme:
JDBC for PostgreSQL, its `md5` and SCRAM-SHA-256 logins (pgjdbc 42.7.14's `com.ongres.scram`
asks a digest, an HMAC and a PBKDF2 factory of SHA-1 .. SHA-512, dropping a mechanism whose
names throw). Written from the standards and JDK 25's answers to probes.

- **A name is looked up in the front end's one table** (`JavaIntrinsics.DIGEST_NAMES`,
  `MAC_NAMES`, `FACTORY_NAMES`, the providers' entries too: `Hashing.names`): every name and
  alias a JDK's providers answer through the public `Provider` API, OIDs with and without
  `OID.`, in a JDK's spelling, the standard name first, matched whatever the case. A constant
  name is its algorithm's class where it is written, so a program naming SHA-256 holds no
  other digest; a constant a JDK has and this library does not (HmacPBE*, PBEWith*, SslMac*,
  DES, DESede, the PBE factories) is refused by name; one no JDK has is the
  `NoSuchAlgorithmException` it would throw; a computed name is looked up where the program
  runs (`Hashing.digestNumber`) and makes every digest's class.
- **Java source or a native: measured** 2026-11-21 (`measure/Login.java`, a SCRAM-SHA-256
  login's client side): a JDK 4-17 ms, 72-81 the first; the library's Java compiled, the JVM
  29-72 ms (261 the first), Preview 1 64-81, a component 63-78, `--native` 55-77; interpreted,
  4.0-5.0 s at load 7, 11.8-15.3 s at load 90, 0.3-0.55 s of it outside the compressions
  (`HiBare.java`). **Decided: the digests are Java source, and the interpreter answers their
  blocks and a whole PBKDF2 with kernels of its own** (`eval/JavaDigestNative` over
  `DigestKernels`, written from the standards; elsewhere `%java-digest-blocks` /
  `%java-digest-derive` answer nil): 7-16 ms a login, 79 ms the first (cl-postgres' ironclad
  147-211 ms on a component, 4.1-4.3 s on a fresh JVM class: [asdf.md](asdf.md),
  "cl-postgres"). A kernel per compression alone would leave the interpreter the half-second of
  rounds. MD2's block and Keccak-f are kernels too.
- **Shapes the numbers chose** (4 MiB through each digest, `measure/Bulk.java`). SHA-1's
  eighty steps are one loop choosing the function and the constant by the step's range: four
  loops of twenty left the five registers dual locals read boxed
  ([wasm-unboxed-locals.md](wasm-unboxed-locals.md)), 350 against 150-194 ms on Preview 1.
  k99's: MD5's rounds four steps at a time, each rotation a constant (wasm 306 -> 125 ms);
  SHA-512's block a static method of its own (the JVM 405 -> 225-240 ms), where SHA-1's and
  SHA-256's measured better in their caller's loop; SHA-512's 64-bit constants 32-bit halves
  in packed arrays (a `long[]` literal cost some 170 B of wasm an element). SHA-512's and
  SHA-1's big-endian load a statement a byte, `v = (v << 8) | (data[j + i] & 0xff)`: one
  expression is a fused method past C2's `FreqInlineSize`, a call a word
  ([jvm-int-fusion.md](jvm-int-fusion.md), "What C2 still leaves"); a loop over the bytes ran
  slower on Graal. Measured 2026-11-28 (Xeon E5-2697A v4, Oracle GraalVM 25.0.5.1, 4 MiB in
  64 KiB pieces, median of rounds 6-11, alternated launches at load 3-6, ms): SHA-512 alone C2
  40-47 -> 32-33, a digest reused for 20,000 63/64-byte messages 52-61 -> 45.5-52.5; in the five
  digests' JVM C2 SHA-512 43.5-50 -> 34-39, SHA-1 79-86 -> 73.5-80; Graal, Preview 1 and a
  component within noise; MD5's, SHA-256's and SHA-3's loads so written within noise on both
  JITs, left as they were. Classes: SHA-512's program 145,020 -> 145,623 B (107,066 -> 107,111
  on Preview 1), the five digests' 308,267 -> 310,033; a program naming neither digest
  byte-identical. MD2, RFC 1319's
  byte-at-a-time table walk, is not worked (3,261-3,301 ms on Preview 1, a JDK's 452-462).
- **On the JVM** SHA-512 alone in a program steadies at 86-126 ms, at 231-239 after four
  other digests, whose profiles the shared helpers (`_ivAref1`, `_aref1`, the fused methods
  shared by shape) carry. Hoisting SHA-3's 59 round temporaries out of its loop changed
  nothing (389 ms); a declared local read mostly raw is one `long` slot, a tree over such slots
  computed in place (l73, [jvm-int-fusion.md](jvm-int-fusion.md), "Exact locals"): SHA3-256
  62-112 ms on Graal, 85-203 on C2. Their arrays read and stored raw: SHA-512 Graal 120-132 ->
  91-106 ms, C2 335-504 -> 138-161 ([jvm-int-fusion.md](jvm-int-fusion.md), "Declared arrays").
  A fused method's fallback a method of its own: SHA-512 C2 137-138 -> 93-110, Graal 90-93 ->
  83-85, and on C2 MD5, SHA-1 and SHA-256 a fifth faster ("The fallback is a method of its
  own"; SHA-512 bails once a digest over a message of whole 8-byte words, at its padding word).
- **Sizes** (Preview 1 / component / JVM class, bytes): a program naming no digest is
  byte-identical: l72 left `NoDigest`, `RandomOnly`, `Constant`, `Computed`, `Login` and
  `RandomText` so in all three forms, `examples/java/shop` on wasm (324,175 / 335,139; its JVM
  class differs between two builds of one jar, 438,350 / 438,354). `getInstance("SHA-256")`
  45,731 / 47,413 / 83,001; a computed name 126,825 / 130,746 / 263,767;
  `Security.getAlgorithms` 262,474 / 266,751 / 341,554 (every provider's entries); a DRBG made,
  drawn and printed with parameters 142,767 / 147,326 / 181,328. **A constant table is data**:
  an initializer of integral constants is a quoted list of what the packed array stores (a
  negative element as its bits), which `PureBuiltinFolder` folds to a packed literal and wasm
  bakes into data ([array-literals.md](array-literals.md)): 4 B an `int`, where
  `:initial-contents (list ..)` cost some 25 B of `%initialization` an element, 9.4 KB over the
  four classes of a computed name.
- **What the JDK answered, kept**: the texts and the refusals in their order and words
  (`Length must be at least N for SHA-256digests`: the standard name, no space); a derived
  key's password the UTF-8 of its UTF-16 units (a surrogate with no partner `?`, whatever the
  strings' own model does). A factory's first refusal that is no checked exception, whichever
  of its three members meets it (`Shared`), is the cause of that member's words (`Could not
  generate secret key`, `Could not get key spec`, `Could not translate key`), any later one as
  it comes -- a JDK's provider failover (`Cleared3.java`), not where `getInstance` named the
  provider. **A `Mac` chooses its provider late** (`MacFresh`, `MacBroken`): any member but
  `getAlgorithm` chooses it, as does an `init` of a key whose format is exactly `RAW`; an
  `init` of another key, or one the HMAC refuses, before any choice leaves the Mac none: `No
  installed provider supports this key: <class name or (null)>` for a later `init`,
  `ProviderException: Could not construct MacSpi instance` for any other member.
- **Providers (l72,
  `probes/Prov`, `Attrs`, `Algs`).** `Security` answers the twelve a JDK installs, each an
  `InstalledProvider`, version `25` and the JDK's description words. Decided: a provider holds
  the subset's services as a JDK's legacy entries (`<type>.<algorithm>`,
  `Alg.Alias.<type>.<alias>` and the attributes a JDK gives), SUN the digests and
  `SecureRandom`s, SunJCE the Macs and factories, the other ten none; `getService` and
  `getServices` are read off the entries (the type as written, the algorithm or an alias
  whatever its case), so a provider of the program's own works the same way. A service's class
  is the subset's (`rontolisp.internal.Sha256`, `java.security.SecureRandom`,
  `javax.crypto.Mac`), not copied. `getInstance` follows the subset's tables, never the
  entries (a JDK honours a `put` or `clear` on SUN: `Prov.out`'s last lines). A provider of the
  program's own: no service is `no such algorithm: A for provider P`, a service is the JDK's
  `class configured for T (provider: P) cannot be found.` with the `ClassNotFoundException` of
  its class -- the subset makes no class from a name. **The entries are put when a member of
  the table first reads or writes it** (`Provider.entered`): a `Properties` with one `put` is
  96,708 B of Preview 1 where one that puts nothing is 48,462, so `getProvider().getName()`
  measured 136,772 / 140,873 / 157,173 put when made and 59,183 / 63,196 / 93,563 put late.
  The late `Mac` answers `getProvider` by choosing, a Mac of no provider `ProviderException`;
  a digest of the program's own answers null.
- **A DRBG's parameters (l72; `probes/Drbg`, `Drbg2`, `Case`, l18's `Reseed`).** A DRBG made
  with an `Instantiation` is `SecureRandom$Drbg` (a field in `SecureRandom` itself grew a
  `SecureRandom` alone by 17 / 94 / 90 B): strength -1 is 128, else the least of 112, 128, 192,
  256 no less than asked, past 256 `strength too big: N`; `PR_AND_RESEED` resists prediction,
  `NONE` and `RESEED_ONLY` are both `reseed_only` (as a JDK's default configuration has it). A
  draw or a reseed is held to them: `strength too high: N`, `pr not available`, `unknown params
  type:class X` (a draw; no space) / `unknown params type: class X` (a reseed); a generator but
  DRBG `UnsupportedOperationException`, after `params cannot be null` and a draw's null array
  (`NullPointerException`). Every bit is the host's; the personalization string is kept for
  `getParameters` (a new `Instantiation` each time), the additional input adds nothing.
  `getInstance` of parameters a generator does not take is `Error constructing implementation
  (algorithm: <standard name>, provider: SUN, class: java.security.SecureRandom)` -- the
  subset's class where a JDK names its own, decided not copied -- caused by `Unsupported
  params: class X` (SHA1PRNG too, whose JDK cause is a `NoSuchMethodException`). The class is
  written `"class " + getClass().getName()`: an object's class is no interface, and `+
  getClass()` reached `Class.toString`, 138,720 against 70,856 B for a DRBG made with
  parameters (`measure/D1.java`).
- **Not matched** (`doc/*/java/deviations.md`, "Digests and keys"): the classes of digests
  and derived keys (`rontolisp.internal.Sha256` where a JDK's is
  `MessageDigest$Delegate$CloneableDelegate`); `SecretKeySpec.hashCode` and a derived key's; a
  seeded SHA1PRNG never repeats a draw (every bit is the host's); a `NullPointerException`'s
  helpful message; the providers' differences above.
- **Pinned by** java-spec `a-digest-is-the-standards-function-of-its-message`,
  `a-mac-is-an-hmac-of-a-digest-under-a-secret-key` and
  `a-key-is-derived-by-pbkdf2-and-a-secure-random-draws-the-hosts-entropy` (the vectors of RFC
  1321, FIPS 180, RFC 2202, RFC 4231, RFC 6070, RFC 7914 and RFC 7677's exchange, then a JDK's
  lines, the providers' and a DRBG's among them; on all four);
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (a constant name
  holds one digest, a computed one all),
  `#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition` (`SslMacMD5`),
  `#theLoweringTable` (the constant table's `'(1 4294967294)`),
  `#theLibrarysSourceIsJavaAJdkCompiles` (the throws clauses); `IroncladNativeTest` (the
  kernels against the JDK's across the padding, MD2's and every rate's boundaries, keys longer
  than a block).
- **Not made**: `Security.addProvider` and the security properties, `Service.newInstance` and
  the engine classes but `MessageDigestSpi` (a provider of the program's own making a service
  of its class needs a class made from a name).

## java.util.Base64 (2026-11-22, l17)

**Invariant: an encoder writes RFC 4648's alphabet (section 4, or section 5's URL and
filename safe one) and RFC 2045's lines; a decoder answers what a JDK's answers for every
input -- the bytes, or the same refusal in the same words.** Theme: JDBC for PostgreSQL (the
SCRAM salt and proof, XA's MIME decoder). Java source; the singletons are static fields of
the nested `Encoder` and `Decoder`, so a program that only decodes makes no encoder.

- **How it was learned**: probes, then
  `compare.sh` (`Compare.java`, the library's file renamed `probe.B64` beside a JDK 25's: every
  text of `A g = - _ + / CR LF é` up to 7 characters under each decoder, `é あ` and a
  surrogate pair through `decode(String)`, random and corrupted texts, random bytes under every
  encoder): 75,464,477 comparisons, no difference. A mutant is caught; checking the harness so
  stays part of using it (reflection failing alike on both sides compared nothing).
- **What the answers showed** (the rules of `Base64.java`):
  - **The size a decoder asks of an array**, before reading (`Output byte array is too small
    for decoding all input bytes`, whatever the text holds): the basic and URL decoders take
    the padding from the last two characters, or count a partial group as padding, `3 * ceil(n
    / 4) - pads`, and refuse a text of one character (`Input byte[] should at least have 2
    bytes for base64 bytes`) first; a MIME decoder counts its alphabet's characters before the
    first `=` and asks nothing of a text shorter than two.
  - **Reading**: a character outside the alphabet is `Illegal base64 character <hex>` of the
    SIGNED byte (`-17` for `é` read as ISO 8859-1, `3f` past it); a MIME decoder skips it. `=`
    after no character of a quantum, or after two not followed at once by a second `=`, is
    `Input byte array has wrong 4-byte ending unit`; after one it ends the reading, and one
    character of a quantum left at the end is `Last unit does not have enough valid bits`; the
    bits a partial quantum leaves over are not checked (`Zh==` is `f`). After the padding
    nothing may follow (`Input byte array has incorrect ending byte at N`, N the character's
    position, one past it for MIME, which skips anything outside its alphabet there).
  - **The decoder's stream** reads no further than a read needs (`Under.java`) and stops at the
    padding; its refusals are `IOException`s in words of their own (`Illegal base64 character
    0x<hex>` of the unsigned byte, `Illegal base64 ending sequence:<24, 18 or 12>`); a refused
    read loses its bytes and the quantum under way, the stream reading on after the refused
    character.
  - **Encoding**: a MIME line length is rounded down to a multiple of four (below four, the
    basic encoder); the caller's separator array is kept, later changes changing the lines.
- **Sizes**: a program naming no Base64 is byte-identical (a JVM class carries its output
  path: compare at the same one); a decoder costs some 11 KB of wasm over what any program
  that can throw carries.
- **Pinned by** java-spec `base64-is-the-rfcs-alphabets-and-a-jdks-refusals` (RFC 4648 section
  10's vectors, then a JDK's lines for every encoder, 33 texts under each decoder, both
  streams); the harness is the artefact, not a test.

## java.net.URLEncoder and URLDecoder (2026-11-22, l11)

**Invariant: `encode` is the form HTML's forms send (`application/x-www-form-urlencoded`) of
the charset's bytes, `decode` its reading, and each refusal is a JDK's in its words.** Theme:
the Java shiori (`examples/java/shiori`): its links, flash cookie and `HX-Target`. Java
source over a charset's `getBytes` and `new String`, a run of escaped characters made bytes at
once.

- **Learned from a JDK's answers** (probes, then a harness, not kept, of 49,759,194
  comparisons: every text up to five characters over 16 -- `+ % ~ / é あ` and both halves of a
  surrogate pair among them -- and up to six over 12 for decoding, 600,000 random texts, five
  charsets; a mutant is caught). `%` with fewer than two characters after it is `URLDecoder:
  Incomplete trailing escape (%) pattern`; the first of the two that is no hexadecimal digit
  `URLDecoder: Illegal hex characters in escape (%) pattern - not a hexadecimal digit: "x" =
  120` (`%+1` and `%-1` too: JDK 25 reads no sign); an unknown or illegal charset name is
  `UnsupportedEncodingException` of the name, an empty one `URLDecoder: empty string enc
  parameter` for `decode` (which looks for the charset before it reads the text) and the
  empty name for `encode`; a null charset or name a `NullPointerException` (`charset`,
  `Charset`, `charsetName`).
- **Not copied: a JDK 25 leaves a lone high surrogate out** when it is the 7th, 14th, 21st ..
  character of a run it encodes together (`~~~~~~` and one is `%7E` six times, nothing for it;
  elsewhere `%3F`): the 300 comparisons that differ are all that. Here it is the charset's
  replacement wherever it stands, so the corpus case holds none.
- **Pinned by** java-spec `a-form-s-text-is-encoded-and-decoded-as-html-sends-it` (UTF-8,
  ISO-8859-1 and US-ASCII, each decoder's replacements, the refusals in order).

## Numbers (2026-11-17, j72)

- **`long` is `(%mask-signed-field 64 x)`**, as the Clojure front end's unchecked verbs
  (`.kb/clojure-frontend.md`): both compilers fuse it with the operation under it into one
  wrapping `ladd`/`lmul`, `i64.add`/`i64.mul` (`.kb/jvm-int-fusion.md`,
  `.kb/wasm-int-fusion.md`), where a mask at 64 bits needs the bignum `2^63`, which declines
  fusion. **Every integral wrap is `(%mask-signed-field w x)`** (`JavaForms.wrap`), not the
  mask `(- (logand (+ x 2^31) 2^32-1) 2^31)`: two shifts where the mask is three operations
  over five-byte constants, on the interpreter one call where it is three (2,000,000 steps of
  `h = 31 * h + i % 7`: 2.5 -> 2.0-2.2 s), and over a lone leaf both compilers fuse it. A mask
  in a `let` or behind a test loses 4x (the j68 artefact README).
- **What the types prove reaches the backends as declarations.** A variable of an integral
  type is declared of its Common Lisp type where it is bound (`JavaForms.integerType`; a
  `char` `(integer 0 1114111)`, a string's elements being code points: `(unsigned-byte 16)`
  trapped on the first one past U+FFFF), several declarators a `let` each, since a `let*` gives
  its inner `let` every declaration. An operand whose form does not say its range -- a call, a
  field, a conditional -- is asserted with `the`, an `int` quotient as `(integer -2^31
  2^31)`: `MIN_VALUE / -1` is the one value past the type, which the wrap takes back. On
  wasm-GC that is a site with no fallback and a variable kept raw where it is read mostly raw
  (`.kb/declarations-type-checks.md`, "Declared integer ranges"); on the JVM a fused leaf cast
  with no fallback where nothing else bails (`Zone.class` 271,493 -> 260,065 B), and a local
  read mostly raw one `long` slot, a tree over such locals computed where it stands (l73:
  `.kb/jvm-int-fusion.md`, "Exact locals"); the interpreter reads none. A Common Lisp caller
  handing a method a value out of a parameter's range is a false declaration (on wasm a trap,
  on the JVM an error for a non-integer alone; `doc/*/java/index.md`). Measured 2026-11-20
  (wasm): ten `x = x + b;` over `int` parameters 2,098 -> 298 B, YAVI `Booking.java` 1,204,473
  -> 1,129,086; under the mask, kept raw by use 1,133,686 against every declared local raw
  1,136,369, none 1,143,837 or every declared parameter raw 1,143,772.
- **A `double` or `float` variable is declared `double-float` / `single-float`** where it is
  bound, a parameter, a local, a lambda's or a loop's (`JavaForms.variableType`); every value
  the lowering stores in one is a float of that set (an integral source is `float`ed, a
  `float` result `%single-float`, an unassigned local `0.0`). Only variables: a call or a
  field read of a floating type takes no `the`. Several declarators are a `let` each as for an
  `int`, which the wasm f64 locals need (a `let*`'s declaration lands on its last binding, so
  the first stayed boxed: 96-121 ms against 39-46 for mandelbrot below). The backends' raw
  paths: `.kb/wasm-unboxed-locals.md` "Declared floats", `.kb/jvm-double-arithmetic.md`.
  Measured 2026-12-03 (load 11-20, alternating), `bench-report/programs/mandelbrot.lisp` as a
  Java `escapes(double, double, int)`: wasm 861-941 -> 45-46 ms (the Lisp program 30-36),
  component 891-932 -> 45-49, JVM 182-218 -> 91-105; the module 21,339 -> 15,819 B. Of the
  Java examples (wasm default, size, off, component, `--no-wasi`, `.class`), the 15 reaching
  no floating variable compile byte-identical; the 8 whose libraries have one (YAVI, Spring,
  servlets) shrink 46-1,383 B (YAVI `Member.java` 722,452 -> 721,662 B).
  Pin: `JavaLoweringTest#theLoweringTable` (`Circle.<init>(double)`, `Rect.area()`).
- **An array the types prove is declared of its vector or nil**: `(or null (simple-array E
  (*)))` (`JavaForms.arrayType`, E the element type a read answers), the other forms (a field,
  a call, a row of an array of arrays) asserted with `the` of the same; `.length` and the
  enhanced `for` take `(the (simple-array E (*)) (or a (%java-npe)))`. A null array's access
  evaluates its index (and a store its value) before the backends' check raises what
  `%java-exception-of` makes `NullPointerException` (`.kb/declarations-type-checks.md`,
  "Declaration-driven array emission"). The interpreter reads no array declaration; the wasm
  kinds and a general array's integer elements do (`.kb/wasm-int-fusion.md`, "Ranges, and sites
  with nothing to bail on"), and the JVM's fused reads and stores take the pinned arm
  (`.kb/jvm-int-fusion.md`, "Declared arrays"). Measured on wasm: a
  `long[1000]` summed 10^5 times 93.8 -> 1.44 s, 2,000,000 zone offsets 4.83 -> 2.59 s. **The
  premise (the dispatch's bytes) held only where nothing had pinned the array**: the type-test
  fold had already cut each undeclared site to the general arm, `make-array` inits made arrays
  general, and a general array's `length` at the speed levels is a 57 B arm where the call is
  3.
- **A quotient is an `i64.div_s` on wasm** for declared or asserted operands of `a / b` and
  `Math.floorDiv`, `MIN_VALUE / -1` wrapped by the mask (`.kb/wasm-int-fusion.md`, "Quotients
  of two integers"; the zone reader 12,765 -> 10,951 B); the JVM's `_iquo` is a `LDIV`.
- **`new T[n]` is a rank-1 `make-array` on wasm**, its size asserted `(the (integer 0
  2147483647) (%java-array-length n))` for the dimension parse (`.kb/array-literals.md`, "What
  a wasm `make-array` site costs"); a store takes a raw index into an array of any type:
  `SieveLoop` 8.9 -> 1.8 s (the JVM 2.9 s), the sieve bound not by memory but by the store's
  boxed index; 10^8 stores into a `String[1000]` 0.58 -> 0.41 s.
- **`new T[n][m]` is lowered at its site**, its lengths checked into variables declared
  `(integer 0 2147483647)` and each level but the last a `while` filling a vector
  (`JavaLowering.newArray`), not a call per row: 10^6 `new int[4][4]` 0.59 -> 0.29 s on wasm
  (by hand 0.27), the module 27,611 -> 18,313 B. Rare where measured: none in YAVI 0.18.0, one
  in the examples, none in the library.
- **`float` is the double of its value**, each result `(%single-float (op a b))`: rounding the
  binary64 result gives the binary32 one for `+ - * /` (the double holds every bit the
  rounding reads). **`%` of doubles** is `%java-double-rem`: the host's `rem`
  is the exact fmod on four backends (measured), but signals for a zero divisor and gives
  `0.0` for `-4.0 % 2`.
- **An array of a primitive type has the element type that holds its values**: `int[]`
  `(unsigned-byte 32)`, `byte[]` `(unsigned-byte 8)`, `short[]` and `char[]` `(unsigned-byte
  16)`, `float[]` `single-float`, `double[]` `double-float`, `boolean[]` `bit`; `long[]` and an
  array of references `T`. A store masks to the width, a read takes the low bits back signed.
  A packed `int[]` runs the JVM's `_iv` arms of `%aset`: `SieveLoop` 0.98 -> 0.48 s (wasm 0.37
  -> 0.27). `toCharArray` gives UTF-16 units; `new String(char[])` reads a surrogate pair as
  its character. An index outside it is `ArrayIndexOutOfBoundsException` with the language's
  message, read off the backends' `type-error` of `(integer 0 (length))`; a `catch` of
  `IndexOutOfBoundsException` or of the class itself takes Lisp errors.
- **The virtual call keeps the `cond`.** On `SieveTree` (2^18 leaves, 20 walks), JVM / wasm:
  the `cond` over the structure predicates 0.28 / 0.41 s, a generic function with three methods
  0.27 / 0.45, a per-class vector of functions in a slot 0.32 / 0.84.
- **`Math.fma`** is the exact `a * b + c` (`integer-decode-float`) rounded once, `scalb` the
  same with the exponent moved (clamped to +-2200: past it an infinity or a zero);
  `floatToRawIntBits` and `doubleToRawLongBits` are the plain bits: the value model has one
  NaN (`deviations.md`).

## The class of an array (2026-11-17, j81)

**Invariant: an array's vector tells the class of an array of `int`, `byte`, `char`, `float`,
`double`, `boolean` and `Object`; the class of any other -- of `long`, of `short`, of
references -- is what the run time recorded where its static type was widened, in a program
that can ask it; the store into an array is not checked.**

- **Recorded** (`JavaLowering.widened`) also where a DECLARED parameter erases otherwise
  (`List<long[]>.add`); the first record wins (the array met its exact type first).
  `Array.newInstance` records the class asked ("java.lang.reflect.Array and java.lang.invoke").
- **The gate** (`JavaClasses.arrayTypes`): a cast or `instanceof` reading a record, or
  `getClass()` on a type that can hold an untold array. Before it nothing records, so a program
  that never asks pays nothing and a `String[]` read as an `Object` prints as `Object[]`
  (`deviations.md`); a session always records. Not `toString()`: every program printing an
  object would record, and keep, every array it widens. `Arrays.deepToString` (Java over
  `instanceof`) arms it.
- **Measured** (2026-11-17, Lisp prototypes; JVM / wasm): the store check +9.5 / +31 ns a store,
  its gate never narrow (`Arrays.sort(String[])` passes an `S[]` as an `Object[]`, after which
  any store through an `Object[]` may be into an `S[]`): not made. A record 0.6 / 2.8 us, kept
  for the program's life (no backend has a weak table, wasm-GC no weak reference). A header slot
  of a displaced view 8x / 2.6x slower; one in the backends' own array header
  (`.kb/array-literals.md`) is the alternative left, unmeasured.
- **A record is one object a content** (`arrayRecordsMade`, `arrayLevelsMade`): every quote of
  it is one constant ([quoted-data.md](quoted-data.md)), where each `widened` built its own
  list. Measured 2026-12-10 (wasm raw / gzip -9): spring-di -10,461 / -3,479 (477 quotes of 68
  records), hello-mvcfn-spring's Worker -9,289 / -2,559, the rest-controller Worker with the
  JDK methods' records ("Reflection over the JDK's classes") 5,426,037 / 1,589,090 ->
  5,416,526 / 1,585,787, the shiori -116 / -87, the guestbook
  -102 / -120, reflection -66 / -66, YAVI's member -62 / -70, booking -58 / -80, logging -42 /
  -41, mvcfn and mustache -31, hello-mvcfn -23, plain -16, jdbc -6; programs with no record
  byte-identical. **Rejected (measured the same day): records of one superclass ending in one
  shared list** (`[LE;`, its interfaces, then the superclass's record): a node two literals
  reach becomes a unit read through an array ([quoted-data.md](quoted-data.md), "A node two
  literals reach"), which cost more than the conses it saved -- spring-di +1,501 / +256, the
  shiori +361 / +584, the smaller programs +120..+335.
- **A cast is no inference context** (JLS 15.16): `(String[]) Arrays.copyOf(objects, n)` infers
  `T` from the arguments alone (`needsTarget`).

## A class as a value (2026-11-20, k30)

**Invariant: a class read as a value is ONE object a type -- `java.lang.Class`, Java source
of the library --, made before anything of the program runs (on a target of one stack, of a
program making 64 or more, where it is first asked for) and holding what the program asks
of one; a class compared with a class, or asked its name, is still its name and makes no
object.**

- **Made once, before the program** (`library/java/lang/Class.java`) on the JVM and the
  interpreter: made at its first read, two host threads could make two, and identity is what
  `==` and a map read. It holds only what the program reaches of `Class`
  (`JavaClasses.reached`); a session holds all of it and keeps an earlier buffer's object.
- **Made where first asked for, on a target of one stack** (2026-12-02,
  `JavaLowering.lazyObjects`, `JavaClassRecords`, `Class.made`; `OBJECTS_LAZY` 64): the
  forms making each object (some 80 B of wasm, a global, the simple and canonical names
  literals of their own) are a record a place of one text (some 10 B: a head of three
  base-64 digits, the places named, a simple name of the name's last characters or the
  component's and "[]", a canonical name of a member class's rule), the names a vector
  (made of one text where they are many, below), the tests of an instance vectors by slices
  of 256, read by `(%class-object place)`, which
  every read of an object's variable becomes (`objectsAsked`); `(eq x X%class)` is
  `(%class-is x place)`, which makes none (`%class-annotation%placed` -15.8 KB of wasm for
  its 300 comparisons). With no lock: nothing making one waits, so no other body runs
  meanwhile. The tag table answers places (`%java-places-by-tag`), the
  JDK's members' types are made where the first is read (`%jdk-types`). A `setf` of a
  vector's element compiles its value once for each kind of vector it may be: a slice is a
  `let`'s value (one element `setf` of 256 lambdas made 4 funcIds each, the ladders
  +65 KB). Measured on `examples/java/spring-di` (Preview 1 / component / `--native`,
  B): 6,897,783 -> 6,725,449, 6,852,132 -> 6,681,103, 37,487,504 -> 36,637,120; the
  start-up without wasmtime's cache 1.576 -> 1.550 s and 1.569 -> 1.530 s, with it and
  `--native` the same (median of 11, in turn); the shiori -52 KB, mustache -12 KB, mvcfn
  -12 KB, hello-mvcfn -10 KB, every JVM leg and every other leg of the Java examples
  byte-identical. A run reaches 194 of the 2,072 objects (279 with the classes above, the
  interfaces and the components they name; 724 once a member of the JDK is reflected).
  **Not on the JVM, measured**: the same objects there cost the jar's start-up +20-30 ms
  (0.713 -> 0.743 s; under C1 alone -5 to +17 ms, interpreted +77 ms). A JDK reads a record
  interpreted, some 15 us an object (each character a few run-time helpers, each `int` op
  one; a `(Class<?>)` or `(Object[])` cast `%java-array-is`), against 0.3 us for a form
  making one (JFR, 1 ms: 3 samples in 5 runs under `Class.new` for 2,072), and the helpers
  it makes hot ask C2 for themselves ("The class objects made from a text before `main`").
  The jar was 3,917,157 -> 3,739,785 B. Again with a character read for its code unboxed
  and tables apart from the code (2026-12-02, `jvm-method-size-limits.md`): +12 ms (0.717 ->
  0.729 s, median of 25 in turn), 3,837,535 -> 3,703,424 B; and a JVM making them where
  first asked would need a lock (two host threads, one object). Pinned by
  `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms` (the lowering
  for one stack); java-spec's corpus and standalone cases pass on both wasm legs with
  `OBJECTS_LAZY` 1, every program of a class object made so.
- **The names of 512 or more such objects are one text** (2026-12-09,
  `JavaClassRecords.namesText`, `%java-class-names`; `NAMES_TEXT`): the packages once, each
  with its dot; a block of each name's package number; each name's rest; pieces between
  spaces, which one `%string-split` cuts where the program starts (`%java-spaced` where the
  backend has none: the interpreter's start-up image) into the vector of names. A literal
  each was some 10 B of wasm beside its quoted text. Below 512 they are one vector of
  literals: the reader's code (some 5 KB with the split's) cost mustache's 222 names +1.5 KB,
  mvcfn's 190 +2.2 KB. Rejected, measured in node (median of six, in turn): the rest after
  its count of characters (no search) +3.8 KB of gzip on the Worker; a loop of `char` over
  the text, the first request +40 ms of CPU on one thread and +130 ms with V8's own threads;
  the split leaves both as they were. Measured (raw / gzip -9, B): the Spring Worker
  5,414,547 / 1,556,128 -> 5,319,809 / 1,534,754; `examples/java/spring-di` Preview 1
  4,067,292 / 1,437,595 -> 4,046,355 / 1,424,907, component 4,073,864 -> 4,052,536; the
  shiori 2,359,839 / 766,412 -> 2,352,999 / 760,710 (component -17,337); mustache -643,
  mvcfn -674, hello-mvcfn -323 (one vector for the slices); every other Java example and
  Worker, and every JVM leg, byte-identical. Pinned by
  `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms` (670 names)
  and java-spec's corpus, whose wasm legs read the text.
- **`getClass()`** (`classOfFunction`) of a `StringBuffer` is the `StringBuilder`'s (its
  representation); `getName()` of a lambda's is a run-time error (a lambda is a function, which
  names no class).
- **`getClass().getName()` and `getSimpleName()` read the object where `getClass()` is read
  as an `Object`** (2026-12-01, `INSTANCE_CLASS`): that makes the object of every class an
  object can be of, so `%class-name` and `%simple-name` read its two slots off
  `Object%class-of%instance`, the arms the three share, where each was an arm a class too (a
  literal name each). Measured (Preview 1 / component / JVM classes, B):
  `examples/java/spring-di` -153,418 / -153,366 / -69,630, the shiori -33,303 / -33,761 /
  -35,363, mvcfn -9,611, hello-mvcfn -8,364, mustache -6,444; the other 91 legs of the Java
  examples byte-identical. Pinned by
  `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (`L13`'s `Shown`).
- **That object is found by the tag of the object's structure** (2026-12-01,
  `CLASSES_BY_TAG`; `%java-classes-by-tag`, `%java-class-of-tag`): where an object can be of
  64 classes or more (`TEXT_TABLE`), `Object%class-of%instance` reads an `equal` table from
  each structure's tag -- `%struct-` and the binary name, the tag written out where
  `JavaNames.mangle` prefixes a name of no lower-case letter -- to the class object, made
  after the objects; it was an arm a class, each a test of the tags of the structures below
  it. Exact by construction: a structure is named by its class, a lambda's (`$$Lambda`) and
  the run time's are no key. Measured (Preview 1 / component / JVM classes, B): spring-di
  -58,469 / -58,410 / -29,864, the shiori -22,640 / -22,616 / -22,814, mvcfn -5,850,
  hello-mvcfn -5,115, mustache -3,828; the other 91 legs byte-identical. **The function of
  another class reads that table** (2026-12-02, `classesTagged`) where more than one class
  (`TAGGED_UNDER`; 64 until 2026-12-03) is under it and the program makes the table: an
  arm a class is some 40 B of wasm, the read some 50; spring-di's `%class-of` functions
  9,833 -> 2,373 B (43 -> 25 of them), Preview 1 -7,508 B, the JVM jar -3,903 (from 3
  classes: 476 and 381 B less). An object's structure is of a class under
  it, or of none (a lambda, a value of the run time's), whose arms come after.
  spring-di's `Annotation` (169 classes, 6.9 KB of wasm) and `Enum` (2.9 KB): Preview 1
  -9,788 B, the component -9,788, the JVM's classes -50,422 (jar -10,721), `--native`
  -41,032; the start-ups the same; every other Java example byte-identical. Pinned by
  `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms` (`Main.C0`'s).
- **A class object whose instances are structures alone holds no test** (2026-12-09,
  `JavaClasses.testsByClass`, `structuresOnly`; `Class.test0`, `structureUnder`): where that
  table is made and the program reaches `isInstance` or `cast` and `isAssignableFrom` or
  `getInterfaces` (the objects list their interfaces), the object of a class, or of an
  interface no lambda, array or value of an intrinsic class is an instance of, holds NIL;
  `isInstance` and `cast` find the class of the value's structure in the table (none for any
  other value) and ask `isAssignableFrom`. A test was a lambda each, some 80 B of wasm (its
  body, its arms of the dispatch, the closure). Measured (raw / gzip -9, B): the Spring Worker
  5,578,466 / 1,580,460 -> 5,414,547 / 1,556,128 (functions 21,656 -> 19,134), its first
  request in a fresh node 270-303 -> 260-293 ms wall, 570-624 -> 512-577 ms CPU;
  `examples/java/spring-di` Preview 1 4,194,923 -> 4,067,292, component 4,201,720 ->
  4,073,864, jar 3,177,953 -> 3,083,570; the shiori 2,426,687 -> 2,359,839 (jar 1,568,064 ->
  1,500,949); the other Java examples and Workers byte-identical. Pinned by
  `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms` and java-spec
  `a-class-is-a-value`, which takes this path on the four backends.
- **A lambda's class** (2026-12-13; `classedLambdas`, `lambdaClasses`; `%lambda-class-of`,
  `%lambdas-of`): one class object for the lambdas of an interface (a JDK: one a lambda
  expression), made where first asked, named as the lambdas' structure is, the binary name
  and `$$Lambda` (`JavaNames.lambdas`; an intersection's structure is `A&B$$Lambda`, its
  class named after the first interface), so `Object.toString()` reads the class's name;
  final and synthetic (4112), under `Object`, of the program's loader, its array type an
  array of the interface. A program class of that name is refused. Its kind is one constant
  (`LAMBDAS_KIND`, a bit above every place), so each table over the class objects answers
  it in its fallback by one `eql`. **Classed**: the lambdas under an interface a `getClass()`
  read as a value is typed by (tagged for it, the program lowered again), and, where
  `Object.getClass()` is read as a value, the tagged lambdas whose interfaces' class objects
  the program has. Any other lambda keeps the run-time error: a lambda of an interface left
  a plain function has nothing to tell it by. `isInstance` and `cast` (`structureClass0`),
  the name functions, the class loader (`byClass`) and `%array-of`'s last arm answer for
  the classed. An arm an interface below 8 of them (`LAMBDAS_TAGGED`), from 8 an `equal`
  table from the structure's tag made at the first read (`%java-places-by-tag`).
  **`Class.isSynthetic()` is in** (2026-12-16, "A class no source declares: its class file"):
  `ClassUtils.isLambdaClass` lowers calling it and Spring's `DefaultAopProxyFactory.createAopProxy`
  goes past it to the CGLIB proxy; sizes there. **Left out, measured**: the member lists
  (none declared and `Object`'s public methods, as of any class not kept: a JDK lists 1
  method, 10 public ones, 1 constructor, a native image none and `Object`'s nine).
  Measured against the commit before (Preview 1 or the Worker module, raw / gzip -9, B; 17
  of the 28 programs of the corpus byte-identical): logging +15 / -12, mvcfn +288 / +106,
  hello-mvcfn +454 / +146, its Worker +253 / +169 (closed +43 / +17), the shiori +792 /
  +652, spring-di +1,479 / +542 (`--closed` size build +758 / +610), the MVC.fn Spring Worker
  +1,025 / +516, the rest-controller Worker +3,515 / +1,336, the webmvc one +2,457 / +1,528.
  In spring-di `%lambda-class-of` is 401 B and `%lambdas-of` 199, a table's fallback 18-22.
  **Rejected, measured** (spring-di / hello-mvcfn unless said): every lambda tagged where
  `Object.getClass()` is read +3,764 (the webmvc Worker +5,514); a closure testing each
  class +2,501 / +1,624 (some 500 B a class); the table for any count +1,021 / +863 (one
  classed interface pays the table); arms for any count +2,248 / +454; the class objects
  written at compile time some 190 B a class; the lambdas' tags in `CLASSES_BY_TAG` by a
  call at start-up (the startup image declines it: the closed Workers +38..278 KB); a
  lambda classed by a name read alone (`o.getClass().getName()`): the webmvc Worker
  +22,215, spring-di +2,750. Cost model: a helper some 1 B of wasm a character of its IR,
  an arm 58-60 B, `(eql kind K)` 16-20 B and `(>= kind K)` 30 more, a test of the kind
  written into `isInstance` or `cast` 126-164 B each.
  **Trap: a big module's total moves 1.2-1.6 KB with the count of its functions alone**:
  a function added shifts every lambda's id, and where ids cross a page of 256 each
  `_dispatch_N` ladder (`WasmRuntimeBuilder.pagedSelector`) grows or shrinks 115-180 B a
  page. Compare two builds by `-Drontolisp.wasm.debug-func-sizes=true` (a size a function
  on stderr), the `_dispatch_*` left out; `--dump-ir` writes no module and no sizes.
  Pinned by java-spec `a-lambda-is-a-function-until-the-program-can-tell-its-interface`
  (the five legs) and `JavaLoweringTest#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition`.
- **The methods a class declares, by name** (`HttpServlet.doOptions` asks every servlet's:
  `.kb/servlet-httpserver.md`): the source's in its order, then the implicit ones of
  JLS 8.9.3 and 8.10.3; `""` for an array or a primitive type (a JDK's answer); refused for an
  intrinsic class or the library's own (its source is not the JDK's). A JDK 25 adds javac's own
  (`lambda$count$0`, a bridge, `$values`: `deviations.md`) and orders them otherwise
  (unspecified). `Method.declared` is package-private, so the library compiles under javac
  without a public constructor a JDK's lacks; `equals` and `hashCode` are a JDK's, `toString`
  refused (it needs the erased types and modifiers; asked more than names: "Reflection in full").
  One string of names a class (184 B), only where reached; rejected: a `Method` per name in the
  lowered code, 3,728 B of wasm for 29.
- **A class object initializes nothing; an enum's constants do**: what holds an enum's class
  object counts as calling its `values()` (`enumValues`), only in a program reaching
  `getEnumConstants` (an `EnumSet` or `EnumMap` names its enum instead: "The enum
  collections").
- **`==` of two parameterizations no value has both of** is the compiler's `incomparable
  types: Class<String> and Class<Integer>` (`distinctArguments`).
- **Not the language's** (`deviations.md`): reflection beyond "Annotations read where the
  program runs", "jmustache and reflection by name" and "Reflection in full"; `getInterfaces()`
  of an intrinsic class (what the program names); the class above a library class (this
  library's: `StringBuilder` under `Object`); `synchronized (Name.class)` holds the structure's
  name, not the object.

## Object.clone() and finalize() (2026-11-23, k16)

**Invariant: `Object.clone()` is a shallow copy (`copy-structure`; the identity number and the
monitor are side tables, so a copy is a new identity) of an instance whose class is
`Cloneable`, else `CloneNotSupportedException` of its binary name; a call reaching it through
a class that does not override it reaches an override below.**

- **The form** (`objectClone`) is told from the classes the program makes under the receiver's
  type (all `Cloneable`: `copy-structure`; none: the refusal; some: a test). Rejected:
  `instanceof Cloneable` and `getClass().getName()` where the program runs -- every program
  cloning would carry the interface test, and `getClass()` of an `Object` arms the array
  records. An interface has no `clone()` (JLS 9.2: `cannot find symbol`); `finalize()` does
  nothing.
- **Access (JLS 6.6.2)** (`protectedReach`), the receiver rule included:
  `clone() has protected access in Object`. The library trusts itself; protected fields and
  constructors are not held to the receiver rule (`deviations.md`).
- **An override** of no `final` method (`overridden method is final`; `getClass()` is not
  checked), with no weaker access (`attempting to assign weaker access privileges; was
  protected`), then the throws clause; `named` writes an inner class behind its classes, a
  static member class alone, as javac does.
- **The library's public `clone()`**, where a JDK 25 has one (asked by reflection), starts from
  `rontolisp.internal.Support.copy`, so a subclass's copy is of its class. As a JDK answers: a
  `HashMap`'s copy sizes its table as `putAll` does and puts the keys in walk order without
  `put` (a `LinkedHashMap` keeps its access order, asks for no eldest entry); a `Hashtable`'s is
  as long, each chain in its order; a `LinkedList`'s calls the copy's `add`; a `TreeSet`'s, of
  a view too, is over `new TreeMap<>(map)`; `Properties` shares its defaults.
  **Written qualified, not imported**: an import of `rontolisp.internal.Support` reordered the
  structures of every program naming an `ArrayList` or a `HashMap` (5 to 28 B of wasm either way).
- **`Locale` has `equals` and `hashCode`** (a JDK's hash is its own number): 622 B of wasm where
  a `Locale` keys an `Object` table. Every array is `Cloneable` and `Serializable`, its class
  object answering both in a JDK's order. **A `java.lang` class the library lacks** is refused
  by name (`JavaClasses.JAVA_LANG`: the 108 public types of a JDK 25's `java.lang`, asked of its
  run-time image).
- **`Serializable` of the intrinsic classes** (`JavaIntrinsics.LIBRARY.implemented`, added to a
  class only in a program naming `java.io.Serializable`, as `Comparable` and `CharSequence`
  are): `String`, `StringBuilder`, `StringBuffer`, `Number` (so every numeric box and
  `BigInteger`), `Boolean`, `Character`. Measured (2026-11-26): a program naming no
  `Serializable` is byte-identical on wasm and component (`.class` of a Java program differs
  run to run, 140,778 / 140,782 B from one jar); `instanceof Serializable` over strings and
  boxes costs 776 B of wasm in a 117 KB program (also holding `ArrayList` and `BigInteger`).
  **The library's Java-source classes declare it where a JDK 25 does** (2026-11-26; surveyed by
  a probe: `Serializable.class.isAssignableFrom` of each library class against the JDK's, the
  nested public classes through `getClasses()`, the factories' results through `instanceof` in
  one program run on the JDK and here): the roots (`Throwable`, `Enum`, `Class`, the collections,
  `Duration`, `Locale`, `Random`, `Pattern`, the atomics, the locks, the
  `Clock`s ...), the internal classes standing for a JDK's serializable one (`Collections`'s
  `Few*`, `SetFromMap`, `UnmodifiableCollection`; `ImmutableCollections`' `ListN`, `SetN`,
  `MapN`, `ListView`, `Entries`, `SequencedView`; `Synchronized`'s `Each`, `MapOf`;
  `TreeMap.View`, `ConcurrentSkipListMap.SubMap`), and the library's comparator lambdas, cast
  `(Comparator<T> & Serializable)` (free: `Comparator.comparing(..).reversed()` is
  byte-identical). **Measured**: a program naming no `Serializable` is byte-identical on wasm
  with `ArrayList`, `HashMap`, `TreeSet`, `ArrayDeque`, `LinkedList`, enums, exceptions,
  `Comparator`, `List.of`, `Collections.unmodifiableList`, `Arrays.asList`, `Set.of`, `Map.of`;
  `Collections.synchronizedList` costs 20 B; naming `Serializable` costs 688 B in a 182 KB
  program holding a dozen of the classes. **Where the library still differs** (each answers
  `true` where a JDK 25 answers `false`, from a view class extending a serializable one):
  `List.of(..).subList`, `Map.of(..).keySet()`, `TreeMap.keySet()`/`navigableKeySet()`,
  `ConcurrentSkipListMap.keySet()`.
- Pins: java-spec `an-object-is-copied-by-clone-where-its-class-is-cloneable` (`Serializable` of the
  intrinsics and of the library's classes), `the-library-s-collections-clone-what-they-hold`, the `refused:` cases `clone-*`,
  `an-override-of-clone-*` and `an-enum-*`, the reflection case's `int[]`; `JavaLoweringTest`
  (`Process`, the final method of a static member class, a weaker access);
  `java-http-server-spec.yaml`'s servlet case
  (`the-cookies-and-the-languages-of-a-request-and-a-cookie-of-the-response`, the API's
  `Cookie.clone()`).

## A locale of any language (2026-11-23, l08)

**Invariant: a `Locale` is any BCP 47 locale, made as a JDK 25 makes it. What it writes is
the root's (`ROOT`, a language a JDK has no data of), the English ones' (`ENGLISH`, `US`,
`UK`, `CANADA`), or refused by name where the program would need the locale's own CLDR
data. A program that makes no locale but the five pays for none of the others.**

- **The question** `rontolisp.internal.Locales.foreign()`: true where the program reaches a
  factory or a constant beyond the five (`Locale.made`), or code outside the library a `Locale`
  constructor (`JavaClasses.reachedOutside`). Rejected: a private constructor for the five, 8 B
  in every program naming `Locale`. Every member reads it in an `if` or `?:` condition, the
  only places `answered` folds it (`q() || x` cost `Locale.equals` 336 B, a helper 29 B).
- **Two fields**: a script, a variant and extensions are held in `country` after a NUL (three
  more fields: 237 B in every program naming `Locale`); `equals` and `hashCode` hold, the text
  being canonical. The read order ("Written qualified, not imported" above) made the field a
  `Map` and `Locales.refused` return `RuntimeException`.
- **Measured** (2026-11-23, wasm): programs of the five byte-identical,
  `examples/java/hello-servlet` among them; a first `forLanguageTag` +54,026 B. Kept out of the
  library (84 / 94 KB with them): `ArrayList`, `Collections.sort`, a 52-element array literal,
  `Integer.parseInt`, `String.split`, `StringBuilder.insert`.
- **The tag** (`Locale.parsed`, lenient for `forLanguageTag`, strict for `setLanguageTag`): as
  far as it is well-formed, with BCP 47's grandfathered tags and a JDK's old codes and
  compatibility locales (`iw` -> `he`, `ja_JP_JP` -> `u-ca-japanese`, `no_NO_NY` -> `nn-NO`).
  The factories answer one object per fields (interned, the five included), a constructor a new
  one. A comparison program ran the library's class beside a JDK's: 3,600,000 answers over twenty seeds, none differ;
  `probes/Tags.java`, `Made.java`, `Build.java` print identically.
- **Kind** (`Locales.kind`): -1 with a script, a variant, a Unicode keyword (not attributes nor
  other extensions: asked), `en` with a country but `US`, `GB`, `CA`, or a known language
  (`Locales.known()`: the 258 a JDK 25 writes otherwise than the root or lists as available,
  `probes/Known.java`); else the root's or an English one. An unknown language writes as the
  root; a week is the region's, never the language's (`probes/Regions.java`).
- **Refused** (`deviations.md`) as `<what> in the locale <tag> is not supported by the
  experimental Java subset yet`: a kind -1 locale's `%d %e %E %f %g %G %t %T` (any other's `%t`:
  "java.util.Formatter and the conversions a format lacked"); Turkish, Azerbaijani,
  Lithuanian upper-case conversions and case mappings whose SpecialCasing condition
  needs a combining class (`probes/Cases.java`); `localizedBy`'s `-u-nu-`, `-u-rg-`, `-u-tz-`
  and a `-u-ca-` calendar a JDK has (`iso8601` is ISO, any other `Unknown calendar system: `).
- **Bundles**: the default `Control`'s candidates of any locale, a JDK's (`probes/Bundles.java`;
  `_x` gives `en` twice).
- Pins: java-spec `standalone:` `a-locale-of-any-language` (a file of its own, so that the
  corpus keeps compiling the program of the five), java-http-server-spec's servlet
  `the-cookies-and-the-languages-of-a-request-and-a-cookie-of-the-response` (`Accept-Language`
  through `getLocale` and `getLocales`),
  `RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot` (a refusal).

## Static initialization (2026-11-17)

The language initializes a class at its first use. Every initializer before `main` is silently
wrong once one prints or reads what `main` changed; a test at every use is right and costs each
read of an enum constant a call. So `JavaInitOrder` decides per class at the end of a pass,
from what the pass recorded (`Effects`), and the next pass is lowered with it:

- **EAGER**, initialized before `main` with no test anywhere, when the initialization with all
  it can call prints nothing, throws nothing (no `throw` statement), writes no static field of
  another class, and reads of another class only a `final` field whose type nothing can change
  (a primitive, a string, a box, a class of the program whose fields, with those of every class
  above and under it, are final and of such types); when every class it needs first is eager;
  and when no two need each other -- run in the order they need each other. Sound by
  induction: every reference such code can hold is made during the initialization, held by the
  class's own static fields, or immutable -- so nothing it reads can have been changed by code
  that ran first, and nothing it writes can be read before the class's first use. `final` is
  checked for this reason.
- **LAZY** otherwise: `|C.<clinit>|` runs once (its `%done` flag set first, the superclass's
  first), called by the class's static methods and instance makers and around a static field's
  read or write from a class not known to be initialized (itself, a subclass, a non-static
  class inside one). The class the program starts at is initialized by the entry form. **An
  interface is known initialized in its own code alone** (`initialized`, 2026-12-07): a
  class's initialization initializes no interface above it, so Spring's
  `HeaderContentNegotiationStrategy` read `ContentNegotiationStrategy.MEDIA_TYPE_ALL_LIST` as
  `null` where no other code had read it first (a request with no `Accept` field made a
  no-route 404 a 500). Pinned: java-spec `static-initialization-runs-at-first-use-..`
  (`InitShown`).
- **A class's initialization initializes the interfaces above it that declare a default
  method** (JLS 12.4.1, 12.4.2; 2026-12-13; `defaulting`): after its superclass's, each after
  those above itself, in the order named -- here those with an initializer to run. So does
  what makes an instance of a class implementing one: a lambda or a method reference
  (`lambdaInterfaces`; JDK 25, probe `InitDefault`), an anonymous class, an enum, a record,
  a proxy. Before, Spring Boot's `Binder` met a `null` there: binding
  `spring.config.on-not-found` threw `NullPointerException`.
  - **A class with no initializer of its own keeps no state** (`initializationOf`): a use of
    it -- a maker, a static method, a static field read or written from outside
    (`initializationFor`; such a field ran nothing of the class above either) -- runs the
    nearest lazy class's `<clinit>` from it up, then the lazy interfaces of each class under
    that one, inline. A flagged `<clinit>` a class cost `examples/java/spring-di` +2,215 B
    (three classes under `AnnotationFilter`, some 700 B each in the shared-steps shape);
    inline +17 B, the two names-only lines of "Reflection over the JDK's classes"
    included. Not the language's: after a failed initialization above, a later use names
    the class above (`deviations.md`; probe `Alias`).
  - **In `JavaInitOrder.decide` the interfaces a use initializes make a class lazy and stand
    in no order before it** (`starts`, beside `needs`): as `needs` they moved eager
    initializations (`HandlerMapping`'s to the front of the Spring Worker's
    `%initialization`) for nothing a program can tell. A cycle through them is lazy
    (`needsItself`).
  - **A library's interface nothing else uses is not initialized so**: being initialized
    below is no `use`. Marking it used lowered initializers nothing reads (micrometer's
    `ObservationDocumentation.EMPTY`, `ObservationConvention.EMPTY`): +469 / +318 / +480 B
    raw on the Workers of hello-mvcfn (`--optimize=closed`, Spring), rest-controller and its
    WebMvc variant. Lost: such an initializer's side effect where no reached code reads a
    field or calls a static method of the interface (`deviations.md`).
  - Pinned: java-spec `static-initialization-runs-at-first-use-..` (`InitImpl` ..
    `InitHeld`), `a-static-initialization-that-throws-..` (`FailHolder`), the proxy in
    `a-program-uses-a-library-read-as-source-from-its-source-path` (`Counter initialized`).
- Every static field is `(defvar |C.f| <default>)` (JLS 12.4), as is each `%done` flag, class
  object and interned string: a special without a value costs every read a test of the UNBOUND
  marker ([dynamic-special-variables.md](dynamic-special-variables.md), "A read of a special
  without a value"; -1,472 B of wasm in `examples/java/shop`, 2026-11-21). On the JVM a valued
  static is a raw-global candidate ([jvm-int-fusion.md](jvm-int-fusion.md), "Entry points
  beyond plain trees").
- **Where it runs**: what cannot throw, in top-level forms ahead of the entry; the eager
  initializers in `(defun %initialization ..)`, called ahead of `main` (an error in one is
  reported as what `main` left uncaught) and cut as any defun, where the entry form is one JVM
  method never cut: a static block of 3,000 statements stopped the compile
  ([jvm-method-size-limits.md](jvm-method-size-limits.md), "Bodies bounded by construction"). A
  session's buffer and a loaded library keep them in their `progn`.
- Classes that need no other run in the order of lowering (insertion-ordered maps): one source
  compiles to the same bytes every time (`JavaLoweringTest`).
- **A class lazy for what its initialization does needs nothing decided** (2026-12-18,
  `decide`): what it uses is asked only of a class that may be eager -- whether it waits
  for a lazy one or for itself (a cycle through a lazy one makes each class on it lazy by
  waiting), and where an eager one is placed --, so its walk of the classes it uses is left
  out. The lazy classes and the eager order are the ones decided before. The Spring Boot
  example's Worker: the three decisions 2.26, 1.38, 1.32 s and 1.83, 1.52, 1.25 s -> 0.98,
  0.84, 0.67 s and 0.99, 0.93, 0.69 s (two runs each, in turn, load 18-24), the same bytes.
- **A second decision runs only where what the last one read moved** (`orderUnmoved`,
  `orderDecided`; 2026-12-20): the inputs compared are the initializations' effects (ordered
  set contents), every method a closure reached still at the same effects object (only
  `reachMade` adds to a finished body's calls, in place, at the end; for a method reached by
  lazy initializations alone an added call is allowed where the call's closure throws nothing
  and uses no class, the two things the failing set reads), every method met without effects
  still without them, `hierarchy()`, and `immutable`'s answers for the types asked. Where
  they hold, the order and the failing initializations are the last decision's. The Spring
  Boot example's Worker, `--dump-ir` by the CLI (2026-12-20, main-thread CPU, median of three
  runs each in turn, loads 7-20): the first full pass's two initializations 0.99 and 0.97 s ->
  0.99 and 0.10 s (the check 0.055 s, `immutable` asked again most of it), `decides 2 skips
  1`; decision 1 0.96 -> 0.94 s. The same IR bytes and the same wasm bytes (the corpus of 33
  programs, the example's Worker and component). `decide` asks no read of an initialization
  that already shows. A skipped decision is not counted in `Lowered.orderDecisions`;
  `-Drontolisp.java.order-always` decides every time, and
  `JavaLoweringTest#theSameSourceLoweredTwiceGivesTheSameForms` compares the forms.
- **What an initialization reaches is a closure each component of the calls** (2026-12-01,
  `JavaInitOrder.Closures`): each method's effects with all it can call, made once a pass over
  the strongly connected components (Tarjan, iterative) as bit sets, where a walk from each
  initialization again was 11 % of `examples/java/spring-di`'s compile (its lazy classes'
  initializations reach much of Spring). The sets are in no walk's order, which decides only
  where a class nothing makes lazy is initialized (the classes it uses, first met first): that
  class's are walked as before (`decide`'s `walked`), so every output is byte-identical (the
  107 legs of the Java examples). spring-di's Preview 1 compile 70.1 -> 66.7 s (two runs each,
  in turn).
- **An initialization that ends with an exception ends as the language ends it** ("A static
  initialization that throws", below).
- Not the language's: a run-time error inside an eager initialization surfaces before `main`,
  as itself; in a program that holds no such error, a later use of a lazy class whose failure
  a `finally` swallowed raises `NoClassDefFoundError` with no cause (`deviations.md`).
- **An eager initialization is not evaluated at compile time: it is too small to pay**
  (2026-11-29; wasmtime 51, GraalVM JDK 25.0.5, 64 cores at load 3-5, median of 11 runs).
  Time: the `--dump-ir` output compiled back with `(%initialization)` timed by `%nano-time`;
  start-up is the launch to its first form (`%unix-nano-time`). Bytes: `%initialization` and
  every function only it reaches (a name in a form counting as a call), summed from the direct
  compile's `-Drontolisp.wasm.debug-func-sizes` -- a ceiling, the values coming back as data.

  | | eager init, ms: wasm / precompiled / component / JVM | start-up to it, ms | code only it reaches, B of wasm code |
  |---|---|---|---|
  | `examples/java/shop` | 0.011 / 0.022 / 0.018 / 0.75 | 35 / 22 / 33 / 96 | 174 of 265,277 (0.07 %) |
  | YAVI `Member` | 0.017 / 0.045 / 0.027 / 1.02 | 40 / 23 / 40 / 109 | 946 of 462,111 (0.20 %) |
  | YAVI `Booking` | 0.034 / 0.086 / 0.044 / 1.00 | 61 / 36 / 62 / 135 | 2,174 of 728,141 (0.30 %) |
  | java-spec `a-digest-is-the-standards-function-of-its-message` | 0.015 / 0.028 / 0.022 / 1.26 | 31 / 24 / 32 / 95 | 968 of 208,714 (0.46 %) |
  | java-spec's 83 cases as one program | | | 9,966 of 4,268,052 (0.23 %) |

  A 3 KB module starts in 22 ms, a class in 79. What is eager: enum constants, `Locale`s,
  `BigInteger`s, vectors of strings, the digests' tables -- an array initializer of constants
  already lowers to `:initial-contents` data, so only `Sha3.constants()` computes a table. The
  JVM's millisecond is a first execution: 1,000 runs in one process take 24 ms (`Member`) and
  37 (the digests). The heavy ones are LAZY (YAVI's `ViolationMessage.Default`,
  `CharSequenceConstraint`'s patterns, a compiled pattern being closures). The interpreter,
  which would run it anyway, spends 11-34 ms of 1.0-1.5 s. **Trap**: the output with the
  initialization emptied is no baseline -- a static never set is `nil` to the compiler, which
  folds its uses away (`Booking` -28,816 B, the digests -20,798). A Lisp program's top-level
  `defparameter` of a pure form is the same work and is not filed: a program whose start-up such
  forms dominate, measured this way, comes first.

## Exceptions (2026-11-17, j73; the entry and the catch: j82)

- **What the run time raises is TEXT, `(error "~A" "java.lang.X: message")`** (`%java-raise`):
  a simple error whose format control is that text on four backends, no condition class of its
  own. Rejected: a `define-condition` `%java-error` -- its `typep` in the entry's handler cost
  every program ~30 KB of wasm.
- **ONE table from a condition to an exception** (`%java-exception-of`, `java.lisp`): a
  `division-by-zero` is `ArithmeticException: / by zero`, a `type-error` of `(integer 0 (n))`
  `ArrayIndexOutOfBoundsException: Index i out of bounds for length n`, one of datum NIL
  `NullPointerException`; the run time's text is its class, any other `RuntimeException` of its
  text (`JavaLoweringTest` checks `JavaLowering.RAISED` against `java.lisp`). **The same three
  host failures are read a second way, off the report TEXT** (`%java-host-report`), where no
  condition is held: `Division by zero`, `OP: The value NIL is not of type T`, `OP: The value I
  is not of type (INTEGER 0 (N))` ([error-handling.md](error-handling.md), "An uncaught
  condition reports ONE line"); java-spec `common-lisp-and-java-call-each-other` prints both
  readings on four backends.
- **Converted at the CATCH, not where raised**: only a clause above one of `RAISED` makes the
  program's object of it (`%lisp-error`), so a field read costs nothing. **Raising them at the
  site was measured and not made** (j82): an index test before every `aref` 9 ns an access on
  wasm (the host's check is an inline compare already), a zero test 2.6 ns a division, a null
  test free. Raised at the site where the host says nothing or the wrong thing (free): a null
  receiver of a direct call, an intrinsic or an array's length; a negative array length;
  `charAt` ("`charAt` is one read" below); a failed cast, `class A cannot be cast to class B`
  without the modules and loaders a JDK adds.
- **A `catch` is a `handler-case` clause of type `(satisfies %catch<n>)`**
  (`JavaLowering.catchTest`); a condition no clause takes passes on as it came, so the location
  line names where it was raised. Rejected: one clause on `error` ending in `(error c)` -- a
  computed datum, on which the condition narrowing bails
  ([error-handling.md](error-handling.md), "The condition floor"), so any `try` carried every
  condition class; a `handler-bind` exiting for a class it takes (+3.7 KB of wasm, +26 ns a
  `try` entered on both backends).
- **A `NullPointerException` the run time raises has no message**: a JDK's names the null
  expression by its class file's names (`"<local4>"` under the source launcher, `"p"` under
  `javac -g`), no one text to match.
- **A null text given to a member of `String` or `StringBuilder`** is refused where the run
  time's function meets it (`compareTo`, `regionMatches`, a pattern) and at `concat`, whose
  wasm form traps at one. The rest take it (`deviations.md`): refused, they are +583 B raw,
  -98 `gzip -9` in rest-controller's Worker (2026-12-24; the patch: `null/refused.py` of the
  k95 artefacts), some 50 of them in the run time's functions, the rest at the call sites.
- **Uncaught: the entry is `(%reporting-uncaught #'%java-uncaught-line (%host-exit 1) init.. start)`**
  ([error-handling.md](error-handling.md), "A program's own line"): `Exception in thread "main"
  <text>`, the location line (`  at File.java:4 in Uncaught.check(int,int)`: the interpreter
  and the JVM, wasm under `--report-locations`), the status 1 -- `System.exit` on the JVM,
  which ends a JVM running the class in process: hence no Java case in
  `UncaughtReportParityTest`, and `JavaSpecE2eTest`'s `standalone:` legs, each in a process,
  check the line by `at:`. The text is the table's, a host failure's read off its report, a
  `%java-throwable`'s `toString()` as it is (any text: hence the condition is passed, or nil).
  Read with `%string-search` alone (`%java-text-at`; `search` +10.6 KB of wasm, a character
  loop +11.5 KB). No handler holds the condition, so no signal site builds one ("Measured"
  below); a program starting threads keeps `%java-thread-main`'s `handler-case` ("Threads").
- **What nothing caught is reported with what it encloses**: the lines `printStackTrace()`
  writes (`\tSuppressed: `, `Caused by: `, `[CIRCULAR REFERENCE: ..]`; `Throwable.trace`), a
  JDK's without frames (`java-spec.yaml` `standalone:` with `stderr:`), then the location line
  -- only where an exception can enclose another (`JavaLowering.enclosing`; some 2 KB of
  wasm). The trace is one string concatenation over exceptions numbered by the trace that wrote
  them (`Throwable.traces`): a `StringBuilder` made three `try`/`catch` 140,544 B against 59,949,
  an array of the exceptions seen 3.6 KB against the numbers' 1.2 KB. **A trace hands its number
  down**: one made while it runs (a `toString()` that prints a trace, another thread) takes its
  own and leaves the first's marks (re-reading the counter, such a `toString()` on a cycle traced
  for ever; java-spec `print-stack-trace-writes-the-causes-and-the-suppressed`). Left: two traces
  of ONE exception at once can take each other's marks. The lines are written once all are made
  (`deviations.md`). `MatchException` has a private constructor of a message for
  `%lisp-error` (its API's takes a cause).
- **`try`-with-resources is written by the parser as JLS 14.20.3.1 spells it**
  (`JavaParser.withResources`; `try-with-resources not applicable to variable type`).
  Multi-catch: the parameter the lub, alternatives related by subclassing refused with javac's
  message.
- **`return`/`break`/`continue`/`yield` inside `finally`** exit out of an `unwind-protect`
  cleanup: CL's newer exit wins, Java's finally discarding what the `try` did (traps met on
  both compiled backends, `try { return a(); } finally { return 4; }` among them:
  [error-handling.md](error-handling.md), Phase 1).
- **A static initialization that throws** (JLS 12.4.2, JDK 25's answers; java-spec
  `a-static-initialization-that-throws-leaves-its-class-unusable`,
  `an-uncaught-exception-ends-its-thread-alone`; `JavaLowering.lazyInitialization`): what is
  no `Error` is the cause of an `ExceptionInInitializerError`, an `Error` passes, and the class
  keeps IN PLACE OF ITS STATE the text a JDK gives the cause of the later
  `NoClassDefFoundError` (`Exception <toString()> [in thread "<name>"]`). A later use RAISES
  that error as the run time's text (`%java-unusable`: its line, then `Caused by:
  java.lang.ExceptionInInitializerError: <kept>`), an object only where a catch makes one
  (`NoClassDefFoundError.raised`). A thrown object is wrapped as an object
  (`ExceptionInInitializerError.of`, the cause the object itself).
  - **An error of the run time is wrapped as TEXT, and only where the program holds such errors
    anyway** (`wraps`: a catch clause makes objects of them, `%lisp-error`, or threads report
    them): the clause takes every error, keeps `%java-init-record`, raises
    `%java-init-raise`'s `java.lang.ExceptionInInitializerError` + `Caused by: <text>` -- the
    lines a JDK writes of one nothing caught; another initialization's error as it is. The
    table reads that text as a class named up to the caption's colon (`...Error\nCaused by`),
    and the generated `%lisp-exception` makes the cause of the rest (`%java-text-exception`).
    `INITIALIZATION_RAISED` (the two errors) are raised classes only where a lazy class can
    fail (`JavaInitOrder.failing`, told by a pass, read by the next); a catch above
    `ExceptionInInitializerError` makes every raised class, a cause being any.
  - **Elsewhere it passes as it came, and the report wraps it** (2026-12-04): an
    initialization's clause holding it took a program of 20,722 B of wasm to 52,259 (every
    signal site then builds a condition; 2026-11-30). A `finally` marks the class `:failed`
    and, where the program reports what nothing caught, sets `%java-init-ended`; the
    generated `%uncaught` passes its line through `%java-init-line`, which while it is set
    writes `java.lang.ExceptionInInitializerError` and `Caused by: <the line>` -- not of a
    `NoClassDefFoundError`, an `Error` an initialization passes as it is.
    **Invariant: the mark is set only while the error that ended an initialization is on its
    way out.** The initialization's clause for a thrown object takes it back (what goes on is
    the object), and every Java `finally` whose cleanup is not `endsNormally` puts it aside
    while it runs and back where the cleanup ends: one that ends abruptly (a `return`, a
    `break`, an exception) takes the error's place. Nothing else can: no catch clause of such
    a program takes an error of the run time (it would `wrap`). A Common Lisp handler around
    Java code could, and would leave the mark set. `JavaInitOrder.marking`, told by a pass,
    read by the next: the finallys are lowered before the initializations. A later use after
    a swallowing `finally` still raises the text with no cause: nothing holds the error's
    text (`deviations.md`). The lead's other clearing point, a catch clause's entry, is
    needed by nothing: what a catch takes in such a program is an object, and only a
    `finally` or the clause replaces the error first.
  - **The steps are one function of the program where they are the long ones and four classes
    or more need them** (2026-12-10; `wraps`, `SHARED_INITIALIZATIONS`): a lazy class keeps the
    test of its state and `(%class-initialization <part> "C")`, the part a lambda of the
    class's state read (`(part t nil)`), set (`(part t state)`; no state is nil) and its
    initializers run (`(part nil nil)`, the defun `|C.<clinit>%run|`, cut as any defun where a
    JVM method holds no more). A lambda, not a named function's value: 198 names were 13.7 KB
    of the Worker's data. `lazyInitialization` writes the steps once over that part
    (`Initialized`), the clause for a thrown object among them when one such class can throw.
    **They stay in each class's function** in a program that holds no error of the run time
    (the short steps), with fewer than four such classes, where the forms are rewritten for
    threads suspended and resumed (`resumes()`: `JavaResumable` reads which initialization
    suspends from its `<clinit>`), in a session's buffer and in a loaded file, which would
    define the function again for their own classes. What sharing adds to a module of n such
    classes, B of wasm (default level; the threads' rows `--no-wasi --optimize=closed`, where
    one thread runs them):

    | steps | n = 1 | 2 | 3 | 4 | 5 | 6 | 8 |
    |---|---|---|---|---|---|---|---|
    | no error held, nothing thrown | +193 | +117 | +44 | -29 | -105 | -200 | -337 |
    | no error held, an object thrown | +470 | +284 | +107 | -68 | -239 | -395 | -747 |
    | errors held, nothing thrown | +411 | +174 | -54 | -285 | -513 | -735 | -1,175 |
    | errors held, an object thrown | +455 | +167 | -117 | -420 | -687 | -971 | -1,689 |
    | threads, nothing thrown | +508 | -21 | -519 | -997 | -1,516 | -2,038 | -3,082 |
    | threads, an object thrown | +535 | -43 | -615 | -1,186 | -1,752 | -2,328 | -3,449 |

    No error held, one class throwing among eight: +146 (the clause is in the one function
    for all), which is why those steps are not shared; errors held, one among four: -277.
    Raw / gzip -9: the rest-controller Worker 4,531,418 / 1,404,712 -> 4,372,632 / 1,396,198
    (198 classes of 950-1,100 B each, 26 layout tests of `error` in every one);
    hello-mvcfn-spring's 4,387,626 / 1,370,177 -> 4,237,674 / 1,363,728; spring-di (default
    level) 3,853,993 / 1,369,603 -> 3,817,405 / 1,367,249; of the 31 Java examples five are
    smaller and 26 the same bytes. Pin:
    `JavaLoweringTest#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes` (the shape, the four
    classes, the short steps, the resumed threads).
  - **An initialization only its end can end** (constants set, literal text written,
    `JavaLowering.endsNormally`) keeps the two-state test: a class lazy only because it prints
    is unchanged, and a program nothing else of which can fail carries no report (2,730 B,
    12,336 with the mark).
  - Wasm, before -> after (2026-11-30): catching every exception around an initialization that
    fails 130,748 -> 134,279 B; one throwing an object out of it, caught nowhere, 119,571 ->
    119,221 (the later use's text in place of an object); `examples/java/shop` 317,155 ->
    317,837 (threads: `%string-search` for the caption); a program whose lazy classes only
    print, or that has none, byte-identical.
  - The mark, wasm / JVM class before -> after (2026-12-04): k17's `FirstUncaught` 16,988 ->
    17,163 / 30,515 -> 31,022 B; through a `finally` and a catch (java-spec `Unfilled`)
    54,984 -> 55,277; three `finally`s and two failing classes (`Swallowing`) 55,497 ->
    55,681; k87's `Digits`, whose `java.math` classes are lazy and can fail, 262,416 ->
    262,624 / 355,010 -> 355,494. Every program with no such class, or holding such errors
    anyway, byte-identical: 457 outputs (wasm, component, class) of the java-spec corpus
    program and its standalone cases, the k-series artefacts, `examples/java/shop` and
    `http`; the 13 that differ (39 outputs) each have one.
- **`charAt` is one read** of `%string-code` ([string-index-cost.md](string-index-cost.md)),
  -1 outside the string (one call of `_str_code` on wasm), where the host's `char` checks
  nothing compiled (the JVM gave a `type-error` of datum NIL, wasm a garbage code). 26 letters
  read 10^6 times: 0.26 / 0.61 s (JVM / wasm), a bounds test through `length` and
  `_str_char_ref` 1.25 s on wasm; binding both operands cost the JVM 0.30 s (a variable read
  where it stands stays unboxed).
- **What a program that throws carries** (`Fib` 2,868 B of wasm; one `throw` in a loop, no
  `try`, 46,765 B): a NAME alone keeps a prelude function -- `describe` as `%java-throw`'s
  parameter kept `describe`, `type-of`, `pathname` (10.5 KB of wasm, 41 KB of class), the
  prelude keeping a function named in any position (`LispPreludeLibrary.process`);
  `JavaLoweringTest#theLoweringTable` holds `java.lisp` to binding no such name. 25 KB of the
  rest is the pipeline's, for a condition class with a `:report`
  ([error-handling.md](error-handling.md), "A condition's `:report` is what PRINTS it"): the
  print-object seam (`%pos-walk`, 8.8 KB), the printer (7.7 KB), the report through a string
  stream (8.5 KB).
  - **No print site of the run time's keeps them alone** (2026-12-04; `Throws` 47,843 B, its IR
    compiled back 48,145): every print operator of such a program calls `%print-object-str`
    (`expandPrintObjectHook`), here from `%java-raise`'s and `%java-no-receiver`'s
    `(error "~A" ..)`, the loop's `%decimal-piece`, `%struct-type-error` (the checked accessor
    in `getMessage()`), and the `:report` arms of `type-error`, `unbound-slot` and
    `no-applicable-method-error`: the readers of `%java-throwable` are generic functions over
    `%slot-read`, and the entry's EH mode makes a raw failure a condition
    (`rawFailureConditionClasses`). Both raises as `%text-control`: 48,254 B; the int printed
    raw and the accessor and the readers `%obj-ref` too: 46,861. The printer stays for the raw
    failures' report, the text `%java-host-report` reads an `ArrayIndexOutOfBoundsException`
    off. What only the walk reaches is 12.0 KB of code (`%print-object-str` taken out of the
    call graph), and the walk is needed wherever a printed value can be a cons or a vector
    holding an instance -- a `type-error`'s datum is any value -- so "only where a program
    prints such a cons" holds for no program that can fail a struct accessor.
  - **The walk writes to one stream, and no report cuts with `subseq`** (2026-12-05,
    [clos.md](clos.md), "print-object"): `Throws` 47,892 -> 33,093 B of wasm (component
    49,964 -> 35,184, class 70,282 -> 59,753), its code 41.7 -> 27.2 KB. The walk 11.8 -> 5.1
    KB (`concatenate`'s `%seq-to-string` gone); the no-applicable-method report's tag strip
    and the condition type's name take `%substring` behind their length tests, and with
    `subseq` went its run time and the character-vector arms of both printers (`FUNC_PRINC_VAL`
    2,955 -> 1,738 B). A program that spells `subseq` itself keeps them: `examples/java/shop`
    286,140 -> 283,178 B. Every output of a program with no route byte-identical; a routed
    one's printed text too (four backends). The walk leaves a compiled program only once
    wasm's to-string capture is reentrant (clos.md).
- **The run time's errors are the library's classes at every place a program can see one**
  (probed against a JDK 25 on four backends): a JDK's lines but the two stated messages;
  java-spec `a-lisp-error-reaches-the-catch-of-the-exception-it-is`.
- **Checked exceptions are checked** (JLS 11.2; every message, position and order asked of
  javac 25 over 136 probe programs, 132 alike):
  - **The clauses**: a type that is no `Throwable` is `incompatible types: String cannot be
    converted to Throwable`; an intrinsic names its classes (`Builder.throwing`), read only
    where its call is lowered. **What makes the check safe is
    `JavaLoweringTest#theLibrarysSourceIsJavaAJdkCompiles`**: the member a call reaches (own or
    inherited, by erased signature) declares what the running JDK's namesake throws, asked by
    reflection (over 2,000 members; 117 JDK overloads the library lacks are refused where
    called).
  - **Typing** (before any flow): `m() in C cannot override m() in B; overridden method does
    not throw X` (`cannot implement` under an interface's); `incompatible thrown types X in
    functional expression`.
  - **The flow** (`JavaFlow`, kind `THROWN`): a catch parameter not assigned in its clause HOLDS
    what the clause took; roots as JLS 11.2.3 (none for a static initialization, instance
    initializers with every constructor, an anonymous class's where it is made). A step of a
    session throws what it likes, as a jshell snippet does.
  - **What the answers showed that the specification does not say**: the position is a call's
    `(`, a creation's `new`, a `throw`, the body's `{` for an unwritten `super()`, the class's
    keyword for `in default constructor`, the resource's variable for `close()`, the `catch`,
    the multi-catch alternative; in one body the clauses' and lambdas' errors come where the walk
    meets them, the body's own at its end. `exception X has already been caught` is the flow's,
    for unchecked classes too. A clause whose exceptions were all taken before is a WARNING
    (`unreachable catch clause`, printed with `-Xlint:none` too).
  - **A type parameter in a `throws` clause** (JLS 18.1.3, 18.2.5, 18.4): unconstrained,
    `RuntimeException` where its bounds allow, else its bound; a lambda or method reference
    bounds it from below by what it throws, read from the parameter's DECLARED type (the
    inference's so far would fix it at the first lambda's exception). As javac, a catch
    parameter AROUND the lambda is its declared type there (`call(() -> { throw e; })` is
    `unreported exception Exception`); an anonymous class's initializer reads what it holds.
  - **A charset's name written as a constant** calls the member taking the `Charset`
    (`charsetsNamed`) but throws `UnsupportedEncodingException` as the one taking the name
    does, or a valid `catch` of it would be refused.
  - **Not as javac**: an error is one line (`error: File:line:col: message`), so a thrown type
    variable's lacks javac's `where` lines; a warning is printed whole (`JavaWarnings`).
- **Measured** (2026-11-17/18): a handler holding its condition makes every signal site build
  one (`.kb/error-handling.md`, "The routing gate"): `Fib` 41,656 B of wasm with it, 2,868
  without; a `try` in a loop 183,852 B against 64,019.
- **`getStackTrace()` answers an empty array, after `setStackTrace` too** (`deviations.md`),
  `Thread.getStackTrace()` too (what the specification allows a machine with no trace of the
  thread). In a run of tests a throwable's answers its mark's frame (`Where.frames`, through
  the native `Throwable.frames0`, which outside a run is `null`: a program that is no run is
  byte-identical).
  Rejected (j98): keeping what a program set, 275 B of wasm in every program that throws, for a
  set-then-get no program here writes. `AssertionError`, `ArrayStoreException`,
  `StackOverflowError`, `OutOfMemoryError`, `SecurityException`, `FileNotFoundException`,
  `InputMismatchException`: nothing of the run time raises them.

## Threads (2026-11-17, j76)

**Invariant: a thread is the host's where the target has threads (the interpreter, the JVM)
and a body suspended and resumed where the target has one stack (wasm, both targets): there
the lowering makes the functions a thread can wait in resumable, and a program whose threads
all wait is refused by name with the status 1, never gone on from.**

- **Thread groups** (2026-12-16, probe `Groups` of o29): `java.lang.ThreadGroup` is library Java
  source (constructors of a name or a parent and a name; `getName`, `getParent`,
  `getMaxPriority`, `isDaemon`, `setDaemon`, `parentOf`, `setMaxPriority`, `uncaughtException`,
  `toString`) over the run time's eq table `%java-thread-groups` keyed by carrier, so no
  Thread field is added. Roots: `system` (parent null, max 10) <- `main`; `VirtualThreads` under
  `system` for virtual threads; a child takes its parent's daemon flag and max priority; a
  terminated thread's group is null (`Thread.toString` then ends `,<priority>,]`). Measured:
  `new ThreadGroup(null, name)` is `NullPointerException: Cannot read field "maxPriority"
  because "parent" is null` and `new ThreadGroup(null)` has name null; `setMaxPriority` outside
  1..10 changes nothing, otherwise caps the group and every subgroup (raising a lower one too)
  and threads made after take `min(maker priority, group max)`; `setPriority` caps likewise;
  `ThreadGroup.uncaughtException` hands to the parent and a root's to the default handler else
  writes the banner and trace. Subgroups are found through a flat chain of every group made
  (`earlier` links the previous one, `latest` the last; `setMaxPriority` caps every group this
  one is `parentOf`), not a parent's child list: on `GSmall` (a group made, `setMaxPriority`)
  64,653 -> 64,498 (-155 B; an array registry was +1,684 B and pulled the array runtime);
  Spring Boot component raw 27,615,376 -> 27,615,217, gzip -9 5,426,678 -> 5,426,809
  (+131, the moved bytes compress worse).
- **A thread's handler chain**: `Thread.getUncaughtExceptionHandler` is its own handler else
  its group (null when dead). A started thread's body (`Thread.groupedBody`) gives a throw to
  that handler; the main thread's throw is dispatched by `Thread.dispatchMain` (registered by
  `Thread.registerDispatch0` as `%java-main-dispatcher`) so Spring Boot's
  `SpringBootExceptionHandler` logs the failure once and exits 1, with no banner. On the
  `%reporting-uncaught` path `%java-uncaught-thrown-line` dispatches and exits 1 itself.
  A handler that itself throws writes an empty line then `Exception: <class> thrown from the
  UncaughtExceptionHandler in thread "<name>"` (JDK 25 probe `Thrower`/`Thrower2`, 2026-12-16);
  for a started thread and for main (`status` 1) pinned by
  `thread-groups-are-queried-made-and-reported-through`.
  The whole group mechanism is guarded by the `Thread.groups()` answered question
  (`JavaIntrinsics.groups`: reached `Thread.getThreadGroup`, `get/setUncaughtExceptionHandler`,
  `setDefaultUncaughtExceptionHandler`, or any `ThreadGroup` member) and java.lisp's group block
  by the reader feature `rontolisp-java-groups`, which `JavaLibrary.process` adds only when the
  IR names `%JAVA-REGISTER-DISPATCHER`: a program naming no group is byte-identical (trap:
  calling `%java-report-main` from `%java-thread-main` unconditionally grew every thread program
  61 B, yavi +131 B). Where `groups()` is false, `JavaIntrinsics.groupConstructorRefused`
  refuses a `Thread` constructor taking a `ThreadGroup` (`JavaLowering` creation and explicit
  constructor call): a library body's call stays a deferred throw, and the program reaches
  neither the constructor nor `createThread`'s resumable bodies. Pins: standalone java-spec
  `thread-groups-are-queried-made-and-reported-through` and
  `a-main-thread-s-handler-takes-what-it-leaves-uncaught`; `JavaLoweringTest` census list.
  Sizes (2026-12-16, exec jar, old -> new): `examples/java/yavi/src/main/java/yavi/Member.java` 543,113 ->
  543,113 (byte-identical), `T.java` (a thread started and joined) 85,978 -> 85,978;
  `examples/java/spring-di` 3,664,287 -> 3,664,205 (-82: `jdk-members.txt` gained
  `ThreadGroup`); Spring Boot example Worker (`--no-wasi --optimize=closed
  --emit-worker-entry --startup-image`, o51 ex-base inputs) 7,682,189 -> 7,691,188 raw
  (+8,999), 2,619,378 -> 2,623,982 gzip -9 (+4,604): Spring Boot's `SpringApplication` and
  Spring's `CustomizableThreadCreator` name `ThreadGroup`, so the module carries the class,
  the group runtime and the handler dispatch (warnings 532 -> 529). `examples/java/mvcfn`
  622,240 -> 622,240 (identical); `examples/java/rest-controller` 11,004,149 ->
  11,005,082 (+933), now 11,004,582: with `groups()` false the group constructors are
  refused and `createThread` stays a throw stub (11,005,485 -> 11,004,582, -903 B); the
  remaining +433 over pre-groups is later `o54` (+403 B measured on the o36 jar) and ~30 B
  of `ThreadGroup`'s class object listing `UncaughtExceptionHandler`. Spring Boot
  failure with a port in use on the interpreter: old final line `NoSuchMethodError:
  Thread.getThreadGroup() is not supported`, new: failure logged once, last stdout line the
  JDK's `Action`, status 1.
  **Start-up failure of `examples/java/spring-boot-webmvc` across backends** (2026-12-16):
  occupied port (`SERVER_PORT=P`) on JDK, interpreter and JVM jar
  (`-o app.jar`, 6:38 / 11.6 GB RSS) gives the JDK's `Identify and stop ...` last line and
  status 1; invalid configuration (`spring.main.lazy-initialization=maybe`) gives `Update
  your application's configuration` and status 1 on JDK, interpreter, JVM jar and Preview 1
  wasm. Preview 1 cannot listen (`HttpServer` throws `an HttpServer needs a transport ...`),
  so port-in-use is not exercised there. The component logs the same last line and traps
  with i32 status 1 (`Exited with i32 exit status 1`; `wasmtime serve` stays up, HTTP 500);
  the Worker (start-up image: an invalid configuration leaves the start-up in the module)
  logs the same last line on its first request, then traps (glue answers 500, node exit 0;
  no process exit status).

- **Where it sits.** `Thread` is Java source over `native` members, `java.lisp`'s "threads"
  section in three variants under the same names: the host's threads (`#-rontolisp-wasm`;
  `interrupt` a flag and a notify, no host interrupt), one stack with the program's own loop
  (Preview 1, `--native`), one stack with the host's events (`#+rontolisp-component`: "The
  host's events give the turns under a component" below). `wait` / `notify` throw from Java
  source, so a thread-free program's `catch (Exception e)` makes no new class.
- **Sixteen small programs are the measure** against a JDK 25's output: all
  16 on the interpreter, the JVM and, resumable, both wasm targets; 11 on one stack, a started
  thread run to its end on the stack of the thread that waits;
  `threads-wait-for-one-another-again-and-again` holds the rest.
- **A program that starts no thread has one** (wasm; `JavaLowering.startsThreads`: no call
  reaches `Thread.start()`): nothing resumable, `sleep` passes the time, `yield` does nothing,
  a `wait` with a limit sleeps, one with none is refused by name (`%java-stuck`); `Fib`, and a
  program reaching no member of `Thread`, stay byte-identical.
- **A monitor lives in a side table keyed by identity, not in a slot** (20,000,000 uncontended
  rounds, JVM / wasm): no lock 0.31 / 0.22 s, the table 1.28-1.52 / 3.3-3.5 s, a slot
  1.06-1.21 / 2.4-2.6 s; but a slot costs every object (a third one, 50,000,000 never locked:
  3.6-3.7 against 3.2-3.6 s on the JVM, 18.9-19.5 against 16.8-17.1 s, 44 ns an object, on
  wasm) and cannot hold the monitor of an array, a string or a `new Object()`. A thread
  keeps the monitor it entered last, so a lock taken again and again needs no look. Past 4,096
  monitors the table drops one at its last exit when nothing waits in it, so an object locked
  once is not kept for ever (a bound of 256 cost 1,000 objects locked in turn 337 against 135
  ns a round on the JVM); a weak identity table in the backends would retire the bound. The
  size is a global (`%java-monitors-held`): asking the table at every last exit was 30 of the
  170 ns an entry and its exit took on wasm (2026-11-19).
- **A carrier and a monitor are structures** (`%java-carrier-record`, `%java-monitor-record`;
  `LibraryDefunPruner.javaStructNames` prunes them by name, so a program entering no monitor
  is byte-identical), their counts read into `(signed-byte 32)` locals, and the wasm entry of
  the monitor the thread entered last calls nothing. A vector's element was a generic access
  and its count's `+` / `=` a call of the generic arithmetic (wasmtime's guest profiler put
  half the round in those callees: "Profiling trap" of [wasm-int-fusion.md](wasm-int-fusion.md);
  fuel is the oracle). Measured (2026-11-30, wasmtime 51.0.0, `synchronized increment()` 8,000,000
  times under four threads, the loop a plain function; best of nine): P1 1.23 -> 0.83 s and
  the component 1.20 -> 0.82 s against 0.11 s with no monitor, 140 -> 90 ns an entry and its
  exit; fuel 738 -> 373 operators a round. Structures alone 0.87 s, the entry with no call
  another 5%. One thread 8,000,000 times on the JVM 0.79 -> 0.71 s (0.27 s with no monitor,
  65 -> 55 ns); four threads there wait on the host's lock (3.7-5.8 s, as before); the
  interpreter 6.6 s for 1,000,000 either way. Sizes: P1 102,303 -> 99,295 B, component
  105,664 -> 102,729 B, class 124,846 -> 126,119 B.
- **A program that cannot tell a monitor held from one that is not holds none**: until a pass
  reaches a member of `Thread` or makes the server (`JavaClasses.monitors`) `synchronized` is the null test and
  `volatile` any field (`synchronized` methods, no thread: 64,060 / 42,587 B of class / wasm,
  64,015 / 42,581 without, 70,820 / 56,280 holding monitors).
- **`volatile` is an access under one lock** (`%java-volatile`), and the atomics' methods are
  `synchronized`: the JVM backend's globals and slots are plain fields a JIT may read once for
  a loop, and a lock is what the pipeline has to order two accesses.
- **Static initialization in a program that starts threads is the class's own**
  (`%java-init-busy`): a thread asking for a class another initializes waits, the initializing
  one goes on, an initializer that throws still ends the class; on wasm the wait is a
  suspension (`%java-suspending-init`) in an initializer that can itself suspend, the only kind
  another thread can find under way, and any other refuses by name what it did not foresee.
  Rejected: one lock for every class -- an initializer joining a thread that initialized
  another class never ended on the interpreter and the JVM (the corpus's `Loud`).
- **The entry of a program that starts threads** is `%java-thread-main`, which reports what
  `main` leaves uncaught (`%java-thread-ending` with a shutdown hook or a file to delete:
  "deleteOnExit and shutdown hooks", under Files); a thread's body reports in a
  `handler-case`. **The two handlers hold their condition, measured and kept** (2026-11-18):
  with neither, a counter under four threads is 92,394 -> 86,755 B of wasm and 127,038 ->
  120,357 B of class (6%, 5%), 92,850 -> 89,597 B with a `catch` of its own (3.5%); not the
  handlers (0.5 KB) nor the text they read (0.4 KB) but the held condition, which every signal
  site builds. Not holding it needs `%reporting-uncaught` as a form inside a program, where a
  thread ends and the program goes on: a new form on four backends for 3.5 to 6% of a program
  that starts threads.
- **`System.exit` on a started thread** ends the program, the compiled backends at the call;
  the interpreter's exit ends only its own thread (`eval/LispExitSignal`), so the thread the
  program started on is woken to exit, not left in `join`
  (`RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot`).
- **Measured** (2026-11-17, ns a round in a program reaching `Thread`, javac's class / this
  JVM class / wasm): `synchronized` over one object 19 / 50-60 / 90; a `volatile` read and
  write 6 / 24 / 1. Reaching no member of `Thread`, a loop costs what it does without the
  keyword; `Fib`, `WrapInt`, `Sieve`, `WrapLong` are byte-identical.
- **Stated in `deviations.md`**: a `.wasm`'s turns (a loop that never waits and reads nothing
  another thread writes keeps its turn); what is shared with no monitor is the host's;
  `WAITING` while a notified thread retakes its monitor; no handlers asked for `main`'s
  thread; an accumulator's one value; our thread numbers; a class literal as a `synchronized`
  lock ("A class as a value").
- **`getState()` answers `BLOCKED`** (`%java-thread-blocked`): on the host by a mark
  `%java-monitor-enter` sets ONLY when it found the monitor another thread's (set at every
  entry, a thread running `synchronized` blocks would read `BLOCKED` for two stores' time); on
  one stack when the thread is among those the monitor's last exit lets go on. The owner is
  read with no lock: a state is a moment's. Pinned by the corpus's `Turns` (`blocked 2`: a
  thread polls another's state while holding the monitor that one enters).
- **Pinned by** `java-spec.yaml`'s `standalone:` thread cases (so that the corpus program
  starts no thread and keeps the thread-free lowering),
  `JavaSpecE2eTest#aProgramWhoseThreadsAllWaitIsRefusedWhereThreadsTakeTurns` (the two wasm
  legs), `JavaLoweringTest#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes` (the host's forms,
  then the resumable ones) and `#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended`.
- **A member's function called reflectively runs where it awaits** (2026-12-16, o32): the
  `funcall` of `AccessibleObject.use0`, `write0`, `Constructor.make0`, `make1` reaches the
  member functions the lowering wrote (`%v`, `%a`; `%a` or none for a maker; `%bv`, `%ba`
  for a member of the JDK's) and awaits a resumable one, which is then an `async-lambda`;
  `test0` stays a made call and answers at once. They are known by their parameters, not by
  identity: `placed()`'s `byKind` copies the class-object tables after the lowering, making
  those lambdas anew. `Method.invoked` therefore becomes resumable in any program that
  reflects and takes turns (its call of `%jdk-methods` may suspend): the shiori Preview 1
  1,849,874 -> 1,865,089 B raw, 523,799 -> 526,282 gzip -9; the guestbook, mvcfn, yavi
  (both), spring-di and the closed Workers (one thread, no `JavaResumable`) unchanged.
  Pinned by standalone java-spec `a-method-invoked-reflectively-waits-where-threads-take-turns`,
  `a-constructor-called-reflectively-waits-where-threads-take-turns` and
  `a-field-read-reflectively-waits-for-a-class-another-thread-initializes`.
- **Trap: what the lowering tells the analysis of a form is keyed by the form's identity**
  (`JavaResumable.Facts`: a lambda's interface, the interface a `funcall` goes through, a
  lock), so a rewrite of the lowered forms that runs before `JavaResumable.rewrite` tells the
  forms it made anew (`Facts.rewritten`). `objectsAsked` (the class objects made where first
  asked, a program making 64 or more) did not until 2026-12-13: a lambda naming a class was
  then one no interface was known of, which no call reaches and the run time calls
  (`%java-now`), and a thread really waiting in it was refused (`a thread waiting inside a
  method the run time calls`) -- Spring Boot's component, once its server's thread took
  turns, in a bean's instance supplier. Pinned by
  `JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms`.

### In the browser (2026-11-19, k10)

**Invariant: the browser's interpreter starts no Java thread. A whole program that can
start one is handed by `PlaygroundRepl.run` to its `OneStack` -- the page compiles it as
`rontolisp Main.java -o main.wasm` does, but for a fetch and the local zone, which it asks of
the `--native` runner's imports, and runs the module in the engine the image itself runs on,
where its threads take turns ("Resumable bodies" below) -- and a buffer of the Java session
refuses `start()` in words.**

- **The cause.** Web Image has one thread and no stack to switch to: a body runs to its end
  inside `make-thread` (`Target_AsyncRuntime.spawnThread`, [threads.md](threads.md)), so a
  thread that waits, as a pool's worker does for a task, waits for ever. Measured on the
  interpreter (2026-11-19, GraalVM 25.0.5): the pool example of `doc/*/java/index.md` and the
  HTTP client example froze the page; the counter (threads that never wait) printed.
- **The seam**: `PlaygroundRepl.run` hands a program over when `JavaLibrary.startsThreads`
  (its forms name `%java-thread-start`) and the host gave it a `OneStack`, which only the
  `web` bootstrap does (`RontoPlayground.runCompiled`; a JVM host keeps host threads). A Java
  session step runs inside `LispEvaluator.refuseThreads(reason)`: `Exception
  java.lang.RuntimeException: a thread is started only by a whole program in the browser ..`;
  the other picks keep `make-thread`. "Run source" calls `rontoRunProgram` for the Java pick:
  a session only DECLARES a `main`.
- **The module's host** is `BrowserModule`, in the image's JavaScript so that every host of
  the image has it, refusing an import it has not by name before anything runs; standard
  error is on the page (`PlaygroundRepl.page()`). No file, link or preopened directory
  (`path_open`/`path_readlink` ENOENT, `fd_prestat_get` EBADF: `wasmtime run` with no
  `--dir`), so `ZoneId.systemDefault()`'s look at `/etc/localtime` answers nothing where it
  was refused by name.
- **The page's shape** (2026-11-30, k22): `CompileFrontend.Options.pageHosted`, read through
  `runnerFetchAndZone()`: `HostFetchLibrary.processForRunner` and `LocalTimeLibrary`'s runner
  arm, nothing else of `runnerHosted()`; the backend's `runnerFetch`. The compile buttons keep
  the CLI's `-o x.wasm` (byte-identical, a fetch refused). The transport: `.kb/fetch-http.md`,
  "Browser playground". Measured first, the `.wasm` against the `--native` module of the doc's
  programs: the counter (113,459 B) and the pool (375,984 B) byte-identical; the client, a
  `send` alone and two threads sending refused as `.wasm`, the three `rlhttp` fetch imports
  native (734,213 B for the client); a thread asking the zone 311,138 B -> 258,236 B with
  `rltime.local_offset` (the guest reader out); the echo example 333,530 B -> 358,037 B with 18
  `rltcp` imports; a server and its client 9 `rlhttp` server imports beside the fetch's. Not
  the whole runner shape: a page has no socket and cannot listen, and `BrowserModule` refuses
  by name before anything runs, so a program whose socket Preview 1 lets it catch (its
  `SocketException` at the first socket) would be refused whole; the `rontolisp-native`
  feature stays a native executable's.
- **An exit** throws out of `proc_exit`, and wasm exception handling's `catch_all` catches a
  JavaScript exception: the entry's landing ended in `unreachable`, which a threaded program's
  `System.exit` or uncaught exception added to the cell. Once exited, every import throws again
  and the trap is the exit; a cleanup the throw passes through writes nothing.
- **Weighed and not taken**: the interpreter lowering as the wasm backends do -- its
  `async-defun` is a virtual thread a body, so on one thread an `await` of a future nothing
  settled cannot return to the scheduler without a second, resumable evaluator or a
  continuation-passing pass over the core forms (what `WasmAsyncEmit` is to the backend);
  JSPI -- the glue between a promising export and a suspending import is Web Image's own,
  every per-thread state of the evaluator would be swapped at each switch, and not every
  browser has it; one stack -- 11 of the 16 programs.
- **Measured** (2026-11-19, the pool example, a module byte-identical to the CLI's): 4.5 s to
  the output in node, 3.4 to 6.1 s in Chrome, nearly all the compile, against 0.25 s for an
  interpreted hello; a program that starts no thread pays one walk of its forms; the image
  +0.6 to 1.2%.
- **Measured** (2026-11-30, k22): the client example's cell prints `200 application/json` and
  `404` in Chrome in 9.5 to 10.9 s from its first Run (the runtime's start in it), en and ja;
  the image's JavaScript 103,572 -> 108,667 B, its wasm within the spread of three builds
  (56,905,987 to 57,147,801 B, +5 compilation units). Every Java cell of `doc/en` and `doc/ja`
  in node: the client cell (node has no XHR: `fetch: XMLHttpRequest is not defined`) and the
  echo cell (no `unreachable` after its report) differ, no other.
- **What does not run there**, and says why: a server (the interpreter's `IOException`, or
  compiled Preview 1's), sockets (Preview 1's `SocketException`).
- **Pinned by** `PlaygroundReplTest#theJavaPickKeepsItsDeclarationsAcrossBuffersAndRunsAProgram`
  (the hand-off, the session's refusal, the other picks' threads; a JVM cannot run the
  image's route), `NativeFetchTest` (the page's module: the runner's fetch and zone imports, a
  program that never fetches and a listener as the `.wasm`) and `web/playground-check.js`
  (the image from node: the pool example, a sleep and a join with standard input, an uncaught
  exception, an exit in a `finally`, the client example through a stand-in synchronous request
  -- its output, its fields, no user-agent, `arraybuffer` --, the zone under `TZ=Asia/Tokyo`,
  the refusals, a compiled macro; `pages.yaml` runs it before publishing, `./mvnw test` does
  not).

## java.util.concurrent (2026-11-17, j83)

**Invariant: everything of `java.util.concurrent` is Java source over the monitors of
"Threads" -- no primitive, no backend change, no branch for a target: a thread waits on wasm
as it does on a host.**

- **What is there**: `doc/en/java/classes.md`; the atomics, the adders and the accumulators
  are `Number`s ("The decisions"); what a pool is not, `ThreadGroup` and the rest:
  `.todo/k21`. Each member's behaviour is a JDK 25's answer to a probe run on four backends.
- **`Flow` is its four interfaces and `defaultBufferSize()`** (256, JDK 25's answer; no
  `SubmissionPublisher`): what a program reaches it for is a library's types (Spring's
  `OutputStreamPublisher`, `ReactiveAdapterRegistry`), and what it costs a program that names
  none is "A library from the source path", the lambda rule's measurements.
- **`LockSupport` is a permit a thread: an object waited on as any monitor** (2026-12-22; a
  `WeakHashMap` by thread, so `park` waits where `Object.wait` does on every target and one
  thread of a component runs the started threads above it). From the API alone: a permit
  given ahead is taken by the next `park`, there is one at most, an interrupt ends a park and
  stays set, a limit of no time waits for nothing, `park` may return early. A limit is whole
  milliseconds, a part counted as one (`Object.wait(long)`). Why: Spring's
  `OutputStreamPublisher` parks its writer for demand ("java.net.http", a body a publisher
  gives). Pinned: java-spec `threads-are-started-joined-and-hold-monitors` (`parking`, the
  `WASM_CLOSED` leg too).
- **`PriorityBlockingQueue` and `DelayQueue` are a `PriorityQueue` under the queue's monitor**
  (k21, the `queues/` probes of its artefacts): a JDK's of each answered as its `PriorityQueue`
  under the same seeded operations (400 seeds of 120 steps, no difference), so the text,
  the array, which element a removal takes and the heap left are k60's. What is theirs: the
  iterator walks a copy and its `remove` takes the element ITSELF out, the first place holding
  it (`Snapshot`; a PriorityQueue's walk would give an element twice or miss one); a
  `PriorityBlockingQueue` made of a `PriorityQueue` heaps its elements in their own order and
  keeps no comparator (a JDK's answer), of a sorted set or another such queue keeps both; a
  `DelayQueue` made of a collection adds each in turn. A `DelayQueue` asks `getDelay` of its
  head alone: once in `poll` and `remove()` (`NoSuchElementException` where it is not due, as
  JDK 25), once a step in `drainTo`, which stops at the first not due or at its count without
  asking the next; `take` waits on the monitor for the head's delay (`TIMED_WAITING`) and an
  `offer` notifies only when its element is the new head. Spliterators: `NONNULL | SIZED |
  SUBSIZED`, and `SIZED | SUBSIZED` for a `DelayQueue`, a JDK's. Pins: `priorities` of
  `locks-latches-queues-and-executors-hand-work-between-threads` (`Due` notes each
  `getDelay`). `Timing.await` and `DelayQueue` round a wait by `Timing.millis`, which holds a
  wait of `Long.MAX_VALUE` nanoseconds below where adding to it wraps: `poll(Long.MAX_VALUE, ..)`
  of an empty queue was an `IllegalArgumentException` of a negative wait.
- **A `Timer`'s schedule of a `Date`** (k21, `timer/` probes): a time past runs at once and a
  fixed rate from it runs the times it missed at once; the period is refused before the time,
  the time (`Illegal execution time.` below 0, also a delay whose end runs past a long) before
  the timer and the task. A fixed delay's run is for the time it STARTS -- its due time and the
  whole milliseconds it is late -- and the next a period after that; a fixed rate's and a
  single run's for the time they were due (`TimerLate.java`: a run kept 400 ms late by a busy
  thread; the library answered the due time for a fixed delay too until 2026-11-30). A time or
  a period far ahead is held at `Long.MAX_VALUE / 4` ns ahead (`TimerTask.FAR`), since the table
  compares two times by their difference. Pin: `dates` of
  `a-scheduled-pool-and-a-timer-run-tasks-at-their-times`.
  `AtomicMarkableReference` and `AtomicStampedReference` (l86; probes): every
  member under the object's monitor, as `AtomicReference`'s; the reference compared by
  identity; a weak compare-and-set fails only where the strong one does (a JDK's may fail
  spuriously, which no probe shows). Pinned: `threads-share-concurrent-collections-and-completable-futures`
  (`setsDequesAndCounters`: four threads' 2,000 compare-and-sets of a stamp).
- **The classes a JDK synchronizes hold their monitor**, `StringBuffer` too
  (`JavaIntrinsics.guarded`), a thread-free program paying the overrides alone (`Sb`: +932 B
  of class, +227 B of wasm); javac refuses `Map.super.m()` in `Hashtable`, whose superclass
  already has the interface (`theLibrarysSourceIsJavaAJdkCompiles`).
- **A field updater holds the NAME of its field** (`JavaLowering.fieldUpdater`, where the call
  is lowered), not a number counted there, which a session's next buffer would not find (the
  session test's `up`). **A swap is ONE volatile access** (`%field-swap`), atomic beside a
  plain write: an updater synchronizing on itself or on the object would lose a write made
  between its read and its store. Rejected: accessors as lambdas held by the updater -- a
  `funcall` of a value the resumable analysis knows no interface of reaches every lambda of the
  program (`JavaResumable`, "FUNCALL"). A swap compares as `==` does, so `compareAndSet(o,
  1000, 5)` on an `Integer` field succeeds (two boxes of one value are one object) where a
  JDK's two boxes differ (`Updaters3.java`). **What `newUpdater` refuses is a JDK 25's, in its
  order, thrown where the call runs** (`java.util.concurrent.atomic.Fields`; 49 calls asked):
  no field of the name in the class itself (`RuntimeException` holding a
  `NoSuchFieldException`), another type (`Must be integer type`, `Must be long type`; a
  reference updater's `ClassCastException`), not `volatile` (`Must be volatile type`),
  `static` (`IllegalArgumentException`, no message); a wrong object or value is a
  `ClassCastException` with no message, a JDK's answer to a raw type. Refused by name when
  lowered, where a JDK throws when it runs: a name that is no constant, anything but class
  literals. Class names are a JDK's
  (`AtomicIntegerFieldUpdater$AtomicIntegerFieldUpdaterImpl`). **A field the caller may not
  reach** (k21, `updaters/` probes, two packages) is a JDK's `RuntimeException` holding an
  `IllegalAccessException`, right after the field is found and before its type, `volatile`
  and `static` are asked, by reflection's rule (`JavaLowering.reflectiveDenial`): a private
  field from its top-level class alone (nestmates), any other from its package, or where its
  class is public -- a protected or an interface's member class counts -- a public one, and a
  protected one from a class UNDER its class: a class nested in that one, an anonymous one
  too, is refused, though the language lets it read the field. The words: `class C cannot
  access a member of class D with modifiers "<Modifier.toString>"`, or `with package access`.
  A protected field of another package's class reached so is reached through instances of
  the class that made the updater alone: its key is the accessor `%by%` that class, whose arm
  answers `null` with a `NullPointerException` and another object with `Class C can not
  access a protected member of class D using an instance of E` (a JDK's words, capital C).
  `newUpdater` through a static import is the call by the class's name
  (`JavaLowering.importedUpdater`); a program with neither is byte-identical (`Upd2.java`).
- **`invokeAll` with a limit hands a task over while time is left** (asked of a JDK): nothing
  runs for a limit of zero or less, and what is open when the limit or an interrupt ends the
  wait is cancelled with its thread interrupted. `Thread.join(Duration)` of zero or less, or
  of an ended thread, leaves an interrupt for the next wait; of a thread not started it is
  `IllegalThreadStateException: Thread not started`.
- **A `StampedLock`'s stamps are a JDK 25's numbers, read from its answers** (the 127th reader
  on is told 382), and so are its conversions, its interruptible members' answers and its
  views' names. Not a JDK's: no thread is preferred, so readers arriving for ever keep a writer
  out.
- **A `Phaser`'s tree is counted under its root's monitor.** Measured against a JDK:
  `arriveAndAwaitAdvance` answers the thread whose arrival ended the phase the NEXT phase's
  number even when the tree ended -- which thread that is moves with the load, so the corpus
  masks the bit and asks it of a phaser of one party; `getPhase()` of an ended tree is the next
  phase with the sign bit, of a forced end the current one. The documentation's reading, not
  asked of a JDK: a party registering when every other has arrived waits for the next phase.
- **A pool's hooks cost only a program that declares one** (`JavaEmitter.Context.declaresBelow`;
  `afterExecute` needs a catch of every exception around each task): a fixed pool running four
  tasks is 226,375 B of wasm / 278,314 B of class with no hook, 239,533 / 317,014 with an
  empty `afterExecute`. `terminated()` runs outside the monitor on the thread that finds the
  pool shut down and its last worker gone (a JDK's order, probed).
- **A callback of the library is an interface of its own, never `Runnable`**: a call through
  an interface reaches any class or lambda of it, so `Timetable`'s end as a `Runnable` reached
  every task and took a scheduled pool running one task from 250,061 to 348,553 B of wasm; as
  `Timetable.End`, 252,774.
- **A stage is made by `newIncompleteFuture()`** (k01), so a subclass decides what its stages
  are; what `copy()`, `minimalCompletionStage()` and `failedStage` answer was asked of a JDK.
  Not a JDK's: `defaultExecutor()` answers `Common.pool()`, not `ForkJoinPool.commonPool()`'s.
- **The pools of one thread are behind a wrapper** named as a JDK's: `instanceof
  ThreadPoolExecutor` is false, as on a JDK.
- **A task at its time is `rontolisp.internal.Timetable`** (a scheduled pool's, a `Timer`'s).
  A JDK's pool of two idle threads gave sequential tasks to its threads in turn when quiet and
  one thread two in a row under load, so no test asks which thread runs a task. **A thread of
  the table reads the clock ONCE a round**, for whether the soonest task is due and how long to
  wait: read twice, a task whose time came between the readings was neither taken nor waited
  for (a pause of 0 to -2 ms is `wait(0)`, below that a negative `wait` throws) and the program
  never ended, on every backend -- the "lost wake-up" of
  `a-scheduled-pool-and-a-timer-run-tasks-at-their-times` on the interpreter, not the park,
  monitor or condition-variable path (13 and 26 of 96 copies left waiting, 0 of 384 with one
  reading).
  Every other timed wait in the library tests `left <= 0` on the reading it waits by.
  `JavaSpecE2eTest#aTaskWhoseTimeComesBetweenTwoReadingsOfTheClockRuns` forces it: the
  interpreter's `%nano-time` answers a millisecond later at every reading.
- **A pool is a core size, a most size, a queue and a handler**, as a JDK's; the queue is the
  program's own object, used under the pool's monitor the workers wait on, so a task put into
  `getQueue()` waits for the next `execute`. The refusals' messages are a JDK 25's
  (`corePoolSize must be non-negative` ..).
- **A monitor the library wakes with `notify()` has one kind of waiter**: `notify()` takes
  the OLDEST waiter (`%java-monitor-notify`; a rested worker's ticket among them under
  `--optimize=closed`), so `execute`'s notify, with a thread in `awaitTermination` on the pool's
  monitor ahead of the idle worker, woke that thread and the task never ran -- on every backend
  (a JDK runs it at once; `closed` refused the program). `awaitTermination` waits on the list of
  workers, `over` written under both monitors. The other `notify()`s (2026-12-08):
  `ReentrantLock`'s (only threads taking the lock wait on it) and `Waiting`'s (a ticket a
  thread); every other monitor is woken by `notifyAll()`. Cost (2026-12-08, the o07
  artefacts' `Pools.java` / `Wake.java`): +166 / +108 B of wasm at `closed`, +170 / +122 at
  `size`, +378 / +330 at the default, +93 / +78 B of jar; an `Object` of its own and a
  `synchronized` reader of `over` cost +373 / +369 at `closed`. Programs naming no pool and the
  Spring Worker byte-identical. Pinned by
  `a-pool-s-idle-worker-is-the-same-thread-until-its-time-is-up` (`main` in `awaitTermination`
  before the worker goes idle).
- **What depends on a `CompletableFuture` runs in the order a JDK runs it, measured**: of the
  future set first, the dependent added LAST first; of a future one of those sets, right after
  it, the one added FIRST first (`d3 e3a d2 e2a e2b g1 g2 e2c d1 e1a e1b`); a stage of two
  futures is one dependent added to both where the stage is asked for (`q1 all combine2
  combine1`).
- **`ForkJoinPool` is a thin layer over a `ThreadPoolExecutor`** that grows a daemon thread
  whenever none is free, and the joining thread runs a task no thread took, so `left.fork();
  right.compute() + left.join()` needs no second thread. Not a JDK's: the parallelism is a
  number answered (2, 1 for the common pool: there is no `Runtime`), no work is stolen, and an
  exception is thrown again as it is where a JDK, when another thread ran the task, throws a
  new one holding it -- made by reflection, which the subset has none of.
- **A member that never waits calls nothing that can** (a rule of the library's source:
  `offer(e)`, `poll()`, `tryLock()`, `add` have bodies of their own, `Bounded.insertNow` beside
  `insert`; a program's callback, as `CyclicBarrier`'s action, runs with the monitor given
  up). A `synchronized` region is held across a suspension once a call in it can REACH a wait,
  and through an interface one such member makes every region calling it one: sharing a body
  with the waiting member put 30 regions of the corpus's `Handing` in that set and the
  functions to lower twice from 18 to 49% ("A thread suspended and resumed" below). Pinned by
  `JavaLoweringTest#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended`.
- **What the concurrent collections cost in place of `synchronized`** (2026-11-22,
  `examples/java/shop`'s `Ledger`, 325,507 B as a component): `AtomicLong` +1,126 B,
  `CopyOnWriteArrayList` +7,556, `ConcurrentHashMap` +23,083, mostly resume bodies (it extends
  `AbstractMap`, whose `equals` loops, so every `equals` it reaches turned resumable); all
  three +10.0%, 335,071 B once a loop around a map's `put` takes no turn ("What made functions
  resumable that cannot suspend"); a `ConcurrentLinkedQueue` for the list no cheaper. A
  servlet program holds the container's map already: there a `CopyOnWriteArrayList` costs the
  most (`.kb/servlet-httpserver.md`, the guestbook: +66 KB).
- **A lock is a monitor's protocol, not a monitor**: each thread waiting on a `Condition` has a
  ticket of its own, so `signal` wakes the longest waiter and is not lost between the lock
  given up and the wait; a read-write lock's `tryLock()` goes ahead of the waiting writers, as
  a JDK's does.
- **A pool's workers are named as a JDK's** (`pool-3-thread-2` in the corpus replaces a worker
  a task's exception ended). **A worker that ends leaves `workers` in the monitor hold that
  decides it** (k54): leaving later, an `execute` in between counts it, queues the task and
  wakes nobody, and the task never runs -- 300 tasks in a row on a pool of no core thread
  stranded 76 on the interpreter and 70 on the JVM, 0 on both wasm targets (whose threads take
  turns) and under the JDK. `locks-latches-queues-and-executors-hand-work-between-threads`
  runs 200 such tasks on two pools.
- **`ConcurrentHashMap` keeps the order a JDK 25 walks it in, derived from outputs alone**
  (rule 2 of the provenance file: no source was read; probes and differential runs: of 80 seeded runs of 300
  random operations, 52 print the JDK's walk at every step, the other 28 first depart where a
  chain holds nine keys or more in a table of 64 or more; 17,396 steps identical). The rules
  are the class's header; unlike a `HashMap`, a new key goes to the END of its chain and the
  table doubles when the count REACHES three quarters (12, not 13). Not kept, as for a
  `HashMap`: a chain of more than eight keys in a table of 64 or more (a JDK's tree, whose
  order after a removal depends on its shape).
  **The first table of `(capacity, density[, threads])`** is the power of two at or above
  `1 + max(capacity, threads) / density` (two arguments: one thread), measured 2026-12-07 on
  516 rows of 14 capacities x 5 densities x 6 thread counts, by the order a key of one
  remainder walks in (`.todo/artefacts/o04-webmvc-fn-on-spring-framework/probes/Chm.java`);
  a density not above zero, NaN or a thread count below one is `IllegalArgumentException`.
  The two-argument constructor ignored the density before. Spring's `ConcurrentLruCache`
  makes `(16, 0.75f, 16)`. Pinned: java-spec `threads-share-concurrent-..` (`sized`).
- **What a program can tell of a JDK's messages, measured**: a cancelled `CompletableFuture`'s
  `join` / `get` throw a NEW `CancellationException`, the member's name its message and the
  cancelling its cause; a stage's own exception and one taken over are held in a
  `CompletionException`, one given to `completeExceptionally` as it is; `allOf` fails as the
  first given that failed; what a handler throws is `Exception: <class> thrown from the
  UncaughtExceptionHandler in thread "<name>"` after an empty line.
- **A program that sets no handler holds no catch of every exception** (`Thread.body` calls the
  `Guarding` interface, whose one class the setters make: "Lowered as far as the program
  reaches"); `InheritableThreadLocal` likewise.
- **A library enum needs `java.lang.Class`**: javac's `valueOf` of an enum calls
  `Enum.valueOf(Class, String)`, which the library's compile under a JDK needs, and this front
  end types every signature it reads ("A class as a value").
- **A compact source file brings the three packages** (`LIBRARY_PACKAGES`).

### A thread suspended and resumed: the two leads measured (2026-11-17, j83)

The second lead is made ("Resumable bodies" below; its first step, "The regions a suspended
thread can hold"); the first waits for wasmtime: re-measure its three conditions, and the
component threads' one, on each wasmtime the project moves to.

- **Wasm stack switching cannot be used** (wasmtime 49.0.0, and 51.0.0 on 2026-11-22, a WAT probe).
  The three conditions: off by default (`-W stack-switching=y`); x86-64 Linux and macOS only,
  with the compiler's inlining off (aarch64 and Pulley unsupported; the native outputs target
  `macos-aarch64`); A COLLECTION WHILE A CONTINUATION IS SUSPENDED ABORTS THE HOST up to 49.0.7
  and holds from 50.0.0. An exception thrown in a continuation reaches the `try_table` around
  its `resume`.
- **The component model's threads pass the collection, not the default** (x86-64; wasmtime
  49.0.0, and 51.0.0 on 2026-11-22; the probe, a WAT file,
  which wasm-tools 1.263 parses only under `WAST_STRICT_COMPONENT_INDICES=0`). Under `-W
  component-model-threading=y` a component's threads are fibers of the host, the switch
  `thread.suspend-then-resume` (`suspend-then-promote` traps `cannot block a synchronous task
  before returning`); A COLLECTION WHILE A THREAD IS SUSPENDED HOLDS under each collector; a
  switch is 0.55 us, a `cont` switch 0.1 us, the futures' hand-over 2.2 us. Not made: without
  the flag the component is refused at load, so `wasmtime run` / `serve` could not run a
  `--component` output; a `--native` output is a core module and keeps the resumable lowering
  anyway; aarch64 unmeasured. Re-measure the flag's default alone: then a component's thread
  can be a host thread, its scheduler a switch, and no function of a component is lowered
  twice.
- **A JS host's own stacks (JSPI): weighed and not made** (2026-12-08,
  `.todo/o05-java-threads-on-a-js-hosts-own-stacks-jspi.md`). A thread a stack of its own
  lowers nothing twice, so its module is closed's ("One thread" below) plus the per-thread
  state saved at every park. Closed takes every Java Worker example but `hello-jdbc`
  (`--host-sockets`: resume bodies 34,054 of 631,146 B), so JSPI shrinks only what closed
  refuses. Raw B at `size` against closed: java-spec's `Turns` 294,191 / 192,527,
  `Handing` 536,963 / 342,688, `Sharing` 580,687 / 463,613, `Waits` 166,721 / 142,677,
  `Timed` 242,878 / 216,415 (`--no-wasi --host-timer` against `--no-wasi`); the served
  `server` 638,871 / 598,760 and `servlet` 899,037 / 824,748 (`--host-timer` against none);
  a Spring program 10.9 / 5.6 MB. A request waiting for another is no Worker's pattern (a
  request reaches any isolate). Its other gain is no size: overlapping calls, where the
  glue's queue holds every request behind one's fetch.
- **Resumable bodies: how much of a program would be lowered twice**, counting the functions
  that can reach a point where a thread is suspended (`--dump-ir`, five programs). A monitor's
  entry has to count: a thread suspended in `wait` still holds every OTHER monitor it entered.
  With it, a program over the concurrent library has 40 to 47% of its functions resumable;
  without, 2 to 16%. What decides it is whether a `synchronized` region can be held across a
  suspension, which the closed program answers per region (no call in it reaches one -- every
  atomic, every `ConcurrentHashMap` member).

### The regions a suspended thread can hold (2026-11-18, j89)

**The analysis brings the functions to lower twice back to the ones that reach a wait, a
sleep or a yield, in six programs of seven; the seventh is decided by how well a function
value is typed, which the IR does not tell and the lowering does.** The lowering was
therefore worth making ("Resumable bodies" below).

- **Measured** (2026-11-18, `held/held.py` over `--dump-ir`: a region is held when its body
  reaches a sleep, a yield, an entry that may block or a wait on another lock; a bounded
  buffer, `examples/java/shop` and the corpus's standalone thread programs): no region is held
  but in `Sharing` (0 .. 55 of 168). Resumable, from the unsound to the sound reading of a
  call through a function value (not followed .. every lambda of its arity): where the two
  meet, 1.5 to 18% of a program's functions, against 9 to 55% when every monitor's entry
  counts; `Sharing` 42 .. 425 of 853.
- **`Sharing` is not answered by the IR.** Its 425 come from one place: a
  `CompletableFuture`'s dependents are lambdas called through a local or a field, in the IR a
  `FUNCALL` of an unknown operand reaching every lambda of one parameter, a thread factory's
  among them. The lowering knows the interface of every lambda and every such call, so the
  analysis belongs in `JavaLowering`, beside `Effects`; interface precision is not enough for
  `Sharing`: the lambdas handed to each parameter are needed (`flow`: 34 of 492; "Resumable
  bodies").
- **The component runs a suspended body** (by hand, `async/`): a bounded buffer of two
  `async-defun` bodies, an `unwind-protect` and a `handler-case` across the awaits, prints
  what the interpreter and the JVM print. A resumable call that does not suspend costs 35 ns
  on Preview 1 (a settled future made and read) and 90 ns on the component (the frame). A
  thread's wait needs a future the PROGRAM settles: the component's `%future-new` is one, and
  Preview 1 runs the component's machines for a module naming it
  ([async-await.md](async-await.md)). Trap: `(await (wait-for 0))` is no yield -- on the
  component a timer of 0 ms is settled when made and the await never suspends, so a loop
  polling with it never lets another body run: the interpreter and the JVM end, the component
  does not (`async/spin2.lisp`).

### Resumable bodies (2026-11-18, k00)

**Invariant: on wasm a program that starts threads is lowered with every function a thread
can be suspended in as an `async-defun` and every call of one as an `await` (`JavaResumable`,
where a wasm target reaches `Thread.start()` or the HTTP server); a thread that cannot go on
awaits a future of its own, and the thread the program started on settles the futures of the
threads that can, the one waiting longest first (`java.lisp`'s `#+rontolisp-wasm` "threads").**
The interpreter and the JVM keep host threads. Preview 1 runs `WasmAsyncEmit`'s frames,
`asyncMode` being on for a module naming `%future-new` ([async-await.md](async-await.md),
"Preview 1").

- **The analysis**, a fixed point over the calls (`JavaResumable.Census` is what a test and
  these notes read; `-Drontolisp.java.resumable=FILE`, a switch of the JVM running the
  compiler, lists each resumable function with its first reason, `-Drontolisp.java.flows=REGEX`
  what values may be): a function is resumable when it reaches a SUSPENSION -- a sleep, a
  yield, a wait, a loop's turn, the entry of a monitor whose lock may be a region's held across
  a suspension ("The regions a suspended thread can hold"; `Lock.mayBe`: a `final` field made
  by `new C()` holds exactly a `C`, which no other such field holds, so the `new Object()` a
  program sleeps under is no library class's `this`; with `<>` or type arguments too, the
  class named where the field is (`lockOf`, 2026-12-07: Spring's
  `AbstractRequestAttributes.requestDestructionCallbacks`, a `new LinkedHashMap<>(8)` held
  around a `Runnable.run()`, made every `Hashtable`'s and `ConcurrentHashMap`'s entry a
  suspension; the 24 programs of the o04 corpus byte-identical). What the listing showed of a library
  written without it: [webmvc-fn-lite.md](webmvc-fn-lite.md), "Written for the compiler".
- **A round walks only the functions whose readings changed** (`JavaResumable.settle`). A walk
  registers what it reads -- what a variable, a slot or a block may hold and what a function
  answers (`Flow.readers`, `slotReaders`), what a callee reaches and a dispatcher's calls of its
  receiver (`Node.readers`), the held regions (`entering`) and locks (`locking`) -- and a change
  marks its readers (`dirty`), walked in the functions' order: the rounds find what rounds of
  every function find, in the same order. The suspension walks store no value and register no
  read of one: the flows are settled. A census asked for (a test's, `-Drontolisp.java.resumable`)
  checks each fixed point with a walk of every function (`Census.unsettled`, zero over the
  corpus in `#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended`): a read not registered
  is a function not walked again. The listing's reasons are as unsteady as before: `held` is an
  identity set, so the region an entry is said to wait for changes from run to run.
  Measured (2026-12-18, the Spring Boot example's component, 58,674 functions and lambdas): an
  analysis visited about 63M forms (38 walks of every function, 1.66M each), now 16.2M (flows
  5.8M, suspensions 7.1M, the two marking walks 3.3M); JFR samples in `JavaResumable.analyse`
  9,668 -> 1,735 a build (with "The analysis runs once" below), `Java.read` 17,324 -> 9,917, the
  compile 28,914 -> 21,666. The component, the 32 programs of the corpus (the Java examples, the
  Workers, spring-di as a component) and the example's Worker byte-identical.
- **A function value reaches only the lambdas handed to the parameter it is** ("What a receiver
  may be"). Reaching every lambda of its interface, `Sharing` had 395 resumable of 853 and 49
  regions held (one resumable `Function` made `ConcurrentHashMap.compute`'s region held, and so
  every member of the map and every `equals` resumable), against 103 and none.
- **A loop's turn.** Threads take turns only where they suspend, so a loop only another thread
  ends would turn for ever (2 of the 16 programs) and one that never ends would hold the others
  (the corpus's daemon `while (true) counter.incrementAndGet()`). A loop outside every region
  gives a thread that can go on a turn once in 1,024 (`%java-suspending-turn`; not while its
  thread holds a monitor, so a turn holds no region) where another thread's write can end it or
  keep it going (`JavaResumable.turning`): never when its own progress ends it (`bounded`: a
  conjunct of its test asks for more of an iterator its body takes from, or keeps below a bound
  a counter only the loop raises by a constant step); in the front end's library only where its
  test reaches, through any call, a synchronization action the program wrote (its `volatile`s
  and monitors keep its own state, and where it waits it waits: "A member that never waits
  calls nothing that can"); else where its test reaches one (a `volatile` access, a monitor's
  entry, the interrupt's test) through any call, or its body by name and the loop does not
  decide its end (`decided`: its test and exits read only locals and pure operations
  (`Node.pure`), the locals assigned in the loop only from such values, outside every region and
  under such tests, and the test or an exit reads one the loop assigns). A class's
  initialization runs once: no synchronization action. Nor is the making of what a `throw`
  throws (`throwing`): the throw goes whatever it reads, so the log writer an `SQLException`'s
  constructor reads gave every JDBC row loop a turn and its chain up to the servlet
  container's dispatch resume bodies (`jdbc-spin-postgres.md`, "Compiled by rontolisp"; the
  shiori 150 -> 148 resumable, 4,046,877 -> 4,036,565 B; guestbook, mvcfn, httpbin, shop
  byte-identical; pinned by `Census.rowed` in
  `JavaLoweringTest#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended`). The loops that
  keep their turn: `deviations.md`.
- **The forms** are as `JavaResumable`'s comment states; a function the run time calls (a
  `#'function`, a lambda the lowering wrote) is called where nothing awaits, so a resumable one
  is wrapped in `%java-now`: its value if it ended at once, else a refusal by name (a
  `synchronized toString()` under `String.format` works while no thread holds the monitor).
- **The scheduler** (Lisp; `start()` returns before the new thread runs) gives turns at the
  program's end while a thread that is no daemon lives, sleeping to the soonest time; with none
  that can go on and no time the program is stuck: `%java-stuck`, a message and the status 1,
  where a JDK waits for ever. A monitor or a class the analysis called free that a suspended
  thread holds is `%java-unforeseen`, never gone on from.
- **Measured** (2026-11-18, wasmtime 49.0.0, Preview 1, one stack -> resumable): `Handing`
  417,378 -> 711,585 B, 113 of 578 resumable (the +71% its `main`, 85 KB as a resume body),
  114 -> 140 ms; a program starting no thread byte-identical. A call that does not suspend costs
  88 ns resumable, a hand-over by `wait` / `notify` 2.2 us (400,000 in 0.9 s, a JDK 25 4.9 s).

### What k07 measured and made of the resumable lowering (2026-11-19)

- **A loop whose one suspension is its turn is a function of its own** (`JavaResumable.turns`):
  a `lambda` runs the innermost such `while` until its slice is spent, a `while` around it
  awaits `%java-suspending-turn`, and an exit of a block around the loop is answered as a
  number and a value. On a synchronized counter under four threads (0.95 s on one stack) a
  resume body took 2.50 s, every plain shape 1.55-1.67 s, a lambda that never turns (the bound)
  1.65 s: a resume body keeps no number unboxed, and the
  backend's fusions kept between suspend sites could give no more than the bound, so the
  simplest shape: 1.43-1.65 s, 1.8 KB a loop (`Monitors`: lambdas +14.3 KB, resume bodies
  -2.7 KB). The rest of the counter's 1.5 s is the monitor.
- **What a suspend site costs**: no lowering of the front end's can help (a Java method's locals
  are what they are); the backend stores a local bound once behind its write rather than at every
  site ([async-await.md](async-await.md), "What a suspend site costs": `Handing`'s `main`, 65
  sites, 61,924 -> 24,497 B on 2026-11-30).
- **Loops that keep their turn: decided, kept as stated in `deviations.md`.** Widening the rule
  ("A loop's turn") is paid in functions lowered twice (a turn in every enhanced `for`:
  `Handing` 153 resumable against 113), not in the loop (2 us in 1,024 rounds), and no rule
  found tells a loop reading a plain field another thread writes from one that does not. A
  daemon turning for ever keeps no component from ending or serving (below).
- **What the analysis reads coarsely, and what is refused: decided, kept.** A lock known by its
  static type and its `final` field, anything the flow does not follow: the corpus holds no
  region and no entry that may block but in the program sleeping in a monitor
  (`#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended`), so precision buys nothing
  measured. Threads that all wait end the program (a JDK waits for ever: no test can hold on
  that, and the program is told why); `%java-now`'s refusal needs a wait in the run time's own
  printer; a Java file with no `main` that a Common Lisp program loads is refused on wasm where
  it starts threads: nothing would give the turns.

### What made functions resumable that cannot suspend (2026-11-22, l34)

**Invariant: what is lowered twice is what a thread can be suspended in, and the analysis,
not a library rewritten around it, keeps out what cannot be.** The shiori had 1,706 of 6,049
functions and lambdas resumable from five roots that feed one another (each alone under 1%,
all five 1,706 -> 234); a later shiori showed a sixth:

- **`Properties.load(Reader)` holds the table's monitor across `Reader.read%v`**, so through a
  socket reader every entry of a `Properties` could block, and with it `%string` / `%equals` /
  `%hash` and every caller of a map. A JDK 25 holds it too (measured: another thread's `put`
  waits out a `load` whose reader sleeps, as it waits out `forEach`, `compute*`, `merge`,
  `replaceAll` calling out; `store` and `list` call out without it), so `load` keeps it and
  reads only what its reader may be; `PropertyResourceBundle` reads its text first.
- **A hand-written `while (it.hasNext())`** turned through the dispatcher wherever an iterator
  synchronizes: it is a walk ("A loop's turn").
- **A `funcall` the lowering writes for the run time** (`Class.isInstance`, `Method.invoke`;
  `JavaEmitter.Context.madeCall`) reaches no lambda of the program.
- **A lazy class's initialization synchronized "by name"** (`Thread.currentName()` for its error
  writes a `volatile`): it runs once, so it gives no turn (`JavaResumable.initializes`).
- **A body synchronizing by name turned any loop** (`shop` 32 of its 37): bounded and decided
  loops take none.
- **The library's own loops turned on its own state** (`ZoneChanges.placed` reading a
  `volatile` cache, through YAVI's conversions 1,537 functions): a library loop turns only
  through what the program wrote.

Where no class under a value's class type declares `equals` / `hashCode` / `toString`,
`objectMethod` has the run time answer it (`runTimeAnswers`, on every backend):
`clazz.equals(HttpServlet.class)` reached `Properties.equals` (15 resumable functions of the
guestbook).

**Measured** (2026-11-22, wasmtime 51.0.0; component): the shiori 5,398,215 -> 3,719,642 B,
1,706 -> 234 resumable (resume bodies 2,171,995 -> 378,944 B), its `--native` executable
93,238,896 -> 38,796,784 B built in 332 -> 75 s, `wasmtime serve` compiling it in 193-198 ->
1.8-1.9 s, a request's time within a round's spread; `examples/java/mvcfn` 65 -> 16 of 1,787,
`examples/java/guestbook` 98 -> 17, `examples/java/shop` 37 -> 5. Pinned by
`JavaLoweringTest#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended` (a program of each
rule) and the corpus's `Turns`, whose daemon spinning on an atomic is why a decided loop must
move (else it gets no turn and the program never ends on either wasm target).

### What a receiver may be (2026-11-23, l47)

**Invariant: a dispatcher called on a receiver reads only the arms of what the receiver may
be -- the classes `new` made of it and the lambdas written --, and what a value may be is
found before what may suspend; anything the analysis does not follow may be anything, and a
call on it reads every arm.** Else a reader or a stream read through its abstract class
reaches every socket of the program: in a JDBC program any read of any stream suspends.

- **What a value may be** (`JavaResumable.Flow`, a fixed point of its own): the lambdas written
  and the structures a constructor makes, through calls' arguments, locals, slots, static fields
  and answers (a parameter answered as handed, as by `Objects.requireNonNull`, is each call's
  argument). Anything else may be anything: a literal, an array's element, a call of the run
  time, the parameters of a lambda the run time calls or of a function named as a value, a slot
  named quoted (a field updater).
- **One slot for every instance, not one per place an instance is made**: a function is lowered
  once, awaited or not, so one `InputStreamReader` of a socket makes `InputStreamReader.fill()`
  resumable for every reader; slots per place would buy nothing until a function is lowered once
  per what its receiver may be.
- **Flows first, then suspensions**: in one fixed point an arm read while a receiver was still
  nothing (so every arm) stayed read -- the shiori 213 resumable against 168.
- **A call reading only arms that do not suspend reads the dispatcher's value only where the
  dispatcher forwards** (each arm a call in its tail). One that does not -- an arm inlined
  with a monitor a suspended thread may hold, as `StringBuffer`'s members are once a region
  whose lock may be a `StringBuffer` is held across a suspension -- is awaited by every call
  (`awaitedWhole`), and the suspension fixed point runs again. Spring's `@EnableWebMvc`
  reached it (`VersionRequestCondition.compareVersions` on `Comparable.compareTo`; the
  compile refused with `a dispatcher that awaits, called where nothing awaits`). A program
  that compiled before is byte-identical (the 17 Java examples, 2026-12-10). Pinned by
  java-spec `threads-wait-for-one-another-again-and-again` (`compared`).
- **The analysis runs once**, on the pass whose classes settled (`JavaLowering.resumed`): after
  every pass it cost the shiori's compile some 18 s, once 2.4 s. Not on a settled pass lowered
  again for its annotation classes (`ANNOTATIONS_BASE`), which the rebuild check now precedes:
  the Spring Boot example's component ran the probe and the rewrite twice (2026-12-18).
- **The rewrite's analysis starts from the probe's** (`JavaResumable.Seed`). The probe
  (`jdkSuspending`: each arm of `%jdk-methods` a function, the tables not yet `segmented`) reads
  no less precisely than the program split, so its values of what both programs share -- a
  `defun` or a lambda by form identity (a dispatcher's arms with it), locals and blocks by form,
  slots and statics by name -- are below the split program's least fixed point, and the flow
  walks only add. What reaches a suspension (a function's statuses, held regions, locks) is
  seeded only when the split program's values came out equal to the probe's on every function
  both name and every shared cell (`flowsAsProbed`; else `Census.seeded` 0): the suspension
  walks are not monotone in values -- a receiver found to be a class reads that class's arms,
  one found to be nothing reads every arm; a lock exactly a `ReentrantLock` is a region. The
  probe's snapshot is taken before its marking walks (its `awaitedWhole` are its own). The
  first reasons are the probe's (the listing's `why`s differ from an unseeded run's, the
  resumable set and every other line not; a first reason changes from run to run anyway, as
  `called` walks an identity set of lambdas). A census asked for analyses the program from
  nothing too and compares census but its reasons and the rewritten forms (`Census.apart`,
  empty over the corpus and `Census`; `Reflected` seeded) in
  `JavaLoweringTest#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended`.
  Measured (2026-12-19, the Spring Boot example's component, 58,674 functions and lambdas, 58,631
  seeded): the rewrite's analysis 16.16M forms visited -> 6.94M, rounds 17 + 19 -> 10 + 11,
  walks of a function 314,565 -> 118,522; the probe's unchanged (16.26M); the rewrite's
  `JavaResumable.analyse` 8.0 -> 5.4 s (median of 3, a loaded machine); the heap after a GC at
  most 3,454 -> 3,677 MB (the probe is let go of once its statuses are seeded). The component,
  the example's Worker and the 32 programs of the corpus byte-identical.

**Measured** (2026-11-23, wasmtime 51.0.0; component): the shiori 4,155,515 -> 4,071,814 B, 251
-> 168 resumable, resume bodies 367,779 -> 267,156 B; with one
`settings.load(new StringReader(..))` in `main` 6,095,503 -> 4,078,053 B, 2,033 -> 168; its
compile 79-86 -> 65-68 s; the other examples byte-identical. What stays resumable in the shiori
waits: the driver's socket reads and connects, a loop polling a concurrent object in its test
(`Database.take()`'s `pollFirst()`), the pool's and the server's waits. Pinned by
`JavaLoweringTest#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended` (`Properties.load` of
a `StringReader` and of a `BufferedInputStream` over a stream a function answered, beside a
socket read through an `InputStreamReader`: none resumable, no region held).

### A lock no suspended thread can hold (2026-11-23, l48)

**Invariant: a `ReentrantLock` taken by `x.lock(); try { .. } finally { x.unlock(); }` is a
region as a `synchronized` block is: its `lock()` waits only where a region whose lock may be
the same object is held across a suspension, or such a lock is taken where no `try` gives it
back; otherwise it takes the lock at once, and the run time checks that it did.** On one stack
a `lock()` waits only for a holder suspended while it holds the lock.

- **A region** (`lockRegion`): a `lock()` statement followed by a `try` whose `finally` is that
  lock's `unlock()` alone, the lock read the same way at both ends (a local the `try` does not
  assign, a `final` field) and a `ReentrantLock`'s own (by name, or on what the flow finds a
  `ReentrantLock` and nothing else). Any
  other `lock()`, every `tryLock()` and `lockInterruptibly()`, is taken where no `try` gives it
  back. A region is held when its `try` reaches a suspension that keeps the thread's monitors, a
  wait on a monitor (which gives no `ReentrantLock` up), or a loop's turn (a thread holding a
  `ReentrantLock` still turns). A `Condition`'s `await` takes the lock again by a `lock()` of no
  region.
- **A `lock()` that cannot wait** reaches what the library's `lock()` reaches but its own wait
  (`Node.waitsOwn`), so its function is plain; `%java-locked` takes the settled future it
  answers, else refuses the program by name, as `%java-unforeseen` does a monitor.
- **Two fields made by their initializers are two objects** (`Lock.field`, for monitors too): a
  program may hold one lock across a socket read and take another at once.

**Measured** (2026-11-23, wasmtime 51.0.0; component): the shiori 4,071,814 -> 4,045,429 B, 168
-> 141 resumable (resume bodies 267,156 -> 236,740 B): out went jmustache's execution, whose
partials' lock is taken around a read that cannot suspend, nothing came in
(`ReentrantLock.lock()` stays resumable: lowered once, it is awaited where a `lock()` may
wait); the rest byte-identical but `Turns` (+55 B); the analysis 2.3 -> 2.5-2.9 s (18 -> 21
walks, the same fixed point). Pinned by
`JavaLoweringTest#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended` (its `Census`: a
region on one field beside a socket read takes its lock at once, one holding a socket read
waits, as does one whose lock `main` takes with no `try`; `Turns`'s sleeping holder's region
held, its two `lock()`s waiting) and `Turns` in `java-spec.yaml` on five legs.

### The host's events give the turns under a component (2026-11-19, k07)

**Invariant: a component never waits in the host while a thread of the program could go
on, and never loops over its threads to pass the time: a thread waiting for a time is
woken by a timer of the host's, one waiting for a reply by the reply, a served request's
by the request, and each gives the threads their turns where the host delivers it
(`%java-thread-pump`). Under `wasmtime serve` the task of a request that waits is
SUSPENDED, so the host enters the instance for other requests meanwhile.** Preview 1 and
`--native` keep the loop of "Resumable bodies": Preview 1 passes the time by `sleep`, having
no host future; `--native` waits in the runner for what its threads wait on ("A reply waited
for among the threads on --native").

- **Why** (wasmtime 49.0.0): a scheduler blocking in a host call held its instance -- a second
  request waited out a handler's sleep, a handler waiting for what another request brings was
  `%java-stuck`, a thread waiting for a reply kept a sleeping one from waking (the `waiting`
  program: 8.3 s and `never released`; pumped, 0.3 s and `released`) -- while the callback
  driver suspends a task whose root future is pending.
- **A HOLDER** (the start or a request's task) is who the host delivers to; whoever it woke
  pumps with no current task (`%task-swap nil`), so a thread's frame is resumed wherever its
  future is settled. A waitable joins the set of the task current when it is made, and a task
  that EXITS loses what its set holds (measured: an unawaited `(wait-for 1500)` under a handler
  that had answered never ran), so what a thread asks of the host is counted on its holder, and
  a request's task stays in hand until its thread ended AND it holds no reply in flight and no
  armed timer (`%java-carrying`). Rejected: the same in the runtime (`_task_finish` staying WAIT
  while a waitable of its set lives): it would hold every served Lisp program's task for each
  losing timer of a read deadline (`%future-race`), a blast radius no measurement asked for.
- **Timers**: one armed, for the soonest deadline; a released `await(1, HOURS)` holds no task.
  Under `serve` the start's holder is `gone` once no thread can go on, and the first request
  arms again what it armed.
- **Replies** are read from the send, not the wait (`%java-http-launched`, renamed from
  `%java-http-exchange` by `JavaResumable.rewrite`): `sendAsync` sends on one thread and waits
  on another, and the send's subtask is in the set of the task current THEN.
- **The end** (`wasmtime run`): a pump on the start's holder ends when only daemons are left, or
  the alarm that woke `main` resumes a daemon turning for ever, for ever (the corpus's `Turns`);
  with nothing held while a thread that is no daemon lives, `%java-stuck`.
- **Threads that go on turning** (a daemon spinning, `while (!flag) Thread.yield()`) count the
  host as another thread while a server runs or a reply is in flight, so they join the line; a
  pump that has run 64 turns and 10 ms stops with one 1 ms timer on its holder
  (`%java-thread-nap`; one per request leaked a task each, +50 ms a request). A served program
  with a spinning daemon answers in 40 to 120 ms.
- **The timer is spliced where `%java-thread-nap` is reachable** (2026-12-24): a component
  program of more than one thread reaches it with a thread started (`%java-thread-start`) and
  a server or a host wait (`%java-http-turn`, `%java-http-launched`, `%java-http-reply`,
  `%java-http-exchange`, the suspending http and socket calls) named -- `JavaLibrary.naps`,
  the trigger in `WaitForLibrary`; a served handler that only yields does not (0 calls of a
  spy print in 4 s; a served daemon yielding thread did, 150 in 5 s). Without the splice
  (no timer) `java.lisp` is read without `rontolisp-java-wait`, which leaves out
  `%java-thread-nap` and its call in `%java-thread-pump`: a served program without threads
  warns no undefined `RONTOLISP:WAIT-FOR` and its wasm is smaller (component wasm, wasmtime
  51.0.0, raw / gzip -9: `http/Server.java` 393,088 -> 391,706 / 108,319 -> 107,993,
  `httpbin` 460,024 -> 458,537 / 125,313 -> 124,692, `hello-config` (component)
  424,576 -> 422,894 / 115,383 -> 115,077); the Worker builds (`--no-wasi --optimize=closed`)
  of `hello-config` and `hello-blobstore` are byte-identical (191,359 / 83,896 and
  182,962 / 79,509 B); `spring-boot-webmvc`'s one-thread component and its Worker
  (`--optimize=closed`) are byte-identical to `origin/integration` bd1092fa4
  (3,801,510 / 2,010,337 and 3,685,399 / 1,974,614 B). The threaded served program grows
  by the timer (spin probe 351,025 -> 352,313 / 99,390 -> 99,743 B). Pinned by
  `WaitForLibraryTest#processSplicesWaitLibraryForAThreadedJavaProgramThatServes` and
  `RontoLispCliStreamsTest#aServedJavaComponentThatDoesNotSleepCompilesWithoutAnUndefinedWaitForWarning`.
- **A request under `serve`** (`%java-http-request`) answers the future of `%java-http-held`, a
  frame of the request's OWN task that pumps and awaits its bell until the thread ended, the
  response ended (an exchange outlives its handler) and nothing is held. The transport awaits it
  (`.kb/http-server.md`), and `JavaResumable` marks the function holding `%java-http-request`
  awaited, or `%java-now` would refuse the pending future.
- **A response leaves through its own task**: `task.return` is the host's notion of the current
  task, and a thread takes its turns on whichever task the host woke, so a response queues in
  its holder and is sent where that task runs or once the head is out (a chunk and the end are
  the stream's, any task's); else the holder's bell rings.
- **Measured** (2026-11-19, wasmtime 49.0.0): a request
  0.4 s after one to a handler sleeping 1.5 s, or asking a 1.5 s origin through
  `HttpClient.send`, is answered at once by the SAME instance; a task scheduled 700 ms past its
  handler's response ran. Which instance a request reaches is the host's: of 4 at once to a warm
  instance 9 of 12 shared it; after the idle second 4 at once started 4.
- **Sizes** (component B): a server of one context 435,274 -> 454,127 (+4.3%: holders, pump and
  timers 5 KB, three more resume bodies 4 KB, the delayed response's two steps 3 KB,
  `%java-http-send` 2 KB). **Trap**: a `lambda` written in the value of a `(setf (aref ..) ..)`
  was compiled four times (2,178 B each, measured): bind it first.
- **Pinned by** `java-http-server-spec.yaml` `a-request-that-waits-is-ended-by-another` (`/held`
  writes a chunk and awaits a latch; `/release` is asked once the chunk is read where it is sent
  as written, a JDK and the component, beside it elsewhere: `meanwhile:`),
  `java-http-spec.yaml`'s `waiting` program, `JavaLoweringTest`
  (the three variants, the loop, the exchange's two names, the responder handed over), the
  corpus's thread cases on the component leg.

### A reply waited for among the threads on --native (2026-11-30, k18)

**Invariant: a `--native` module never waits in the runner while a thread of the program
could go on: a thread waiting for a reply parks until the runner says its transfer has
ended (all of it in, or failed), where no thread can go on the scheduler waits in ONE
call of the runner for whatever its threads wait on -- a reply's end, a socket, its
server's next request -- until the soonest time a thread waits for, and at a thread's
turn a request that has arrived is taken, its thread joining the line of threads that
can go on.**

- **The runner** reads every reply whole on a thread of its own, so "ended" is a state it
  holds. `rlhttp.ended(reply)` asks it, never waiting, and makes the replies' bell (a socket
  pair, as the server's), which every transfer that ends rings from then on;
  `rlhttp.replied()` takes the news; `rlhttp.awaitReply(server, millis)` waits for it beside
  the server's next request, and `rltcp.wait`'s `replies` flag beside the sockets. A bell
  reports and takes nothing -- the module takes what it reports (`replied`, `nextRequest`)
  --, so a reply that ends between the module's look and its wait ends the wait; the order
  of the answers is a socket, a reply, a request. Any reply's end rings, one no thread waits
  for included: the poller answers t and the scheduler's loop looks again (the
  `%java-polling` protocol: nil only once the time has passed).
- **The handle reaches the scheduler through fetch**: the deferred future's thunk holds it
  where nothing can ask, so the runner's fetch lowering hands the reply it started over
  (`rontolisp::%host-fetch-reply`, which `%java-http-launched` reads and clears) and the
  exchange keeps it beside the future. Only in the SCHEDULED shape
  (`HostFetchLibrary.processForRunner`: a native executable whose program names
  `%java-http-launched`, which `JavaResumable` writes for Java threads and the client),
  which also declares the three imports; a browser page answers the three fetch imports
  alone and keeps the wait of one turn.
- **The pollers** (`java.lisp`, `#+rontolisp-native`): `%java-reply-poll` while only
  replies are waited for; `%java-socket-poll` covers them too while `%java-replying` holds
  the reply poller -- a variable, so a socket program reaches nothing of the replies --,
  calling it with no time to look at the replies once a reply ended. `%java-server-poll`
  while a server runs and no thread waits for a socket or a reply: set as `%java-polling`
  by `%java-http-turn`'s start (`%java-taking`, the function it sets, is the look's take:
  `%http-serve-step server 0`; both nil at stop). Its look (no time, no server) calls
  `%java-taking` -- the take queues the request's thread and runs only the transport's
  glue (`%java-http-request` makes the request's own carrier and swaps the task) -- and
  `%java-replying 0 nil`; a wait where no thread can go on delegates to `%java-replying`
  with the server number, else awaits the request (no limit: 2^30-1 ms, after which the
  caller waits again). `%java-suspending-http-reply` leaves a non-nil `%java-polling` be,
  so replies keep the server poller dispatching. Only served modules name these: no
  other change to java.lisp. A served module (its lowered program names
  `RONTOLISP::%JAVA-HTTP-TURN`: `JavaLibrary.usesServed`) reads java.lisp with
  `rontolisp-java-served`: its socket wait's look (`millis` 0, no server) takes a request
  that has arrived (`%java-taking`) after waiting, and its end sets `%java-server-poll`
  while `%java-taking` is non-nil, else `%java-replying` or nil as before. A socket
  program without a server and a served program that waits for no socket keep their old
  forms (the pruner drops the socket poller otherwise).
- **Measured** (2026-11-30, linux-x86_64, wasmtime 51.0.0, load 30-60, a local origin like
  the test's): the `waiting` program 30.04 s and `never released` (the origin's 30 s) ->
  0.10 s and `released` (JDK 25 1.39 s); a `main` asking its own server
  (`doc/*/java/index.md`'s example, `examples/java/http/Client.java`) waited for ever ->
  0.04 s; a thread waiting for a socket while another waits for a reply the socket's line
  releases 30.11 -> 0.09 s; a server with an executor whose handler asks an origin a second
  request releases 30.02 -> 0.32 s (JDK 0.33 s; with no executor both wait out the origin,
  as the JDK's one dispatcher does).
- **Sizes** (native module, bytes): `waiting` 647,161 -> 650,408, `async` 784,035 ->
  787,292, the own-server example 806,176 -> 810,117; a socket program
  (`java-socket-spec.yaml`'s `threads`) 383,819 -> 383,945, the wait's replies flag.
  Byte-identical: threads alone, a program reaching no member of `Thread`,
  `examples/java/http/Server.java`, a blocking client with no thread, a Lisp program that
  fetches, and every Preview 1, component, `--host-sockets` and browser page module of them.
- **A request taken at a turn** (2026-12-23, k18): a daemon incrementing an `AtomicLong` in
  a loop kept every later request out (curl timed out after 5 s; JDK 25 answered at once);
  the server poller's look at the loop's turn (every 1,024 rounds) takes it. Measured
  (linux-x86_64, load ~10-20, the local runner): requests answered in 1 ms one by one, 10
  at once in 0.28 s; a handler waiting 0.5 s on an origin reply, a second request answered
  in 0.39 s meanwhile; a component counts the host as another thread while a server runs;
  a handler that waits lets the next request in: two requests to a handler sleeping 500 ms
  took 0.51 s with an executor and 1.02 s without, JDK 25 0.60 / 1.12 s.
  **Trap: a thread waiting for a socket overwrites `%java-polling` with `%java-socket-poll`
  (`%java-suspending-http-reply` leaves it, `%java-socket-ready` does not), so the socket
  wait's end must restore the server poller (probe: 300 ms socket read in a daemon, then
  GET /hello timed out after 4 s before; `hello true` after, via the served feature
  above).** Sizes (native executable bytes, precompiled module bytes in its trailer):
  `turning` 6,409,200 / 2,946,616 -> 6,413,432 / 2,950,848 (+4,232), the server-spec
  `server` 4,887,464 -> 4,887,560 (+96), then with the socket read in `turning` the
  executable and module are 6,743,280 / 3,280,696 both before and after (bytes differ,
  same length); Preview 1 293,845, component 447,944, Worker 381,515 (+ glue 40,390) and
  `.class` 334,703 byte-identical. Byte-identical: `waiting` 5,870,032 / 2,407,448,
  socket `threads` 5,756,400 / 2,293,816, a threads-only program 2,758,912 / 644,168,
  the own-server example 7,585,632 / 4,123,048, the server-spec `server` 8,350,144 /
  4,887,560 (no socket poller reached).
- **Pinned by** `java-http-server-spec.yaml` `turning` (native, interpreter, JVM,
  component; reactor and the closed legs skip: a reactor's start hands back to the host
  only where no thread can go on, a closed thread runs to its end where the request runs;
  its daemon reads a socket with a 300 ms timeout, prints the listening line, then turns),
  `JavaLoweringTest` (the served variant's socket poller forms against a program without
  a server), `FetchSpecE2eTest#javaHttpClient` (`waiting` and `own` on the native leg),
  `NativeFetchTest#aFetchingProgramImportsTheRunnersHostAndNothingAHostWouldSupply` (a Java
  program whose threads send: the three imports on native, none on a page),
  `HostFetchLibraryTest#theRunnerLoweringIsSplicedExactlyWhenTheProgramFetches`, and the
  runner's `tcp::tests::a_wait_answers_the_first_socket_that_has_something` (two bells in
  their order) and `http::tests::a_served_reply_arrives_whole_and_a_refused_one_as_an_error`
  (an end rings).

### One thread (`--optimize=closed`, 2026-12-07)

**Invariant: under `Features.ONE_THREAD` (`--optimize=closed` on a Preview 1 or `--no-wasi`
wasm-GC module with no `--host-timer`, `--host-sockets`, `--reentrant` or runner, or on a
component of a WASI world: "One thread of a component" below)
no thread leaves a function in its middle: nothing is lowered resumable
(`JavaLowering.resumed` skips `JavaResumable` where `JavaBoundary.oneThread()`), and a thread
the program starts runs to its end, as itself, on the stack of the thread running where that
one waits, yields or ends -- the oldest started first. A library pool's thread with nothing
to do rests instead of waiting (below). A thread that would wait for one below it, which
cannot go on before it has ended, is refused by name; every execution that runs is one the
language allows.** Other targets take `closed` as `size` (their hosts' events go among the
threads). User doc: `doc/*/compiling/wasm.md`, "No Thread Switch Inside a Function";
`doc/*/java/deviations.md`, "Threads".

- **Why not refuse `Thread.start`** (the first plan): servlet-httpserver runs every request
  on `Executors.newVirtualThreadPerTaskExecutor()`, so every request of every servlet
  program starts a thread. Measured 2026-12-07 on hello-mvcfn on Spring: `Thread.start()`
  reached from `ThreadPerTaskExecutor.execute`, `SimpleAsyncTaskExecutor.doExecute`,
  servlet-httpserver's `Timeouts.arm` and `%jdk-methods` (reflection).
- **Run where the starter waits, not at `start()`**: a thread started inside a
  `synchronized` region runs once the starter has left it, and a consumer started ahead of
  its producer finds the queue filled. `%java-thread-start` queues `(carrier daemon .
  body)` on `%java-started`; `%java-thread-run-above` runs the oldest with `%java-carrier`
  and `%java-waits` bound. The points: `%java-thread-wait` (sleep, `wait`, `join`, locks --
  everything of `java.util.concurrent` waits there), `%java-thread-yield`,
  `%java-thread-finish` (while a thread that is no daemon lives), and a request's call
  (`%java-http-request`'s one-thread arm: the dispatcher runs on the call, then the threads
  until the exchange ended, then the reactor's 500 / "left unanswered").
- **Refused, never hung**: `%java-waits` holds each wait below the thread running,
  `(ended . deadline)`. A wait with nothing left to run refuses (`%java-held-up`) where a
  wait below has ended or ends before its own deadline, else sleeps to its deadline, else
  is `%java-stuck`; a monitor another thread holds is `%java-unforeseen` (its holder is
  below). On a reactor a sleep that no thread ends is the reactor's refusal anyway.
- **A pool's thread with nothing to do rests**: a `ThreadPoolExecutor` worker (`next`) and
  a `Timetable` thread (`nextRested`: scheduled pools, `Timer`, `CompletableFuture`'s
  delayer) leave the stack where they would wait -- the body returns, `ended` and
  `Thread.finish` skip it (`Thread.rests()`), `%java-live` keeps it -- and the carrier's
  entry, kept in its `queued` slot at start, runs again where a notify of the monitor it
  rests on (its ticket stays among the waiters, counted `in-wait` so the table keeps the
  monitor), an interrupt or its deadline wakes it (`%java-thread-ready`'s one-thread arm);
  where it runs again it ends the wait as `%java-monitor-wait` does (an untaken ticket
  leaves, an interrupt is spent as the `InterruptedException`). The pool's state is kept:
  a rested worker counts idle (`getActiveCount`, a `SynchronousQueue` hand-off), its
  keep-alive goes on (`Rested.until`), `getState` is a wait's. A deadline is a keep-alive's
  end or a task's time: `%java-rest-wake` wakes the rests whose time came and, where a
  thread would sleep, be stuck (a keep-alive's end can end a `join` on the worker) or end
  `main` (a thread that is no daemon), sleeps to the soonest first; at the end one with
  none is `%java-stuck`, where a JDK waits for ever. A thread rests only where its `run()`
  is the worker's (`Thread.plain`: the target, and `Thread`'s own class where a program
  class overrides `run()`), else it waits as before. All of it behind folded questions
  (`rests()`, `Thread.rests()`, `Thread.overridden()`): outputs without the level are
  byte-identical, and a closed program reaching no pool gets only the scheduler's part
  (`%java-resting` stays empty).
- **Why rest, not end an idle worker** (the first direction; the JDK 25 Javadoc and the
  artefacts' `IdleWorkers.java`, a JDK's answers): a core thread is never terminated for
  want of tasks unless `allowCoreThreadTimeOut` (`ThreadPoolExecutor`), a fixed pool's
  threads exist until shutdown and a single-thread executor's is replaced only after a
  failure (`Executors`), a cached pool reuses a thread idle under 60 s; a JDK answers the
  next task on the same thread with its `ThreadLocal`, `WAITING` / `TIMED_WAITING` while
  idle, `getPoolSize` 1 -- all of which an ending worker changes. Only the common pool's
  threads may be reclaimed when unused (`ForkJoinPool`). A rest keeps every one.
- **What stays refused, enumerated** (2026-12-08): a program's own threads handing work to
  one below (java-spec `Turns`, `Waits`, `Handing`'s latches and `StampedLock`, `Sharing`'s
  `mapConcurrent` tasks waiting on latches, `Timed`'s timer task waiting on a latch `main`
  counts down after a sleep); a pool thread whose `run()` is not the worker's (a factory
  wrapping the runnable, a subclass overriding `run()`); a `Cleaner`'s thread made by a
  factory (a loop of 60 s waits). servlet-httpserver's `Timeouts` thread was one (an untimed
  wait with no deadline left); it now ends there ([servlet-httpserver.md](servlet-httpserver.md),
  "No thread a request in hand"). The eight
  standalone programs: `Monitors`, `Dies`, `MainDies` print a JDK's; `Turns`, `Waits` stop
  where they did; `Handing` 16 -> 88 of 147 lines, `Sharing` 12 -> 155 of 158, `Timed` 1 ->
  37 of 47. On a reactor, where no time
  passes within a call, a `Timetable` thread resting for a task's time is woken where a
  later request's thread would sleep or is stuck, once the time has passed: a JDK paused
  between the requests.
- **Measured** (2026-12-07; raw / `gzip -9`): hello-mvcfn on Spring, Worker module
  13,645,166 / 2,887,118 -> 7,954,218 / 1,852,601; mvcfn on Spring 13,809,821 / 2,908,280
  -> 8,031,774 / 1,865,429, its 14 requests answered as at `size`; the first request of an
  instance under node 24 504-516 -> 356-373 ms. Outputs without the level byte-identical.
- **Measured** (2026-12-08, o07; `--optimize=closed`): every output without the level
  byte-identical (40 modules and classes: java-spec's thread programs, the probes, the
  examples' servers and Workers, off / default / size / component / reactor / class);
  closed programs reaching no pool +126 to +448 B (the scheduler's rest parts), the Spring
  Worker 5,664,407 / 1,595,682 -> 5,664,817 / 1,595,673; those reaching a pool +2.8 to
  4.1 KB (the artefacts' `Pools.java` 219,349 -> 222,184, `Sharing` 415,885 -> 420,025).
  Tried: the wake through a function value (`funcall` of a variable) cost the Spring Worker
  +641 B; a rest building its own copy of the thread's body, +650 B a pool program.
- **Pinned by** `OptimizeLevelTest`, `JavaLoweringTest#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes`
  (no async form; the variant's names), `FetchSpecE2eTest#javaHttpServer`'s `closed` leg
  (the reactor's flags plus the level; a request's `reactor` deviation and skip are the
  leg's too; `hostTimer`/`tcp` programs skipped; `async-handlers`: `sendAsync`,
  `supplyAsync`, a pool of a request's own, one the requests share, `orTimeout`),
  `JavaSpecE2eTest#aProgramWhoseThreadsAllWaitIsRefusedWhereThreadsTakeTurns`'s
  `WASM_CLOSED` leg and `JavaSpecE2eTest#standalone`'s `WASM_CLOSED` leg of the cases marked
  `closed` (`a-pool-s-idle-worker-is-the-same-thread-until-its-time-is-up`: a JDK's answers
  above, the keep-alive ending in a sleep, a pool's thread that is no daemon at the end).

### One thread of a component (2026-12-21)

**Invariant: at `--optimize=closed` a component of a WASI world runs its threads as "One thread"
says, and what waits with no thread on the stack -- an exchange another request or a later task
answers, a rest -- is the host's to wake, as "The host's events give the turns" says
(`JavaLibrary.Variant.COMPONENT_ONE_THREAD`: a pump that runs the started threads each to its
end). An instance runs one request at a time; responses never mix, and no wait holds an instance
for ever: it is refused by name. `--component --no-wasi` stays `size`'s.**

- **The host (wasmtime 51.0.0, measured)**: a stackful async lift needs
  `-W component-model-async-stackful=y` and threads are off, so a wait stays on the stack of the
  callback-lifted `handle`. While it blocks there (`waitable-set.wait`) the instance is held
  exclusively: the host still hands it up to 16 requests, which wait and then run in turn. With
  `--max-instance-concurrent-reuse-count 1` each request at once has an instance of its own.
- **A wait on the stack has a waitable-set of its own** (`%wait-set-swap`,
  [async-await.md](async-await.md)). **Trap**: on the task's set it swallows the event of the
  task's doorbell, whose standing read is then not made again: a later ring is lost and the
  request never answered (asked twelve at once, each sleeping).
- **`%java-patience`**: thirty seconds from where the pump began to run a request's threads (from
  main's first wait once a server started: `:counted`, so that a start-up asks its host for no
  time). A wait begun past it, and one for another thread whose deadline lies past it, is refused;
  a sleep begun in time runs to its end. Why: `while (!flag) Thread.sleep(50)` for a flag another
  request sets would hold the instance for ever, and the container's 30 s asynchronous timeout
  would hold it thirty seconds before every answer.
- **A socket's connect, accept and read's first byte are steps waited for as a reply's are**
  (2026-12-21; `%java-socket-waited` over `%java-reply-in`, the futures sockets.lisp answers, one
  record a wait): no program is read again at `size`. A limit of the socket's own -- a connect's,
  `SO_TIMEOUT`, an accept's -- ends its step, which sockets.lisp races against the host's timer,
  so a wait above sees a step below that came, never a deadline below. What else a socket asks
  of its host -- a write's flush, a close, a listen, a name's lookup -- blocks as at every level,
  in `%java-wait-set` (`JavaIntrinsics.hosted` wraps the native's call, its operands evaluated
  before). A lookup is wrapped only where the program makes a socket (`SOCKETS_MADE`, a question
  of the lowering): without one a served component's resolver asks no host
  (`SocketsLibrary`'s `UNSERVED_NAMES`) and any other component is called by no host, and the
  swap ends a start-up's compile-time run -- wrapped always, java-http-server-spec `server`,
  whose `main` looks names up, lost its image (294,365 -> 313,114 B). **Trap**:
  `%java-in-wait-set` is never nested -- the variable takes the set's handle where the swap ends,
  so an inner swap would start from 0 and make a second set nobody waits on. `wasi:keyvalue` and
  `wasi:blobstore` calls block at every level, and do here.
- **What of sockets one thread refuses, and what it runs** (measured 2026-12-21, wasmtime
  51.0.0): two threads of the program that wait for each other through a socket are refused. A
  server thread accepting above the sleep of `main`, whose connect it waits for: `%java-held-up`
  at the sleep's end (java-socket-spec `threads`' second case, 20 ms). A reader started ahead of
  the writer it reads for (`peers`' `/threads`, the writer below in a `yield`): held while the
  writer could go on, a 500 at the patience (30.02 s), the next request answered at once by a new
  instance; a handler asking its own server through a socket ends the same way. What runs: a
  connection made, written to and read by one thread (a JDBC connection's shape), and a client
  thread started ahead of the accept of the thread that started it, which runs to its end above
  that accept, its own connect a wait above it, both steps waited for in one block.
- **A waitable outlives the task that made it in `%java-wait-set`** (probe, wasmtime 51.0.0: a 3 s
  timer made under one request and waited for under the next, 0.3 s later, fired 2.67 s into that
  wait): the set is the instance's, so `%java-reply-timer` is kept across requests. What the set
  holds is delivered only while a thread waits there: a losing deadline timer, and the socket of
  a connect its limit ended (`%sock-drop-after`), stay until the next wait.
- **A reply of `java.net.http` is waited for on the stack** (2026-12-21, o69; `%java-reply-in`,
  each step: the head, a chunk): the threads started run above it first, a thread resting whose
  time comes goes on there; else the thread blocks on `%java-wait-set` until the first of its
  step, a step of a reply waited for below (that thread can go on), the soonest deadline below,
  the soonest rest, the patience, thirty seconds after it first found a wait below ended. Then
  refused by name: a deadline below passed (`%java-held-up`: that thread would time out, which it
  cannot see once a reply took its ticket first), the patience, the thirty seconds
  (`%java-held-back`). Before, measured with a switch: a program asking itself hung, a `get(700
  ms)` beside a 1.5 s origin answered the value after the origin.
- **Why a thread below that can go on is held, not refused** (a thread wait above refuses at
  once): java-http-spec `async`'s `overlapping` answers a JDK's only so -- the reply below comes
  while the one above, which the origin ends once the request below arrived, is read. The language
  promises a runnable thread no time; the thirty seconds keep a reply that waits for what the
  thread held does next from waiting for ever, the only bound in a program that serves nothing
  (patience nil).
- **No build option asks for it** (decided 2026-12-21): `closed` already holds the instance in
  every wait and refuses at the patience a wait for what another request brings (`while (!flag)
  Thread.sleep(50)`); a reply is one more such wait. An option would leave every Spring program
  with a `RestClient` at `size` (16.5 MB, 14 s to the first request) for a refusal the closed
  programs accept already.
- **What a request starts joins `%java-wait-set`**: the lowering wraps fetch in
  `%java-in-wait-set` (`JavaEmitter.Context.repliesOnTheStack`, one thread of a component only),
  and the body's reads are made in it, as a socket's steps are; a wait on the task's set would
  take the doorbell's event (the trap above).
- **Measured** (2026-12-21, wasmtime 51.0.0): `sendAsync(..).get(700 ms)` beside a 1.5 s origin:
  JDK and `size` `TimeoutException` at 0.7 s, closed refused at 0.7 s (`held-up`); a handler
  asking its own server: 500 after 30.0 s (patience), the next request answered at once by a new
  instance; a handler relaying to an origin 21 ms. The Boot example plus a `@RestController`
  asking an origin through `HttpClient.send` (`mvn package`, `closed` + `startupImage`, raw /
  gzip -9; first request of a fresh `wasmtime serve`, 2 rounds each in turn, wall / server CPU):
  before (read again at `size`) 14,558,835 / 4,432,892, 2.65-2.70 / 2.64-2.69 s; after
  5,193,552 / 2,508,226, 0.36-0.37 / 0.35 s; later requests 13-17 ms either. Byte-identical:
  the components and Workers of hello-servlet, hello-mvcfn-spring, rest-controller and the Boot
  example, mvcfn-spring's Worker, mvcfn's component.
- **Measured, sockets** (2026-12-21, wasmtime 51.0.0, PostgreSQL 17; `--component
  --optimize=closed`, raw / gzip -9, read again at `size` -> one thread): `examples/java/shiori`
  (a servlet application over JDBC) 1,099,754 / 493,243 -> 1,040,031 / 478,553, ten requests
  under `wasmtime serve` the same answers either, three bursts of sixteen at once all answered;
  `peers` 277,654 / 113,788 -> 262,155 / 109,011; java-socket-spec `threads` 235,033 / 95,952 ->
  211,454 / 90,046. A program that starts no thread and serves nothing grows by the bounded
  wait it cannot need: `examples/java/jdbc`'s `Notes` 371,114 / 171,210 -> 374,757 / 172,603
  (its expected output either, the host by its name too), java-socket-spec `sockets` 265,504 /
  107,571 -> 270,518 / 109,714, `options` 195,446 / 83,832 -> 200,492 / 86,095
  (`%java-reply-block` 445 B, `%java-socket-waited` 393, `%java-reply-hold` 254, the read's
  future over `%sock-read-byte-f`, three refusals' words). Byte-identical: the components and
  Workers of the five examples above and of `spring-proxies`, the 59 closed components of the
  corpora that make no socket (java-spec's 51 command programs, the HTTP corpora), and every
  other target of all 65 (the default component, Preview 1 at both levels, the class).
  **Not made**: the plain waits for a program that starts no thread and serves nothing
  (`sockets` 266,418 with them) -- the lowering would ask whether the program is `scheduled`
  and pick between two names for each wait: 4.2 KB of a command program against a second
  variant of every wait.
- **Spring's `RestClient` over `JdkClientHttpRequestFactory`** (spring-web 7.1.0's sources):
  `sendAsync(request, ofInputStream())` then an untimed `get()`; a read timeout is
  `new CompletableFuture<Void>().completeOnTimeout(null, ms).thenRun(cancel)`, a delayer resting
  that wakes in the reply's wait and ends the request thread's wait, held until the reply or
  thirty seconds. A request body is `BodyPublishers.fromPublisher` over `OutputStreamPublisher`,
  which writes on the factory's executor (a `SimpleAsyncTaskExecutor`: a thread a body) and
  parks it for demand (`LockSupport`); the client asks for everything at once, so the writer
  runs to its end above the request thread's wait ("java.net.http", a body a publisher gives).
  - **`RestClient.create()` picks the JDK's client, as on a JDK** (2026-12-22):
    `DefaultRestClientBuilder.JDK_CLIENT_PRESENT` is `ClassUtils.isPresent(
    "java.net.http.HttpClient", loader)`, a constant handed on to `Class.forName`, which finds
    a class of the JDK's ("Reflection from reachability metadata"). Before, it picked
    `SimpleClientHttpRequestFactory`, whose first call was a 500 (`NoSuchMethodError:
    URL.openConnection(Proxy)`). What it needed besides: `java.util.concurrent.Flow`
    (`JdkClientHttpRequest` names `OutputStreamPublisher`), which costs a Spring Worker
    nothing with the two rules of "A library from the source path".
  - **A Worker that reaches the client needs `hostFetch`**: its `--no-wasi` build refuses
    `rontolisp:fetch` otherwise. Its requests are its host's `fetch`, awaited through JSPI
    on the one thread; what `RestClient` starts beside the request (the body's writer, the
    read timeout's delayer) runs as on a component.
  - **`RestClient.create()`'s converters are a JDK's** (2026-12-22):
    `DefaultHttpMessageConverters` asks `ClassUtils.isPresent(
    "tools.jackson.databind.ObjectMapper", ..)`, a constant handed on to `Class.forName`,
    which finds a class of the source path ("Reflection from reachability metadata"). A
    record is read from another server's JSON and sent on as JSON by Jackson; a reply of no
    JSON content type is the 500 of `UnknownContentTypeException`, as on a JDK.
  - **`examples/java/spring-boot-rest-client`** (2026-12-22): a controller sending on what
    it is asked through `RestClient.create()` -- a text, octets, a record as JSON, the other
    server's refusal as a 502 --, the URL the request's, so that the corpus names its origin
    (`@ORIGIN@` in a request's path). Its answers are a JDK's on the nine legs; what the
    other server sees differs by the host: the component chunks a body ("java.net.http"),
    node's `fetch` adds `Accept: */*`. Raw / gzip -9: the Worker 4,475,823 / 2,148,526, the
    component 5,060,214 / 2,438,899 (`spring-boot-webmvc`'s 4,381,187 and 4,973,034). First
    request of a fresh process at load 150: the Worker under node 24 1.2-1.3 s (1.1-1.3 s
    of CPU), the component under `wasmtime serve` 0.21-0.25 s; later ones 40-200 ms and
    20-40 ms. **Its folds end close to their budget**: 178.3 M joins (the Worker) and 179.0
    M (the component) after the fine walk's 10.0 M, of 200 M
    ([startup-image.md](startup-image.md), "The run"); with `json-stringify`'s instance arm
    in it the Worker's was 195.6 M and its image declined ([json.md](json.md)).
- **What is refused beyond a reactor's `closed`**: nothing. `main` waiting for ever after
  `start()` is, as there. A program's own thread waiting with a deadline above a sleeping one is
  too, so an asynchronous servlet whose task sleeps is: servlet-httpserver's `Timeouts` is such a
  thread and cannot rest.
- **Tried, not adopted: the deadline thread resting** (2026-12-21, o68). `Timeouts` over a
  `Timer` (a `Timetable` thread, made by the first arm and ended with the heap; the wake task
  cancelled by reference, re-armed only when the soonest moved) keeps what `Timeouts` says: no
  thread while no cycle waits, a cycle armed and disarmed by its place. It answers `/later/held`
  and `/later/start` with a `Thread.sleep(20)` task on `component-closed` (the deviation gone) and
  a 30 s timeout at its time. Raw / gzip -9 (base -> candidate): `servlet` component-closed
  464,976 / 201,032 -> 470,469 / 203,392 (+5,493 / +2,360); its default-level component
  1,096,878 / 280,438 -> 1,092,025 / 280,768 (-4,853 / +330); hello-servlet, hello-session,
  uploads Workers identical; hello-mvcfn-spring 924,619 / 500,313 -> 924,925 / 500,613
  (+306 / +300); mvcfn-spring 1,841,426 / 912,696 -> 1,845,916 / 914,997 (+4,490 / +2,301);
  rest-controller 2,130,332 / 1,054,158 -> 2,136,642 / 1,056,620 (+6,310 / +2,462);
  spring-boot-webmvc 5,013,049 / 2,451,063 -> 5,018,796 / 2,453,239 (+5,747 / +2,176). Not
  adopted: the Workers' raw may not grow. A Worker whose servlet code reaches `Timeouts` (Spring's
  `DispatcherServlet` does) lowers `Timer` and `Timetable` (the resting pool); one that does not
  still names `Timer`'s statics in its class table (hello-mvcfn-spring +306). A named
  `TimerTask` inner class and typed fields cost +474 / +331 on hello-mvcfn-spring;
  `ScheduledThreadPoolExecutor` +2,845 / +2,273 and `CompletableFuture.delayedExecutor`
  +3,011 / +2,309 (its delayer also lives for ever).
- **No resting deadline wait is free for a Worker** (measured 2026-12-21, raw / gzip -9).
  `Timeouts` itself (heap, lock, thread) is 800 / 559 B of mvcfn-spring (1,840,918 / 916,510;
  emptied 1,840,118 / 915,951) and 2,120 / 849 of rest-controller (2,129,662 / 1,056,063).
  `Timeouts` as a `Timer` with one `TimerTask` a cycle and no heap: +4,270 / +2,140 and
  +5,172 / +2,697 (hello-mvcfn-spring +306 / +318, uploads +1 / +5). A wait that rests is a
  pool's (`Timetable`, a `ThreadPoolExecutor` worker), whose rest parts alone cost a closed
  program 2.8-4.1 KB ("One thread"): more than `Timeouts` costs. Choosing by target needs a
  condition the Java source cannot state; a reactor's `Timer` without the rest would end the
  Worker timer programs that run now. So `component-closed` keeps its `/later/held` deviation.
- **A chunk goes out as it is written** (a request's threads run in its own task's pump), and
  what its client has yet to take waits in memory: a slow client holds the instance no more than
  a quick one (`.kb/wasi-component.md`, "A wait in a wrapper holds the instance").
- **Measured** (2026-12-21, `examples/java/spring-boot-webmvc`, raw / gzip -9; first request of an
  instance, compile cache warm, load 3-16): default 26,844,447 / 5,319,804, 12.6-13.0 s; size
  16,484,768 / 4,369,346, 14.4-14.8 s; closed 5,569,096 / 2,524,379, 5.7-5.8 s; with its start-up
  run where it is compiled 5,191,294 / 2,494,491, 0.28-0.37 s ([startup-image.md](startup-image.md),
  "A component"). Loading it, cached: 785, 465, 169, 158 ms; the host's compile with no cache 17.0,
  7.1, 1.4, 1.2 s (319, 134, 30, 28 CPU s). `rest-controller` 11,666,663 / 2,486,190 ->
  2,482,571 / 1,163,347; `hello-servlet` 555,220 / 150,925 -> 271,715 / 117,639.
- **Three quarters of a Boot component's start were reflection** (guest profile, 1,793 samples, the
  same code at every level): `EventListenerMethodProcessor` -> `ClassUtils.getMostSpecificMethod`
  -> `Class.publicTyped` / `publicListed` -> `Method.linedAll`, 45.7% of the start in
  `%java-split-text`: the tables of members kept as lines were split again at each question.
  **Invariant (2026-12-21): a class object keeps the methods its first question listed**
  (`Class.publicMethods` by `publicListed`, `declaredMethods` by `Class.declaredListed`, which a
  library's class's lookup by a name (`Method.named`) and the public lists gathered over the
  classes above read); every lookup hands out a copy (`Method.copied`): a JDK answers a new
  `Method` each time, one made accessible leaves the next not (probe on JDK 25.0.5.1, pinned by
  java-spec `a-class-is-a-value`'s "a lookup's own object"). A start-up image empties both
  slots (startup-image.md, "The image"). Measured on `spring-boot-webmvc` (first request, CPU,
  in turn, load 9-30): default 14.3 -> 7.5-9.4 s, closed 5.8-6.2 -> 2.2-2.3 s; later requests
  at closed 3.6 -> 2.9 ms. Sizes (raw / gzip -9): the Boot Worker 5,041,549 / 2,456,468 ->
  5,039,833 / 2,456,620, rest-controller's 2,145,794 / 1,057,176 -> 2,145,963 / 1,057,281,
  hello-mvcfn-spring's +29 / +90, the lite one's +41 / +10, hello-servlet's the same bytes;
  `examples/java/reflection` +56 (`closed`) .. +261 (`size`); of the corpus's 729 builds the
  595 of programs asking no such question the same bytes. **Trap, the default level's GC heap** (measured with the 1 MiB first
  heap a served module had; it grows it by its code now, Boot's 32 MiB,
  [wasm-gc-heap-pregrow.md](wasm-gc-heap-pregrow.md)): with
  `-O gc-heap-initial-size=1073741824` the first request is 5.5 s, 2.4 with the caches, and
  the later ones 3.2-3.4 ms either way; without it the later ones took 24.7 ms on average,
  59.7 with the caches (max 747, 60 requests): what a cache keeps alive makes the collections
  of a heap near full more frequent. The closed module does not show it.
- **The annotations line is read once per class object** (2026-12-21): the last arm of
  `%class-annotations` and `%class-annotation` for a library class whose annotations its
  line holds calls `%java-annotation-line`, which keeps the line in a vector by the class
  object's place among those the tables test (8,192 slots, nil until asked, `T` for none;
  a place outside it read each time); `StartupImage.forgetCaches` leaves the global nil, so
  the image holds neither the vector nor its lines. Counted at `closed` on `spring-boot-webmvc`
  (first request): 4,700 `%java-line-field` calls and 4,900 `%java-text-line` calls, 1,100
  `%java-jdk-annotations` calls with 533 distinct (line, member, what) -- 441 and 183 samples
  of 2,373, the read of the members text's line and its field 9 at each question. Measured
  on the merged head `74b4bf0b3` (3 alternating rounds in turn, load 12.4-43.2): first request
  CPU 2,220 -> 1,610 ms (-27.5%), wall 2,233 -> 1,602 ms; component raw/gzip -9 5,533,010 /
  2,526,562 -> 5,533,254 / 2,526,461 (+244 B raw, -101 gzip; -35,002 raw against `2f4c8de2b`).
  `--no-wasi` closed modules (the three Spring Workers and Boot) keep the plain read: the
  helper removed there by `CompileFrontend.withoutAnnotationLineCache` before the start-up
  run -- raw/gzip -9 against that head (`hello-mvcfn-spring` 926,083 / 503,093,
  `mvcfn-spring` 1,846,757 / 917,823, `rest-controller` 2,138,158 / 1,058,749 identical; Boot
  5,013,540 / 2,457,621 against 5,013,536 / 2,457,614, +4 B raw from arm merging before the
  strip); with the cache the Workers' raw grew 2,441 B (the callee and constant merges over
  the changed functions), and all four are smaller than `2f4c8de2b` (Boot 5,039,833). Every
  other target (the component, JVM, interpreter, default wasm) keeps the cache. Pinned by
  `FetchSpecE2eTest#javaHttpServer` (`spring`, rest-controller, 106 tests), `JavaSpecE2eTest`
  (435 tests), `StartupImageTest` and the 33 builds of the java examples byte-identical to
  the base (`2f4c8de2b`).
- **A string's hash is kept by the string object** (2026-12-21): `%java-string-hash` keeps
  it in an eq table (`%java-hash-cache`) made at the first call; a string is immutable
  and the same objects are asked again (150,000+ calls of 4,473 distinct strings, ~97%
  hits). `StartupImage.forgetCaches` leaves the global nil, so the image holds no table.
  `java.lisp` reads the cache branch under `#+rontolisp-java-hash-cache`; `JavaLibrary`
  adds that feature to every target whose features lack `rontolisp-reactor`, so a
  `--no-wasi` module (a Worker) keeps the plain read. Closed `spring-boot-webmvc`
  component on the merged tree (`68163ce8e`, 3 alternating rounds, load 13.5): first request
  CPU 1,610 -> 1,130 ms (-29.8%), wall 1,616 -> 1,128 ms; component raw/gzip -9 5,531,598 /
  2,527,041 -> 5,531,733 / 2,527,134; its twelve requests answer alike. The four Workers
  byte-identical (`hello-mvcfn-spring` 926,005 / 503,120, `mvcfn-spring` 1,846,306 / 918,449,
  `rest-controller` 2,137,499 / 1,058,993, Boot 5,012,537 / 2,458,625). Pinned by
  `JavaLoweringTest#theLoweringTable` (the feature per target).
- **Pinned by** `JavaLoweringTest#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes` (the variant's
  names), `#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the fetch in
  `%java-in-wait-set`), `FetchSpecE2eTest#javaHttpServer`'s `component-closed` leg (`servlet`:
  `servlets-that-sleep-at-once`, the request another was to complete; `server`'s `/held` the same;
  `async-handlers`; `peers`, whose `/threads` is the 500 at the patience), `#javaHttpClient`'s
  `component-closed` leg (`async`, `waiting`, `client`, `subset`; `own` skipped as on the
  component), `#javaSockets`' `component-closed` leg (`sockets`, `options`; `threads`: its first
  case, a client thread read by the thread that started it, then the refusal's words and the
  status 1), `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (a socket's
  write in `%java-in-wait-set`), `#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes` (a read
  defined once a target), `StartupImageTest`. The 51 command programs of java-spec, the HTTP and
  socket corpora that compile: Preview 1's `closed` answer, refusals included.

## The lowering table

| Java | core forms |
|---|---|
| `a + b` (int) | `(%mask-signed-field 32 (+ a b))`, a call or a field operand as `(the (signed-byte 32) ..)`; `/` is `truncate` asserted `(integer -2147483648 2147483648)`, `%` `rem` |
| `int x = v;`, `int f(int p)` | `(let ((x v)) (declare (type (signed-byte 32) x)) ..)`; `(defun .. (p) (declare (type (signed-byte 32) p)) ..)`; a `double` `double-float`, a `float` `single-float` |
| `a << n`, `a >>> n` | `(ash a n)` wrapped; `(ash (logand a mask) (- n))` wrapped; a variable count `(logand n 31)` |
| `s + x` | `(%string-concat s' x')`, each operand by its type: `(or s "null")`, `(%decimal-piece i)`, `(%java-char-string c)`, `(if b "true" "false")`, `(%java-double-string d)`, `(%string o)` |
| `a && b`, `a & b` (boolean) | `(and a b)`; both operands bound first unless the second runs nothing |
| `x op= v`, `x++` | the place's operands bound once (`let*`) when more than a variable; the result cast to the place's type |
| `a * b` (long), `a >>> 3` | `(%mask-signed-field 64 (* a b))`; `(logand (ash a -3) 2305843009213693951)` |
| `f * g` (float), `x % y` (double) | `(%single-float (* f g))`; `(%java-double-rem x y)` |
| `(int) d`, `(byte) i` | `(%java-double-to-int d)`: toward zero, the type's ends outside it; `(%mask-signed-field 8 i)` |
| `new int[n]`, `{1, -2}`, `xs[i]` | `(make-array n :element-type '(unsigned-byte 32) :initial-element 0)` (each primitive its own, "Numbers"); `(vector ..)` / `:initial-contents (list ..)`, of integral constants `'(1 4294967294)` (what the packed array stores, folded to a packed literal: "java.security and javax.crypto", "Sizes"); `(%mask-signed-field 32 (aref xs i))` |
| `while`, `for`, `do` | `(while test body.. update..)`; `(block %break ..)` around it and `(block %continue ..)` around the body only when the body has that exit; `do` tests a flag set after the body |
| `for (T x : xs)` | an array: a counter, the length taken once; an `Iterable`: `(let* ((it (iterator xs))) (while (hasNext it) (let ((x (next it))) ..)))`, each call direct or dispatched as any call |
| `return v` | the value in tail position, else `(return-from %fn v)` and a `(block %fn ..)` |
| `switch (n) { case 1 -> a; default -> b; }` | `(cond ((eql n 1) a) (t b))`; a statement's `break` is `(return-from %break nil)` |
| `yield v` | the value in tail position of its arm, else `(return-from %yield v)` |
| `o instanceof Circle c` | `(and (Circle? o) (progn (setq c o) t))`, `c` a `let` of the statement; `if (o instanceof Circle c) a` is `(if (Circle? o) (progn (setq c o) a))` |
| `new Inner()`, a local class | `(Outer.Inner.new outer args.. captured..)` |
| `new int[n][m]` | `(let ((a n) (b m)) (let ((n' (%java-array-length a)) ..) (declare (type (integer 0 2147483647) n' ..)) rows))`, each level but the last a `while` filling a vector of `nil` |
| `f(1, 2)` to `f(int...)` | `(f (make-array 2 .. :initial-contents '(1 2)))`; `(list a b)` where an element is no constant |
| `x -> e` | `(lambda (x) e)`; `(%make-Iface$$Lambda (lambda (x) e))` where the program can tell the interface |
| `String::length`, `obj::m` | `(lambda (%t0) (length %t0))`; `(let ((%t1 obj)) (lambda (%t0) (m %t1 %t0)))` |
| `Long b = 5L`, `long n = b`, `int i = boxed` | `(cons 5 :long)`; `(car (or b (%java-null-unbox)))`; `(or boxed (%java-null-unbox))` |
| `above(T o)` with `T extends Comparable<T>` | `(defun Box.above(Comparable) (this o) ..)`; `held.compareTo(o)` is `(Comparable.compareTo(Object)%v held o)` |
| `xs.get(i)` on a `List` | `(java.util.ArrayList.get(int) xs i)` while `ArrayList` is the one list the program makes, else `(java.util.List.get(int)%v xs i)` |
| `a == b` (strings) | `(eq a b)`; every string constant of such a program is a global `%string<n>` set to `(%java-intern "text")` before `main` |
| `try { .. } catch (A \| B e) { .. }` | `(handler-case .. ((satisfies %catch0) (%t1) (let ((e (or (%java-thrown %t1) (%lisp-error %t1)))) ..)))`, `(defun %catch0 (%c) (let ((%thrown (or (%java-thrown %c) (%lisp-error %c)))) (or (A? %thrown) (B? %thrown))))` |
| `p.get()`, `xs.length`, `s.charAt(i)` | `(C.get() (or p (%java-npe)))`; `(length (or xs (%java-npe)))`; `(let* ((%t0 (%string-code s i))) (if (< %t0 0) (%java-string-index i s) %t0))` |
| `sb.append(x)` on a `StringBuffer` | `(let* ((%t0 sb) (%t1 x')) (let ((%t2 (%java-monitor-enter %t0))) (unwind-protect (progn (%java-sb-append %t0 %t1)) (%java-monitor-exit %t2))))`; a `StringBuilder`'s form in a program reaching no member of `Thread` |
| `synchronized (o) { .. }`, a `synchronized` method | `(let ((%t1 (%java-monitor-enter o))) (unwind-protect (progn ..) (%java-monitor-exit %t1)))`, the lock `this`, `'Class` for a static method and `Class.class`; `(progn (or o (%java-npe)) ..)` in a program reaching no member of `Thread` |
| a `volatile` field read, written | `(rontolisp:with-mutex ((%java-volatile)) (C.f o))`; `(let* ((%t0 v)) (rontolisp:with-mutex ((%java-volatile)) (setf (C.f o) %t0)))`; the plain access in a program reaching no member of `Thread` |
| `o.wait()`, `o.notifyAll()`, `t.start()` | `(Thread.await(Object,long) (or o (%java-npe)) 0)`; `(Thread.signal(Object,boolean) (or o (%java-npe)) t)`; `(Thread.start() t)`, whose body ends in `(%java-thread-start carrier daemon (lambda () ..))` |
| `System.out.println(x)`, `PrintStream p = System.out` | `(write-line x')`; `(java.io.StandardOutput.out())`, whose `p.println(3)` is `(java.io.PrintStream.println(int) p 3)` |
| `s.getBytes()`, `new String(bs)` | `(%java-utf8-bytes s)`; `(%java-utf8-string bs 0 nil)` |
| `Arrays.sort(ns)`, `Integer.parseInt(s)` | `(java.util.Arrays.sort(int[]) ns)` whose body is the native `(%java-sort-numbers a 0 (length a))`; `(rontolisp.internal.Support.parseInt(String,int) s 10)` |

## Measured (2026-11-17)

javac's class, the spike's lowering and this front end's; s, JVM / precompiled wasm; bytes,
`.class` / `.wasm`:

| program | javac | spike | front end | bytes, spike -> front end |
|---|---|---|---|---|
| `Fib` | 0.14 | 0.21 / 0.18 | 0.20 / 0.17 | 25,978 / 5,194 -> 20,746 / 2,728 |
| `WrapInt` | 0.18 | 0.23 / 0.11 | 0.20 / 0.11 | 28,119 / 5,017 -> 21,995 / 2,508 |
| `Sieve` | 0.21 | 1.20 / 0.57 | 0.59 / 0.53 | 41,446 / 11,136 -> 37,366 / 10,819 |
| `WrapLong` | 0.12 | 3.57 / 7.74 | 0.14 / 0.04 | 27,604 / 7,049 -> 21,534 / 2,539 |

A step, the start
subtracted: `WrapLong` 1.3 / 1.2 ns, `WrapInt` 2.8 / 2.4 ns.

### j77 (2026-11-17)

The variant is the program's IR (`--dump-ir`) edited by hand; JVM / precompiled wasm /
precompiled component, s:

| question | as lowered | variant | verdict |
|---|---|---|---|
| a pattern's binding, 10^8 `if (s instanceof Circle c) .. else if (s instanceof Square q) ..` | 1.08 / 3.57 / 3.62 | `let` in the taken branch 1.09 / 3.25 / 3.37; the variable's stores at the head of the branch 1.05 / 3.24 / 3.38 | the cost is the `and`'s truth value, not the variable: `branch` |
| a dense `int` switch, 10^8 `step(i % 12, acc)` | 2.30 / 1.02 / 1.02 | `case`: the same `eql` chain | nothing to choose |
| a lazy class's test, 3*10^8 static calls | 0.96 / 5.31 / 5.31 | the class eager 0.99 / 4.93 / 4.93 | 1.3 ns a call on wasm, none on the JVM |

- The switch: a comparison costs 0.56 ns on wasm; javac's class takes 0.28-0.36 s, if-chain or
  `tableswitch`, and the JVM's 2.30 s is the method's once every arm runs, not the chain's
  (0.36 s with 8 cases taken, 1.95 s with 16; [hot-path-method-size.md](hot-path-method-size.md)).
- `examples/java/shop`'s `Discounts` stays lazy: its initializer makes a method reference, and a
  lambda body's effects count as the maker's. Not changed: leaving them out needs every call
  through a functional interface, an intrinsic's `funcall` included, to count its lambdas'
  bodies, to save 1.3 ns on wasm only.
- An anonymous class inside a lambda: a JDK 25 numbers it in the order written, the call around
  it resolved among overloads, and so does the front end (pinned:
  `a-local-and-an-anonymous-class-keep-the-locals-they-read`).

### j78 (2026-11-17)

`--dump-ir` edited for the variant; JVM / precompiled wasm / precompiled component, s; the
interpreter's at a fiftieth to a tenth of the rounds:

| question | as lowered | variant | verdict |
|---|---|---|---|
| the cast a compiler puts where a value is read through a type argument (`xs.get(i).length()`, `ns.get(i)`) | 1.20 / 2.69 / 2.76; 4.15 | `(or (null v) (simple-string-p v))` / `integerp` before each use: 1.07 / 3.79 / 3.66; 5.08 | trusted: the JVM pays nothing, wasm 6 ns an `integerp` and 18 ns a `simple-string-p` (+40% on this loop) for a heap only a raw type or an unchecked cast pollutes |
| `(or box (%java-null-unbox))` where the box was just made | 0.39 / 1.93 / 1.90; 8.65 | the test dropped: 0.35 / 1.82 / 1.83; 7.15 | kept: 0.17 ns a test on wasm, none on the JVM; only the interpreter would gain, for a flow analysis of where a box was made |
| the `Long` cons now that `long` arithmetic is one machine operation (boxing loops) | 1.56-1.69 / 1.78-1.82 / 1.83; 11.33 | a `Long` the bare integer: 1.44-1.46 / 1.46-1.61 / 1.49-1.51; 10.73 | kept: 10-20% of a loop that does nothing but box, and the cons is what tells a `Long` from an `Integer` (`equals`, `getClass`, a pattern, a `HashMap` key) |

## What a compiler reports and this does not, stated in `doc/*/java/deviations.md`

Checked: `private` (the unit is the top-level class), the access of a class or member from
another package ("A program of several files"), assignment to a `final` field or local, what
the flow decides ("The flow": unreachable statements, a missing `return`, definite assignment
and unassignment, effectively final captures), a written type argument outside its bound, a
field written through `? extends`, checked exceptions ("Exceptions"). Warned: the unchecked
warnings ("Warnings"), a catch clause nothing reaches. A value read through a type argument is
trusted ("j78"), a store into an array of references unchecked (measured: "The class of an
array"). The run time's exceptions are the language's, but a `NullPointerException` has no
message, a `ClassCastException` says nothing of modules and loaders, and one out of a static
initialization is not wrapped ("Exceptions").

## Tests

- **`JavaSpecE2eTest` over `java-spec.yaml`** (in `./mvnw test`): the cases in one file behind a
  class calling each `main`, run under the JDK running the test (the oracle leg: an expectation
  that is not the JDK's fails there), the interpreter, the JVM, wasm and the component; on the
  JVM the corpus, past one class's constant pool, loads `$PartN` classes
  (`JavaSpecE2eTest.runOnJvm`). A `standalone:` case is a file of its own (`at:`, `stderr:`,
  `files:`, `file:` as in `a-program-of-several-files-finds-its-classes-by-package`,
  `directory: true`, `modes:`: "Files"); a `refused:` case is refused by the JDK with `error` at
  that line and by the front end at the same line with a message starting the same. The
  interpreter's `standalone:` leg has the other legs' 300 s (`CliStack.callWithin`), fails by
  name where threads wait for ever and ends the threads left ([threads.md](threads.md), "A
  program's end ends its threads").
- **No thread case orders two threads by a sleep or a delay** (k14): with the legs beside each
  other under load a sleep orders nothing; a latch or a wait for the state the line prints
  (`while (..) Thread.sleep(1)`) does. A sleep stays where it IS the subject; a limit whose
  expiry would change a line is 60 s; `invokeAll`'s in `Handing`, which HAS to pass, is asked of
  a pool of one thread started beforehand. `Turns`' loops say their first turn through a
  `Runnable` (over a plain field a loop keeps its turn on wasm). A JDK's `ThreadPoolExecutor`
  text may say `pool size = 1` after `awaitTermination` answered true: the case waits for it.
- **`JavaLoweringTest`**: the table as emitted forms, names, constants, the refusals and compile
  errors with positions; `#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches` (the structures'
  names, and what a program reaches and no more:
  `Hooked`, `Utf16`, a class object, the stream classes, the fetch form's timeouts);
  `#aProgramOfSeveralFilesIsReadFromItsSourceTree` (an in-memory `JavaFiles`);
  `#aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches` (a reached body's refusal with its
  `reached through` lines, a class nobody has: `java.util.SplittableRandom`; an overload a JDK
  has beside the library's, `Currency.getInstance(Locale)`; the access, annotations);
  `#anErrorTheLoweringDependsOnIsReportedAtItsPosition` (an array cast no value passes, which
  flow error first, the columns);
  `#aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition` (`Class.getInterfaces()`);
  `#theLibrarysSourceIsJavaAJdkCompiles` (the library's clauses against the JDK's);
  `#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes` (a failing initialization's two forms,
  `%uncaught`); `#theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended` (above).
- **Tools.** `a-program-uses-a-library-read-as-source-from-its-source-path` (`standalone:`,
  `library:` / `provided:`);
  `JavaClassPathCliTest#aJavaProgramCompilesItsLibrariesFromTheSourcePath` (the two options, the
  coordinates); `SourceLanguageTest#javaClaimsItsExtension` (`isComplete`);
  `RontoLispCliStreamsTest#aJavaFileRunsCompilesAndIsRefusedWhereItCannot` (a session on a pipe;
  `test` and `format` refusing);
  `PlaygroundReplTest#theJavaPickKeepsItsDeclarationsAcrossBuffersAndRunsAProgram`;
  `SchemeLibraryTest#aCommonLispProgramReadsNoFrontEndsLibrary` (the gate); `DocExamplesTest` (a
  ` ```java ` fence is a whole program, its output the plain block after it; `deviations.md`'s
  pins the class of an array no record names); `ExamplesE2eTest` (`examples/java/shop/Main.java`).
- **The language.** Refused: `a-member-of-an-inner-class-typed-through-the-arguments-around-it`,
  `a-type-argument-outside-its-parameter-s-bound`, `a-field-written-through-an-extends-wildcard`,
  `a-field-through-super-in-a-static-method`,
  `a-private-field-of-a-superclass-is-not-read-by-its-simple-name`,
  `a-private-method-of-a-superclass-is-not-called-by-its-simple-name`, and cases of the
  annotations and of each definite-assignment and reachability error. The corpus cases
  `a-loop-is-a-while-and-its-exits-are-blocks` (what the flow accepts),
  `a-nested-class-is-static-or-holds-the-instance-around-it` (`o.super(..)`, `o.new I() { }`,
  `Outer.super.m()`), `an-interface-has-defaults-static-and-private-methods-and-constants`
  (`I.super.m()`), `a-class-is-a-structure-and-a-constructor-a-function` (`ClassesHiding`),
  `a-local-and-an-anonymous-class-keep-the-locals-they-read` (`LocalBase`),
  `the-methods-of-object-on-a-class-that-declares-them-and-on-one-that-does-not` (`classes`),
  `a-type-argument-is-found-from-the-arguments-the-target-and-the-lambdas`,
  `an-array-is-a-vector-with-the-default-of-its-element-type`. `a-class-is-a-value` is
  `standalone:` so that the corpus program holds no class object; refused beside it:
  `a-class-held-compared-with-a-literal-of-another`,
  `a-class-literal-assigned-to-the-class-of-another`, `two-class-literals-of-two-classes`,
  `a-class-literal-of-no-class-under-the-object-s-type`.
- **Exceptions.** `a-static-initialization-that-throws-leaves-its-class-unusable`,
  `the-run-time-raises-the-language-s-exceptions` (`charAt`: each arm of `%string-code`;
  `compared`), ci-spec `string-code-reads-a-character-s-code-or-minus-one`, the `standalone:`
  `an-uncaught-exception-of-the-program-s-own-class` (`at:` the first line starting `  at `),
  `the-class-the-program-starts-at-fails-its-initialization`,
  `an-uncaught-exception-ends-its-thread-alone`. Checked: the 13 `refused:` cases from
  `a-checked-exception-thrown-and-neither-caught-nor-declared` to
  `a-throws-clause-of-no-throwable`; `checked` and `named` in
  `try-catch-finally-over-one-condition-holding-the-thrown-object` (what must be ACCEPTED: the
  rethrow, the inferred clause, `close()`, a `finally` that drops); the last warning of the
  `standalone:` `the-unchecked-warnings-are-printed-before-the-program-runs` (`warnings:` the
  JDK's and the interpreter's standard error, the compile's for the other legs); ci-spec
  `a-cleanup-a-return-from-runs-is-outside-every-handler-it-left`.
- **Library classes.** `a-byte-stream-reads-and-writes-bytes-and-a-string-is-its-bytes` (`wide`: the
  UTF-16 charsets), `a-print-stream-a-reader-and-a-writer-over-streams-and-system-out-as-a-value`,
  `the-standard-input-is-read-as-bytes-and-through-a-reader` (`standalone:`; `stdin:` is what
  every leg reads), `the-streams-that-hold-nothing-take-back-follow-one-another-and-count-lines`,
  `a-matcher-keeps-a-region-tells-what-it-read-and-appends-its-replacements`,
  `format-renders-the-conversions-programs-write` (the `Locale` forms; `hashes`),
  `a-string-has-its-everyday-surface-and-two-constants-of-a-text-are-one` (`rest`),
  `the-boxes-parse-print-and-compare-and-math-is-strict` (`ulp` .. `scalb`; `bits`),
  `a-deque-an-optional-the-utilities-and-the-older-classes` (`later`),
  `the-functional-interfaces-of-the-library-are-source-in-the-subset` (`conversions`),
  `a-duration-counts-seconds-and-nanoseconds`, `threads-wait-are-notified-and-interrupted`
  (`Thread.sleep` of a `Duration`),
  `dates-times-and-instants-are-read-from-their-texts-and-computed-with` (where a JDK lists fields
  in an order of its run, the words before them); java-http-spec
  `a-request-and-a-connection-have-time-limits`, `fields-both-ways` (`firstValueAsLong`),
  `subset` (a request class's timeout). A corpus program holding a lone surrogate makes it with
  `new String(char[])`, never as a constant (wasm reads a constant's as `?`).
- **Streams.** `a-stream-hands-its-elements-on-one-at-a-time` (`closing`, `several`),
  `the-streams-a-program-writes-over-collections-arrays-texts-and-numbers` (the compensated sum
  of 200 seeded doubles), `a-collector-gathers-a-stream-and-the-type-arguments-are-found`
  (`Gathering`: the inference over the program's own classes),
  `a-gatherer-is-a-stage-holding-what-it-pushes-until-it-is-asked`; `numbers` in the
  spliterators' case, `drawn` in the streams' case, `concurrent` in the collectors' case. A line
  where this differs from a JDK by decision (a `push` in the middle of an element, a `peek` after
  `mapMulti` under a `limit`) is in no case, the JDK leg would refuse it; the probes of the k26
  artefacts hold them. What a stream's spliterator reports is `kept` in the spliterators' case
  (so the corpus's program is one that asks), a program's own `spliterator()` `Halves` in the
  standalone case of the enums' sets.
- **Thread cases.** The `standalone:` cases `threads-are-started-joined-and-hold-monitors` (the
  classes a JDK synchronizes), `locks-latches-queues-and-executors-hand-work-between-threads`
  (`stamps`, `phases`, `transfers`, `hooksAndSizes`) and
  `threads-share-concurrent-collections-and-completable-futures` (`accumulated`, `stagesLeft`,
  `completers`; `mapped`: `mapConcurrent`), both with static methods called from the end of
  `main` (`shown` drops the object's number);
  `a-scheduled-pool-and-a-timer-run-tasks-at-their-times` (`asked`; where an order by time is
  asked, delays of 600 against 20 ms, and what two threads ran sorted before it is printed);
  `threads-wait-for-one-another-again-and-again` (threads
  suspended and resumed: a buffer of two, a held monitor's entry, cleanups and catches that
  wait, `invokeAny`, a barrier's second round);
  `JavaSpecE2eTest#aProgramWhoseThreadsAllWaitIsRefusedWhereThreadsTakeTurns`.
