# rontolisp:wit-import

`(rontolisp:wit-import "kv.wit" :interface "wasi:keyvalue/store@0.2.0" :package kv)`

Declares that the program **calls a WIT interface**. Every function the interface
declares is bound as an ordinary Lisp function, with its name, its lambda list
and its types taken from the `.wit` file — the mirror image of
[`rontolisp:wit-export`](rontolisp-wit-export.md), and, like it, a compile-time
directive that **lowers into forms that already exist** rather than a new call
path. What it lowers to depends on the backend, and that is the whole point:
**one WIT, a different implementation per backend, zero source changes**. On the
**interpreter** and the **JVM** each binding becomes a `defun` dispatching
through a *provider* — an ordinary Lisp callable you bind with
[`rontolisp:wit-provide`](rontolisp-wit-provide.md); on **Preview 1 WASM** it
becomes a [`rontolisp:wasm-import`](rontolisp-wasm-import.md); and under
**`--component`** the interface becomes a real component-model **import**, whose
functions are `canon lower`ed into the module — so the provider is the *host*,
and the component composes with anyone who exports that interface. See
[Importing a WIT Interface](../../guides/wit-contracts.md#importing-a-wit-interface-wit-import)
for the full guide.

Because the directive reads a `.wit` file from disk, the example is shown
statically:

```console
// wit/store.wit -- an excerpt of the real wasi:keyvalue/store@0.2.0
package wasi:keyvalue@0.2.0;

interface store {
  variant error {
    no-such-store,
    access-denied,
    other(string),
  }

  resource bucket {
    get: func(key: string) -> result<option<list<u8>>, error>;
    set: func(key: string, value: list<u8>) -> result<_, error>;
    delete: func(key: string) -> result<_, error>;
    exists: func(key: string) -> result<bool, error>;
  }

  open: func(identifier: string) -> result<bucket, error>;
}
```

```console
;;; counter.lisp -- the directive comes FIRST: it defines the kv package and the
;;; functions the rest of the file calls.
(rontolisp:wit-import "wit/store.wit" :interface "wasi:keyvalue/store@0.2.0" :package kv)

;;; What those functions CALL is a provider -- ordinary Lisp code, and yours to
;;; write. rontolisp ships none: it knows the mechanism, not the interface.
(defvar *rows* (make-hash-table :test #'equal))

(defun my-store (member &rest args)
  (cond ((string= member "open") 1)              ; the bucket handle: any integer
        ((string= member "bucket-set")
         (setf (gethash (nth 1 args) *rows*) (nth 2 args))
         nil)
        ((string= member "bucket-get") (gethash (nth 1 args) *rows*))
        ((string= member "bucket-exists") (if (gethash (nth 1 args) *rows*) t nil))
        (t (error 'rontolisp:wit-error :payload (list :other member)))))

(rontolisp:wit-provide "wasi:keyvalue/store@0.2.0" #'my-store)

(defvar *bucket* (kv:open "counts"))

(kv:bucket-set *bucket* "visits" "41")
(print (kv:bucket-get *bucket* "visits"))
(print (kv:bucket-exists *bucket* "missing"))
```

```bash
rontolisp counter.lisp                     # the provider bound above
# "41"
# nil
rontolisp counter.lisp -o Counter.class && java Counter
# "41"
# nil
```

Nothing is bound by hand: `kv:bucket-get`, and its `(self key)` lambda list, come
from the WIT. What those functions *call* is the one thing a `.wit` cannot say —
so it is a **provider**, and rontolisp ships **none, for any interface**. It
knows the provider mechanism; it does not know what `wasi:keyvalue` is. An
implementation of a WIT interface is therefore ordinary Lisp code, like
`my-store` above, and swapping that hash table for a real store is one line the
program never sees.
[`examples/wit/keyvalue`](https://github.com/making/rontolisp/tree/develop/examples/wit/keyvalue)
is exactly that: one page-view counter, with a portable in-memory Lisp store
behind it on the interpreter, a `java.util.LinkedHashMap` one on the JVM, and —
compiled with `--component` — **wasmtime's own `wasi:keyvalue` implementation**, a
host that has never heard of the program. The output is identical all three ways.

## Arguments

- The WIT file path, as a string. A relative path resolves against the directory
  of the source file that names it, like [`load`](load.md). The path may name a
  directory: a WIT package as it is published (and as `wasm-tools`, `wit-bindgen`
  and `wkg wit fetch` lay it out). Its `*.wit` files are one package — one of them
  declaring `package ...;` is enough — and each entry of its `deps/` (a directory
  or a `.wit` file) is a package its `use` clauses may name. An error names the
  file and line it comes from. In the browser playground the directories are those
  the uploaded files' names make (`wit/gl/gl.wit`).
- `:interface` — the interface to bind (required). Written as the fully-qualified
  id (`"wasi:keyvalue/store@0.2.0"`), the id without its version
  (`"wasi:keyvalue/store"`), or the bare interface name (`store`) when the file
  defines it only once. A string or a bare symbol.
- `:package` — the Lisp package the bindings land in (`kv:open`, `kv:bucket-get`).
  A `defpackage` exporting them is synthesized, so no `defpackage` is written by
  hand. Omitted, the names land in the current package under the reader's
  spelling of the WIT label — `add-ints` binds `ADD-INTS`, the name a
  hand-written `(add-ints n 10)` resolves to.
- `:from` — the Preview 1 WASM import module name. Defaults to the interface's
  bare name (`store`). Ignored on the other backends (a component imports the
  interface under its fully-qualified id, which is not renameable).
- `:field-style` — how a WIT label is spelled as a Preview 1 import **field**:
  `:camel` (the default — `create-shader` becomes `createShader`, the JavaScript
  convention and what `jco` produces) or `:kebab` (the label verbatim). Ignored
  on the other backends.
- `:octets` — `t` makes a binding return every `list<u8>` (the result itself,
  or under `--component` one inside an `option`, a `record`, ...) as an
  `(unsigned-byte 8)` vector holding the octets the host wrote. Without it a
  `list<u8>` result is text: the octets decoded as UTF-8, so octets that are not
  UTF-8 (`ff`, a lone continuation byte) do not come back as written. A Preview 1
  module declares the member `:octets` instead of `:string`
  ([`rontolisp:wasm-import`](rontolisp-wasm-import.md)), so an argument crosses
  as its octets too. The interpreter and the JVM hand the provider's value over
  unchanged either way. `--no-gc` has no byte vector, so there a member carrying
  one is a compile error under `:octets t`.
- `:canonical` — `t` imports the interface through the canonical ABI on a
  `--no-wasi` module even where every function bound crosses the flat set, so its
  import names and values are a component's whichever functions the program calls
  (the Java front end's bindings ask for it there). An interface sharing a resource
  with one imported that way is imported that way without it: `wasi:io/error`
  beside `wasi:io/streams`, whose `stream-error` holds an `error`. Ignored on the
  other backends.
- `:blocking` — `t` binds every `async func` as a function that waits for the
  call to return and answers its value, as a `func` is bound, instead of a
  future: a component lowers it synchronously, a Preview 1 module imports it
  without `:async t`, and the interpreter and the JVM call the provider
  directly. A read of a stream of bytes or of resource handles then waits where it
  is in an asynchronous program too, where it otherwise answers a future still
  pending. The Java front end's bindings ask for it, and it is the one way
  `--no-gc` binds an `async func`.
- `:aliases` — `(("name" "type") ...)`: type aliases the directive adds to the
  interface, each as if the WIT declared `type name = type;` there. A stream or a
  future is read through the built-ins of an alias of its type
  ([Streams and futures](#streams-and-futures)), and a WIT as its host publishes
  it writes `stream<row>` where it is used; an alias of the directive's names it
  without editing that file.

## What gets bound

| WIT | Lisp function | Call |
| --- | --- | --- |
| `open: func(identifier: string) -> ...` | `kv:open` | `(kv:open "counts")` |
| `resource bucket` method `get: func(key: string) -> ...` | `kv:bucket-get` | `(kv:bucket-get b "visits")` |
| `resource bucket` `constructor(...)` | `kv:bucket-new` | `(kv:bucket-new ...)` |
| `resource bucket` `static func from-name` | `kv:bucket-from-name` | `(kv:bucket-from-name "x")` |
| `resource bucket` — its **release** (WIT declares no function for it) | `kv:bucket-drop` | `(kv:bucket-drop b)` |
| the release on any exit (a macro) | `kv:with-bucket` | `(kv:with-bucket (b (kv:open "")) ...)` |
| an `async func` `send` started and waited for in two halves (`--component`) | `client:send-start`, `client:send-wait` | `(client:send-wait (client:send-start req))` |

A resource member is prefixed with the resource, so two resources may declare
the same method without colliding in the flat Lisp-2 function namespace, and a
**method takes the handle as its first argument** (`self`, which WIT leaves
implicit). The other parameters are named exactly as the WIT names them, and a
resource itself is an opaque integer handle. Each binding is an **ordinary
function**, so `#'kv:bucket-get`, `funcall`, `mapcar` and `eval` work on it with
no extra wiring.

The last row is the odd one out: a `.wit` never declares a function that
releases a resource, because the component model makes releasing one a canonical
built-in rather than a member of the interface. So there is nothing to bind — and
rontolisp names it anyway, as **`<resource>-drop`**, symmetric with the
`<resource>-new` a constructor binds. Both are rontolisp spellings of something
WIT does not name as a function. See
[Releasing a resource](#releasing-a-resource-resource-drop).

## How it lowers

| Backend | The directive becomes |
| --- | --- |
| interpreter | one `defun` per WIT function, dispatching through the interface's provider |
| JVM (`-o Prog.class`) | the same `defun`s, compiled |
| Preview 1 WASM (`-o prog.wasm`) | one [`rontolisp:wasm-import`](rontolisp-wasm-import.md) per WIT function |
| `--component` | a component-model **instance import** of the interface, each function `canon lower`ed into the core module |
| `--no-gc` | the same `rontolisp:wasm-import` per WIT function, keeping each integer's own width (its house integer is `i64`); an `async func` binds under `:blocking t` only |
| `--no-wasi` (`-o prog.wasm --no-wasi`) | as Preview 1 while every function bound crosses the flat set; else the core imports `--component` gives the core module, the functions the program calls, which the [`--emit-js-glue` glue](../../guides/wasm-host-boundary.md#wit-interfaces-beyond-the-flat-set) answers |

On Preview 1 the module is **byte-identical** to the hand-written equivalent, and
[tree shaking](../../compiling/wasm.md#optimize-tree-shaking) still shakes out the
imports the program never calls:

```console
;;; What (rontolisp:wit-import "wit/host.wit" :interface "example:host/math@0.1.0")
;;; lowers to on Preview 1 WASM, for `add-ints: func(a: s32, b: s32) -> s32`:
(rontolisp:wasm-import 'add-ints :from "math" :as "addInts"
                       :params '(:int :int) :returns :int)
```

Under `--component` the interface becomes an instance import of the component,
and each bound function a `canon lower`ed core import. A component **only imports
the functions the program actually calls** (the component path has no core tree
shaker, so unused interface members are dropped from the import instead;
`--no-prune` keeps them all). An interface none of whose bound functions the
compiled program still calls — a call only an unreachable definition makes — is
no import at all, and [`--emit-wit`](../../guides/wit-contracts.md#emitting-the-wit-world---emit-wit) writes
that pruned interface into the component's world — where `wasm-tools component
wit` agrees with it, byte for byte. An import-free component is unchanged.

```bash
rontolisp counter.lisp -o counter.wasm --component
wasmtime run -S keyvalue=y counter.wasm    # the HOST is the provider
```

That holds for a **served** component too
([`rontolisp:http-handler`](rontolisp-http-handler.md) + `--component`): its
imports are no longer only the fixed `wasi:http` surface, so a handler's state can
live in a real store instead of a process-local hash table — which is the only way
a served component can keep state at all, since a `wasi:http` host instantiates it
afresh for every request.

```bash
rontolisp page-hits-server.lisp -o server.wasm --component
wasmtime serve -S keyvalue=y server.wasm
```

Whether the state then *survives* is the host's business, not the component's:
wasmtime's built-in key-value provider is an in-memory store it rebuilds per
instance (so, under `wasmtime serve`, per request), while a host that links an
out-of-process provider — wasmCloud, say — keeps it. The component is the same
either way.

## Releasing a resource (`<resource>-drop`)

A handle you were given has to be given back, and **WIT declares no function for
that**: releasing a resource is a canonical built-in of the component model, not
a member of the interface, so there is nothing in the `.wit` for a binder to
find. rontolisp binds it as **`<resource>-drop`** — one argument, the handle:

```console
;;; The handle kv:open handed over -- give it back when the work is done.
(let ((bucket (kv:open "")))
  (kv:bucket-set bucket "visits" "41")
  (print (kv:bucket-get bucket "visits"))
  (kv:bucket-drop bucket))
```

A call that signals before the drop skips it. **`with-<resource>`**, a macro in
`with-open-file`'s shape, drops the handle on any exit:

```console
(kv:with-bucket (bucket (kv:open ""))
  (kv:bucket-set bucket "visits" "41")
  (print (kv:bucket-get bucket "visits")))
```

Each is bound **only when the program names it** (naming `with-bucket` binds the
drop too), which is why a program compiled before drops existed comes out
byte-identical: nothing in it mentions a `-drop` name. A WIT *function*, by contrast, is bound whether the program calls it or not
(Preview 1 binds the whole interface). `--no-prune` and `--dynamic` bind every
resource's drop instead — and so does the interpreter, which compiles nothing
whose bytes have to stay the same.

| Backend | `(kv:bucket-drop b)` becomes |
| --- | --- |
| interpreter, JVM | a call into the interface's provider, with the member name `"bucket-drop"` and the handle as its only argument |
| Preview 1 WASM (`-o prog.wasm`) | a **no-op**. A handle there is an opaque integer the host handed over and the guest holds nothing; importing a release function the WIT never declared would be inventing one |
| `--component` | `canon resource.drop` — the handle goes back to the host's own table |
| `--no-gc` | a **no-op**, for the same reason as Preview 1 above |
| `--no-gc --component` | `canon resource.drop`, as `--component` |

Two things follow, and both matter more than tidiness:

- **An interface may make dropping an obligation, not a courtesy.** `wasi:http`
  says an `outgoing-body`'s child `output-stream` must be dropped before the body
  is finished — otherwise the call **traps**. A program that cannot drop cannot
  send a request body at all.
- **Dropping a handle releases the *reference*, not the thing behind it.** The
  store — or the file, or the socket — stays exactly where it was; the next
  `kv:open` sees every key still in it. What a drop *means* is the provider's
  decision, never the language's (below).

## Providers

On the interpreter and the JVM there is no host, so the call goes to a
**provider**: an ordinary Lisp callable taking the bound function's Lisp member
name (a **string** — `"open"`, `"bucket-get"`, and `"bucket-drop"` for a
resource's release) followed by that function's arguments.
[`rontolisp:wit-provide`](rontolisp-wit-provide.md) binds one:

```console
(rontolisp:wit-provide "wasi:keyvalue/store@0.2.0" #'my-store)
```

- **rontolisp ships no provider for any interface.** Binding an interface's
  functions is the language's business; implementing them is yours. A new host
  interface therefore costs a `.wit` file and one `rontolisp:wit-provide`, not
  core code.
- Calling a bound function with **no provider bound** for its interface signals
  [`rontolisp:wit-error`](rontolisp-wit-provide.md#the-wit-error-condition):
  `No provider is bound for the WIT interface wasi:keyvalue/store@0.2.0 -- bind one with rontolisp:wit-provide`.
- `rontolisp:wit-provide` **replaces** the interface's provider, so a fake store
  can be swapped for the real one — one line, in a file of its own if you like,
  and no call site changes.
- On the **WASM** backends the host supplies the imports, so a top-level
  `rontolisp:wit-provide` is **dropped** (inert), not an error — one source runs
  everywhere.

## Errors (`result<T, E>`)

A WIT `result<T, E>` is not a value: the **ok arm is the function's return
value**, and the **error arm signals `rontolisp:wit-error`** carrying the mapped
`E` as its payload (the settled mapping, on every backend). The provider is what
signals it; a caller handles it with `handler-case` and reads the payload with
[`rontolisp:wit-error-payload`](rontolisp-wit-provide.md#the-wit-error-condition).

That is the RETURN direction — the only one a `result` had until now. A `result`
you **pass in** cannot signal anything (an argument has to *say* which arm it
is), so it keeps its arm: the envelope cons `(:ok . V)` / `(:error . E)`, which
is exactly the shape a returned `result` has before the ok arm is unwrapped. The
asymmetry is one-way and deliberate: **unwrapped on the way out, wrapped on the
way in** — so a value one call returns can be passed straight into the next.

## Supported WIT types

The boundary is three-tiered. On the **interpreter and the JVM** the call is an
ordinary Lisp call, so every representation crosses — the table is the contract
the provider is written against, not a marshaller. On the **Preview 1 WASM**
boundary only the flat set `rontolisp:wasm-import` can carry crosses: a core
import is a bare host function, with no component type to describe a richer shape
with. Under **`--component`** the canonical ABI marshals the rich types, so a
`record`, `variant`, `enum`, `flags`, `option`, `tuple`, `list<T>` or `result`
crosses **in both directions** — as an argument as well as a result. Anything
unsupported is a compile error naming the WIT file and line.

| WIT type | Lisp value | Preview 1 | `--component` |
| --- | --- | --- | --- |
| `s8` `s16` `s32` `u8` `u16` `u32` | an integer | `:int` | yes |
| `s64` `u64` | an integer | no | yes |
| `f32` `f64` | a float | `:float` | yes |
| `bool` | `t` / `nil` | `:bool` | yes |
| `string` | a string | `:string` | yes |
| `char` | a character | no | yes |
| `list<u8>` | a string, the octets as UTF-8 text; under `:octets t` an `(unsigned-byte 8)` vector. An argument may also be an `(unsigned-byte 8)` vector, crossing a component (and Preview 1 under `:octets t`) as its octets | `:string`; `:octets` under `:octets t` | yes |
| `list<T>` | a proper list; an argument may also be a vector (not a string), crossing as the list it holds. Anything else signals `type-error` | no | yes |
| `tuple<...>` | a proper list, positional | no | yes |
| `option<T>` | the value, or `nil` | no | yes |
| `result<T, E>` | returned: the ok value, the error arm signals `rontolisp:wit-error`; passed: the `(:ok . V)` / `(:error . E)` envelope | no | yes |
| `record` | a keyword plist | no | yes |
| `enum` | a keyword | no | yes |
| `variant` | a keyword, or `(keyword . payload)` | no | yes |
| `flags` | a list of the keywords of the labels that are set; an argument naming no label traps | no | yes |
| `resource`, `borrow<R>`, `own<R>` | an opaque integer handle | `:int` | yes |
| `stream<T>`, `future<T>` | an opaque integer handle, read through an alias's built-ins | no | yes |
| `error-context` | an opaque handle: the provider's value on the interpreter and the JVM | `:int` | no |

A `stream` or a `future` needs the component model's async canonical ABI, so it
crosses `--component` alone; the other backends refuse it. An `error-context` is
the reverse: the component model puts it behind a feature that a host must enable
with a flag (`wasmtime run -W component-model-error-context=y`), and by default a host
refuses any component whose types name it. `--component` therefore refuses a function
that takes or answers one, at the point where the program calls it. The other functions
of the interface bind as usual.

## Streams and futures

A `type` alias of a stream or a future type — the WIT's own, or one
[`:aliases`](#arguments) adds — binds the canonical built-ins of that type,
named after the alias, when the program names them:

| Built-in | Call | Answers |
| --- | --- | --- |
| `<alias>-read` of a `stream<u8>` | `(body-read h)` | an `(unsigned-byte 8)` vector of what the writer sent, `nil` at the end |
| `<alias>-read` of a stream of resource handles | `(accepted-read h)` | one handle, `nil` at the end |
| `<alias>-read` of a stream of any other type | `(rows-read h 100)` | a list of at most that many values, each as a function's result is lifted; `nil` at the end |
| `<alias>-read` of a `future<T>` | `(done-read h)` | the value; a `future<result<...>>` the `(:ok . V)` / `(:error . E)` envelope; `nil` when the writer went without writing |
| `<alias>-drop-readable` | `(rows-drop-readable h)` | `nil`; the readable end goes back to the host |
| `<alias>-cancel-read` (a stream's) | `(body-cancel-read h)` | withdraws a read still in flight |
| `<alias>-new` | `(body-new)` | `(readable . writable)`, the two ends of a new stream or future; one end is handed to the host as an argument |
| `<alias>-write` of a `stream<u8>` | `(body-write w "hello")` | the count of octets the reader took, having waited until it took them all: fewer only when it has gone, and 0 at every write after that; the value is a string or an `(unsigned-byte 8)` vector |
| `<alias>-write-behind` of a `stream<u8>` | `(body-write-behind w "hello" nil)` | at once, a future: it settles when the reader has taken everything written so far or has gone, to `nil`. The value is a string, an `(unsigned-byte 8)` vector, `nil` (nothing more: the future alone) or a cons, which the future then settles to |
| `<alias>-write-place` of a `stream<u8>` | `(body-write-place)` | the last argument of a `-write-behind` by a function that cannot await |
| `<alias>-write` of a `future<T>` | `(done-write w :ok)` | `t` once the reader has taken the value, `nil` when the reader had gone; it waits for the reader |
| `<alias>-resolve` (a future's) | `(done-resolve w :ok)` | `nil` at once: the value is there for whenever the reader takes it, and the writable end is the binding's from then on |
| `<alias>-drop-writable` | `(body-drop-writable w)` | `nil`; a stream ends. A future's writable end is dropped only after its write |

A read of a stream of values waits where it is until the writer has sent one or
has gone, in a served component too, and everything the host lowered for it is
popped once the values are lifted: what a reader keeps in linear memory is one
read's values, whatever the stream holds. Such a stream is read-only for the
guest (no `-new` or `-write` binds). A stream that ended is answered `nil` again
without asking the host.

A stream's `-write` waits where it is, and while it waits the component does nothing
else: a served one answers no other request. `-write-behind` queues what the reader has
yet to take, and the queue is written on from while the other tasks run. A writer that
awaits the future is never ahead of its reader by more than one value:

```console
(rontolisp:async-defun send (w values)
  (dolist (value values)
    (rontolisp:await (types:body-write-behind w value nil)))
  (types:body-drop-writable w))
```

The queue is written on from by the task that called, which has to live until the future
settles; until then the writable end is not dropped, and a vector given is not changed. A
function that cannot await names another task instead: the last argument is what
`(types:body-write-place)` answered in the task that awaits the future in the end. What
it writes is copied, so it may fill its buffer again, and a call that finds more than
16 MiB ahead of the reader waits where it is. Only a program that awaits something can
use `-write-behind`; in any other it is refused at compile time.

A future's `-write` returns once the reader has the value, so it suits a reader that is
already reading. Where the host reads only within a later call the program makes --
`wasi:http`'s `request.new` takes a trailers future its `client.send` reads --
`-resolve` writes the value without waiting: the call after it may hand the readable end
over, and the host reads the value when it comes to it. The program neither waits for
that nor drops the writable end: each later `-resolve` of the alias drops the ends of
the earlier ones the reader has taken or left, and lowers its value into the linear
memory theirs occupied, so a program resolving futures one after another keeps the
memory of those still unread.

```console
(let* ((trailers (http:trailers-future-new))
       (made (http:request-new (http:fields-new) nil (car trailers) nil)))
  (http:trailers-future-resolve (cdr trailers) '(:ok))   ; read within client:send
  (client:send (car made)))
```

```console
;;; spin:postgres's query-async answers the columns, a stream<row> and a
;;; future<result<_, error>> that ends it. Its WIT is Spin's, unedited.
(rontolisp:wit-import "postgres.wit" :interface "spin:postgres/postgres@4.2.0" :package pg
                      :blocking t
                      :aliases (("rows" "stream<row>") ("done" "future<result<_, error>>")))

(destructuring-bind (columns rows done)
    (pg:connection-query-async conn "select id, title from note" nil)
  (loop for chunk = (pg:rows-read rows 100)
        while chunk
        do (dolist (row chunk) (print row)))
  (pg:done-read done)                      ; (:ok) or (:error . error)
  (pg:rows-drop-readable rows)
  (pg:done-drop-readable done))
```

### A call in two halves

Under `--component` an `async func` binds two more functions when the program names one
of them: `<function>-start` begins the call and answers at once with a token, and
`<function>-wait` waits where it is for the call the token stands for and answers what
`<function>` answers, a `result`'s error arm signalled. Like an alias's built-ins they are
the async canonical ABI's, and they make no future: a program that does not await
(`:blocking t`) uses them to write, while the call runs, a stream the call reads.
`wasi:http`'s `client.send` reads a request's body:

```console
(let* ((contents (http:body-stream-new))
       (trailers (http:trailers-future-new))
       (made (http:request-new (http:fields-new) (car contents) (car trailers) nil)))
  (http:trailers-future-resolve (cdr trailers) '(:ok))
  (http:request-set-method (car made) :post)
  (let ((call (client:send-start (car made))))
    (http:body-stream-write (cdr contents) "a body")    ; read within the call
    (http:body-stream-drop-writable (cdr contents))      ; the body ends
    (client:send-wait call)))                            ; the response
```

A token is waited for once. What its start staged in linear memory goes with the wait,
the answer too, when nothing kept was staged above it meanwhile and every other call that
answers a string or a list was read already or answered as it started; a program may end
with a call it never waited for. Only a component binds them: compiling a program that names one for
another target is refused, and the interpreter leaves both unbound. A WIT function of
either name keeps it, and a `:blocking t` directive binding the function itself refuses
the two, which would lower it a second time.

### Rich values as arguments

An argument takes **exactly the shape the same type takes as a return value**, so
a value one call hands you can be passed straight into the next:

```console
;;; a variant: the case keyword, or (keyword . payload) when the case carries one
(http:outgoing-request-set-method req :post)
(http:outgoing-request-set-method req '(:other . "PATCH"))
(http:outgoing-request-method req)                 ; => (:other . "PATCH")

;;; an enum: a keyword
(sock:tcp-socket-create :ipv4)

;;; a record is a keyword plist, a tuple a positional list -- here both, inside a
;;; variant case's payload
(sock:tcp-socket-bind s '(:ipv4 :port 0 :address (127 0 0 1)))

;;; a result ARGUMENT is the (:ok . V) / (:error . E) envelope -- the same shape a
;;; result RESULT has before the ok arm is unwrapped. A payload-less arm may also
;;; be written as the bare keyword.
(cli:exit '(:error))
(cli:exit :ok)
```

A keyword that names no case of the variant is a **type error**: on the WASM
backends it traps, exactly as every other type error does there (`(+ 1 "a")`
included); on the interpreter and the JVM it simply reaches the provider, which
decides what to make of it.

## Limitations

- `--no-gc` takes the directive through the same Preview 1 lowering, and carries
  every integer width (its house integer is `i64`, so `s64`/`u64` cross and a
  `u32` keeps its own width instead of collapsing onto `s32`). An `async func`
  binds there under `:blocking t` only
  ([a call that waits](../../guides/wasm-nogc.md#calls-that-wait-async-func)):
  the future its binding answers elsewhere has no value in that model. Under
  `--no-gc --component` a resource of the interface binds too, its handle the
  `u32` the canonical ABI passes; a function taking or answering anything but
  `bool`, the integers, `f64`, `string` and the handles of the interface's own
  resources is refused at its WIT line.
- On the default (wasm-GC) Preview 1 boundary only the flat set above crosses; a
  `record`, `option`, `result` or `s64` is a compile error naming the WIT file and line —
  `wit/store.wit:12: 'bucket-get': the WIT type of the result does not cross the Preview 1 WASM import boundary, which carries the flat set (...)` —
  even though `--component`, the interpreter and the JVM all bind it. The
  `wasi:keyvalue` example above is therefore a component (or an interpreter/JVM)
  program, not a Preview 1 one: its `result` arms keep it off that boundary.
- Under `--component` an interface the component **already imports for its own
  I/O** — `wasi:filesystem/types` and `wasi:filesystem/preopens`, and the
  interfaces of `wasi:cli`, `wasi:clocks` and `wasi:random` its standard streams,
  environment, clocks and random numbers go through — is bound from that import,
  since a component cannot import an interface twice: one instance answers the
  program's calls and the runtime's own `open`, and a `descriptor` the program
  opens is a handle of the resource type the runtime's are. That import declares
  every function of those interfaces as WASI 0.3.0 declares it: a function the WIT
  declares otherwise (an `error-code` with a case missing) is a compile error naming
  where the two part, and so is one WASI 0.3.0 does not have, naming the ones it
  has. A served component
  ([`rontolisp:http-handler`](rontolisp-http-handler.md)) imports no filesystem,
  and there the interface is imported as the WIT declares it.
- Two directives of one interface — two of the program's, or the program's and a
  built-in library's (`rontolisp:fetch` binds `wasi:http/types` and
  `wasi:http/client`, the `rontolisp:tcp-*` built-ins `wasi:sockets/types`) — are
  one import of the component, each function declared once.
- The directive must appear at **top level, before the code that calls the
  interface** (the opposite of [`wit-export`](rontolisp-wit-export.md), which
  must come last): it is what defines the package and the bindings. A directive
  below its call sites is a `No such package: kv` error on every backend.
- Prefer `:package`. Without it the bindings land in the current package, where a
  WIT label that collides with a `cl` name (`open`, `close`, `delete`, ...)
  resolves inconsistently across backends — the interpreter takes the binding,
  the JVM backend takes the `cl` function.
- Only an **interface** can be bound. A world's `import` items are not read (a
  component's WASI imports come from the build, not from the world).
- A resource handle is opaque — only whoever handed it out may read anything into
  the integer — and rontolisp never releases one on its own. It is released by
  [`<resource>-drop`](#releasing-a-resource-resource-drop) (or the
  `with-<resource>` around it) and by nothing else:
  `cl:close` does not apply to a WIT resource, whose handles are the provider's
  (or the host's) private numbering, not a slot in a rontolisp stream table.
- On the WASM backend the 10-parameter arity limit applies to a binding like any
  other function, counting a method's leading `self`.
- Instantiating the compiled Preview 1 module requires the host to provide every
  import that survives tree shaking: `wasmtime run` needs a
  `--preload <module>=<file>.wasm`, and a JavaScript host passes an import
  object.
