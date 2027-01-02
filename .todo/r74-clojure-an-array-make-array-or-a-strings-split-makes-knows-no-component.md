# Clojure: an array `make-array` or a string's `.split` makes knows no component

Difficulty: Medium

Measured 2027-01-02 (the first four on the interpreter and the JVM, where a `java:` member is; the
last on all four backends):

| Program | Oracle | Here |
|---|---|---|
| `(def a (make-array String 2))`, `(.size (java.util.Arrays/asList a))` | `2` | `1` |
| the same array filled, `(String/format "%s-%s" a)` | `x-y` | `MissingFormatArgumentException: Format specifier '%s'` |
| `(.size (java.util.Arrays/asList (.split "a,b" ",")))` | `2` | `1` |
| `(String/format "%s-%s" (.split "a,b" ","))` | `a-b` | the same exception |
| `(vec (make-array Long/TYPE 2))`, `(reduce + (make-array Long/TYPE 2))` | `[0 0]`, `0` | `[nil nil]`, `The value NIL is not of type NUMBER` (a trap on wasm) |

- `object-array`, `into-array`, `to-array`, `int-array` and what a `java:` member answers carry
  their component (`%array-java-component`; `.kb/java-interop.md`, "Java arrays and Clojure typed
  arrays"), so a varargs member takes them whole. `ClojureInteropLowering.makeArrayOf` reads its
  class for the byte array only, and `ClojureStringLowering.splitForm` makes the same plain vector
  for `.split` as for `clojure.string/split`, which is a vector on the oracle too and must stay
  one. A `make-array` written in the call, or bound by a `let` around it, crosses right: the
  lowering sees the form.
- Record the component where the program reaches a host (a view of `ClojureArms.Family.HOST`, so
  a program without one stays byte-identical), and fill an array of a primitive class with its
  zero. `make-array.md` and `deviations.md` (en and ja) document the nil and the list of one.

Done when the rows answer the oracle's line, pinned in `clojure-spec.yaml`, and a program of
neither is byte-identical on every backend.
