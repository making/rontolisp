# read-from-string

`(read-from-string string &optional (eof-error-p t) eof-value &key (start 0) end preserve-whitespace)`

Parses and returns one datum from the given string. It reuses the same reader as [`read`](read.md), so on the compiled backends it accepts the same frontend-parity syntax (`#S(...)`, `#(...)`, `#\a`, ratios, radix integers, ... -- with `#.`, reader labels and `#+`/`#-` as below), and `(read-from-string (prin1-to-string x))` round-trips. The interpreter evaluates a `#.` datum in place (binding `*read-eval*` to `nil` makes it signal, per the standard). An input holding no datum signals `end-of-file`; a malformed datum signals `reader-error`. Both carry a string-input stream over the offending text (`stream-error-stream`). A datum the text ends inside of also signals `end-of-file`, and a `)` that closes nothing, a `.` with nothing before it in a list (`( . a)`) and more than one object after the dot (`(a . b c)`) signal `reader-error`, on every backend. On the compiled backends the other malformed data (a bad `#x` digit, an unknown character name, ...) signal `reader-error` too. Works on all four backends and is usable as a first-class value (`#'read-from-string`).

A value that is no string signals a `type-error` naming the operator (`READ-FROM-STRING: The value 5 is not of type STRING`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(read-from-string "(+ 1 2)") ; => (+ 1 2)
```

The result is the parsed list `(+ 1 2)` as data, not its evaluation; pass it to `eval` if you want the value `3`.

Symbols are read with the reader's [upcasing](../../guides/reader-case.md), identically on every backend: your symbols and the standard names alike read upcased (there is no fold to a lowercase spelling).

```lisp
(read-from-string "foo") ; => FOO
(read-from-string "|a b|") ; => |a b|
```

`*read-base*` (2 to 36, default 10) is the radix an integer or ratio token reads in, on every backend. Such a token is that number whatever else it could spell, and one holding a digit past the base is a symbol; a trailing dot and a float stay decimal. A dispatch such as `#x` has its own radix.

```lisp
(let ((*read-base* 16)) (read-from-string "ff"))  ; => 255
(let ((*read-base* 16)) (read-from-string "1e5")) ; => 485
(let ((*read-base* 16)) (read-from-string "10.")) ; => 10
(let ((*read-base* 2)) (read-from-string "102"))  ; => |102|
```

Deviation: a value outside 2 to 36, which SBCL refuses as a type error, reads base 10. A source file reads with the variable too: the interpreter reads each form with the value the forms before it left, the compile paths with the value an `eval-when` left at compile time.

A symbol is interned in the current package as it is read, as in Common Lisp: under `(let ((*package* (find-package :p))) ...)` the text `"foo"` reads as `P::FOO`, so a macro that builds a name with `read-from-string` at expansion time names a symbol of the package it expands in. A qualified token is the symbol its package reaches the name as: `"p::car"` reads as `car` where `p` uses `cl`. A `#S(...)` looks its type up the same way.


## The optional and keyword arguments

The arguments after the string are Common Lisp's, on all four backends, in call position and through `#'read-from-string`:

- `:start` / `:end` bound the text read; the stop index counts from the start of the whole string. A bad bound (negative, not an integer, a `nil` start, past the length or the fill pointer, a start past the end) signals the `type-error` [`subseq`](subseq.md) signals for it, before anything is read.
- An input (or window) holding no datum -- only whitespace and comments -- signals `end-of-file` when `eof-error-p` is true and answers `eof-value` otherwise, with the window's end as the stop index. A datum the text ends inside of signals `end-of-file` whatever `eof-error-p` says, and a `)` that closes nothing, a `.` with nothing before it in a list and more than one object after the dot signal `reader-error`.
- `:preserve-whitespace` true leaves a whitespace terminator unread, so the stop index points at it.
- An unknown keyword or an odd keyword list signals `program-error`; `:allow-other-keys` and a repeated keyword (the first one wins) behave as in Common Lisp.

```lisp
(multiple-value-list (read-from-string " 12 34" t nil :start 3)) ; => (34 6)
(multiple-value-list (read-from-string "   " nil :none)) ; => (:NONE 3)
(multiple-value-list (read-from-string "123  " t nil :preserve-whitespace t)) ; => (123 3)
```

Such a call reads its datum the way [`read`](read.md) does, so it resolves a `#+`/`#-` guard on every backend, against the live `*features*`: a guard that fails skips the form behind it and the call answers the next datum. The one-argument call resolves them the same way on the interpreter, and on the compiled backends in a program that names `*features*` or spells `#+`/`#-` in a string literal; in any other compiled program it signals on any `#+`/`#-`. Reader labels and `#.` take the same path in the programs [Compiled read/load Limitations](../../guides/read-load-limitations.md) names.

```lisp
(multiple-value-list (read-from-string "#+nope (a b) c" nil nil)) ; => (C 14)
```

## The stop index, and `*read-suppress*`

Like Common Lisp's, `read-from-string` answers a SECOND value: the index of the first character it did not read. A whitespace terminator is consumed with the datum it terminates -- a list or a character literal exactly like a token -- and a terminating macro character is given back, so `"abc  def"` stops at 4 and `"(1 2) x"` at 6 (past the space after the `)`). The index counts characters, not bytes: `"日本 x"` stops at 3, and a supplementary-plane character counts as one, on every backend. Ask for it with a [multiple-value](../macros/multiple-value-bind.md) consumer; a caller that wants only the datum pays nothing for it. The function object `#'read-from-string` answers the same two values. Only the first datum is read: text after it is never examined, so `"5.)"` and `"abc)"` read `5` and `ABC` on every backend, and a malformed tail after a complete datum is not an error.

```lisp
(multiple-value-list (read-from-string "abc")) ; => (ABC 3)
(multiple-value-list (read-from-string "abc  def")) ; => (ABC 4)
(nth-value 1 (read-from-string "(1 2) x")) ; => 6
```

Binding `*read-suppress*` to true makes the reader consume exactly the characters a real read would and answer `nil`, suppressing every error the datum would otherwise signal -- an unknown package, a bogus character name, an out-of-range digit. This is what a `#+`/`#-` guard does to the form it skips. Text that holds no datum still signals: an unmatched `)`, `#<`, `#)`, `#` before whitespace, and an end of input. The same holds on every backend, for `read` too; the variable exists on every backend (default `nil`), so a reader macro can test it.

```lisp
(let ((*read-suppress* t)) (read-from-string "nonexistent-package::foo")) ; => NIL
(let ((*read-suppress* t)) (multiple-value-list (read-from-string "123.45"))) ; => (NIL 6)
```
