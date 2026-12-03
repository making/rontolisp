# Readtables

A readtable is a value on all four backends: `*readtable*` holds one, [`copy-readtable`](../reference/functions/copy-readtable.md) copies one, and [`readtable-case`](../reference/functions/readtable-case.md), [`set-macro-character`](../reference/functions/set-macro-character.md), [`set-dispatch-macro-character`](../reference/functions/set-dispatch-macro-character.md), [`make-dispatch-macro-character`](../reference/functions/make-dispatch-macro-character.md) and [`set-syntax-from-char`](../reference/functions/set-syntax-from-char.md) change one. named-readtables' `defreadtable` builds one from these.

```lisp
(let ((*readtable* (copy-readtable nil)))
  (set-macro-character #\! (lambda (s c) (list 'not (read s t nil t))))
  (read-from-string "!done"))
; => (NOT DONE)
```

## Which reads honor it

Source is read form by form, each form with the readtable current when the read reaches it:

- On the interpreter, a program and every file it loads: a form that changes `*readtable*` -- named-readtables' `in-readtable`, or a `setf` of it -- changes how the rest of that file reads.
- On the compile paths (`-o`), the same reads, with the forms before evaluated as `compile-file` evaluates them: a change made in an `eval-when` with `:compile-toplevel` (what `in-readtable` expands to) reads the rest of the file, and the files of an ASDF system loaded earlier count as loaded. The reader macro functions run at compile time, and what one returns must be data a compiled program can carry: a closure or a hash table is a read error. A `defreadtable` the same compile selects goes in an `eval-when`, as named-readtables' documentation asks.

`load` binds `*readtable*` on every backend, so a change ends with the file.

```console
$ cat bang.lisp
(eval-when (:compile-toplevel :load-toplevel :execute)
  (setf *readtable* (copy-readtable nil))
  (set-macro-character #\! (lambda (s c) (list 'not (read s t nil t)))))
(print !nil)
$ rontolisp bang.lisp -o bang.wasm && wasmtime run bang.wasm

T
```

A reader macro function receives a string input stream over the text being read, positioned behind its character, and a symbol it reads is interned in the current package. A function returning no values makes its character start a comment. Case conversion follows `readtable-case`.

A reader macro used inside a backquote template reads that template's commas, as in Common Lisp: the `read` its function makes starts inside the template, and the comma is evaluated when the template is.

```console
$ cat keep.lisp
(eval-when (:compile-toplevel :load-toplevel :execute)
  (setf *readtable* (copy-readtable nil))
  (set-dispatch-macro-character #\# #\`
    (lambda (s c n) (declare (ignore c n)) (list 'lambda '(%) (read s t nil t)))))
(defmacro keep-if (test xs) `(remove-if-not #`(funcall ,test % 2) ,xs))
(print (keep-if #'> '(1 2 3 4)))
$ rontolisp keep.lisp -o keep.wasm && wasmtime run keep.wasm

(3 4)
```

At run time, [`read`](../reference/functions/read.md), `read-preserving-whitespace`, [`read-delimited-list`](../reference/functions/read-delimited-list.md) and [`read-from-string`](../reference/functions/read-from-string.md) read with the readtable current when they are called, from any character stream, on all four backends: macro and dispatch characters, a character given the syntax of another, whitespace, the escapes and the case.

```lisp
(defvar *config* (copy-readtable nil))
(set-macro-character #\] (get-macro-character #\)) nil *config*)
(set-macro-character #\[ (lambda (s c) (coerce (read-delimited-list #\] s t) 'vector)) nil *config*)
(setf (readtable-case *config*) :preserve)
(let ((*readtable* *config*))
  (read-from-string "(Port [8080 8443])"))
; => (|Port| #(8080 8443))
```

So libraries that read their own source through a readtable load: named-readtables, cl-interpol (`#?"Hello, ${name}"`) and cl-csv on all four backends, jonathan (through cl-syntax) on the interpreter and the JVM, and cl-annot (`@export`) and rutils on the interpreter.

## Limits

- At run time, what only the standard syntax builds -- a structure (`#S`), a complex (`#C`), an array (`#nA`), a pathname (`#P`), `#.` and a backquote template -- is read by the standard syntax alone. Under a readtable that changes a character of its text outside a string, or whose case converts its letters another way than `:upcase` does, a compiled program signals a `reader-error` rather than misread it. The interpreter reads it with the readtable from a string stream.
- A compiled program reads no backquote template at run time under any readtable: ``(read-from-string "`(a ,b)")`` signals a `reader-error` there and answers the expansion on the interpreter.
- In a compiled program, `load` of a file named at run time reads with the standard syntax.
- In source, the syntax of an escape character under another character (`(set-syntax-from-char #\$ #\\)`) is not honored: the character stays a constituent. A run-time read honors it.
- In a compiled program that changes no readtable, a standard dispatch function such as `(get-dispatch-macro-character #\# #\()` cannot be called; it can be compared and installed.
