# Lisp-2 (separate function/variable namespaces) in all three backends

- A bare symbol is a VARIABLE reference only (interpreter: `The variable X is unbound`;
  compilers: the same signal with a compile-time warning, a `cl` name `Cannot compile symbol ...`;
  [dynamic-special-variables.md](dynamic-special-variables.md), "A read of a name nothing defines").
- A symbol in call position resolves in the FUNCTION namespace only: a `let`-bound `car` never
  shadows the function `car`.
- A function value comes from `(function name)` / `#'name` (a `function` special form; the lexer
  emits `Token.FunctionQuote` for `#'`) or `symbol-function`.
- `funcall`/`map`/`reduce` accept symbol designators -- interpreter: at runtime via `apply`;
  compilers: `compiler.FunctionDesignators.normalize` statically rewrites a literal
  `(quote name)` in function position to `(function name)`, and `.literalName` reads it back so
  `funcall` / the map family / `reduce` / `sort` emit the DIRECT call instead of dispatching
  through a function value (`.kb/optimize-dead-code-elimination.md`). A quoted name with no
  definition is NOT rewritten (`.kb/error-handling.md`, "Undefined functions keep the call-time
  stub contract").
- `defun` defines into the function namespace and returns the name symbol.

Interpreter: `Environment` keeps two maps (`lookup`/`define`, `lookupFunction`/`defineFunction`;
builtins use `defineFunction`); `LispEvaluator.SPECIAL_OPERATORS` (=
`PackageRegistry.specialOperatorNames()`) lists names with no function value, so `#'if` errors.

Compilers: pass 1 collects only real `(defun ...)` -- a top-level `(setq f (lambda ...))` binds a
VARIABLE, called via `funcall`. `Jvm/WasmFunctionFormCompiler` compiles
`(function name)`/`symbol-function`. Eval runtimes keep a second function namespace (`_fenv`
field on JVM, `GLOBAL_FENV` wasm global). `FreeVarAnalyzer` skips the operator position and
`(function name)` / `(function (setf name))` designators: only a `#'(lambda ...)` operand is code.
Every walker that descends into `function`'s operand must make the same test
(`LambdaLists.setfFunctionPlaceName`); reading `(setf name)` as a form made a closure over
`#'(setf name)` capture a variable NAME (`Cannot capture variable` on the JVM, `Cannot find
variable for closure` on wasm) and hid the writer from `ReadBeforeStore`'s call graph.
Pinned by `SetfFunctionNameFixture.CLOSURE` (`aSetfFunctionNameIsAFunctionNameInsideAClosure`
in the three backend suites) and `ReadBeforeStoreTest#aFunctionTheTextNamesOnlyIndirectlyIsFollowed`.

## A native built-in's function value

**Invariant: every `cl` function but `require`/`provide` is a function value on every compiled
target** (`StandardFunctionValueCompileTest`
compiles `#'name` of all of them in one program). The catalog (`BuiltinFunctionWrappers.WRAPPER_DEFS`)
covers what the interpreter lowers in `evalCons`; the NATIVE built-ins it binds as Java
`LispFunction`s and the compilers lower in call position only (`NativeCallShapes`) had none, and
`#'arrayp` refused the program (measured 2026-10-07: 28 names, `array-dimensions arrayp close eval
export fdefinition fmakunbound get-internal-real-time get-internal-run-time
get-output-stream-string get-universal-time hash-table-rehash-size hash-table-rehash-threshold
hash-table-size hash-table-test import load make-string-input-stream
make-string-output-stream make-synonym-stream open-stream-p rationalp row-major-aref
symbol-function unexport unuse-package use-package`; JVM, P1 and component identical).

- `BuiltinFunctionWrappers.NATIVE_VALUE_FUNCTIONS` names them; `FunctionValueWrappers`, which
  both compilers call for every injected wrapper, derives each value from the operator's
  `NativeCallShapes` row (`nativeValue`). It sits ABOVE the catalog: the bodies are built by
  `BuiltinCallArity` and `ShadowedBuiltins`, which read the catalog, so building them inside it
  is a class cycle (`PackageCycleTest`). The value: the required parameters, and where the row takes more,
  `ShadowedBuiltins.tailDispatch` over a `&rest` tail -- one direct call per admitted count, the
  interpreter's wrong-count text for the rest, `close`'s `:abort` checked. The shape stays the
  row's, so the catalog and the native table stay disjoint (`BuiltinCallArity.buildShapes`).
  `load` and `make-string-output-stream` read a keyword tail with `getf` (an injected wrapper
  cannot carry a `&key` check: its `%LL-*` helpers are spliced before it exists), so an unknown
  keyword passes where the interpreter rejects it.
- `make-string-input-stream`, `make-string-output-stream` and `make-synonym-stream` joined
  `NativeCallShapes` for it: the interpreter's `1 to 3 arguments` text became the shape's
  (`at least 1` / `at most 3`), on a direct call too.
- All are REFERENCE-GATED: the bodies reach runtimes a source scan turns on by the operator's
  name, and a program that takes none as a value is untouched. The scans that see the body
  only after the gates were taught the reference: `usesRuntimeFunctionBox` counts
  `#'symbol-function`/`#'fdefinition`, wasm's `usesEval` counts `makesComputedSynonymStream` -- whose
  computed arm traps on P1 and the component even in call position before 2026-10-07.
- `FunctionDesignators.normalizeBuiltinDesignators` rewrites a literal
  `(symbol-function 'name)` / `(fdefinition 'name)` of a reference-gated name to `#'name`
  (not a `setf`/`psetf` place, not under a local binding), so it injects the wrapper: it
  compiled to `The function FORMAT is undefined` for `format`.
- `#'require` / `#'provide` refuse with the computed call's text, `REQUIRE is only supported as a
  literal top-level form on the compile path` (`BuiltinFunctionWrappers.noFunctionValueMessage`).
- **Every `rontolisp:` row of `NativeCallShapes` but `await` (a special form) is an entry**
  (qualified names; the async ones: [async-await.md](async-await.md), "Function values"). A value
  does on each backend what a call does there (measured 2026-10-11 on all four):
  - Mutexes and `version`: all four. `json-parse`/`json-stringify` are no entries: `json.lisp` is
    spliced on every compile path, so its defuns were already the values (the todo's "undefined on
    the JVM" for them did not reproduce).
  - Threads: interpreter and JVM. On WASM a call is an undefined function, so the names are
    `BuiltinFunctionWrappers.WASM_UNSUPPORTED`: no wrapper (its body would call the wrapper
    itself) and `WasmFunctionFormCompiler.undefined` answers true, so `#'` is the catchable
    `undefined-function` a call is.
  - `tcp-*`: Preview 1's wrapper body is the call-time stub; under `--component` (and for `fetch`,
    `wait-for`, `tls-connect`, `tls-upgrade`) the spliced library defun is the value and no wrapper
    is injected (`userDefinedNames`).
  - A call that refuses the program refuses it as a value: P1's `fetch`/`wait-for`/`tls-connect`/
    `tls-upgrade`, both WASM's `tls-listen`/`tls-listen-pem`.
  - JVM `tls-listen-pem` is `BuiltinFunctionWrappers.JVM_UNSUPPORTED`: its call compiles only with
    literal paths (`TlsPemInliner`), and a value is a computed call, refused with that text
    (`TLS_LISTEN_PEM_COMPUTED_PATH_MESSAGE`). A wrapper would call itself: the inliner runs before
    the wrappers exist and the JVM has no lowering for the unrewritten call.
  - The paired `tls-connect`/`tls-upgrade` tail: the JVM lowering takes `:insecure` only as a
    literal, so `ShadowedBuiltins.call` checks the run-time keyword and passes a literal, another
    keyword being the interpreter's `TLS-CONNECT expects :insecure, got: :VERIFY`.
  Pinned by `RontolispNativeValueFixture` (`rontolispNativesAreFunctionValues` in
  `LispEvaluatorTest`/`WasmLispCompilerIntegrationTest`,
  `compileAndRunRontolispNativesAreFunctionValues`, `compileAndRunTlsNativesAreFunctionValues`,
  `compileTlsListenPemAsAFunctionValueIsRefusedAsAComputedCall` in `JvmLispCompilerTest`, ci-spec
  `rontolisp-natives-are-function-values`).
- `--component`'s sockets rewrite (`WasmSocketsRewrite`) runs before the wrappers exist, so
  `#'close` of a socket stream skips its `%io-close` bookkeeping, as `#'listen` does.

## A lexical variable named like a function

CLHS 11.1.2.1.2.1 lets a program lexically bind any `cl` symbol that is not a variable, so
`(let ((close s)) close)` and `(dolist (read-line l) ...)` are legal and must not meet the
function. The front-end passes that rewrite CALL sites (`ShadowedBuiltins`, `GrayStreamsLibrary`,
`WasmSocketsRewrite`, `JsonLibrary`, `CompileTimeBoundp`, `CompileTimePathnameFolder`, `UnreadCharLibrary`), the
macro expander (`UserMacroExpander.expandParts`), the `flet`/`labels` rewrite and `macroexpand-all` all walk
through `macro.CallSiteWalk`, which offers a rewriter only the
lists in code positions and keeps a binding's variable, a lambda list's names, a `case` key, a
`handler-case` clause head, a `cond` clause (every element a form), a `loop` list in a variable or type
position, a slot spec but for its initform, a class option but for `:default-initargs` and a `:report` lambda,
the name in the spec of a `with-` macro (`cl`'s, `usocket`'s, `uiop`'s), `declare`, `the`'s type, a
setf place's head, quoted data and `defmacro`. The walk sees the built-in macros unexpanded,
so their shapes are in it too; a new rewrite of call heads walks through it rather than its
own copy, and a scan of the program for the calls of an operator through its `anyCall`
([error-handling.md](error-handling.md)).

**One table, not an arm in each walk** (2026-12-29). The macro expander and the `flet` rewrite had their own,
and each lacked what another knew: a macro named like the variable of a `usocket`/`uiop` spec or like an
iterator, or in `:default-initargs`, was expanded or left wrongly on the compile paths. A walk with a scope of
functions gets it from `Rewriter.binding` (`flet`, `labels`, `macrolet`, the iterators, `while-collecting`), and
goes into a form it looked at itself through `CallSiteWalk.parts`. Moving both left the wasm modules of 1,245
ci-spec cases, the classes of 233 (line tables included) and every Worker measured byte-identical. **Trap**: a
rewriter's hook must not be named like a static import of an implementor (`list`), which it hides.

**A default form is code wherever its lambda list stands** (`LambdaLists.mapDefaults`): a
function's, a `destructuring-bind` pattern's at any depth, a `restart-case` clause's, a
`defstruct` constructor's -- as are an `:include`'s initforms and a printer's lambda expression
(`CallSiteWalk.mapStructureOptionForms`; the macro expander shares both helpers,
[defmacro-backquote.md](defmacro-backquote.md)). Left unwalked (measured 2026-12-24), a `close`
with a user method signalled `TYPE-ERROR` there, a `write-char` to a Gray stream wrote to standard
output (so did a printer a `print-object` call hands one) and a component's `read-line` lost a
line. A structure's options are walked under `Rewriter.body("DEFSTRUCT")`, which
`StreamOperandChecks` declines: a printer writes to the stream its print call checked, and checking
it again cost a program with one 448 B of P1 (22,792 -> 23,240). Pinned by ci-spec
`clos-methods-take-effect-where-their-forms-run` and `CurrentPackageScanTest`.

**A list a variable heads is no form of the operator it is named like, on any pass.** A lambda list, a
binding, a `cond` clause, `do`'s end clause, an `assert`'s places, the spec of `print-unreadable-object`
and the rest of an argument list start with a name. A pass that looks for the forms of an operator asks for
the mention first (`LispTrees.anyCons`), then has `CallSiteWalk` collect the forms by identity: the nested
class and method definitions, the `load-time-value` slots, `symbol-macrolet`, the macro pass's nested
definitions. `PackageResolver`, below `macro`, reads the lists by its own table (`NamePositions`), or it
switches the package on `((in-package x))` and folds the binding `(find-package "CL")`. Before 2026-12-28,
96 of the 239 operators' names were refused, or answered wrongly, as the variable of 36 shapes, eight of them
as a plain parameter. Two are left, `require` and `provide` in the binding list of a USER macro's call, which
`NestedModuleCalls` reads ahead of the expansion. Pin: ci-spec
`lambda-captures-variable-shadowing-function-name`,
`LispMacroExpanderTest#aNameThatIsNoCallIsScannedAsAnyOther`,
`UserMacroExpanderTest#bindingNamesAreNotMistakenForMacroCalls`,
`PackageResolverTest#variableNamedQuoteDoesNotSwallowTheFollowingArgument`.

**Such a variable still brings what a scan by name brings**: a parameter named `load` makes a 672 B program
227,917 B (`find-method` 173,575, `apropos` 34,013). Renaming every lexical variable of an operator's name
apart, once, ahead of the scans was measured (2026-12-28, prototype, `--optimize=size`, raw / gzip -9) and not
made: the libraries the Workers and the size report load gain nothing by it.

| program | before | renamed |
|---|---|---|
| hello-clack | 163,003 / 91,643 | 163,001 / 91,666 |
| hello-ningle | 615,286 / 298,535 | 615,230 / 298,230 |
| httpbin-ningle | 617,671 / 299,808 | 617,521 / 299,569 |
| httpbin | 72,757 / 37,885 | 72,746 / 37,901 |
| dog-fetcher | 175,761 / 98,926 | 175,741 / 98,975 |
| spring-di | 1,033,206 / 625,236 | 1,033,162 / 625,090 |
| zlib | 48,528 / 25,584 | 48,519 / 25,575 |

A renaming has to keep the spelling of a `&key` parameter, a `with-slots` entry, a BOA constructor's
parameter, an export's parameter, and what `assert` and `check-type` report.

Until 2026-10-24 each pass had its own walk, and they had drifted: the socket rewrite knew no
binding form at all, so a `--component` program splicing socket I/O (any program reading stdin
and sleeping, or taking `#'read-line` and `#'sleep`) failed `(let ((close s)) ...)` with
`Cannot compile symbol: CLOSE` and silently compiled `(case k (close 1))` against the key
`%IO-CLOSE`; the Gray rewrite failed `(dolist (read-line l) ...)` on the three compiled
backends. Pinned by `WasmSocketsRewriteTest#anUnknownShapeOrAListThatIsNoCallKeepsItsHead`,
`GrayStreamsLibraryTest#aProgramBindingNoStandardStreamKeepsItsStreamlessCallsAndItsNonCalls`
and `StandardFunctionValueCompileTest` (its every-value program binds `close`).
