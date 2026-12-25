# A compiled `vector-push` and `make-string` take a non-character for a string

Difficulty: Low

`fill`, `replace` and `(setf subseq)` refuse an element that is no character
(`.kb/sequence-op-runtimes.md`, "An element a string cannot hold"). The other stores into a string
do not on the compiled backends. Measured 2026-12-25 against SBCL 2.2.9, every value behind an `id`
function, `s` = `(make-array 3 :element-type 'character :fill-pointer 0)`.

| form | SBCL and the interpreter | JVM | wasm (both) |
|---|---|---|---|
| `(vector-push 1 s)`, `(vector-push-extend 1 s)`, also where the vector grows | type-error, datum 1, `character` | stored; the next read is a type-error without a datum | stored; the next read traps |
| `(make-string 2 :initial-element 1)` | the same | a type-error without a datum | traps |
| `(make-array 2 :element-type 'character :initial-element 1)` | the same | the same | the same |
| `(adjust-array s 4 :initial-element 1)` | the same | the same | the same |
| `(make-array 2 :element-type 'character :initial-contents '(1 2))` | the same | the report names no operator | the same |

## Plan
1. One ci-spec row per line, in `string-stores-and-row-major-subscripts-name-the-operator`.
2. The check is `(%check-character x 'op array)`: `x` where `array` is no mutable character vector, and
   on wasm `x` alone outside EH mode or where no such vector can exist. `vector-push` and
   `vector-push-extend` are runtime helpers on both compiled backends, so the check goes in their bodies:
   once per module, not per site.
3. A constructor's element type is a literal at nearly every site: check there, and nothing for a
   literal character.

Sizes: hello-clack, hello-ningle, httpbin and spring-di at `--optimize=size` must not grow.
