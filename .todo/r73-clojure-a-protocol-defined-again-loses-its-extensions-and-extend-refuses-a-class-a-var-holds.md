# Clojure: a protocol defined again loses its extensions, and `extend` refuses a class a var holds

Difficulty: Medium

Measured 2027-01-02, the same on the interpreter, the JVM, wasm P1 and the component:

| Program | Oracle | Here |
|---|---|---|
| `(defprotocol P (pm [x]))`, `(extend-protocol P String (pm [x] 1))`, `(defprotocol P (pm [x]))`, then `(pm "a")`, `(extenders P)`, `(satisfies? P "a")` | `1`, `(java.lang.String)`, `true` | `No implementation of method :pm of protocol :P found`, `nil`, `false` |
| the same over a record of another namespace, the second `defprotocol` with a method more | the extension's answer, `true` | the same refusal, `false` |
| `(def cls (class "a"))`, `(extend cls P {:pm (fn [x] :s)})`, `(pm "a")` | `:s` | the program is refused: `extend takes a type name, not cls` |

- A `defprotocol` makes its tables each time it runs. The second one of a name, in the same
  program or in a later buffer of a session (a namespace loaded again), has to keep them, with
  the map's `:sigs` and functions new. What the oracle does to a record whose body implements
  the protocol, and to a method the second definition drops, is to be measured first.
- `extend` takes a local and a call for its type already (`%clojure-extend`), and a symbol
  naming a class; a symbol naming a var is refused in `ClojureProtocolLowering` (`what +
  " takes a type name, not "`) before either is tried.

Done when the rows answer the oracle's line on all four backends, pinned in
`clojure-spec.yaml`, and a program defining each protocol once and extending spelled types is
byte-identical.
