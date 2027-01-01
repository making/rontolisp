# 152. Popular Common Lisp libraries load and run as they are

Difficulty: Medium

Goal: a library of the Quicklisp dist that many programs use loads and works UNMODIFIED on all four
backends, with SBCL 2.2.9's output. Strategy (user, 2026-07-18): no library of rontolisp's own for a
need a community library fills, and no stand-in for one library. Probe the library, record what stops
it, fix the gap in the IMPLEMENTATION, the gaps several libraries share first.

What was measured: `.kb/asdf.md`, "Libraries that load" (its entry "Probed 2027-01-01" names every
library used and how it answers), and the table of `doc/{en,ja}/guides/asdf-systems.md`. The rounds of
2026-07 to 2026-11 are closed: each gap they named is fixed or is a todo of its own, and their
libraries were measured again on 2027-01-01.

## Method

1. `(ql:quickload NAME)` and ten lines of use on SBCL 2.2.9, the interpreter, the JVM, Preview 1 and the
   component, over ONE copy of the dist (`RONTOLISP_DIST_HOME` names it). Compare the outputs, not the
   exit codes.
2. Read `:license` in the `.asd` FIRST. A GPL / LGPL / LLGPL library is loaded, never opened.
3. Classify by cause. What any program could meet is fixed here, test first, in an existing ci-spec
   case. What is one library's own is a row below and no more.
4. Weigh it: no program that does not use the fix may grow by a byte (the rows of
   `size-report/measure.sh`, `hello-clack`, `hello-ningle`, the `httpbin` Worker, `spring-di`).

## Gaps left, with their owner

| gap | stops | owner |
|---|---|---|
| `usocket:wait-for-input` on a listener | hunchentoot and easy-routes serving (both load, and compile for the JVM) | r42 |
| a library's own macros in the forms it evaluates at run time, compiled | fiveam, cl-markup, djula, petalisp | r43 |
| what an `.asd` pushes and defines | closure-html, buildnode, stefil compiled | r44 |
| `asdf-system-connections` | cl-graph, cl-containers | h79 |

## Left here

- **cl-html5-parser**: `flexi-streams:external-format-error` is no external symbol of the shim (nor is
  `external-format-encoding-error`; one dist library uses each). The shim has 24 of upstream's 51
  names, `usocket`'s 34 of 113, `closer-mop`'s 72 of 94 (cl's own apart); bordeaux-threads', babel's and
  trivial-gray-streams' all. Names other dist libraries use and the shims lack:
  `usocket:datagram-usocket` (6 libraries), `socket-receive` (2), `stream-usocket`, `socket-send`,
  `operation-not-permitted-error`, `invalid-socket-error` (1 each; the datagram ones are 047's).
- **cl-html-parse** (LLGPL, not read): `error: setf does not support place: GET` while it loads. 18
  spellings of `(setf (get ...))` were tried and all work.
- A structure's slot names are spelled `COMMON-LISP-USER::X` in the style warnings trivia prints on the
  compile paths.
- Two `~&` of a composite the renderer and the literal path leave (`.kb/format.md`, "A `~&` in a
  composite asks").
- Loaded but never used in a probe: 40ants-doc, cl-i18n, cl-smtp, do-urlencode, quickproject,
  trivial-clipboard, trivial-open-browser, vecto.

One library's own, recorded and left: cl-redis (`SB-SYS` read with no guard), cl-store, external-program,
trivial-shell, opticl (static-vectors, by way of pngload) and cl-markdown (metatilities-base) refuse an
implementation they do not know; lift and trivial-package-local-nicknames name packages they build from a
list of implementations.

## Next

The libraries with most dependents no probe has used: documentation-utils (115), cl-syntax, nibbles,
pathname-utils, salza2, hu.dwim.defclass-star, fare-utils, trivial-indent, introspect-environment,
moptilities (12 to 23 each); and the test suites (`asdf:test-system`) of those that answer, which ask far
more than ten lines do.
