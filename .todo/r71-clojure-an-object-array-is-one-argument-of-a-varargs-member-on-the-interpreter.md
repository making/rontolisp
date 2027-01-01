# Clojure: an object array is one argument of a varargs member on the interpreter

Difficulty: Medium

```clojure
(println (.size (java.util.Arrays/asList (to-array [1 2 3]))))
(println (.size (java.util.Arrays/asList (into-array String ["a" "b"]))))
(println (String/format "%s-%s" (to-array [1 2])))
```

prints `3`, `2` and `1-2` on the oracle and the JVM. The interpreter prints `1` and `1` and ends at
`MissingFormatArgumentException: Format specifier '%s'` (2027-01-02, the jar and the binary). The
deviations page says a typed array crosses into a `java:` member as the Java array it stands for.

An array is a vector here, and `%clojure-host-member`
(`src/main/resources/am/ik/rontolisp/eval/clojure.lisp`) makes a `java:view` of every vector, which
fits an array parameter only after every way to pass it whole, varargs packing included
(`.kb/java-interop.md`, `COST_VIEW_ARRAY`): right for `(Arrays/asList [1 2 3])`, whose vector is one
element, wrong for an array. The same call in Lisp, `(java:static "java.util.Arrays" "asList"
(vector 1 2))`, passes the elements on both. Find what tells the two apart on the JVM and give the
interpreter the same.

Done when the lines above answer the oracle's on the interpreter and the JVM, pinned in
`clojure-spec.yaml`, and `(.size (java.util.Arrays/asList [1 2 3]))` stays `1`.
