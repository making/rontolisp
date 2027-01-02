# Clojure: a weak map loses the entry of a key the program still holds

Difficulty: Medium

Measured 2027-01-03 on the interpreter and the JVM:

```clojure
(let [m (java.util.WeakHashMap.) k1 [1 2] k2 (str "k" 1) k3 {:a 1} k4 (Object.)
      k5 :kw k6 'sym k7 (list 1 2) k8 #{1}]
  (doseq [k [k1 k2 k3 k4 k5 k6 k7 k8]] (.put m k 1))
  (System/gc) (Thread/sleep 200)
  (prn (mapv (fn [k] (.get m k)) [k1 k2 k3 k4 k5 k6 k7 k8])))
```

The oracle prints `[1 1 1 1 1 1 1 1]`, here it is `[nil nil nil 1 nil nil nil nil]`: every entry goes
with the first collection but that of a host object. What the host's map holds weakly is presumably the
object the key crossed to Java as, which nothing else holds (not verified in the source). `.size` may
still count the entries for a moment after the keys are cleared.

- The same holds for a `synchronizedMap` over one, and is to be measured for a `WeakReference` and a
  `SoftReference` of such a value.
- `clojure-spec.yaml`'s case
  `a-weak-hash-map-atomic-reference-and-array-list-are-portable-where-the-host-is-not` fails whenever a
  collection falls inside it: the interpreter's leg did on 2027-01-02 in CI, and the jobs behind it did
  not run.
- The wasm backends keep every entry and are not concerned.

Done when the program answers the oracle's line on the interpreter and the JVM, a key the program has
dropped can still be collected (measured, with the memory an entry costs), the case above holds with a
collection forced between its lines, and a program of no weak map or reference is byte-identical.
