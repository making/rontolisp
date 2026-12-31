# `eq` is `eql`: numbers and characters compare by type and value

**Invariant (all four backends):** `eq` and `eql` are one predicate. Aggregates (cons,
instance, allocated string, closure, array, hash table) compare by reference; symbols by
identity (interned offset on wasm); a number or a character by type and value. `-0.0` and
`0.0` stay distinct, a NaN is `eq` to itself, `(eq 3.0 3)` is NIL. Pinned by `ci-spec.yaml`
`eq-on-numbers-is-eql` and `scheme-spec.yaml` `eq-on-numbers-is-eqv` (Scheme `eq?`, `memq`,
`assq` lower to `eq`).

**wasm-GC needs no object for a literal operand** (`WasmEmitHelper.tryEmitDirectComparison`,
value and test position, so `case` and `ecase` too). Against `nil` it is `null`. A keyword or quoted
symbol is a `ref.test` of the
other operand and its id against the name's offset, `%symbol-is`'s test, with the name still
recorded as spelled so the gates read the same program (not one the implementation quotes,
`%unspelled-quote`). So is `t`: `ref.eq` with the global that holds
it would be wrong, `(intern "T")` is another reference of the same id. A character is the test of its
type and of its code ("A set of characters", below). An integer in the i31 range is `ref.eq`
alone, since `_int_new` never boxes one; a quoted fixnum (`case` quotes its keys) is the bare one,
and a `(length x)` answers one, so `eq` of two lengths is three instructions. So is `=` at the
speed levels, of a `length` and another or a literal of the i31 range (`tryEmitLengthEquality`,
2026-12-25: two integers are `=` where they are the same integer; Java's `isEmpty()`), where the
fused compare unboxes one side: spring-di's default module -2,432 B / -218 gzip -9.
**An unboxed local of no shadow against an integer literal compares its slot**
(`tryEmitRawLocalComparison`: `local.get; i64.const K; i64.eq`, any literal a `long` holds): the
slot is an integer at every read, and two integers are `eql` where they are the same integer.
Its box for each comparison was the range test and `_int_new`'s arm, 22 B and a possible
allocation a key of a Java `switch` over an `int` its method computes with: spring-di -6,886 B
(2026-12-25). Pins: `WasmLispCompilerTest#aChainOverIntegerKeysIsATable` (under 20 B a key, 40
before), `testsupport/DeclaredIntegerProgram`'s `pick` (keys past a fixnum, the least and the
greatest int).
**Two boxes of one number may be one object, and a body's are made one** (`am.ik.wasm.WasmValuesOnce`,
[optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A value computed again,
computed once"): a number past the i31 range boxed twice is boxed once, and the box it came in is its
box. No operator tells: a comparison of two is by value (`_eql_tail`), a table under `eq` hashes one by
its value, and nothing stores into one. So is none of an `_int_new` a fresh object to rely on.
A `%obj-which` name dispatch split of two leaves of opposite truth is the `i64.lt_u`/`i64.ge_u`
alone (`WasmInstanceCompiler.emitRunNode`). `--no-gc` has no `case` and refuses `(quote 3)`. Both are smaller than the general comparison, and the first
was a `_str_build` per evaluation. Pinned by ci-spec `eql-of-a-literal-and-a-literal-evaluated-twice`
and `a-test-over-literal-symbols-and-through-a-let`.

### A set of characters (wasm-GC, 2026-12-31)

A character is an object (`TYPE_CHAR`), so `(eql c #\a)` was the literal's global and a call of
`_eql_tail` a miss, and `(find c "ab")` a walk over the string, each of its characters made to be
compared. Where only the truth is asked, all is the code read once:

- `eq`/`eql` with a literal: `ref.test $char` and the code's compare; at the size levels
  `_chr_is(x, code)`.
- `(member x '(#\a ..))`, `(find x "..")` and an `or` of `eql`s of one variable with literals, or the
  `let` it expands to (`WasmConditionCompiler`; an `or` over symbols is `emitStringIdAmongTest`'s):
  `WasmCharacterSet`. In line, `i64.eq` a code, or a bit of one 64-bit mask for more than three codes of an
  aligned window of 64; at the size levels `_chr_is`, or `_chr_in(x, start, mask)` for those within 32 of
  the least. A `find` of more than eight tests, or at size of more bytes than its string and its call, stays a walk.
- **Literals of several kinds, a `member`'s list or a `case` arm's keys, are a test a kind joined by `i32.or`**
  (`WasmConditionCompiler.tryCompileAmong`): `null`, the characters', the symbols' ids', a `ref.eq` an integer. Each
  reads the item from a local: a plain one, or an unboxed one of no shadow (its slot, 5 bytes a key), where it is, and
  any other form bound once. The walk is left to an element of another kind (a float, a bignum, a string, a cons), to
  more than 32 elements that are no characters, to an async body, and to a `member` asked for its value.
- A dispatch over characters is a table where that is fewer bytes ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
  "A chain over integer keys, a table").

**Trap: a code is no address.** An `i32.const` below the data's end pins the string-blob range it lands
in, so a code is written one byte longer than it needs (`WasmEmitHelper.number`), which the shaker reads
as a number.

Measured against `3c90ddebe7` with `WasmValuesOnce`'s calls that do not come back in it ("A value
computed again" there), raw / `gzip -9`: a jzon parse and stringify 244,899 / 93,720 -> 243,073 / 93,508, at
size 135,018 / 72,491 -> 134,745 / 73,101 (the code section's gzip 56,239 -> 56,229; the rest is where
gzip cuts its blocks); hello-clack's Worker 144,535 / 80,155 -> 144,129 / 80,080, hello-ningle's
490,532 / 246,401 -> 490,127 / 246,485, httpbin's 70,500 / 36,101 -> 70,355 / 36,042. jzon's parse, the
least / the median of 7: 254 / 280 -> 191 / 212 ms, stringify 35 / 35 -> 27 / 28.

Pins: `WasmLispCompilerTest#aNameDispatchArmIsAnOffsetCompare` (no global and no list or string left; an `eql` with
nil the bytes of `null`),
ci-spec `eql-of-a-literal-and-a-literal-evaluated-twice` and
`a-test-over-literal-symbols-and-through-a-let`.

**What the tests of several kinds took off** (2026-12-31, against `4f25449133`, raw / `gzip -9`): a jzon parse and
stringify 242,963 / 93,470 -> 241,760 / 93,035, at size 129,969 / 72,240 -> 129,747 / 72,130; at size hello-ningle's
Worker 461,876 / 236,975 -> 461,690 / 236,776, hello-clack's 138,025 / 78,073 -> 137,953 / 78,028, spring-di 852,555 ->
852,509; zlib 79,176 / 31,251 -> 79,076 / 31,227; httpbin's the same bytes, a Java row of `size-report` 0 to 21 less. No program
larger at any level, the rows and 160 small ones; a list's site 60 to 128 B less at the default level and 56 to 66 at
size, an `or` of six kinds 23 and none, an `eql` with nil 5 and none. CPU ns a test, its loop in it (the least of five,
10,000,000 elements), the walk of a list of nil, integers, characters and symbols -> the tests, by where the item is:

| the list | the first | the middle | none of it |
|---|---|---|---|
| 2 | 11 -> 7 | 30 -> 9 (the last) | 31 -> 8 |
| 4 | 12 -> 9 | 51 -> 11 | 57 -> 12 |
| 8 | 13 -> 12 | 67 -> 12 | 113 -> 11 |
| 16 | 11 -> 13 | 97 -> 15 | 224 -> 12 |
| 32 | 12 -> 12 | 184 -> 16 | 421 -> 19 |

`(eql x nil)` 11 -> 5. At size, where the loop is 36 to 40: of 4, 49 -> 63, 101 -> 79 and 100 -> 49; of 16 the first
50 -> 103 and none 273 -> 69. Every test is made, so a hit on the first element of a long list is the one case that
costs more.

Left: a character local is a box; a `char=` chain is a test a comparison; a `find` whose answer is used walks. ns a test,
its loop and the read of the element taken off (2026-12-31, the default level, 10,000,000 elements, the least of nine):

| test | ns |
|---|---|
| `(char= c x)`, `(eql c #\e)`, `(eql c x)` of one object | 1 |
| `(eql c x)`, two characters neither a literal; of symbols; of integers | 7; 4; 0.3 |
| `(member c '(#\e #\Newline))`; `(or (null c) (eql c #\Newline))` | 2; 2 |
| `(member c '(nil #\Newline))`; `(member c x)`, X a list of two | 2; 27 |
| `(find c "eq,;")`, its truth; its value | 3; 40 |

`(eql (char s i) x)` is 9 more than `(char= (char s i) x)`: the character is made to be compared. No site of a jzon
parse and stringify, hello-clack or `words.lisp` has such an operand, and jzon's 58 calls of `_eql_tail` would
each grow by an arm in line.

## Host objects (interpreter and JVM; wasm has none)

**`eq`/`eql` on a `java:` host object is identity; `equal`/`equalp` ask its `equals`.**
Clojure's `identical?` (`==`) and SBCL's eq/eql are the oracles; `=` (oracle `Util.equiv`)
asks `equals`, so `equal` keeps doing it (a host collection included).

- Interpreter: `LispEquality.eql` compares two `LispJavaObject`s by `ref() ==` (the wrapper is
  fresh per Java call, its record `equals` is `ref.equals` and stays `equal`'s answer);
  `LispHashTable.Key.placementHash` hashes one by `identityHashCode(ref)` in an eq/eql table.
- JVM, in a `java:` program only (`hostTest` = `JvmJavaDirectSites.host()`, `_jhost`; a
  program without `java:` emits the old bodies): `_eqv`'s final `equals` arm sends a host to
  identity, `_equal` asks a host's `equals` before delegating to `_eqv`, `_hash` uses a host's
  own `hashCode` (a host `ArrayList`/`Map` was identity-hashed and identity-compared under
  `equal`: two empty host lists were `equal` T interpreted, NIL compiled), and
  `JvmHashRuntimeBuilder.emitKeyHash` identity-hashes a host in an eq/eql table.
- `equalp`'s last arm (`LispPreludeLibrary`, all four backends) is `equal`, not `eql`: same
  answer for every Lisp value reaching it, `equals` for a host -- what an equalp table
  (fold leaves a host as is, then `equal`) already answered.
- `%remf-tail` compared with the key's own `equals` on both backends (interpreter: two fresh
  `"s"` one key; JVM: a nil key `NullPointerException`, a character never found, a host by
  `equals`). Both now go through eq (`Environment.isEqStrict`, the JVM `_pEql` helper via
  `JvmEqGeneralCompiler.emitCall`). Pins: `PropertyListFixture` (interpreter, JVM, wasm).
  The wasm walk also answered NIL for a pair removed past the first key (measured 2026-10-04,
  both wasm backends; `br` out of the `if` targeted the void `$nil` block, one label short of
  `$result`, which dropped the `t`). Now T on all four, pinned by the fixture's answer rows and
  ci-spec `remf-answer-past-the-first-key`; the fix is one operand byte, so no size moved
  (a program without `remf` is byte-identical).
- Before (measured 2026-10-04): `(eq (java:new "java.io.File" "x") (java:new "java.io.File"
  "x"))` T on both; on the JVM the LEFT operand's `equals` decided, so a reify/proxy whose
  `equals` answers true was `eq` to `t` and `1` and printed as `true` (the printer's first
  arm is `(eq x t)`); a mutated host key was lost in an eq table on both.
- What relied on `equals` (measured 2026-10-04, an interpreter probe logging every eql of two
  distinct `equals`-equal hosts): none of 89 Clojure probe programs, `examples/jvm/*` or
  `examples/clojure/demo.clj`; no existing test failed. In-tree: `equalp`'s last arm and
  the two `%remf-tail` walks above.
- Cost (2026-10-04): programs without `java:` are byte-identical on the JVM and wasm except
  `equalp`'s method; a `java:` program grows by the host arms and `_jhost`. `eql` speed over
  symbols and fixnums is unchanged on the JVM, with and without
  `java:`; the interpreter within noise.
- Pins: `JavaInteropPrograms.HOST_IDENTITY_PROGRAM` (`JavaInteropTest` /
  `JvmJavaInteropCompilerTest#eqAndEqlOnHostObjectsAreIdentity`),
  `ClojureInteropTest#identicalOnHostObjectsIsIdentity` (oracle-identical).

### `equal` of a host object and a Lisp value (decided 2026-10-04)

- A host object on the LEFT asks its `equals`, handed what an `Object` parameter receives:
  nil's `null`, another host object, or the receiver rule's one object
  ([java-interop.md](java-interop.md), "A Lisp value as a `java:call` receiver"); any other
  value (symbol, cons, vector, ratio, function, table) is `equal` to no host object and
  `equals` is not asked. A Lisp value on the left is never `equal` to a host object. Clojure's
  `=` asks its left operand (`Util.equiv`), so `%clojure-equal`'s `equal` arm agrees.
- Why not convert a list or vector to the `ArrayList` a `java:call` argument gets: a host
  list would then be `equal` to `(1 2)` while `(1 2)` is not `equal` to it. With atoms
  only, a host object honouring `equals`' symmetry is never `equal` to a Lisp value (every
  converted image is a final JDK class -- `String`, the boxes, `BigInteger`, `Character`,
  `Boolean` -- that no host object is, `unmarshal` turns them into Lisp values), so only
  an `equals` breaking symmetry answers T, and then as in Clojure and Java.
- The `equal` hash is unchanged: a host hashes by its `hashCode`, a Lisp value
  structurally. They could agree only for an `equals` breaking symmetry, for which a table
  promises nothing (`java.util.HashMap` neither).
- Copies: interpreter `LispEquality.equal` over `LispJavaObject.receiverObject` (also
  `JavaInterop`'s receiver, its one interpreter copy); JVM `_equal`'s host arm over
  `_jrecv` (`JvmJavaDirectSites.receiver()`, passed in as `hostReceiver`).
- Before (measured 2026-10-04): the interpreter answered NIL for every Lisp value (the
  `LispJavaObject` record's `equals` refuses another record type); the JVM handed `equals`
  the compiled representation (a framed `"\"s\""`, an `int[]` character, `"T"`, a symbol's
  name, a cons `Object[]`, a ratio), so a reify answering true was `equal` to all of them;
  clj `(= p [1])` was true on the JVM (oracle false).
- Cost (2026-10-04): programs without `java:` byte-identical (wasm P1, `--optimize=size`,
  component, JVM jar: hello_world, pi_approx, zlib, calc, contact-book, word-frequency,
  sorting, error-handling, `demo.clj`). A `java:` program using `equal` grows by the arm
  (+23 B, `life-gui.lisp`) or, when it had no `_jrecv`/`_jkind`, by them too (+597/598 B
  class `java-store.lisp`/`swing.lisp`, +287 B the pinning program); `java-interop.lisp` (no `equal`) unchanged. Speed
  within noise: interpreter 10.8M `equal` over atoms, JVM 108M in a `java:` program.
- Pins: `JavaInteropPrograms.HOST_EQUAL_LISP_VALUE_PROGRAM` (`JavaInteropTest` /
  `JvmJavaInteropCompilerTest#equalOfAHostObjectAndALispValueAsksEqualsWithTheValueAsJavaSeesIt`),
  `ClojureInteropTest#equalsOfAHostObjectAndAValueAsksTheLeftOperand` (oracle-identical),
  `JavaBridgeTemplateParityTest#theBridgeAndADirectSiteCallALispValueAsTheSharedRuleSays`
  (the interpreter copy beside the bridge's and `_jrecv`).

### Clojure `=` of a host collection (decided 2026-10-04)

- The oracle's `Util.equiv` hands a pair holding an `IPersistentCollection` to that
  collection's `equiv` (`pcequiv`), which takes a `java.util.List` (element by element with a
  sequential), `Map` (with a map) or `Set` (with a set) of its kind, either operand first;
  `equals` is never asked. `%clojure-equal` asks `%clojure-host-equal-p` last, after `equal`
  answered NIL (`(t (or (equal a b) ...))`, and before `(t nil)` in `%clojure-sorted-equal`):
  `equal` hands a host no collection (above), so the order changes no answer. CL `equal` is
  untouched (the symmetry argument above).
- The walk reads the host through `toArray` (unmarshalled: atoms become Lisp values, a nested
  host collection stays one and recurses through `%clojure-equal`) and looks each key or
  member up in the CLOJURE side by its own lookup (`%clojure-sorted-lookup`: `=`, a sorted
  one's comparator), sizes compared first. Iterating the host side is forced: a keyword key
  cannot be marshalled for a host `containsKey`. Not an iterator: `(java:call it "hasNext")`
  on a `HashMap$EntryIterator` is refused (declared on the non-public `HashIterator`).
- A host collection is no structural key, and `%clojure-hash` is unchanged: a table finds it
  by its own `equals`/`hashCode`. The oracle agrees for its hash maps and sets
  (`(contains? #{[1 2]} al)` false) and not for its array maps, which scan by `=`
  (`(get {[1 2] :v} al)` `:v`, here nil; `frequencies` likewise). Making it a key would put a
  host test on every lookup and break `(count (set [al [1 2]]))` 2, the oracle's answer.
- Not modeled: Java `equals` between host keys that unmarshal to one Lisp value (an
  `Integer` and a `Long` key are both `1`), a host `Boolean.FALSE` element (unmarshalled to
  nil, `java-interop.md`), `nil` as the empty list (`(= (java.util.ArrayList.) nil)` true, like
  `(= [] nil)`).
- A `java:` program only: the test is the second of `ClojureArms.Family.HOST`'s, so a program
  naming no `java:` operator sheds the arm and both bodies are what they were.
- Checked 2026-10-04 (oracle clj 1.12.6): 51 pairs of lists, maps, sets, sorted collections,
  records, lazy and infinite seqs, nested host lists -- 29 answers wrong before, oracle-identical
  after on the interpreter and the JVM; `List/of`, `subList`,
  `unmodifiableList`, `Map/of`, `ConcurrentHashMap`, `LinkedHashMap`, `TreeMap`, `Set/of`,
  `TreeSet`, `LinkedHashSet`, `keySet` agree too.
- Cost: programs without `java:` byte-identical (wasm P1, `--optimize=size`, component, JVM
  class: `demo.clj`, a 10x10 `=` matrix over every kind incl. sorted, a `defn` over `=`; all
  four backends print the same). A `java:` program reaching `=` grows by the two functions,
  `%clojure-host-instance-p` and `%clojure-sorted-lookup` (a first cut through
  `%clojure-set-count` pulled the seq runtime). Speed: a `=` loop in a `java:` program is
  unchanged on the JVM; the interpreter, which keeps the arm, pays the call into
  `%clojure-equal` and the type tests ahead of `%clojure-lisp-value-p` on host-heavy `=`
  loops, and mixed programs are within noise.
- Pins: `ClojureInteropTest#aHostCollectionIsEqualToAClojureCollectionOfItsKind`
  (oracle-identical), `ClojureLibraryTest#aProgramNamingNoJavaOperatorComparesWithoutTheHostCollectionArm`.

## Why not box identity (SBCL's answer)

CLHS (`eq`, its notes and examples) leaves `eq` on numbers and characters implementation-dependent
(a number may be copied at any time). Before 2026-09-19 the backends split: the interpreter
and the JVM answered NIL for any two floats or ratios -- even `(eq x x)` -- and wasm answered
box identity (`(eq x x)` T, two equal computed floats NIL); complex was T on the interpreter
and the JVM and NIL on wasm; SBCL answers T for `(eq x x)` and NIL for two separately
computed doubles (a single-float is immediate there, so T).

Identity cannot be made to agree: the JVM keeps a declared `double-float` local unboxed and
re-boxes it at every use (`(same y y)` compiles to two `Double.valueOf`), wasm keeps one
struct, the wasm no-gc and int-fusion paths hold raw scalars. An identity answer would
depend on the optimizer. Value equality is what every backend can compute from the value
alone, and it is what the backends already did for bignums and characters.

## Mechanics

- Interpreter: `LispEquality.eq` delegates to `eql`; `LispHashTable`'s `TEST_EQ` compares with it
  and hashes a number by value, as for `eql`.
- JVM: `eq` and `eql` sites share the per-class `_pEql` helper over `_eqv`; the `_eq` numeric op is
  gone. `JvmHashRuntimeBuilder`'s chain `Compare` sends test code >= 2 (eql, eq) to `_eqv`, which
  therefore takes nil (null) on either side: identity first, then a null operand is a miss (a
  stored `nil` key in an `eql` table threw an NPE until 2026-10-31).
- WASM: `WasmEmitHelper.emitEqlComparison` is every site (`eq`, `eql`, the conditional fusion,
  `catch` tags, `remf`, the hash bucket scan): `ref.eq` inline, then inline the symbol/string
  offset compare and the i31 miss (an i31 is eql only to itself), then one call to `_eql_tail`
  (`FUNC_EQL_TAIL`, `WasmRuntimeBuilder.buildEqlTailBody`: float, char, bignum, bigint, ratio,
  complex; and, in a `--native` `objc:` program only, two Objective-C pointers by address --
  [objc.md](objc.md), "--native"). In a module with none of those boxes the fold makes the tail `i32.const 0` and
  `WasmPeephole` removes every call of it (`.kb/optimize-dead-code-elimination.md`).

## Cost (2026-09-19)

Programs with no `eq`/`eql` site are byte-identical; JVM jars shrink by one helper instead
of two.

Speed, wasmtime, repeated misses on a 10-element list search: symbol `eq` misses
unchanged; fixnum `eql` misses faster from the inline i31 exit; float `eql` misses slower from the call
into `_eql_tail`. JVM unchanged within noise.
