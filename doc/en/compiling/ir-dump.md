# Dumping the IR (`--dump-ir`)

The compilers never see the source you wrote: by the time a backend runs, the front end
has inlined every top-level `(load "...")`, expanded the macros, spliced the libraries the
program references, and lowered a Scheme file to the core forms. `--dump-ir` prints that
final form -- the IR, one top-level form per line, in source order -- and exits without
compiling or running:

```console
$ cat greeting.lisp
(defmacro shout (s) `(concatenate 'string ,s "!"))
(print (shout "hello"))
$ rontolisp greeting.lisp --dump-ir
#+rontolisp-interpreter (DEFMACRO SHOUT (S) (LIST 'CONCATENATE (LIST 'QUOTE 'STRING) S "!"))
(PRINT (CONCATENATE 'STRING "hello" "!"))
```

The call is expanded. The macro's definition, which the compile consumed, is behind
`#+rontolisp-interpreter`: only the interpreter reads it ([below](#the-macros-of-the-program)).

The dump is ordinary Common Lisp: feeding it back to `rontolisp` runs the same program.
That makes the flag a diff tool for the front end -- what a macro expansion or the Scheme
lowering really produced is one `diff` away, without reading bytecode or adding temporary
prints.

The dump is UTF-8, which cannot carry a lone surrogate (a code point U+D800..U+DFFF not
paired), so the dump spells one so it reads back: a character as `#\U+D800`, the name
`char-name` answers, and a string holding one as a read-time concatenation of its pieces --
a Java program's `"x\uD800y"` dumps as
`#.(CL:CONCATENATE 'CL:STRING "x" (CL:STRING #\U+D800) "y")`.

The last expansion happens in the dump itself: a built-in macro call (`cond`, `setf`,
`unless`, ...) is lowered to the core forms beneath it, the same expansion the interpreter
performs at eval time and the compilers at codegen -- so what a built-in macro did is one
diff too. A call whose name a local `flet`/`macrolet`/`symbol-macrolet` shadows, and a
call whose lowering is the compile path's own runtime machinery (the condition designators,
the definition forms, the correctable `ccase`, `ctypecase`, `check-type` and `assert`),
print as they stand for the consumer to expand; so does a form whose
expansion depends on the rest of the program -- a write of a `slot-value` place (`setf`,
`incf`, `push`, a `with-slots` body), a `typecase` clause of a class the program may extend
(`error`, `standard-object`, `structure-object`, `stream`), a store into an element of what
a variable holds (`(setf (aref s 0) c)`, which sets the variable where it holds a string).
So does what a consumer reads off the form as written: `(setf (fdefinition 'name) ...)` and
`(setf (symbol-function 'name) ...)`, which tell a compile that `name` is a function, and a
`locally` declaring a function `notinline`, which stops its compiler macro.
Quoted data is never entered. The lowered dump runs identically -- the CLI suite round-trips
one.

Quoted data prints so that it reads back as the objects the program held. A node the
literals of one form reach more than once -- a `#n=` label of the source, a constant a macro
spliced into two places -- prints under a label, and a circle closes on its label:

```console
$ rontolisp -e "(print (let ((a '(#1=(x) #1#))) (eq (car a) (cadr a))))" --dump-ir
(PRINT (LET ((A '(#1=(X) #1#))) (EQ (CAR A) (CADR A))))
```

A label ends with its form. A node the literals of two forms reach is defined once, ahead
of the first of them, by a form evaluated where it is read, and each form reads it with
`#.`:

```console
$ cat shared.lisp
(progn
  (defun f () '(#1=(s) 1))
  (defun g () '(2 #1#)))
$ rontolisp shared.lisp --dump-ir
(CL:EVAL-WHEN (:COMPILE-TOPLEVEL :EXECUTE) (CL:DEFPARAMETER RONTOLISP::%IR-SHARED-0 '((S))))
(DEFUN F NIL '(#.(NTH 0 RONTOLISP::%IR-SHARED-0) 1))
(DEFUN G NIL '(2 #.(NTH 0 RONTOLISP::%IR-SHARED-0)))
```

A form is printed for the package it is read back in. Under an `in-package` of a package
that does not use `cl`, or shadows one of its names, a lowering's `if` would be the package's
own symbol: the form is not lowered there, and what the source did not spell -- `nil`, `t`,
the `list` of a backquote -- prints `cl:`-qualified. A package that reads `cl`'s names takes
a `cl:`-qualified name for the bare one, and a form is lowered there with the name bare:
`(cl:if a b c)` dumps as `(IF A B C)`.

A one-argument `intern` or `find-symbol` reads the current package, and in a program that
can run under a package other than `cl-user` a compile spells that out ahead of everything
else. The calls in its IR have been through that step: the program's own, and a library's,
which names its symbol whatever package is current. A compile reading the dump would take
each for a call not yet spelled out, so a form holding one prints twice -- behind
`#-rontolisp-interpreter` with the call over `%home-spelling`, which a compile reads as the
call the IR held, and behind `#+rontolisp-interpreter` as it stands, for the interpreter (a
library's definition of a `%` name the implementation calls itself prints once: a compile
leaves it whole):

```console
$ cat names.lisp
(defpackage :app (:use :cl))
(in-package :app)
(print (intern "X"))
$ rontolisp names.lisp --dump-ir
...
#-rontolisp-interpreter (PRINT (IF (EQ *PACKAGE* :CL-USER) (INTERN (CL::%HOME-SPELLING "X")) (INTERN "X" *PACKAGE*)))
#+rontolisp-interpreter (PRINT (IF (EQ *PACKAGE* :CL-USER) (INTERN "X") (INTERN "X" *PACKAGE*)))
```

A spliced definition of a function the interpreter implements itself -- `make-package` and
the other package operators over its own registry, `equalp`, a function the program defines a
method on, the helpers the reads of a program calling `unread-char` are rewritten onto -- is
the compiled backends' alone, and the dump says so to the reader:

```console
$ rontolisp -e '(print (package-name (make-package "P")))' --dump-ir
...
#-rontolisp-interpreter (DEFUN MAKE-PACKAGE (%MP-NAME &KEY USE NICKNAMES) ...)
...
(PRINT (PACKAGE-NAME (MAKE-PACKAGE "P")))
```

A compile reads the definition; the interpreter skips it and keeps its own, so the dump runs
there as the source does. The program's own definition of such a name is never guarded.

## The macros of the program

A compile consumes the definitions that exist only while it expands: `defmacro`,
`define-compiler-macro`, `define-modify-macro`, `defsetf`, `define-setf-expander`,
`define-symbol-macro`, a `(setf (macro-function ...))` at the top level, and a `deftype` whose
body has to run, which it folds. A compiled program asks tables the front end appends in their
place. The interpreter holds its macros as it runs, so the dump prints each consumed
definition where it stood behind `#+rontolisp-interpreter`, and the tables, like the spliced
`macroexpand-1`, behind `#-rontolisp-interpreter`:

```console
$ cat ask.lisp
(defmacro twice (x) `(* 2 ,x))
(deftype below (&optional (n (* 2 5))) `(integer 0 ,n))
(print (list (twice 4) (and (macro-function 'twice) t) (typep 9 '(below 5))))
$ rontolisp ask.lisp --dump-ir
...
#+rontolisp-interpreter (DEFMACRO TWICE (X) (LIST '* 2 X))
(DEFTYPE BELOW NIL '(INTEGER 0 10))
#+rontolisp-interpreter (DEFTYPE BELOW (&OPTIONAL (N (* 2 5))) (LIST 'INTEGER 0 N))
(PRINT (LIST (* 2 4) (IF (MACRO-FUNCTION 'TWICE) T NIL) (TYPEP 9 '(BELOW 5))))
(DECLAIM (%DEFTYPE-INSTANCE '(CL-USER::BELOW 5) '(CL-USER::INTEGER 0 5)))
#-rontolisp-interpreter (DEFUN MACRO-FUNCTION (SYMBOL &OPTIONAL ENVIRONMENT) ...)
```

So `macro-function`, `macroexpand`, `compile` of a macro's name and an `eval` of a macro call
answer from the dump what they answer from the source, on the interpreter as on a compile. A
folded `deftype` prints twice: as the compilers read it, then as written, which is
the one that stands where the forms are read in order. A definition below the top level (a
`defmacro` in a function body) prints ahead of the form it stood in.

The round trip does not hold for every program. A dump does not read back as its program
where the program has:

- a change of the readtable: the dump is written in the standard syntax, the forms that
  switch stay in it, and the text is then read with the changed readtable;
- a constant the printer cannot spell: a function object a read-time evaluation put inside
  a form (a class object prints as `#.(CL:FIND-CLASS 'name)`);
- a compiler macro that answers differently for a call it has expanded already: the
  interpreter applies the definition the dump holds for it to the calls the compile left;
- a literal form handed to `eval` that the compiler refuses: a compile leaves that form to
  the compiled `eval` and goes on, where the dump holds it compiled ahead, and a compile of
  the dump stops at it (the interpreter runs the dump).

The library splices a program triggers ride the dump too, so a dump of a program using
`scheme` or `vec:` carries their definitions ahead of the program's own forms. A library's
definition of a `%` name the implementation calls itself prints qualified, as
`(DEFUN CL::%STRING-COMPARE ...)`: read back, it is the implementation's own definition,
not a `cl-user` one, which is refused ([Function namespace](../reference/function-namespace.md)); a
package of the program's own that defines such a name keeps its own spelling. Warnings
print as on a compile, on standard error; the dump itself is the whole standard output.

## The IR of a target

The front end reads with the target's features (`#+rontolisp-wasm`, `#+rontolisp-reactor`,
...) and lowers for it: which libraries are spliced, and what a Java program with no
`main` exports, depend on the target. So the dump is the IR of one compile: the one `-o`
and its flags name, writing nothing -- neither the output nor a file beside it. Adding
`--dump-ir` to a compile's command line prints what that compile would compile:

```console
$ rontolisp Calc.java -o calc.wasm --no-wasi --dump-ir
...
(RONTOLISP:WASM-EXPORT '|Calc.add(int,int)| :AS "add" :PARAMS '(:S32 :S32) :RETURNS :S32)
```

With no `-o`, a flag only a `.wasm` output takes (`--no-wasi`, `--component`, `--no-gc`,
`--host-fetch`, `--host-boundary`, ...) names a `.wasm` compile, `--native` a native
executable's, and no such flag a `.class` compile's. So `rontolisp Calc.java --no-wasi
--dump-ir` prints the same reactor, and `rontolisp Calc.java --dump-ir` is refused as the
`.class` compile is: a class with no `main` is a program only where a host calls it. The
compile's refusals are the dump's (`--host-fetch` beside `-o out.class`, for one).

The dump holds your own definitions that nothing reaches: the compile checks them, and
leaves them out of the output ([tree shaking](wasm.md#optimize-tree-shaking)).
