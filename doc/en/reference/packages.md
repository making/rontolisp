# Packages

rontolisp has a small namespace (package) system with a set of built-in packages, plus [user-defined packages via `defpackage`](#user-defined-packages-defpackage):

- **`cl`** — the standard package. All built-in functions, macros, special forms and the `*package*` variable belong here.
- **`cl-user`** — the default working package. It *uses* `cl`, so standard symbols are available unqualified. The current package when a program starts. User definitions go here. In a program that spells a Gray stream name there (`fundamental-character-output-stream`, `stream-write-char`, ...) it uses `sb-gray` too, the package of those names, as SBCL's does. See the [Gray Streams guide](../guides/gray-streams.md).
- **`rontolisp`** — a package for implementation-specific symbols. `rl` is a built-in nickname. It does **not** use `cl`. It owns the `version` function.
- **`linalg`** — numpy-style vector/matrix operations (`linalg:zeros`, `linalg:matmul`, `linalg:solve`, ...), implemented once in Lisp source and available in every backend. `la` is a built-in nickname. It does **not** use `cl`. See the [Vectors & Matrices guide](../guides/linear-algebra.md).
- **`torch`** — a PyTorch-style tensor with reverse-mode automatic differentiation and an `nn`-style module layer, the optimizers and the training-loop plumbing (`torch:tensor`, `torch:matmul`, `torch:backward`, `torch:linear`, `torch:cross-entropy-loss`, `torch:adam`, `torch:step`, ...) over the `linalg` kernels, implemented once in Lisp source and available in every backend. It does **not** use `cl`. See the [Neural Networks guide](../guides/neural-networks.md).
- **`geom`** — solid modeling over the `linalg` kernels: rigid transforms, a scene graph and boundary-represented solids with a cached triangle mesh (`geom:box`, `geom:cylinder`, `geom:attach`, `geom:mesh`, `geom:volume`, ...), implemented once in Lisp source and loaded on first use, like `linalg`. It reaches for nothing outside `linalg`, so it is available in every backend. It does **not** use `cl`. See the [Solid Modeling guide](../guides/solid-modeling.md).
- **`java`** — Java interop, on the interpreter (`java -jar rontolisp.jar`) and in JVM-compiled classes, not on the WASM backend; the native binary compiles it, but interprets only a part of it. It does **not** use `cl`. It owns `new`, `call`, `static`, `field`, `proxy`, `reify`, `subclass`, `handle` and `view`; see the [Java interop guide](../guides/java-interop.md).
- **`objc`** — the Objective-C runtime and AppKit through the foreign function API, macOS only: the interpreter (`java -jar rontolisp.jar` and the `rontolisp` native binary), a compiled `.class` / `.jar` and a `--native` executable for Apple silicon, never a `.wasm`. It does **not** use `cl`. It owns the names of LispWorks 8.1's Objective-C interface (`invoke`, `invoke-bool`, `invoke-into`, `retain`, `release`, `define-objc-class`, `define-objc-method`, ...), blocks (`make-objc-block`, `with-objc-block`, ...), the conditions `objc-exception` and `ns-error`, and its own `on-main`, `data`, `bytes` and `objectp`; beside it, `cocoa` holds the Foundation structures and the notification observers, and `fli` the part of LispWorks' foreign language interface the manual's examples use (`define-foreign-function`, foreign objects and pointers). See the [macOS GUI guide](../guides/objc-appkit.md).
- **`appkit`** — a Cocoa widget layer over `objc` (`appkit:window`, `appkit:label`, `appkit:button`, ...), implemented once in Lisp source and loaded on first use, like `linalg`. It does **not** use `cl`. Same guide.
- **`metal`** — a Metal drawing surface on an `appkit` window over `objc` (`metal:attach`, `metal:library`, `metal:pipeline`, `metal:buffer`, `metal:frame`, `metal:run`, ...): the layer, the device, the command queue and the render pass every Metal program writes identically. Implemented once in Lisp source and loaded on first use; macOS only, like `objc`, and it stands on its own — `geom` and `scene` are not needed to use it. It does **not** use `cl`. Same guide.
- **`scene`** — a 3-D viewer for `geom` solids over `metal` (`scene:viewer`, `scene:add`, `scene:fit`, `scene:camera`, `scene:animate`, ...): an orbit/pan/dolly camera, a ground grid, axis triads and an animation hook, with no per-triangle work in a frame. Implemented once in Lisp source and loaded on first use; macOS only, like `metal`. It does **not** use `cl`. See the [Solid Modeling guide](../guides/solid-modeling.md).
- **`asdf`** — a limited, API-compatible subset of ASDF (system definitions): `defsystem` and `load-system`. It does **not** use `cl`. See the [Systems guide](../guides/asdf-systems.md).
- **`ql`** — a limited, API-compatible subset of Quicklisp: `quickload` downloads a system from the real Quicklisp distribution and loads it through the `asdf` subset, and `update-dist` refreshes a dist's index. `quicklisp` is a built-in nickname. It does **not** use `cl`. See the [Systems guide](../guides/asdf-systems.md#downloading-with-quickload).
- **`ql-dist`** — Quicklisp's distribution machinery, of which the one member a program writes is `install-dist`: it adds another Quicklisp-format distribution ([Ultralisp](https://ultralisp.org/), or any distinfo URL) to the dists `ql:quickload` searches. It does **not** use `cl`. See the [Systems guide](../guides/asdf-systems.md#adding-a-dist-ultralisp).
- **`uiop`** — ASDF's portability layer, registered as 15 sub-packages (`uiop/os`, `uiop/pathname`, ...) that `uiop` re-exports, so both spellings of a member name the same symbol. It does **not** use `cl`. See [The uiop Package](uiop.md).
- **`usocket`** — a [usocket](https://github.com/usocket/usocket)-compatible shim over the `rontolisp:tcp-*` socket built-ins (`usocket:socket-connect`, `usocket:socket-listen`, ...), implemented once in Lisp source; also registered as the built-in ASDF system `"usocket"`. It does **not** use `cl`. See the [TCP Sockets guide](../guides/tcp-sockets.md#the-usocket-compatible-shim).

A symbol can be referenced with a package qualifier: `package:symbol` (e.g. `cl:car`, `rontolisp:version`) reaches the package's external (exported) symbols, and `package::symbol` reaches any of its symbols, internal ones included — the same single/double colon distinction as Common Lisp (see [External and internal symbols](#external-and-internal-symbols)). `*package*` holds the current package — as the package keyword `find-package` answers, so `(eq *package* (find-package ...))` holds — and `(in-package name)` switches it (the name is a keyword, a symbol, or a string: `:rontolisp`, `rontolisp`, `"rontolisp"`). Like Common Lisp's, `*package*` is a dynamic variable read when a form runs: a function reads the package current at call time, `(let ((*package* ...)) ...)` binds it for the extent, `with-standard-io-syntax` binds it to `cl-user`, and `setq` assigns it. The standard Common Lisp names `common-lisp` and `common-lisp-user` are built-in **nicknames** for `cl` and `cl-user`, so portable `(:use #:common-lisp)` clauses and `common-lisp:car` references resolve; the shorthands `rl` and `la` are built-in nicknames for `rontolisp` and `linalg`, and `quicklisp` for `ql`. User packages can register their own nicknames with the `defpackage` `:nicknames` clause. `keyword:foo` and `keyword::foo` read as the keyword `:foo`.

```lisp
(print *package*)              ; => :CL-USER
(print (rontolisp:version))    ; the build's own version plist
(print (gethash "n" (rl:json-parse "{\"n\": 41}")))  ; => 41
(print (la:to-list (la:from-list '(1 2 3))))        ; => (1.0 2.0 3.0)
```

[`rontolisp:version`](functions/rontolisp-version.md) returns the same information as `rontolisp --version`, as a property list `(:version "0.1.0-SNAPSHOT" :build-timestamp "..." :git-commit "..." :git-branch "...")`. Its timestamp and revision are whatever the running build was made from, so no fixed result is shown for it here.

Because the `rontolisp` package does not use `cl`, standard symbols must be qualified with `cl:` inside it, while `version` (which it owns) is available unqualified:

```console
(in-package rontolisp)
(cl:print (version))           ; the rontolisp package owns version
(cl:print (cl:car '(1 2)))     ; standard symbols need the cl: prefix here
```

In a package that does not use `cl`, a standard name without the prefix is an ordinary symbol of that package, as in ANSI Common Lisp: it can be a parameter, a variable, a `loop` keyword or the package's own definition. Calling one the package does not define signals `undefined-function`, and the report says what was probably meant. The interpreter prints it under the report, and a compile puts it in its warning:

```console
Unhandled condition: The function RONTOLISP::CAR is undefined
  at app.lisp:2
  (use CL:CAR)
```

`t` and `nil` are no exception: there they are `cl`'s only where the package imports them or uses a package that exports them, and otherwise the package's own (or those a used package exports, such as coalton's `Nil`). `()`, `cl:t` and `cl:nil` are `cl`'s everywhere. The compile paths read a form before the forms ahead of it run, so a package a macro defines, rather than a `defpackage` form, reads them as `cl`'s there.

The default package `cl-user` is empty and uses `cl`, so ordinary programs do not need any qualifiers.

## External and internal symbols

As in Common Lisp, each package distinguishes its external (exported) symbols
from its internal ones, and the two qualifier spellings differ in reach:

- `package:symbol` (single colon) references an **external** symbol only.
- `package::symbol` (double colon) references **any** symbol of the package,
  internal ones included.

The built-in packages export their entire documented API: every standard `cl`
symbol is external, and so are all the `rontolisp` and `java` functions in this
manual (so the double colon is never *required* for them, though
`rontolisp::version` is also accepted and means the same as
`rontolisp:version`). Internal symbols follow the `%` prefix convention — for
example `rontolisp::%json-parse`, the fixed-arity helper behind
[`rontolisp:json-parse`](functions/rontolisp-json-parse.md) — and are
implementation details that may change without notice. `cl-user` exports
nothing, like the Common Lisp `COMMON-LISP-USER` package, so on the rare
occasion a `cl-user` symbol needs a qualifier it is written `cl-user::name`.

A single-colon reference to a non-external symbol is an error at read/compile
time:

```console
CL-USER> (rontolisp:%json-parse "1")
Error: The symbol %json-parse is not external in the rontolisp package (use rontolisp::%json-parse)
```

A package's export set comes from its definition — the built-in packages export
their documented API, a user-defined package its `(:export ...)` clause — and
[`export`](functions/export.md)/[`unexport`](functions/unexport.md) adjust it
afterwards. A symbol defined while `(in-package rontolisp)` is in effect is
interned into the `rontolisp` package as an internal symbol, so from other
packages it must be referenced with the double colon.

Exporting changes which qualifier *reaches* a symbol, never which symbol it is,
so an `export` may come before or after the definitions it publishes. One
deviation from Common Lisp: a symbol exported after it was first named keeps the
double colon when *printed* from a package where it is not accessible — the
qualifier is stored with the symbol here rather than recomputed at print time —
though both spellings name the same symbol.

Whether a qualifier is printed at all follows Common Lisp's accessibility rule:
`prin1`/`print` (and `~S`) print no qualifier for a symbol accessible in the
current `*package*` — the package's own symbol, one inherited through `:use` as
an external, or an imported one — and `pkg:name` / `pkg::name` otherwise;
`princ`/`~A` never print one. So under `(in-package :mypkg)` the `helper` below
prints as `HELPER`, and from `cl-user` as `MYPKG::HELPER`. A standard symbol
printed from a package that reads its name as another symbol prints as
`COMMON-LISP:name`, a `cl-user` symbol outside `cl-user` as
`COMMON-LISP-USER::name`. Nothing but a keyword is accessible in `KEYWORD`, so
binding `*package*` to `(find-package :keyword)` prints every other symbol in full.
Two gaps on the compile paths. Of the symbols the program spells neither in a form nor
in a string literal it reads or interns (the name is computed, or comes from a stream),
a `cl-user` one prints bare under a package that uses `cl`, and one the package imports
keeps its qualifier. And under a built-in package that only a file loaded by a library makes
current (Clack's application file), a symbol the package inherits, imports or
re-exports keeps its qualifier.

## User-defined packages (`defpackage`)

New packages are defined with [`defpackage`](special-forms/defpackage.md):

```lisp
(defpackage :mypkg (:use :cl) (:export :greet))
(in-package :mypkg)
(defun greet (name) (concatenate 'string "hello, " name))
(defun helper () 42)                  ; not exported: internal
(in-package :cl-user)
(print (mypkg:greet "world"))         ; => "hello, world"
(print (mypkg::helper))               ; => 42
```

Like `in-package`, `defpackage` is a **literal, top-level directive consumed at
read/compile time**, so packages are defined in source order, before any use.
The supported clauses are `(:use package...)`, `(:export symbol...)`,
`(:nicknames name...)`, `(:import-from package symbol...)`,
`(:shadowing-import-from package symbol...)`, `(:shadow symbol...)`,
`(:intern symbol...)` and `(:local-nicknames (nick actual)...)`, plus
`(:documentation "...")`/`(:size n)` which are
accepted and ignored; the name and the clause arguments are keywords, bare
symbols, strings, characters (`#\H` names `"H"`), or uninterned symbols
(`#:name`, the portable defpackage idiom). A `:shadow`ed name always resolves to
the package's own symbol inside the package -- never to the `cl` (or any used
package's) symbol of the same name -- so a library can define its own
`digit-char-p` or `defconstant`; `:intern` adds a name the package owns without
exporting it -- unless a used package exports the name, in which case the
package inherits that symbol, as in Common Lisp. Any other clause is an error, and so is using a
package that does not exist yet. `:size` and `:documentation` may each appear
once; the names given to `:shadow`, `:shadowing-import-from`, `:import-from`
and `:intern` must be pairwise disjoint, as must those of `:intern` and
`:export` (a `program-error`). Importing a name the source package does not
have is a `package-error` whose `continue` restart interns the name there;
since a package's table can lack a name Common Lisp would have interned there
(the compiled backends do not record a symbol that was only read, and no
backend records the names a `defstruct` derives), this is checked only for a
package made by `defpackage`/`make-package` that no source has been read into
yet. A `defpackage` that runs at run time (inside a function
body, or through `eval`) signals these as conditions a handler can catch; a
top-level one fails at read/compile time. A malformed `defpackage` or `in-package`
handed to `eval` gives the same condition on every backend: a wrong number of
arguments (an `in-package` with a dotted tail included) is a `program-error`, a
dotted clause or option list a `type-error` of `LIST` carrying the value that ends
it, and an `(:import-from)`/`(:shadowing-import-from)` clause without a package
name a `package-error`. A `defpackage` naming a package that already
exists MODIFIES it (Common Lisp's rule): the clauses merge into what is there,
which is what lets a library declare a package rontolisp has already seeded.
Only `:local-nicknames` is stated in full by each definition: without the clause
the package has none. A name that is another package's nickname stays an error.

- `:use` makes the **external** symbols of the used packages visible
  unqualified, as in Common Lisp — internal symbols of a used package still
  need the double colon. Without a `:use` clause nothing is inherited (like
  SBCL), so `cl` symbols would need the `cl:` prefix; ordinary packages should
  say `(:use :cl)` (or, portably, `(:use #:common-lisp)`). When several used
  packages export the same name, the first package in `:use` order wins
  (Common Lisp signals a conflict instead).
- `:export` declares the package's external symbols. Symbols interned later
  (a `defun` under `(in-package name)` that is not in the `:export` clause, a
  free variable) are internal, exactly like the built-in packages. A name the
  package inherits instead of defining -- a standard name through `cl`
  (`(:use :cl) (:export #:car)`) or a used package's export -- is re-exported:
  `mypkg:car` is `cl`'s `car`, and a package using `mypkg` inherits that symbol
  even without `cl`.
- `:nicknames` registers alternate names that resolve everywhere the canonical
  name does (in qualifiers, `in-package`, `:use`, ...). A nickname colliding
  with an existing package or nickname is an error — the built-in nicknames
  (`common-lisp`, `common-lisp-user`, `rl`, `la`, `quicklisp`) are reserved the
  same way as the built-in package names.
- `:local-nicknames` gives the package a name of its own for another package:
  with the package current, `nick:symbol` reads as `actual:symbol`, the package
  designator `nick` names `actual`, and a symbol of `actual` prints as
  `nick:symbol`. No other package sees the nickname, so it may be named like
  another package or nickname (`bt`, `uiop`), and inside the package it comes
  first. [`uiop:add-package-local-nickname`](functions/uiop-add-package-local-nickname.md)
  does the same outside a `defpackage`.
- `:import-from` makes the named symbols of one package visible unqualified
  without using the whole package. Resolution is textual: an imported name
  resolves to the source package's canonical spelling, so importing and then
  re-exporting a symbol makes `mypkg:name` refer to the original definition.

[`use-package`](functions/use-package.md) is the runtime form of the `:use`
clause, and follows the same read/compile-time rule as `in-package`: a literal
top-level `(use-package :mypkg)` widens the current package's use list for the
forms that follow it, on every backend.

[`unuse-package`](functions/unuse-package.md) is its inverse,
[`export`](functions/export.md), [`unexport`](functions/unexport.md),
[`import`](functions/import.md),
[`shadowing-import`](functions/shadowing-import.md),
[`shadow`](functions/shadow.md) and [`unintern`](functions/unintern.md) follow
the same rule. In a program that makes
packages at run time, one naming a package that does not exist when the program
compiles runs where it stands, as a call inside a function does. A package that
has a function of its own under one of these names (`(:shadow #:import)`) calls
that.
[`make-package`](functions/make-package.md) is the runtime tier beside this
read/compile-time one: it creates an empty package (upcased name, `:use`
entries that must already exist), [`rename-package`](functions/rename-package.md)
renames one and [`delete-package`](functions/delete-package.md) drops one, with
failures signalling a catchable `package-error`. Read/compile-time packages are
immutable at run time -- renaming one signals, and so does deleting a built-in.
A compiled program may delete a package it defines: lookups stop finding it, and
a `defpackage` of its name run later brings its definition back (its symbols are
spellings, so one read before the deletion is still the package's). Which tier a
`defpackage` product lands in depends on who resolved it: a **compiled** program
bakes its spellings, so its packages are read/compile-time, while the
**interpreter** resolves against a live registry, so its `defpackage` products
join the runtime tier and may be renamed and deleted. A `defpackage` inside
another form (not top-level) registers its package when that form runs, also in
the runtime tier. A compiled program defines a literal one when it compiles, as
it does a top-level one, so the forms after it may spell its symbols (as a
source `load` reads them after the form ran); where it stands, it answers the
package. One handed to `eval` makes a runtime package on every backend, its
clause errors catchable conditions. Deviation: a compiled program's
`find-package` answers such a package before the form around it ran, as it does
a package code made while the program compiled.

Code that runs while a program compiles -- a compile-time `eval-when`, a macro
body, a system the program loads -- may make a package (`make-package`) or change
one (an `export` of a computed list). A compiled program reads the forms after it
against the package as that code left it, and carries the package in the
read/compile-time tier, as it carries a `defpackage` product. The program's own
`make-package` of such a package answers it the first time it runs; a second
signals, as for any existing package.

A package keeps a **member table**: what [`intern`](functions/intern.md),
[`export`](functions/export.md), [`import`](functions/import.md),
[`shadowing-import`](functions/shadowing-import.md) and
[`shadow`](functions/shadow.md) put into it, and what
[`unintern`](functions/unintern.md) takes out. [`find-symbol`](functions/find-symbol.md)
answers `nil` for a name before it is interned and the symbol (with its
`:internal` / `:external` / `:inherited` status) after, `use-package` makes an
exported member inherited, and [`do-symbols`](macros/do-symbols.md) /
[`with-package-iterator`](macros/with-package-iterator.md) walk the table plus
what the use list brings in, every symbol spelled the way code spells it.
Reading a symbol interns it, as in Common Lisp: a name the source reads under a
package is recorded from the form that read it on, and a definition made under
the package counts too (a `defun` is an interning). On the interpreter every
package's table is live; on the compiled backends the packages the program
creates with `make-package` keep a live table while the read/compile-time ones
are frozen as it runs: the mutators answer `t` there without a change, and the
enumerations leave out what an `intern` adds.
[`find-symbol`](functions/find-symbol.md) still answers that symbol in `cl-user`
and in a package the program defines, and `nil` for a name the package does not
have.
`KEYWORD` keeps no table and holds a symbol of every name: exporting, importing,
shadowing or uninterning a symbol there changes nothing, and `use-package` into it
is a `package-error`.

Packages are resolved at read/compile time (in source order), so `in-package` is a top-level directive: which package a symbol in the source belongs to is decided by the `in-package` above it, not by a runtime `setq` of `*package*` (in compiled output the whole file is resolved before it runs; the interpreter resolves each top-level form as it reaches it, so a runtime assignment does affect the forms after it there). An `in-package` that is not a top-level form, in a function body for example, is such an assignment and takes effect when it runs. In compiled output the `rontolisp` package's functions (`version`, ...) are not available as first-class values (they cannot be passed to `mapcar`/`funcall`), and a `cl` symbol name must not be shadowed as a local variable inside a package that does not use `cl`.

## rontolisp Package Extensions

The symbols the `rontolisp` package owns are **implementation-specific and not
part of Common Lisp**. They must be referenced with the `rontolisp:` qualifier
(or used unqualified after `(in-package rontolisp)`). Besides `version`,
the package provides asynchronous outgoing HTTP via `rontolisp:fetch` (which
returns a future) together with `rontolisp:await` (resolve) and
`rontolisp:futurep` (type predicate), and JSON conversion via
[`rontolisp:json-parse`](functions/rontolisp-json-parse.md) /
[`rontolisp:json-stringify`](functions/rontolisp-json-stringify.md)
(JavaScript `JSON.parse`/`JSON.stringify` style). All of these have their own
pages in the [Functions](functions/rontolisp.md) reference,
including the full [`rontolisp:fetch`](functions/rontolisp-fetch.md) /
[`rontolisp:await`](special-forms/rontolisp-await.md) /
[`rontolisp:futurep`](functions/rontolisp-futurep.md) documentation.

Two members of the package are neither functions nor macros but read-time
literals: `rontolisp:current-file` and `rontolisp:current-line`, which the
reader replaces with the position they stand on. Because they are resolved
before any `in-package` directive is interpreted, they are the exception to the
rule above — they must always be written qualified. See
[Source position literals](data-types.md#source-position-literals-rontolispcurrent-file-rontolispcurrent-line).
