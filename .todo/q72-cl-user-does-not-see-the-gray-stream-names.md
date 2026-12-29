# `cl-user` does not see the Gray stream names

Difficulty: Medium

`cl-user` uses `cl` alone (`.kb/packages.md`); the Gray stream classes and generics are `rontolisp:` symbols
(`.kb/gray-streams.md`). Since types are found under their own name only (8b8e1660f3), a program under `cl-user` that
writes `(defclass s (fundamental-character-output-stream) ())` names `CL-USER::FUNDAMENTAL-CHARACTER-OUTPUT-STREAM`,
no class, and needs `rontolisp:`. Before, the lookup fell back to the member's class in another package.

SBCL 2.2.9, 2026-12-29: `(package-use-list :cl-user)` is `COMMON-LISP SB-ALIEN SB-DEBUG SB-EXT SB-GRAY SB-PROFILE`,
and `(find-symbol "FUNDAMENTAL-CHARACTER-OUTPUT-STREAM" :cl-user)` finds it. Portable code reaches the names through
`trivial-gray-streams`, which a shim provides (`.kb/asdf.md`); code written for SBCL's `cl-user` writes them bare.

## Plan

1. Probe what `cl-user` code spells bare today and fails: the classes, the `stream-*` generics a method specializes
   (`stream-write-char`, `stream-read-char`, ...), on the four backends.
2. Make the Gray names visible in `cl-user` the way SBCL does (a package of the Gray names that `cl-user` uses, or an
   equivalent), on every path: the interpreter, the resolver of the compile paths, `package-use-list`,
   `find-symbol`, the printer (a bare name prints bare under `cl-user`). Check that no program's own `cl-user`
   definition of such a name (`stream-write-char` as a plain function) now conflicts where SBCL does not, and the
   reverse.
3. Extend a ci-spec case under `cl-user` with a bare Gray subclass and method, SBCL's answer as the expected one.
4. Sizes: a program that spells no Gray name must keep its bytes (hello-clack, hello-ningle, httpbin, spring-di, the
   Spring Workers); the cost of one that does, before and after.
