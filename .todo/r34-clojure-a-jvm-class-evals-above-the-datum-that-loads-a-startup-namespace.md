# Clojure: a JVM class evals above the datum that loads a startup namespace

Difficulty: Low

```clojure
(println (eval '(clojure.main/demunge "a_b")))
(println (clojure.main/demunge "c_d"))
```

prints `a-b` and `c-d` on the oracle and on the interpreter; compiled to a class it stops at the
first line with `The variable c%clojure.main/spellings is unbound` (2027-01-01, before that day's
change too). The oracle has the namespace loaded before the program; here its statements run at
the datum that first names it, while a form lowered as the program runs counts on them from the
start. The interpreter puts such a namespace ahead of the whole program
(`ClojureLowering.loadAhead`, `.kb/clojure-frontend.md`, "Lowering at run time"); a class that
lowers as it runs (`ClojureLowering.carriesRuntimes`) can do the same. That moves the bytes of
such classes and of no other output: check both. Pin: two lines in clojure-spec
`the-interpreter-lowers-at-run-time`, whose JVM leg is a class of its own.
