# A compiled run-time read keeps the spelling of a name a built-in package re-exports

Difficulty: Medium

```lisp
(defun rd (x) (read-from-string x))
(print (eq (rd "uiop:getenv") 'uiop:getenv))
(print (eq (rd "c2cl:car") 'car))
(print (stringp (funcall (rd "uiop:getenv") "PATH")))
```

2026-12-29: the interpreter prints `T` three times. The JVM and both WASM outputs print `NIL` twice and signal
`undefined-function` for `UIOP:GETENV`, with a `defpackage` of the program's own in front too.

`uiop`, `closer-common-lisp`, `closer-mop`, `babel` and `sb-gray` export symbols of another home (`imports` of the
seeded package in `PackageRegistry`), and `PackageResolver.resolveQualified` reads the program's `uiop:getenv` as
`UIOP/OS:GETENV`. The emitted readers keep the token's spelling in a program with no `%read-home`; `%read-home`
interns through `%baked-access%`, which holds no row of such a package, so the spelling is built.

## Plan

1. Extend the ci-spec case `a-run-time-read-interns-in-the-current-package` with the three reads (SBCL has no `uiop`
   loaded; `(eq (rd "sb-gray:stream-listen") 'stream-listen)` is its shape).
2. Answer the re-exported names of the packages the resolved program spells a member of. Of any other the function is
   not in the module, and its symbol is spelled nowhere the read could be compared with.
3. Sizes: a program that reads at run time and names no such package keeps its bytes.
