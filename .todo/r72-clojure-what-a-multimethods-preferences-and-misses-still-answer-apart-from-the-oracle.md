# Clojure: what a multimethod's preferences and misses still answer apart from the oracle

Difficulty: Medium

Measured 2027-01-02, the same on the interpreter, the JVM, wasm P1 and the component:

| Program | Oracle | Here |
|---|---|---|
| `(derive ::rect ::shape)`, methods `[::rect ::shape]` and `[::shape ::rect]` of `(fn [x y] [x y])`, the first preferred, called on two `::rect` | the preferred method | `Multiple methods in multimethod 'bar' match dispatch value: ..., and neither is preferred` |
| methods `[CharSequence Object]` and `[Comparable Object]` of `(fn [x y] [(class x) (class y)])`, the first preferred, called on `"a" 1` | the preferred method | the same refusal |
| `prefers` of the latter | `{[java.lang.CharSequence java.lang.Object] #{...}}` | `{[:java.lang.CharSequence :java.lang.Object] #{...}}` |
| methods `:string` and `String` of `(fn [x] (or (:type x) (class x)))`, called on `{:type :string}` | the `:string` method | the one defined last: one row for both |
| the `String` method alone and a default, called on `{:type :string}` | the default | the `String` method |
| `(def k nil)`, a method of `k`, called on a nil dispatch value | that method | the default |
| a miss on a nil dispatch value | `No method in multimethod 'n' for dispatch value: null` | `No method in n for dispatch value: (:C%NIL)` |
| a miss on `:b` | `No method in multimethod 'n' for dispatch value: :b` | `No method in n for dispatch value: :b` |
| a miss of `(defmulti m class)` on `1` | `... for dispatch value: class java.lang.Long` | `... for dispatch value: :java.lang.Long` |

What each comes from (`ClojureHierarchyLowering`, `ClojureDispatchLowering`; `.kb/clojure-frontend.md`,
"Dispatch"):

- `C%H-PREFERRED?` looks the pair up in an `equal` table, where two vectors are one only by
  identity; the method table finds its own key (`TABLE_KEY`). Only a program whose
  `prefer-method` takes a vector or a computed value, or is a value itself, needs the
  structural reading.
- `methods` answers class values from notes beside the rows (`%clojure-note-class-row`,
  `%clojure-note-vector-row`); `prefers` has none.
- A class's row is keyed by its kind's keyword (`:string`), or its name's (`:java.lang.Long`),
  which a program's own keyword equals (documented in `deviations.md`). A spelling no keyword literal reads to would part them;
  the kinds' keywords are also the protocol rows' and `class`'s in a dispatch function, so
  measure what moves first.
- `%clojure-row-key` reads a computed nil as nil, not as the marker the dispatcher maps nil to.
- The miss names the value as it is stored. The oracle's words are 14 bytes of text more in
  every program with a `defmulti`; `null` for the marker is a few. A class for its tag needs
  the kinds' class names (`%clojure-kind-class-names`; a map, a set and a list name theirs by
  the value, which the miss has no more) in every program dispatching on `class`: measure it,
  and leave it the documented deviation it is if it costs more than it says. The words are
  quoted in `defmulti.md` and `ring-util.md` (en and ja) and clojure-spec
  (`No method in by-tag`).

Done when the rows above answer the oracle's line on all four backends, pinned in
`clojure-spec.yaml`, or stand in `doc/en/clojure/deviations.md` with the measured cost in
`.kb/clojure-frontend.md`, and a program without a `defmulti` is byte-identical.
