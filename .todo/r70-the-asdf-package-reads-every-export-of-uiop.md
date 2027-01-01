# r70. The asdf package reads every export of uiop

Difficulty: Low

Measured 2027-01-02: clack's hunchentoot handler starts with

```lisp
(asdf::getenv "SERVER_STARTER_PORT")   ; clack/src/handler/hunchentoot.lisp, toot.lisp, wookie.lisp
;; The function ASDF::GETENV is undefined
```

so `(clack:clackup app :server :hunchentoot)` leaves a server thread that ended at once and refuses every
connection. On SBCL 2.2.9 (ASDF 3.3.1) the `asdf` package uses uiop: each of its 427 exports is
`asdf::NAME`, the same symbol (`(find-symbol "GETENV" :asdf)` -> `UIOP/OS:GETENV, :INHERITED`). Here
`PackageRegistry` gives `asdf` the 24 externals homed in `uiop/*` and owns the rest of what is written.

With `(defun asdf::getenv (name) (uiop:getenv name))` in front of it, the program serves on the interpreter
(hunchentoot 1.3.1, clack 2.1.0): `GET /x?a=1` -> `Hello /x a=1`, and `clack:stop` ends it.

## Plan

`asdf` uses `uiop` as it uses `cl` (the registry's use list, or an import per export of
`uiop-exports.txt`), so a name read in `asdf` or behind `asdf::` that uiop exports is uiop's symbol. A name
both export or own is the trap: none was found when the inventory was made (`.kb/asdf.md`, "The surface is
the inventory"). A program that names none keeps its bytes.

Test: a row in the existing test of `asdf`'s own spellings (`PackageResolverTest`), and the clack program
over a downloaded hunchentoot on the interpreter and the JVM by hand.
