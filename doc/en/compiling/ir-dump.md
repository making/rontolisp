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
(PRINT (CONCATENATE 'STRING "hello" "!"))
```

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
Quoted data is never entered. The lowered dump runs identically -- the CLI suite round-trips
one.

A form is printed for the package it is read back in. Under an `in-package` of a package
that does not use `cl`, or shadows one of its names, a lowering's `if` would be the package's
own symbol: the form is not lowered there, and what the source did not spell -- `nil`, `t`,
the `list` of a backquote -- prints `cl:`-qualified.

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

The round trip does not hold for every program. A dump does not read back as its program
where the program has:

- a change of the readtable: the dump is written in the standard syntax, the forms that
  switch stay in it, and the text is then read with the changed readtable;
- a constant the printer cannot spell: a circular `#n=` literal, a function or class object
  inside a form (a long-form `define-method-combination`);
- macros it asks for as it runs (`macro-function`, `macroexpand`, `compile` of a name): the
  dump holds no macro definition, so the interpreter answers differently from the source. A
  compile of the dump answers as a compile of the source does.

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
